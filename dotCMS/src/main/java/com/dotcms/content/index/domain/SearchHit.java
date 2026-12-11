package com.dotcms.content.index.domain;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import javax.annotation.Nullable;

/**
 * Immutable domain representation of a single search result hit from any search engine.
 *
 * <p>This type provides a unified abstraction layer for individual search results, allowing the
 * application to work with search hits without depending on specific search engine libraries
 * (Elasticsearch, OpenSearch, etc.).</p>
 *
 * <p><strong>Two shapes, one contract.</strong> Content search results are the hot path — they must
 * stay as small as possible — while Site Search results carry an extra concern nothing else asks
 * for: the per-field highlight fragments used to render result snippets. Rather than widening every
 * hit with a field only one caller reads, this is a sealed interface over two records:</p>
 * <ul>
 *   <li>{@link ContentSearchHit} — the lean shape: six components, no highlight state at all.</li>
 *   <li>{@link SiteSearchHit} — the same six plus the highlight fragments.</li>
 * </ul>
 *
 * <p>Callers never choose: {@link Builder#build()} picks the shape from the data, returning the lean
 * record unless the engine actually returned highlight fragments. Since the only queries that request
 * highlighting are the Site Search ones ({@code ESSiteSearchAPI} / {@code OSSiteSearchAPI}), a content
 * hit is always a {@link ContentSearchHit} and pays nothing — not even a null reference — for a
 * concern it does not use. If a content query ever requests highlighting, it would get the
 * highlight-bearing shape and the names here would be worth revisiting.</p>
 *
 * <p>Highlights are read through {@link #highlightsFor(String)}, which defaults to an empty list, so
 * a caller holding a plain {@code SearchHit} never has to know or ask which shape it got.</p>
 *
 * <p>Accessors are bean-style ({@code getId()}, {@code getSourceAsMap()}, …) so the type works
 * directly from Velocity templates (e.g. {@code $hit.id}) without any extra alias methods. The record
 * components are named accordingly and the {@code JsonProperty} annotations keep the JSON contract
 * clean ({@code id}, {@code index}, …) for the caches/REST paths backed by this type. Deserializing the
 * interface goes through {@link #fromJson}, which reads the same {@code highlights} key the serialized
 * form already carries and rebuilds the matching shape — so a round-trip preserves the fragments
 * instead of silently dropping them, and no polymorphic type discriminator has to be added to a JSON
 * shape those caches depend on.</p>
 *
 * <p><strong>Usage Examples:</strong></p>
 * <pre>
 * // Create from Elasticsearch hit
 * SearchHit hit = SearchHit.from(elasticsearchHit);
 *
 * // Create from OpenSearch hit
 * SearchHit hit = SearchHit.from(openSearchHit);
 *
 * // Access unified data
 * String docId = hit.getId();
 * Map&lt;String, Object&gt; content = hit.getSourceAsMap();
 * float relevanceScore = hit.getScore();
 *
 * // Site Search snippets — empty for every hit that was not highlighted
 * List&lt;String&gt; fragments = hit.highlightsFor("content");
 * </pre>
 *
 * @author Fabrizio Araya
 * @see ContentSearchHit
 * @see SiteSearchHit
 * @see SearchHits
 * @see com.dotcms.content.index.ContentFactoryIndexOperations
 */
public sealed interface SearchHit permits ContentSearchHit, SiteSearchHit {

    /**
     * @return the unique identifier of this search hit (the document ID)
     */
    String getId();

    /**
     * @return the index name where this search hit was found, or {@code null} if not available
     */
    String getIndex();

    /**
     * @return the source document as a map of field names to values, never {@code null}
     */
    Map<String, Object> getSourceAsMap();

    /**
     * @return the search relevance score for this hit, or {@code NaN} when the engine omitted it
     *         (field-sorted, non-relevance-scored queries)
     */
    float getScore();

    /**
     * @return the document fields retrieved by the search query (additional fields beyond the source
     *         document that were explicitly requested), empty if none were requested
     */
    Map<String, Object> getFields();

    /**
     * @return the per-hit sort values the engine returns when the query sorts by a field (e.g. the
     *         computed distance for a {@code _geo_distance} sort), in the order the {@code sort}
     *         clause declared; empty for relevance-only (unsorted) queries
     */
    List<Object> getSortValues();

