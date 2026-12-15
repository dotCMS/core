package com.dotcms.content.index.domain;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.dotcms.rendering.velocity.viewtools.JSONTool;
import com.dotmarketing.util.json.JSONObject;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import org.apache.velocity.app.VelocityEngine;
import org.junit.Test;

/**
 * Templates written for Elasticsearch walk {@code $json.generate(...).aggregations.get("asMap").<name>}.
 * When such a template is moved from {@code $estool.esSearch} to {@code $estool.search} (the neutral
 * API) the generated aggregations print keyed by name, so without help {@code get("asMap")} finds
 * nothing and the loop renders empty (#39024). On the neutral path the generated aggregations answer
 * {@code get("asMap")} with themselves, while printing exactly what they printed before.
 *
 * <p>Every template is rendered through a real Velocity engine, both the plain one and one using
 * dotCMS's {@code SecureUberspector}, the uberspector {@code system.properties} configures.</p>
 */
public class NeutralAggregationsAsMapAliasTest {

    private static final VelocityEngine SECURE_ENGINE = secureEngine();

    /** @return a Velocity engine using the uberspector dotCMS runs with */
    private static VelocityEngine secureEngine() {
        final Properties props = new Properties();
        props.setProperty("runtime.introspector.uberspect",
                "org.apache.velocity.util.introspection.SecureUberspector");
        return NeutralSearchFixtures.newEngine(props);
    }

    /**
     * A terms aggregation {@code by_folder} whose buckets nest a terms aggregation {@code by_type},
     * plus an average {@code avg_len}, under the given extra aggregations.
     *
     * @param extra aggregations added after the two above, by name
     * @return the neutral response
     */
    private static ContentSearchResponse neutral(final Map<String, Aggregation> extra) {
        final Map<String, Aggregation> tree = new LinkedHashMap<>();
        tree.put("by_folder", Aggregation.builder().name("by_folder").type("sterms")
                .buckets(List.of(bucket("/news/", 2, "Blog"), bucket("/about/", 1, "Page"))).build());
        tree.put("avg_len", Aggregation.builder().name("avg_len").type("avg")
                .metric(new MetricValue(12.5d, "12.5")).build());
        tree.putAll(extra);
        return ContentSearchResponse.builder().aggregationTree(tree).build();
    }

    /** @return the neutral response with only {@code by_folder} and {@code avg_len} */
    private static ContentSearchResponse neutral() {
        return neutral(Map.of());
    }

    /**
     * A bucket of {@code by_folder} holding one {@code by_type} bucket.
     *
     * @param key   the folder
     * @param count the document count of the bucket and of its only nested bucket
     * @param type  the key of the nested bucket
     * @return the bucket
     */
    private static AggregationBucket bucket(final String key, final long count, final String type) {
        final Aggregation byType = Aggregation.builder().name("by_type").type("sterms")
                .buckets(List.of(AggregationBucket.builder().key(type).docCount(count).build())).build();
        return AggregationBucket.builder().key(key).docCount(count)
                .subAggregations(Map.of("by_type", byType)).build();
    }

    /**
     * Renders {@code vtl} with {@code $r} and a {@link JSONTool} as {@code $json}, on the plain engine
     * and on the secure one, and checks both render the same text.
     *
     * @param vtl the template
     * @param r   the value bound to {@code $r}
     * @return the rendered text
     */
    private static String render(final String vtl, final Object r) {
        final Map<String, Object> vars = Map.of("r", r, "json", new JSONTool());
        final String plain = NeutralSearchFixtures.render(vtl, vars);
        assertEquals("the secure uberspector must resolve the template the same way",
                plain, NeutralSearchFixtures.render(SECURE_ENGINE, "alias-test-secure", vtl, vars));
        return plain;
    }

    // ------------------------------------------------------------------ the alias

    /**
     * Method to test: {@code $json.generate($results.response)} over what {@code $estool.search}
     *          returns, read by the Elasticsearch-era template.
     * Given Scenario: the template walks {@code aggregations.get("asMap").by_folder.buckets} and each
     *          bucket's {@code aggregations.get("asMap").by_type.buckets}, as written for
     *          {@code esSearch}; and the same template without {@code get("asMap")}.
     * ExpectedResult: both render every bucket and every nested bucket.
     */
    @Test
    public void testJsonGenerateResponse_WhenTemplateReadsAsMap_ShouldRenderLikeNameAccess() {
        final ContentSearchResults<Object> results = new ContentSearchResults<>(neutral(), List.of());
        final String withAsMap = "#set($results = $json.generate($r.response))"
                + "#foreach($b in $results.aggregations.get(\"asMap\").by_folder.buckets)"
                + "[$b.key:$b.docCount#foreach($t in $b.aggregations.get(\"asMap\").by_type.buckets){$t.key}#end]#end";
        final String byName = "#set($results = $json.generate($r.response))"
                + "#foreach($b in $results.aggregations.by_folder.buckets)"
                + "[$b.key:$b.docCount#foreach($t in $b.aggregations.by_type.buckets){$t.key}#end]#end";
        assertEquals("[/news/:2{Blog}][/about/:1{Page}]", render(withAsMap, results));
        assertEquals("[/news/:2{Blog}][/about/:1{Page}]", render(byName, results));
    }

