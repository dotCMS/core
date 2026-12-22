package com.dotcms.rendering.velocity.viewtools;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.dotcms.IntegrationTestBase;
import com.dotcms.api.web.HttpServletRequestThreadLocal;
import com.dotcms.content.index.IndexConfigHelper.MigrationPhase;
import com.dotcms.content.index.domain.ContentSearchResponse;
import com.dotcms.content.index.domain.ContentSearchResults;
import com.dotcms.contenttype.model.field.Field;
import com.dotcms.contenttype.model.field.TextField;
import com.dotcms.contenttype.model.type.ContentType;
import com.dotcms.datagen.ContentTypeDataGen;
import com.dotcms.datagen.ContentletDataGen;
import com.dotcms.datagen.FieldDataGen;
import com.dotcms.featureflag.FeatureFlagName;
import com.dotcms.rendering.velocity.util.VelocityUtil;
import com.dotcms.util.IntegrationTestInitService;
import com.dotmarketing.beans.Host;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.portlets.languagesmanager.model.Language;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.PageMode;
import com.dotmarketing.util.WebKeys;
import com.dotmarketing.util.json.JSONArray;
import com.dotmarketing.util.json.JSONObject;
import com.liferay.portal.model.User;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;
import java.util.concurrent.Callable;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.HttpSession;
import org.apache.velocity.VelocityContext;
import org.apache.velocity.context.Context;
import org.apache.velocity.tools.view.context.ViewContext;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

/**
 * Compatibility battery for templates written against Elasticsearch (#38914, #38766).
 *
 * <p>Each test is a VTL snippet written the way templates were written for Elasticsearch, through
 * {@code $estool.esRaw} and {@code $estool.esSearch} and the Elasticsearch member names
 * ({@code $resp.took}, {@code $hit.version}, {@code $resp.aggregations.asMap}, ...). The snippet is
 * rendered over a fixture of its own and compared according to the migration phase the run is in
 * ({@code -Dopensearch.phase=N}):</p>
 * <ul>
 *   <li><b>Phases 0 and 1</b>: flag off (the old Elasticsearch types) against flag on (the neutral
 *       types with their Elasticsearch aliases, still reading Elasticsearch). Byte for byte.</li>
 *   <li><b>Phase 2</b>: flag off (reads Elasticsearch) against flag on (reads OpenSearch), over the
 *       same dual-written fixture: the same template run against both engines side by side.
 *       Identical except what each engine computes on its own (scores, explanations, shard layout,
 *       physical index names), and the flag-on render must really have read OpenSearch.</li>
 *   <li><b>Phase 3</b>: only OpenSearch exists. The snippet must render, leave no unresolved
 *       reference behind, and print what the case requires; {@link #oldAndNewMethods_printSameNormalizedLines()}
 *       compares values against {@code $estool.search}/{@code raw} on the same data.</li>
 * </ul>
 *
 * <p>One allowance applies in every phase: where Elasticsearch itself leaves a reference unresolved
 * (it prints the reference text, for instance {@code $resp.hits.totalHits.value}, a public field
 * Velocity cannot read), the neutral types may print a value instead. That is logged, not failed.</p>
 */
public class LegacyEsVtlCompatibilityTest extends IntegrationTestBase {

    private static User systemUser;
    private static Host defaultHost;
    private static Language defaultLanguage;
    private static ContentType contentType;
    private static final List<Contentlet> published = new ArrayList<>();
    private static Contentlet unpublished;

    /** Index value of the fixture's content type: every query is restricted to it. */
    private static String typeKey;

    // Queries are templates: TYPE is replaced by the fixture's content type in prepare().
    // `identifier` is an analyzed text field; sorting and cardinality use its keyword copy
    // `identifier_dotraw`, or every shard fails the query.

    private static final String FILTER = "{\"bool\":{\"filter\":[{\"term\":{\"live\":true}},"
            + "{\"term\":{\"contenttype\":\"TYPE\"}}]";

    /** Asks for every optional per-hit value: versions, sequence numbers, explanation, a field, a named query. */
    private static final String Q_REQUESTED = "{\"size\":3,\"track_total_hits\":true,\"version\":true,"
            + "\"seq_no_primary_term\":true,\"explain\":true,\"docvalue_fields\":[\"languageid\"],"
            + "\"sort\":[{\"_score\":\"desc\"},{\"identifier_dotraw\":\"asc\"}],"
            + "\"query\":" + FILTER + ",\"should\":[{\"match_all\":{\"_name\":\"everything\"}}]}}}";

    /** Asks for none of them and sorts on a field only, so Elasticsearch computes no score at all. */
    private static final String Q_BARE = "{\"size\":3,\"sort\":[{\"identifier_dotraw\":\"asc\"}],"
            + "\"query\":" + FILTER + "}}}";

    /** Bucket, metric and histogram aggregations, plus one name with upper-case letters. */
    private static final String Q_AGGS = "{\"size\":0,\"query\":" + FILTER + "}},"
            + "\"aggs\":{\"content_types\":{\"terms\":{\"field\":\"contenttype\",\"size\":3},"
            + "\"aggs\":{\"top_content\":{\"top_hits\":{\"size\":2,\"sort\":[{\"identifier_dotraw\":\"asc\"}]}}}},"
            + "\"lang_avg\":{\"avg\":{\"field\":\"languageid\"}},"
            + "\"lang_max\":{\"max\":{\"field\":\"languageid\"}},"
            + "\"lang_min\":{\"min\":{\"field\":\"languageid\"}},"
            + "\"lang_sum\":{\"sum\":{\"field\":\"languageid\"}},"
            + "\"ids\":{\"cardinality\":{\"field\":\"identifier_dotraw\"}},"
            + "\"lang_count\":{\"value_count\":{\"field\":\"languageid\"}},"
            + "\"lang_hist\":{\"histogram\":{\"field\":\"languageid\",\"interval\":1}},"
            + "\"tagAgg\":{\"terms\":{\"field\":\"contenttype\",\"size\":3}}}}";

