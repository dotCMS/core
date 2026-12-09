package com.dotcms.content.index.domain;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.guava.GuavaModule;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.Test;
import org.apache.lucene.search.Explanation;
import org.apache.lucene.search.TotalHits.Relation;
import org.elasticsearch.common.document.DocumentField;
import org.elasticsearch.common.text.Text;
import org.opensearch.client.json.JsonData;
import org.opensearch.client.opensearch._types.FieldValue;
import org.opensearch.client.opensearch.core.search.HitsMetadata;
import org.opensearch.client.opensearch.core.search.Hit;

/**
 * Unit tests for {@link SearchHit} conversion from vendor types, focused on the per-hit
 * {@code sortValues} mapping restored for
 * <a href="https://github.com/dotCMS/core/issues/36581">#36581</a>. Exercises the OpenSearch
 * {@code Hit.sort()} unwrap branch (a {@code List<FieldValue>} tagged union), which the ES-only
 * integration environment does not cover.
 */
public class SearchHitTest {

    /**
     * Method to test: {@link SearchHit#from(Hit)}
     * Given scenario: an OpenSearch hit whose {@code sort()} carries a double and a string FieldValue.
     * Expected result: {@code getSortValues()} unwraps each FieldValue to its raw scalar, in order.
     */
    @Test
    public void from_openSearchHit_unwrapsSortValues() {
        final Hit<Object> osHit = Hit.of(builder -> builder
                .index("idx")
                .id("1")
                .sort(Arrays.asList(FieldValue.of(11.82d), FieldValue.of("abc"))));

        final SearchHit hit = SearchHit.from(osHit);

        final List<Object> sortValues = hit.getSortValues();
        assertEquals("both sort values must survive the conversion", 2, sortValues.size());
        assertEquals(11.82d, ((Number) sortValues.get(0)).doubleValue(), 0.0001d);
        assertEquals("abc", sortValues.get(1));
    }

    /**
     * Method to test: {@link SearchHit#from(Hit)}
     * Given scenario: an OpenSearch hit with no {@code sort()} values (a relevance-only query).
     * Expected result: {@code getSortValues()} is empty (never null), so serializers omit the
     *          {@code sort} key instead of emitting an empty array.
     */
    @Test
    public void from_openSearchHit_noSort_yieldsEmptySortValues() {
        final Hit<Object> osHit = Hit.of(builder -> builder.index("idx").id("1"));

        final SearchHit hit = SearchHit.from(osHit);

        assertTrue("a hit without a sort clause must expose empty sort values",
                hit.getSortValues().isEmpty());
    }

    /**
     * Method to test: {@link SearchHit#from(Hit)}
     * Given scenario: the {@code sort()} list contains a raw Java {@code null} element (defensive
     *          against a client that yields nulls).
     * Expected result: the conversion does not NPE and maps the null element to a null entry.
     */
    @Test
    public void from_openSearchHit_nullSortElement_doesNotThrow() {
        final Hit<Object> osHit = Hit.of(builder -> builder
                .index("idx")
                .id("1")
                .sort(Arrays.asList(FieldValue.of(1.0d), null)));

        final SearchHit hit = SearchHit.from(osHit);

        final List<Object> sortValues = hit.getSortValues();
        assertEquals(2, sortValues.size());
        assertEquals(1.0d, ((Number) sortValues.get(0)).doubleValue(), 0.0001d);
        assertTrue("a null FieldValue element must map to null, not throw", sortValues.get(1) == null);
    }

