package com.dotcms.content.index.domain;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import com.dotcms.content.elasticsearch.business.ESSearchResults;
import com.dotcms.rendering.velocity.viewtools.JSONTool;
import com.dotmarketing.util.json.JSONArray;
import com.dotmarketing.util.json.JSONObject;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.lang.reflect.Method;
import java.util.Iterator;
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

/**
 * Templates written for Elasticsearch read {@code $json.generate(...)} of what {@code $estool.esSearch}
 * and {@code $estool.esRaw} return (#39024). Elasticsearch's {@code Aggregations} is not a map, so its
 * JSON is {@code {"asMap": {...}, "fragment": true}}, and templates walk
 * {@code .aggregations.get("asMap").<name>.buckets}. When those calls are served by the neutral search
 * the same template must print the same text.
 *
 * <p>Every expectation is checked against Elasticsearch itself: the same search response is parsed
 * into Elasticsearch's own types (as the high-level client does) and into the neutral types, and both
 * are rendered through the same template.</p>
 */
public class LegacyAggregationsJsonGenerateTest {

    /** A response with a terms aggregation whose buckets nest a terms aggregation, plus an avg. */
    private static final String ES_RESPONSE = "{\"took\":5,\"timed_out\":false,"
            + "\"_shards\":{\"total\":1,\"successful\":1,\"skipped\":0,\"failed\":0},"
            + "\"hits\":{\"total\":{\"value\":3,\"relation\":\"eq\"},\"max_score\":null,\"hits\":[]},"
            + "\"aggregations\":{"
            + "\"sterms#by_folder\":{\"doc_count_error_upper_bound\":0,\"sum_other_doc_count\":0,\"buckets\":["
            + "{\"key\":\"/news/\",\"doc_count\":2,\"sterms#by_type\":{\"doc_count_error_upper_bound\":0,"
            + "\"sum_other_doc_count\":0,\"buckets\":[{\"key\":\"Blog\",\"doc_count\":2}]}},"
            + "{\"key\":\"/about/\",\"doc_count\":1,\"sterms#by_type\":{\"doc_count_error_upper_bound\":0,"
            + "\"sum_other_doc_count\":0,\"buckets\":[{\"key\":\"Page\",\"doc_count\":1}]}}"
            + "]},"
            + "\"avg#avg_len\":{\"value\":12.5}"
            + "}}";

    /**
     * Keys Elasticsearch's terms aggregation and bucket print that the neutral search does not
     * capture. They are left out of every structural comparison below.
     */
    private static final Set<String> NOT_CAPTURED = Set.of("docCountError", "sumOfOtherDocCounts");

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

    /** @return what {@code $estool.esRaw} returns on the neutral path for {@link #ES_RESPONSE} */
    private static ContentSearchResponse legacyRaw() {
        return ContentSearchResponse.from(es).withLegacyBucketKeys();
    }

    /** @return what {@code $estool.raw} returns for {@link #ES_RESPONSE} */
    private static ContentSearchResponse neutralRaw() {
        return ContentSearchResponse.from(es);
    }

    /** Renders {@code vtl} with {@code $r} bound to {@code r} and {@code $json} to a {@link JSONTool}. */
    private static String render(final String vtl, final Object r) {
        return NeutralSearchFixtures.render(vtl, Map.of("r", r, "json", new JSONTool()));
    }

    /** Removes {@link #NOT_CAPTURED} keys at every depth, so two JSON trees can be compared. */
    private static Object strip(final Object json) throws Exception {
        if (json instanceof JSONObject) {
            final JSONObject object = (JSONObject) json;
            final JSONObject copy = new JSONObject();
            final Iterator<?> keys = object.keys();
            while (keys.hasNext()) {
                final String key = (String) keys.next();
                if (!NOT_CAPTURED.contains(key)) {
                    copy.put(key, strip(object.get(key)));
                }
            }
            return copy;
        }
        if (json instanceof JSONArray) {
            final JSONArray array = (JSONArray) json;
            final JSONArray copy = new JSONArray();
            for (int i = 0; i < array.length(); i++) {
                copy.put(strip(array.get(i)));
            }
            return copy;
        }
        return json;
    }

