package com.dotcms.content.index.domain;

import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import javax.annotation.Nullable;
import org.jetbrains.annotations.NotNull;

/**
 * Vendor-neutral representation of a single named aggregation result.
 *
 * <p>Mirrors the shape that Velocity templates relied on before the Elasticsearch → OpenSearch
 * migration, where {@code $results.aggregations.<name>} returned an
 * {@code org.elasticsearch.search.aggregations.Aggregation}. Templates then walked
 * {@code .buckets} (for {@code terms} aggregations) or {@code .getHits().getHits()} (for the
 * {@code top_hits} metric aggregation).</p>
 *
 * <p>The set of aggregations is exposed as a plain {@code Map<String, Aggregation>} (Velocity
 * resolves {@code $aggregations.content_types} through {@code Map#get}), so this is the only new
 * type required — there is no separate container class. Use {@link #from(org.elasticsearch.search.aggregations.Aggregations)}
 * / {@link #fromOS(Map)} to build that map from a vendor response.</p>
 *
 * <p>The components are named {@code getName} / {@code getType} / {@code getBuckets} / {@code getHits}
 * / {@code getMetadata} so the canonical record accessors are bean-style; this keeps
 * {@code $results.aggregations.<name>.buckets} (property access, resolved via {@code getBuckets()})
 * working from Velocity.</p>
 *
 * <p>Factory methods are the only places where vendor imports are allowed in this file.</p>
 *
 * @param getName     the aggregation name as declared in the query (e.g. {@code content_types})
 * @param getType     the vendor-reported aggregation type (e.g. {@code sterms}, {@code lterms},
 *                    {@code top_hits}); defaults to {@code unknown}
 * @param getBuckets  buckets for multi-bucket ({@code terms}) aggregations; empty for metric aggregations
 * @param getHits     hits for the {@code top_hits} metric aggregation; {@code null} for other types
 * @param getMetadata the optional {@code meta} object attached to the aggregation in the query;
 *                    mirrors {@code org.elasticsearch.search.aggregations.Aggregation#getMetadata()}
 *                    (and OpenSearch's {@code Aggregate#meta()}) so it survives a rollback to the ES
 *                    type, which exposes the same accessor; {@code null} when no {@code meta} was set
 * @see AggregationBucket
 */