    /**
     * The highlight fragments for a single field, in engine order. Only {@link SiteSearchHit} carries
     * any: a hit from a query that did not request highlighting yields an empty list here, which is
     * why callers can turn the result straight into an array without a null check.
     *
     * @param fieldName the field the highlight was requested for
     * @return that field's fragments, never {@code null}
     */
    default List<String> highlightsFor(final String fieldName) {
        return List.of();
    }

    /**
     * Values that exist only when the query asked for them: version, sequence number, primary term,
     * explanation, inner hits, matched queries and requested field values.
     *
     * @return the hit's metadata, or {@code null} when it was not captured
     */
    @Nullable
    default HitMetadata getMetadata() {
        return null;
    }

    // -------------------------------------------------------------------------
    // Elasticsearch member names (#38914)
    // -------------------------------------------------------------------------
    // Templates written for $estool.esRaw read Elasticsearch's SearchHit. When that call is served
    // by the neutral search, these answer the same names. Each is @JsonIgnore'd so that neither the
    // neutral Jackson JSON nor $json.generate gains keys. A value the query did not ask for prints
    // the default Elasticsearch printed; the captured value in getMetadata() stays null.

    /** @return the document version, or {@code -1} when the query did not ask for it */
    @JsonIgnore
    default long getVersion() {
        final HitMetadata metadata = getMetadata();
        return metadata == null || metadata.getVersion() == null ? -1L : metadata.getVersion();
    }

    /** @return the sequence number, or {@code -2} when the query did not ask for it */
    @JsonIgnore
    default long getSeqNo() {
        final HitMetadata metadata = getMetadata();
        return metadata == null || metadata.getSeqNo() == null ? -2L : metadata.getSeqNo();
    }

    /** @return the primary term, or {@code 0} when the query did not ask for it */
    @JsonIgnore
    default long getPrimaryTerm() {
        final HitMetadata metadata = getMetadata();
        return metadata == null || metadata.getPrimaryTerm() == null ? 0L : metadata.getPrimaryTerm();
    }

    /** @return how the score was computed, or {@code null} when the query did not ask for it */
    @JsonIgnore
    @Nullable
    default HitExplanation getExplanation() {
        final HitMetadata metadata = getMetadata();
        return metadata == null ? null : metadata.getExplanation();
    }

    /** @return the inner hits by name, or {@code null} when there are none, as on Elasticsearch */
    @JsonIgnore
    @Nullable
    default Map<String, SearchHits> getInnerHits() {
        final HitMetadata metadata = getMetadata();
        return metadata == null || metadata.getInnerHits().isEmpty() ? null : metadata.getInnerHits();
    }

    /** @return the names of the queries that matched; empty, never {@code null} */
    @JsonIgnore
    default List<String> getMatchedQueries() {
        final HitMetadata metadata = getMetadata();
        return metadata == null ? List.of() : metadata.getMatchedQueries();
    }

    /** @return the highlight fragments by field; empty when the query did not ask for highlighting */
    @JsonIgnore
    default Map<String, HitHighlightField> getHighlightFields() {
        if (!(this instanceof SiteSearchHit)) {
            return Map.of();
        }
        final Map<String, HitHighlightField> fields = new LinkedHashMap<>();
        ((SiteSearchHit) this).getHighlights().forEach(
                (name, fragments) -> fields.put(name, new HitHighlightField(name, fragments)));
        return fields;
    }

    /**
     * One of the fields the query asked for, as Elasticsearch's {@code field(name)}.
     *
     * @param name the field name
     * @return the field, or {@code null} when it was not returned
     */
    default Object field(final String name) {
        return getFields().get(name);
    }

    /** @return {@code _doc}, the only document type Elasticsearch 7 reported */
    @JsonIgnore
    default String getType() {
        return "_doc";
    }

    /** @return the source document as JSON text */
    @JsonIgnore
    default String getSourceAsString() {
        return EsShapedJson.write(getSourceAsMap());
    }

    /**
     * Creates a new SearchHit builder.
     *
     * @return a new builder instance
     */
    static Builder builder() {
        return new Builder();
    }

