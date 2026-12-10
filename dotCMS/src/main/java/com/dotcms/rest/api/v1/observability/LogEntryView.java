package com.dotcms.rest.api.v1.observability;

import com.dotcms.observability.logviewer.LogEntry;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * One held log entry, with its text exactly as captured.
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
 */
@Schema(description = "One held log entry, with its text exactly as captured")
public record LogEntryView(
        @Schema(description = "Sequence number on its node, strictly increasing", example = "81234") long seq,
        @Schema(description = "When it was written, epoch milliseconds", example = "1796824801512") long timestamp,
        @Schema(description = "Level", example = "ERROR") String level,
        @Schema(description = "Logger name; empty for the root logger", example = "com.example.Auth") String logger,
        @Schema(description = "Thread that wrote it", example = "http-nio-8080-exec-7") String thread,
        @Schema(description = "Formatted message, possibly over several lines") String message,
        @Schema(description = "Stack trace with causes, or null", nullable = true) String thrown,
        @Schema(description = "Whether the message was cut at 10,000 characters") boolean messageTruncated,
        @Schema(description = "Whether the stack trace was cut at 10,000 characters") boolean thrownTruncated) {

    /**
     * Makes the view of a held entry.
     *
     * @param entry the entry
     * @return its view
     */
    public static LogEntryView of(final LogEntry entry) {
        return new LogEntryView(entry.seq(), entry.timeMillis(), entry.level(), entry.logger(), entry.thread(),
                entry.message(), entry.thrown(), entry.messageTruncated(), entry.thrownTruncated());
    }
}
