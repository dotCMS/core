package com.dotcms.content.index.domain;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.Map;
import javax.annotation.Nullable;

/**
 * The {@link SearchHit} shape that carries highlight fragments, produced for Site Search.
 *
 * <p>Site Search renders each result as a snippet with the matched terms emphasised, so its queries
 * ask the engine to highlight the {@code content} field and its results need those fragments. No other
 * search path requests highlighting, which is why this shape exists separately from
 * {@link ContentSearchHit} instead of every hit carrying the field.</p>
 *
 * <p>Instances come from {@link SearchHit.Builder#build()}, which selects this shape whenever the
 * engine response actually carried highlight fragments — no caller flag is involved.</p>
 *
 * @param getId          the unique identifier of this search hit (the document ID)
 * @param getIndex       the index name where this search hit was found, or {@code null} if not available
 * @param getSourceAsMap the source document as a map of field names to values
 * @param getScore       the search relevance score for this hit
 * @param getFields      the document fields retrieved by the search query (additional fields beyond
 *                       the source document that were explicitly requested), empty if none were requested
 * @param getSortValues  the per-hit sort values the engine returns when the query sorts by a field, in
 *                       the order the {@code sort} clause declared; empty for unsorted queries
 * @param getHighlights  the per-field highlight fragments the engine returned, keyed by field name
 *                       (e.g. {@code content} for Site Search), each value holding that field's
 *                       fragments in engine order
 * @author Fabrizio Araya
 * @see SearchHit
 * @see ContentSearchHit
 */
// metadata (#38766) is captured for the Velocity compatibility wrapper and kept out of the neutral
// Jackson JSON; its accessor is @JsonIgnore'd so $json.generate does not print it either (#38914).
@com.fasterxml.jackson.annotation.JsonIgnoreProperties({"metadata"})
public record SiteSearchHit(
        @JsonProperty("id") String getId,
        @JsonProperty("index") String getIndex,
        @JsonProperty("sourceAsMap") Map<String, Object> getSourceAsMap,
        @JsonProperty("score") float getScore,
        @JsonProperty("fields") Map<String, Object> getFields,
        @JsonProperty("sortValues") List<Object> getSortValues,
        @JsonProperty("highlights") Map<String, List<String>> getHighlights,
        @JsonProperty("metadata") @Nullable HitMetadata getMetadata) implements SearchHit {

    /**
     * The constructor as it was before per-hit metadata was captured, kept so code compiled against
     * it keeps working; the metadata is absent.
     *
     * @param getId          the document id
     * @param getIndex       the index the hit came from
     * @param getSourceAsMap the source document
     * @param getScore       the relevance score
     * @param getFields      the requested fields
     * @param getSortValues  the per-hit sort values
     * @param getHighlights  highlight fragments by field
     */
    public SiteSearchHit(final String getId, final String getIndex,
            final Map<String, Object> getSourceAsMap, final float getScore,
            final Map<String, Object> getFields, final List<Object> getSortValues,
            final Map<String, List<String>> getHighlights) {
        this(getId, getIndex, getSourceAsMap, getScore, getFields, getSortValues, getHighlights, null);
    }

    /**
     * Canonical constructor. Collection components default to an empty map/list when {@code null} so
     * the accessors never return {@code null} (mirrors the previous Immutables collection defaults).
     */
    public SiteSearchHit {
        getSourceAsMap = getSourceAsMap == null ? Map.of() : getSourceAsMap;
        getFields = getFields == null ? Map.of() : getFields;
        getSortValues = getSortValues == null ? List.of() : getSortValues;
        getHighlights = getHighlights == null ? Map.of() : getHighlights;
    }

    /**
     * {@inheritDoc}
     *
     * <p>Answers from the fragments this hit carries. Saves every caller the null dance — Site Search
     * only ever asks for one field ({@code content}) and turns the result straight into an array.</p>
     *
     * <p>Deliberately not {@code getOrDefault}: that substitutes the default only when the key is
     * <i>absent</i>, so a field explicitly mapped to {@code null} would come back as {@code null} and
     * NPE at the {@code toArray} on the caller's side. Both unvalidated inputs can produce that — the
     * OpenSearch adapter passes {@code Hit.highlight()} through as-is, and a {@code "highlights":
     * {"content": null}} payload survives deserialization.</p>
     */
    @Override
    public List<String> highlightsFor(final String fieldName) {
        final List<String> fragments = getHighlights.get(fieldName);
        return fragments == null ? List.of() : fragments;
    }

    /**
     * Engine metadata of this hit (version, explanation, inner hits, ...), read by templates through
     * the Elasticsearch-named getters. Hidden from {@code $json.generate} so its output does not
     * gain keys (#38914).
     *
     * @return the metadata, or {@code null} when it was not captured
     */
    @Override
    @com.fasterxml.jackson.annotation.JsonIgnore
    public @Nullable HitMetadata getMetadata() {
        return getMetadata;
    }
}