// The captured metric (#38766) and the wire-hidden marker are kept out of the neutral Jackson JSON;
// their getters are @JsonIgnore'd so $json.generate does not print them either (#38914).
@com.fasterxml.jackson.annotation.JsonIgnoreProperties({"metric", "wireHidden", "value", "valueAsString"})
public record Aggregation(
        String getName,
        String getType,
        List<AggregationBucket> getBuckets,
        @Nullable SearchHits getHits,
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
        @Nullable Map<String, Object> getMetadata,
        @com.fasterxml.jackson.annotation.JsonProperty("metric") @Nullable MetricValue getMetric,
        @com.fasterxml.jackson.annotation.JsonProperty("wireHidden") boolean isWireHidden) implements Iterable<AggregationBucket> {

    /**
     * Canonical constructor. {@code getType} defaults to {@code "unknown"} and {@code getBuckets}
     * to an empty list when {@code null} (mirrors the previous Immutables defaults). An empty
     * {@code getMetadata} becomes {@code null}: Elasticsearch returns {@code null} when the query
     * set no {@code meta}, and Velocity templates written for it print and branch on that
     * ({@code $!agg.metadata} prints nothing, {@code #if($agg.metadata)} is false).
     */
    public Aggregation {
        getType = getType == null ? "unknown" : getType;
        getBuckets = getBuckets == null ? Collections.emptyList() : getBuckets;
        getMetadata = getMetadata == null || getMetadata.isEmpty() ? null : getMetadata;
    }

    /**
     * The constructor as it was before metric values were captured, kept so code compiled against it
     * keeps working; there is no metric value and the aggregation is not hidden.
     *
     * @param getName     the aggregation name
     * @param getType     the vendor-reported type
     * @param getBuckets  the buckets
     * @param getHits     the top-hits hits, or {@code null}
     * @param getMetadata the {@code meta} object from the query
     */
    public Aggregation(final String getName, final String getType,
            final List<AggregationBucket> getBuckets, @Nullable final SearchHits getHits,
            final Map<String, Object> getMetadata) {
        this(getName, getType, getBuckets, getHits, getMetadata, null, false);
    }

    /**
     * Engine-specific metric value, read by templates as {@code $agg.metric}. Hidden from
     * {@code $json.generate} so its output does not gain keys (#38914).
     *
     * @return the metric value, or {@code null} for non-metric aggregations
     */
    @Override
    @com.fasterxml.jackson.annotation.JsonIgnore
    public @Nullable MetricValue getMetric() {
        return getMetric;
    }

    /**
     * Whether the raw search endpoint must leave this aggregation out. Hidden from
     * {@code $json.generate} so its output does not gain keys (#38914).
     *
     * @return {@code true} for OpenSearch metric aggregations
     */
    @Override
    @com.fasterxml.jackson.annotation.JsonIgnore
    public boolean isWireHidden() {
        return isWireHidden;
    }

    /**
     * The value of a metric aggregation, read in templates as {@code $agg.value}: a {@link Long} for
     * cardinality and value_count, a {@link Double} for the others.
     *
     * @return the value, or {@code null} for non-metric aggregations or when there is no value
     */
    @Nullable
    @com.fasterxml.jackson.annotation.JsonIgnore
    public Number getValue() {
        return getMetric == null ? null : getMetric.getValue();
    }

    /**
     * The formatted value of a metric aggregation, read in templates as {@code $agg.valueAsString}.
     *
     * <p>The engine's own text when it sent one. OpenSearch sends it only when the query asks for a
     * {@code format}, while Elasticsearch always had one, built from the value as a {@code double}
     * ({@code 1.0}, and {@code 5.0} for a count). When it is missing it is built the same way here,
     * so the template prints what it printed on Elasticsearch; the captured value stays
     * {@code null} (#38914).</p>
     *
     * @return the formatted value, or {@code null} for non-metric aggregations or when there is no value
     */
    @Nullable
    @com.fasterxml.jackson.annotation.JsonIgnore
    public String getValueAsString() {
        if (getMetric == null) {
            return null;
        }
        if (getMetric.getValueAsString() != null) {
            return getMetric.getValueAsString();
        }
        final Number value = getMetric.getValue();
        return value == null ? null : String.valueOf(value.doubleValue());
    }

    /**
     * The value of a metric aggregation as a {@code double}, as Elasticsearch's
     * {@code SingleValue.value()} returned it (#38914).
     *
     * @return the value, or {@code NaN} when there is none
     */
    public double value() {
        final Number value = getValue();
        return value == null ? Double.NaN : value.doubleValue();
    }

    /**
     * The bucket with the given key, as Elasticsearch's {@code Terms.getBucketByKey} (#38914).
     *
     * @param key the bucket key
     * @return the bucket, or {@code null} when there is none with that key
     */
    @Nullable
    public AggregationBucket getBucketByKey(final String key) {
        for (final AggregationBucket bucket : getBuckets) {
            if (bucket.getKey() != null && bucket.getKey().equals(key)) {
                return bucket;
            }
        }
        return null;
    }

    /** Iterate the buckets directly: {@code #foreach($bucket in $agg)}. */
    @Override
    public @NotNull Iterator<AggregationBucket> iterator() {
        return getBuckets().iterator();
    }

    /**
     * This aggregation with its buckets, nested ones included, in the legacy view that
     * {@code $estool.esSearch}/{@code esRaw} hand to templates; see
     * {@link AggregationBucket#withLegacyKeyAsString()}. This aggregation is not changed.
     *
     * @return the legacy view of this aggregation
     */
    public Aggregation withLegacyBucketKeys() {
        return new Aggregation(getName, getType,
                getBuckets.stream().map(AggregationBucket::withLegacyKeyAsString).toList(),
                getHits, getMetadata, getMetric, isWireHidden);
    }

    /**
     * This aggregation as {@code $json.generate} printed Elasticsearch's aggregation, for the legacy
     * view of {@link AggregationMap} (#39024): name, type, metadata and {@code "fragment": true},
     * plus the hits of a {@code top_hits}, the value and formatted value of a metric, or else the
     * buckets (each printing as Elasticsearch's bucket, see {@link AggregationBucket#toJSONOverride()}).
     * The error bounds Elasticsearch printed for terms aggregations are not captured and not printed.
     *
     * @return the Elasticsearch-shaped value to print
     */
    Map<String, Object> legacyJsonOverride() {
        final Map<String, Object> shape = new LinkedHashMap<>();
        shape.put("name", getName);
        shape.put("type", getType);
        shape.put("metadata", getMetadata);
        if (getHits != null) {
            shape.put("hits", getHits);
        } else if (getMetric != null) {
            shape.put("value", getValue());
            shape.put("valueAsString", getValueAsString());
        } else {
            shape.put("buckets", getBuckets);
        }
        shape.put("fragment", true);
        return shape;
    }

    /**
     * Applies {@link #withLegacyBucketKeys()} to every aggregation of a tree, keeping the order and
     * the names. The given map is not changed.
     *
     * @param aggregations the aggregation tree
     * @return a new tree holding the legacy view of each aggregation
     */
    public static Map<String, Aggregation> withLegacyBucketKeys(final Map<String, Aggregation> aggregations) {
        final Map<String, Aggregation> legacy = new java.util.LinkedHashMap<>();
        aggregations.forEach((name, aggregation) -> legacy.put(name, aggregation.withLegacyBucketKeys()));
        return legacy;
    }

    public static Builder builder() {
        return new Builder();
    }

    // -------------------------------------------------------------------------
    // ES factories
    // -------------------------------------------------------------------------

    /** Maps the full set of Elasticsearch aggregations to a {@code name -> Aggregation} map. */
    public static Map<String, Aggregation> from(
            final org.elasticsearch.search.aggregations.Aggregations esAggs) {
        if (esAggs == null) {
            return Collections.emptyMap();
        }
        final Map<String, Aggregation> map = new LinkedHashMap<>();
        for (final org.elasticsearch.search.aggregations.Aggregation agg : esAggs.asList()) {
            map.put(agg.getName(), fromSingle(agg));
        }
        return map;
    }

    private static Aggregation fromSingle(final org.elasticsearch.search.aggregations.Aggregation esAgg) {
        final Builder builder = builder()
                .name(esAgg.getName())
                .type(esAgg.getType())
                .metadata(esAgg.getMetadata());

        if (esAgg instanceof org.elasticsearch.search.aggregations.bucket.terms.Terms) {
            final org.elasticsearch.search.aggregations.bucket.terms.Terms terms =
                    (org.elasticsearch.search.aggregations.bucket.terms.Terms) esAgg;
            builder.buckets(terms.getBuckets().stream()
                    .map(AggregationBucket::from)
                    .collect(Collectors.toList()));
        } else if (esAgg instanceof org.elasticsearch.search.aggregations.bucket.histogram.Histogram) {
            final org.elasticsearch.search.aggregations.bucket.histogram.Histogram histogram =
                    (org.elasticsearch.search.aggregations.bucket.histogram.Histogram) esAgg;
            builder.buckets(histogram.getBuckets().stream()
                    .map(AggregationBucket::fromHistogram)
                    .collect(Collectors.toList()));
        } else if (esAgg instanceof org.elasticsearch.search.aggregations.metrics.TopHits) {
            final org.elasticsearch.search.aggregations.metrics.TopHits topHits =
                    (org.elasticsearch.search.aggregations.metrics.TopHits) esAgg;
            builder.hits(SearchHits.from(topHits.getHits()));
        } else if (esAgg instanceof org.elasticsearch.search.aggregations.metrics.Cardinality) {
            final org.elasticsearch.search.aggregations.metrics.Cardinality cardinality =
                    (org.elasticsearch.search.aggregations.metrics.Cardinality) esAgg;
            builder.metric(new MetricValue(cardinality.getValue(), cardinality.getValueAsString()));
        } else if (esAgg instanceof org.elasticsearch.search.aggregations.metrics.ValueCount) {
            final org.elasticsearch.search.aggregations.metrics.ValueCount count =
                    (org.elasticsearch.search.aggregations.metrics.ValueCount) esAgg;
            builder.metric(new MetricValue(count.getValue(), count.getValueAsString()));
        } else if (esAgg instanceof org.elasticsearch.search.aggregations.metrics.NumericMetricsAggregation.SingleValue) {
            // avg, sum, min, max: Elasticsearch already listed these in /api/es/raw (as an empty
            // bucket list), so they are not wire-hidden.
            final org.elasticsearch.search.aggregations.metrics.NumericMetricsAggregation.SingleValue metric =
                    (org.elasticsearch.search.aggregations.metrics.NumericMetricsAggregation.SingleValue) esAgg;
            builder.metric(new MetricValue(finiteOrNull(metric.value()), metric.getValueAsString()));
        }

        return builder.build();
    }

    /**
     * A metric with no value (no document had the field) is reported by Elasticsearch as
     * {@code NaN} or infinity; the neutral value keeps it absent.
     *
     * @param value the engine value
     * @return the value, or {@code null} when it is not finite
     */
    @Nullable
    private static Double finiteOrNull(final double value) {
        return Double.isFinite(value) ? value : null;
    }

    // -------------------------------------------------------------------------
    // OS factories
    // -------------------------------------------------------------------------

    /** Maps the full set of OpenSearch aggregations to a {@code name -> Aggregation} map. */
    public static Map<String, Aggregation> fromOS(
            final Map<String, org.opensearch.client.opensearch._types.aggregations.Aggregate> osAggs) {
        if (osAggs == null || osAggs.isEmpty()) {
            return Collections.emptyMap();
        }
        final Map<String, Aggregation> map = new LinkedHashMap<>();
        for (final Map.Entry<String, org.opensearch.client.opensearch._types.aggregations.Aggregate> entry
                : osAggs.entrySet()) {
            final Aggregation aggregation = fromSingleOS(entry.getKey(), entry.getValue());
            if (aggregation != null) {
                map.put(entry.getKey(), aggregation);
            }
        }
        return map;
    }

    @Nullable
    private static Aggregation fromSingleOS(final String name,
            final org.opensearch.client.opensearch._types.aggregations.Aggregate agg) {

        final Builder builder = builder().name(name);

        if (agg.isSterms()) {
            final org.opensearch.client.opensearch._types.aggregations.StringTermsAggregate sterms =
                    agg.sterms();
            return builder.type("sterms")
                    .metadata(fromOSMeta(sterms.meta()))
                    .buckets(sterms.buckets().array().stream()
                            .map(AggregationBucket::fromOS)
                            .collect(Collectors.toList()))
                    .build();
        } else if (agg.isLterms()) {
            final org.opensearch.client.opensearch._types.aggregations.LongTermsAggregate lterms =
                    agg.lterms();
            return builder.type("lterms")
                    .metadata(fromOSMeta(lterms.meta()))
                    .buckets(lterms.buckets().array().stream()
                            .map(AggregationBucket::fromOS)
                            .collect(Collectors.toList()))
                    .build();
        } else if (agg.isDterms()) {
            final org.opensearch.client.opensearch._types.aggregations.DoubleTermsAggregate dterms =
                    agg.dterms();
            return builder.type("dterms")
                    .metadata(fromOSMeta(dterms.meta()))
                    .buckets(dterms.buckets().array().stream()
                            .map(AggregationBucket::fromOS)
                            .collect(Collectors.toList()))
                    .build();
        } else if (agg.isDateHistogram()) {
            // The ES path types a date histogram as "date_histogram" (esAgg.getType()); mirror it so
            // the vendor-neutral output matches across providers (issue #36360, I-6). Buckets carry
            // epoch-millis keys, matching AggregationBucket.fromHistogram on the ES side.
            final org.opensearch.client.opensearch._types.aggregations.DateHistogramAggregate dateHistogram =
                    agg.dateHistogram();
            return builder.type("date_histogram")
                    .metadata(fromOSMeta(dateHistogram.meta()))
                    .buckets(dateHistogram.buckets().array().stream()
                            .map(AggregationBucket::fromOS)
                            .collect(Collectors.toList()))
                    .build();
        } else if (agg.isHistogram()) {
            // Numeric histogram — typed "histogram" to match the ES path (issue #36360, I-6).
            final org.opensearch.client.opensearch._types.aggregations.HistogramAggregate histogram =
                    agg.histogram();
            return builder.type("histogram")
                    .metadata(fromOSMeta(histogram.meta()))
                    .buckets(histogram.buckets().array().stream()
                            .map(AggregationBucket::fromOS)
                            .collect(Collectors.toList()))
                    .build();
        } else if (agg.isTopHits()) {
            final org.opensearch.client.opensearch._types.aggregations.TopHitsAggregate topHits =
                    agg.topHits();
            return builder.type("top_hits")
                    .metadata(fromOSMeta(topHits.meta()))
                    .hits(SearchHits.from(topHits.hits()))
                    .build();
        }

        // Metric aggregations used to be dropped here. They are now kept for the Velocity
        // compatibility wrapper (#38766), marked wire-hidden so the legacy /api/es/raw JSON, which
        // never listed them on OpenSearch, does not change.
        final MetricValue metric;
        final String type;
        final Map<String, Object> meta;
        if (agg.isAvg()) {
            metric = new MetricValue(agg.avg().value(), agg.avg().valueAsString());
            type = "avg";
            meta = fromOSMeta(agg.avg().meta());
        } else if (agg.isSum()) {
            metric = new MetricValue(agg.sum().value(), agg.sum().valueAsString());
            type = "sum";
            meta = fromOSMeta(agg.sum().meta());
        } else if (agg.isMin()) {
            metric = new MetricValue(agg.min().value(), agg.min().valueAsString());
            type = "min";
            meta = fromOSMeta(agg.min().meta());
        } else if (agg.isMax()) {
            metric = new MetricValue(agg.max().value(), agg.max().valueAsString());
            type = "max";
            meta = fromOSMeta(agg.max().meta());
        } else if (agg.isCardinality()) {
            metric = new MetricValue(agg.cardinality().value(), null);
            type = "cardinality";
            meta = fromOSMeta(agg.cardinality().meta());
        } else if (agg.isValueCount()) {
            final Double count = agg.valueCount().value();
            metric = new MetricValue(count == null ? null : Math.round(count), agg.valueCount().valueAsString());
            type = "value_count";
            meta = fromOSMeta(agg.valueCount().meta());
        } else {
            return null;
        }
        return builder.type(type).metadata(meta).metric(metric).wireHidden(true).build();
    }

    /**
     * Converts an OpenSearch aggregation {@code meta} map ({@code Map<String, JsonData>}) into the
     * neutral plain-Java {@code Map<String, Object>} so it matches the shape Elasticsearch already
     * returns from {@code Aggregation#getMetadata()}. Each {@code JsonData} is unwrapped to its
     * closest plain value (Map/List/String/Number/Boolean); if a value cannot be mapped it falls
     * back to its raw JSON string rather than failing the whole aggregation.
     */
    private static Map<String, Object> fromOSMeta(
            final Map<String, org.opensearch.client.json.JsonData> osMeta) {
        if (osMeta == null || osMeta.isEmpty()) {
            return null;
        }
        final Map<String, Object> meta = new LinkedHashMap<>();
        for (final Map.Entry<String, org.opensearch.client.json.JsonData> entry : osMeta.entrySet()) {
            try {
                meta.put(entry.getKey(), entry.getValue().to(Object.class));
            } catch (final RuntimeException cannotMap) {
                meta.put(entry.getKey(), entry.getValue().toJson().toString());
            }
        }
        return meta;
    }

    /**
     * Fluent builder for {@link Aggregation}. An unset {@code type} defaults to {@code "unknown"},
     * unset {@code buckets} to an empty list, {@code hits} to {@code null} and {@code metadata} to
     * an empty map, preserving the lenient behaviour of the former Immutables builder.
     */
    public static final class Builder {

        private String name;
        private String type;
        private List<AggregationBucket> buckets = Collections.emptyList();
        private SearchHits hits;
        private Map<String, Object> metadata = Collections.emptyMap();
        private MetricValue metric;
        private boolean wireHidden;

        public Builder name(final String name) {
            this.name = name;
            return this;
        }

        public Builder type(final String type) {
            this.type = type;
            return this;
        }

        public Builder buckets(final List<AggregationBucket> buckets) {
            this.buckets = buckets;
            return this;
        }

        public Builder hits(final SearchHits hits) {
            this.hits = hits;
            return this;
        }

        public Builder metadata(final Map<String, Object> metadata) {
            this.metadata = metadata;
            return this;
        }

        /**
         * Sets the value of a metric aggregation.
         *
         * @param metric the metric value, or {@code null}
         * @return this builder
         */
        public Builder metric(final MetricValue metric) {
            this.metric = metric;
            return this;
        }

        /**
         * Marks the aggregation as hidden from the legacy {@code /api/es/raw} JSON. Used for the
         * OpenSearch metric aggregations that the endpoint never listed, so capturing them for the
         * Velocity wrapper does not change the endpoint's output.
         *
         * @param wireHidden whether {@code toLegacyEsJson} must skip this aggregation
         * @return this builder
         */
        public Builder wireHidden(final boolean wireHidden) {
            this.wireHidden = wireHidden;
            return this;
        }

        public Aggregation build() {
            return new Aggregation(name, type, buckets, hits, metadata, metric, wireHidden);
        }
    }
}
