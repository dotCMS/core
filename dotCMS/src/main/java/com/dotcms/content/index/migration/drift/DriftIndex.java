package com.dotcms.content.index.migration.drift;

import com.dotcms.content.index.migration.drift.DriftCursor.OsKey;
import java.util.List;
import java.util.Map;

/**
 * The read-only OpenSearch requests a drift walk sends to the slot's index. Each one asks for at
 * most one window of documents, reads no {@code _source}, and fails rather than return a partial
 * answer ({@code timed_out} or failed shards).
 */
public interface DriftIndex {

    /**
     * A document that has no {@code identifier_dotraw}.
     *
     * @param documentId   its {@code _id}
     * @param indexedInode its {@code inode_dotraw}, possibly null
     */
    record Orphan(String documentId, String indexedInode) {}

    /**
     * Looks documents up by id and returns the indexed inode of those that exist.
     *
     * @param index       the physical index
     * @param documentIds at most one window of ids
     * @return {@code _id} to {@code inode_dotraw}, only for the ids that were found
     */
    Map<String, String> indexedInodes(String index, List<String> documentIds);

    /**
     * Reads the next reverse page in sort order.
     *
     * @param index   the physical index
     * @param after   the sort values to resume after, or null for the first page
     * @param filters the call's filters (only {@code contentType} applies to the index)
     * @param size    how many hits to ask for
     * @return the hits in sort order
     */
    List<OsHit> reversePage(String index, OsKey after, DriftFilters filters, int size);

    /**
     * Counts the documents that have no {@code identifier_dotraw}.
     *
     * @param index   the physical index
     * @param filters the call's filters
     * @return the count
     */
    long orphanCount(String index, DriftFilters filters);

    /**
     * Reads documents that have no {@code identifier_dotraw}.
     *
     * @param index   the physical index
     * @param filters the call's filters
     * @param size    how many to read
     * @return up to {@code size} of them
     */
    List<Orphan> orphans(String index, DriftFilters filters, int size);

    /**
     * Whether the physical index exists, asked within the call's time budget.
     *
     * @param index the physical index
     * @return true when OpenSearch has it
     */
    boolean exists(String index);
}