    /**
     * Date histograms over the modification date, one with an explicit {@code format} and one with
     * the mapping's default. The format is lower-case on purpose: the old Elasticsearch path
     * lower-cases the whole query, so {@code yyyy-MM} would turn into minutes.
     */
    private static final String Q_DATE_HIST = "{\"size\":0,\"query\":" + FILTER + "}},"
            + "\"aggs\":{\"by_year\":{\"date_histogram\":{\"field\":\"moddate\","
            + "\"calendar_interval\":\"year\",\"format\":\"yyyy\"}},"
            + "\"by_year_default\":{\"date_histogram\":{\"field\":\"moddate\","
            + "\"calendar_interval\":\"year\"}}}}";

    /** A term suggestion forced to always answer, so it has options to print. */
    private static final String Q_SUGGEST = "{\"size\":0,\"query\":" + FILTER + "}},"
            + "\"suggest\":{\"s1\":{\"text\":\"legaci\",\"term\":{\"field\":\"catchall\",\"suggest_mode\":\"always\"}}}}";

    /** Hits, aggregations and a suggestion in one query, for {@code esSearch} and the old-vs-new comparison. */
    private static final String Q_COMBINED = "{\"size\":10,\"sort\":[{\"identifier_dotraw\":\"asc\"}],"
            + "\"query\":" + FILTER + "}},"
            + "\"aggs\":{\"content_types\":{\"terms\":{\"field\":\"contenttype\",\"size\":3}},"
            + "\"lang_avg\":{\"avg\":{\"field\":\"languageid\"}}},"
            + "\"suggest\":{\"s1\":{\"text\":\"legaci\",\"term\":{\"field\":\"catchall\",\"suggest_mode\":\"always\"}}}}";

    private static String query(final String template) {
        return template.replace("TYPE", typeKey);
    }

    // ---------------------------------------------------------------------------------------------
    // Snippets, written the way templates were written for Elasticsearch
    // ---------------------------------------------------------------------------------------------

    private static final String TOOK_FORMAT = "matches('^[0-9]+(\\.[0-9]+)?(nanos|micros|ms|s|m|h|d)$')";

    private static final String RESPONSE_VTL = """
            #set($resp = $estool.esRaw($q))
            took-format: $resp.took.toString().TOOK
            took.millis-set: #if($resp.took.millis >= 0)yes#{else}no#end
            timedOut: $resp.timedOut
            isTimedOut: $resp.isTimedOut()
            terminatedEarly: [$!resp.terminatedEarly]
            shards: $resp.totalShards / $resp.successfulShards / $resp.skippedShards / $resp.failedShards
            #foreach($f in $resp.shardFailures)shardFailure: $f.index() $f.shardId() $f.reason()
            #end
            shardFailures.size: $resp.shardFailures.size()
            scrollId: [$!resp.scrollId]
            numReducePhases-set: #if($resp.numReducePhases >= 0)yes#{else}no#end
            """.replace("TOOK", TOOK_FORMAT);

    private static final String HITS_VTL = """
            #set($resp = $estool.esRaw($q))
            totalHits: $resp.hits.totalHits
            totalHits.value: $resp.hits.totalHits.value
            totalHits.relation: $resp.hits.totalHits.relation
            maxScore: $resp.hits.maxScore
            getAt0: $resp.hits.getAt(0).id
            hits.size: $resp.hits.hits.size()
            #foreach($hit in $resp.hits)iterated: $hit.id
            #end
            """;

    private static final String HIT_VTL = """
            #set($resp = $estool.esRaw($q))
            #foreach($hit in $resp.hits.hits)
            hit: $hit.id | $hit.index | $hit.score
              getId: $hit.getId()
              source.identifier: $hit.getSourceAsMap().get("identifier")
              sourceAsString-has-identifier: $hit.sourceAsString.contains($hit.sourceAsMap.identifier)
              #foreach($v in $hit.sortValues)sort: $v
              #end
              field languageid: $hit.fields.languageid.name = $hit.fields.languageid.value
              field languageid values: $hit.fields.languageid.values
              getFields.size: $hit.getFields().size()
              highlightFields: $hit.highlightFields.size()
              #foreach($m in $hit.matchedQueries)matched: $m
              #end
              version: $hit.version
              seqNo: $hit.seqNo
              primaryTerm: $hit.primaryTerm
              explanation: $hit.explanation.match | $hit.explanation.value | $hit.explanation.description
              #foreach($d in $hit.explanation.details)detail: $d.value | $d.description
              #end
              innerHits: [$!hit.innerHits]
            #end
            """;

    private static final String AGGS_VTL = """
            #set($resp = $estool.esRaw($q))
            #set($types = $resp.aggregations.get("content_types"))
            agg: $types.name | $types.type | [$!types.metadata]
            #foreach($b in $types.buckets)
            bucket: $b.key | $b.keyAsString | $b.docCount
              #foreach($th in $b.aggregations.get("top_content").hits.hits)top: $th.id
              #end
            #end
            property: #foreach($b in $resp.aggregations.content_types.buckets)$b.key=$b.docCount #end
            asMap: #foreach($b in $resp.aggregations.asMap.content_types.buckets)$b.key=$b.docCount #end
            getAsMap: #foreach($b in $resp.aggregations.getAsMap().get("content_types").buckets)$b.key=$b.docCount #end
            asList.size: $resp.aggregations.asList().size()
            #foreach($a in $resp.aggregations.asList())asList: $a.name
            #end
            #foreach($a in $resp.aggregations)iterated: $a.name
            #end
            avg: $resp.aggregations.get("lang_avg").value | $resp.aggregations.get("lang_avg").valueAsString
            max: $resp.aggregations.get("lang_max").value | $resp.aggregations.get("lang_max").valueAsString
            min: $resp.aggregations.get("lang_min").value | $resp.aggregations.get("lang_min").valueAsString
            sum: $resp.aggregations.get("lang_sum").value | $resp.aggregations.get("lang_sum").valueAsString
            cardinality: $resp.aggregations.get("ids").value | $resp.aggregations.get("ids").valueAsString
            value_count: $resp.aggregations.get("lang_count").value | $resp.aggregations.get("lang_count").valueAsString
            #foreach($b in $resp.aggregations.get("lang_hist").buckets)histogram: $b.key | $b.keyAsString | $b.docCount
            #end
            tagAgg exact: #foreach($b in $resp.aggregations.get("tagAgg").buckets)$b.key=$b.docCount #end
            tagAgg lower: #foreach($b in $resp.aggregations.get("tagagg").buckets)$b.key=$b.docCount #end
            tagAgg property: #foreach($b in $resp.aggregations.tagAgg.buckets)$b.key=$b.docCount #end
            """;

