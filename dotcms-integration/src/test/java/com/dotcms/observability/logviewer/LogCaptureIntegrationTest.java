package com.dotcms.observability.logviewer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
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
import org.apache.logging.log4j.core.appender.FileAppender;
import org.apache.logging.log4j.core.config.Configuration;
import org.apache.logging.log4j.core.config.LoggerConfig;
import org.apache.logging.log4j.core.config.Property;
import org.apache.logging.log4j.core.layout.PatternLayout;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/**
 * Tests log capture on the logging of the running server: entries are held through the server's own configuration
 * and through one changed in place (a non-additive logger writing to a file), and every one of 60,000 entries still
 * reaches the log while capture is attached and a reader follows the buffer. Each test removes what it added, so the
 * server's configuration is never replaced or reloaded; replacing a whole configuration is covered by
 * {@code LogCaptureAppenderTest}.
 */
public class LogCaptureIntegrationTest {

    private static final String PREFIX = "com.dotcms.observability.logcapturetest";

    private LoggerContext context;
    private LogCapture capture;
    private Path tempDir;
    private boolean attachedHere;

    /**
     * Takes the server's logger context and makes sure capture is attached to it.
     *
     * @throws IOException if the temporary directory cannot be made
     */
    @Before
    public void setUp() throws IOException {
        context = (LoggerContext) LogManager.getContext(false);
        capture = LogCapture.get();
        attachedHere = !context.getConfiguration().getRootLogger().getAppenders().containsKey(LogCaptureAppender.NAME);
        capture.attach();
        tempDir = Files.createTempDirectory("log-capture-test");
    }

    /**
     * Removes the temporary files, and capture when this test attached it, so the server's logging is left as it was
     * found. Each test removes the loggers and appenders it added itself, so the server's logging configuration is
     * never replaced or reloaded.
     *
     * @throws IOException if a temporary file cannot be removed
     */
    @After
    public void tearDown() throws IOException {
        try (var files = Files.list(tempDir)) {
            for (final Path file : files.toList()) {
                Files.deleteIfExists(file);
            }
        }
        Files.deleteIfExists(tempDir);
        if (attachedHere) {
            capture.detach();
            assertFalse("capture must be detached again",
                    context.getConfiguration().getRootLogger().getAppenders().containsKey(LogCaptureAppender.NAME));
        }
    }

    /**
     * Given the server's own logging configuration, whose root writes to the console,
     * When an entry is written through a logger name that has no configuration of its own,
     * Then it is held.
     */
    @Test
    public void additiveLoggerOnServerConfiguration_entriesAreHeld() {
        final String message = "console-" + System.nanoTime();
        context.getLogger(PREFIX + ".console." + System.nanoTime()).info(message);

        assertEquals(1, heldWithMessage(message));
    }

    /**
     * Given the running configuration changed in place by a non-additive logger that writes only to a file,
     * When entries are written to that logger and to another logger,
     * Then both are held, and the file still receives the non-additive logger's entry.
     *
     * @throws IOException if the log file cannot be read
     */
    @Test
    public void changedConfigurationWithNonAdditiveLoggerAndFile_entriesAreHeld() throws IOException {
        final String loggerName = PREFIX + ".file";
        final Path logFile = tempDir.resolve("capture-test.log");
        final Configuration configuration = context.getConfiguration();
        final FileAppender fileAppender = FileAppender.newBuilder()
                .setName("logCaptureTestFile")
                .withFileName(logFile.toString())
                .setImmediateFlush(true)
                .setLayout(PatternLayout.newBuilder().withPattern("%m%n").build())
                .setConfiguration(configuration)
                .build();
        fileAppender.start();
        final LoggerConfig fileConfig = new LoggerConfig(loggerName, Level.INFO, false);
        fileConfig.addAppender(fileAppender, null, null);
        configuration.addLogger(loggerName, fileConfig);
        context.updateLoggers();
        try {
            capture.ensureAttached();
            final String toFile = "to-file-" + System.nanoTime();
            final String toRoot = "to-root-" + System.nanoTime();
            context.getLogger(loggerName).info(toFile);
            context.getLogger(PREFIX + ".other").info(toRoot);

            assertEquals(1, heldWithMessage(toFile));
            assertEquals(1, heldWithMessage(toRoot));
            final List<String> fileLines = Files.readAllLines(logFile, StandardCharsets.UTF_8);
            assertTrue("file output: " + fileLines, fileLines.contains(toFile));
        } finally {
            configuration.removeLogger(loggerName);
            context.updateLoggers();
            fileAppender.stop();
        }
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
