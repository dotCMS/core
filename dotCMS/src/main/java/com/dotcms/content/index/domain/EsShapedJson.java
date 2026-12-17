package com.dotcms.content.index.domain;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Writes the neutral search types as JSON shaped like the Elasticsearch response, for templates that
 * print a response or its source whole ({@code $resp}, {@code $hit.sourceAsString}). The shape is
 * close to Elasticsearch's, not byte-identical: key order and the bookkeeping fields Elasticsearch
 * added to some aggregations can differ (#38914). Not used by any REST endpoint.
 */
final class EsShapedJson {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private EsShapedJson() {
    }

    /**
     * @param value a tree of maps, lists and scalars
     * @return its JSON text, or {@code {}} when it cannot be written
     */
    static String write(final Object value) {
        try {
            return MAPPER.writeValueAsString(value);
        } catch (final JsonProcessingException e) {
            return "{}";
        }
    }

    /**
     * @param response the neutral response
     * @return the Elasticsearch-shaped tree of the response
     */
    static Map<String, Object> response(final ContentSearchResponse response) {
        final Map<String, Object> root = new LinkedHashMap<>();
        if (response.scrollId() != null) {
            root.put("_scroll_id", response.scrollId());
        }
        root.put("took", response.tookMillis());
        root.put("timed_out", response.isTimedOut());
        if (response.getTerminatedEarly() != null) {
            root.put("terminated_early", response.getTerminatedEarly());
        }
        final Map<String, Object> shards = new LinkedHashMap<>();
        shards.put("total", response.getTotalShards());
        shards.put("successful", response.getSuccessfulShards());
        shards.put("skipped", response.getSkippedShards());
        shards.put("failed", response.getFailedShards());
        if (!response.getShardFailures().isEmpty()) {
            final List<Object> failures = new ArrayList<>();
            for (final ShardFailureInfo failure : response.getShardFailures()) {
                final Map<String, Object> f = new LinkedHashMap<>();
                f.put("shard", failure.getShard());
                f.put("index", failure.getIndex());
                f.put("node", failure.getNode());
                f.put("reason", Map.of("reason", String.valueOf(failure.getReason())));
                failures.add(f);
            }
            shards.put("failures", failures);
        }
        root.put("_shards", shards);
        root.put("hits", hits(response.hits()));
        if (!response.aggregationTree().isEmpty()) {
            root.put("aggregations", aggregations(response.aggregationTree()));
        }
        if (!response.suggest().isEmpty()) {
            root.put("suggest", response.suggest());
        }
        return root;
    }

    private static Map<String, Object> hits(final SearchHits hits) {
        final Map<String, Object> obj = new LinkedHashMap<>();
        final TotalHits total = hits.getTotalHits();
        final Map<String, Object> totalObj = new LinkedHashMap<>();
        totalObj.put("value", total.value());
        totalObj.put("relation", total.relation() == Relation.EQUAL_TO ? "eq" : "gte");
        obj.put("total", totalObj);
        obj.put("max_score", finiteOrNull(hits.getMaxScore()));
        final List<Object> list = new ArrayList<>();
        for (final SearchHit hit : hits.getHits()) {
            final Map<String, Object> h = new LinkedHashMap<>();
            h.put("_index", hit.getIndex());
            h.put("_type", hit.getType());
            h.put("_id", hit.getId());
            h.put("_score", finiteOrNull(hit.getScore()));
            h.put("_source", hit.getSourceAsMap());
            if (!hit.getSortValues().isEmpty()) {
                final List<Object> sort = new ArrayList<>();
                hit.getSortValues().forEach(v -> sort.add(v instanceof Number ? finiteOrNull((Number) v) : v));
                h.put("sort", sort);
            }
            list.add(h);
        }
        obj.put("hits", list);
        return obj;
    }

    /** Aggregation types whose bucket keys Elasticsearch prints as JSON numbers. */
    private static final java.util.Set<String> NUMERIC_KEY_TYPES =
            java.util.Set.of("histogram", "date_histogram", "lterms", "dterms");

    private static Map<String, Object> aggregations(final Map<String, Aggregation> tree) {
        final Map<String, Object> obj = new LinkedHashMap<>();
        tree.forEach((name, aggregation) -> obj.put(name, aggregation(aggregation)));
        return obj;
    }

    private static Map<String, Object> aggregation(final Aggregation aggregation) {
        final Map<String, Object> obj = new LinkedHashMap<>();
        if (aggregation.getHits() != null) {
            obj.put("hits", hits(aggregation.getHits()));
            return obj;
        }
        if (aggregation.getMetric() != null) {
            obj.put("value", finiteOrNull(aggregation.getValue()));
            if (aggregation.getValueAsString() != null) {
                obj.put("value_as_string", aggregation.getValueAsString());
            }
            return obj;
        }
        final List<Object> buckets = new ArrayList<>();
        final boolean numericKeys = NUMERIC_KEY_TYPES.contains(aggregation.getType());
        for (final AggregationBucket bucket : aggregation.getBuckets()) {
            final Map<String, Object> b = new LinkedHashMap<>();
            final Number number = numericKeys ? bucket.getKeyAsNumber() : null;
            b.put("key", number != null ? number : bucket.getKey());
            b.put("doc_count", bucket.getDocCount());
            bucket.subAggregations().forEach((name, sub) -> b.put(name, aggregation(sub)));
            buckets.add(b);
        }
        obj.put("buckets", buckets);
        return obj;
    }

    private static Object finiteOrNull(final Number value) {
        if (value instanceof Double && !Double.isFinite((Double) value)) {
            return null;
        }
        if (value instanceof Float && !Float.isFinite((Float) value)) {
            return null;
        }
        return value;
    }
}