    /** Date-histogram buckets read the Elasticsearch way: the formatted key and the count. */
    private static final String DATE_HIST_VTL = """
            #set($resp = $estool.esRaw($q))
            #foreach($b in $resp.aggregations.get("by_year").buckets)formatted: $b.keyAsString | $b.docCount
            #end
            #foreach($b in $resp.aggregations.get("by_year_default").buckets)default: $b.keyAsString | $b.docCount
            #end
            """;

    private static final String SUGGEST_VTL = """
            #set($resp = $estool.esRaw($q))
            #set($s1 = $resp.suggest.getSuggestion("s1"))
            suggestion: $s1.name
            suggestion.size: $s1.entries.size()
            #foreach($e in $s1.entries)
            entry: $e.text | $e.offset | $e.length
              #foreach($o in $e.options)option: $o.text | $o.score | $!o.freq
              #end
            #end
            #foreach($s in $resp.suggest)iterated: $s.name
            #end
            """;

    private static final String ES_SEARCH_VTL = """
            #set($r = $estool.esSearch($q))
            size: $r.size() | empty: $r.isEmpty()
            totalResults: $r.totalResults | count: $r.count
            contentlets: $r.contentlets.size()
            query-set: #if($r.query)yes#{else}no#end
            scrollId: [$!r.scrollId]
            queryTook-set: #if($r.queryTook >= 0)yes#{else}no#end
            populationTook-set: #if($r.populationTook >= 0)yes#{else}no#end
            #foreach($item in $r)
            item: $item.identifier | $item.map.title | $item.getStringProperty("title") | $item.contentType.variable()
            #end
            first: $r.get(0).identifier
            totalHits: $r.hits.totalHits
            maxScore: $r.hits.maxScore
            #foreach($b in $r.aggregations.get("content_types").buckets)bucket: $b.key | $b.docCount
            #end
            avg: $r.aggregations.get("lang_avg").value
            suggestion: $r.suggestions.getSuggestion("s1").name
            response.took-format: $r.response.took.toString().TOOK
            response.totalHits: $r.response.hits.totalHits
            """.replace("TOOK", TOOK_FORMAT);

    /** The common lines the old methods print, in their own member names. */
    private static final String OLD_METHODS_NORMALIZED_VTL = """
            #set($r = $estool.esSearch($q))
            #foreach($item in $r)id: $item.identifier
            #end
            total: $r.totalResults
            #foreach($b in $r.aggregations.get("content_types").buckets)bucket: $b.key=$b.docCount
            #end
            avg: $r.aggregations.get("lang_avg").value
            #set($resp = $estool.esRaw($q))
            #foreach($hit in $resp.hits.hits)raw id: $hit.sourceAsMap.identifier
            #end
            raw total: $resp.hits.totalHits.value
            #foreach($b in $resp.aggregations.get("content_types").buckets)raw bucket: $b.key=$b.docCount
            #end
            raw avg: $resp.aggregations.get("lang_avg").value
            """;

    /** The same common lines, printed by the neutral methods in their own member names. */
    private static final String NEW_METHODS_NORMALIZED_VTL = """
            #set($r = $estool.search($q))
            #foreach($item in $r)id: $item.identifier
            #end
            total: $r.totalResults
            #foreach($b in $r.aggregations.content_types.buckets)bucket: $b.key=$b.docCount
            #end
            avg: $r.aggregations.lang_avg.value
            #set($resp = $estool.raw($q))
            #foreach($hit in $resp.hits.hits)raw id: $hit.sourceAsMap.identifier
            #end
            raw total: $resp.hits.totalHits.value()
            #foreach($b in $resp.aggregations.content_types.buckets)raw bucket: $b.key=$b.docCount
            #end
            raw avg: $resp.aggregations.lang_avg.value
            """;

    // ---------------------------------------------------------------------------------------------
    // Fixture
    // ---------------------------------------------------------------------------------------------

    @BeforeClass
    public static void prepare() throws Exception {
        IntegrationTestInitService.getInstance().init();

        systemUser = APILocator.getUserAPI().getSystemUser();
        defaultHost = APILocator.getHostAPI().findDefaultHost(systemUser, false);
        defaultLanguage = APILocator.getLanguageAPI().getDefaultLanguage();

        final String variable = "legacyEsVtl" + System.currentTimeMillis();
        typeKey = variable.toLowerCase(Locale.ROOT);
        final Field title = new FieldDataGen()
                .name("title").velocityVarName("title").type(TextField.class).indexed(true).next();
        contentType = new ContentTypeDataGen()
                .name("Legacy ES VTL " + System.currentTimeMillis())
                .velocityVarName(variable)
                .host(defaultHost)
                .field(title)
                .nextPersisted();

        for (int i = 0; i < 5; i++) {
            final Contentlet contentlet = new ContentletDataGen(contentType)
                    .host(defaultHost)
                    .languageId(defaultLanguage.getId())
                    .setProperty("title", "legacy doc " + i)
                    .nextPersisted();
            ContentletDataGen.publish(contentlet);
            APILocator.getContentletAPI().isInodeIndexed(contentlet.getInode(), true);
            published.add(contentlet);
        }

        // Never published: no live-mode search, through either path, may return it.
        unpublished = new ContentletDataGen(contentType)
                .host(defaultHost)
                .languageId(defaultLanguage.getId())
                .setProperty("title", "legacy draft")
                .nextPersisted();
        APILocator.getContentletAPI().isInodeIndexed(unpublished.getInode(), false);
    }

