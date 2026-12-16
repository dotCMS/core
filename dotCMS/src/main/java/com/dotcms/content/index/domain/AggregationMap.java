package com.dotcms.content.index.domain;

import com.dotmarketing.util.json.JSONObject;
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
 * by aggregation name, as before (#36435), and the printed object also answers {@code get("asMap")}
 * with itself, without printing an {@code asMap} key, so those same templates keep working when
 * {@code esSearch} is renamed to {@code search}. Jackson and Velocity see the same map in both
 * cases.</p>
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
     * aggregation in its Elasticsearch shape too. Any other map prints its entries keyed by name,
     * exactly as before, into an object that also answers {@code get("asMap")} with itself (see
     * {@link AsMapAliasJSONObject}).
     *
     * @return the Elasticsearch-shaped value for the legacy view, otherwise the entries keyed by name
     */
    @Override
    public Object toJSONOverride() {
        if (!legacyJson) {
            final AsMapAliasJSONObject json = new AsMapAliasJSONObject();
            // putAll wraps each aggregation the same way new JSONObject(this) did
            json.putAll(aggregations);
            return json;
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

    /**
     * The JSON object {@code $json.generate} builds for the neutral aggregations. It holds and prints
     * exactly the aggregations keyed by name; the only difference from a plain {@link JSONObject} is
     * that reading the key {@code asMap} when there is no such key answers this same object. So a
     * template written for Elasticsearch, {@code $results.aggregations.get("asMap").by_folder.buckets},
     * reads the same aggregations as {@code $results.aggregations.by_folder.buckets}, while the printed
     * text, {@code keySet()}, {@code has("asMap")} and {@code containsKey("asMap")} show no
     * {@code asMap} key. A real aggregation stored under {@code asMap} is answered instead.
     */
    private static final class AsMapAliasJSONObject extends JSONObject {

        private static final long serialVersionUID = 1L;

        private static final String AS_MAP = "asMap";

        /**
         * Whether {@code key} is the alias rather than a key this object holds.
         *
         * @param key the key being read
         * @return {@code true} when {@code key} is {@code asMap} and no aggregation has that name
         */
        private boolean isAlias(final Object key) {
            return AS_MAP.equals(key) && !containsKey(key);
        }

        /**
         * The value under {@code key}, or this object for the {@code asMap} alias. Velocity calls this
         * overload for {@code $obj.get("asMap")}, since its argument is a String.
         *
         * @param key the key to read
         * @return the value, this object for the alias, or {@code null} when there is none
         */
        @Override
        public Object get(final String key) {
            return isAlias(key) ? this : super.get(key);
        }

        /**
         * The value under {@code key}, or this object for the {@code asMap} alias. Velocity calls this
         * overload for property reads such as {@code $obj.by_folder}, and Java code holding the object
         * as a {@link Map} calls it too.
         *
         * @param key the key to read
         * @return the value, this object for the alias, or {@code null} when there is none
         */
        @Override
        public Object get(final Object key) {
            return isAlias(key) ? this : super.get(key);
        }
    }
}