    /** Asserts two JSON trees are equal once {@link #NOT_CAPTURED} keys are removed. */
    private static void assertSameJson(final Object expected, final Object actual) throws Exception {
        // the vendored JSONObject compares by identity; reparse both through Jackson to compare trees
        final ObjectMapper mapper = new ObjectMapper();
        assertEquals(mapper.readTree(strip(expected).toString()), mapper.readTree(strip(actual).toString()));
    }

    // ------------------------------------------------------------------ $estool.esSearch

    /**
     * Method to test: {@code $json.generate($rawResults.response)} over what {@code $estool.esSearch}
     *          returns on the neutral path.
     * Given Scenario: the template from the issue, which walks
     *          {@code $results.aggregations.get("asMap").by_folder.buckets} and each bucket's nested
     *          {@code aggregations.get("asMap").by_type.buckets}, and prints {@code aggregations.fragment}.
     * ExpectedResult: the same text Elasticsearch's {@code ESSearchResults} renders, with every bucket.
     */
    @Test
    public void testEsSearchJsonGenerate_WhenTemplateReadsAsMap_ShouldRenderLikeElasticsearch() {
        final String vtl = "#set($results = $json.generate($rawResults.response))"
                + "#foreach($b in $results.aggregations.get(\"asMap\").by_folder.buckets)"
                + "[$b.key:$b.docCount#foreach($t in $b.aggregations.get(\"asMap\").by_type.buckets){$t.key}#end]#end"
                + "|$results.aggregations.fragment";
        final String expected = NeutralSearchFixtures.render(vtl,
                Map.of("rawResults", new ESSearchResults(es, List.of()), "json", new JSONTool()));
        assertEquals("[/news/:2{Blog}][/about/:1{Page}]|true", expected);

        final ContentSearchResults<Object> legacy =
                new ContentSearchResults<>(neutralRaw(), List.of()).withLegacyBucketKeys();
        assertEquals(expected, NeutralSearchFixtures.render(vtl,
                Map.of("rawResults", legacy, "json", new JSONTool())));
    }

    // ------------------------------------------------------------------ $estool.esRaw

    /**
     * Method to test: {@code $json.generate($r)} and {@code $json.generate($r.aggregations)} over what
     *          {@code $estool.esRaw} returns on the neutral path.
     * Given Scenario: a template that reads {@code get("asMap")} and {@code fragment} from the whole
     *          response and from the aggregations alone (Velocity picks {@code generate(Map)} for the neutral
     *          aggregations, {@code generate(Object)} for Elasticsearch's).
     * ExpectedResult: the same text Elasticsearch's {@code SearchResponse} renders.
     */
    @Test
    public void testEsRawJsonGenerate_WhenTemplateReadsAsMap_ShouldRenderLikeElasticsearch() {
        final String vtl = "#set($whole = $json.generate($r))#set($aggs = $json.generate($r.aggregations))"
                + "#foreach($b in $whole.aggregations.get(\"asMap\").by_folder.buckets)$b.keyAsString=$b.docCount,#end"
                + "|$aggs.fragment|$aggs.get(\"asMap\").keySet().size()"
                + "|$aggs.get(\"asMap\").avg_len.value|$aggs.get(\"asMap\").by_folder.buckets.get(0).fragment"
                // on a JSONObject the property .asMap is JSONObject.getAsMap() (its own entries), not
                // the "asMap" key, so this read finds nothing on Elasticsearch either
                + "|[$!whole.aggregations.asMap.by_folder]";
        final String expected = render(vtl, es);
        assertEquals("/news/=2,/about/=1,|true|2|12.5|true|[]", expected);
        assertEquals(expected, render(vtl, legacyRaw()));
    }

    /**
     * Method to test: the JSON {@code $json.generate} prints for the aggregations, as a tree.
     * Given Scenario: the response, the aggregations and one bucket generated alone, on
     *          Elasticsearch and on the neutral path.
     * ExpectedResult: the same JSON at every level (container, aggregation, bucket, nested
     *          aggregations), except the error bounds of terms aggregations, which are not captured.
     */
    @Test
    public void testEsRawJsonGenerate_WhenComparedAsTree_ShouldMatchElasticsearch() throws Exception {
        assertSameJson(new JSONObject(es).get("aggregations"),
                new JSONObject(legacyRaw()).get("aggregations"));
        assertSameJson(new JSONTool().generate(es.getAggregations()),
                new JSONTool().generate((Map<?, ?>) legacyRaw().getAggregations()));

        final Object esBucket = ((org.elasticsearch.search.aggregations.bucket.terms.Terms)
                es.getAggregations().get("by_folder")).getBuckets().get(0);
        assertSameJson(new JSONTool().generate(esBucket),
                new JSONTool().generate(legacyRaw().getAggregations().get("by_folder").getBuckets().get(0)));
    }

