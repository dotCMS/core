package com.dotcms.content.index.domain;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.Map;
import javax.annotation.Nullable;

/**
 * The lean {@link SearchHit} shape: everything a content search result needs and nothing else.
 *
 * <p>This is the hit every content query produces. It deliberately carries no highlight state — not
 * even an empty map reference — because highlighting is a Site Search concern and content queries
 * never request it. {@link SearchHit#highlightsFor(String)} therefore answers with an empty list here,
 * inherited straight from the interface, so a caller holding a {@code SearchHit} needs no type check.
 *
 * <p>Instances come from {@link SearchHit.Builder#build()}, which selects this shape whenever the
 * engine response carried no highlight fragments. It is also the deserialization target for the
 * {@link SearchHit} interface.</p>
 *
 * @param getId          the unique identifier of this search hit (the document ID)
 * @param getIndex       the index name where this search hit was found, or {@code null} if not available
 * @param getSourceAsMap the source document as a map of field names to values
 * @param getScore       the search relevance score for this hit
 * @param getFields      the document fields retrieved by the search query (additional fields beyond
 *                       the source document that were explicitly requested), empty if none were requested
 * @param getSortValues  the per-hit sort values the engine returns when the query sorts by a field
 *                       (e.g. the computed distance for a {@code _geo_distance} sort), in the order the
 *                       {@code sort} clause declared; empty for relevance-only (unsorted) queries
 * @author Fabrizio Araya
 * @see SearchHit
 * @see SiteSearchHit
 */
// metadata (#38766) is captured for the Velocity compatibility wrapper and kept out of the neutral
// Jackson JSON; its accessor is @JsonIgnore'd so $json.generate does not print it either (#38914).
@com.fasterxml.jackson.annotation.JsonIgnoreProperties({"metadata"})
public record ContentSearchHit(
        @JsonProperty("id") String getId,
        @JsonProperty("index") String getIndex,
        @JsonProperty("sourceAsMap") Map<String, Object> getSourceAsMap,
        @JsonProperty("score") float getScore,
        @JsonProperty("fields") Map<String, Object> getFields,
        @JsonProperty("sortValues") List<Object> getSortValues,
        @JsonProperty("metadata") @Nullable HitMetadata getMetadata) implements SearchHit {

    /**
     * The constructor as it was before per-hit metadata was captured, kept so code compiled against
     * it keeps working; the metadata is absent.
     *
     * @param getId         the document id
     * @param getIndex      the index the hit came from
     * @param getSourceAsMap the source document
     * @param getScore      the relevance score
     * @param getFields     the requested fields
     * @param getSortValues the per-hit sort values
     */
    public ContentSearchHit(final String getId, final String getIndex,
            final Map<String, Object> getSourceAsMap, final float getScore,
            final Map<String, Object> getFields, final List<Object> getSortValues) {
        this(getId, getIndex, getSourceAsMap, getScore, getFields, getSortValues, null);
    }

    /**
     * Canonical constructor. Collection components default to an empty map/list when {@code null} so
     * the accessors never return {@code null} (mirrors the previous Immutables collection defaults).
     */
    public ContentSearchHit {
        getSourceAsMap = getSourceAsMap == null ? Map.of() : getSourceAsMap;
        getFields = getFields == null ? Map.of() : getFields;
        getSortValues = getSortValues == null ? List.of() : getSortValues;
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
