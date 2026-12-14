package com.dotcms.content.index.domain;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The aggregations of a search, keyed by name, as templates and Java callers read them.
 *
 * <p>Two views implement it, and they differ only in what {@code $json.generate(...)} prints:</p>
 * <ul>
 *   <li>{@link AggregationMap} — a read-only {@link Map}. {@code $json.generate} prints its entries,
 *       so the aggregations appear by name ({@code aggregations.<name>}). This is the view of
 *       {@code $estool.search}, {@code $estool.raw}, {@code $dotcontent} and Site Search.</li>
 *   <li>{@link LegacyAggregations} — not a {@link Map}, like Elasticsearch's {@code Aggregations}.
 *       {@code $json.generate} prints it through its getters, so the aggregations appear under
 *       {@code asMap} ({@code aggregations.asMap.<name>}). This is the view
 *       {@code $estool.esSearch} and {@code $estool.esRaw} hand to templates on the compatibility
 *       path (#39024).</li>
 * </ul>
 *
 * <p>Read directly, both answer the same members: {@code $aggs.<name>}, {@code $aggs.get("<name>")},
 * {@code $aggs.asMap}, {@code $aggs.asMap()}, {@code $aggs.asList()} and {@code #foreach} over the
 * aggregations.</p>
 */
public interface SearchAggregations extends Iterable<Aggregation> {

    /**
     * Wraps an aggregation tree in the view it calls for: the legacy view when the tree was built by
     * {@link Aggregation#withLegacyBucketKeys(Map)}, the map view otherwise.
     *
     * @param aggregations the aggregations by name; {@code null} means none
     * @return the view of the aggregations
     */
    static SearchAggregations of(final Map<String, Aggregation> aggregations) {
        if (aggregations instanceof LegacyAggregationTree) {
            return new LegacyAggregations(aggregations);
        }
        return AggregationMap.of(aggregations);
    }

    /**
     * Finds an aggregation by its name.
     *
     * @param name the name the query gave the aggregation
     * @return the aggregation, or {@code null} when the search returned none with that name
     */
    Aggregation get(String name);

    /**
     * The aggregations keyed by name, in the order the engine returned them. Velocity reads it as
     * {@code $aggs.asMap}, as it did on Elasticsearch.
     *
     * @return a read-only map of the aggregations by name
     */
    Map<String, Aggregation> getAsMap();

    /**
     * Same as {@link #getAsMap()}, for templates that call {@code $aggs.asMap()}.
     *
     * @return a read-only map of the aggregations by name
     */
    default Map<String, Aggregation> asMap() {
        return getAsMap();
    }

    /**
     * The aggregations in the order the engine returned them, for templates that call
     * {@code $aggs.asList()}.
     *
     * @return the aggregations as a list
     */
    default List<Aggregation> asList() {
        return List.copyOf(getAsMap().values());
    }

    /**
     * The names of the aggregations, in the order the engine returned them.
     *
     * @return the aggregation names
     */
    Set<String> keySet();

    /**
     * How many aggregations the search returned.
     *
     * @return the number of aggregations
     */
    int size();

    /**
     * Whether the search returned no aggregations.
     *
     * @return {@code true} when there are none
     */
    boolean isEmpty();
}