    /**
     * Method to test: {@link SearchHit#from(Hit)}
     * Given scenario: an OpenSearch hit carrying highlight fragments for the {@code content} field,
     *          as Site Search requests them.
     * Expected result: the fragments survive the conversion, so search-result snippets keep their
     *          emphasis in the phases where OpenSearch serves reads (issue #36360).
     */
    @Test
    public void from_openSearchHit_carriesHighlightFragments() {
        final Hit<Object> osHit = Hit.of(builder -> builder
                .index("idx")
                .id("1")
                .highlight(Map.of("content",
                        Arrays.asList("an <em>argue</em>ment", "and <em>argues</em> again"))));

        final SearchHit hit = SearchHit.from(osHit);

        assertTrue("a highlighted hit must take the highlight-bearing shape",
                hit instanceof SiteSearchHit);
        final List<String> fragments = hit.highlightsFor("content");
        assertEquals("both fragments must survive the conversion", 2, fragments.size());
        assertTrue(fragments.get(0).contains("<em>argue</em>"));
        assertTrue(fragments.get(1).contains("<em>argues</em>"));
    }

    /**
     * Method to test: {@link SearchHit#from(Hit)}
     * Given scenario: a hit from a query that never asked for highlighting — i.e. every content search.
     * Expected result: the lean {@link ContentSearchHit} shape, which carries no highlight state at
     *          all. This is the invariant that keeps the content path from paying for a Site Search
     *          concern, so it is asserted rather than assumed.
     */
    @Test
    public void from_openSearchHit_noHighlight_yieldsLeanContentShape() {
        final Hit<Object> osHit = Hit.of(builder -> builder.index("idx").id("1"));

        final SearchHit hit = SearchHit.from(osHit);

        assertTrue("an un-highlighted hit must take the lean shape",
                hit instanceof ContentSearchHit);
        assertTrue("the builder default must behave the same",
                SearchHit.builder().id("1").build() instanceof ContentSearchHit);
    }

    /**
     * Method to test: {@link SearchHit#highlightsFor(String)}
     * Given scenario: a hit with no highlighting at all, and a field that was never highlighted.
     * Expected result: an empty list either way — callers turn this straight into an array, so a
     *          null would NPE.
     */
    @Test
    public void highlightsFor_absentField_yieldsEmptyList() {
        final Hit<Object> osHit = Hit.of(builder -> builder.index("idx").id("1"));

        final SearchHit hit = SearchHit.from(osHit);

        assertTrue("an un-highlighted field must yield an empty list, not null",
                hit.highlightsFor("content").isEmpty());
        assertTrue("the builder default must behave the same",
                SearchHit.builder().id("1").build().highlightsFor("content").isEmpty());
    }

    /**
     * Method to test: {@link SearchHit#highlightsFor(String)}
     * Given scenario: the highlight map carries the field as an explicit {@code null} value rather than
     *          omitting it. Both unvalidated inputs can produce this — the OpenSearch adapter passes
     *          {@code Hit.highlight()} through as-is, and a {@code "highlights": {"content": null}}
     *          payload survives deserialization.
     * Expected result: an empty list, not {@code null}. {@code getOrDefault} would have returned the
     *          {@code null} (it only substitutes when the key is absent) and NPE'd at the caller's
     *          {@code toArray}.
     */
    @Test
    public void highlightsFor_fieldMappedToNull_yieldsEmptyList() {
        final Map<String, List<String>> withNullValue = new HashMap<>();
        withNullValue.put("content", null);
        withNullValue.put("title", List.of("a <em>fragment</em>"));

        final SearchHit hit = SearchHit.builder().id("1").highlights(withNullValue).build();

        assertTrue("precondition: a non-empty map must still pick the highlight-bearing shape",
                hit instanceof SiteSearchHit);
        assertTrue("a field explicitly mapped to null must yield an empty list, not null",
                hit.highlightsFor("content").isEmpty());
        assertEquals("a sibling field with real fragments must still resolve",
                1, hit.highlightsFor("title").size());
    }