    @AfterClass
    public static void cleanup() {
        for (final Contentlet contentlet : published) {
            ContentletDataGen.destroy(contentlet, true);
        }
        if (unpublished != null) {
            ContentletDataGen.destroy(unpublished, true);
        }
        if (contentType != null) {
            ContentTypeDataGen.remove(contentType, true);
        }
    }

    // ---------------------------------------------------------------------------------------------
    // The battery
    // ---------------------------------------------------------------------------------------------

    /**
     * Method to test: {@link ESContentTool#esRaw(String)}, response-level members.
     * Given Scenario: a template reading took, timed-out, terminated-early, shard counts, shard
     *          failures, scroll id and reduce phases the Elasticsearch way.
     * ExpectedResult: renders the same lines as on Elasticsearch, per the phase rules of this class.
     */
    @Test
    public void responseMembers_renderAsOnElasticsearch() throws Exception {
        assertLegacyTemplateHolds("response members", RESPONSE_VTL, query(Q_REQUESTED), systemUser,
                "timedOut: false");
    }

    /**
     * Method to test: {@link ESContentTool#esRaw(String)}, the hit list.
     * Given Scenario: total hits printed whole, through {@code .value} and {@code .relation}, the
     *          max score, {@code getAt(0)} and iterating the hit list directly.
     * ExpectedResult: renders as on Elasticsearch; {@code totalHits} prints {@code 5 hits}.
     */
    @Test
    public void hitList_rendersAsOnElasticsearch() throws Exception {
        assertLegacyTemplateHolds("hit list", HITS_VTL, query(Q_REQUESTED), systemUser,
                "totalHits: 5 hits", "hits.size: 3");
    }

    /**
     * Method to test: {@link ESContentTool#esRaw(String)}, every per-hit member.
     * Given Scenario: a query that asks for versions, sequence numbers, explanations, a doc-value
     *          field and a named query.
     * ExpectedResult: renders as on Elasticsearch, with the requested values present.
     */
    @Test
    public void hitMembers_requested_renderAsOnElasticsearch() throws Exception {
        assertLegacyTemplateHolds("hit members, requested", HIT_VTL, query(Q_REQUESTED), systemUser,
                "matched: everything", "field languageid: languageid = " + defaultLanguage.getId());
    }

    /**
     * Method to test: {@link ESContentTool#esRaw(String)}, per-hit members nobody asked for.
     * Given Scenario: a query sorted on a field only, without version, sequence numbers or
     *          explanation, so Elasticsearch returns its defaults.
     * ExpectedResult: the Elasticsearch defaults print as before: version {@code -1}, seqNo
     *          {@code -2}, primaryTerm {@code 0}, score and max score {@code NaN}.
     */
    @Test
    public void hitMembers_notRequested_printElasticsearchDefaults() throws Exception {
        // The query asks for no docvalue fields and no explanation, so Elasticsearch never
        // resolved these either; Phase 3 must leave them unresolved too, not invent them.
        final String output = assertLegacyTemplateHolds("hit members, not requested",
                HIT_VTL + HITS_VTL, query(Q_BARE), systemUser,
                List.of("$hit.fields.languageid", "$hit.explanation"),
                "version: -1", "seqNo: -2", "primaryTerm: 0", "maxScore: NaN");
        assertTrue("a hit with no score must print NaN: " + output, output.contains("| NaN"));
    }

    /**
     * Method to test: {@link ESContentTool#esRaw(String)}, aggregations.
     * Given Scenario: terms with nested top hits, every common metric, a histogram, the
     *          {@code asMap}/{@code asList()} views, iterating the aggregations, and a name with
     *          upper-case letters ({@code tagAgg}) looked up three ways.
     * ExpectedResult: renders as on Elasticsearch. The old Elasticsearch path already lower-cases
     *          the whole query (observed in Phase 0: the aggregation comes back as {@code tagagg}
     *          and the declared name never resolved), so the neutral path must find it under
     *          {@code tagagg} too, and nothing more.
     */
    @Test
    public void aggregations_renderAsOnElasticsearch() throws Exception {
        final String output = assertLegacyTemplateHolds("aggregations", AGGS_VTL, query(Q_AGGS), systemUser,
                "bucket: " + typeKey + " | " + typeKey + " | 5", "cardinality: 5", "asList.size: 9");
        assertTrue("the aggregation must resolve under its lower-cased name, as on Elasticsearch: " + output,
                output.contains("tagAgg lower: " + typeKey + "=5"));
    }

    /**
     * Method to test: {@link ESContentTool#esRaw(String)}, date-histogram buckets.
     * Given Scenario: a yearly {@code date_histogram} on the modification date, once with
     *          {@code format: yyyy} and once with the mapping's default format, printing
     *          {@code $b.keyAsString} as templates did on Elasticsearch.
     * ExpectedResult: {@code keyAsString} is the date the engine formatted, not the epoch
     *          milliseconds: {@code 2026} with the explicit format, and a date starting with
     *          {@code 2026-01-01} with the default one.
     */
    @Test
    public void dateHistogramKeys_printTheFormattedDate() throws Exception {
        final String year = String.valueOf(java.time.Year.now(java.time.ZoneOffset.UTC).getValue());
        assertLegacyTemplateHolds("date histogram", DATE_HIST_VTL, query(Q_DATE_HIST), systemUser,
                "formatted: " + year + " | 5", "default: " + year + "-01-01");
    }

    /**
     * Method to test: {@link ESContentTool#esRaw(String)}, suggestions.
     * Given Scenario: a term suggestion read through {@code getSuggestion}, its entries and options,
     *          and by iterating the suggest object.
     * ExpectedResult: renders as on Elasticsearch.
     */
    @Test
    public void suggestions_renderAsOnElasticsearch() throws Exception {
        assertLegacyTemplateHolds("suggestions", SUGGEST_VTL, query(Q_SUGGEST), systemUser,
                "suggestion: s1", "entry: legaci");
    }

