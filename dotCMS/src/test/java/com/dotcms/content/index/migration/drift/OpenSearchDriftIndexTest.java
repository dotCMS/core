package com.dotcms.content.index.migration.drift;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.opensearch.client.opensearch.OpenSearchClient;
import org.opensearch.client.opensearch._types.ErrorResponse;
import org.opensearch.client.opensearch._types.OpenSearchException;
import org.opensearch.client.opensearch.core.SearchRequest;
import org.opensearch.client.opensearch.core.SearchResponse;
import org.opensearch.client.transport.TransportOptions;
import org.opensearch.client.transport.httpclient5.ApacheHttpClient5Options;

/**
 * The existence check runs inside the call's time budget like every other drift request: it is a
 * {@code _search} carrying the cancel interval the budget gives it, a missing index answers "does not
 * exist", and any other failure fails the call instead of being read as a missing index. Every request
 * also stops waiting on the client side within the call's budget, so an OpenSearch node that never
 * answers cannot keep the walk, and the database locks it holds, past the deadline.
 */
class OpenSearchDriftIndexTest {

    private static final String INDEX = "cluster_abc.working_20261127.os";
    private static final Duration CANCEL = Duration.ofMillis(4200);

    private OpenSearchClient client;
    private final AtomicInteger cancelRequests = new AtomicInteger();
    private OpenSearchDriftIndex index;

    @BeforeEach
    void setUp() {
        client = mock(OpenSearchClient.class);
        when(client.withTransportOptions(any(TransportOptions.class))).thenReturn(client);
        index = new OpenSearchDriftIndex(client, () -> {
            cancelRequests.incrementAndGet();
            return CANCEL;
        });
    }

    private static SearchResponse<Void> emptyAnswer() {
        return SearchResponse.<Void>searchResponseOf(b -> b.took(1).timedOut(false)
                .shards(s -> s.total(1).successful(1).failed(0))
                .hits(h -> h.hits(List.of())));
    }

    /** The client-side response timeout the request was sent with, in milliseconds. */
    private long responseTimeoutSent() {
        final ArgumentCaptor<TransportOptions> options = ArgumentCaptor.forClass(TransportOptions.class);
        verify(client).withTransportOptions(options.capture());
        return ((ApacheHttpClient5Options) options.getValue()).getRequestConfig()
                .getResponseTimeout().toMilliseconds();
    }

    private static OpenSearchException failure(final int status, final String type) {
        return new OpenSearchException(ErrorResponse.of(e -> e.status(status)
                .error(c -> c.type(type).reason("test"))));
    }

    /** An index that answers the probe exists; the probe carries the budget's cancel interval. */
    @Test
    void exists_answered_true_withBudgetCancel() throws IOException {
        when(client.search(any(SearchRequest.class), eq(Void.class))).thenReturn(emptyAnswer());

        assertTrue(index.exists(INDEX));

        final ArgumentCaptor<SearchRequest> sent = ArgumentCaptor.forClass(SearchRequest.class);
        verify(client).search(sent.capture(), eq(Void.class));
        assertEquals(List.of(INDEX), sent.getValue().index());
        assertEquals("4200ms", sent.getValue().cancelAfterTimeInterval().time());
        assertEquals(1, cancelRequests.get(), "the cancel interval is asked of the budget");
    }

    /** OpenSearch answers {@code index_not_found_exception}: the index does not exist. */
    @Test
    void exists_indexNotFound_false() throws IOException {
        when(client.search(any(SearchRequest.class), eq(Void.class)))
                .thenThrow(failure(404, "index_not_found_exception"));

        assertFalse(index.exists(INDEX));
    }

    /** Any other failure is not an answer: the call fails rather than report the slot as missing. */
    @Test
    void exists_otherFailure_unavailable() throws IOException {
        when(client.search(any(SearchRequest.class), eq(Void.class)))
                .thenThrow(failure(503, "cluster_block_exception"));

        final DriftException e = assertThrows(DriftException.class, () -> index.exists(INDEX));
        assertEquals(DriftException.Kind.UNAVAILABLE, e.kind());
    }

    /** The budget refusing the request (deadline reached) reaches the walk unchanged. */
    @Test
    void exists_deadlineReached_propagates() {
        final OpenSearchDriftIndex refused = new OpenSearchDriftIndex(client, () -> {
            throw new DriftDeadlineReached();
        });

        assertThrows(DriftDeadlineReached.class, () -> refused.exists(INDEX));
    }

    /**
     * The probe stops waiting on the client side just after OpenSearch would have cancelled it: the
     * cancel interval plus the margin the budget kept below the time left, never the socket timeout.
     */
    @Test
    void exists_clientStopsWaitingWithinTheBudget() throws IOException {
        when(client.search(any(SearchRequest.class), eq(Void.class))).thenReturn(emptyAnswer());

        index.exists(INDEX);

        assertEquals(CANCEL.plus(DriftLimits.OS_CANCEL_MARGIN).toMillis(), responseTimeoutSent());
    }

    /** The walk's own searches stop waiting on the client side within the budget too. */
    @Test
    void search_clientStopsWaitingWithinTheBudget() throws IOException {
        when(client.search(any(SearchRequest.class), eq(Void.class))).thenReturn(emptyAnswer());

        index.indexedInodes(INDEX, List.of("abc_1_DEFAULT"));

        assertEquals(CANCEL.plus(DriftLimits.OS_CANCEL_MARGIN).toMillis(), responseTimeoutSent());
    }
}