    /**
     * Method to test: {@link SearchHit#fromJson}
     * Given scenario: a Site Search hit carrying highlight fragments is serialized and read back
     *          through the {@link SearchHit} interface.
     * Expected result: it returns as the highlight-bearing shape with its fragments intact. Pinning
     *          deserialization to one implementation would drop them silently instead — the whole
     *          reason the creator rebuilds through the builder.
     */
    @Test
    public void jacksonRoundTrip_highlightedHit_keepsFragments() throws Exception {
        final ObjectMapper mapper = new ObjectMapper().registerModule(new GuavaModule());
        final SearchHit hit = SearchHit.builder()
                .id("abc123")
                .index("sitesearch_1")
                .highlights(Map.of("content", List.of("an <em>argue</em>ment")))
                .build();
        assertTrue("precondition: the builder must pick the highlight-bearing shape",
                hit instanceof SiteSearchHit);

        final SearchHit back = mapper.readValue(mapper.writeValueAsString(hit), SearchHit.class);

        assertTrue("a highlighted hit must come back as the highlight-bearing shape",
                back instanceof SiteSearchHit);
        assertEquals("the fragments must survive the round-trip",
                List.of("an <em>argue</em>ment"), back.highlightsFor("content"));
        assertEquals("abc123", back.getId());
    }

    /**
     * Method to test: {@link SearchHit#fromJson}
     * Given scenario: a content hit — no highlight key in the JSON — read back through the interface.
     * Expected result: the lean shape, so the round-trip does not quietly widen every cached hit into
     *          the Site Search one.
     */
    @Test
    public void jacksonRoundTrip_contentHit_staysLean() throws Exception {
        final ObjectMapper mapper = new ObjectMapper().registerModule(new GuavaModule());
        final SearchHit hit = SearchHit.builder().id("abc123").index("live_1").build();

        final SearchHit back = mapper.readValue(mapper.writeValueAsString(hit), SearchHit.class);

        assertTrue("an un-highlighted hit must come back lean", back instanceof ContentSearchHit);
        assertEquals("abc123", back.getId());
    }

    // -------------------------------------------------------------------------
    // Capture of per-hit metadata and maxScore (#38766)
    // -------------------------------------------------------------------------

    /**
     * Method to test: {@link SearchHit#from(org.elasticsearch.search.SearchHit)}
     * Given scenario: an Elasticsearch hit from a query that asked for version, sequence number,
     *          explanation, named queries, a stored field and inner hits.
     * Expected result: {@code getMetadata()} carries every value, with the explanation tree and the
     *          inner hits converted to neutral types.
     */
    @Test
    public void from_elasticsearchHit_capturesMetadata() {
        final org.elasticsearch.search.SearchHit inner =
                new org.elasticsearch.search.SearchHit(2, "c1", new Text("_doc"), Map.of(), Map.of());
        final org.elasticsearch.search.SearchHit esHit = new org.elasticsearch.search.SearchHit(1, "a1",
                new Text("_doc"), Map.of("tags", new DocumentField("tags", List.of("x", "y"))), Map.of());
        esHit.version(3L);
        esHit.setSeqNo(10L);
        esHit.setPrimaryTerm(1L);
        esHit.explanation(Explanation.match(2.0f, "sum of", Explanation.match(1.0f, "weight")));
        esHit.matchedQueries(new String[]{"byTitle"});
        esHit.setInnerHits(Map.of("comments", new org.elasticsearch.search.SearchHits(
                new org.elasticsearch.search.SearchHit[]{inner},
                new org.apache.lucene.search.TotalHits(1, Relation.EQUAL_TO), 1.0f)));

        final HitMetadata metadata = SearchHit.from(esHit).getMetadata();

        assertNotNull("per-hit metadata must be captured", metadata);
        assertEquals(Long.valueOf(3L), metadata.getVersion());
        assertEquals(Long.valueOf(10L), metadata.getSeqNo());
        assertEquals(Long.valueOf(1L), metadata.getPrimaryTerm());
        assertEquals(2.0d, metadata.getExplanation().getValue().doubleValue(), 0.0001d);
        assertEquals("sum of", metadata.getExplanation().getDescription());
        assertEquals("weight", metadata.getExplanation().getDetails().get(0).getDescription());
        assertEquals(List.of("byTitle"), metadata.getMatchedQueries());
        assertEquals(List.of("x", "y"), metadata.getFieldValues().get("tags"));
        assertEquals("c1", metadata.getInnerHits().get("comments").getHits().get(0).getId());
    }