    /**
     * Jackson entry point for the interface, which is not instantiable on its own.
     *
     * <p>It deliberately re-uses {@link Builder#build()} rather than pinning one implementation: the
     * serialized form already carries the {@code highlights} key when there were fragments, so the same
     * rule that picks the shape on the way in from the engine picks it on the way in from JSON. Pinning
     * {@code ContentSearchHit} instead would make a serialized {@link SiteSearchHit} come back without
     * its fragments and without an error — a silent loss, which is the failure mode this codebase has
     * already paid for elsewhere.</p>
     *
     * @return the shape matching the deserialized data
     */
    @JsonCreator
    static SearchHit fromJson(
            @JsonProperty("id") final String id,
            @JsonProperty("index") final String index,
            @JsonProperty("sourceAsMap") final Map<String, Object> sourceAsMap,
            @JsonProperty("score") final float score,
            @JsonProperty("fields") final Map<String, Object> fields,
            @JsonProperty("sortValues") final List<Object> sortValues,
            @JsonProperty("highlights") final Map<String, List<String>> highlights) {
        return builder()
                .id(id)
                .index(index)
                .sourceAsMap(sourceAsMap)
                .score(score)
                .fields(fields)
                .sortValues(sortValues)
                .highlights(highlights)
                .build();
    }

    /**
     * Creates a SearchHit from an Elasticsearch SearchHit.
     *
     * @param esSearchHit the Elasticsearch SearchHit to wrap
     * @return a new SearchHit instance
     */
    static SearchHit from(final org.elasticsearch.search.SearchHit esSearchHit) {
        final Object[] esSortValues = esSearchHit.getSortValues();
        return builder()
                .id(esSearchHit.getId())
                .sourceAsMap(esSearchHit.getSourceAsMap())
                .fields(esSearchHit.getFields())
                .score(esSearchHit.getScore())
                .index(esSearchHit.getIndex())
                .sortValues(esSortValues == null ? null : Arrays.asList(esSortValues))
                .highlights(fromEsHighlightFields(esSearchHit.getHighlightFields()))
                .metadata(metadataFrom(esSearchHit))
                .build();
    }

    /**
     * Captures the per-hit values an Elasticsearch query can ask for. The client's "not set" values
     * (version -1, sequence number -2, primary term 0) become {@code null}.
     *
     * @param esSearchHit the Elasticsearch hit
     * @return the neutral metadata, never {@code null}
     */
    private static HitMetadata metadataFrom(final org.elasticsearch.search.SearchHit esSearchHit) {
        final Map<String, SearchHits> innerHits = new LinkedHashMap<>();
        if (esSearchHit.getInnerHits() != null) {
            esSearchHit.getInnerHits().forEach((name, hits) -> innerHits.put(name, SearchHits.from(hits)));
        }
        final Map<String, List<Object>> fieldValues = new LinkedHashMap<>();
        if (esSearchHit.getFields() != null) {
            esSearchHit.getFields().forEach((name, field) -> fieldValues.put(name,
                    field.getValues() == null ? List.of() : new ArrayList<>(field.getValues())));
        }
        final String[] matched = esSearchHit.getMatchedQueries();
        return new HitMetadata(
                esSearchHit.getVersion() == -1L ? null : esSearchHit.getVersion(),
                esSearchHit.getSeqNo() == -2L ? null : esSearchHit.getSeqNo(),
                esSearchHit.getPrimaryTerm() == 0L ? null : esSearchHit.getPrimaryTerm(),
                explanationFrom(esSearchHit.getExplanation()),
                innerHits,
                matched == null ? List.of() : Arrays.asList(matched),
                fieldValues);
    }

    /**
     * Converts a Lucene score explanation tree into the neutral one.
     *
     * @param explanation the Lucene explanation, or {@code null}
     * @return the neutral explanation, or {@code null}
     */
    @Nullable
    private static HitExplanation explanationFrom(@Nullable final org.apache.lucene.search.Explanation explanation) {
        if (explanation == null) {
            return null;
        }
        final List<HitExplanation> details = new ArrayList<>();
        for (final org.apache.lucene.search.Explanation detail : explanation.getDetails()) {
            details.add(explanationFrom(detail));
        }
        return new HitExplanation(explanation.getValue(), explanation.getDescription(), details);
    }

    /**
     * Flattens Elasticsearch's {@code Map<String, HighlightField>} into the neutral
     * {@code Map<String, List<String>>}: each {@code HighlightField} carries its fragments as
     * {@code Text[]}, an ES-specific type that must not leak past this adapter.
     *
     * @param highlightFields the ES highlight fields, possibly {@code null} or empty
     * @return field name to fragments, empty when the hit carries no highlight
     */
    private static Map<String, List<String>> fromEsHighlightFields(
            final Map<String, org.elasticsearch.search.fetch.subphase.highlight.HighlightField> highlightFields) {
        if (highlightFields == null || highlightFields.isEmpty()) {
            return Map.of();
        }
        final Map<String, List<String>> highlights = new HashMap<>();
        highlightFields.forEach((fieldName, highlightField) -> {
            final org.elasticsearch.common.text.Text[] fragments = highlightField.fragments();
            if (fragments != null && fragments.length > 0) {
                highlights.put(fieldName, Arrays.stream(fragments)
                        .map(Object::toString)
                        .collect(Collectors.toList()));
            }
        });
        return highlights;
    }

