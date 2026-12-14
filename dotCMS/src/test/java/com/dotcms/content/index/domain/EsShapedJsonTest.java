package com.dotcms.content.index.domain;

import static org.junit.Assert.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.Test;

/**
 * Unit tests for the Elasticsearch-shaped JSON that {@link ContentSearchResponse#toString()} prints
 * (#38914).
 */
public class EsShapedJsonTest {

    /**
     * Method to test: {@link ContentSearchResponse#toString()}, the bucket keys.
     * Given Scenario: a numeric histogram, a date histogram, a numeric terms and a string terms
     *          aggregation.
     * ExpectedResult: the numeric keys are JSON numbers, as Elasticsearch prints them; the string
     *          terms key stays a JSON string.
     */
    @Test
    public void testToString_WhenBucketKeysAreNumeric_ShouldPrintThemAsNumbers() throws Exception {
        final Map<String, Aggregation> tree = new LinkedHashMap<>();
        tree.put("by_len", bucketAgg("by_len", "histogram", "50.0"));
        tree.put("by_day", bucketAgg("by_day", "date_histogram", "1609459200000"));
        tree.put("by_id", bucketAgg("by_id", "lterms", "7"));
        tree.put("by_type", bucketAgg("by_type", "sterms", "Blog"));
        final ContentSearchResponse response = ContentSearchResponse.builder()
                .hits(SearchHits.builder().hits(List.of())
                        .totalHits(TotalHits.builder().value(0L).build()).build())
                .tookMillis(1L).aggregationTree(tree).build();

        final JsonNode aggs = new ObjectMapper().readTree(response.toString()).get("aggregations");
        assertTrue(aggs.toString(), firstKey(aggs, "by_len").isNumber());
        assertTrue(aggs.toString(), firstKey(aggs, "by_day").isNumber());
        assertTrue(aggs.toString(), firstKey(aggs, "by_id").isNumber());
        assertTrue(aggs.toString(), firstKey(aggs, "by_type").isTextual());
    }

    private static Aggregation bucketAgg(final String name, final String type, final String key) {
        return Aggregation.builder().name(name).type(type)
                .buckets(List.of(AggregationBucket.builder().key(key).docCount(1).build())).build();
    }

    private static JsonNode firstKey(final JsonNode aggs, final String name) {
        return aggs.get(name).get("buckets").get(0).get("key");
    }
}