    /**
     * Method to test: {@link SearchHit#from(org.elasticsearch.search.SearchHit)}
     * Given scenario: an Elasticsearch hit from a query that asked for none of the optional values,
     *          so the client reports its "not set" defaults (version -1, sequence number -2, primary
     *          term 0).
     * Expected result: those defaults are captured as absent ({@code null}) and the collections as
     *          empty; the wrapper, not the capture, prints the defaults again.
     */
    @Test
    public void from_elasticsearchHit_unsetValues_areCapturedAsAbsent() {
        final org.elasticsearch.search.SearchHit esHit =
                new org.elasticsearch.search.SearchHit(1, "a1", new Text("_doc"), Map.of(), Map.of());

        final HitMetadata metadata = SearchHit.from(esHit).getMetadata();

        assertNotNull(metadata);
        assertNull("ES version -1 means not requested", metadata.getVersion());
        assertNull("ES seqNo -2 means not requested", metadata.getSeqNo());
        assertNull("ES primaryTerm 0 means not requested", metadata.getPrimaryTerm());
        assertNull(metadata.getExplanation());
        assertTrue(metadata.getInnerHits().isEmpty());
        assertTrue(metadata.getMatchedQueries().isEmpty());
        assertTrue(metadata.getFieldValues().isEmpty());
    }

    /**
     * Method to test: {@link SearchHit#from(Hit)}
     * Given scenario: an OpenSearch hit carrying version, sequence number, primary term, explanation,
     *          named queries, a requested field and inner hits.
     * Expected result: {@code getMetadata()} carries every value, as on Elasticsearch.
     */
    @Test
    public void from_openSearchHit_capturesMetadata() {
        final Hit<Object> osHit = Hit.of(b -> b
                .index("idx").id("a1")
                .version(3L).seqNo(10L).primaryTerm(1L)
                .explanation(e -> e.value(2.0f).description("sum of")
                        .details(d -> d.value(1.0f).description("weight").details(List.of())))
                .matchedQueries("byTitle")
                .fields("tags", JsonData.of(List.of("x", "y")))
                .innerHits("comments", ih -> ih.hits(h -> h
                        .total(t -> t.value(1L).relation(
                                org.opensearch.client.opensearch.core.search.TotalHitsRelation.Eq))
                        .hits(List.of(Hit.of(c -> c.index("idx").id("c1")))))));

        final HitMetadata metadata = SearchHit.from(osHit).getMetadata();

        assertNotNull("per-hit metadata must be captured", metadata);
        assertEquals(Long.valueOf(3L), metadata.getVersion());
        assertEquals(Long.valueOf(10L), metadata.getSeqNo());
        assertEquals(Long.valueOf(1L), metadata.getPrimaryTerm());
        assertEquals(2.0d, metadata.getExplanation().getValue().doubleValue(), 0.0001d);
        assertEquals("weight", metadata.getExplanation().getDetails().get(0).getDescription());
        assertEquals(List.of("byTitle"), metadata.getMatchedQueries());
        assertEquals(List.of("x", "y"), metadata.getFieldValues().get("tags"));
        assertEquals("c1", metadata.getInnerHits().get("comments").getHits().get(0).getId());
    }

    /**
     * Method to test: {@link SearchHit#from(Hit)}
     * Given scenario: an OpenSearch hit from a query that asked for none of the optional values.
     * Expected result: the scalar values are absent and the collections empty, never {@code null}.
     */
    @Test
    public void from_openSearchHit_unsetValues_areCapturedAsAbsent() {
        final HitMetadata metadata = SearchHit.from(Hit.of(b -> b.index("idx").id("a1"))).getMetadata();

        assertNotNull(metadata);
        assertNull(metadata.getVersion());
        assertNull(metadata.getSeqNo());
        assertNull(metadata.getPrimaryTerm());
        assertNull(metadata.getExplanation());
        assertTrue(metadata.getInnerHits().isEmpty());
        assertTrue(metadata.getMatchedQueries().isEmpty());
        assertTrue(metadata.getFieldValues().isEmpty());
    }

