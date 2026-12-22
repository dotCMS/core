package com.dotcms.rest.api.v1.health;

import com.dotcms.health.model.HealthCheckSettings;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * The read-only settings of one health check in {@code GET /api/v1/health/settings}.
 */
@Schema(description = "The read-only settings of one health check")
public record HealthCheckSettingsView(
        @Schema(description = "Technical name of the check", example = "elasticsearch") String name,
        @Schema(description = "True when the check's mode is DISABLED") boolean switchedOff,
        @Schema(description = "True when the liveness probe counts the check") boolean liveness,
        @Schema(description = "True when the readiness probe counts the check") boolean readiness,
        @Schema(description = "True when failures are reported as Degraded (monitor mode)")
        boolean failuresReportedAsDegraded,
        @Schema(description = "True when failure tolerance applies") boolean toleranceEnabled,
        @Schema(description = "Seconds of failures tolerated before the check shows as Down") int toleranceSeconds,
        @Schema(description = "Failed runs in a row tolerated before the check shows as Down")
        int maxConsecutiveFailures) {

    /**
     * Builds the view of a check's settings.
     *
     * @param settings the settings
     * @return the view
     */
    public static HealthCheckSettingsView of(final HealthCheckSettings settings) {
        return new HealthCheckSettingsView(settings.name(), settings.switchedOff(), settings.liveness(),
                settings.readiness(), settings.failuresReportedAsDegraded(), settings.toleranceEnabled(),
                settings.toleranceSeconds(), settings.maxConsecutiveFailures());
    }
}
