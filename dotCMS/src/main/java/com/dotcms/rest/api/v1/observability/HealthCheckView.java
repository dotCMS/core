package com.dotcms.rest.api.v1.observability;

import com.dotcms.observability.health.CheckHealth;
import com.dotcms.observability.health.CheckStatus;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;

/**
 * One health check in {@code GET /api/v1/observability/health}. Values the check does not have yet are null.
 */
@Schema(description = "One health check: its status, last result and settings")
public record HealthCheckView(
        @Schema(description = "Technical name of the check", example = "elasticsearch") String name,
        @Schema(description = "Status of the check") CheckStatus status,
        @Schema(description = "True when a result is shown") boolean hasRun,
        @Schema(description = "Message of the last result, or null", nullable = true) String message,
        @Schema(description = "Error of the last result, or null", nullable = true) String error,
        @Schema(description = "When the check last ran (ISO-8601), or null", type = "string", format = "date-time",
                nullable = true)
        @JsonSerialize(using = ToStringSerializer.class) Instant lastChecked,
        @Schema(description = "How long the last run took in milliseconds, or null", nullable = true) Long durationMs,
        @Schema(description = "True when the liveness probe counts the check") boolean liveness,
        @Schema(description = "True when the readiness probe counts the check") boolean readiness,
        @Schema(description = "True when failures are reported as Degraded (monitor mode)")
        boolean failuresReportedAsDegraded,
        @Schema(description = "True when failure tolerance applies") boolean toleranceEnabled,
        @Schema(description = "Seconds of failures tolerated before the check shows as Down") int toleranceSeconds,
        @Schema(description = "Failed runs in a row tolerated before the check shows as Down")
        int maxConsecutiveFailures) {

    /**
     * Builds the view of a check.
     *
     * @param check the check
     * @return the view
     */
    public static HealthCheckView of(final CheckHealth check) {
        return new HealthCheckView(check.name(), check.status(), check.hasRun(), check.message(), check.error(),
                check.lastChecked(), check.durationMs(), check.liveness(), check.readiness(),
                check.failuresReportedAsDegraded(), check.toleranceEnabled(), check.toleranceSeconds(),
                check.maxConsecutiveFailures());
    }
}
