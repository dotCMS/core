package com.dotcms.rest.api.v1.observability;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;

/**
 * The outcome of {@code POST /api/v1/observability/health/rerun}.
 *
 * @param requestedAt when the re-run was asked for
 * @param completed   false when the wait ran out before every check had a new result
 */
@Schema(description = "When the re-run was asked for and whether it completed within the wait")
public record RerunView(
        @Schema(description = "When the re-run was asked for (ISO-8601)", type = "string", format = "date-time")
        @JsonSerialize(using = ToStringSerializer.class) Instant requestedAt,
        @Schema(description = "False when the wait ran out; the checks then show the results they have")
        boolean completed) {
}
