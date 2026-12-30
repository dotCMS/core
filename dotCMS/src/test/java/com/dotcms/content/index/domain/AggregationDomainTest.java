package com.dotcms.content.index.domain;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.dotcms.rest.api.v1.DotObjectMapperProvider;
import com.dotmarketing.util.json.JSONArray;
import com.dotmarketing.util.json.JSONObject;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.guava.GuavaModule;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.elasticsearch.search.aggregations.Aggregations;
import org.elasticsearch.search.aggregations.bucket.histogram.Histogram;
import org.elasticsearch.search.aggregations.bucket.terms.Terms;
import org.junit.Test;
import org.opensearch.client.opensearch._types.aggregations.Aggregate;
import org.opensearch.client.opensearch._types.aggregations.Buckets;
import org.opensearch.client.opensearch._types.aggregations.DateHistogramBucket;
import org.opensearch.client.opensearch._types.aggregations.HistogramBucket;

/**
 * Fast unit coverage for the vendor-neutral aggregation model introduced for
 * <a href="https://github.com/dotCMS/core/issues/36026">#36026</a>. Runs without any search
 * engine: it builds the neutral types directly and verifies the contract the Velocity layer and
 * the flat-map Java callers depend on.
 */
public class AggregationDomainTest {

    /**
     * The bean-style accessors on {@link SearchHit} / {@link SearchHits} must serialize cleanly
     * (these types back several caches/REST paths) — exactly one {@code id} property, full round-trip.
     */
    @Test
    public void searchHit_jacksonRoundTrip() throws Exception {
        // Guava module so Immutables' ImmutableMap source maps deserialize (dotCMS's default
        // mapper registers the same module).
        final ObjectMapper mapper = new ObjectMapper().registerModule(new GuavaModule());

        final SearchHit hit = SearchHit.builder()
                .id("abc123")
                .index("live_idx")
                .sourceAsMap(Map.of("title", "hello"))
                .score(1.5f)
                .build();

        final String json = mapper.writeValueAsString(hit);
        assertTrue("serialized json must carry the id", json.contains("\"id\":\"abc123\""));
        assertEquals("id must not be serialized twice", json.indexOf("\"id\""), json.lastIndexOf("\"id\""));

        final SearchHit back = mapper.readValue(json, SearchHit.class);
        assertEquals("abc123", back.getId());
        assertEquals("hello", back.getSourceAsMap().get("title"));

        final SearchHits hits = SearchHits.builder()
                .addHits(hit)
                .totalHits(TotalHits.builder().value(1L).build())
                .build();
        final SearchHits hitsBack = mapper.readValue(mapper.writeValueAsString(hits), SearchHits.class);
        assertEquals(1, hitsBack.getHits().size());
        assertEquals("abc123", hitsBack.getHits().get(0).getId());
    }

    /** {@code getKeyAsNumber()} parses numeric keys leniently and returns null for non-numeric keys. */
    @Test
    public void aggregationBucket_keyAsNumber_isLenient() {
        assertEquals(42L, AggregationBucket.builder().key("42").docCount(1).build().getKeyAsNumber());
        assertEquals(3.14, AggregationBucket.builder().key("3.14").docCount(1).build().getKeyAsNumber());
        assertNull("non-numeric key must yield null, not throw",
                AggregationBucket.builder().key("Blog").docCount(1).build().getKeyAsNumber());
    }

    /**
     * The flat {@link ContentSearchResponse#aggregations()} map is derived from the tree and only
     * contains aggregations that have buckets — the legacy behaviour Java callers depend on.
     */
    @Test
    public void contentSearchResponse_flatMap_derivedFromTree() {
        final AggregationBucket blog = AggregationBucket.builder().key("Blog").docCount(7).build();
        final AggregationBucket news = AggregationBucket.builder().key("News").docCount(3).build();

        final Aggregation terms = Aggregation.builder()
                .name("content_types").type("sterms").buckets(List.of(blog, news)).build();
        // A metric-style aggregation with no buckets must be excluded from the flat map.
        final Aggregation topHits = Aggregation.builder()
                .name("top_content").type("top_hits").hits(SearchHits.empty()).build();

        final Map<String, Aggregation> tree = new LinkedHashMap<>();
        tree.put("content_types", terms);
        tree.put("top_content", topHits);

        final ContentSearchResponse response = ContentSearchResponse.builder()
                .hits(SearchHits.empty()).tookMillis(0).aggregationTree(tree).build();

        final Map<String, List<AggregationBucket>> flat = response.aggregations();
        assertTrue("terms agg must be flattened", flat.containsKey("content_types"));
        assertFalse("bucket-less top_hits must be excluded from the flat map",
                flat.containsKey("top_content"));
        assertEquals(2, flat.get("content_types").size());
        assertEquals(7L, flat.get("content_types").get(0).docCount());

        // Tree view keeps everything, including the metric aggregation.
        assertTrue(response.aggregationTree().containsKey("top_content"));
        assertNotNull(response.aggregationTree().get("top_content").getHits());
    }

    /**
     * A {@code terms} aggregation with an empty result must still appear in the flat map (with an
     * empty bucket list) — callers rely on the declared aggregation key being present even when no
     * documents matched. Regression guard for #36026 (the flat map must not drop empty-bucket terms).
     */
    @Test
    public void contentSearchResponse_flatMap_keepsEmptyTermsAggregation() {
        final Aggregation emptyTerms = Aggregation.builder()
                .name("entries").type("sterms").build(); // no buckets, no hits

        final Map<String, Aggregation> tree = new LinkedHashMap<>();
        tree.put("entries", emptyTerms);

        final ContentSearchResponse response = ContentSearchResponse.builder()
                .hits(SearchHits.empty()).tookMillis(0).aggregationTree(tree).build();

        assertTrue("empty terms aggregation key must be present",
                response.aggregations().containsKey("entries"));
        assertTrue("its bucket list must be empty", response.aggregations().get("entries").isEmpty());
    }