    /**
     * Method to test: {@code $json.generate($r.aggregations)} on the neutral aggregations alone
     *          ({@code JSONTool.generate(Map)}).
     * Given Scenario: a template reads through {@code get("asMap")} and asks whether the key exists.
     * ExpectedResult: {@code get("asMap")} answers the same aggregations, while {@code has},
     *          {@code containsKey} and {@code keySet} show no {@code asMap} key.
     */
    @Test
    public void testJsonGenerateAggregations_WhenReadThroughAsMap_ShouldAnswerSameObjectInvisibly() {
        final String vtl = "#set($a = $json.generate($r.aggregations))"
                + "$a.get(\"asMap\").avg_len.type|$a.get(\"asMap\").get(\"asMap\").by_folder.name"
                + "|$a.get(\"asMap\").keySet().size()|$a.has(\"asMap\")|$a.containsKey(\"asMap\")|$a.keySet()";
        assertEquals("avg|by_folder|2|false|false|[by_folder, avg_len]", render(vtl, neutral()));

        final JSONObject aggs = new JSONTool().generate((Map<?, ?>) neutral().getAggregations());
        assertSame(aggs, aggs.get("asMap"));
        assertSame(aggs, aggs.get((Object) "asMap"));
        assertSame(aggs, aggs.getJSONObject("asMap"));
        assertEquals(null, aggs.opt("asMap"));
    }

    /**
     * Method to test: {@code $json.generate($bucket)} on one neutral bucket.
     * Given Scenario: the template reads the bucket's nested aggregations through
     *          {@code get("asMap")} and by name.
     * ExpectedResult: both read the nested terms aggregation.
     */
    @Test
    public void testJsonGenerateBucket_WhenNestedAggregationsReadThroughAsMap_ShouldAnswerThem() {
        final AggregationBucket news = neutral().getAggregations().get("by_folder").getBuckets().get(0);
        final String vtl = "#set($b = $json.generate($r))"
                + "$b.aggregations.get(\"asMap\").by_type.buckets.get(0).key|$b.aggregations.by_type.buckets.get(0).key";
        assertEquals("Blog|Blog", render(vtl, news));
    }

    // ------------------------------------------------------------------ printed text unchanged

    /**
     * Method to test: the text printed for the generated neutral aggregations.
     * Given Scenario: the aggregations generated with the alias, against the same map turned into a
     *          JSONObject by its constructor, which builds a plain JSONObject from the entries as
     *          {@code $json.generate} did before; and the whole response, generated and rendered.
     * ExpectedResult: the same compact and indented text, the same text written to a writer, and no
     *          {@code "asMap"} key anywhere in the printed response.
     */
    @Test
    public void testPrintedJson_WhenAliasPresent_ShouldMatchPlainJsonObject() {
        final Map<?, ?> aggregations = neutral().getAggregations();
        final JSONObject aliased = new JSONTool().generate(aggregations);
        final JSONObject plain = new JSONObject(aggregations);
        assertNotSame(JSONObject.class, aliased.getClass());
        assertSame(JSONObject.class, plain.getClass());
        assertEquals(plain.toString(), aliased.toString());
        assertEquals(plain.toString(2), aliased.toString(2));
        assertEquals(plain.write(new java.io.StringWriter()).toString(),
                aliased.write(new java.io.StringWriter()).toString());

        final ContentSearchResults<Object> results = new ContentSearchResults<>(neutral(), List.of());
        final String printed = render("$json.generate($r.response)", results);
        assertFalse(printed, printed.contains("\"asMap\""));
        assertTrue(printed, printed.contains("\"aggregations\":{\"by_folder\":"));
        assertEquals(printed, new JSONObject(results.getResponse()).toString());
    }

    /**
     * Method to test: {@code new JSONObject(Object)} (the bean constructor, reached from Java with an
     *          {@code Object}-typed argument) on the neutral aggregations.
     * Given Scenario: the aggregations passed as a bean, not as a map.
     * ExpectedResult: the bean getters print as before ({@code asMap}, {@code asList}, {@code empty}),
     *          since a constructor ignores an override that is a ready-made JSONObject.
     */
    @Test
    public void testBeanConstructor_WhenNeutralAggregations_ShouldPrintBeanGettersAsBefore() {
        final JSONObject bean = new JSONObject((Object) neutral().getAggregations());
        assertEquals(java.util.Set.of("asMap", "asList", "empty"), java.util.Set.copyOf(bean.keySet()));
    }

    // ------------------------------------------------------------------ legacy path untouched

