package com.dotcms.content.index.domain;

import java.util.AbstractMap;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The aggregations of a search, keyed by name, as templates read them. It is a plain read-only map
 * ({@code $aggs.content_types}, {@code $aggs.get("content_types")}, iterating yields the
 * aggregations) that also answers the views Elasticsearch's {@code Aggregations} offered:
 * {@code asMap}, {@code getAsMap()}, {@code asList()} (#38914).
 *
 * <p>It wraps the map it is given without copying it, so the order is the order the engine
 * returned.</p>
 *
 * <p>Being a {@link Map}, {@code $json.generate} prints it by its entries
 * ({@code aggregations.<name>}). The view {@code $estool.esSearch} / {@code esRaw} hand to templates
 * is {@link LegacyAggregations} instead, which is not a map (#39024).</p>
 */
public final class AggregationMap extends AbstractMap<String, Aggregation> implements SearchAggregations {

    private final Map<String, Aggregation> aggregations;

    private AggregationMap(final Map<String, Aggregation> aggregations) {
        this.aggregations = Collections.unmodifiableMap(aggregations);
    }

    /**
     * Wraps {@code aggregations}, or returns it as it is when it already is an {@link AggregationMap}.
     *
     * @param aggregations the aggregations by name; {@code null} means none
     * @return the read-only view
     */
    public static AggregationMap of(final Map<String, Aggregation> aggregations) {
        if (aggregations instanceof AggregationMap) {
            return (AggregationMap) aggregations;
        }
        return new AggregationMap(aggregations == null ? Map.of() : aggregations);
    }

    @Override
    public Set<Entry<String, Aggregation>> entrySet() {
        return aggregations.entrySet();
    }

    @Override
    public Aggregation get(final Object name) {
        return aggregations.get(name);
    }

    /**
     * Finds an aggregation by its name; the typed form of {@link #get(Object)}.
     *
     * @param name the name the query gave the aggregation
     * @return the aggregation, or {@code null} when the search returned none with that name
     */
    @Override
    public Aggregation get(final String name) {
        return aggregations.get(name);
    }

    /** Iterates the aggregations in order, as iterating the map's values does. */
    @Override
    public Iterator<Aggregation> iterator() {
        return aggregations.values().iterator();
    }

    @Override
    public boolean containsKey(final Object name) {
        return aggregations.containsKey(name);
    }

    @Override
    public int size() {
        return aggregations.size();
    }

    /** @return this map, as {@code $aggs.asMap} read it on Elasticsearch */
    public Map<String, Aggregation> getAsMap() {
        return this;
    }

    /** @return this map, as {@code $aggs.asMap()} read it on Elasticsearch */
    public Map<String, Aggregation> asMap() {
        return this;
    }

    /** @return the aggregations in order, as {@code $aggs.asList()} read them on Elasticsearch */
    public List<Aggregation> asList() {
        return List.copyOf(aggregations.values());
    }

    /** @return the aggregations in order */
    public List<Aggregation> getAsList() {
        return asList();
    }
}