    /** Nested sub-aggregations survive on a bucket and are reachable via getAggregations(). */
    @Test
    public void aggregationBucket_nestedSubAggregations_areReachable() {
        final Aggregation nested = Aggregation.builder()
                .name("top_content").type("top_hits").hits(SearchHits.empty()).build();
        final AggregationBucket bucket = AggregationBucket.builder()
                .key("Blog").docCount(7)
                .subAggregations(Map.of("top_content", nested))
                .build();

        assertNotNull(bucket.getAggregations().get("top_content"));
        assertEquals("top_hits", bucket.getAggregations().get("top_content").getType());
    }

    /**
     * Jackson serialization contract for the vendor-neutral {@link ContentSearchResponse} DTO.
     *
     * <p>Note: {@code POST /api/es/raw} and the {@code esresponse} field of {@code /api/es/search} now
     * emit the legacy Elasticsearch-wire shape via {@code ESContentResourcePortlet#toLegacyEsJson()}
     * (for backward compatibility / rollback safety), so this neutral Jackson form is the DTO's
     * canonical/internal representation rather than a REST wire contract. This test still pins that
     * neutral form with the dotCMS default {@link ObjectMapper} so a change to the DTO (or the mapper
     * config) is caught here.</p>
     *
     * <p>Key guarantees: the top-level object carries {@code hits}, {@code tookMillis} and
     * {@code aggregationTree}; {@code hits} is a nested object with a {@code hits} array and
     * {@code totalHits} — NOT a bare array (a real risk because {@link SearchHits} implements
     * {@link Iterable}); and each hit exposes {@code id} and {@code sourceAsMap}.</p>
     */
    @Test
    public void contentSearchResponse_jacksonSerializesNeutralShape() throws Exception {
        // The dotCMS default mapper (the DTO's canonical neutral serialization).
        final ObjectMapper mapper = DotObjectMapperProvider.createDefaultMapper();

        final SearchHit hit = SearchHit.builder()
                .id("abc123").index("live_idx")
                .sourceAsMap(Map.of("title", "hello"))
                .score(1.5f).build();
        final SearchHits hits = SearchHits.builder()
                .addHits(hit)
                .totalHits(TotalHits.builder().value(1L).build())
                .build();
        final Aggregation terms = Aggregation.builder()
                .name("content_types").type("sterms")
                .buckets(List.of(AggregationBucket.builder().key("Blog").docCount(7).build()))
                .build();
        final ContentSearchResponse response = ContentSearchResponse.builder()
                .hits(hits).tookMillis(42L)
                .aggregationTree(Map.of("content_types", terms))
                .suggest(Map.of("titleSuggest", List.of()))
                .build();

        final JsonNode root = mapper.readTree(mapper.writeValueAsString(response));

        assertEquals("tookMillis must round-trip", 42L, root.get("tookMillis").asLong());
        assertTrue("aggregationTree must be present", root.has("aggregationTree"));
        assertTrue("declared aggregation must survive serialization",
                root.path("aggregationTree").has("content_types"));
        // The Velocity-only aliases getAggregations()/getTookInMillis()/getSuggest() must NOT leak into
        // the neutral Jackson JSON — the tree is single-sourced as aggregationTree, timing as tookMillis,
        // and suggestions are wire-omitted. The class-level @JsonIgnoreProperties (not method-level
        // @JsonIgnore) is what suppresses them here, so they stay visible to the reflection-based
        // $json.generate() path exercised in
        // jsonGenerate_ofResponse_preservesAggregationsForVelocityNavigation (issue #36435).
        assertFalse("getAggregations() must not double-emit an 'aggregations' key in the neutral JSON",
                root.has("aggregations"));
        assertFalse("getTookInMillis() must not add a 'tookInMillis' key (timing stays as tookMillis)",
                root.has("tookInMillis"));
        assertFalse("getSuggest() must not add a 'suggest' key to the neutral JSON",
                root.has("suggest"));

        // hits must be a nested object, not a bare array (SearchHits implements Iterable).
        final JsonNode hitsNode = root.get("hits");
        assertNotNull("hits object must be present", hitsNode);
        assertTrue("hits must serialize as an object, not an array", hitsNode.isObject());
        assertTrue("hits.hits array must be present", hitsNode.path("hits").isArray());
        assertTrue("totalHits must be present", hitsNode.has("totalHits"));
        assertEquals("the single hit id must be preserved",
                "abc123", hitsNode.path("hits").get(0).path("id").asText());
        assertEquals("the hit source document must be preserved",
                "hello", hitsNode.path("hits").get(0).path("sourceAsMap").path("title").asText());
    }

