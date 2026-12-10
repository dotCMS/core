package com.dotcms.observability.logviewer;

import java.util.List;

/**
 * One page of the Log viewer, with the state of the buffer it came from ({@code contracts/log-viewer-api.md}).
 *
 * @param entries the matching entries returned, oldest first
 * @param matched how many held entries match the filters, whatever {@code after} and {@code before} say
 * @param skipped how many matching entries in the asked-for window were left out because of the limit; the oldest
 *        are left out
 * @param missed how many entries after {@code after} were dropped from the buffer before they could be read
 * @param cursor the newest published sequence number, to pass as {@code after} on the next poll
 * @param reset {@code true} when {@code after} was above every sequence number the buffer has published, as after a
 *        restart; the page is then the newest one, as if {@code after} were -1
 * @param earliestTimeMillis when the oldest held entry was written, or {@code null} when nothing is held
 * @param heldEntries how many entries the buffer holds
 * @param maxEntries the most entries the buffer holds
 * @param maxBytes the most memory the buffer holds, in bytes
 * @param notHeld the entries that could not be captured
 * @param levelNotes the names asked for whose effective level writes less detail than the level asked for
 */
public record LogQueryResult(List<LogEntry> entries, long matched, long skipped, long missed, long cursor,
        boolean reset, Long earliestTimeMillis, int heldEntries, int maxEntries, long maxBytes,
        LogEntryBuffer.NotHeld notHeld, List<LevelNote> levelNotes) {

    /**
     * A name asked for that writes less detail than the level asked for, so the viewer can explain why entries at
     * that level do not appear (FR-049).
     *
     * @param name the scoped name, or {@code ROOT} for the root logger
     * @param effectiveLevel the level the name actually writes at
     */
    public record LevelNote(String name, String effectiveLevel) {
    }
}
