package com.dotcms.observability.logviewer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Configuration;
import org.apache.logging.log4j.core.config.DefaultConfiguration;
import org.apache.logging.log4j.core.config.LoggerConfig;
import org.apache.logging.log4j.core.config.Property;
import org.apache.logging.log4j.core.config.builder.api.ConfigurationBuilder;
import org.apache.logging.log4j.core.config.builder.api.ConfigurationBuilderFactory;
import org.apache.logging.log4j.core.config.builder.impl.BuiltConfiguration;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/**
 * Tests {@link LogCaptureAppender} and its attachment by {@link LogCapture}, on a private {@link LoggerContext} so the
 * test never changes the logging of the JVM it runs in. The configuration has a root logger at INFO with its own
 * appender, an additive logger {@code a.additive} at DEBUG, and a non-additive logger {@code b.nonadditive} at DEBUG
 * with its own appender.
 */
public class LogCaptureAppenderTest {

    private LoggerContext context;
    private LogEntryBuffer buffer;
    private LogCapture capture;
    private RecordingAppender rootOutput;
    private RecordingAppender nonAdditiveOutput;

    /**
     * Starts a private logger context with the test configuration and attaches capture to it.
     */
    @Before
    public void setUp() {
        context = new LoggerContext("log-capture-test-" + System.nanoTime());
        final Configuration configuration = buildConfiguration();
        context.start(configuration);
        rootOutput = addRecorder(configuration, "rootOutput", LoggerConfig.ROOT);
        nonAdditiveOutput = addRecorder(configuration, "nonAdditiveOutput", "b.nonadditive");
        context.updateLoggers();

        buffer = new LogEntryBuffer(1_000, Long.MAX_VALUE);
        capture = new LogCapture(context, buffer);
        capture.attach();
    }

    /**
     * Detaches capture and stops the private context.
     */
    @After
    public void tearDown() {
        capture.detach();
        context.stop();
    }

    /**
     * Given capture on the root and on every non-additive logger,
     * When the root, an additive logger, a non-additive logger and a child of the non-additive logger each write
     * one entry,
     * Then each entry is held exactly once.
     */
    @Test
    public void entriesFromEveryKindOfLogger_areHeldExactlyOnce() {
        context.getLogger("x.y").info("from-root");
        context.getLogger("a.additive").debug("from-additive");
        context.getLogger("b.nonadditive").info("from-nonadditive");
        context.getLogger("b.nonadditive.child").debug("from-nonadditive-child");

        assertEquals(1, heldWithMessage("from-root"));
        assertEquals(1, heldWithMessage("from-additive"));
        assertEquals(1, heldWithMessage("from-nonadditive"));
        assertEquals(1, heldWithMessage("from-nonadditive-child"));
        assertEquals(4, buffer.size());
    }

    /**
     * Given capture already attached,
     * When {@code ensureAttached()} is called again, twice,
     * Then an entry is still held exactly once.
     */
    @Test
    public void ensureAttached_isIdempotent() {
        capture.ensureAttached();
        capture.ensureAttached();

        context.getLogger("x.y").info("once-root");
        context.getLogger("b.nonadditive").info("once-nonadditive");

        assertEquals(1, heldWithMessage("once-root"));
        assertEquals(1, heldWithMessage("once-nonadditive"));
    }

    /**
     * Given capture already attached,
     * When {@code attach()} is called again, as the start-up scheduler does after the web application listener,
     * Then an entry is still held exactly once and the time capturing began does not move.
     */
    @Test
    public void attach_calledAgain_isHarmless() {
        final Long since = capture.capturingSince();

        capture.attach();

        context.getLogger("x.y").info("attach-twice-root");
        context.getLogger("b.nonadditive").info("attach-twice-nonadditive");
        assertEquals(1, heldWithMessage("attach-twice-root"));
        assertEquals(1, heldWithMessage("attach-twice-nonadditive"));
        assertEquals(since, capture.capturingSince());
    }

    /**
     * Given capture attached,
     * When the configuration is replaced by one with a new non-additive logger,
     * Then entries from the root and from the new non-additive logger are held, without any further call.
     */
    @Test
    public void configurationReplaced_captureReattachesThroughListener() {
        final ConfigurationBuilder<BuiltConfiguration> builder = baseBuilder();
        builder.add(builder.newLogger("c.nonadditive", Level.INFO).addAttribute("additivity", false));
        context.setConfiguration(builder.build(false));

        context.getLogger("x.y").info("after-replace-root");
        context.getLogger("c.nonadditive").info("after-replace-nonadditive");

        assertEquals(1, heldWithMessage("after-replace-root"));
        assertEquals(1, heldWithMessage("after-replace-nonadditive"));
    }