    /**
     * Anti-regression for the {@code value()} / {@code getValue()} pair on {@link TotalHits}. The
     * record component accessor ({@code value()}, annotated {@code @JsonProperty("value")}) and the
     * Velocity back-compat getter ({@code getValue()}) both map to the logical property {@code value},
     * so Jackson must merge them into a <b>single</b> {@code value} field — it must not emit a
     * duplicate nor throw a conflicting-getter/duplicate-property error. Serializes with the exact
     * default mapper the {@code /api/es} endpoints use, guarding against the (invalid) "duplicate
     * field" concern for good.
     */
    @Test
    public void totalHits_serializesValueOnce_despiteBackCompatGetter() throws Exception {
        final ObjectMapper mapper = DotObjectMapperProvider.createDefaultMapper();
        final TotalHits total = TotalHits.builder().value(7L).build();

        // Must not throw: value() + getValue() do not create a conflicting/duplicate property.
        final String json = mapper.writeValueAsString(total);

        // Exactly one "value" key — the back-compat getter must not double-emit it.
        final int valueKeyOccurrences = json.split("\"value\"", -1).length - 1;
        assertEquals("TotalHits must serialize 'value' exactly once (no duplicate from getValue())",
                1, valueKeyOccurrences);

        final JsonNode node = mapper.readTree(json);
        assertEquals("serialized 'value' must carry the correct number", 7L, node.get("value").asLong());
        assertEquals("value() and getValue() must return the same number",
                total.value(), total.getValue());
    }

    // =========================================================================
    // Elasticsearch factory conversion (Aggregation.from / AggregationBucket.from*)
    // =========================================================================
    //
    // These exercise the vendor-specific ES → neutral conversion deterministically (no search
    // engine, no container): the mocked ES aggregation objects mirror exactly what the live ES
    // client hands the factories, so the conversion is locked down here and not only end-to-end.

    /**
     * A {@code date_histogram} bucket key is a {@link ZonedDateTime} in Elasticsearch 7.x — NOT a
     * number. {@link AggregationBucket#fromHistogram} must normalize it to epoch-millis so that
     * {@code getKeyAsNumber()} (and the legacy {@code InternalWrapperCountDateHistogramFacet} that
     * reads it) returns a real timestamp rather than null/0. This is the trickiest branch of the
     * neutral conversion and the one with no obvious end-to-end equivalent, so it is pinned here.
     */
    @Test
    public void esFactory_dateHistogram_normalizesZonedDateTimeKeyToEpochMillis() {
        final ZonedDateTime day = ZonedDateTime.of(2024, 1, 15, 0, 0, 0, 0, ZoneOffset.UTC);
        final long expectedEpochMillis = day.toInstant().toEpochMilli();

        final Aggregations emptySubAggs = emptyEsAggregations();
        final Histogram.Bucket bucket = mock(Histogram.Bucket.class);
        when(bucket.getKey()).thenReturn(day);            // ES 7.x date-histogram key type
        when(bucket.getDocCount()).thenReturn(4L);
        when(bucket.getAggregations()).thenReturn(emptySubAggs);

        final Histogram histogram = mock(Histogram.class);
        when(histogram.getName()).thenReturn("by_day");
        when(histogram.getType()).thenReturn("date_histogram");
        doReturn(List.of(bucket)).when(histogram).getBuckets();

        final Aggregations esAggs = mock(Aggregations.class);
        when(esAggs.asList()).thenReturn(List.of(histogram));

        final Aggregation byDay = Aggregation.from(esAggs).get("by_day");
        assertNotNull("date_histogram aggregation must be mapped", byDay);
        assertEquals("date_histogram", byDay.getType());
        assertEquals("one bucket expected", 1, byDay.getBuckets().size());

        final AggregationBucket b = byDay.getBuckets().get(0);
        assertEquals("doc count must round-trip", 4L, b.getDocCount());
        assertEquals("a ZonedDateTime key must become epoch-millis, not a formatted date",
                expectedEpochMillis, b.getKeyAsNumber().longValue());
        assertEquals("getKeyAsString must expose the same epoch-millis",
                String.valueOf(expectedEpochMillis), b.getKeyAsString());
    }

    /**
     * Method to test: {@link AggregationBucket#fromHistogram} and
     *          {@link AggregationBucket#withLegacyKeyAsString()}
     * Given Scenario: an Elasticsearch {@code date_histogram} bucket whose engine-formatted key is
     *          {@code 2024-01-15} (the query's {@code format}, or the mapping's default).
     * ExpectedResult: {@code getKeyAsString()} prints the formatted date, as Elasticsearch did, both
     *          in the neutral view ({@code search}/{@code raw}, Site Search) and in the legacy view
     *          that {@code esSearch}/{@code esRaw} hand to templates (#39024). {@code key()} and
     *          {@code getKeyAsNumber()} stay epoch-millis in both.
     */
    @Test
    public void esFactory_dateHistogram_formattedKeyInEveryView() {
        final ZonedDateTime day = ZonedDateTime.of(2024, 1, 15, 0, 0, 0, 0, ZoneOffset.UTC);
        final String epochMillis = String.valueOf(day.toInstant().toEpochMilli());

        final Aggregations emptySubAggs = emptyEsAggregations();
        final Histogram.Bucket bucket = mock(Histogram.Bucket.class);
        when(bucket.getKey()).thenReturn(day);
        when(bucket.getKeyAsString()).thenReturn("2024-01-15");
        when(bucket.getDocCount()).thenReturn(4L);
        when(bucket.getAggregations()).thenReturn(emptySubAggs);

        final AggregationBucket neutral = AggregationBucket.fromHistogram(bucket);
        assertEquals("the neutral view prints the formatted date", "2024-01-15", neutral.getKeyAsString());

        final AggregationBucket legacy = neutral.withLegacyKeyAsString();
        assertEquals("the legacy view prints the formatted date", "2024-01-15", legacy.getKeyAsString());
        assertEquals("key() stays epoch-millis", epochMillis, legacy.key());
        assertEquals("getKeyAsNumber() stays epoch-millis",
                Long.parseLong(epochMillis), legacy.getKeyAsNumber().longValue());
    }

