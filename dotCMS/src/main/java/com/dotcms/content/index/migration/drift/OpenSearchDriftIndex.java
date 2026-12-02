package com.dotcms.content.index.migration.drift;

import com.dotcms.content.index.migration.drift.DriftCursor.OsKey;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.opensearch.client.opensearch.OpenSearchClient;

/**
 * The drift requests as OpenSearch runs them. Requests are built by {@link DriftOpenSearchRequests};
 * every answer is checked for {@code timed_out} and failed shards before it is read.
 */
public class OpenSearchDriftIndex implements DriftIndex {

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

    @Override
    public Map<String, String> indexedInodes(final String index, final List<String> documentIds) {
        throw new UnsupportedOperationException("not implemented yet");
    }

    @Override
    public List<OsHit> reversePage(final String index, final OsKey after, final DriftFilters filters,
            final int size) {
        throw new UnsupportedOperationException("not implemented yet");
    }

    @Override
    public long orphanCount(final String index, final DriftFilters filters) {
        throw new UnsupportedOperationException("not implemented yet");
    }

    @Override
    public List<Orphan> orphans(final String index, final DriftFilters filters, final int size) {
        throw new UnsupportedOperationException("not implemented yet");
    }
}
