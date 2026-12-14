package com.dotcms.content.index.domain;

import com.fasterxml.jackson.annotation.JsonIgnore;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jetbrains.annotations.NotNull;

/**
 * The aggregations of a search in the shape Elasticsearch's {@code Aggregations} had, for the
 * responses {@code $estool.esSearch} and {@code $estool.esRaw} hand to templates on the compatibility
 * path (#39024).
 *
 * <p>It is deliberately <b>not</b> a {@link Map}. {@code $json.generate(...)} prints a map through
 * its entries but any other object through its getters, and templates written against Elasticsearch
 * read the result as {@code aggregations.get("asMap").<name>}. Printed through its getters, this
 * class gives {@code {"asMap": {...}, "fragment": true}}, as Elasticsearch did.</p>
 *
 * <p>Only {@link #getAsMap()} and {@link #isFragment()} are bean getters; every other member is named
 * so that it adds no key to what {@code $json.generate} prints.</p>
 */
public final class LegacyAggregations implements SearchAggregations {

    private final Map<String, Aggregation> aggregations;

    /**
     * Wraps the aggregations without copying them, so the order is the order the engine returned.
     *
     * @param aggregations the aggregations by name; {@code null} means none
     */
    LegacyAggregations(final Map<String, Aggregation> aggregations) {
        this.aggregations = aggregations == null
                ? Collections.emptyMap()
                : Collections.unmodifiableMap(aggregations);
    }

    @Override
    public Aggregation get(final String name) {
        return aggregations.get(name);
    }

    @Override
    public Map<String, Aggregation> getAsMap() {
        return aggregations;
    }

    @Override
    public Set<String> keySet() {
        return aggregations.keySet();
    }

    @Override
    public int size() {
        return aggregations.size();
    }

    /**
     * Whether the search returned no aggregations. Hidden from {@code $json.generate}, which would
     * otherwise print it as an {@code "empty"} key that Elasticsearch's {@code Aggregations} never had.
     *
     * @return {@code true} when there are none
     */
    @JsonIgnore
    @Override
    public boolean isEmpty() {
        return aggregations.isEmpty();
    }

    /**
     * The aggregations in order, for templates that read {@code $aggs.asList} as a property. Kept
     * from {@link AggregationMap#getAsList()}, which the compatibility path returned before (#38969);
     * hidden from {@code $json.generate}, which would otherwise print an {@code asList} key that
     * Elasticsearch's {@code Aggregations} never had.
     *
     * @return the aggregations as a list
     */
    @JsonIgnore
    public List<Aggregation> getAsList() {
        return asList();
    }

    /**
     * Mirrors {@code ToXContentFragment#isFragment()} of Elasticsearch's {@code Aggregations}, which
     * {@code $json.generate} printed as {@code "fragment": true}.
     *
     * @return always {@code true}
     */
    public boolean isFragment() {
        return true;
    }

    /** Iterates the aggregations in order: {@code #foreach($agg in $aggs)}. */
    @Override
    public @NotNull Iterator<Aggregation> iterator() {
        return aggregations.values().iterator();
    }

    /**
     * Two views are equal when they hold equal aggregations under the same names.
     *
     * @param other the object to compare with
     * @return whether {@code other} is a {@link LegacyAggregations} with the same aggregations
     */
    @Override
    public boolean equals(final Object other) {
        return other instanceof LegacyAggregations
                && aggregations.equals(((LegacyAggregations) other).aggregations);
    }

    @Override
    public int hashCode() {
        return aggregations.hashCode();
    }

    @Override
    public String toString() {
        return "LegacyAggregations" + aggregations;
    }
}