    /**
     * Method to test: {@link AggregationBucket#fromOS(DateHistogramBucket)} and
     *          {@link AggregationBucket#withLegacyKeyAsString()}
     * Given Scenario: an OpenSearch {@code date_histogram} bucket carrying {@code key_as_string}.
     * ExpectedResult: same as the Elasticsearch factory: the formatted date in both views (#39024).
     */
    @Test
    public void osFactory_dateHistogram_formattedKeyInEveryView() {
        final long epochMillis =
                ZonedDateTime.of(2024, 1, 15, 0, 0, 0, 0, ZoneOffset.UTC).toInstant().toEpochMilli();

        final AggregationBucket neutral = AggregationBucket.fromOS(DateHistogramBucket.of(
                bk -> bk.key(epochMillis).keyAsString("2024-01-15").docCount(4L)));
        assertEquals("the neutral view prints the formatted date", "2024-01-15", neutral.getKeyAsString());
        assertEquals("the legacy view prints the formatted date",
                "2024-01-15", neutral.withLegacyKeyAsString().getKeyAsString());
    }

    /**
     * Method to test: {@link ContentSearchResponse#withLegacyBucketKeys()}
     * Given Scenario: a terms aggregation whose bucket nests a {@code date_histogram} with an
     *          engine-formatted key.
     * ExpectedResult: the returned response marks the nested bucket for the legacy view and prints
     *          the formatted date; the original response is left unmarked, so the neutral callers
     *          sharing it keep the neutral JSON shape.
     */
    @Test
    public void withLegacyBucketKeys_reachesNestedBuckets_andLeavesTheOriginalAlone() {
        final long epochMillis = 1705276800000L;
        final Aggregation byDay = Aggregation.builder().name("by_day").type("date_histogram")
                .buckets(List.of(AggregationBucket.fromOS(DateHistogramBucket.of(
                        bk -> bk.key(epochMillis).keyAsString("2024-01-15").docCount(4L)))))
                .build();
        final Aggregation types = Aggregation.builder().name("types").type("sterms")
                .buckets(List.of(AggregationBucket.builder().key("Blog").docCount(4)
                        .subAggregations(Map.of("by_day", byDay)).build()))
                .build();
        final ContentSearchResponse original = ContentSearchResponse.builder()
                .hits(SearchHits.builder().hits(List.of())
                        .totalHits(TotalHits.builder().value(0L).build()).build())
                .tookMillis(1L).aggregationTree(Map.of("types", types)).build();

        final ContentSearchResponse legacy = original.withLegacyBucketKeys();

        assertEquals("2024-01-15", legacy.getAggregations().get("types").getBuckets().get(0)
                .getAggregations().get("by_day").getBuckets().get(0).getKeyAsString());
        assertTrue(legacy.getAggregations().get("types").getBuckets().get(0)
                .getAggregations().get("by_day").getBuckets().get(0).legacyKeyAsString());
        assertFalse(original.getAggregations().get("types").getBuckets().get(0)
                .getAggregations().get("by_day").getBuckets().get(0).legacyKeyAsString());
    }

    /**
     * Method to test: the three-argument {@link AggregationBucket} constructor
     * Given Scenario: code compiled against the constructor as it was before the formatted key.
     * ExpectedResult: it still exists and builds a bucket whose key text is the key.
     */
    @Test
    public void threeArgumentConstructor_isKept() {
        final AggregationBucket bucket = new AggregationBucket("Blog", 3L, Map.of());
        assertEquals("Blog", bucket.getKeyAsString());
        assertEquals(3L, bucket.getDocCount());
    }

    /**
     * The OpenSearch factory must map a {@code date_histogram} aggregation the same way the ES
     * factory does — previously {@code fromSingleOS} had no histogram branch and dropped it entirely,
     * so a {@code by_month} agg silently disappeared under OpenSearch reads (issue #36360, I-6). The
     * OpenSearch date-histogram key is already epoch-millis, and must land on {@code getKeyAsNumber()}
     * unchanged, matching the ES path.
     */
    @Test
    public void osFactory_dateHistogram_mapsBucketsWithEpochMillisKey() {
        final long epochMillis =
                ZonedDateTime.of(2024, 1, 15, 0, 0, 0, 0, ZoneOffset.UTC).toInstant().toEpochMilli();

        final Aggregate dateHistogram = Aggregate.of(a -> a.dateHistogram(dh -> dh.buckets(
                Buckets.of(bs -> bs.array(List.of(
                        DateHistogramBucket.of(bk -> bk.key(epochMillis).docCount(4L))))))));

        final Aggregation byMonth = Aggregation.fromOS(Map.of("by_month", dateHistogram)).get("by_month");
        assertNotNull("date_histogram aggregation must be mapped, not dropped", byMonth);
        assertEquals("type must match the ES path for parity", "date_histogram", byMonth.getType());
        assertEquals("one bucket expected", 1, byMonth.getBuckets().size());

        final AggregationBucket b = byMonth.getBuckets().get(0);
        assertEquals("doc count must round-trip", 4L, b.getDocCount());
        assertEquals("the epoch-millis key must survive as a number",
                epochMillis, b.getKeyAsNumber().longValue());
        assertEquals("with no key_as_string from the engine, even the legacy view prints the epoch-millis",
                String.valueOf(epochMillis), b.withLegacyKeyAsString().getKeyAsString());
    }