    // ------------------------------------------------------------------ unchanged outputs

    /**
     * Method to test: {@code $json.generate} over what {@code $estool.raw} / {@code $estool.search}
     *          return (the neutral API, not the Elasticsearch compatibility path).
     * Given Scenario: the same response, not in the legacy view.
     * ExpectedResult: aggregations keyed by name as before (#36435), with no {@code asMap} and no
     *          {@code fragment} key at any level.
     */
    @Test
    public void testNeutralJsonGenerate_WhenNotLegacyView_ShouldStayKeyedByName() throws Exception {
        final JSONObject aggs = new JSONObject(neutralRaw()).getJSONObject("aggregations");
        assertEquals(Set.of("by_folder", "avg_len"), Set.copyOf(aggs.keySet()));
        final JSONObject bucket = aggs.getJSONObject("by_folder").getJSONArray("buckets").getJSONObject(0);
        assertFalse(bucket.toString(), bucket.has("fragment"));
        assertTrue(bucket.toString(), bucket.getJSONObject("aggregations").has("by_type"));
        assertFalse(aggs.getJSONObject("by_folder").has("fragment"));

        assertEquals("2|by_folder", render(
                "#set($a = $json.generate($r.aggregations))$a.keySet().size()|$a.by_folder.name", neutralRaw()));
        assertEquals("[/news/:2][/about/:1]", render(
                "#foreach($b in $json.generate($r).aggregations.by_folder.buckets)[$b.key:$b.docCount]#end",
                new ContentSearchResults<>(neutralRaw(), List.of()).getResponse()));
    }

    /**
     * Method to test: Jackson serialization of the neutral types, which feeds the REST endpoints.
     * Given Scenario: the legacy view and the neutral response of the same search.
     * ExpectedResult: the same JSON; the legacy view adds nothing to the Jackson output.
     */
    @Test
    public void testJackson_WhenLegacyView_ShouldMatchNeutralOutput() throws Exception {
        final ObjectMapper mapper = new ObjectMapper();
        assertEquals(mapper.writeValueAsString(neutralRaw()), mapper.writeValueAsString(legacyRaw()));
        assertEquals(mapper.writeValueAsString(neutralRaw().getAggregations()),
                mapper.writeValueAsString(legacyRaw().getAggregations()));
    }

    // ------------------------------------------------------------------ Velocity navigation

    /**
     * Method to test: direct Velocity navigation of the aggregations returned on the neutral path,
     *          as templates written for Elasticsearch and for the 26.12.11 wrapper read them.
     * Given Scenario: name access, {@code get}, {@code asMap}, {@code asList}, {@code entrySet},
     *          {@code values}, {@code keySet}, {@code containsKey}, {@code size}, iterating an
     *          aggregation, and a bucket's nested aggregations.
     * ExpectedResult: the same text in the legacy view and in the neutral response.
     */
    @Test
    public void testVelocityNavigation_WhenLegacyView_ShouldMatchNeutralAndWrapperReads() {
        final String vtl = "#set($a = $r.aggregations)"
                + "$a.by_folder.buckets.size()|$a.get(\"by_folder\").name|$a.asMap.by_folder.name"
                + "|$a.asMap().size()|$a.asList().size()|$a.getAsList().size()|$a.size()"
                + "|$a.containsKey(\"avg_len\")|$a.keySet()"
                + "|#foreach($e in $a.entrySet())$e.key=$e.value.type,#end"
                + "|#foreach($x in $a.values())$x.name,#end"
                + "|#foreach($b in $a.by_folder)$b.key>$b.aggregations.asMap.by_type.buckets.get(0).key,#end"
                + "|$a.avg_len.value";
        final String expected = "2|by_folder|by_folder|2|2|2|2|true|[by_folder, avg_len]"
                + "|by_folder=sterms,avg_len=avg,|by_folder,avg_len,|/news/>Blog,/about/>Page,|12.5";
        assertEquals(expected, render(vtl, neutralRaw()));
        assertEquals(expected, render(vtl, legacyRaw()));
        assertNotNull(legacyRaw().getAggregations().get("by_folder"));
    }
}