    /**
     * Method to test: {@code $json.generate} over the legacy view ({@code $estool.esSearch}).
     * Given Scenario: the same response in the legacy view.
     * ExpectedResult: a plain JSONObject holding a real {@code asMap} key next to {@code fragment},
     *          as before; the alias is not involved.
     */
    @Test
    public void testLegacyView_WhenGenerated_ShouldKeepRealAsMapKey() {
        final JSONObject legacy = new JSONTool().generate(
                (Map<?, ?>) neutral().withLegacyBucketKeys().getAggregations());
        assertSame(JSONObject.class, legacy.getClass());
        assertEquals(java.util.Set.of("asMap", "fragment"), java.util.Set.copyOf(legacy.keySet()));
        assertNotSame(legacy, legacy.get("asMap"));
    }

    // ------------------------------------------------------------------ a real aggregation wins

    /**
     * Method to test: the alias when an aggregation has a colliding name.
     * Given Scenario: an aggregation named {@code asmap} (how a query names it after the pipeline
     *          lowercases names) and, separately, one named exactly {@code asMap}.
     * ExpectedResult: {@code asmap} never collides, since keys are case-sensitive, and the alias still
     *          answers {@code get("asMap")}; a real {@code asMap} aggregation is answered instead of
     *          the alias, and it is printed.
     */
    @Test
    public void testAlias_WhenAggregationNamedAsMap_ShouldAnswerRealAggregation() {
        final Aggregation lower = Aggregation.builder().name("asmap").type("avg")
                .metric(new MetricValue(1d, "1")).build();
        final String vtl = "#set($a = $json.generate($r.aggregations))"
                + "$a.get(\"asmap\").name|$a.get(\"asMap\").by_folder.name|$a.keySet().size()";
        assertEquals("asmap|by_folder|3", render(vtl, neutral(Map.of("asmap", lower))));

        final Aggregation exact = Aggregation.builder().name("asMap").type("avg")
                .metric(new MetricValue(2d, "2")).build();
        final ContentSearchResponse withExact = neutral(Map.of("asMap", exact));
        assertEquals("asMap|avg|3", render("#set($a = $json.generate($r.aggregations))"
                + "$a.get(\"asMap\").name|$a.get(\"asMap\").type|$a.keySet().size()", withExact));
        final JSONObject aggs = new JSONTool().generate((Map<?, ?>) withExact.getAggregations());
        assertTrue(aggs.toString(), aggs.toString().contains("\"asMap\":{"));
    }

    // ------------------------------------------------------------------ how Velocity resolves the reads

    /** A JSONObject that reports which overload of {@code get} Velocity called. */
    public static final class GetProbe extends JSONObject {

        private static final long serialVersionUID = 1L;

        /**
         * @param key the key
         * @return the name of this overload
         */
        @Override
        public Object get(final String key) {
            return "get(String)";
        }

        /**
         * @param key the key
         * @return the name of this overload
         */
        @Override
        public Object get(final Object key) {
            return "get(Object)";
        }
    }

    /**
     * Method to test: which method Velocity invokes on a JSONObject (which implements {@link Map})
     *          for {@code $o.get("k")}, for {@code $o.k}, and for {@code $o.asMap}.
     * Given Scenario: a JSONObject whose two {@code get} overloads report themselves, holding one key.
     * ExpectedResult: {@code $o.get("k")} calls {@code get(String)} (the most specific overload);
     *          {@code $o.k} calls the map's {@code get(Object)}; {@code $o.asMap} calls the bean
     *          getter {@code getAsMap()}, which answers the stored entries (here, one), not a key.
     */
    @Test
    public void testVelocityResolution_WhenReadingJsonObject_ShouldPickExpectedMethods() {
        final GetProbe probe = new GetProbe();
        probe.put("k", "v");
        assertEquals("get(String)|get(Object)|1", render("$r.get(\"k\")|$r.k|$r.asMap.size()", probe));
    }

    /**
     * Method to test: the property read {@code .asMap} (no {@code get}) on the generated aggregations.
     * Given Scenario: the neutral path and the legacy view.
     * ExpectedResult: on the neutral path {@code JSONObject.getAsMap()} answers the stored entries, so
     *          {@code .aggregations.asMap.by_folder} works with or without the alias; on the legacy view
     *          it answers the stored {@code asMap}/{@code fragment} entries, so {@code .asMap.by_folder}
     *          finds nothing, as on Elasticsearch.
     */
    @Test
    public void testAsMapProperty_WhenReadWithoutGet_ShouldUseGetAsMap() {
        final String vtl = "$json.generate($r.response).aggregations.asMap.by_folder.name"
                + "|[$!json.generate($r.response).aggregations.asMap.asMap.by_folder.name]";
        final ContentSearchResults<Object> neutral = new ContentSearchResults<>(neutral(), List.of());
        assertEquals("by_folder|[]", render(vtl, neutral));
        final String legacyVtl = "[$!json.generate($r.response).aggregations.asMap.by_folder]"
                + "|$json.generate($r.response).aggregations.asMap.asMap.by_folder.name";
        assertEquals("[]|by_folder", render(legacyVtl, neutral.withLegacyBucketKeys()));
    }
}
