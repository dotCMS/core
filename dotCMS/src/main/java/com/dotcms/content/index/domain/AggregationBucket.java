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
 *                        none. {@link #getKeyAsString()} answers with it, as the Elasticsearch
 *                        bucket did. Kept out of the neutral JSON.
 * @param legacyKeyAsString whether this is the view that {@code $estool.esSearch} and {@code esRaw}
 *                        hand to templates ({@link #withLegacyKeyAsString()}): it makes
 *                        {@code $json.generate} print the bucket as Elasticsearch's did
 *                        ({@link #toJSONOverride()}). Kept out of the neutral JSON.
 * @param numericKey      the key as the number the engine sent, when {@code key} holds something
 *                        else: a {@code terms} bucket on a date field keeps the formatted date in
 *                        {@code key} (what Elasticsearch's {@code getKeyAsString()} gave), while
 *                        Elasticsearch's own bucket answered {@code getKey()} with epoch-millis. Only
 *                        the legacy view reads it, so {@code esSearch} prints the number in every
 *                        phase (#39107). {@code null} when the engine sent no number. Kept out of the
 *                        neutral JSON.
 */
public record AggregationBucket(
        String key,
        long docCount,
        Map<String, Aggregation> subAggregations,
        @com.fasterxml.jackson.annotation.JsonIgnore @Nullable String formattedKey,
        @com.fasterxml.jackson.annotation.JsonIgnore boolean legacyKeyAsString,
        @com.fasterxml.jackson.annotation.JsonIgnore @Nullable String numericKey) implements JSONOverride {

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
        this(key, docCount, subAggregations, null, false, null);
    }

    /**
     * The constructor as it was before the numeric key was kept, so code compiled against it keeps
     * working: no numeric key.
     *
     * @param key               the bucket key
     * @param docCount          the number of documents in the bucket
     * @param subAggregations   the nested sub-aggregations
     * @param formattedKey      the key as the engine formatted it, or {@code null}
     * @param legacyKeyAsString whether this is the {@code esSearch}/{@code esRaw} legacy view
     */
    public AggregationBucket(final String key, final long docCount,
            final Map<String, Aggregation> subAggregations, @Nullable final String formattedKey,
            final boolean legacyKeyAsString) {
        this(key, docCount, subAggregations, formattedKey, legacyKeyAsString, null);
    }

    /**
     * This bucket, and every bucket nested under it, as {@code $estool.esSearch}/{@code esRaw}
     * templates read it: {@code $json.generate} prints it as the Elasticsearch bucket did, with the
     * nested aggregations under {@code asMap} ({@link #toJSONOverride()}). This bucket is not changed.
     *
     * @return the legacy view of this bucket
     */
    public AggregationBucket withLegacyKeyAsString() {
        return new AggregationBucket(key, docCount,
                AggregationMap.legacyOf(Aggregation.withLegacyBucketKeys(subAggregations)), formattedKey, true,
                numericKey);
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
        final Number rawNumber = numericKeyAsNumber();
        shape.put("key", rawNumber != null ? rawNumber : getKey());
        shape.put("keyAsString", getKeyAsString());
        final Number keyAsNumber = rawNumber != null ? rawNumber : getKeyAsNumber();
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

    /**
     * The key, mirroring {@code Bucket#getKey()}. In the legacy view of a bucket whose key is not the
     * number the engine sent (a {@code terms} bucket on a date field), it is that number, as
     * Elasticsearch's own bucket answered; otherwise it is {@link #key()}.
     *
     * @return the bucket key
     */
    public String getKey() {
        return legacyKeyAsString() && numericKey() != null ? numericKey() : key();
    }

    /** @return {@link #numericKey()} as a {@link Number}, or {@code null} when there is none */
    @Nullable
    private Number numericKeyAsNumber() {
        return numericKey() == null ? null : parseNumber(numericKey());
    }

    /**
     * Parses a bucket key as the narrowest {@link Number} that holds it exactly: a {@link Long}, a
     * {@link java.math.BigInteger} for an integer beyond {@code Long.MAX_VALUE} (an
     * {@code unsigned_long} field), or a {@link Double} for a decimal key (a {@code double} field).
     *
     * @param text the key text
     * @return the number, or {@code null} when the text is not a number
     */
    @Nullable
    private static Number parseNumber(final String text) {
        try {
            return Long.valueOf(text);
        } catch (final NumberFormatException notLong) {
            try {
                return new java.math.BigInteger(text);
            } catch (final NumberFormatException notInteger) {
                try {
                    return Double.valueOf(text);
                } catch (final NumberFormatException notNumber) {
                    return null;
                }
            }
        }
    }

    /**
     * The key as text, mirroring {@code Bucket#getKeyAsString()} on Elasticsearch: the text the
     * search engine formatted when it sent one (on a {@code date_histogram} bucket, the date
     * following the query's {@code format}, or the index mapping's default format), otherwise
     * {@link #key()}. Every view answers the same, so {@code $bucket.keyAsString} prints the same
     * date through {@code $estool.search}, {@code raw} and {@code esSearch}. The epoch-milliseconds
     * of a date bucket stay available through {@link #getKey()} and {@link #getKeyAsNumber()}.
     *
     * @return the engine-formatted key when there is one, otherwise the key
     */
    public String getKeyAsString() {
        return formattedKey() != null ? formattedKey() : key();
    }

    /**
     * The key as a {@link Number}, mirroring {@code Terms.Bucket#getKeyAsNumber()}. In the legacy view
     * of a bucket that kept the engine's number ({@link #numericKey()}), it is that number, as
     * Elasticsearch's own bucket answered (epoch-millis for a terms bucket on a date field);
     * otherwise {@link #key()} parsed as a number. Returns {@code null} when the key is not numeric
     * (so {@code $!{bucket.getKeyAsNumber()}} renders empty rather than throwing).
     *
     * @return the numeric key, or {@code null}
     */
    @Nullable
    public Number getKeyAsNumber() {
        if (legacyKeyAsString() && numericKey() != null) {
            return numericKeyAsNumber();
        }
        return parseNumber(key());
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

    /**
     * Creates a bucket from an Elasticsearch terms bucket, including its sub-aggregations. The key is
     * the text Elasticsearch formatted ({@code getKeyAsString()}); when the bucket's key is a number
     * (a terms aggregation on a long or date field), the number is kept as {@code numericKey} for
     * the {@code esSearch} legacy view.
     *
     * @param esBucket the Elasticsearch terms bucket
     * @return the neutral bucket
     */
    public static AggregationBucket from(
            final org.elasticsearch.search.aggregations.bucket.terms.Terms.Bucket esBucket) {
        final Object rawKey = esBucket.getKey();
        return builder()
                .key(esBucket.getKeyAsString())
                .numericKey(rawKey instanceof Number ? String.valueOf(rawKey) : null)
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
     * as {@code formattedKey}, which {@link #getKeyAsString()} answers with.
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

    /**
     * Creates a bucket from an OpenSearch long-terms bucket (a terms aggregation on a long or date
     * field), including its sub-aggregations. Since opensearch-java 3.x the key is a
     * {@code LongTermsBucketKey} union, a signed {@code Long} or, for an {@code unsigned_long} field,
     * the number as text; it has no {@code toString()} of its own, so it is unwrapped here (#39107).
     * The key matches {@link #from(org.elasticsearch.search.aggregations.bucket.terms.Terms.Bucket)}:
     * the text OpenSearch formatted when it sent one (a date field), otherwise the number, which is
     * also kept as {@code numericKey} for the {@code esSearch} legacy view.
     *
     * @param osBucket the OpenSearch long-terms bucket
     * @return the neutral bucket
     */
    public static AggregationBucket fromOS(
            final org.opensearch.client.opensearch._types.aggregations.LongTermsBucket osBucket) {
        // The key is a union, not a value, and it has no toString(): String.valueOf(osKey) would print
        // "LongTermsBucketKey@<hash>". It holds the number in one of two forms, and isSigned() says
        // which: signed() is a Long, for every long or date field (epoch-millis); unsigned() is the
        // number as a String, for an unsigned_long field whose values can exceed Long.MAX_VALUE.
        final org.opensearch.client.opensearch._types.aggregations.LongTermsBucketKey osKey = osBucket.key();
        final String number = osKey.isSigned() ? String.valueOf(osKey.signed()) : osKey.unsigned();
        // Same key as the Elasticsearch terms factory (getKeyAsString()): OpenSearch sends key_as_string
        // only for a date field, with the formatted date; any other field keys by the number itself.
        // The number is also kept apart so the esSearch legacy view can print it as Elasticsearch did.
        return builder()
                .key(osBucket.keyAsString() != null ? osBucket.keyAsString() : number)
                .numericKey(number)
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
     * OpenSearch returns (the formatted date) is kept as {@code formattedKey}, which
     * {@link #getKeyAsString()} answers with.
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
        private String numericKey;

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

        /**
         * Sets the key as the number the engine sent; see {@link AggregationBucket#numericKey()}.
         *
         * @param numericKey the numeric key, or {@code null} when the engine sent none
         * @return this builder
         */
        public Builder numericKey(@Nullable final String numericKey) {
            this.numericKey = numericKey;
            return this;
        }

        /** @return the bucket built from the values set on this builder */
        public AggregationBucket build() {
            return new AggregationBucket(key, docCount, subAggregations, formattedKey, false, numericKey);
        }
    }
}