    /**
     * Method to test: {@link ESContentTool#esSearch(String)}.
     * Given Scenario: a template iterating the contentlets, reading them through {@code .map},
     *          {@code getStringProperty} and {@code contentType}, plus counts, aggregations,
     *          suggestions and the wrapped response.
     * ExpectedResult: renders as on Elasticsearch; the elements are still contentlets, so
     *          {@code $item.map.title} prints the title.
     */
    @Test
    public void esSearch_rendersAsOnElasticsearch() throws Exception {
        assertLegacyTemplateHolds("esSearch", ES_SEARCH_VTL, query(Q_COMBINED), systemUser,
                "totalResults: 5", "| legacy doc 0 | legacy doc 0 |");
    }

    /**
     * Method to test: {@link ESContentTool#esRaw(String)}, objects printed whole.
     * Given Scenario: a template printing {@code $resp} and {@code $resp.hits.totalHits} without
     *          any member, as some templates do to dump the response.
     * ExpectedResult: {@code $resp} prints a JSON document with the same top-level keys, the same
     *          hit ids and the same total as on Elasticsearch; {@code totalHits} prints the same
     *          text. The JSON is not promised byte for byte.
     */
    @Test
    public void printedWhole_keepsTheElasticsearchShape() throws Exception {
        final String vtl = "#set($resp = $estool.esRaw($q))$resp";
        final String q = query(Q_COMBINED);
        if (MigrationPhase.current().isMigrationComplete()) {
            final JSONObject json = new JSONObject(render(vtl, q, systemUser));
            assertEquals(5, totalOf(json));
            return;
        }
        final JSONObject legacy = new JSONObject(withCompatFlag(false, () -> render(vtl, q, systemUser)));
        final JSONObject neutral = new JSONObject(withCompatFlag(true, () -> render(vtl, q, systemUser)));

        assertEquals("top-level keys", new TreeSet<>(Arrays.asList(JSONObject.getNames(legacy))),
                new TreeSet<>(Arrays.asList(JSONObject.getNames(neutral))));
        assertEquals("hit ids", hitIds(legacy), hitIds(neutral));
        assertEquals("total", totalOf(legacy), totalOf(neutral));
    }

    /**
     * Method to test: the old methods ({@code esSearch}, {@code esRaw}) against the new ones
     *          ({@code search}, {@code raw}).
     * Given Scenario: two templates, each in its own member names, printing the same common lines:
     *          identifiers in order, total, bucket key=docCount and a metric value; rendered with
     *          the flag off and on (Phase 3: once, the flag no longer matters).
     * ExpectedResult: both templates print the same lines in every phase. This is the value check
     *          for Phase 3, where there is no Elasticsearch to compare with.
     */
    @Test
    public void oldAndNewMethods_printSameNormalizedLines() throws Exception {
        final boolean[] flagValues = MigrationPhase.current().isMigrationComplete()
                ? new boolean[]{true} : new boolean[]{false, true};
        for (final boolean flag : flagValues) {
            final String oldMethods = withCompatFlag(flag,
                    () -> render(OLD_METHODS_NORMALIZED_VTL, query(Q_COMBINED), systemUser));
            final String newMethods = withCompatFlag(flag,
                    () -> render(NEW_METHODS_NORMALIZED_VTL, query(Q_COMBINED), systemUser));

            assertTrue("the template must print identifiers: " + oldMethods, oldMethods.contains("id: "));
            // Flag off, the old template runs on Elasticsearch's types, which cannot read some
            // members it names (totalHits.value is a public field); the allowance covers that.
            // Flag on, both templates run on the neutral types and must match exactly.
            assertSameLines("old vs new methods, flag " + flag,
                    oldMethods, newMethods, flag);
        }
    }

    /** The identifiers a live-mode {@code esSearch} returns, one per line. */
    private static final String IDS_VTL = """
            #set($r = $estool.esSearch($q))
            #foreach($item in $r)$item.identifier
            #end
            """;

    /**
     * Method to test: {@link ESContentTool#esSearch(String)} as a user with front-end roles only.
     * Given Scenario: the anonymous user in live mode, with a never-published contentlet in the
     *          fixture.
     * ExpectedResult: the same contentlets in the same order as on Elasticsearch, and never the
     *          unpublished one.
     */
    @Test
    public void anonymousUser_seesWhatElasticsearchShowed() throws Exception {
        final User anonymous = APILocator.getUserAPI().getAnonymousUser();
        final String output = assertLegacyTemplateHolds("anonymous user", IDS_VTL, query(Q_COMBINED), anonymous);
        assertFalse("an unpublished contentlet must not appear in live mode",
                output.contains(unpublished.getIdentifier()));
    }

    /**
     * Method to test: {@link ESContentTool#esRaw(String)} and {@link ESContentTool#raw(String)}
     * Given Scenario: a malformed query, with the flag on, called directly (inside a page,
     *          Velocity's method-exception handler logs the failure and renders the reference
     *          unresolved, for both methods alike).
     * ExpectedResult: {@code esRaw} fails the same way {@code raw} does (same exception type),
     *          instead of returning an empty result.
     */
    @Test
    public void malformedQuery_failsLikeRaw() throws Exception {
        final String bad = "{\"query\":{\"bool\":";
        final Throwable fromRaw = withCompatFlag(true, () -> failureOf(() -> liveContentTool(systemUser).raw(bad)));
        final Throwable fromEsRaw = withCompatFlag(true, () -> failureOf(() -> liveContentTool(systemUser).esRaw(bad)));

        assertNotNull("$estool.raw must fail on a malformed query", fromRaw);
        assertNotNull("$estool.esRaw must fail on a malformed query", fromEsRaw);
        assertEquals(fromRaw.getClass(), fromEsRaw.getClass());
    }

    /** Runs {@code call} and returns what it threw, or {@code null} when it returned. */
    private static Throwable failureOf(final Callable<?> call) {
        try {
            call.call();
            return null;
        } catch (final Exception e) {
            return e;
        }
    }

