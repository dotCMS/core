package com.dotcms.rest.api.v1.observability;

import com.dotcms.observability.cluster.NodeAnswer;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.Map;

/**
 * The held log entries of every running node, merged in time order, each labelled with its node
 * ({@code GET /v1/observability/logs/cluster}). The buffer figures are those of the answering nodes together.
 *
 * @param node the node that built the answer
 * @param generatedAt when the answer was built, ISO-8601
 * @param entries the entries of every answering node, ordered by time, node name and sequence number
 * @param matched how many held entries match the filters on the answering nodes
 * @param skipped matching entries left out because of the per-node limit
 * @param missed entries dropped from a node's buffer before they could be read
 * @param cursors each answering node's cursor, by server id, to send back as {@code after}
 * @param reset whether any node's cursor was above every sequence number it holds, as after a restart
 * @param earliestTimestamp when the oldest held entry on any answering node was written, or {@code null}
 * @param heldEntries how many entries the answering nodes hold
 * @param capturingSince always {@code null}: each node has its own
 * @param maxEntries the most entries the answering nodes hold together
 * @param maxBytes the most memory the answering nodes hold together, in bytes
 * @param notHeld entries the answering nodes failed to hold
 * @param levelNotes names asked for that write less detail than the level asked for, on any answering node
 * @param nodes how each running node answered
 */
@Schema(description = "The held log entries of every running node, merged in time order")
public record ClusterLogEntriesView(
        @Schema(description = "The node that built the answer") NodeView node,
        @Schema(description = "When the answer was built, ISO-8601", example = "2026-12-09T14:00:04.950Z")
        String generatedAt,
        @Schema(description = "Entries of every answering node, ordered by time, node name and sequence number")
        List<ClusterLogEntryView> entries,
        @Schema(description = "How many held entries match the filters on the answering nodes") long matched,
        @Schema(description = "Matching entries left out because of the per-node limit of 2,000") long skipped,
        @Schema(description = "Entries dropped from a node's buffer before they could be read") long missed,
        @Schema(description = "Each answering node's cursor by server id; send back as after, as serverId:seq "
                + "pairs separated by commas") Map<String, Long> cursors,
        @Schema(description = "True when a node's cursor was above every sequence number it holds; start over")
        boolean reset,
        @Schema(description = "When the oldest held entry was written, epoch milliseconds", nullable = true)
        Long earliestTimestamp,
        @Schema(description = "How many entries the answering nodes hold") int heldEntries,
        @Schema(description = "Always null in this view; each node has its own", nullable = true)
        Long capturingSince,
        @Schema(description = "The most entries the answering nodes hold together") int maxEntries,
        @Schema(description = "The most memory the answering nodes hold together, in bytes") long maxBytes,
        @Schema(description = "Entries the answering nodes failed to hold") LogEntriesView.NotHeldView notHeld,
        @Schema(description = "Names asked for whose effective level writes less detail than the level asked for")
        List<LogEntriesView.LevelNoteView> levelNotes,
        @Schema(description = "How each running node answered, the answering node first") List<NodeLogsView> nodes) {

    /**
     * How one node answered the all-nodes Log viewer.
     *
     * @param serverId the node's server id
     * @param name the node's readable name
     * @param self whether it built the answer
     * @param answer ANSWERED, NOT_ANSWERING or FAILED
     * @param earliestTimestamp when its oldest held entry was written, or {@code null}
     * @param heldEntries how many entries it holds, or {@code null} when it did not answer
     * @param matched how many of its entries match, or {@code null} when it did not answer
     * @param capturingSince when it started capturing, or {@code null} when it did not answer or is not capturing
     * @param maxEntries the most entries its own buffer holds, or {@code null} when it did not answer
     */
    @Schema(description = "How one node answered")
    public record NodeLogsView(
            @Schema(description = "Server id of the node", example = "a1b2c3d4") String serverId,
            @Schema(description = "Readable name of the node", example = "dotcms-node-1") String name,
            @Schema(description = "Whether it built the answer") boolean self,
            @Schema(description = "ANSWERED, NOT_ANSWERING (no answer within 5 seconds, or connection refused) "
                    + "or FAILED") NodeAnswer answer,
            @Schema(description = "When its oldest held entry was written, epoch milliseconds", nullable = true)
            Long earliestTimestamp,
            @Schema(description = "How many entries it holds", nullable = true) Integer heldEntries,
            @Schema(description = "How many of its entries match the filters", nullable = true) Long matched,
            @Schema(description = "When it started capturing, epoch milliseconds; a new value means it restarted",
                    nullable = true) Long capturingSince,
            @Schema(description = "The most entries its own buffer holds", nullable = true) Integer maxEntries) {
    }
}
