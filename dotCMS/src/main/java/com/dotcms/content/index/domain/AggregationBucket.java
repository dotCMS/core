package com.dotcms.content.index.domain;

import com.dotmarketing.util.json.JSONOverride;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.annotation.Nullable;

/**
 * Vendor-neutral representation of a single bucket in a terms aggregation.
 *
 * <p>Replaces direct use of {@code org.elasticsearch.search.aggregations.bucket.terms.Terms.Bucket}
 * and {@code org.opensearch.client.opensearch._types.aggregations.StringTermsBucket} in
 * application code.</p>
 *
 * <p>In addition to the fluent neutral accessors ({@link #key()} / {@link #docCount()}), this type
 * exposes the legacy ES-style getters ({@link #getKey()}, {@link #getKeyAsString()},
 * {@link #getKeyAsNumber()}, {@link #getDocCount()}) and the nested {@link #getAggregations()} so
 * that Velocity templates written against the old Elasticsearch {@code Terms.Bucket} API keep
 * working unchanged after the OpenSearch migration.</p>
 *
 * @param key            bucket key as a String (numeric keys are converted via {@code toString()})
 * @param docCount       number of documents in this bucket
 * @param subAggregations sub-aggregations nested under this bucket (e.g. a {@code top_hits} or a
 *                        nested {@code terms}); empty when the bucket has no sub-aggregations
 * @param formattedKey    the key as the engine formatted it, when that differs from {@code key}: a
 *                        {@code date_histogram} key is kept as epoch-millis in {@code key}, while the
 *                        engine also returns it as a date ({@code 2024-01-15}, the query's
 *                        {@code format} or the mapping's default). {@code null} when the engine sent
 *                        none. Kept out of the neutral JSON.
 * @param legacyKeyAsString whether {@link #getKeyAsString()} answers with {@code formattedKey}, as
 *                        the Elasticsearch bucket did. Only the view that {@code $estool.esSearch} and
 *                        {@code esRaw} hand to templates sets it ({@link #withLegacyKeyAsString()});
 *                        everywhere else (Site Search, {@code $estool.raw}) the key text stays
 *                        {@code key}. It also makes {@code $json.generate} print the bucket as
 *                        Elasticsearch's did ({@link #toJSONOverride()}). Kept out of the neutral JSON.
 */
