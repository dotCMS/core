package com.dotcms.content.index.migration.drift;

import com.dotcms.content.index.migration.drift.DriftCursor.OsKey;
import java.time.Duration;
import java.util.List;
import org.opensearch.client.opensearch._types.FieldValue;
import org.opensearch.client.opensearch.core.CountRequest;
import org.opensearch.client.opensearch.core.SearchRequest;

/**
 * Builds the OpenSearch requests of a drift walk and checks their answers. Kept apart from the
 * client so the exact shape of each request can be tested without a cluster.
 *
 * <p>Every search reads no {@code _source}, does not track total hits, and carries
 * {@code cancel_after_time_interval}, so OpenSearch stops the search on its side if drift has
 * already given up on it.</p>
 */
public final class DriftOpenSearchRequests {

    /** Keyword holding the lower-cased identifier. */
    public static final String IDENTIFIER_FIELD = "identifier_dotraw";
    /** Numeric language id. */
    public static final String LANGUAGE_FIELD = "languageid";
    /** Variant id. */
    public static final String VARIANT_FIELD = "variant";
    /** Keyword holding the lower-cased inode. */
    public static final String INODE_FIELD = "inode_dotraw";
    /** Content type variable of the document. */
    public static final String CONTENT_TYPE_FIELD = "contenttype";

    private DriftOpenSearchRequests() {
    }

    /**
     * The page step's lookup: the given ids, returning only their indexed inode.
     *
     * @param index       the physical index
     * @param ids         at most one window of document ids
     * @param cancelAfter how long OpenSearch may run the search before cancelling it
     * @return the request
     */
    public static SearchRequest idsLookup(final String index, final List<String> ids,
            final Duration cancelAfter) {
        throw new UnsupportedOperationException("not implemented yet");
    }

    /**
     * One reverse page: documents that have an identifier, in key order, after {@code after}.
     *
     * @param index       the physical index
     * @param after       the sort values to resume after, or null for the first page
     * @param filters     the call's filters ({@code contentType} becomes a term filter)
     * @param size        how many hits to ask for
     * @param cancelAfter how long OpenSearch may run the search before cancelling it
     * @return the request
     */
    public static SearchRequest reversePage(final String index, final OsKey after,
            final DriftFilters filters, final int size, final Duration cancelAfter) {
        throw new UnsupportedOperationException("not implemented yet");
    }

    /**
     * Counts the documents without {@code identifier_dotraw}.
     *
     * @param index   the physical index
     * @param filters the call's filters
     * @return the request
     */
    public static CountRequest orphanCount(final String index, final DriftFilters filters) {
        throw new UnsupportedOperationException("not implemented yet");
    }

    /**
     * Reads documents without {@code identifier_dotraw}.
     *
     * @param index       the physical index
     * @param filters     the call's filters
     * @param size        how many to read
     * @param cancelAfter how long OpenSearch may run the search before cancelling it
     * @return the request
     */
    public static SearchRequest orphanPage(final String index, final DriftFilters filters,
            final int size, final Duration cancelAfter) {
        throw new UnsupportedOperationException("not implemented yet");
    }

    /**
     * Reads the four sort values OpenSearch returned with a reverse hit.
     *
     * @param sort the hit's {@code sort} array
     * @return the key
     */
    public static OsKey keyOf(final List<FieldValue> sort) {
        throw new UnsupportedOperationException("not implemented yet");
    }

    /**
     * Rejects a partial answer, so that documents a shard did not return are never reported as
     * missing.
     *
     * @param timedOut     the response's {@code timed_out}
     * @param failedShards the response's failed shard count
     * @throws DriftException of kind {@link DriftException.Kind#UNAVAILABLE} when the answer is partial
     */
    public static void checkComplete(final boolean timedOut, final int failedShards) {
        throw new UnsupportedOperationException("not implemented yet");
    }
}