    /**
     * Given capture attached,
     * When a non-additive logger is added to the running configuration directly, which raises no configuration
     * event,
     * Then its entries are held once {@code ensureAttached()} has run.
     */
    @Test
    public void nonAdditiveLoggerAddedInPlace_isCoveredByEnsureAttached() {
        final Configuration configuration = context.getConfiguration();
        final LoggerConfig added = new LoggerConfig("d.nonadditive", Level.INFO, false);
        configuration.addLogger("d.nonadditive", added);
        context.updateLoggers();

        capture.ensureAttached();
        context.getLogger("d.nonadditive").info("in-place-nonadditive");

        assertEquals(1, heldWithMessage("in-place-nonadditive"));
    }

    /**
     * Given the root logger at INFO,
     * When an entry is written at DEBUG to a logger that inherits from the root,
     * Then it is not held.
     */
    @Test
    public void entriesBelowLoggerLevel_areNotHeld() {
        context.getLogger("x.y").debug("below-level");

        assertEquals(0, heldWithMessage("below-level"));
        assertEquals(0, buffer.size());
    }

    /**
     * Given an entry with an exception that has a cause,
     * When it is written,
     * Then the held entry carries the event's time, level, logger, thread and message, and a stack trace text that
     * includes the cause.
     */
    @Test
    public void heldEntry_carriesEventFieldsAndStackTraceWithCause() {
        final long before = System.currentTimeMillis();
        final IllegalStateException failure =
                new IllegalStateException("outer-failure", new IllegalArgumentException("inner-cause"));
        context.getLogger("b.nonadditive").error("with-trace", failure);
        final long after = System.currentTimeMillis();

        final LogEntry entry = buffer.snapshot().get(0);
        assertEquals("with-trace", entry.message());
        assertEquals("ERROR", entry.level());
        assertEquals("b.nonadditive", entry.logger());
        assertEquals(Thread.currentThread().getName(), entry.thread());
        assertTrue(entry.timeMillis() >= before && entry.timeMillis() <= after);
        assertTrue(entry.thrown().contains("outer-failure"));
        assertTrue(entry.thrown().contains("Caused by: java.lang.IllegalArgumentException: inner-cause"));
        assertFalse(entry.messageTruncated());
        assertFalse(entry.thrownTruncated());
    }

    /**
     * Given a 15,000-character message and an exception whose stack trace is longer than 10,000 characters,
     * When it is written,
     * Then the held message and stack trace are each cut at 10,000 characters with the marker and flagged, while the
     * other appender receives the message whole.
     */
    @Test
    public void longMessageAndStackTrace_areShortenedWhenHeld_otherOutputUnchanged() {
        final String message = "M" + "x".repeat(14_999);
        final RuntimeException failure = new RuntimeException("T" + "y".repeat(11_999));

        context.getLogger("x.y").warn(message, failure);

        final LogEntry entry = buffer.snapshot().get(0);
        assertEquals(10_000 + LogEntry.TRUNCATION_MARKER.length(), entry.message().length());
        assertTrue(entry.message().startsWith(message.substring(0, 10_000)));
        assertTrue(entry.message().endsWith(LogEntry.TRUNCATION_MARKER));
        assertTrue(entry.messageTruncated());
        assertEquals(10_000 + LogEntry.TRUNCATION_MARKER.length(), entry.thrown().length());
        assertTrue(entry.thrown().endsWith(LogEntry.TRUNCATION_MARKER));
        assertTrue(entry.thrownTruncated());

        assertEquals(1, rootOutput.messages.size());
        assertEquals(message, rootOutput.messages.get(0));
    }

    /**
     * Given capture attached,
     * When entries are written to the root, the additive and the non-additive logger,
     * Then the other appenders receive exactly what they would without capture: the root appender the root and
     * additive entries, the non-additive logger's appender only its own.
     */
    @Test
    public void otherAppendersOutput_isUnchanged() {
        context.getLogger("x.y").info("r1");
        context.getLogger("a.additive").debug("a1");
        context.getLogger("b.nonadditive").info("b1");

        assertEquals(List.of("r1", "a1"), rootOutput.messages);
        assertEquals(List.of("b1"), nonAdditiveOutput.messages);
    }

