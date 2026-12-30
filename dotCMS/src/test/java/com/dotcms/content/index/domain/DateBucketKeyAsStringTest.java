package com.dotcms.content.index.domain;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.dotcms.rendering.velocity.viewtools.JSONTool;
import com.dotmarketing.util.json.JSONObject;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.elasticsearch.action.search.SearchResponse;
import org.elasticsearch.client.RestHighLevelClient;
import org.elasticsearch.common.xcontent.DeprecationHandler;
import org.elasticsearch.common.xcontent.NamedXContentRegistry;
import org.elasticsearch.common.xcontent.XContentParser;
import org.elasticsearch.common.xcontent.XContentType;
import org.junit.BeforeClass;
import org.junit.Test;
import org.opensearch.client.opensearch._types.aggregations.DateHistogramBucket;

/**
 * {@code $bucket.keyAsString} on a {@code date_histogram} bucket prints the date the search engine
 * formatted, as Elasticsearch's own types did, through every {@code $estool} call: {@code search},
 * {@code raw} and {@code esSearch}. Before #39024 the neutral types printed epoch-milliseconds outside
 * the {@code esSearch} legacy view, so templates using {@code search} changed output on upgrade.
 */
public class DateBucketKeyAsStringTest {

    /** January 2024 at UTC midnight, as epoch-milliseconds. */
    private static final long JAN_2024 = 1704067200000L;

    /** A response with a date_histogram (query format {@code yyyy-MM}) and a terms aggregation. */
    private static final String ES_RESPONSE = "{\"took\":5,\"timed_out\":false,"
            + "\"_shards\":{\"total\":1,\"successful\":1,\"skipped\":0,\"failed\":0},"
            + "\"hits\":{\"total\":{\"value\":5,\"relation\":\"eq\"},\"max_score\":null,\"hits\":[]},"
            + "\"aggregations\":{"
            + "\"date_histogram#by_month\":{\"buckets\":["
            + "{\"key_as_string\":\"2024-01\",\"key\":1704067200000,\"doc_count\":3},"
            + "{\"key_as_string\":\"2024-02\",\"key\":1706745600000,\"doc_count\":2}]},"
            + "\"sterms#by_type\":{\"doc_count_error_upper_bound\":0,\"sum_other_doc_count\":0,"
            + "\"buckets\":[{\"key\":\"Blog\",\"doc_count\":5}]}"
            + "}}";

    private static SearchResponse es;

    /** Parses {@link #ES_RESPONSE} into Elasticsearch's own types, as the high-level client does. */
    @BeforeClass
    public static void parseElasticsearchResponse() throws Exception {
        final Method registry = RestHighLevelClient.class.getDeclaredMethod("getDefaultNamedXContents");
        registry.setAccessible(true);
        @SuppressWarnings("unchecked")
        final List<NamedXContentRegistry.Entry> entries = (List<NamedXContentRegistry.Entry>) registry.invoke(null);
        try (XContentParser parser = XContentType.JSON.xContent().createParser(
                new NamedXContentRegistry(entries), DeprecationHandler.THROW_UNSUPPORTED_OPERATION, ES_RESPONSE)) {
            es = SearchResponse.fromXContent(parser);
        }
    }

    /** Renders {@code vtl} with {@code $r} bound to {@code r} and {@code $json} to a {@link JSONTool}. */
    private static String render(final String vtl, final Object r) {
        return NeutralSearchFixtures.render(vtl, Map.of("r", r, "json", new JSONTool()));
    }

    /** @return a neutral OpenSearch date_histogram bucket for January 2024, formatted {@code 2024-01} */
    private static AggregationBucket osJanuary() {
        return AggregationBucket.fromOS(DateHistogramBucket.of(
                bk -> bk.key(JAN_2024).keyAsString("2024-01").docCount(3L)));
    }

    /**
     * Method to test: {@code $bucket.keyAsString} over what {@code $estool.search} / {@code raw} return.
     * Given Scenario: the same date_histogram response, as Elasticsearch's {@code SearchResponse}
     *          (what {@code $estool.raw} returned before the neutral types) and as the neutral response.
     * ExpectedResult: the neutral response prints the formatted dates, exactly what Elasticsearch's
     *          printed, so a template keeps rendering the same after the upgrade.
     */
    @Test
    public void testKeyAsString_WhenDateHistogram_ShouldPrintWhatElasticsearchPrinted() {
        final String vtl = "#foreach($b in $r.aggregations.get(\"by_month\").buckets)$b.keyAsString,#end";
        final String esText = render(vtl, es);
        assertEquals("2024-01,2024-02,", esText);

        assertEquals(esText, render(vtl, ContentSearchResponse.from(es)));
    }

    /**
     * Method to test: {@code $bucket.keyAsString}, {@code key} and {@code keyAsNumber} on the neutral
     *          OpenSearch bucket, in the default view and in the {@code esSearch} legacy view.
     * Given Scenario: a date_histogram bucket built from OpenSearch's response, and a terms bucket.
     * ExpectedResult: {@code keyAsString} is the formatted date in both views; {@code key} and
     *          {@code keyAsNumber} stay epoch-milliseconds; a terms bucket answers with its key.
     */
    @Test
    public void testKeyAsString_WhenOpenSearchBucket_ShouldPrintTheDateInEveryView() {
        final String vtl = "$b.keyAsString|$b.key|$b.keyAsNumber|$l.keyAsString|$t.keyAsString";
        assertEquals("2024-01|" + JAN_2024 + "|" + JAN_2024 + "|2024-01|Blog", NeutralSearchFixtures.render(vtl,
                Map.of("b", osJanuary(), "l", osJanuary().withLegacyKeyAsString(),
                        "t", AggregationBucket.builder().key("Blog").docCount(1).build())));
    }

    /**
     * Method to test: the JSON printed for a date bucket.
     * Given Scenario: the neutral date bucket and its legacy view ({@code esSearch}/{@code esRaw}),
     *          printed by {@code $json.generate} (the {@link JSONObject} bean walk) and by Jackson.
     * ExpectedResult: both template views print the formatted date as {@code keyAsString}, the legacy
     *          view keeps exactly the members Elasticsearch's bucket printed, and Jackson prints the
     *          formatted date as {@code keyAsString} next to the epoch-millis {@code key} and
     *          {@code keyAsNumber}, without exposing {@code formattedKey}. No REST endpoint serializes a
     *          bucket with Jackson ({@code /api/es/raw} writes its own JSON).
     */
    @Test
    public void testKeyAsString_WhenPrintedAsJson_ShouldCarryTheDate() throws Exception {
        final AggregationBucket neutral = osJanuary();
        final JSONObject neutralJson = new JSONObject(neutral);
        assertFalse(neutralJson.toString(), neutralJson.has("formattedKey"));
        assertEquals("2024-01", neutralJson.get("keyAsString"));

        final JSONObject legacyJson = (JSONObject) new JSONTool().generate(neutral.withLegacyKeyAsString());
        assertEquals(Set.of("key", "keyAsString", "docCount", "aggregations", "fragment"),
                Set.copyOf(legacyJson.keySet()));
        assertEquals("2024-01", legacyJson.get("keyAsString"));

        final String jackson = new ObjectMapper().writeValueAsString(neutral);
        assertFalse(jackson, jackson.contains("formattedKey"));
        assertTrue(jackson, jackson.contains("\"keyAsString\":\"2024-01\""));
        assertTrue(jackson, jackson.contains("\"key\":\"" + JAN_2024 + "\""));
    }
}
