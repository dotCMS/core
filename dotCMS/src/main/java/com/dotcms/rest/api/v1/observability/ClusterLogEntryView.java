package com.dotcms.rest.api.v1.observability;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * One held log entry of one node, labelled with that node, in the all-nodes view.
 *
 * @param seq the entry's sequence number on its node
 * @param timestamp when it was written, in epoch milliseconds
 * @param level the level name
 * @param logger the logger name; empty for the root logger
 * @param thread the thread that wrote it
 * @param message the formatted message
 * @param thrown the stack trace with causes, or {@code null}
 * @param messageTruncated whether the message was cut at 10,000 characters
 * @param thrownTruncated whether the stack trace was cut at 10,000 characters
 * @param serverId the server id of the node that wrote it
 * @param nodeName the readable name of the node that wrote it
 */
@Schema(description = "One held log entry, labelled with the node that wrote it")
public record ClusterLogEntryView(
        @Schema(description = "Sequence number on its node", example = "81234") long seq,
        @Schema(description = "When it was written, epoch milliseconds", example = "1796824801512") long timestamp,
        @Schema(description = "Level", example = "ERROR") String level,
        @Schema(description = "Logger name; empty for the root logger", example = "com.example.Auth") String logger,
        @Schema(description = "Thread that wrote it", example = "http-nio-8080-exec-7") String thread,
        @Schema(description = "Formatted message, possibly over several lines") String message,
        @Schema(description = "Stack trace with causes, or null", nullable = true) String thrown,
        @Schema(description = "Whether the message was cut at 10,000 characters") boolean messageTruncated,
        @Schema(description = "Whether the stack trace was cut at 10,000 characters") boolean thrownTruncated,
        @Schema(description = "Server id of the node that wrote it", example = "a1b2c3d4") String serverId,
        @Schema(description = "Readable name of the node that wrote it", example = "dotcms-node-1")
        String nodeName) {

    /**
     * Labels a node's entry with that node.
     *
     * @param entry the entry
     * @param serverId the node's server id
     * @param nodeName the node's readable name
     * @return the labelled entry
     */
    static ClusterLogEntryView of(final LogEntryView entry, final String serverId, final String nodeName) {
        return new ClusterLogEntryView(entry.seq(), entry.timestamp(), entry.level(), entry.logger(), entry.thread(),
                entry.message(), entry.thrown(), entry.messageTruncated(), entry.thrownTruncated(), serverId,
                nodeName);
    }
}
