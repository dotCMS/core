package com.dotcms.content.index.migration.drift;

import com.dotcms.content.index.migration.drift.DriftCursor.DbKey;
import java.time.Instant;
import java.util.Collection;
import java.util.List;

/**
 * The three read-only statements a drift walk runs against the database. Each reads a bounded number
 * of keys through a primary key or an index; none of them grows with the size of the table.
 */
public interface DriftDatabase {

    /**
     * One row of a page window.
     *
     * @param identifier   the identifier
     * @param lang         the language id
     * @param variantId    the variant id
     * @param workingInode the working inode
     * @param liveInode    the live inode, null when the content has no live version
     * @param versionTs    when the version info last changed
     * @param assetSubtype the content type variable from {@code identifier}, null when that row is gone
     */
    record WindowRow(String identifier, long lang, String variantId, String workingInode,
            String liveInode, Instant versionTs, String assetSubtype) {

        /**
         * The primary key of this row.
         *
         * @return the key
         */
        public DbKey key() {
            return new DbKey(identifier, lang, variantId);
        }
    }

    /**
     * A row found by primary key during the reverse step.
     *
     * @param identifier the identifier
     * @param lang       the language id
     * @param variantId  the variant id
     * @param liveInode  the live inode, null when the content has no live version
     */
    record KeyRow(String identifier, long lang, String variantId, String liveInode) {}

    /**
     * One reindex queue row for a drifting identifier.
     *
     * @param identifier the {@code ident_to_index} value
     * @param priority   the queue priority
     * @param indexVal   the recorded cause, possibly null
     * @param failed     whether the row matches the queue's failed-records predicate
     */
    record JournalRow(String identifier, int priority, String indexVal, boolean failed) {}

    /**
     * Reads the next window of {@code contentlet_version_info} in primary key order.
     *
     * @param after the last key already scanned, or null to start from the beginning
     * @param size  the window size
     * @return up to {@code size} rows strictly after {@code after}
     */
    List<WindowRow> window(DbKey after, int size);

    /**
     * Looks rows up by primary key.
     *
     * @param keys at most one window of keys
     * @return the rows that exist, in no particular order
     */
    List<KeyRow> findByKeys(Collection<DbKey> keys);

    /**
     * Reads the reindex queue rows of the given identifiers.
     *
     * @param identifiers at most one window of identifiers
     * @return every queue row for them
     */
    List<JournalRow> journal(Collection<String> identifiers);
}