    /**
     * Creates a SearchHit from an OpenSearch Hit.
     *
     * @param osHit the OpenSearch Hit to wrap
     * @return a new SearchHit instance
     */
    @SuppressWarnings("unchecked")
    static SearchHit from(final org.opensearch.client.opensearch.core.search.Hit<?> osHit) {
        // Extract source as Map - OpenSearch Hit.source() returns the typed source object
        Map<String, Object> sourceMap;
        Object source = osHit.source();
        if (source instanceof Map) {
            sourceMap = (Map<String, Object>) source;
        } else if (source instanceof org.opensearch.client.json.JsonData) {
            // top_hits aggregation hits carry their _source as JsonData (HitsMetadata<JsonData>),
            // not a Map — unwrap it so the document survives the conversion instead of being dropped.
            Map<String, Object> unwrapped;
            try {
                unwrapped = ((org.opensearch.client.json.JsonData) source).to(Map.class);
            } catch (final RuntimeException cannotMap) {
                unwrapped = null;
            }
            sourceMap = unwrapped != null ? unwrapped : Map.of();
        } else {
            // Unknown typed source — fall back to an empty map rather than failing the conversion.
            sourceMap = Map.of();
        }

        // OpenSearch returns per-hit sort values as a List<FieldValue> tagged union; unwrap each to
        // its raw scalar (Double/Long/Boolean/String, or null) so the neutral hit mirrors ES's Object[].
        final List<org.opensearch.client.opensearch._types.FieldValue> osSortValues = osHit.sort();
        final List<Object> sortValues = (osSortValues == null || osSortValues.isEmpty())
                ? null
                : osSortValues.stream()
                        .map(fieldValue -> (fieldValue == null || fieldValue.isNull())
                                ? null : fieldValue._get())
                        .collect(Collectors.toList());

        return builder()
                .id(osHit.id())
                .index(osHit.index())
                .sourceAsMap(sourceMap)
                // Map an absent OS score (field-sorted / non-relevance-scored hits, where OS omits
                // _score) to NaN, matching the ES client, which returns NaN for the same case. The
                // legacy JSON adapter coerces non-finite scores to null (#36478); defaulting to 0.0f
                // instead serialized a spurious 0.0 for field-sorted OS queries.
                .score(osHit.score() != null ? osHit.score().floatValue() : Float.NaN)
                .sortValues(sortValues)
                // OpenSearch already models highlights as field -> fragments, so no unwrapping is
                // needed here (unlike ES's Text[]-bearing HighlightField).
                .highlights(osHit.highlight())
                .metadata(metadataFrom(osHit))
                .build();
    }

    /**
     * Captures the per-hit values an OpenSearch query can ask for. Values OpenSearch did not return
     * stay {@code null} (scalars) or empty (collections).
     *
     * @param osHit the OpenSearch hit
     * @return the neutral metadata, never {@code null}
     */
    private static HitMetadata metadataFrom(final org.opensearch.client.opensearch.core.search.Hit<?> osHit) {
        final Map<String, SearchHits> innerHits = new LinkedHashMap<>();
        if (osHit.innerHits() != null) {
            osHit.innerHits().forEach((name, result) -> innerHits.put(name, SearchHits.from(result.hits())));
        }
        final Map<String, List<Object>> fieldValues = new LinkedHashMap<>();
        if (osHit.fields() != null) {
            osHit.fields().forEach((name, data) -> fieldValues.put(name, fieldValuesFrom(data)));
        }
        return new HitMetadata(
                osHit.version(),
                osHit.seqNo(),
                osHit.primaryTerm(),
                explanationFrom(osHit.explanation()),
                innerHits,
                osHit.matchedQueries() == null ? List.of() : List.copyOf(osHit.matchedQueries()),
                fieldValues);
    }

