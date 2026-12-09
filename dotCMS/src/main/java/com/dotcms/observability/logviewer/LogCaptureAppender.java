package com.dotcms.observability.logviewer;

import java.io.PrintWriter;
import java.io.Writer;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Property;

/**
 * The Log4j appender that copies every event it receives into a {@link LogEntryBuffer} for the Log viewer. It is
 * added at runtime by {@link LogCapture}, never through the logging configuration.
 *
 * <p>It copies what it needs inside {@link #append}, because Log4j may reuse event objects, and renders a stack
 * trace through a writer that keeps only the first characters it needs. It never logs and never throws: anything that
 * goes wrong while holding an entry is counted in the buffer's not-held counter, and the event still reaches every
 * other appender.</p>
 */
public class LogCaptureAppender extends AbstractAppender {

    /** The name the appender is attached under. */
    public static final String NAME = "ObservabilityLogCapture";

    private final LogEntryBuffer buffer;

    /**
     * Makes an appender that holds entries in the given buffer.
     *
     * @param buffer the buffer to hold entries in
     */
    public LogCaptureAppender(final LogEntryBuffer buffer) {
        super(NAME, null, null, true, Property.EMPTY_ARRAY);
        this.buffer = buffer;
    }

    /**
     * Holds a copy of the event, or counts it as not held if that fails for any reason.
     *
     * @param event the event being written
     */
    @Override
    public void append(final LogEvent event) {
        try {
            final Throwable thrown = event.getThrown();
            buffer.add(LogEntry.of(
                    event.getTimeMillis(),
                    event.getLevel().name(),
                    event.getLoggerName(),
                    event.getThreadName(),
                    event.getMessage().getFormattedMessage(),
                    thrown == null ? null : render(thrown)));
        } catch (Throwable failure) {
            buffer.recordNotHeld(System.currentTimeMillis());
        }
    }

    /**
     * Renders a stack trace with its causes, keeping one character more than {@link LogEntry#MAX_TEXT_CHARS} so the
     * entry can tell it was cut.
     *
     * @param thrown the exception
     * @return the start of its stack trace text
     */
    private static String render(final Throwable thrown) {
        final CappedWriter writer = new CappedWriter(LogEntry.MAX_TEXT_CHARS + 1);
        thrown.printStackTrace(new PrintWriter(writer));
        return writer.toString();
    }

    /**
     * A writer that keeps the first characters written to it, up to a limit, and ignores the rest.
     */
    private static final class CappedWriter extends Writer {

        private final StringBuilder text = new StringBuilder();
        private final int limit;

        /**
         * Makes a writer that keeps at most {@code limit} characters.
         *
         * @param limit the most characters kept
         */
        private CappedWriter(final int limit) {
            this.limit = limit;
        }

        /**
         * Keeps as many of the characters as still fit.
         *
         * @param chars the characters
         * @param offset where to start in {@code chars}
         * @param length how many to write
         */
        @Override
        public void write(final char[] chars, final int offset, final int length) {
            final int room = limit - text.length();
            if (room > 0) {
                text.append(chars, offset, Math.min(room, length));
            }
        }

        /**
         * Does nothing; the text is in memory.
         */
        @Override
        public void flush() {
            // nothing to flush
        }

        /**
         * Does nothing; the text is in memory.
         */
        @Override
        public void close() {
            // nothing to close
        }

        /**
         * Returns the characters kept.
         *
         * @return the kept text
         */
        @Override
        public String toString() {
            return text.toString();
        }
    }
}
