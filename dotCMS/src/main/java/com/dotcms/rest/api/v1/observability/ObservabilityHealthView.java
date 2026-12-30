package com.dotcms.rest.api.v1.observability;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;

/**
 * The node's health as {@code GET /api/v1/observability/health} and {@code POST .../health/rerun} answer it.
 *
 * @param node        the node that built the answer
 * @param generatedAt when the answer was built
 * @param overall     the overall status and counts
 * @param checks      every check, most serious first, then by name
 * @param rerun       the re-run outcome; only present in the re-run's answer
 */
@Schema(description = "The node's health: the node, when the answer was built, the overall status and every check")
public record ObservabilityHealthView(
        @Schema(description = "The node that built this answer") NodeView node,
        @Schema(description = "When this answer was built (ISO-8601)", type = "string", format = "date-time")
        @JsonSerialize(using = ToStringSerializer.class) Instant generatedAt,
        @Schema(description = "The overall status and counts") OverallHealthView overall,
        @Schema(description = "Every check, most serious first, then by name") List<HealthCheckView> checks,
        @Schema(description = "The re-run outcome; only present in the answer to a re-run", nullable = true)
        @JsonInclude(JsonInclude.Include.NON_NULL) RerunView rerun) {
}