    /**
     * The OpenSearch factory must also map a numeric {@code histogram}; its {@code double} key is
     * kept as Elasticsearch prints it ({@code 50.0}), matching {@code AggregationBucket.fromHistogram}
     * (issue #36360, I-6; #38914), and a fractional interval keeps its buckets apart.
     */
    @Test
    public void osFactory_numericHistogram_keepsDoubleKeyAsElasticsearch() {
        final Aggregate histogram = Aggregate.of(a -> a.histogram(h -> h.buckets(
                Buckets.of(bs -> bs.array(List.of(
                        HistogramBucket.of(bk -> bk.key(50.0).docCount(2L)),
                        HistogramBucket.of(bk -> bk.key(50.5).docCount(1L))))))));

        final Aggregation byLen = Aggregation.fromOS(Map.of("by_len", histogram)).get("by_len");
        assertNotNull("numeric histogram aggregation must be mapped", byLen);
        assertEquals("histogram", byLen.getType());

        final AggregationBucket b = byLen.getBuckets().get(0);
        assertEquals("a numeric key must keep its value", 50.0, b.getKeyAsNumber().doubleValue(), 0.0);
        assertEquals("printed as Elasticsearch prints it", "50.0", b.getKeyAsString());
        assertEquals("a fractional bucket must not merge into the previous one",
                "50.5", byLen.getBuckets().get(1).getKeyAsString());
    }

    /**
     * A {@code terms} aggregation maps every bucket through {@link AggregationBucket#from}: the
     * String key round-trips on {@code getKey()}/{@code getKeyAsString()}, a non-numeric key yields
     * a null number, doc counts survive, and a metric-less terms aggregation carries no top-hits.
     */
    @Test
    public void esFactory_terms_mapsBucketsAndIsHitsFree() {
        final Aggregations emptySubAggs = emptyEsAggregations();
        final Terms.Bucket esBucket = mock(Terms.Bucket.class);
        when(esBucket.getKeyAsString()).thenReturn("text/html");
        when(esBucket.getDocCount()).thenReturn(3L);
        when(esBucket.getAggregations()).thenReturn(emptySubAggs);

        final Terms terms = mock(Terms.class);
        when(terms.getName()).thenReturn("by_mime");
        when(terms.getType()).thenReturn("sterms");
        doReturn(List.of(esBucket)).when(terms).getBuckets();

        final Aggregations esAggs = mock(Aggregations.class);
        when(esAggs.asList()).thenReturn(List.of(terms));

        final Aggregation byMime = Aggregation.from(esAggs).get("by_mime");
        assertNotNull(byMime);
        assertEquals("sterms", byMime.getType());
        assertNull("a terms aggregation carries no top-hits", byMime.getHits());
        assertEquals(1, byMime.getBuckets().size());

        final AggregationBucket b = byMime.getBuckets().get(0);
        assertEquals("text/html", b.getKey());
        assertEquals("text/html", b.getKeyAsString());
        assertNull("a non-numeric key must yield a null number", b.getKeyAsNumber());
        assertEquals(3L, b.getDocCount());
        assertTrue("no nested sub-aggregations here", b.getAggregations().isEmpty());
    }

    /** A null Elasticsearch aggregation set maps to an empty tree rather than throwing. */
    @Test
    public void esFactory_nullAggregations_yieldEmptyMap() {
        assertTrue("null ES aggregations must map to an empty tree",
                Aggregation.from((Aggregations) null).isEmpty());
    }

    /**
     * The {@code meta} object set on an aggregation in the query is preserved on the neutral type
     * via {@code getMetadata()} — closing the last equivalence gap with the ES {@code Aggregation}
     * interface ({@code getName}/{@code getType}/{@code getMetadata}). This accessor is rollback-safe
     * because the ES type exposes the same method, so a template adopting {@code $agg.metadata}
     * resolves on both N (neutral) and N-1 (ES).
     */
    @Test
    public void esFactory_metadata_isPreserved() {
        final Map<String, Object> meta = Map.of("unit", "days", "version", 2);
        final Terms terms = mock(Terms.class);
        when(terms.getName()).thenReturn("by_day");
        when(terms.getType()).thenReturn("sterms");
        when(terms.getMetadata()).thenReturn(meta);
        doReturn(List.of()).when(terms).getBuckets();

        final Aggregations esAggs = mock(Aggregations.class);
        when(esAggs.asList()).thenReturn(List.of(terms));

        assertEquals("the aggregation meta map must round-trip from ES",
                meta, Aggregation.from(esAggs).get("by_day").getMetadata());
    }

    /**
     * {@code getMetadata()} is {@code null} when no meta was set, or an empty one, as Elasticsearch
     * returns it: Velocity templates print {@code $!agg.metadata} as nothing and skip
     * {@code #if($agg.metadata)} (#38914).
     */
    @Test
    public void aggregation_metadata_isNullWhenUnsetOrEmpty() {
        assertNull("metadata must be null when unset",
                Aggregation.builder().name("x").type("sterms").build().getMetadata());
        assertNull("an empty metadata map must read as unset",
                Aggregation.builder().name("x").type("sterms").metadata(java.util.Map.of()).build().getMetadata());
    }

