package com.dotcms.rest.elasticsearch;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import com.dotcms.content.index.domain.Aggregation;
import com.dotcms.content.index.domain.AggregationBucket;
import com.dotcms.content.index.domain.ContentSearchResponse;
import com.dotcms.content.index.domain.SearchHit;
import com.dotcms.content.index.domain.SearchHits;
import com.dotcms.content.index.domain.TotalHits;
import com.dotmarketing.util.json.JSONObject;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.Test;

/**
 * Pins the exact JSON that {@code /api/es/raw} and the {@code esresponse} field of
 * {@code /api/es/search} return, as built by {@code ESContentResourcePortlet#toLegacyEsJson}.
 *
 * <p>The neutral search types gain new members for the Velocity compatibility wrapper (#38914,
 * #38766). This endpoint builds its JSON by hand from those types, so anything it copies wholesale
 * would leak the new members to REST clients. These tests keep the output byte-identical (spec
 * SC-006): the expected strings were captured from the code as it was before the capture change.</p>
 *
 * <p>{@code toLegacyEsJson} is private and is reached through reflection, so the production class
 * keeps its visibility (docs/testing/BACKEND_UNIT_TESTS.md).</p>
 */
public class ESContentResourcePortletLegacyJsonTest {

    /** The legacy JSON of a response carrying hits, aggregations and suggestions, as shipped today. */
    private static final String EXPECTED_FULL_RESPONSE = "{\"took\":15,\"timed_out\":false,"
            + "\"hits\":{\"total\":{\"value\":2,\"relation\":\"eq\"},\"hits\":["
            + "{\"_id\":\"a1\",\"_index\":\"live_idx\",\"_score\":1.5,\"_source\":{\"title\":\"Alpha\"},"
            + "\"sort\":[3.25,\"x\"]},"
            + "{\"_id\":\"b2\",\"_index\":\"live_idx\",\"_score\":null,\"_source\":{\"title\":\"Beta\"}}]},"
            + "\"aggregations\":{"
            + "\"sterms#content_types\":{\"buckets\":[{\"key\":\"Blog\",\"doc_count\":7,"
            + "\"key_as_string\":\"Blog\",\"top_content\":{\"hits\":{\"total\":{\"value\":0,\"relation\":\"eq\"},\"hits\":[]}}}]},"
            + "\"histogram#by_len\":{\"buckets\":[{\"key\":\"50\",\"doc_count\":2,\"key_as_string\":\"50\"}]},"
            + "\"avg#avg_price\":{\"buckets\":[]}},"
            + "\"suggest\":{\"titleSuggest\":[{\"text\":\"helo\",\"offset\":0,\"length\":4,"
            + "\"options\":[{\"text\":\"hello\",\"score\":0.8}]}]}}";

    /**
     * Method to test: {@code ESContentResourcePortlet#toLegacyEsJson}
     * Given scenario: a neutral response with a scored hit carrying sort values, an unscored hit, a
     *          terms aggregation with a nested top-hits aggregation, a histogram, an Elasticsearch
     *          metric aggregation (kept today as an empty bucket list) and a term suggestion.
     * Expected result: the exact legacy JSON the endpoint returns today.
     */
    @Test
    public void toLegacyEsJson_fullResponse_matchesTodaysJson() throws Exception {
        assertEquals(EXPECTED_FULL_RESPONSE, toLegacyEsJson(fullResponse(suggestOption("hello", 0.8))).toString());
    }

    /**
     * Method to test: {@code ESContentResourcePortlet#toLegacyEsJson}
     * Given scenario: the same response, but its suggest options also carry {@code highlighted} and
     *          {@code freq}, which the capture adds to the neutral suggest map for the wrapper.
     * Expected result: the endpoint writes the same JSON as before, without the two new keys.
     */
    @Test
    public void toLegacyEsJson_suggestOptionWithCapturedExtras_writesOnlyTextAndScore() throws Exception {
        final Map<String, Object> option = suggestOption("hello", 0.8);
        option.put("highlighted", "<em>hello</em>");
        option.put("freq", 12);

        assertEquals(EXPECTED_FULL_RESPONSE, toLegacyEsJson(fullResponse(option)).toString());
    }

