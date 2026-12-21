package com.dotcms.observability.metrics;

import java.time.Instant;

/**
 * One figure of the node, with its unit and the period it covers, or a marker that it has no
 * value. {@code value} and {@code text} are null whenever {@code state} is not OK, never 0.
 *
 * @param key the metric's key, for example {@code http.requests.perMinute}
 * @param headline whether the figure is shown on the Overview
 * @param state whether the figure has a value, and if not why
 * @param value the number, for every unit except STATE; null unless OK
 * @param text the named state, for unit STATE only; null unless OK
 * @param unit the unit of the value
 * @param period the period the value covers
 * @param intervalSeconds the real interval for LAST_INTERVAL figures, otherwise null
 * @param asOf when the health check the figure comes from last ran, for AS_OF_CHECK figures
 */
public record Metric(String key, boolean headline, MetricState state, Double value, String text,
        MetricUnit unit, MetricPeriod period, Integer intervalSeconds, Instant asOf) {

    /**
     * Builds a figure with no value.
     *
     * @param key the metric's key
     * @param headline whether the figure is shown on the Overview
     * @param state why there is no value; must not be OK
     * @param unit the unit the value would have
     * @param period the period the value would cover
     * @return the figure
     */
    static Metric without(final String key, final boolean headline, final MetricState state,
            final MetricUnit unit, final MetricPeriod period) {
        return new Metric(key, headline, state, null, null, unit, period, null, null);
    }

    /**
     * Returns a copy of this figure with the interval it covers.
     *
     * @param seconds the interval in seconds
     * @return the copy
     */
    Metric withInterval(final int seconds) {
        return new Metric(key, headline, state, value, text, unit, period, seconds, asOf);
    }

    /**
     * Returns a copy of this figure stating when its health check last ran.
     *
     * @param checkedAt when the check ran
     * @return the copy
     */
    Metric withAsOf(final Instant checkedAt) {
        return new Metric(key, headline, state, value, text, unit, period, intervalSeconds, checkedAt);
    }
}