    /**
     * Method to test: {@link ESContentTool#esSearch(String)} and {@link ESContentTool#esRaw(String)}
     * Given Scenario: Phase 3 (OpenSearch only), first with nothing set, then with the old
     *          {@link FeatureFlagName#FEATURE_FLAG_OPEN_SEARCH_LEGACY_ES_SEARCH_RETURNS_NULL} on.
     * ExpectedResult: both calls answer from OpenSearch through the neutral types every time: they
     *          no longer fail and never return {@code null}; the old flag has no effect.
     */
    @Test
    public void phase3_oldMethodsAnswerThroughNeutralTypes() throws Exception {
        assumeTrue("Phase 3 behaviour", MigrationPhase.current().isMigrationComplete());
        final String returnsNull = FeatureFlagName.FEATURE_FLAG_OPEN_SEARCH_LEGACY_ES_SEARCH_RETURNS_NULL;
        final String previous = Config.getStringProperty(returnsNull, null);
        try {
            for (final boolean value : new boolean[]{false, true}) {
                Config.setProperty(returnsNull, value);
                final ESContentTool tool = liveContentTool(systemUser);

                final Object results = tool.esSearch(query(Q_COMBINED));
                final Object response = tool.esRaw(query(Q_COMBINED));

                assertTrue("esSearch must return the neutral results, got " + results,
                        results instanceof ContentSearchResults);
                assertTrue("esRaw must return the neutral response, got " + response,
                        response instanceof ContentSearchResponse);
            }
        } finally {
            Config.setProperty(returnsNull, previous);
        }
    }

    /**
     * Method to test: a member the compatibility does not cover.
     * Given Scenario: Phase 3, a template reading {@code $resp.profileResults}, which has no neutral
     *          counterpart, followed by an ordinary line.
     * ExpectedResult: the render does not fail and the following line still prints (the warning in
     *          the log is checked by the handler's unit test).
     */
    @Test
    public void uncoveredMember_doesNotBreakThePage() throws Exception {
        assumeTrue("Phase 3 behaviour", MigrationPhase.current().isMigrationComplete());
        final String output = render("#set($resp = $estool.esRaw($q))\nprofile: $!resp.profileResults\nafter: $resp.hits.totalHits",
                query(Q_COMBINED), systemUser);
        assertTrue("the page must keep rendering after an uncovered member: " + output,
                output.contains("after: 5 hits"));
    }

    /**
     * Method to test: the cost of serving the old methods through the neutral path.
     * Given Scenario: the same query rendered through {@code esRaw} with the flag on and through
     *          {@code raw}, both warmed up first, then interleaved round by round with the order
     *          alternating, so neither path benefits from running after the other.
     * ExpectedResult: nothing is asserted (a timing assertion is flaky in CI); the medians, their
     *          ratio and the absolute difference are logged so a run under each phase reports the
     *          overhead.
     */
    @Test
    public void overhead_isLogged() throws Exception {
        final int warmUps = 5;
        final int rounds = 50;
        final String q = query(Q_REQUESTED);
        final String viaOld = "#set($r = $estool.esRaw($q))$r.hits.totalHits.value";
        final String viaRaw = "#set($r = $estool.raw($q))$r.hits.totalHits.value()";

        withCompatFlag(true, () -> {
            for (int i = 0; i < warmUps; i++) {
                render(viaOld, q, systemUser);
                render(viaRaw, q, systemUser);
            }
            return null;
        });

        final long[] oldTimes = new long[rounds];
        final long[] rawTimes = new long[rounds];
        withCompatFlag(true, () -> {
            for (int i = 0; i < rounds; i++) {
                if (i % 2 == 0) {
                    oldTimes[i] = timeNanos(viaOld, q);
                    rawTimes[i] = timeNanos(viaRaw, q);
                } else {
                    rawTimes[i] = timeNanos(viaRaw, q);
                    oldTimes[i] = timeNanos(viaOld, q);
                }
            }
            return null;
        });
        final long oldMedian = median(oldTimes);
        final long rawMedian = median(rawTimes);

        Logger.info(LegacyEsVtlCompatibilityTest.class, String.format(
                "esRaw overhead (phase %s, %d interleaved rounds): esRaw median %.2f ms, raw median %.2f ms,"
                        + " ratio %.2f, difference %.2f ms",
                MigrationPhase.current(), rounds, oldMedian / 1e6, rawMedian / 1e6,
                (double) oldMedian / Math.max(1L, rawMedian), (oldMedian - rawMedian) / 1e6));
        assertTrue(oldMedian > 0 && rawMedian > 0);
    }

    /** Wall time of one render of {@code vtl} as the system user. */
    private long timeNanos(final String vtl, final String q) throws Exception {
        final long start = System.nanoTime();
        render(vtl, q, systemUser);
        return System.nanoTime() - start;
    }

    private static long median(final long[] times) {
        final long[] sorted = times.clone();
        Arrays.sort(sorted);
        return sorted[sorted.length / 2];
    }

    // ---------------------------------------------------------------------------------------------
    // Comparison
    // ---------------------------------------------------------------------------------------------

    /**
     * Renders an Elasticsearch-era template and checks it per the phase rules in the class Javadoc.
     * Returns the render the checks of {@code mustContain} ran on (flag on, or the only render in
     * Phase 3).
     */
    private String assertLegacyTemplateHolds(final String what, final String vtl, final String q,
            final User user, final String... mustContain) throws Exception {
        return assertLegacyTemplateHolds(what, vtl, q, user, List.of(), mustContain);
    }

    /**
     * Same as {@link #assertLegacyTemplateHolds(String, String, String, User, String...)}, for a
     * template that reads members the query never asked for. {@code unresolvedOnElasticsearchToo}
     * lists the reference prefixes Elasticsearch leaves unresolved for that query: before Phase 3
     * the old path must really leave them unresolved (so the list cannot hide a regression), and in
     * Phase 3 they are the only unresolved references accepted.
     */
    private String assertLegacyTemplateHolds(final String what, final String vtl, final String q,
            final User user, final List<String> unresolvedOnElasticsearchToo,
            final String... mustContain) throws Exception {
        final String neutral;
        if (MigrationPhase.current().isMigrationComplete()) {
            neutral = render(vtl, q, user);
            Logger.info(LegacyEsVtlCompatibilityTest.class, "\n===== " + what + " (Phase 3) =====\n" + neutral);
            final List<String> unresolved = new ArrayList<>(unresolvedReferences(neutral));
            unresolved.removeIf(ref -> unresolvedOnElasticsearchToo.stream().anyMatch(ref::startsWith));
            assertTrue(what + ": references left unresolved in Phase 3: " + unresolved, unresolved.isEmpty());
        } else {
            final String legacy = withCompatFlag(false, () -> render(vtl, q, user));
            neutral = withCompatFlag(true, () -> render(vtl, q, user));
            assertFlagOffOnEquivalent(what, legacy, neutral);
            final List<String> legacyUnresolved = unresolvedReferences(legacy);
            for (final String prefix : unresolvedOnElasticsearchToo) {
                assertTrue(what + ": Elasticsearch was expected to leave " + prefix + "* unresolved: "
                        + legacyUnresolved, legacyUnresolved.stream().anyMatch(ref -> ref.startsWith(prefix)));
            }
        }
        for (final String expected : mustContain) {
            assertTrue(what + ": expected '" + expected + "' in\n" + neutral, neutral.contains(expected));
        }
        return neutral;
    }

