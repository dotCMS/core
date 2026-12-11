package com.dotcms.rest.api.v1.observability;

import com.dotcms.observability.health.CheckStatus;
import com.dotcms.observability.health.OverallHealth;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * The node's overall health in {@code GET /api/v1/observability/health}.
 */
@Schema(description = "The node's overall health")
public record OverallHealthView(
        @Schema(description = "Most serious status among switched-on checks; UNKNOWN when none is switched on")
        CheckStatus status,
        @Schema(description = "Checks that are switched on") int switchedOnCount,
        @Schema(description = "Switched-on checks that are not UP") int attentionCount,
        @Schema(description = "Checks that are switched off") int switchedOffCount) {

    /**
     * Builds the view of the overall health.
     *
     * @param overall the overall health
     * @return the view
     */
    public static OverallHealthView of(final OverallHealth overall) {
        return new OverallHealthView(overall.status(), overall.switchedOnCount(), overall.attentionCount(),
                overall.switchedOffCount());
    }
}
