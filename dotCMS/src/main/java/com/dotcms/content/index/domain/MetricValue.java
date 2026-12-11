package com.dotcms.content.index.domain;

import javax.annotation.Nullable;

/**
 * The single value of a metric aggregation (avg, sum, min, max, cardinality, value_count). Counts
 * (cardinality, value_count) are kept as {@link Long}, the others as {@link Double}, matching the
 * type Elasticsearch's {@code getValue()} returned (#38766).
 *
 * @param getValue         the value, or {@code null} when no document had the field
 * @param getValueAsString the engine's formatted value, or {@code null} when not reported
 */
public record MetricValue(
        @Nullable Number getValue,
        @Nullable String getValueAsString) {
}