    /**
     * Method to test: {@code ESContentResourcePortlet#toLegacyEsJson}
     * Given scenario: the same response plus an OpenSearch metric aggregation, which the capture now
     *          keeps for the wrapper instead of dropping it, marked as hidden from this endpoint.
     * Expected result: the endpoint writes the same JSON as before; the OpenSearch metric aggregation
     *          does not appear, at the top level or nested inside a bucket.
     */
    @Test
    public void toLegacyEsJson_wireHiddenAggregations_areOmitted() throws Exception {
        final Aggregation hiddenTopLevel = Aggregation.builder()
                .name("os_avg").type("avg").wireHidden(true).build();
        final Aggregation hiddenNested = Aggregation.builder()
                .name("os_sum").type("sum").wireHidden(true).build();

        final ContentSearchResponse base = fullResponse(suggestOption("hello", 0.8));
        final Map<String, Aggregation> tree = new LinkedHashMap<>();
        base.aggregationTree().forEach((name, aggregation) -> {
            if ("content_types".equals(name)) {
                final AggregationBucket blog = aggregation.getBuckets().get(0);
                final Map<String, Aggregation> subs = new LinkedHashMap<>(blog.getAggregations());
                subs.put("os_sum", hiddenNested);
                tree.put(name, Aggregation.builder().name(name).type(aggregation.getType())
                        .buckets(List.of(AggregationBucket.builder().key(blog.getKey())
                                .docCount(blog.getDocCount()).subAggregations(subs).build()))
                        .build());
            } else {
                tree.put(name, aggregation);
            }
        });
        tree.put("os_avg", hiddenTopLevel);

        final ContentSearchResponse withHidden = ContentSearchResponse.builder()
                .hits(base.hits()).tookMillis(base.tookMillis())
                .aggregationTree(tree).suggest(base.suggest()).build();

        assertEquals(EXPECTED_FULL_RESPONSE, toLegacyEsJson(withHidden).toString());
    }

    /**
     * Method to test: {@code ESContentResourcePortlet#toLegacyEsJson}
     * Given Scenario: a numeric histogram whose keys the neutral model keeps in decimal form
     *          ({@code "50.0"}, {@code "50.5"}), as both engines now produce them.
     * ExpectedResult: an integral key is written as before, without decimals ({@code "50"});
     *          a fractional key keeps its decimals ({@code "50.5"}), so two buckets never share a key.
     *          Both rules apply to {@code key} and {@code key_as_string}.
     */
    @Test
    public void toLegacyEsJson_numericHistogramKeys_integralAsBeforeFractionalKept() throws Exception {
        final Aggregation histogram = Aggregation.builder().name("by_len").type("histogram")
                .buckets(List.of(AggregationBucket.builder().key("50.0").docCount(2).build(),
                        AggregationBucket.builder().key("50.5").docCount(1).build()))
                .build();
        final ContentSearchResponse response = ContentSearchResponse.builder()
                .hits(SearchHits.builder().hits(List.of())
                        .totalHits(TotalHits.builder().value(0L).build()).build())
                .tookMillis(1L).aggregationTree(Map.of("by_len", histogram)).build();

        final JSONObject buckets0 = toLegacyEsJson(response).getJSONObject("aggregations")
                .getJSONObject("histogram#by_len").getJSONArray("buckets").getJSONObject(0);
        final JSONObject buckets1 = toLegacyEsJson(response).getJSONObject("aggregations")
                .getJSONObject("histogram#by_len").getJSONArray("buckets").getJSONObject(1);
        assertEquals("50", buckets0.get("key"));
        assertEquals("50", buckets0.get("key_as_string"));
        assertEquals("50.5", buckets1.get("key"));
        assertEquals("50.5", buckets1.get("key_as_string"));
    }

    /**
     * Method to test: {@code ESContentResourcePortlet#toLegacyEsJson}
     * Given Scenario: a {@code date_histogram} bucket that now carries the engine-formatted key
     *          ({@code 2024-01-15}) for Velocity.
     * ExpectedResult: this endpoint keeps writing the epoch-millis in both {@code key} and
     *          {@code key_as_string}, as it did before (#38766: no change to this JSON).
     */
    @Test
    public void toLegacyEsJson_dateHistogramKeys_areWrittenAsBefore() throws Exception {
        final long epochMillis = 1705276800000L;
        final Aggregation histogram = Aggregation.builder().name("by_day").type("date_histogram")
                .buckets(List.of(AggregationBucket.fromOS(
                        org.opensearch.client.opensearch._types.aggregations.DateHistogramBucket.of(
                                bk -> bk.key(epochMillis).keyAsString("2024-01-15").docCount(4L)))))
                .build();
        final ContentSearchResponse response = ContentSearchResponse.builder()
                .hits(SearchHits.builder().hits(List.of())
                        .totalHits(TotalHits.builder().value(0L).build()).build())
                .tookMillis(1L).aggregationTree(Map.of("by_day", histogram)).build();

        final JSONObject bucket = toLegacyEsJson(response).getJSONObject("aggregations")
                .getJSONObject("date_histogram#by_day").getJSONArray("buckets").getJSONObject(0);
        assertEquals(String.valueOf(epochMillis), bucket.get("key"));
        assertEquals(String.valueOf(epochMillis), bucket.get("key_as_string"));
    }

