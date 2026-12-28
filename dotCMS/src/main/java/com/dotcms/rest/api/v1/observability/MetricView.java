package com.dotcms.rest.api.v1.observability;

import com.dotcms.observability.metrics.Metric;
import com.dotcms.observability.metrics.MetricPeriod;
import com.dotcms.observability.metrics.MetricState;
import com.dotcms.observability.metrics.MetricUnit;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;

/**
 * One figure of the node, with its unit and the period it covers. {@code value} and {@code text}
 * are null whenever {@code state} is not OK, never 0.
 *
 * @param key             the metric's key
 * @param headline        whether the figure is shown on the Overview
 * @param state           whether the figure has a value, and if not why
 * @param value           the number; null for unit STATE and whenever the state is not OK
 * @param text            the named state for unit STATE; otherwise null
 * @param unit            the unit of the value
 * @param period          the period the value covers
 * @param intervalSeconds the real interval for LAST_INTERVAL figures
 * @param asOf            when the health check behind an AS_OF_CHECK figure last ran
 */
@Schema(description = "One figure of the node, or a marker that it is not reported")
public record MetricView(
        @Schema(description = "Metric key", example = "http.requests.perMinute") String key,
        @Schema(description = "Whether the figure is a headline figure shown on the Overview") boolean headline,
        @Schema(description = "OK, or why there is no value") MetricState state,
        @Schema(description = "The value; null unless state is OK, never 0 in place of a missing value",
                nullable = true, example = "604.2") Double value,
        @Schema(description = "The named state for unit STATE, for example GREEN; null otherwise",
                nullable = true) String text,
        @Schema(description = "Unit of the value") MetricUnit unit,
        @Schema(description = "Period the value covers") MetricPeriod period,
        @Schema(description = "Real interval in seconds for LAST_INTERVAL figures, normally 60 to 65",
                nullable = true, example = "62") Integer intervalSeconds,
        @Schema(description = "When the health check behind an AS_OF_CHECK figure last ran",
                nullable = true)
        @JsonSerialize(using = ToStringSerializer.class) Instant asOf) {

    /**
     * Builds the view of one figure.
     *
     * @param metric the figure
     * @return the view
     */
    public static MetricView of(final Metric metric) {
        return new MetricView(metric.key(), metric.headline(), metric.state(), metric.value(), metric.text(),
                metric.unit(), metric.period(), metric.intervalSeconds(), metric.asOf());
    }
}
