package com.dotcms.content.index.migration.drift;

import com.dotcms.content.index.migration.drift.DriftCursor.DbKey;
import java.util.Collection;
import java.util.List;

/**
 * The drift statements as PostgreSQL runs them, through {@code DotConnect} with bound parameters
 * only. They run on the connection of the call's transaction.
 *
 * <p>The SQL is exposed so that an integration test can {@code EXPLAIN} exactly what runs.</p>
 */
public class PostgresDriftDatabase implements DriftDatabase {

    /** The first window of a walk, in primary key order. */
    public static final String WINDOW_FROM_START_SQL =
            "SELECT cvi.identifier, cvi.lang, cvi.variant_id, cvi.working_inode, cvi.live_inode,"
            + " cvi.version_ts, i.asset_subtype"
            + " FROM contentlet_version_info cvi"
            + " LEFT JOIN identifier i ON i.id = cvi.identifier"
            + " ORDER BY cvi.identifier, cvi.lang, cvi.variant_id"
            + " LIMIT ?";

    /** The next window after a key, in primary key order. */
    public static final String WINDOW_AFTER_SQL =
            "SELECT cvi.identifier, cvi.lang, cvi.variant_id, cvi.working_inode, cvi.live_inode,"
            + " cvi.version_ts, i.asset_subtype"
            + " FROM contentlet_version_info cvi"
            + " LEFT JOIN identifier i ON i.id = cvi.identifier"
            + " WHERE (cvi.identifier, cvi.lang, cvi.variant_id) > (?, ?, ?)"
            + " ORDER BY cvi.identifier, cvi.lang, cvi.variant_id"
            + " LIMIT ?";

    /**
     * The primary key lookup of a reverse page for {@code count} keys.
     *
     * @param count how many {@code (identifier, lang, variant_id)} tuples are bound
     * @return the statement
     */
    public static String byKeysSql(final int count) {
        throw new UnsupportedOperationException("not implemented yet");
    }

    @Override
    public List<WindowRow> window(final DbKey after, final int size) {
        throw new UnsupportedOperationException("not implemented yet");
    }

    @Override
    public List<KeyRow> findByKeys(final Collection<DbKey> keys) {
        throw new UnsupportedOperationException("not implemented yet");
    }

    @Override
    public List<JournalRow> journal(final Collection<String> identifiers) {
        throw new UnsupportedOperationException("not implemented yet");
    }
}
