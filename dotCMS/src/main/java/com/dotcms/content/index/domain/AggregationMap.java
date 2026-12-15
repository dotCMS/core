package com.dotcms.content.index.domain;

import com.dotmarketing.util.json.JSONOverride;
import java.util.AbstractMap;
import java.util.Collections;
import java.util.LinkedHashMap;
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
 * <p>The map {@code $estool.esSearch} and {@code $estool.esRaw} hand to templates (the legacy view,
 * see {@link ContentSearchResponse#withLegacyBucketKeys()}) also prints through
 * {@code $json.generate(...)} the way Elasticsearch's {@code Aggregations} printed:
 * {@code {"asMap": {<name>: ...}, "fragment": true}}, so templates that read
 * {@code .aggregations.get("asMap")} keep working (#39024). Every other map prints its entries, keyed
 * by aggregation name, as before (#36435). Jackson and Velocity see the same map in both cases.</p>
 */
public final class AggregationMap extends AbstractMap<String, Aggregation> implements JSONOverride {

    private final Map<String, Aggregation> aggregations;
    private final boolean legacyJson;

    /**
     * Wraps {@code aggregations} read-only.
     *
     * @param aggregations the aggregations by name
     * @param legacyJson   whether {@code $json.generate} prints it as Elasticsearch's
     *                     {@code Aggregations} printed
     */
    private AggregationMap(final Map<String, Aggregation> aggregations, final boolean legacyJson) {
        this.aggregations = Collections.unmodifiableMap(aggregations);
        this.legacyJson = legacyJson;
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
        return new AggregationMap(aggregations == null ? Map.of() : aggregations, false);
    }

    /**
     * Wraps {@code aggregations} as the legacy view {@code $estool.esSearch} and {@code esRaw} hand to
     * templates: the same read-only map, printed by {@code $json.generate} as Elasticsearch's
     * {@code Aggregations} printed (#39024).
     *
     * @param aggregations the aggregations by name, already in their legacy view
     * @return the read-only legacy view
     */
    static AggregationMap legacyOf(final Map<String, Aggregation> aggregations) {
        return new AggregationMap(aggregations == null ? Map.of() : aggregations, true);
    }

    /**
     * What {@code $json.generate} prints for this map. The legacy view prints as Elasticsearch's
     * {@code Aggregations} did, {@code {"asMap": {<name>: <aggregation>}, "fragment": true}}, each
     * aggregation in its Elasticsearch shape too; any other map prints as itself, keyed by name.
     *
     * @return the Elasticsearch-shaped value for the legacy view, otherwise this map
     */
    @Override
    public Object toJSONOverride() {
        if (!legacyJson) {
            return this;
        }
        final Map<String, Object> asMap = new LinkedHashMap<>();
        aggregations.forEach((name, aggregation) -> asMap.put(name, aggregation.legacyJsonOverride()));
        final Map<String, Object> shape = new LinkedHashMap<>();
        shape.put("asMap", asMap);
        shape.put("fragment", true);
        return shape;
    }

    @Override
    public Set<Entry<String, Aggregation>> entrySet() {
        return aggregations.entrySet();
    }

    @Override
    public Aggregation get(final Object name) {
        return aggregations.get(name);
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
