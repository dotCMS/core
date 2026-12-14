package com.dotcms.content.index.domain;

import static com.dotcms.content.index.domain.NeutralSearchFixtures.bareHit;
import static com.dotcms.content.index.domain.NeutralSearchFixtures.bareResponse;
import static com.dotcms.content.index.domain.NeutralSearchFixtures.fullHit;
import static com.dotcms.content.index.domain.NeutralSearchFixtures.fullResponse;
import static com.dotcms.content.index.domain.NeutralSearchFixtures.hits;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import com.dotcms.rendering.velocity.viewtools.JSONTool;
import com.dotmarketing.util.json.JSONObject;
import java.util.List;
import java.util.Map;
import org.junit.Test;

/**
 * The Elasticsearch member names old templates use, rendered through Velocity over the neutral
 * search types (#38914). Each expected value is what the same expression printed over the
 * Elasticsearch type. The aliases never change what the neutral types capture: a value the query
 * did not ask for stays {@code null} in the record and only the alias reports the Elasticsearch
 * default.
 */
public class ElasticsearchAliasesVtlTest {

    private static String render(final String vtl, final Object r) {
        return NeutralSearchFixtures.render(vtl, Map.of("r", r));
    }

    // ---------------------------------------------------------------- response

    /**
     * Method to test: the response-level Elasticsearch aliases on {@link ContentSearchResponse}.
     * Given Scenario: a response that took 15 ms, timed out, did not terminate early and ran on
     *          5 shards (3 ok, 1 skipped, 1 failed with one failure).
     * ExpectedResult: {@code took} prints {@code 15ms} and exposes millis and seconds; the run
     *          status and the shard failure read as on Elasticsearch, including the explicit calls
     *          {@code index()}, {@code shardId()}, {@code reason()}, {@code status()}.
     */
    @Test
    public void testResponseAliases_WhenCaptured_ShouldPrintElasticsearchValues() {
        final ContentSearchResponse r = fullResponse();

        assertEquals("15ms", render("$r.took", r));
        assertEquals("15|0", render("$r.took.millis|$r.took.seconds", r));
        assertEquals("15", render("$r.tookInMillis", r));
        assertEquals("true|true|false", render("$r.timedOut|$r.isTimedOut()|$r.terminatedEarly", r));
        assertEquals("5/3/1/1", render("$r.totalShards/$r.successfulShards/$r.skippedShards/$r.failedShards", r));
        assertEquals("live_idx|2|boom|INTERNAL_SERVER_ERROR",
                render("#foreach($f in $r.shardFailures)$f.index()|$f.shardId()|$f.reason()|$f.status()#end", r));
    }

    /**
     * Method to test: the response-level aliases when no run status was captured.
     * Given Scenario: a response with no run status.
     * ExpectedResult: Elasticsearch's values for a run that went fine: not timed out, terminated
     *          early unknown (renders empty), no shard failures; the record keeps {@code null}.
     */
    @Test
    public void testResponseAliases_WhenNoRunStatus_ShouldPrintElasticsearchDefaults() {
        final ContentSearchResponse r = bareResponse();

        assertEquals("false|[]|0", render("$r.timedOut|[$!r.terminatedEarly]|$r.shardFailures.size()", r));
        assertEquals("captured value stays null", null, r.runStatus());
    }

    /**
     * Method to test: {@link ContentSearchResponse#toString()} printed by a template.
     * Given Scenario: a template prints {@code $r} whole, as some do to dump the response.
     * ExpectedResult: a JSON document in the Elasticsearch shape: took, timed_out, _shards and hits
     *          with total and ids.
     */
    @Test
    public void testResponsePrintedWhole_ShouldBeElasticsearchShapedJson() throws Exception {
        final JSONObject json = new JSONObject(render("$r", fullResponse()));

        assertEquals(15, json.getLong("took"));
        assertTrue(json.getBoolean("timed_out"));
        assertEquals(5, json.getJSONObject("_shards").getInt("total"));
        assertEquals(12, json.getJSONObject("hits").getJSONObject("total").getLong("value"));
        assertEquals("a1", json.getJSONObject("hits").getJSONArray("hits").getJSONObject(0).getString("_id"));
    }

    // ---------------------------------------------------------------- hit list

    /**
     * Method to test: the hit-list aliases on {@link SearchHits} and {@link TotalHits}.
     * Given Scenario: 12 hits (exact), max score 1.5, two hits returned.
     * ExpectedResult: {@code totalHits} prints {@code 12 hits} as Lucene's type did; {@code getAt}
     *          returns the hit at that position; the max score prints as a float.
     */
    @Test
    public void testHitListAliases_ShouldPrintElasticsearchValues() {
        final ContentSearchResponse r = fullResponse();

        assertEquals("12 hits", render("$r.hits.totalHits", r));
        assertEquals("12|EQUAL_TO", render("$r.hits.totalHits.value|$r.hits.totalHits.relation", r));
        assertEquals("1.5", render("$r.hits.maxScore", r));
        assertEquals("b2", render("$r.hits.getAt(1).id", r));
    }

