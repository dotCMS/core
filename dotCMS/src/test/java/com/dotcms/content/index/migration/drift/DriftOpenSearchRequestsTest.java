package com.dotcms.content.index.migration.drift;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.dotcms.content.index.migration.drift.DriftCursor.OsKey;
import java.time.Duration;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.opensearch.client.opensearch._types.FieldSort;
import org.opensearch.client.opensearch._types.FieldValue;
import org.opensearch.client.opensearch._types.SortOrder;
import org.opensearch.client.opensearch._types.mapping.FieldType;
import org.opensearch.client.opensearch._types.query_dsl.Query;
import org.opensearch.client.opensearch.core.SearchRequest;

/**
 * Every OpenSearch request drift sends must stay cheap and cancellable: no {@code _source}, no total
 * hit tracking, at most one window, and a server-side cancel interval. These tests build each request
 * and check its shape without a cluster, plus the rule that a partial answer is an error.
 */
class DriftOpenSearchRequestsTest {

    private static final String INDEX = "cluster_abc.working_20261127.os";
    private static final Duration CANCEL = Duration.ofMillis(5000);

    private static void assertCheap(final SearchRequest request, final int size) {
        assertEquals(List.of(INDEX), request.index());
        assertEquals(size, request.size());
        assertNotNull(request.source(), "_source must be set explicitly");
        assertTrue(request.source().isFetch());
        assertFalse(request.source().fetch(), "_source: false");
        assertNotNull(request.trackTotalHits());
        assertTrue(request.trackTotalHits().isEnabled());
        assertFalse(request.trackTotalHits().enabled(), "track_total_hits: false");
        assertNotNull(request.cancelAfterTimeInterval(), "cancel_after_time_interval must be set");
        assertEquals("5000ms", request.cancelAfterTimeInterval().time());
    }

    private static List<String> filterFields(final Query query, final boolean mustNot) {
        final List<Query> clauses = mustNot ? query.bool().mustNot() : query.bool().filter();
        return clauses.stream()
                .map(q -> q.isExists() ? "exists:" + q.exists().field()
                        : q.isTerm() ? "term:" + q.term().field() + "=" + q.term().value().stringValue()
                        : q._kind().toString())
                .collect(Collectors.toList());
    }

    /**
     * The existence check is a cheap {@code _search} that matches nothing: it carries the call's
     * cancel interval like every other drift request, and a missing index answers it with an error.
     */
    @Test
    void existsProbe_shape() {
        final SearchRequest request = DriftOpenSearchRequests.existsProbe(INDEX, CANCEL);
        assertCheap(request, 0);
        assertTrue(request.query().isMatchNone(), "the probe matches no document");
    }

    /** The page step's lookup asks for exactly the given ids and only their indexed inode. */
    @Test
    void idsLookup_shape() {
        final List<String> ids = List.of("a_1_DEFAULT", "b_1_DEFAULT", "c_2_DEFAULT");
        final SearchRequest request = DriftOpenSearchRequests.idsLookup(INDEX, ids, CANCEL);
        assertCheap(request, 3);
        assertTrue(request.query().isIds());
        assertEquals(ids, request.query().ids().values());
        assertEquals(List.of(DriftOpenSearchRequests.INODE_FIELD),
                request.docvalueFields().stream().map(f -> f.field()).collect(Collectors.toList()));
    }

    /** The first reverse page: documents with an identifier, sorted on the four key fields. */
    @Test
    void reversePage_firstPage_shape() {
        final SearchRequest request = DriftOpenSearchRequests.reversePage(INDEX, null,
                DriftFilters.NONE, ReversePageAssembler.WINDOW + 1, CANCEL);
        assertCheap(request, ReversePageAssembler.WINDOW + 1);
        assertTrue(request.query().isBool());
        assertEquals(List.of("exists:" + DriftOpenSearchRequests.IDENTIFIER_FIELD),
                filterFields(request.query(), false));
        assertTrue(request.searchAfter().isEmpty(), "no search_after on the first page");

        final List<FieldSort> sort = request.sort().stream().map(s -> s.field())
                .collect(Collectors.toList());
        assertEquals(List.of(DriftOpenSearchRequests.IDENTIFIER_FIELD,
                        DriftOpenSearchRequests.LANGUAGE_FIELD,
                        DriftOpenSearchRequests.VARIANT_FIELD,
                        DriftOpenSearchRequests.INODE_FIELD),
                sort.stream().map(FieldSort::field).collect(Collectors.toList()));
        sort.forEach(s -> assertEquals(SortOrder.Asc, s.order(), s.field()));
        assertEquals(List.of(FieldType.Keyword, FieldType.Long, FieldType.Keyword, FieldType.Keyword),
                sort.stream().map(FieldSort::unmappedType).collect(Collectors.toList()),
                "unmapped_type on every sort field so an index missing one does not fail the search");
    }

