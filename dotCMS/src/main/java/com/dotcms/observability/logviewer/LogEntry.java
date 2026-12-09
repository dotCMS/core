package com.dotcms.observability.logviewer;

/**
 * One log entry held in memory by the Log viewer, copied from a Log4j event when it was written. A message or stack
 * trace longer than {@link #MAX_TEXT_CHARS} characters is cut when the entry is made, so the full text is never
 * held.
 *
 * @param seq strictly increasing number given by the {@link LogEntryBuffer} that holds the entry; 0 until it is held
 * @param timeMillis when the entry was written, in milliseconds since the epoch
 * @param level the level name, such as {@code INFO}
 * @param logger the logger name; empty for the root logger
 * @param thread the name of the thread that wrote the entry
 * @param message the formatted message, possibly shortened
 * @param thrown the stack trace text including causes, possibly shortened; {@code null} when there is none
 * @param messageTruncated whether the message was shortened
 * @param thrownTruncated whether the stack trace was shortened
 * @param estimatedBytes the memory the entry is counted as using: 96 plus 2 per character of message, logger,
 *        thread and stack trace
 */
public record LogEntry(long seq, long timeMillis, String level, String logger, String thread, String message,
        String thrown, boolean messageTruncated, boolean thrownTruncated, int estimatedBytes) {

    /** The longest message, and separately the longest stack trace, held in full. */
    public static final int MAX_TEXT_CHARS = 10_000;

    /** Added after text that was cut at {@link #MAX_TEXT_CHARS} characters. */
    public static final String TRUNCATION_MARKER = " [... shortened to 10,000 characters]";

    private static final int BASE_BYTES = 96;

    /**
     * Makes an entry that is not yet held, cutting the message and the stack trace at {@link #MAX_TEXT_CHARS}
     * characters and computing its estimated size.
     *
     * @param timeMillis when the entry was written
     * @param level the level name
     * @param logger the logger name; {@code null} is held as empty
     * @param thread the thread name; {@code null} is held as empty
     * @param message the formatted message; {@code null} is held as empty
     * @param thrown the stack trace text, or {@code null}
     * @return the entry, with sequence number 0
     */
    public static LogEntry of(final long timeMillis, final String level, final String logger, final String thread,
            final String message, final String thrown) {
        final String safeLogger = logger == null ? "" : logger;
        final String safeThread = thread == null ? "" : thread;
        final String safeMessage = message == null ? "" : message;
        final boolean messageTruncated = safeMessage.length() > MAX_TEXT_CHARS;
        final boolean thrownTruncated = thrown != null && thrown.length() > MAX_TEXT_CHARS;
        final String heldMessage = messageTruncated ? cut(safeMessage) : safeMessage;
        final String heldThrown = thrownTruncated ? cut(thrown) : thrown;
        final long chars = (long) heldMessage.length() + safeLogger.length() + safeThread.length()
                + (heldThrown == null ? 0 : heldThrown.length());
        final int estimatedBytes = (int) Math.min(Integer.MAX_VALUE, BASE_BYTES + 2 * chars);
        return new LogEntry(0L, timeMillis, level, safeLogger, safeThread, heldMessage, heldThrown,
                messageTruncated, thrownTruncated, estimatedBytes);
    }

    /**
     * Returns a copy of this entry with the given sequence number.
     *
     * @param newSeq the sequence number the buffer assigned
     * @return the numbered entry
     */
    LogEntry withSeq(final long newSeq) {
        return new LogEntry(newSeq, timeMillis, level, logger, thread, message, thrown, messageTruncated,
                thrownTruncated, estimatedBytes);
    }

    /**
     * Cuts text at {@link #MAX_TEXT_CHARS} characters and adds the marker.
     *
     * @param text text longer than the limit
     * @return the first {@link #MAX_TEXT_CHARS} characters followed by {@link #TRUNCATION_MARKER}, one fewer when
     *         the cut would split a surrogate pair
     */
    private static String cut(final String text) {
        final int end = Character.isHighSurrogate(text.charAt(MAX_TEXT_CHARS - 1)) ? MAX_TEXT_CHARS - 1 : MAX_TEXT_CHARS;
        return text.substring(0, end) + TRUNCATION_MARKER;
    }
}