    /**
     * Method to test: the hit-list aliases at their edges.
     * Given Scenario: a lower-bound total (12 or more) and a list without max score.
     * ExpectedResult: {@code 12+ hits}, and {@code NaN} for the missing max score as on
     *          Elasticsearch; the captured max score stays {@code null}.
     */
    @Test
    public void testHitListAliases_WhenLowerBoundAndNoMaxScore_ShouldPrintElasticsearchDefaults() {
        final SearchHits lowerBound = hits(List.of(bareHit()), 12L, Relation.GREATER_THAN_OR_EQUAL_TO, null);

        assertEquals("12+ hits", render("$r.totalHits", lowerBound));
        assertEquals("NaN", render("$r.maxScore", lowerBound));
    }

    // ---------------------------------------------------------------- one hit

    /**
     * Method to test: the per-hit aliases on {@link SearchHit} when the query asked for everything.
     * Given Scenario: a hit with version, sequence number, primary term, explanation, inner hits,
     *          a matched query, a highlight and a doc-value field, shaped like an OpenSearch hit.
     * ExpectedResult: each value under its Elasticsearch name and shape.
     */
    @Test
    public void testHitAliases_WhenRequested_ShouldPrintElasticsearchValues() {
        final SearchHit hit = fullHit();

        assertEquals("3|10|1", render("$r.version|$r.seqNo|$r.primaryTerm", hit));
        assertEquals("true|1.5|sum of", render("$r.explanation.match|$r.explanation.value|$r.explanation.description", hit));
        assertEquals("weight", render("#foreach($d in $r.explanation.details)$d.description#end", hit));
        assertEquals("c1", render("$r.innerHits.comments.getAt(0).id", hit));
        assertEquals("byTitle", render("#foreach($m in $r.matchedQueries)$m#end", hit));
        assertEquals("<em>Alpha</em>", render("#foreach($f in $r.highlightFields.title.fragments)$f#end", hit));
        assertEquals("tags|x|[x, y]", render("$r.fields.tags.name|$r.fields.tags.value|$r.fields.tags.values", hit));
        assertEquals("x", render("$r.field(\"tags\").value", hit));
        assertEquals("_doc", render("$r.type", hit));
        assertTrue(render("$r.sourceAsString", hit).contains("\"title\":\"Alpha\""));
    }

    /**
     * Method to test: the per-hit aliases when the query asked for none of the optional values.
     * Given Scenario: a hit with no version, sequence number, primary term, explanation, inner
     *          hits, matched queries, highlights or fields, and no score.
     * ExpectedResult: Elasticsearch's defaults: version {@code -1}, seqNo {@code -2}, primaryTerm
     *          {@code 0}, score {@code NaN}, no explanation or inner hits (render empty), empty
     *          collections; the captured metadata keeps {@code null}.
     */
    @Test
    public void testHitAliases_WhenNotRequested_ShouldPrintElasticsearchDefaults() {
        final SearchHit hit = bareHit();

        assertEquals("-1|-2|0", render("$r.version|$r.seqNo|$r.primaryTerm", hit));
        assertEquals("NaN", render("$r.score", hit));
        assertEquals("[][]", render("[$!r.explanation][$!r.innerHits]", hit));
        assertEquals("0|0|0", render("$r.matchedQueries.size()|$r.highlightFields.size()|$r.fields.size()", hit));
        assertEquals("captured version stays null", null, hit.getMetadata().getVersion());
    }

    // ---------------------------------------------------------------- aggregations

    /**
     * Method to test: the Elasticsearch views over the aggregations map.
     * Given Scenario: four aggregations, read through {@code asMap}, {@code asList()} (a method on
     *          Elasticsearch, never a property: {@code $aggs.asList} did not resolve there), an explicit
     *          {@code value()} call and {@code getBucketByKey}.
     * ExpectedResult: the same values Elasticsearch's {@code Aggregations} gave, while the map keeps
     *          working the way {@code $estool.raw} users read it.
     */
    @Test
    public void testAggregationAliases_ShouldResolveElasticsearchViews() {
        final ContentSearchResponse r = fullResponse();

        assertEquals("content_types", render("$r.aggregations.asMap.content_types.name", r));
        assertEquals("4|4", render("$r.aggregations.getAsMap().size()|$r.aggregations.asList().size()", r));
        assertEquals("content_types,by_len,avg_price,authors,",
                render("#foreach($a in $r.aggregations.asList())$a.name,#end", r));
        assertEquals("12.5", render("$r.aggregations.get(\"avg_price\").value()", r));
        assertEquals("7", render("$r.aggregations.content_types.getBucketByKey(\"Blog\").docCount", r));
        // the neutral shape is untouched
        assertEquals("4|1", render("$r.aggregations.size()|$r.aggregations.content_types.buckets.size()", r));
    }

