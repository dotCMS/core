package com.dotcms.rest.api.v1.observability;

import com.dotcms.observability.metrics.MetricsCollection;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;

/**
 * The node's key figures for the Metrics section.
 *
 * @param node                 the node that built the answer
 * @param generatedAt          when the answer was built
 * @param collection           whether metrics collection is switched on
 * @param configurationManaged whether the portlet should say to contact dotCMS support instead of
 *                             how to switch collection on
 * @param metrics              the figures, in display order
 */
@Schema(description = "The node's key figures")
public record MetricsView(
        @Schema(description = "The node that built this answer") NodeView node,
        @Schema(description = "When the answer was built, server time")
        @JsonSerialize(using = ToStringSerializer.class) Instant generatedAt,
        @Schema(description = "Whether metrics collection is switched on; when SWITCHED_OFF only the figures "
                + "from health checks are listed") MetricsCollection collection,
        @Schema(description = "Whether the installation's configuration is managed, so the administrator "
                + "should contact dotCMS support to switch collection on") boolean configurationManaged,
        @Schema(description = "The figures, in display order") List<MetricView> metrics) {
}
