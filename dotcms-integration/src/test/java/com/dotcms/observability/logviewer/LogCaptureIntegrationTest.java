package com.dotcms.observability.logviewer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Configuration;
import org.apache.logging.log4j.core.config.LoggerConfig;
import org.apache.logging.log4j.core.config.Property;
import org.apache.logging.log4j.core.config.builder.api.AppenderComponentBuilder;
import org.apache.logging.log4j.core.config.builder.api.ConfigurationBuilder;
import org.apache.logging.log4j.core.config.builder.api.ConfigurationBuilderFactory;
import org.apache.logging.log4j.core.config.builder.impl.BuiltConfiguration;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/**
 * Tests log capture on the logging of the running server: entries are held with a console-only configuration and
 * with a changed one (a non-additive logger and a file appender), and every one of 60,000 entries still reaches the
 * log while capture is attached and a reader follows the buffer. The server's own configuration is reloaded after
 * each test.
 */
public class LogCaptureIntegrationTest {

    private static final String PREFIX = "com.dotcms.observability.logcapturetest";

    private LoggerContext context;
    private LogCapture capture;
    private Path tempDir;

    /**
     * Takes the server's logger context and makes sure capture is attached to it.
     *
     * @throws IOException if the temporary directory cannot be made
     */
    @Before
    public void setUp() throws IOException {
        context = (LoggerContext) LogManager.getContext(false);
        capture = LogCapture.get();
        capture.attach();
        tempDir = Files.createTempDirectory("log-capture-test");
    }

    /**
     * Reloads the server's logging configuration, checks capture is attached again, and removes the temporary
     * files.
     *
     * @throws IOException if a temporary file cannot be removed
     */
    @After
    public void tearDown() throws IOException {
        context.reconfigure();
        capture.ensureAttached();
        try (var files = Files.list(tempDir)) {
            for (final Path file : files.toList()) {
                Files.deleteIfExists(file);
            }
        }
        Files.deleteIfExists(tempDir);
    }

    /**
     * Given a configuration with only a console appender,
     * When an entry is written,
     * Then it is held.
     */
    @Test
    public void consoleOnlyConfiguration_entriesAreHeld() {
        final ConfigurationBuilder<BuiltConfiguration> builder = newBuilder();
        builder.add(consoleAppender(builder));
        builder.add(builder.newRootLogger(Level.INFO).add(builder.newAppenderRef("Console")));
        context.setConfiguration(builder.build(false));

        final String message = "console-only-" + System.nanoTime();
        context.getLogger(PREFIX + ".console").info(message);

        assertEquals(1, heldWithMessage(message));
    }

    /**
     * Given a changed configuration with a non-additive logger that writes to a file,
     * When entries are written to that logger and to the root,
     * Then both are held, and the file still receives the non-additive logger's entry.
     *
     * @throws IOException if the log file cannot be read
     */
    @Test
    public void changedConfigurationWithNonAdditiveLoggerAndFile_entriesAreHeld() throws IOException {
        final Path logFile = tempDir.resolve("capture-test.log");
        final ConfigurationBuilder<BuiltConfiguration> builder = newBuilder();
        builder.add(consoleAppender(builder));
        builder.add(builder.newAppender("File", "File")
                .addAttribute("fileName", logFile.toString())
                .addAttribute("immediateFlush", true)
                .add(builder.newLayout("PatternLayout").addAttribute("pattern", "%m%n")));
        builder.add(builder.newRootLogger(Level.INFO).add(builder.newAppenderRef("Console")));
        builder.add(builder.newLogger(PREFIX + ".file", Level.INFO)
                .addAttribute("additivity", false)
                .add(builder.newAppenderRef("File")));
        context.setConfiguration(builder.build(false));

        final String toFile = "to-file-" + System.nanoTime();
        final String toRoot = "to-root-" + System.nanoTime();
        context.getLogger(PREFIX + ".file").info(toFile);
        context.getLogger(PREFIX + ".other").info(toRoot);

        assertEquals(1, heldWithMessage(toFile));
        assertEquals(1, heldWithMessage(toRoot));
        final List<String> fileLines = Files.readAllLines(logFile, StandardCharsets.UTF_8);
        assertTrue("file output: " + fileLines, fileLines.contains(toFile));
    }

    /**
     * Given capture attached, a counting appender on a dedicated logger, and a reader following the buffer,
     * When 60,000 entries are written to that logger,
     * Then the counting appender receives all 60,000, the newest is held, and no entry is reported as not held.
     */
    @Test
    public void sixtyThousandEntries_allReachTheLog_withCaptureAttached() throws InterruptedException {
        final String loggerName = PREFIX + ".volume";
        final Configuration configuration = context.getConfiguration();
        final CountingAppender counter = new CountingAppender();
        counter.start();
        final LoggerConfig volumeConfig = new LoggerConfig(loggerName, Level.INFO, false);
        volumeConfig.addAppender(counter, null, null);
        configuration.addLogger(loggerName, volumeConfig);
        context.updateLoggers();
        capture.ensureAttached();

        final long notHeldBefore = capture.buffer().notHeld().count();
        final AtomicBoolean writing = new AtomicBoolean(true);
        final Thread follower = new Thread(() -> {
            while (writing.get()) {
                capture.buffer().snapshot();
            }
        }, "log-capture-test-follower");
        follower.start();
        try {
            final org.apache.logging.log4j.Logger volume = context.getLogger(loggerName);
            for (int i = 0; i < 60_000; i++) {
                volume.info("volume-{}", i);
            }
        } finally {
            writing.set(false);
            follower.join(30_000);
            configuration.removeLogger(loggerName);
            context.updateLoggers();
            counter.stop();
        }

        assertEquals(60_000L, counter.count.get());
        assertEquals(1, heldWithMessage("volume-59999"));
        assertEquals(notHeldBefore, capture.buffer().notHeld().count());
    }

    /**
     * Counts the held entries with the given message.
     *
     * @param message the exact message
     * @return how many held entries have it
     */
    private long heldWithMessage(final String message) {
        return capture.buffer().snapshot().stream().filter(e -> message.equals(e.message())).count();
    }

    /**
     * Makes a configuration builder for the test configurations.
     *
     * @return the builder
     */
    private static ConfigurationBuilder<BuiltConfiguration> newBuilder() {
        final ConfigurationBuilder<BuiltConfiguration> builder =
                ConfigurationBuilderFactory.newConfigurationBuilder();
        builder.setConfigurationName("log-capture-integration-test");
        builder.setStatusLevel(Level.ERROR);
        return builder;
    }

    /**
     * Makes a console appender named {@code Console}.
     *
     * @param builder the configuration builder
     * @return the appender component
     */
    private static AppenderComponentBuilder consoleAppender(final ConfigurationBuilder<BuiltConfiguration> builder) {
        return builder.newAppender("Console", "Console")
                .add(builder.newLayout("PatternLayout").addAttribute("pattern", "%d %p %c - %m%n"));
    }

    /**
     * An appender that counts the events it receives.
     */
    private static final class CountingAppender extends AbstractAppender {

        private final AtomicLong count = new AtomicLong();

        /**
         * Makes a counting appender.
         */
        private CountingAppender() {
            super("logCaptureTestCounter", null, null, true, Property.EMPTY_ARRAY);
        }

        /**
         * Counts the event.
         *
         * @param event the event
         */
        @Override
        public void append(final LogEvent event) {
            count.incrementAndGet();
        }
    }
}