    /**
     * Method to test: {@link Aggregation#getValueAsString()} when the engine sent no text.
     * Given Scenario: metric aggregations as OpenSearch returns them without a {@code format}: a
     *          value and no {@code value_as_string}; one average and one count.
     * ExpectedResult: the text is built from the value as Elasticsearch built it ({@code 1.0},
     *          {@code 5.0}); the captured text stays {@code null}; an aggregation with no value has
     *          no text either.
     */
    @Test
    public void testValueAsString_WhenEngineSentNone_ShouldPrintAsElasticsearch() {
        final Aggregation avg = Aggregation.builder().name("lang_avg").type("avg")
                .metric(new MetricValue(1.0d, null)).build();
        final Aggregation count = Aggregation.builder().name("ids").type("cardinality")
                .metric(new MetricValue(5L, null)).build();
        final Aggregation empty = Aggregation.builder().name("none").type("avg")
                .metric(new MetricValue(null, null)).build();

        assertEquals("1.0|5.0|", NeutralSearchFixtures.render("$a.valueAsString|$c.valueAsString|$!e.valueAsString",
                Map.of("a", avg, "c", count, "e", empty)));
        assertEquals("captured text stays null", null, avg.getMetric().getValueAsString());
    }

    // ---------------------------------------------------------------- suggestions

    /**
     * Method to test: the Elasticsearch views over the suggest map.
     * Given Scenario: one term suggestion with one entry and one option.
     * ExpectedResult: {@code getSuggestion}, entries and options read as on Elasticsearch, iterating
     *          the suggest object yields named suggestions, and the map keeps working the way
     *          {@code $estool.raw} users read it.
     */
    @Test
    public void testSuggestAliases_ShouldResolveElasticsearchViews() {
        final ContentSearchResponse r = fullResponse();

        assertEquals("titleSuggest|1", render(
                "#set($s = $r.suggest.getSuggestion(\"titleSuggest\"))$s.name|$s.entries.size()", r));
        assertEquals("helo:hello/0.8", render(
                "#foreach($e in $r.suggest.getSuggestion(\"titleSuggest\").entries)$e.text:#foreach($o in $e.options)$o.text/$o.score#end#end", r));
        assertEquals("titleSuggest", render("#foreach($s in $r.suggest)$s.name#end", r));
        // the neutral shape is untouched
        assertEquals("helo", render("$r.suggest.titleSuggest.get(0).text", r));
    }

    // ---------------------------------------------------------------- esSearch results

    /**
     * Method to test: the Elasticsearch aliases on {@link ContentSearchResults}.
     * Given Scenario: results over the full response with no contentlets loaded.
     * ExpectedResult: {@code count} is the number of hits returned (as {@code ESSearchResults}
     *          computed it) and {@code suggestions} is the suggest object.
     */
    @Test
    public void testResultsAliases_ShouldPrintElasticsearchValues() {
        final ContentSearchResults<Object> results = new ContentSearchResults<>(fullResponse(), List.of());

        assertEquals("2", render("$r.count", results));
        assertEquals("titleSuggest", render("$r.suggestions.getSuggestion(\"titleSuggest\").name", results));
    }

    // ---------------------------------------------------------------- JSON stays as it was

    /**
     * Method to test: {@code $json.generate} over the neutral types.
     * Given Scenario: the full and the bare response and their hits, serialized by bean reflection
     *          as templates do with {@code $json.generate}.
     * ExpectedResult: none of the Elasticsearch aliases appears as a key (they are ignored for
     *          JSON), and a missing score or max score, which the aliases report as {@code NaN},
     *          does not make the serialization fail.
     */
    @Test
    public void testJsonGenerate_ShouldNotSerializeElasticsearchAliases() throws Exception {
        final JSONTool json = new JSONTool();
        for (final ContentSearchResponse r : List.of(fullResponse(), bareResponse())) {
            final JSONObject generated = (JSONObject) json.generate(r);
            assertNotNull("$json.generate must still serialize the response", generated);
            for (final String alias : List.of("took", "timedOut", "terminatedEarly", "totalShards",
                    "successfulShards", "skippedShards", "failedShards", "shardFailures")) {
                assertFalse("alias " + alias + " leaked into " + generated, generated.has(alias));
            }
        }
        for (final SearchHit hit : List.of(fullHit(), bareHit())) {
            final JSONObject generated = (JSONObject) json.generate(hit);
            assertNotNull("$json.generate must still serialize the hit", generated);
            for (final String alias : List.of("version", "seqNo", "primaryTerm", "explanation",
                    "innerHits", "matchedQueries", "highlightFields", "sourceAsString", "type")) {
                assertFalse("alias " + alias + " leaked into " + generated, generated.has(alias));
            }
        }
    }
}
