package com.dotcms.content.index.domain;

import java.util.LinkedHashMap;

/**
 * An aggregation tree built by {@link Aggregation#withLegacyBucketKeys(java.util.Map)}: the plain
 * ordered map of aggregations by name, marked so that {@link SearchAggregations#of(java.util.Map)}
 * exposes it as {@link LegacyAggregations} (#39024).
 *
 * <p>The mark is the type itself. It travels with the tree through the records that hold it
 * ({@link ContentSearchResponse}, {@link AggregationBucket}), which keep the map they are given
 * without copying it. As a map it is otherwise an ordinary {@link LinkedHashMap}: Jackson writes it,
 * and {@code equals} compares it, like any other.</p>
 */
final class LegacyAggregationTree extends LinkedHashMap<String, Aggregation> {

    private static final long serialVersionUID = 1L;
}
