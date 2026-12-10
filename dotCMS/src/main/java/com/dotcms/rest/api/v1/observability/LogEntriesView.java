package com.dotcms.rest.api.v1.observability;

import com.dotcms.observability.logviewer.LogEntryBuffer;
import com.dotcms.observability.logviewer.LogQueryResult;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.stream.Collectors;

/**
 * One page of the node's held log entries with the state of its buffer ({@code GET /v1/observability/logs}).
 *
 * @param node the node that answered
 * @param generatedAt when the answer was built, ISO-8601
 * @param entries the matching entries, oldest first
 * @param matched how many held entries match the filters
 * @param skipped matching entries newer than {@code after} left out because of {@code limit}
 * @param missed entries dropped from the buffer after {@code after} before they could be read
 * @param cursor the value to send as {@code after} on the next poll
 * @param reset whether {@code after} was above every sequence number held, as after a restart
 * @param earliestTimestamp when the oldest held entry was written, or {@code null}
 * @param heldEntries how many entries are held
 * @param capturingSince when the node started capturing, or {@code null}
 * @param maxEntries the most entries held
 * @param maxBytes the most memory held, in bytes
 * @param notHeld entries the node failed to hold
 * @param levelNotes names asked for that write less detail than the level asked for
 */
@Schema(description = "One page of the node's held log entries with the state of its buffer")
public record LogEntriesView(
        @Schema(description = "The node that answered") NodeView node,
        @Schema(description = "When the answer was built, ISO-8601", example = "2026-12-09T14:00:02.004Z")
        String generatedAt,
        @Schema(description = "Matching entries, oldest first, at most limit of the newest") List<LogEntryView> entries,
        @Schema(description = "How many held entries match the filters", example = "412") long matched,
        @Schema(description = "Matching entries newer than after that were left out because of limit") long skipped,
        @Schema(description = "Entries dropped from the buffer after after before they could be read") long missed,
        @Schema(description = "Newest sequence number published to readers; send it back as after", example = "81240")
        long cursor,
        @Schema(description = "True when after was above every sequence number the node holds, as after a restart; "
                + "entries then holds the newest page and replaces what the caller had")
        boolean reset,
        @Schema(description = "When the oldest held entry was written, epoch milliseconds", nullable = true)
        Long earliestTimestamp,
        @Schema(description = "How many entries are held", example = "25000") int heldEntries,
        @Schema(description = "When the node started capturing, epoch milliseconds", nullable = true)
        Long capturingSince,
        @Schema(description = "The most entries held", example = "25000") int maxEntries,
        @Schema(description = "The most memory held, in bytes", example = "50331648") long maxBytes,
        @Schema(description = "Entries the node failed to hold") NotHeldView notHeld,
        @Schema(description = "Names asked for whose effective level writes less detail than the level asked for")
        List<LevelNoteView> levelNotes) {

    /**
     * Makes the view of a query result.
     *
     * @param node the node that answered
     * @param generatedAt when the answer was built, ISO-8601
     * @param result the query result
     * @param capturingSince when the node started capturing, or {@code null}
     * @return the view
     */
    public static LogEntriesView of(final NodeView node, final String generatedAt, final LogQueryResult result,
            final Long capturingSince) {
        return new LogEntriesView(node, generatedAt,
                result.entries().stream().map(LogEntryView::of).collect(Collectors.toList()), result.matched(),
                result.skipped(), result.missed(), result.cursor(), result.reset(), result.earliestTimeMillis(),
                result.heldEntries(), capturingSince, result.maxEntries(), result.maxBytes(),
                NotHeldView.of(result.notHeld()),
                result.levelNotes().stream().map(n -> new LevelNoteView(n.name(), n.effectiveLevel()))
                        .collect(Collectors.toList()));
    }

    /**
     * Entries the node failed to hold.
     *
     * @param count how many
     * @param first when the first was written, or {@code null} when none
     * @param last when the last was written, or {@code null} when none
     */
    @Schema(description = "Entries the node failed to hold")
    public record NotHeldView(
            @Schema(description = "How many", example = "0") long count,
            @Schema(description = "When the first was written, epoch milliseconds", nullable = true) Long first,
            @Schema(description = "When the last was written, epoch milliseconds", nullable = true) Long last) {

        /**
         * Makes the view of the buffer's counter.
         *
         * @param notHeld the counter
         * @return the view, with no times when nothing was missed
         */
        static NotHeldView of(final LogEntryBuffer.NotHeld notHeld) {
            return notHeld.count() == 0 ? new NotHeldView(0, null, null)
                    : new NotHeldView(notHeld.count(), notHeld.firstTimeMillis(), notHeld.lastTimeMillis());
        }
    }

    /**
     * A name asked for that writes less detail than the level asked for.
     *
     * @param name the name, or {@code ROOT}
     * @param effectiveLevel the level it writes at
     */
    @Schema(description = "A name asked for that writes less detail than the level asked for")
    public record LevelNoteView(
            @Schema(description = "Package or class name, or ROOT", example = "com.dotcms.auth") String name,
            @Schema(description = "The level it writes at", example = "INFO") String effectiveLevel) {
    }
}