    /**
     * Converts an OpenSearch score explanation tree into the neutral one.
     *
     * @param explanation the OpenSearch explanation, or {@code null}
     * @return the neutral explanation, or {@code null}
     */
    @Nullable
    private static HitExplanation explanationFrom(
            @Nullable final org.opensearch.client.opensearch.core.explain.Explanation explanation) {
        if (explanation == null) {
            return null;
        }
        final List<HitExplanation> details = new ArrayList<>();
        for (final org.opensearch.client.opensearch.core.explain.Explanation detail : explanation.details()) {
            details.add(explanationFrom(detail));
        }
        return new HitExplanation(explanation.value(), explanation.description(), details);
    }

    /**
     * Unwraps the JSON value OpenSearch returns for a requested field (always a list on the wire)
     * into plain Java values. A value that cannot be unwrapped yields an empty list rather than
     * failing the conversion.
     *
     * @param data the field value as OpenSearch returned it
     * @return the field's values
     */
    @SuppressWarnings("unchecked")
    private static List<Object> fieldValuesFrom(final org.opensearch.client.json.JsonData data) {
        if (data == null) {
            return List.of();
        }
        try {
            final Object value = data.to(Object.class);
            if (value instanceof List) {
                return new ArrayList<>((List<Object>) value);
            }
            return value == null ? List.of() : List.of(value);
        } catch (final RuntimeException cannotUnwrap) {
            try {
                return new ArrayList<>(data.to(List.class));
            } catch (final RuntimeException stillCannot) {
                return List.of();
            }
        }
    }

    /**
     * Fluent builder for {@link SearchHit}. Unset collection attributes default to an empty map and
     * an unset score defaults to {@code 0.0f}, preserving the lenient behaviour of the former
     * Immutables builder.
     *
     * <p>{@link #build()} is where the two shapes are chosen: a hit whose engine response carried no
     * highlight fragments becomes a {@link ContentSearchHit}, which has no highlight state to carry.
     * That keeps the decision in one place instead of threading a "do I want highlights" flag down
     * through {@code rawSearch} → {@code ContentSearchResponse.from} → {@code SearchHits.from}, which
     * would be needed otherwise: Site Search and content search reach the neutral layer through the
     * very same factory.</p>
     */
    final class Builder {

        private String id;
        private String index;
        private Map<String, Object> sourceAsMap = Map.of();
        private float score;
        private Map<String, Object> fields = Map.of();
        private List<Object> sortValues = List.of();
        private Map<String, List<String>> highlights = Map.of();
        private HitMetadata metadata;

        public Builder id(final String id) {
            this.id = id;
            return this;
        }

        public Builder index(final String index) {
            this.index = index;
            return this;
        }

        @SuppressWarnings("unchecked")
        public Builder sourceAsMap(final Map<String, ?> sourceAsMap) {
            this.sourceAsMap = (Map<String, Object>) sourceAsMap;
            return this;
        }

        public Builder score(final float score) {
            this.score = score;
            return this;
        }

        @SuppressWarnings("unchecked")
        public Builder fields(final Map<String, ?> fields) {
            this.fields = (Map<String, Object>) fields;
            return this;
        }

        public Builder sortValues(final List<Object> sortValues) {
            this.sortValues = sortValues == null ? List.of() : sortValues;
            return this;
        }

        public Builder highlights(final Map<String, List<String>> highlights) {
            this.highlights = highlights == null ? Map.of() : highlights;
            return this;
        }

        /**
         * Sets the per-hit values that exist only when the query asked for them.
         *
         * @param metadata the hit's metadata, or {@code null}
         * @return this builder
         */
        public Builder metadata(final HitMetadata metadata) {
            this.metadata = metadata;
            return this;
        }

        /**
         * @return a {@link SiteSearchHit} when highlight fragments are present, otherwise the lean
         *         {@link ContentSearchHit}
         */
        public SearchHit build() {
            // OpenSearch hands requested field values over as raw values only; give templates the
            // field objects Elasticsearch handed them ($hit.fields.x.value). An Elasticsearch hit
            // already carries its own field objects here, so it is left as it is (#38914).
            if (fields.isEmpty() && metadata != null && !metadata.getFieldValues().isEmpty()) {
                final Map<String, Object> hitFields = new LinkedHashMap<>();
                metadata.getFieldValues().forEach((name, values) -> hitFields.put(name, new HitField(name, values)));
                fields = hitFields;
            }
            if (highlights.isEmpty()) {
                return new ContentSearchHit(id, index, sourceAsMap, score, fields, sortValues, metadata);
            }
            return new SiteSearchHit(id, index, sourceAsMap, score, fields, sortValues, highlights, metadata);
        }
    }
}