    /**
     * Method to test: the previous {@link ContentSearchHit} / {@link SiteSearchHit} constructors and
     *          {@link SearchHit#builder()}.
     * Given scenario: code compiled before the capture builds hits the old way.
     * Expected result: it still compiles and runs, and the metadata is simply absent (FR-013).
     */
    @Test
    public void previousConstructors_stillWork_withoutMetadata() {
        final ContentSearchHit content =
                new ContentSearchHit("1", "idx", Map.of(), 1.0f, Map.of(), List.of());
        final SiteSearchHit site = new SiteSearchHit("1", "idx", Map.of(), 1.0f, Map.of(), List.of(),
                Map.of("content", List.of("a")));

        assertNull(content.getMetadata());
        assertNull(site.getMetadata());
        assertNull(SearchHit.builder().id("1").build().getMetadata());
    }

    /**
     * Method to test: {@link SearchHits#from(org.elasticsearch.search.SearchHits)} and
     *          {@link SearchHits#from(HitsMetadata)}.
     * Given scenario: hit lists with and without a maximum score; Elasticsearch reports a missing one
     *          as {@code NaN}, OpenSearch omits it.
     * Expected result: {@code getMaxScore()} carries the value when present and is absent otherwise,
     *          on both engines. The {@code NaN} of Elasticsearch is not stored.
     */
    @Test
    public void searchHitsFrom_capturesMaxScore_andAbsentAsNull() {
        final org.apache.lucene.search.TotalHits none = new org.apache.lucene.search.TotalHits(0, Relation.EQUAL_TO);
        assertEquals(Float.valueOf(3.2f), SearchHits.from(new org.elasticsearch.search.SearchHits(
                new org.elasticsearch.search.SearchHit[0], none, 3.2f)).getMaxScore());
        assertNull("ES NaN means no score", SearchHits.from(new org.elasticsearch.search.SearchHits(
                new org.elasticsearch.search.SearchHit[0], none, Float.NaN)).getMaxScore());

        assertEquals(Float.valueOf(1.5f), SearchHits.from(
                HitsMetadata.of(h -> h.hits(List.<Hit<Object>>of()).maxScore(1.5f))).getMaxScore());
        assertNull(SearchHits.from(HitsMetadata.of(h -> h.hits(List.<Hit<Object>>of()))).getMaxScore());
    }

    /**
     * Method to test: Jackson serialization of {@link SearchHits} and {@link SearchHit}.
     * Given scenario: a hit list with a maximum score and a hit carrying metadata.
     * Expected result: neither {@code maxScore} nor {@code metadata} appears in the Jackson JSON,
     *          and reading it back still works through {@code fromJson}.
     */
    @Test
    public void jackson_doesNotSerializeMaxScoreOrMetadata() throws Exception {
        final ObjectMapper mapper = new ObjectMapper().registerModule(new GuavaModule());
        final SearchHit hit = SearchHit.from(Hit.of(b -> b.index("idx").id("a1").version(3L)));
        final SearchHits hits = SearchHits.from(HitsMetadata.of(h -> h
                .hits(List.of(Hit.<Object>of(b -> b.index("idx").id("a1").version(3L))))
                .maxScore(1.5f)));

        final String hitJson = mapper.writeValueAsString(hit);
        final String hitsJson = mapper.writeValueAsString(hits);

        assertFalse("metadata must stay out of the hit JSON", hitJson.contains("metadata"));
        assertFalse("maxScore must stay out of the hits JSON", hitsJson.contains("maxScore"));
        assertEquals("a1", mapper.readValue(hitJson, SearchHit.class).getId());
    }
}
