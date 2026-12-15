package com.dotcms.content.index.domain;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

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
 * A template moved from {@code $estool.esSearch} to {@code $estool.search} / {@code $estool.raw}
 * must still be able to print the date of a {@code date_histogram} bucket. On Elasticsearch's own
 * types {@code $bucket.keyAsString} was that date; on the neutral types it is epoch-milliseconds, and
 * the date is reached as {@code $bucket.formattedKey} (#39024).
 */
public class FormattedDateKeyTest {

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
     * Method to test: {@code $bucket.formattedKey} over what {@code $estool.raw} returns.
     * Given Scenario: the same date_histogram response, as Elasticsearch's {@code SearchResponse}
     *          (what {@code $estool.raw} returned before the neutral types) and as the neutral response.
     * ExpectedResult: {@code $bucket.formattedKey} on the neutral response prints what
     *          {@code $bucket.keyAsString} printed on Elasticsearch's, the formatted dates.
     */
    @Test
    public void testFormattedKey_WhenDateHistogram_ShouldPrintWhatElasticsearchKeyAsStringPrinted() {
        final String esText = render(
                "#foreach($b in $r.aggregations.get(\"by_month\").buckets)$b.keyAsString,#end", es);
        assertEquals("2024-01,2024-02,", esText);

        assertEquals(esText, render(
                "#foreach($b in $r.aggregations.get(\"by_month\").buckets)$b.formattedKey,#end",
                ContentSearchResponse.from(es)));
    }

    /**
     * Method to test: {@code $bucket.formattedKey} and {@code $bucket.keyAsString} on the neutral
     *          OpenSearch bucket.
     * Given Scenario: a date_histogram bucket built from OpenSearch's response, and a terms bucket.
     * ExpectedResult: {@code formattedKey} is the formatted date; {@code keyAsString} and {@code key}
     *          stay epoch-milliseconds; a terms bucket has no formatted key ({@code $!b.formattedKey}
     *          prints nothing).
     */
    @Test
    public void testFormattedKey_WhenOpenSearchBucket_ShouldPrintDateAndLeaveKeyAsStringAlone() {
        final String vtl = "$b.formattedKey|$b.keyAsString|$b.key|[$!t.formattedKey]";
        assertEquals("2024-01|" + JAN_2024 + "|" + JAN_2024 + "|[]", NeutralSearchFixtures.render(vtl,
                Map.of("b", osJanuary(), "t", AggregationBucket.builder().key("Blog").docCount(1).build())));
    }

    /**
     * Method to test: the JSON printed for a bucket once {@code getFormattedKey()} exists.
     * Given Scenario: the neutral date bucket and its legacy view ({@code esSearch}/{@code esRaw}),
     *          printed by {@code $json.generate} (the {@link JSONObject} bean walk) and by Jackson.
     * ExpectedResult: no {@code formattedKey} member anywhere; the legacy view prints exactly the
     *          members Elasticsearch's bucket printed. The getter adds nothing to any JSON.
     */
    @Test
    public void testFormattedKey_WhenPrintedAsJson_ShouldAddNothing() throws Exception {
        final AggregationBucket neutral = osJanuary();
        final JSONObject neutralJson = new JSONObject(neutral);
        assertFalse(neutralJson.toString(), neutralJson.has("formattedKey"));
        assertEquals(String.valueOf(JAN_2024), neutralJson.get("keyAsString"));

        final JSONObject legacyJson = (JSONObject) new JSONTool().generate(neutral.withLegacyKeyAsString());
        assertEquals(Set.of("key", "keyAsString", "docCount", "aggregations", "fragment"),
                Set.copyOf(legacyJson.keySet()));
        assertEquals("2024-01", legacyJson.get("keyAsString"));

        final String jackson = new ObjectMapper().writeValueAsString(neutral);
        assertFalse(jackson, jackson.contains("formattedKey"));
        assertFalse(jackson, jackson.contains("2024-01"));
    }
}