public record AggregationBucket(
        String key,
        long docCount,
        Map<String, Aggregation> subAggregations,
        @com.fasterxml.jackson.annotation.JsonIgnore @Nullable String formattedKey,
        @com.fasterxml.jackson.annotation.JsonIgnore boolean legacyKeyAsString) implements JSONOverride {

    /**
     * Canonical constructor. {@code subAggregations} defaults to an empty map when {@code null}
     * (mirrors the previous Immutables collection default).
     */
    public AggregationBucket {
        subAggregations = subAggregations == null ? Collections.emptyMap() : subAggregations;
    }

    /**
     * The constructor as it was before the formatted key was kept, so code compiled against it keeps
     * working: no formatted key, and the key text is the key.
     *
     * @param key             the bucket key
     * @param docCount        the number of documents in the bucket
     * @param subAggregations the nested sub-aggregations
     */
    public AggregationBucket(final String key, final long docCount,
            final Map<String, Aggregation> subAggregations) {
        this(key, docCount, subAggregations, null, false);
    }

    /**
     * This bucket, and every bucket nested under it, as {@code $estool.esSearch}/{@code esRaw}
     * templates read it: {@link #getKeyAsString()} answers with the engine-formatted key when there
     * is one, as the Elasticsearch bucket did (#38914). This bucket is not changed.
     *
     * @return the legacy view of this bucket
     */
    public AggregationBucket withLegacyKeyAsString() {
        return new AggregationBucket(key, docCount,
                AggregationMap.legacyOf(Aggregation.withLegacyBucketKeys(subAggregations)), formattedKey, true);
    }

    /**
     * What {@code $json.generate} prints for this bucket. In the legacy view
     * ({@link #withLegacyKeyAsString()}) it prints as Elasticsearch's bucket did: key, key text,
     * document count, the nested aggregations under {@code asMap}, {@code "fragment": true}, and the
     * numeric key when there is one and the bucket is not a date (Elasticsearch's date buckets had no
     * numeric key) (#39024). Elasticsearch's {@code docCountError} is not captured and not printed.
     * Outside the legacy view the bucket prints as itself, as before.
     *
     * @return the Elasticsearch-shaped value in the legacy view, otherwise this bucket
     */
    @Override
    public Object toJSONOverride() {
        if (!legacyKeyAsString) {
            return this;
        }
        final Map<String, Object> shape = new LinkedHashMap<>();
        shape.put("key", getKey());
        shape.put("keyAsString", getKeyAsString());
        final Number keyAsNumber = getKeyAsNumber();
        if (keyAsNumber != null && formattedKey == null) {
            shape.put("keyAsNumber", keyAsNumber);
        }
        shape.put("docCount", docCount);
        shape.put("aggregations", getAggregations());
        shape.put("fragment", true);
        return shape;
    }
    // -------------------------------------------------------------------------
    // Legacy / Velocity-friendly getters (mirror the ES Terms.Bucket API shape)
    // -------------------------------------------------------------------------

    public String getKey() {
        return key();
    }

    /**
     * The key as text, mirroring {@code Terms.Bucket#getKeyAsString()}. In the legacy view
     * ({@link #withLegacyKeyAsString()}) a {@code date_histogram} bucket answers with the date the
     * engine formatted, as Elasticsearch returned it to templates; otherwise it is {@link #key()}.
     *
     * @return the formatted key in the legacy view when the engine sent one, otherwise the key
     */
    public String getKeyAsString() {
        return legacyKeyAsString() && formattedKey() != null ? formattedKey() : key();
    }

    /**
     * The key as the search engine formatted it, for templates: {@code $bucket.formattedKey}. On a
     * {@code date_histogram} bucket this is the date text ({@code 2024-01}, following the query's
     * {@code format}, or the index mapping's default format when the query sets none), while
     * {@link #getKey()} and {@link #getKeyAsString()} stay epoch-milliseconds. It is the same text
     * {@code $estool.esSearch} prints for {@code $bucket.keyAsString}, so a template moved from
     * {@code esSearch} to {@code search} or {@code raw} reads it here.
     *
     * <p>Velocity cannot call the record accessor {@link #formattedKey()}, hence this getter. It is
     * left out of the JSON that Jackson and {@code $json.generate} print, so those outputs do not
     * change.</p>
     *
     * @return the formatted key, or {@code null} when the engine sent none (terms and numeric
     *         histogram buckets)
     */
    @com.fasterxml.jackson.annotation.JsonIgnore
    @Nullable
    public String getFormattedKey() {
        return formattedKey();
    }

    /**
     * The key parsed as a {@link Number}, mirroring {@code Terms.Bucket#getKeyAsNumber()}.
     * Returns {@code null} when the key is not numeric (so {@code $!{bucket.getKeyAsNumber()}}
     * renders empty rather than throwing).
     */
    @Nullable
    public Number getKeyAsNumber() {
        try {
            return Long.valueOf(key());
        } catch (final NumberFormatException longMiss) {
            try {
                return Double.valueOf(key());
            } catch (final NumberFormatException doubleMiss) {
                return null;
            }
        }
    }

    public long getDocCount() {
        return docCount();
    }

    /** Nested sub-aggregations, mirroring {@code Terms.Bucket#getAggregations()}. */
    public AggregationMap getAggregations() {
        return AggregationMap.of(subAggregations());
    }

    public static Builder builder() {
        return new Builder();
    }

    // -------------------------------------------------------------------------
    // ES factories
    // -------------------------------------------------------------------------

    /** Creates a bucket from an Elasticsearch terms bucket, including its sub-aggregations. */
    public static AggregationBucket from(
            final org.elasticsearch.search.aggregations.bucket.terms.Terms.Bucket esBucket) {
        return builder()
                .key(esBucket.getKeyAsString())
                .docCount(esBucket.getDocCount())
                .subAggregations(Aggregation.from(esBucket.getAggregations()))
                .build();
    }

    /**
     * Creates a bucket from an Elasticsearch histogram bucket (date or numeric), including its
     * sub-aggregations. A date-histogram key is a {@code java.time.ZonedDateTime} in ES 7.x, not a
     * number, so it is stored as epoch-millis rather than via {@code getKeyAsString()} (which
     * yields a formatted date). A numeric-histogram key is a {@code double} and is stored as
     * Elasticsearch prints it ({@code 1.0}, {@code 0.5}), so templates print the same text and
     * buckets of a fractional interval stay distinct (#38914). The engine's formatted date is kept
     * apart for the legacy view ({@link #withLegacyKeyAsString()}).
     *
     * @param esBucket the Elasticsearch histogram bucket
     * @return the neutral bucket
     */
    public static AggregationBucket fromHistogram(
            final org.elasticsearch.search.aggregations.bucket.histogram.Histogram.Bucket esBucket) {
        final Object rawKey = esBucket.getKey();
        return builder()
                .key(histogramKey(rawKey))
                .formattedKey(rawKey instanceof java.time.ZonedDateTime ? esBucket.getKeyAsString() : null)
                .docCount(esBucket.getDocCount())
                .subAggregations(Aggregation.from(esBucket.getAggregations()))
                .build();
    }

    /** A histogram bucket key as a numeric String ({@link #getKeyAsNumber()}-friendly). */
    private static String histogramKey(final Object key) {
        if (key instanceof java.time.ZonedDateTime) {
            return String.valueOf(((java.time.ZonedDateTime) key).toInstant().toEpochMilli());
        }
        if (key instanceof Number) {
            return String.valueOf(((Number) key).doubleValue());
        }
        return String.valueOf(key);
    }

    // -------------------------------------------------------------------------
    // OS factories
    // -------------------------------------------------------------------------

    /** Creates a bucket from an OpenSearch string-terms bucket, including its sub-aggregations. */
    public static AggregationBucket fromOS(
            final org.opensearch.client.opensearch._types.aggregations.StringTermsBucket osBucket) {
        return builder()
                .key(osBucket.key())
                .docCount(osBucket.docCount())
                .subAggregations(Aggregation.fromOS(osBucket.aggregations()))
                .build();
    }

    /** Creates a bucket from an OpenSearch long-terms bucket, including its sub-aggregations. */
    public static AggregationBucket fromOS(
            final org.opensearch.client.opensearch._types.aggregations.LongTermsBucket osBucket) {
        return builder()
                .key(String.valueOf(osBucket.key()))
                .docCount(osBucket.docCount())
                .subAggregations(Aggregation.fromOS(osBucket.aggregations()))
                .build();
    }

    /** Creates a bucket from an OpenSearch double-terms bucket, including its sub-aggregations. */
    public static AggregationBucket fromOS(
            final org.opensearch.client.opensearch._types.aggregations.DoubleTermsBucket osBucket) {
        return builder()
                .key(String.valueOf(osBucket.key()))
                .docCount(osBucket.docCount())
                .subAggregations(Aggregation.fromOS(osBucket.aggregations()))
                .build();
    }

    /**
     * Creates a bucket from an OpenSearch date-histogram bucket, including its sub-aggregations. The
     * OpenSearch date-histogram key is epoch-milliseconds as a {@code long}; it is stored as a
     * numeric String so {@link #getKeyAsNumber()} returns the epoch-millis, matching the
     * Elasticsearch date-histogram normalization in {@link #fromHistogram}. The {@code key_as_string}
     * OpenSearch returns (the formatted date) is kept for the legacy view ({@link #withLegacyKeyAsString()}).
     *
     * @param osBucket the OpenSearch date-histogram bucket
     * @return the neutral bucket
     */
    public static AggregationBucket fromOS(
            final org.opensearch.client.opensearch._types.aggregations.DateHistogramBucket osBucket) {
        return builder()
                .key(String.valueOf(osBucket.key()))
                .formattedKey(osBucket.keyAsString())
                .docCount(osBucket.docCount())
                .subAggregations(Aggregation.fromOS(osBucket.aggregations()))
                .build();
    }

    /**
     * Creates a bucket from an OpenSearch numeric-histogram bucket, including its sub-aggregations.
     * The key ({@code double}) is stored as Elasticsearch prints it ({@code 1.0}), matching
     * {@link #fromHistogram}; truncating it would merge the buckets of a fractional interval.
     */
    public static AggregationBucket fromOS(
            final org.opensearch.client.opensearch._types.aggregations.HistogramBucket osBucket) {
        return builder()
                .key(String.valueOf(osBucket.key()))
                .docCount(osBucket.docCount())
                .subAggregations(Aggregation.fromOS(osBucket.aggregations()))
                .build();
    }

    /**
     * Fluent builder for {@link AggregationBucket}. An unset {@code subAggregations} defaults to an
     * empty map, preserving the lenient behaviour of the former Immutables builder.
     */
    public static final class Builder {

        private String key;
        private long docCount;
        private Map<String, Aggregation> subAggregations = Collections.emptyMap();
        private String formattedKey;

        public Builder key(final String key) {
            this.key = key;
            return this;
        }

        public Builder docCount(final long docCount) {
            this.docCount = docCount;
            return this;
        }

        public Builder subAggregations(final Map<String, Aggregation> subAggregations) {
            this.subAggregations = subAggregations;
            return this;
        }

        /**
         * Sets the key as the engine formatted it; see {@link AggregationBucket#formattedKey()}.
         * It is printed only by the legacy view ({@link AggregationBucket#withLegacyKeyAsString()}).
         *
         * @param formattedKey the formatted key, or {@code null} when the engine sent none
         * @return this builder
         */
        public Builder formattedKey(@Nullable final String formattedKey) {
            this.formattedKey = formattedKey;
            return this;
        }

        public AggregationBucket build() {
            return new AggregationBucket(key, docCount, subAggregations, formattedKey, false);
        }
    }
}
