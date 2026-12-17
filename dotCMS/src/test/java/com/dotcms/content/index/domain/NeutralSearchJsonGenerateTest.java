package com.dotcms.content.index.domain;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;

import com.dotmarketing.util.json.JSONArray;
import com.dotmarketing.util.json.JSONObject;
import java.util.List;
import java.util.Map;
import org.junit.Test;

/**
 * Unit tests for what {@code $json.generate(...)} prints for the neutral search types (#38914).
 *
 * <p>{@code JSONTool.generate(Object)} builds a {@link JSONObject} from the bean getters, honouring
 * method-level {@code @JsonIgnore} only. The values captured for the Elasticsearch-era templates
 * (run status, per-hit metadata, metric values) are read by templates by name, but must not add keys
 * to what {@code $json.generate($estool.raw(q))} printed before.</p>
 */
public class NeutralSearchJsonGenerateTest {

    /**
     * Method to test: the {@link JSONObject} bean constructor behind {@code $json.generate}, over a
     * full {@link ContentSearchResponse}.
     * Given Scenario: a response with a run status, hits carrying metadata, and avg / cardinality
     *          aggregations carrying a metric value.
     * ExpectedResult: no {@code runStatus} key at the top, no {@code metadata} key on any hit, and
     *          no {@code metric}, {@code wireHidden}, {@code value} or {@code valueAsString} key on
     *          the metric aggregations.
     */
    @Test
    public void testJsonGenerate_WhenResponseCarriesCapturedValues_ShouldNotPrintThem() throws Exception {
        final JSONObject json = new JSONObject(NeutralSearchFixtures.fullResponse());

        assertFalse("runStatus must not be printed: " + json.keySet(), json.has("runStatus"));

        final JSONArray hits = json.getJSONObject("hits").getJSONArray("hits");
        assertEquals(2, hits.length());
        for (int i = 0; i < hits.length(); i++) {
            final JSONObject hit = hits.getJSONObject(i);
            assertFalse("hit " + i + " must not print metadata: " + hit.keySet(), hit.has("metadata"));
        }

        final JSONObject tree = json.getJSONObject("aggregations");
        for (final String name : List.of("avg_price", "authors")) {
            final JSONObject agg = tree.getJSONObject(name);
            assertNotNull(name, agg);
            for (final String key : List.of("metric", "wireHidden", "value", "valueAsString")) {
                assertFalse(name + " must not print " + key + ": " + agg.keySet(), agg.has(key));
            }
        }
    }

    /**
     * Method to test: Velocity reads of the same captured values, which must keep working after they
     * are hidden from {@code $json.generate}.
     * Given Scenario: the same full response rendered through a template.
     * ExpectedResult: the run status, a hit's version and the avg value still render.
     */
    @Test
    public void testVelocityReads_WhenHiddenFromJsonGenerate_ShouldStillRender() {
        final String out = NeutralSearchFixtures.render(
                "$r.runStatus.totalShards|$r.hits.hits.get(0).metadata.version|$r.aggregations.avg_price.value",
                Map.of("r", NeutralSearchFixtures.fullResponse()));
        assertEquals("5|3|12.5", out);
    }

    /**
     * Method to test: the {@link JSONObject} bean constructor behind {@code $json.generate}, over the
     *          suggestions of a response.
     * Given Scenario: a term suggestion option that carries the captured {@code highlighted} and
     *          {@code freq} values next to {@code text} and {@code score}.
     * ExpectedResult: the option prints only {@code text} and {@code score}, as before the capture;
     *          a template still reads {@code highlighted} and {@code freq}.
     */
    @Test
    public void testJsonGenerate_WhenSuggestOptionCarriesCapturedValues_ShouldNotPrintThem() throws Exception {
        final JSONObject option = new JSONObject(NeutralSearchFixtures.fullResponse())
                .getJSONObject("suggest").getJSONArray("titleSuggest").getJSONObject(0)
                .getJSONArray("options").getJSONObject(0);
        assertFalse("highlighted must not be printed: " + option, option.has("highlighted"));
        assertFalse("freq must not be printed: " + option, option.has("freq"));
        assertEquals("hello", option.get("text"));

        final String out = NeutralSearchFixtures.render(
                "#set($o = $r.suggest.titleSuggest.get(0).options.get(0))$o.text|$o.highlighted|$o.freq",
                Map.of("r", NeutralSearchFixtures.fullResponse()));
        assertEquals("hello|<em>hello</em>|12", out);
    }
}
