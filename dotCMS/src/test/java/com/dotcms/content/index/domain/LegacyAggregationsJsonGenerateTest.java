package com.dotcms.content.index.domain;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.dotcms.rendering.velocity.viewtools.JSONTool;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.util.json.JSONObject;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.Test;

/**
 * Unit tests for what {@code $json.generate(...)} prints for the aggregations of the responses that
 * {@code $estool.esSearch} / {@code $estool.esRaw} hand to templates on the compatibility path
 * (#39024).
 *
 * <p>Templates written against Elasticsearch serialize the response with {@code $json.generate} and
 * then read {@code aggregations.get("asMap").<name>.buckets}. On Elasticsearch the aggregations were
 * not a {@link java.util.Map}, so the bean constructor of {@link JSONObject} printed them through
 * their getters and {@code getAsMap()} became the {@code asMap} key. The compatibility view must print
 * the same key, while the neutral view ({@code $estool.search}, {@code $estool.raw}) keeps printing the
 * aggregations by name, as templates have relied on since #36435.</p>
 */
public class LegacyAggregationsJsonGenerateTest {

    /**
     * Method to test: the {@link JSONObject} bean constructor behind {@code $json.generate}, over the
     *          response {@code $estool.esRaw} returns on the compatibility path.
     * Given Scenario: a response with terms, histogram and metric aggregations, turned into its
     *          legacy view.
     * ExpectedResult: {@code aggregations} holds only the {@code asMap} and {@code fragment} keys,
     *          as Elasticsearch's did, with every aggregation under {@code asMap} by name and the
     *          terms buckets reachable through it.
     */
    @Test
    public void testJsonGenerate_WhenLegacyResponse_ShouldPrintAggregationsUnderAsMap() throws Exception {
        final JSONObject aggregations = new JSONObject(NeutralSearchFixtures.fullResponse().withLegacyBucketKeys())
                .getJSONObject("aggregations");

        assertEquals("aggregations must print as Elasticsearch's did, and nothing else",
                Set.of("asMap", "fragment"), aggregations.keySet());

        final JSONObject asMap = aggregations.getJSONObject("asMap");
        assertEquals(List.of("content_types", "by_len", "avg_price", "authors"), List.copyOf(asMap.keySet()));
        assertEquals("Blog", asMap.getJSONObject("content_types").getJSONArray("buckets")
                .getJSONObject(0).get("key"));
    }

    /**
     * Method to test: the {@link JSONObject} bean constructor over the sub-aggregations of a bucket on
     *          the compatibility path.
     * Given Scenario: a terms bucket carrying a {@code top_hits} sub-aggregation, in the legacy view.
     * ExpectedResult: the bucket's {@code aggregations} also print under {@code asMap}, as
     *          Elasticsearch's bucket aggregations did.
     */
    @Test
    public void testJsonGenerate_WhenLegacyBucketHasSubAggregations_ShouldPrintThemUnderAsMap() throws Exception {
        final JSONObject bucketAggregations = new JSONObject(NeutralSearchFixtures.fullResponse().withLegacyBucketKeys())
                .getJSONObject("aggregations").getJSONObject("asMap").getJSONObject("content_types")
                .getJSONArray("buckets").getJSONObject(0).getJSONObject("aggregations");

        assertTrue("asMap must be printed on bucket aggregations: " + bucketAggregations.keySet(),
                bucketAggregations.has("asMap"));
        assertTrue(bucketAggregations.getJSONObject("asMap").has("top_content"));
    }