    // =========================================================================
    // $json.generate($rawResults.response) reflection navigation — issue #36435
    // =========================================================================
    //
    // Some templates do NOT navigate the Velocity object directly (the path #36026/#36027
    // restored); they first round-trip the raw response through JSONTool.generate(Object), i.e.
    // `#set($results = $json.generate($rawResults.response))`, and then walk the resulting
    // JSONObject: `$results.aggregations.<name>.buckets`. JSONTool.generate(Object) is literally
    // `new com.dotmarketing.util.json.JSONObject(bean)` — a reflection/bean constructor that only
    // picks up public zero-arg `getX()`/`isX()` accessors and (crucially) SKIPS any accessor
    // annotated with Jackson's @JsonIgnore. This test exercises that exact reflection path against
    // the neutral ContentSearchResponse so the regression is pinned as a fast unit test.

    /**
     * Reproduction / regression for <a href="https://github.com/dotCMS/core/issues/36435">#36435</a>.
     *
     * <p>A customer's {@code sitemap.vtl} does {@code #set($results = $json.generate($rawResults.response))}
     * and then {@code #foreach($folder in $results.aggregations.<name>.buckets)}. Before the ES→OS
     * migration the raw response was an ES {@code SearchResponse} bean and its {@code getAggregations()}
     * (and {@code getTookInMillis()}, {@code getSuggest()}) reflected into the JSON, so those survived
     * the {@code $json.generate()} hop. After the migration the raw response is
     * {@link ContentSearchResponse}; those Velocity aliases carried a method-level {@code @JsonIgnore}
     * (to keep the neutral Jackson wire single-sourced), and the dotCMS-vendored {@link JSONObject} bean
     * constructor honours {@code @JsonIgnore} too — so they vanished from the generated JSON and the
     * {@code #foreach} silently iterated zero times.</p>
     *
     * <p>Contract this pins: running the response through the same reflection constructor
     * {@code JSONTool.generate(Object)} uses must expose the Velocity-alias family — the aggregations
     * navigable as {@code aggregations.<name>.buckets} down to each bucket's {@code key}/{@code docCount},
     * plus {@code tookInMillis} and {@code suggest}. All three moved from a method-level
     * {@code @JsonIgnore} to a class-level {@code @JsonIgnoreProperties} that only Jackson honours.</p>
     */
    @Test
    public void jsonGenerate_ofResponse_preservesAggregationsForVelocityNavigation() {
        final AggregationBucket about = AggregationBucket.builder().key("/about-us/").docCount(12).build();
        final AggregationBucket products = AggregationBucket.builder().key("/products/").docCount(7).build();
        final Aggregation folders = Aggregation.builder()
                .name("folders").type("sterms").buckets(List.of(about, products)).build();

        final ContentSearchResponse response = ContentSearchResponse.builder()
                .hits(SearchHits.empty()).tookMillis(5L)
                .aggregationTree(Map.of("folders", folders))
                .suggest(Map.of("titleSuggest", List.of()))
                .build();

        // Exactly what JSONTool.generate(Object o) does: new JSONObject(o).
        final JSONObject json = new JSONObject(response);

        assertTrue("aggregations must survive the $json.generate() reflection hop (issue #36435)",
                json.has("aggregations"));

        final JSONObject aggs = json.getJSONObject("aggregations");
        assertTrue("the declared 'folders' aggregation must be present after JSON generation",
                aggs.has("folders"));

        final JSONArray buckets = aggs.getJSONObject("folders").getJSONArray("buckets");
        assertEquals("both folder buckets must survive", 2, buckets.length());
        assertEquals("/about-us/", buckets.getJSONObject(0).getString("key"));
        assertEquals(12L, buckets.getJSONObject(0).getLong("docCount"));
        assertEquals("/products/", buckets.getJSONObject(1).getString("key"));

        // The sibling Velocity aliases that shared the same latent regression (issue #36435) must also
        // survive the reflection hop: getTookInMillis() and getSuggest().
        assertEquals("tookInMillis must survive the $json.generate() reflection hop", 5L,
                json.getLong("tookInMillis"));
        assertTrue("suggest must survive the $json.generate() reflection hop", json.has("suggest"));
    }

    /** An empty (but non-null) Elasticsearch aggregation set whose buckets carry no sub-aggs. */
    // -------------------------------------------------------------------------
    // Capture of metric aggregation values and suggest extras (#38766)
    // -------------------------------------------------------------------------

    /**
     * Method to test: {@link Aggregation#from(Aggregations)}
     * Given scenario: Elasticsearch avg, sum, min and max aggregations.
     * Expected result: each keeps its value as a {@code Double} plus its formatted string, and is not
     *          hidden from {@code /api/es/raw} (Elasticsearch already listed these aggregations there).
     */
    @Test
    public void esFactory_doubleMetrics_captureValue() {
        final org.elasticsearch.search.aggregations.metrics.Avg avg =
                esMetric(org.elasticsearch.search.aggregations.metrics.Avg.class, "avg_price", "avg", 12.5d, "12.5");
        final org.elasticsearch.search.aggregations.metrics.Sum sum =
                esMetric(org.elasticsearch.search.aggregations.metrics.Sum.class, "total", "sum", 40.0d, "40.0");
        final org.elasticsearch.search.aggregations.metrics.Min min =
                esMetric(org.elasticsearch.search.aggregations.metrics.Min.class, "cheapest", "min", 1.0d, "1.0");
        final org.elasticsearch.search.aggregations.metrics.Max max =
                esMetric(org.elasticsearch.search.aggregations.metrics.Max.class, "dearest", "max", 99.0d, "99.0");
        final Aggregations esAggs = mock(Aggregations.class);
        when(esAggs.asList()).thenReturn(List.of(avg, sum, min, max));

        final Map<String, Aggregation> tree = Aggregation.from(esAggs);

        assertEquals(12.5d, tree.get("avg_price").getValue());
        assertEquals("12.5", tree.get("avg_price").getValueAsString());
        assertEquals(40.0d, tree.get("total").getValue());
        assertEquals(1.0d, tree.get("cheapest").getValue());
        assertEquals(99.0d, tree.get("dearest").getValue());
        assertFalse("ES metric aggregations were already on the wire", tree.get("avg_price").isWireHidden());
    }

