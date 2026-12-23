package com.dotcms.rest.api.v1.observability;

import com.dotcms.observability.audit.AuditAvailability;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;

/**
 * The audit stream's status as {@code GET /api/v1/observability/audit} answers it (FR-037).
 *
 * @param node         the node that built the answer
 * @param generatedAt  when the answer was built
 * @param availability whether the counts can be shown, and if not, why
 * @param written      events written since the node started, or null
 * @param dropped      events dropped since the node started, or null
 * @param failed       events that could not be written since the node started, or null
 * @param since        when counting started, or null
 */
@Schema(description = "The audit stream's written, dropped and failed counts since the node started, or why there "
        + "are none")
public record AuditStreamView(
        @Schema(description = "The node that built this answer") NodeView node,
        @Schema(description = "When this answer was built (ISO-8601)", type = "string", format = "date-time")
        @JsonSerialize(using = ToStringSerializer.class) Instant generatedAt,
        @Schema(description = "AVAILABLE when the stream is on; SWITCHED_OFF when it is off on this node; "
                + "NOT_IN_THIS_VERSION when the audit stream is not part of this release; NOT_REPORTED when the "
                + "counts could not be read") AuditAvailability availability,
        @Schema(description = "Events written since the node started; null unless AVAILABLE or SWITCHED_OFF",
                nullable = true, example = "18342") Long written,
        @Schema(description = "Events dropped since the node started; null unless AVAILABLE or SWITCHED_OFF",
                nullable = true, example = "0") Long dropped,
        @Schema(description = "Events that could not be written since the node started; null unless AVAILABLE or "
                + "SWITCHED_OFF", nullable = true, example = "3") Long failed,
        @Schema(description = "When counting started (ISO-8601); null unless AVAILABLE or SWITCHED_OFF",
                type = "string", format = "date-time", nullable = true)
        @JsonSerialize(using = ToStringSerializer.class) Instant since) {
}