    /**
     * Method to test: the {@link JSONObject} bean constructor over {@code $r.response} of the results
     *          {@code $estool.esSearch} returns on the compatibility path.
     * Given Scenario: search results built from the full response, turned into their legacy view.
     * ExpectedResult: both {@code $json.generate($r)} and {@code $json.generate($r.response)} print
     *          the aggregations under {@code asMap}.
     */
    @Test
    public void testJsonGenerate_WhenLegacyResults_ShouldPrintAggregationsUnderAsMap() throws Exception {
        final ContentSearchResults<Contentlet> legacy =
                new ContentSearchResults<Contentlet>(NeutralSearchFixtures.fullResponse(), List.of())
                        .withLegacyBucketKeys();

        assertTrue(new JSONObject(legacy).getJSONObject("aggregations").has("asMap"));
        assertTrue(new JSONObject(legacy.getResponse()).getJSONObject("aggregations").has("asMap"));
    }

    /**
     * Method to test: the {@link JSONObject} bean constructor over the neutral response that
     *          {@code $estool.raw} returns.
     * Given Scenario: the full response, not turned into its legacy view.
     * ExpectedResult: the aggregations print by name and there is no {@code asMap} key, as since
     *          #36435.
     */
    @Test
    public void testJsonGenerate_WhenNeutralResponse_ShouldKeepAggregationsByName() throws Exception {
        final JSONObject aggregations = new JSONObject(NeutralSearchFixtures.fullResponse())
                .getJSONObject("aggregations");

        assertFalse("the neutral view must not print asMap: " + aggregations.keySet(), aggregations.has("asMap"));
        assertEquals(List.of("content_types", "by_len", "avg_price", "authors"), List.copyOf(aggregations.keySet()));
    }

    /**
     * Method to test: a template that walks {@code $json.generate($r.response).aggregations.get("asMap")},
     *          rendered by Velocity on the compatibility path.
     * Given Scenario: the legacy view of search results and the {@code $json} viewtool.
     * ExpectedResult: the loop prints every bucket key, as it did on Elasticsearch.
     */
    @Test
    public void testRender_WhenTemplateWalksAsMapAfterJsonGenerate_ShouldPrintEveryBucket() {
        final ContentSearchResults<Contentlet> legacy =
                new ContentSearchResults<Contentlet>(NeutralSearchFixtures.fullResponse(), List.of())
                        .withLegacyBucketKeys();

        final String out = NeutralSearchFixtures.render(
                "#set($g = $json.generate($r.response))"
                        + "#foreach($b in $g.aggregations.get(\"asMap\").content_types.buckets)$b.key:$b.docCount#end",
                Map.of("r", legacy, "json", new JSONTool()));

        assertEquals("Blog:7", out);
    }

    /**
     * Method to test: direct Velocity navigation of the aggregations on the compatibility path, which
     *          must keep working once they stop being a map.
     * Given Scenario: the legacy view of a response.
     * ExpectedResult: {@code .<name>}, {@code .get("<name>")}, {@code .asMap.<name>},
     *          {@code .asMap()}, {@code .asList()}, {@code .asList}, {@code .values()}, {@code .entrySet()}, {@code .containsKey()} and {@code #foreach} over the aggregations all
     *          resolve.
     */
    @Test
    public void testRender_WhenLegacyAggregationsNavigatedDirectly_ShouldResolveEveryForm() {
        final String out = NeutralSearchFixtures.render(
                "$r.aggregations.content_types.name"
                        + "|$r.aggregations.get(\"by_len\").name"
                        + "|$r.aggregations.asMap.avg_price.name"
                        + "|$r.aggregations.asMap().size()"
                        + "|$r.aggregations.asList().size()"
                        + "|$r.aggregations.asList.size()"
                        + "|$r.aggregations.values().size()"
                        + "|$r.aggregations.containsKey('by_len')"
                        + "|#foreach($e in $r.aggregations.entrySet())$e.key=$e.value.name;#end"
                        + "|#foreach($a in $r.aggregations)$a.name,#end",
                Map.of("r", NeutralSearchFixtures.fullResponse().withLegacyBucketKeys()));

        assertEquals("content_types|by_len|avg_price|4|4|4|4|true|"
                + "content_types=content_types;by_len=by_len;avg_price=avg_price;authors=authors;|content_types,by_len,avg_price,authors,", out);
    }
}
