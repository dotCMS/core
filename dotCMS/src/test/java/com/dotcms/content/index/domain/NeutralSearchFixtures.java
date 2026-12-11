package com.dotcms.content.index.domain;

import java.io.StringWriter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import com.dotcms.rendering.velocity.util.VelocityUtil;
import java.util.concurrent.Callable;
import org.apache.velocity.VelocityContext;
import org.apache.velocity.app.VelocityEngine;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

/**
 * Neutral search values and a plain Velocity engine, shared by the unit tests that render
 * Elasticsearch-era templates over the neutral search types.
 */
public final class NeutralSearchFixtures {

    private NeutralSearchFixtures() {
    }

    /** A hit carrying every optional value a query can ask for, shaped like an OpenSearch hit. */
    public static SearchHit fullHit() {
        final Map<String, Object> source = new LinkedHashMap<>();
        source.put("identifier", "id-1");
        source.put("title", "Alpha");
        return SearchHit.builder()
                .id("a1").index("live_idx").score(1.5f)
                .sourceAsMap(source)
                .sortValues(List.of(3.25d, "x"))
                .highlights(Map.of("title", List.of("<em>Alpha</em>")))
                .metadata(new HitMetadata(3L, 10L, 1L,
                        new HitExplanation(1.5f, "sum of", List.of(new HitExplanation(1.0f, "weight", List.of()))),
                        Map.of("comments", hits(List.of(SearchHit.builder().id("c1").index("live_idx").build()), 1L, null)),
                        List.of("byTitle"),
                        Map.of("tags", List.of("x", "y"))))
                .build();
    }

    /** A hit from a query that asked for none of the optional values, and carries no score. */
    public static SearchHit bareHit() {
        return SearchHit.builder().id("b2").index("live_idx").score(Float.NaN)
                .metadata(new HitMetadata(null, null, null, null, Map.of(), List.of(), Map.of()))
                .build();
    }

    public static SearchHits hits(final List<SearchHit> hits, final long total, final Float maxScore) {
        return hits(hits, total, Relation.EQUAL_TO, maxScore);
    }

    public static SearchHits hits(final List<SearchHit> hits, final long total, final Relation relation,
            final Float maxScore) {
        return SearchHits.builder().hits(hits)
                .totalHits(TotalHits.builder().value(total).relation(relation).build())
                .maxScore(maxScore).build();
    }

    /** Terms with a nested top_hits, a histogram, an avg and a cardinality aggregation. */
    public static Map<String, Aggregation> aggregations() {
        final Map<String, Aggregation> tree = new LinkedHashMap<>();
        tree.put("content_types", Aggregation.builder().name("content_types").type("sterms")
                .metadata(Map.of("unit", "docs"))
                .buckets(List.of(AggregationBucket.builder().key("Blog").docCount(7)
                        .subAggregations(Map.of("top_content", Aggregation.builder().name("top_content")
                                .type("top_hits").hits(hits(List.of(fullHit()), 1L, 1.5f)).build()))
                        .build()))
                .build());
        tree.put("by_len", Aggregation.builder().name("by_len").type("histogram")
                .buckets(List.of(AggregationBucket.builder().key("50").docCount(2).build())).build());
        tree.put("avg_price", Aggregation.builder().name("avg_price").type("avg")
                .metric(new MetricValue(12.5d, "12.5")).wireHidden(true).build());
        tree.put("authors", Aggregation.builder().name("authors").type("cardinality")
                .metric(new MetricValue(42L, "42")).build());
        return tree;
    }

    /** A suggest map with one term suggestion carrying highlighted and freq. */
    public static Map<String, Object> suggest() {
        final Map<String, Object> option = new LinkedHashMap<>();
        option.put("text", "hello");
        option.put("score", 0.8d);
        option.put("highlighted", "<em>hello</em>");
        option.put("freq", 12);
        final Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("text", "helo");
        entry.put("offset", 0);
        entry.put("length", 4);
        entry.put("options", List.of(option));
        final Map<String, Object> suggest = new LinkedHashMap<>();
        suggest.put("titleSuggest", List.of(entry));
        return suggest;
    }

    /** A full response: two hits, aggregations, suggestions and a run status with one failure. */
    public static ContentSearchResponse fullResponse() {
        return ContentSearchResponse.builder()
                .hits(hits(List.of(fullHit(), bareHit()), 12L, 1.5f))
                .scrollId("scroll-1")
                .tookMillis(15L)
                .aggregationTree(aggregations())
                .suggest(suggest())
                .runStatus(new SearchRunStatus(true, Boolean.FALSE, 5, 3, 1, 1,
                        List.of(new ShardFailureInfo("live_idx", 2, "node-1", "INTERNAL_SERVER_ERROR", "boom"))))
                .build();
    }

    /** A response with nothing captured beyond the basics: no run status, no scores. */
    public static ContentSearchResponse bareResponse() {
        return ContentSearchResponse.builder()
                .hits(hits(List.of(bareHit()), 1L, null))
                .tookMillis(0L).build();
    }

    private static final class EngineHolder {
        private static final VelocityEngine ENGINE = newEngine(new Properties());
    }

    /** A Velocity engine with no handlers and logging switched off, plus {@code extra} properties. */
    public static VelocityEngine newEngine(final Properties extra) {
        final Properties props = new Properties();
        props.setProperty("runtime.log.logsystem.class", "org.apache.velocity.runtime.log.NullLogChute");
        // no macro library: loading one goes through dotCMS's resource cache
        props.setProperty("velocimacro.library", " ");
        props.putAll(extra);
        final VelocityEngine engine = new VelocityEngine();
        onEngine(engine, () -> {
            engine.init(props);
            return null;
        });
        return engine;
    }

    /**
     * Runs {@code body} with {@link VelocityUtil#getEngine()} answering {@code engine}. dotCMS's
     * Velocity fork reads its runtime settings from that global engine while it parses a template,
     * and the global engine needs a running dotCMS (company, languages), which a unit test has not.
     */
    private static <T> T onEngine(final VelocityEngine engine, final Callable<T> body) {
        try (MockedStatic<VelocityUtil> global = Mockito.mockStatic(VelocityUtil.class, Mockito.CALLS_REAL_METHODS)) {
            global.when(VelocityUtil::getEngine).thenReturn(engine);
            return body.call();
        } catch (final Exception e) {
            throw new IllegalStateException("Velocity failed: " + e.getMessage(), e);
        }
    }

    /** Renders {@code vtl} with {@code vars} bound, under the template name {@code alias-test}. */
    public static String render(final String vtl, final Map<String, Object> vars) {
        return render(EngineHolder.ENGINE, "alias-test", vtl, vars);
    }

    /** Renders {@code vtl} on {@code engine} with {@code vars} bound, under {@code templateName}. */
    public static String render(final VelocityEngine engine, final String templateName, final String vtl,
            final Map<String, Object> vars) {
        final VelocityContext ctx = new VelocityContext();
        vars.forEach(ctx::put);
        final StringWriter out = new StringWriter();
        return onEngine(engine, () -> {
            engine.evaluate(ctx, out, templateName, vtl);
            return out.toString();
        });
    }
}