    /** A Velocity reference Velocity left as text because it could not resolve it. */
    private static final Pattern UNRESOLVED = Pattern.compile(
            "\\$!?\\{?[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*(\\([^)]*\\))?)*}?");

    private static List<String> unresolvedReferences(final String output) {
        final List<String> found = new ArrayList<>();
        final Matcher m = UNRESOLVED.matcher(output);
        while (m.find()) {
            found.add(m.group());
        }
        return found;
    }

    private static boolean isPhase2() {
        final MigrationPhase phase = MigrationPhase.current();
        return phase.isReadEnabled() && !phase.isMigrationComplete();
    }

    private static final Pattern HIT_LINE = Pattern.compile("^(\\s*hit: [^|]+\\| )([^|]+)( \\| ).*$");

    /** Physical index names printed on the {@code hit:} lines, in order. */
    private static List<String> hitIndices(final String output) {
        final List<String> indices = new ArrayList<>();
        for (final String line : output.split("\n")) {
            final Matcher m = HIT_LINE.matcher(line);
            if (m.matches()) {
                indices.add(m.group(2).trim());
            }
        }
        return indices;
    }

    /** A sort value that is a score: a decimal number, or NaN when the engine computed none. */
    private static final Pattern SCORE_SORT_LINE =
            Pattern.compile("sort: (-?\\d+\\.\\d+(E-?\\d+)?|NaN)");

    /**
     * A requested per-hit write counter: a document version, sequence number or primary term. Each
     * cluster keeps its own, so in dual write the same document carries different values on each
     * engine. The defaults printed when nobody asked for them (version {@code -1}, seqNo {@code -2},
     * primaryTerm {@code 0}) do not match, so they are still compared.
     */
    private static final Pattern WRITE_COUNTER_LINE =
            Pattern.compile("(version|seqNo): \\d+|primaryTerm: [1-9]\\d*");

    /**
     * Masks what each engine computes on its own: scores, explanations, shard layout, physical
     * index names and per-hit write counters. Everything else must still match byte for byte.
     *
     * @param output a rendered template
     * @return the output with the engine-computed values replaced by placeholders
     */
    private static String maskEngineValues(final String output) {
        final StringBuilder out = new StringBuilder();
        for (final String line : output.split("\n", -1)) {
            final String trimmed = line.trim();
            String masked = line;
            final Matcher hit = HIT_LINE.matcher(line);
            if (hit.matches()) {
                masked = hit.group(1) + "<index>" + hit.group(3) + "<score>";
            } else if (trimmed.startsWith("maxScore:")) {
                masked = line.substring(0, line.indexOf(':') + 1) + " <score>";
            } else if (SCORE_SORT_LINE.matcher(trimmed).matches()) {
                // a _score sort value: each engine computes its own score
                masked = line.substring(0, line.indexOf(':') + 1) + " <score>";
            } else if (WRITE_COUNTER_LINE.matcher(trimmed).matches()) {
                // a requested version, seqNo or primaryTerm: each cluster counts its own writes
                masked = line.substring(0, line.indexOf(':') + 1) + " <engine>";
            } else if (trimmed.startsWith("explanation:")) {
                masked = line.substring(0, line.indexOf(':') + 1) + " <engine>";
            } else if (trimmed.startsWith("detail:")) {
                continue;
            } else if (trimmed.startsWith("shards:")) {
                masked = "shards: <engine>";
            } else if (trimmed.startsWith("option:")) {
                masked = line.replaceFirst("^(\\s*option: [^|]+\\| )[^|]+( \\| .*)$", "$1<score>$2");
            }
            out.append(masked).append('\n');
        }
        return sortUnorderedRuns(out.toString());
    }

    /** Lines that come from walking the aggregations: their order is whatever each server wrote. */
    private static boolean isUnorderedLine(final String line) {
        final String trimmed = line.trim();
        return trimmed.startsWith("iterated:") || trimmed.startsWith("asList:");
    }

    /**
     * Sorts each run of consecutive {@link #isUnorderedLine} lines. Neither engine promises an order
     * for aggregations (Elasticsearch writes them in its own internal order, not the declared one),
     * so in Phase 2 they are compared as a set: same names and values, any order.
     */
    private static String sortUnorderedRuns(final String text) {
        final List<String> lines = new ArrayList<>(Arrays.asList(text.split("\n", -1)));
        int i = 0;
        while (i < lines.size()) {
            if (!isUnorderedLine(lines.get(i))) {
                i++;
                continue;
            }
            int end = i;
            while (end < lines.size() && isUnorderedLine(lines.get(end))) {
                end++;
            }
            java.util.Collections.sort(lines.subList(i, end));
            i = end;
        }
        return String.join("\n", lines);
    }