    /**
     * Method to test: {@link Aggregation#from(Aggregations)}
     * Given scenario: Elasticsearch cardinality and value_count aggregations, whose value is a count.
     * Expected result: the value is kept as a {@code Long}, as Elasticsearch's {@code getValue()}
     *          returned it, so a template printing it shows {@code 42}, not {@code 42.0}.
     */
    @Test
    public void esFactory_countMetrics_captureLongValue() {
        final org.elasticsearch.search.aggregations.metrics.Cardinality cardinality =
                mock(org.elasticsearch.search.aggregations.metrics.Cardinality.class);
        when(cardinality.getName()).thenReturn("authors");
        when(cardinality.getType()).thenReturn("cardinality");
        when(cardinality.getValue()).thenReturn(42L);
        when(cardinality.value()).thenReturn(42.0d);
        when(cardinality.getValueAsString()).thenReturn("42");
        final org.elasticsearch.search.aggregations.metrics.ValueCount count =
                mock(org.elasticsearch.search.aggregations.metrics.ValueCount.class);
        when(count.getName()).thenReturn("with_price");
        when(count.getType()).thenReturn("value_count");
        when(count.getValue()).thenReturn(3L);
        when(count.value()).thenReturn(3.0d);
        when(count.getValueAsString()).thenReturn("3");
        final Aggregations esAggs = mock(Aggregations.class);
        when(esAggs.asList()).thenReturn(List.of(cardinality, count));

        final Map<String, Aggregation> tree = Aggregation.from(esAggs);

        assertEquals(42L, tree.get("authors").getValue());
        assertEquals("42", tree.get("authors").getValueAsString());
        assertEquals(3L, tree.get("with_price").getValue());
    }

    /**
     * Method to test: {@link Aggregation#fromOS(Map)}
     * Given scenario: OpenSearch avg, sum, min, max, cardinality and value_count aggregations, which
     *          the factory used to drop.
     * Expected result: all six are kept with their value ({@code Double}, {@code Long} for the two
     *          counts) and are marked hidden from {@code /api/es/raw}, whose JSON must not change.
     */
    @Test
    public void osFactory_metrics_areCapturedAndWireHidden() {
        final Map<String, Aggregate> osAggs = new LinkedHashMap<>();
        osAggs.put("avg_price", Aggregate.of(a -> a.avg(v -> v.value(12.5d).valueAsString("12.5"))));
        osAggs.put("total", Aggregate.of(a -> a.sum(v -> v.value(40.0d))));
        osAggs.put("cheapest", Aggregate.of(a -> a.min(v -> v.value(1.0d))));
        osAggs.put("dearest", Aggregate.of(a -> a.max(v -> v.value(99.0d))));
        osAggs.put("authors", Aggregate.of(a -> a.cardinality(v -> v.value(42L))));
        osAggs.put("with_price", Aggregate.of(a -> a.valueCount(v -> v.value(3.0d))));

        final Map<String, Aggregation> tree = Aggregation.fromOS(osAggs);

        assertEquals("no metric aggregation may be dropped", 6, tree.size());
        assertEquals(12.5d, tree.get("avg_price").getValue());
        assertEquals("12.5", tree.get("avg_price").getValueAsString());
        assertEquals("avg", tree.get("avg_price").getType());
        assertEquals(40.0d, tree.get("total").getValue());
        assertEquals(1.0d, tree.get("cheapest").getValue());
        assertEquals(99.0d, tree.get("dearest").getValue());
        assertEquals(42L, tree.get("authors").getValue());
        assertEquals(3L, tree.get("with_price").getValue());
        tree.values().forEach(aggregation -> assertTrue(
                aggregation.getName() + " must be hidden from /api/es/raw", aggregation.isWireHidden()));
    }

    /**
     * Method to test: {@link Aggregation#fromOS(Map)}
     * Given scenario: an OpenSearch metric aggregation with no value (no document had the field).
     * Expected result: it is kept, its value is absent, and nothing throws.
     */
    @Test
    public void osFactory_metricWithoutValue_keepsAbsentValue() {
        final Aggregation avg = Aggregation.fromOS(Map.of("avg_price",
                Aggregate.of(a -> a.avg(v -> v.value(null))))).get("avg_price");

        assertNotNull(avg);
        assertNull(avg.getValue());
    }