    /**
     * Method to test: {@code ESContentResourcePortlet#toLegacyEsJson}
     * Given Scenario: a query with only metric aggregations, which OpenSearch now captures but
     *          this endpoint hides (they used to be dropped, leaving no aggregations at all).
     * ExpectedResult: no {@code aggregations} key, as before.
     */
    @Test
    public void toLegacyEsJson_onlyWireHiddenAggregations_writesNoAggregationsKey() throws Exception {
        final ContentSearchResponse response = ContentSearchResponse.builder()
                .hits(SearchHits.builder().hits(List.of())
                        .totalHits(TotalHits.builder().value(0L).build()).build())
                .tookMillis(1L)
                .aggregationTree(Map.of("os_avg",
                        Aggregation.builder().name("os_avg").type("avg").wireHidden(true).build()))
                .build();

        final JSONObject json = toLegacyEsJson(response);
        assertFalse("no aggregations key expected: " + json, json.has("aggregations"));
    }

    private static ContentSearchResponse fullResponse(final Map<String, Object> suggestOption) {
        final SearchHit scored = SearchHit.builder()
                .id("a1").index("live_idx").score(1.5f)
                .sourceAsMap(orderedMap("title", "Alpha"))
                .sortValues(List.of(3.25d, "x"))
                .build();
        final SearchHit unscored = SearchHit.builder()
                .id("b2").index("live_idx").score(Float.NaN)
                .sourceAsMap(orderedMap("title", "Beta"))
                .build();
        final SearchHits hits = SearchHits.builder()
                .addHits(scored).addHits(unscored)
                .totalHits(TotalHits.builder().value(2L).build())
                .build();

        final Aggregation topContent = Aggregation.builder()
                .name("top_content").type("top_hits").hits(SearchHits.empty()).build();
        final Aggregation contentTypes = Aggregation.builder()
                .name("content_types").type("sterms")
                .buckets(List.of(AggregationBucket.builder().key("Blog").docCount(7)
                        .subAggregations(Map.of("top_content", topContent)).build()))
                .build();
        final Aggregation byLen = Aggregation.builder()
                .name("by_len").type("histogram")
                .buckets(List.of(AggregationBucket.builder().key("50").docCount(2).build()))
                .build();
        final Aggregation avgPrice = Aggregation.builder().name("avg_price").type("avg").build();

        final Map<String, Aggregation> tree = new LinkedHashMap<>();
        tree.put("content_types", contentTypes);
        tree.put("by_len", byLen);
        tree.put("avg_price", avgPrice);

        final Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("text", "helo");
        entry.put("offset", 0);
        entry.put("length", 4);
        entry.put("options", List.of(suggestOption));
        final Map<String, Object> suggest = new LinkedHashMap<>();
        suggest.put("titleSuggest", List.of(entry));

        return ContentSearchResponse.builder()
                .hits(hits).tookMillis(15L).aggregationTree(tree).suggest(suggest).build();
    }

    private static Map<String, Object> suggestOption(final String text, final double score) {
        final Map<String, Object> option = new LinkedHashMap<>();
        option.put("text", text);
        option.put("score", score);
        return option;
    }

    private static Map<String, Object> orderedMap(final String key, final Object value) {
        final Map<String, Object> map = new LinkedHashMap<>();
        map.put(key, value);
        return map;
    }

    private static JSONObject toLegacyEsJson(final ContentSearchResponse response) throws Exception {
        final Method method = ESContentResourcePortlet.class
                .getDeclaredMethod("toLegacyEsJson", ContentSearchResponse.class);
        method.setAccessible(true);
        try {
            return (JSONObject) method.invoke(null, response);
        } catch (final InvocationTargetException e) {
            throw (Exception) e.getCause();
        }
    }
}
