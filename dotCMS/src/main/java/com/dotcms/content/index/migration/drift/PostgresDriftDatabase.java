package com.dotcms.content.index.migration.drift;

import com.dotcms.content.index.migration.drift.DriftCursor.DbKey;
import com.dotmarketing.common.db.DotConnect;
import com.dotmarketing.common.reindex.ReindexQueueFactory;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.util.Logger;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;

/**
 * The drift statements as PostgreSQL runs them, through {@code DotConnect} with bound parameters
 * only. They run on the connection of the call's transaction.
 *
 * <p>The SQL is exposed so that an integration test can {@code EXPLAIN} exactly what runs.</p>
 */
public class PostgresDriftDatabase implements DriftDatabase {

    private final Runnable beforeStatement;

    /** Creates the database side with no time budget. */
    public PostgresDriftDatabase() {
        this(() -> { });
    }

    /**
     * Creates the database side.
     *
     * @param beforeStatement runs before every statement; throws {@link DriftDeadlineReached} once the
     *                        call's deadline has passed
     */
    public PostgresDriftDatabase(final Runnable beforeStatement) {
        this.beforeStatement = beforeStatement;
    }

    /**
     * The row's {@code asset_subtype}, read by primary key once per window row. A join would let the
     * planner walk the identifier index from its start up to the window's key (a merge join), a cost
     * that grows with the cursor's position.
     */
    private static final String ASSET_SUBTYPE_PER_ROW =
            "(SELECT i.asset_subtype FROM identifier i WHERE i.id = cvi.identifier) AS asset_subtype";

    /** The first window of a walk, in primary key order. */
    public static final String WINDOW_FROM_START_SQL =
            "SELECT cvi.identifier, cvi.lang, cvi.variant_id, cvi.working_inode, cvi.live_inode,"
            + " cvi.version_ts, " + ASSET_SUBTYPE_PER_ROW
            + " FROM contentlet_version_info cvi"
            + " ORDER BY cvi.identifier, cvi.lang, cvi.variant_id"
            + " LIMIT ?";

    /** The next window after a key, in primary key order. */
    public static final String WINDOW_AFTER_SQL =
            "SELECT cvi.identifier, cvi.lang, cvi.variant_id, cvi.working_inode, cvi.live_inode,"
            + " cvi.version_ts, " + ASSET_SUBTYPE_PER_ROW
            + " FROM contentlet_version_info cvi"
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
        final StringJoiner tuples = new StringJoiner(", ", "(", ")");
        for (int i = 0; i < count; i++) {
            tuples.add("(?, ?, ?)");
        }
        // Only "?" placeholders are appended; every key value is bound via addParam.
        // nosemgrep: gitlab.find_sec_bugs.CUSTOM_INJECTION-2
        return "SELECT identifier, lang, variant_id, live_inode FROM contentlet_version_info"
                + " WHERE (identifier, lang, variant_id) IN " + tuples;
    }

    /**
     * The reindex queue rows of {@code count} identifiers, each flagged by the queue's own
     * failed-records predicate.
     *
     * @param count how many identifiers are bound
     * @return the statement
     */
    public static String journalSql(final int count) {
        final StringJoiner identifiers = new StringJoiner(", ", "(", ")");
        for (int i = 0; i < count; i++) {
            identifiers.add("?");
        }
        // Appends "?" placeholders and the queue's constant failed-records predicate; every
        // identifier is bound via addParam.
        // nosemgrep: gitlab.find_sec_bugs.CUSTOM_INJECTION-2
        return "SELECT ident_to_index, priority, index_val, ("
                + ReindexQueueFactory.FAILED_PREDICATE + ") AS failed"
                + " FROM dist_reindex_journal WHERE ident_to_index IN " + identifiers;
    }

    @Override
    public List<WindowRow> window(final DbKey after, final int size) {
        final DotConnect dc = new DotConnect();
        if (after == null) {
            dc.setSQL(WINDOW_FROM_START_SQL);
        } else {
            dc.setSQL(WINDOW_AFTER_SQL)
                    .addParam(after.identifier())
                    .addParam(after.lang())
                    .addParam(after.variantId());
        }
        dc.addParam(size);
        final List<WindowRow> rows = new ArrayList<>(size);
        for (final Map<String, Object> r : load(dc)) {
            rows.add(new WindowRow(string(r, "identifier"), number(r, "lang"),
                    string(r, "variant_id"), string(r, "working_inode"), string(r, "live_inode"),
                    instant(r.get("version_ts")), string(r, "asset_subtype")));
        }
        return rows;
    }

    @Override
    public List<KeyRow> findByKeys(final Collection<DbKey> keys) {
        if (keys.isEmpty()) {
            return List.of();
        }
        final DotConnect dc = new DotConnect().setSQL(byKeysSql(keys.size()));
        for (final DbKey key : keys) {
            dc.addParam(key.identifier()).addParam(key.lang()).addParam(key.variantId());
        }
        final List<KeyRow> rows = new ArrayList<>(keys.size());
        for (final Map<String, Object> r : load(dc)) {
            rows.add(new KeyRow(string(r, "identifier"), number(r, "lang"),
                    string(r, "variant_id"), string(r, "live_inode")));
        }
        return rows;
    }

    @Override
    public List<JournalRow> journal(final Collection<String> identifiers) {
        if (identifiers.isEmpty()) {
            return List.of();
        }
        final DotConnect dc = new DotConnect().setSQL(journalSql(identifiers.size()));
        identifiers.forEach(dc::addParam);
        final List<JournalRow> rows = new ArrayList<>();
        for (final Map<String, Object> r : load(dc)) {
            rows.add(new JournalRow(string(r, "ident_to_index"), (int) number(r, "priority"),
                    string(r, "index_val"), Boolean.TRUE.equals(r.get("failed"))));
        }
        return rows;
    }

    /**
     * Runs a statement once the call's budget allows it; a database error (a statement timeout
     * included) fails the call.
     */
    private List<Map<String, Object>> load(final DotConnect dc) {
        beforeStatement.run();
        try {
            return dc.loadObjectResults();
        } catch (DotDataException e) {
            Logger.warn(PostgresDriftDatabase.class,
                    "A drift statement failed: " + e.getMessage(), e);
            throw new DriftException(DriftException.Kind.UNAVAILABLE,
                    "The database could not answer the drift request; try again later.", e);
        }
    }

    private static String string(final Map<String, Object> row, final String column) {
        final Object value = row.get(column);
        return value == null ? null : value.toString();
    }

    private static long number(final Map<String, Object> row, final String column) {
        return ((Number) row.get(column)).longValue();
    }

    private static Instant instant(final Object value) {
        if (value instanceof Date date) {
            return date.toInstant();
        }
        if (value instanceof OffsetDateTime odt) {
            return odt.toInstant();
        }
        return null;
    }
}