    /**
     * Flag off against flag on: byte for byte in Phases 0 and 1; in Phase 2, after checking the
     * flag-on render really read OpenSearch (its hits come from other physical indices), with the
     * engine-computed values masked.
     */
    private static void assertFlagOffOnEquivalent(final String what, final String legacy, final String neutral) {
        if (!isPhase2()) {
            assertSameLines(what + " (flag off vs on)", legacy, neutral, false);
            return;
        }
        final List<String> esIndices = hitIndices(legacy);
        if (!esIndices.isEmpty()) {
            assertFalse(what + ": in Phase 2 the flag-on render must read OpenSearch, but it returned the "
                    + "Elasticsearch indices " + esIndices + " (fell back to Elasticsearch?)",
                    esIndices.equals(hitIndices(neutral)));
        }
        final List<String> esOrder = unorderedLines(legacy);
        final List<String> osOrder = unorderedLines(neutral);
        if (!esOrder.equals(osOrder)) {
            Logger.info(LegacyEsVtlCompatibilityTest.class, what + ": aggregation order differs between engines"
                    + " (compared as a set)\n  elasticsearch: " + esOrder + "\n  opensearch:    " + osOrder);
        }
        assertSameLines(what + " (Phase 2, Elasticsearch vs OpenSearch)",
                maskEngineValues(legacy), maskEngineValues(neutral), false);
    }

    private static List<String> unorderedLines(final String output) {
        final List<String> found = new ArrayList<>();
        for (final String line : output.split("\n")) {
            if (isUnorderedLine(line)) {
                found.add(line.trim());
            }
        }
        return found;
    }

    /**
     * Fails listing every differing line, so one run shows the whole gap. Unless {@code strict}, a
     * line where the expected side left a reference unresolved (Elasticsearch could not read it)
     * matches any value in that position; each such allowance is logged.
     */
    private static void assertSameLines(final String what, final String expected, final String actual,
            final boolean strict) {
        final String[] e = expected.split("\n", -1);
        final String[] a = actual.split("\n", -1);
        final List<String> diffs = new ArrayList<>();
        for (int i = 0; i < Math.max(e.length, a.length); i++) {
            final String el = i < e.length ? e[i] : "<missing>";
            final String al = i < a.length ? a[i] : "<missing>";
            if (el.equals(al)) {
                continue;
            }
            if (!strict && matchesWithUnresolvedAllowance(el, al)) {
                Logger.info(LegacyEsVtlCompatibilityTest.class, what + ": Elasticsearch left a reference "
                        + "unresolved, the neutral types print a value. line " + (i + 1)
                        + "\n  elasticsearch: " + el + "\n  neutral:       " + al);
                continue;
            }
            diffs.add("line " + (i + 1) + "\n  expected: " + el + "\n  actual:   " + al);
        }
        if (!diffs.isEmpty()) {
            Logger.info(LegacyEsVtlCompatibilityTest.class, "\n===== " + what + " expected =====\n" + expected
                    + "\n===== " + what + " actual =====\n" + actual);
        }
        assertTrue(what + ": " + diffs.size() + " differing line(s)\n" + String.join("\n", diffs), diffs.isEmpty());
    }

    private static boolean matchesWithUnresolvedAllowance(final String expected, final String actual) {
        final Matcher m = UNRESOLVED.matcher(expected);
        if (!m.find()) {
            return false;
        }
        m.reset();
        final StringBuilder regex = new StringBuilder();
        int last = 0;
        while (m.find()) {
            regex.append(Pattern.quote(expected.substring(last, m.start()))).append(".+?");
            last = m.end();
        }
        regex.append(Pattern.quote(expected.substring(last)));
        return actual.matches(regex.toString());
    }

    // ---------------------------------------------------------------------------------------------
    // Rendering helpers
    // ---------------------------------------------------------------------------------------------

    /**
     * Runs {@code body} with the compatibility flag set to {@code value}, then puts back whatever
     * was there before (including "not set").
     */
    private static <T> T withCompatFlag(final boolean value, final Callable<T> body) throws Exception {
        final String flag = FeatureFlagName.FEATURE_FLAG_OPEN_SEARCH_LEGACY_ES_SEARCH_COMPAT;
        final String previous = Config.getStringProperty(flag, null);
        Config.setProperty(flag, value);
        try {
            return body.call();
        } finally {
            Config.setProperty(flag, previous);
        }
    }

    /** Renders {@code vtl} as {@code user}, with {@code $q} bound to {@code q}. */
    private String render(final String vtl, final String q, final User user) throws Exception {
        final Context ctx = velocityContext(user);
        ctx.put("q", q);
        return VelocityUtil.eval(vtl, ctx);
    }

    private static List<String> hitIds(final JSONObject response) throws Exception {
        final JSONArray hits = response.getJSONObject("hits").getJSONArray("hits");
        final List<String> ids = new ArrayList<>();
        for (int i = 0; i < hits.length(); i++) {
            ids.add(hits.getJSONObject(i).getString("_id"));
        }
        return ids;
    }

    private static long totalOf(final JSONObject response) throws Exception {
        final Object total = response.getJSONObject("hits").get("total");
        return total instanceof JSONObject ? ((JSONObject) total).getLong("value") : Long.parseLong(total.toString());
    }

    /** A Velocity context with a live-mode {@code $estool} acting as {@code user}. */
    private Context velocityContext(final User user) {
        final Context ctx = new VelocityContext();
        ctx.put("estool", liveContentTool(user));
        ctx.put("response", mock(HttpServletResponse.class));
        return ctx;
    }

    /** An {@link ESContentTool} in LIVE mode acting as {@code user}. */
    private ESContentTool liveContentTool(final User user) {
        final ViewContext viewContext = mock(ViewContext.class);
        final Context velocityContext = mock(Context.class);
        final HttpServletRequest request = mock(HttpServletRequest.class);
        final HttpSession session = mock(HttpSession.class);

        when(viewContext.getVelocityContext()).thenReturn(velocityContext);
        when(viewContext.getRequest()).thenReturn(request);
        when(request.getParameter("host_id")).thenReturn(defaultHost.getInode());
        when(request.getSession(false)).thenReturn(session);
        when(request.getSession(true)).thenReturn(session);
        when(request.getSession()).thenReturn(session);
        when(request.getParameter(WebKeys.PAGE_MODE_PARAMETER)).thenReturn(PageMode.LIVE.name());
        when(session.getAttribute(WebKeys.CMS_USER)).thenReturn(user);

        HttpServletRequestThreadLocal.INSTANCE.setRequest(request);

        final ESContentTool tool = new ESContentTool();
        tool.init(viewContext);
        return tool;
    }
}