    /**
     * Given an event whose every accessor throws an {@link Error},
     * When the appender receives it,
     * Then nothing is thrown, nothing is held, the not-held counter records it with the time it happened, and the
     * appender writes nothing to the logging of the JVM.
     */
    @Test
    public void appenderFailure_isSwallowedIntoNotHeldCounter_andNeverLogs() {
        final LogEvent broken = mock(LogEvent.class, invocation -> {
            throw new LinkageError("broken event");
        });
        final LogCaptureAppender appender = new LogCaptureAppender(buffer);
        appender.start();
        final org.apache.logging.log4j.core.Logger jvmRoot =
                (org.apache.logging.log4j.core.Logger) LogManager.getRootLogger();
        final RecordingAppender jvmOutput = new RecordingAppender("jvmOutput");
        jvmOutput.start();
        jvmRoot.addAppender(jvmOutput);
        final long before = System.currentTimeMillis();
        try {
            appender.append(broken);
        } finally {
            jvmRoot.removeAppender(jvmOutput);
            jvmOutput.stop();
            appender.stop();
        }
        final long after = System.currentTimeMillis();

        assertEquals(0, buffer.size());
        final LogEntryBuffer.NotHeld notHeld = buffer.notHeld();
        assertEquals(1L, notHeld.count());
        assertTrue(notHeld.firstTimeMillis() >= before && notHeld.firstTimeMillis() <= after);
        assertEquals(notHeld.firstTimeMillis(), notHeld.lastTimeMillis());
        assertTrue("appender wrote to the log: " + jvmOutput.messages, jvmOutput.messages.isEmpty());
    }

    /**
     * Given capture detached,
     * When an entry is written,
     * Then it is not held, and the other appenders still receive it.
     */
    @Test
    public void detach_stopsHolding() {
        capture.detach();

        context.getLogger("x.y").info("after-detach");

        assertEquals(0, buffer.size());
        assertEquals(List.of("after-detach"), rootOutput.messages);
        assertNull(context.getConfiguration().getRootLogger().getAppenders().get(LogCaptureAppender.NAME));
    }

    /**
     * Counts the held entries with the given message.
     *
     * @param message the exact message
     * @return how many held entries have it
     */
    private long heldWithMessage(final String message) {
        return buffer.snapshot().stream().filter(e -> message.equals(e.message())).count();
    }

    /**
     * Builds the test configuration: root at INFO, {@code a.additive} at DEBUG and additive, {@code b.nonadditive}
     * at DEBUG and not additive.
     *
     * @return the configuration, not yet started
     */
    private static Configuration buildConfiguration() {
        return baseBuilder().build(false);
    }

    /**
     * Makes a configuration builder with the base loggers of this test.
     *
     * @return the builder
     */
    private static ConfigurationBuilder<BuiltConfiguration> baseBuilder() {
        final ConfigurationBuilder<BuiltConfiguration> builder =
                ConfigurationBuilderFactory.newConfigurationBuilder();
        builder.setConfigurationName("log-capture-test");
        builder.setStatusLevel(Level.ERROR);
        builder.add(builder.newRootLogger(Level.INFO));
        builder.add(builder.newLogger("a.additive", Level.DEBUG).addAttribute("additivity", true));
        builder.add(builder.newLogger("b.nonadditive", Level.DEBUG).addAttribute("additivity", false));
        return builder;
    }

    /**
     * Adds a recording appender to the named logger config of a running configuration.
     *
     * @param configuration the running configuration
     * @param name the appender name
     * @param loggerName the logger config name, {@link LoggerConfig#ROOT} for the root
     * @return the started appender
     */
    private static RecordingAppender addRecorder(final Configuration configuration, final String name,
            final String loggerName) {
        final RecordingAppender appender = new RecordingAppender(name);
        appender.start();
        configuration.addAppender(appender);
        final LoggerConfig loggerConfig = LoggerConfig.ROOT.equals(loggerName)
                ? configuration.getRootLogger()
                : configuration.getLoggerConfig(loggerName);
        loggerConfig.addAppender(appender, null, null);
        return appender;
    }

    /**
     * An appender that records the formatted message of each event it receives.
     */
    private static final class RecordingAppender extends AbstractAppender {

        private final List<String> messages = new CopyOnWriteArrayList<>();

        /**
         * Makes a recording appender.
         *
         * @param name the appender name
         */
        private RecordingAppender(final String name) {
            super(name, null, null, true, Property.EMPTY_ARRAY);
        }

        /**
         * Records the event's formatted message.
         *
         * @param event the event
         */
        @Override
        public void append(final LogEvent event) {
            messages.add(event.getMessage().getFormattedMessage());
        }
    }

    /**
     * Given: a logger context that fails to register the configuration listener once.
     * When:  the capture is attached, and the reconcile backstop then calls {@code ensureAttached()} twice.
     * Then:  the first backstop call registers the listener, and the second does not register it again.
     */
    @Test
    public void listenerRegistrationThatFails_isRetriedByEnsureAttached() {
        final LoggerContext failing = mock(LoggerContext.class);
        when(failing.getConfiguration()).thenReturn(new DefaultConfiguration());
        doThrow(new IllegalStateException("boom")).doNothing().when(failing).addPropertyChangeListener(any());
        final LogCapture retrying = new LogCapture(failing, buffer);

        assertThrows(IllegalStateException.class, retrying::attach);
        retrying.ensureAttached();
        retrying.ensureAttached();

        verify(failing, times(2)).addPropertyChangeListener(any());
    }
}
