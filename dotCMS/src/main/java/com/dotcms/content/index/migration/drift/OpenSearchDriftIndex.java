package com.dotcms.content.index.migration.drift;

import com.dotcms.content.index.migration.drift.DriftCursor.OsKey;
import com.dotmarketing.util.Logger;
import jakarta.json.JsonArray;
import jakarta.json.JsonString;
import jakarta.json.JsonValue;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Supplier;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.core5.util.Timeout;
import org.opensearch.client.json.JsonData;
import org.opensearch.client.opensearch.OpenSearchClient;
import org.opensearch.client.opensearch._types.OpenSearchException;
import org.opensearch.client.opensearch.core.SearchRequest;
import org.opensearch.client.opensearch.core.SearchResponse;
import org.opensearch.client.opensearch.core.search.Hit;
import org.opensearch.client.transport.httpclient5.ApacheHttpClient5Options;

/**
 * The drift requests as OpenSearch runs them. Requests are built by {@link DriftOpenSearchRequests};
 * every answer is checked for {@code timed_out} and failed shards before it is read.
 *
 * <p>Any failure to get a complete answer, including OpenSearch cancelling the search on its side,
 * becomes a {@link DriftException.Kind#UNAVAILABLE}: an incomplete answer must never be read as
 * missing documents.</p>
 *
 * <p>Every request also stops waiting on the client side shortly after OpenSearch was asked to cancel
 * it, instead of at the client's socket timeout: a node that never answers, not even with the
 * cancellation, cannot keep the walk and the database locks it holds past the call's deadline. When
 * several hosts are configured the transport tries the next one after a timeout, so with several hung
 * hosts the wait is a multiple of that limit.</p>
 */
public class OpenSearchDriftIndex implements DriftIndex {

    /** The error type OpenSearch answers a search on a missing index with. */
    private static final String INDEX_NOT_FOUND = "index_not_found_exception";

    private final OpenSearchClient client;
    private final Supplier<Duration> cancelAfter;

    /**
     * Creates the index side of a walk.
     *
     * @param client      the OpenSearch client
     * @param cancelAfter the server-side cancel interval for the next request, read per request so it
     *                    can shrink as the call's deadline approaches
     */
    public OpenSearchDriftIndex(final OpenSearchClient client, final Supplier<Duration> cancelAfter) {
        this.client = client;
        this.cancelAfter = cancelAfter;
    }

    /**
     * Whether the index exists, asked with a {@code _search} that carries the call's cancel interval.
     * Only {@code index_not_found_exception} means "does not exist"; any other failure fails the call,
     * since reading it as a missing index would report the whole slot as drifting.
     *
     * @param index the physical index
     * @return true when OpenSearch has it
     */
    @Override
    public boolean exists(final String index) {
        final Duration cancel = cancelAfter.get();
        final SearchRequest request = DriftOpenSearchRequests.existsProbe(index, cancel);
        final SearchResponse<Void> response;
        try {
            response = withinBudget(cancel).search(request, Void.class);
        } catch (OpenSearchException e) {
            if (isIndexNotFound(e)) {
                return false;
            }
            throw unavailable(e);
        } catch (Exception e) {
            throw unavailable(e);
        }
        DriftOpenSearchRequests.checkComplete(Boolean.TRUE.equals(response.timedOut()),
                response.shards().failed());
        return true;
    }

    /**
     * The client for one request, which stops waiting for the answer {@link DriftLimits#OS_CANCEL_MARGIN}
     * after OpenSearch was asked to cancel it. The budget keeps the cancel interval that margin below the
     * time the call has left, so the client gives up no later than the deadline.
     */
    private OpenSearchClient withinBudget(final Duration cancel) {
        final Timeout limit = Timeout.ofMilliseconds(cancel.plus(DriftLimits.OS_CANCEL_MARGIN).toMillis());
        return client.withTransportOptions(ApacheHttpClient5Options.DEFAULT.toBuilder()
                .setRequestConfig(RequestConfig.custom()
                        .setConnectTimeout(limit)
                        .setConnectionRequestTimeout(limit)
                        .setResponseTimeout(limit)
                        .build())
                .build());
    }

    private static boolean isIndexNotFound(final OpenSearchException e) {
        return e.error() != null && INDEX_NOT_FOUND.equals(e.error().type());
    }

    @Override
    public Map<String, String> indexedInodes(final String index, final List<String> documentIds) {
        if (documentIds.isEmpty()) {
            return Map.of();
        }
        final SearchResponse<Void> response =
                search(cancel -> DriftOpenSearchRequests.idsLookup(index, documentIds, cancel));
        final Map<String, String> found = new HashMap<>();
        for (final Hit<Void> hit : response.hits().hits()) {
            found.put(hit.id(), inodeOf(hit));
        }
        return found;
    }

    @Override
    public List<OsHit> reversePage(final String index, final OsKey after, final DriftFilters filters,
            final int size) {
        final SearchResponse<Void> response = search(
                cancel -> DriftOpenSearchRequests.reversePage(index, after, filters, size, cancel));
        final List<OsHit> hits = new ArrayList<>(response.hits().hits().size());
        for (final Hit<Void> hit : response.hits().hits()) {
            hits.add(new OsHit(hit.id(), DriftOpenSearchRequests.keyOf(hit.sort())));
        }
        return hits;
    }

    @Override
    public long orphanCount(final String index, final DriftFilters filters) {
        final SearchResponse<Void> response =
                search(cancel -> DriftOpenSearchRequests.orphanCount(index, filters, cancel));
        if (response.hits().total() == null) {
            throw new DriftException(DriftException.Kind.UNAVAILABLE,
                    "OpenSearch did not return the number of documents without an identifier.");
        }
        return response.hits().total().value();
    }

    @Override
    public List<Orphan> orphans(final String index, final DriftFilters filters, final int size) {
        final SearchResponse<Void> response = search(
                cancel -> DriftOpenSearchRequests.orphanPage(index, filters, size, cancel));
        final List<Orphan> orphans = new ArrayList<>(response.hits().hits().size());
        for (final Hit<Void> hit : response.hits().hits()) {
            orphans.add(new Orphan(hit.id(), inodeOf(hit)));
        }
        return orphans;
    }

    /**
     * Runs a search built with the next cancel interval, waiting for it no longer than that interval
     * plus the budget's margin, and rejects a partial answer.
     */
    private SearchResponse<Void> search(final Function<Duration, SearchRequest> build) {
        final Duration cancel = cancelAfter.get();
        final SearchRequest request = build.apply(cancel);
        final SearchResponse<Void> response;
        try {
            response = withinBudget(cancel).search(request, Void.class);
        } catch (Exception e) {
            throw unavailable(e);
        }
        DriftOpenSearchRequests.checkComplete(Boolean.TRUE.equals(response.timedOut()),
                response.shards().failed());
        return response;
    }

    /** The {@code inode_dotraw} doc value of a hit, or null when the document has none. */
    private static String inodeOf(final Hit<Void> hit) {
        final JsonData field = hit.fields().get(DriftOpenSearchRequests.INODE_FIELD);
        if (field == null) {
            return null;
        }
        JsonValue value = field.toJson();
        if (value instanceof JsonArray array) {
            value = array.isEmpty() ? null : array.get(0);
        }
        return value instanceof JsonString text ? text.getString() : null;
    }

    private static DriftException unavailable(final Exception e) {
        Logger.warn(OpenSearchDriftIndex.class,
                "A drift request to OpenSearch failed: " + e.getMessage(), e);
        return new DriftException(DriftException.Kind.UNAVAILABLE,
                "OpenSearch could not answer the drift request; try again later.", e);
    }
}