    /** A later reverse page resumes after the four values of the cursor, typed as the fields are. */
    @Test
    void reversePage_resumes_withTypedSearchAfter() {
        final OsKey after = new OsKey("abc", 10, "default", "0b2c");
        final List<FieldValue> values = DriftOpenSearchRequests.reversePage(INDEX, after,
                DriftFilters.NONE, 1001, CANCEL).searchAfter();
        assertEquals(4, values.size());
        assertEquals("abc", values.get(0).stringValue());
        assertEquals(10L, values.get(1).longValue());
        assertEquals("default", values.get(2).stringValue());
        assertEquals("0b2c", values.get(3).stringValue());
    }

    /** With a content type, the reverse page also filters on the document's lower-cased type. */
    @Test
    void reversePage_contentType_addsLowerCasedTerm() {
        final SearchRequest request = DriftOpenSearchRequests.reversePage(INDEX, null,
                new DriftFilters("BlogPost", null), 1001, CANCEL);
        assertEquals(List.of("exists:" + DriftOpenSearchRequests.IDENTIFIER_FIELD,
                        "term:" + DriftOpenSearchRequests.CONTENT_TYPE_FIELD + "=blogpost"),
                filterFields(request.query(), false));
    }

    /** Orphans are the documents without an identifier, counted and read with the same filter. */
    @Test
    void orphanRequests_shape() {
        // The count is a search for no hits, so that it can be cancelled on the server like the rest.
        final SearchRequest count = DriftOpenSearchRequests.orphanCount(INDEX, DriftFilters.NONE, CANCEL);
        assertEquals(List.of(INDEX), count.index());
        assertEquals(0, count.size());
        assertFalse(count.source().fetch(), "_source: false");
        assertTrue(count.trackTotalHits().enabled(), "the count must be exact");
        assertEquals("5000ms", count.cancelAfterTimeInterval().time());
        assertEquals(List.of("exists:" + DriftOpenSearchRequests.IDENTIFIER_FIELD),
                filterFields(count.query(), true));

        final SearchRequest page = DriftOpenSearchRequests.orphanPage(INDEX, DriftFilters.NONE,
                1000, CANCEL);
        assertCheap(page, 1000);
        assertEquals(List.of("exists:" + DriftOpenSearchRequests.IDENTIFIER_FIELD),
                filterFields(page.query(), true));
        assertEquals(List.of(DriftOpenSearchRequests.INODE_FIELD),
                page.docvalueFields().stream().map(f -> f.field()).collect(Collectors.toList()));
    }

    /** A hit's sort array is read back into the four key values. */
    @Test
    void keyOf_readsFourValues() {
        final OsKey key = DriftOpenSearchRequests.keyOf(List.of(FieldValue.of("abc"),
                FieldValue.of(2L), FieldValue.of("default"), FieldValue.of("0b2c")));
        assertEquals(new OsKey("abc", 2, "default", "0b2c"), key);
    }

    /** A complete answer passes. */
    @Test
    void checkComplete_completeAnswer_passes() {
        assertDoesNotThrow(() -> DriftOpenSearchRequests.checkComplete(false, 0));
    }

    /** A search that timed out on the server is never read as missing documents. */
    @Test
    void checkComplete_timedOut_fails() {
        final DriftException e = assertThrows(DriftException.class,
                () -> DriftOpenSearchRequests.checkComplete(true, 0));
        assertEquals(DriftException.Kind.UNAVAILABLE, e.kind());
    }

    /** A search with failed shards is never read as missing documents. */
    @Test
    void checkComplete_failedShards_fails() {
        final DriftException e = assertThrows(DriftException.class,
                () -> DriftOpenSearchRequests.checkComplete(false, 1));
        assertEquals(DriftException.Kind.UNAVAILABLE, e.kind());
        assertNull(e.getCause());
    }
}