    /**
     * Method to test: {@link ContentSearchResponse#from(org.elasticsearch.action.search.SearchResponse)}
     * Given scenario: an Elasticsearch response with a term suggestion (carrying a frequency) and a
     *          phrase suggestion (carrying a highlighted text).
     * Expected result: the neutral suggest options keep {@code freq} and {@code highlighted} next to
     *          {@code text} and {@code score}.
     */
    @Test
    public void esSuggest_capturesFreqAndHighlighted() {
        final org.elasticsearch.search.suggest.term.TermSuggestion term =
                new org.elasticsearch.search.suggest.term.TermSuggestion("byTerm", 5,
                        org.elasticsearch.search.suggest.SortBy.SCORE);
        final org.elasticsearch.search.suggest.term.TermSuggestion.Entry termEntry =
                new org.elasticsearch.search.suggest.term.TermSuggestion.Entry(
                        new org.elasticsearch.common.text.Text("helo"), 0, 4);
        termEntry.addOption(new org.elasticsearch.search.suggest.term.TermSuggestion.Entry.Option(
                new org.elasticsearch.common.text.Text("hello"), 12, 0.8f));
        term.addTerm(termEntry);
        final org.elasticsearch.search.suggest.phrase.PhraseSuggestion phrase =
                new org.elasticsearch.search.suggest.phrase.PhraseSuggestion("byPhrase", 5);
        final org.elasticsearch.search.suggest.phrase.PhraseSuggestion.Entry phraseEntry =
                new org.elasticsearch.search.suggest.phrase.PhraseSuggestion.Entry(
                        new org.elasticsearch.common.text.Text("helo wrld"), 0, 9);
        phraseEntry.addOption(new org.elasticsearch.search.suggest.phrase.PhraseSuggestion.Entry.Option(
                new org.elasticsearch.common.text.Text("hello world"),
                new org.elasticsearch.common.text.Text("<em>hello world</em>"), 0.5f));
        phrase.addTerm(phraseEntry);
        final org.elasticsearch.action.search.SearchResponse esResponse =
                new org.elasticsearch.action.search.SearchResponse(
                        new org.elasticsearch.action.search.SearchResponseSections(null, null,
                                new org.elasticsearch.search.suggest.Suggest(new java.util.ArrayList<>(List.of(term, phrase))),
                                false, null, null, 1),
                        null, 1, 1, 0, 1L, new org.elasticsearch.action.search.ShardSearchFailure[0],
                        org.elasticsearch.action.search.SearchResponse.Clusters.EMPTY);

        final Map<String, Object> suggest = ContentSearchResponse.from(esResponse).suggest();

        assertEquals(12, firstOption(suggest, "byTerm").get("freq"));
        assertEquals("<em>hello world</em>", firstOption(suggest, "byPhrase").get("highlighted"));
        assertEquals("hello world", firstOption(suggest, "byPhrase").get("text"));
    }

    /**
     * Method to test: {@link ContentSearchResponse#from(org.opensearch.client.opensearch.core.SearchResponse)}
     * Given scenario: an OpenSearch response with a term option carrying a frequency and a phrase
     *          option carrying a highlighted text.
     * Expected result: the same neutral option keys as on Elasticsearch.
     */
    @Test
    public void osSuggest_capturesFreqAndHighlighted() {
        final org.opensearch.client.opensearch.core.SearchResponse<Object> osResponse =
                org.opensearch.client.opensearch.core.SearchResponse.searchResponseOf(r -> r
                        .took(1L).timedOut(false)
                        .shards(s -> s.total(1).successful(1).failed(0))
                        .hits(h -> h.hits(List.of()))
                        .suggest(Map.of(
                                "byTerm", List.of(org.opensearch.client.opensearch.core.search.Suggest.of(su -> su
                                        .term(t -> t.text("helo").offset(0).length(4)
                                                .options(o -> o.text("hello").score(0.8d).freq(12L))))),
                                "byPhrase", List.of(org.opensearch.client.opensearch.core.search.Suggest.of(su -> su
                                        .phrase(ph -> ph.text("helo wrld").offset(0).length(9)
                                                .options(o -> o.text("hello world").score(0.5d)
                                                        .highlighted("<em>hello world</em>"))))))));

        final Map<String, Object> suggest = ContentSearchResponse.from(osResponse).suggest();

        assertEquals(12, firstOption(suggest, "byTerm").get("freq"));
        assertEquals("<em>hello world</em>", firstOption(suggest, "byPhrase").get("highlighted"));
    }

    /**
     * Method to test: Jackson serialization of {@link Aggregation}.
     * Given scenario: an aggregation carrying a captured metric value.
     * Expected result: the neutral Jackson JSON gains none of the new members ({@code metric},
     *          {@code value}, {@code valueAsString}, {@code wireHidden}).
     */
    @Test
    public void aggregation_jacksonShape_omitsCapturedMembers() throws Exception {
        final ObjectMapper mapper = DotObjectMapperProvider.createDefaultMapper();
        final Aggregation avg = Aggregation.builder().name("avg_price").type("avg")
                .metric(new MetricValue(12.5d, "12.5")).wireHidden(true).build();

        final JsonNode node = mapper.readTree(mapper.writeValueAsString(avg));

        assertFalse(node.has("metric"));
        assertFalse(node.has("value"));
        assertFalse(node.has("valueAsString"));
        assertFalse(node.has("wireHidden"));
    }

    private static <T extends org.elasticsearch.search.aggregations.metrics.NumericMetricsAggregation.SingleValue> T esMetric(
            final Class<T> type, final String name, final String aggType, final double value,
            final String valueAsString) {
        final T metric = mock(type);
        when(metric.getName()).thenReturn(name);
        when(metric.getType()).thenReturn(aggType);
        when(metric.value()).thenReturn(value);
        when(metric.getValueAsString()).thenReturn(valueAsString);
        return metric;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> firstOption(final Map<String, Object> suggest, final String name) {
        final List<Map<String, Object>> entries = (List<Map<String, Object>>) suggest.get(name);
        final List<Map<String, Object>> options = (List<Map<String, Object>>) entries.get(0).get("options");
        return options.get(0);
    }

    private static Aggregations emptyEsAggregations() {
        final Aggregations aggs = mock(Aggregations.class);
        when(aggs.asList()).thenReturn(List.of());
        return aggs;
    }
}
