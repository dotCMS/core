package com.dotcms.content.index.migration.drift;

import com.dotcms.content.index.migration.drift.DriftCursor.DbKey;
import com.dotcms.content.index.migration.drift.DriftDatabase.WindowRow;
import com.dotcms.content.index.migration.drift.IndexDriftRow.Status;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The database-to-index direction of a walk. One iteration reads one window of
 * {@code contentlet_version_info} in primary key order, keeps the rows the slot and the filters
 * select, and looks them up in the index by document id. A row with no document is
 * {@link IndexDriftRow.Status#MISSING}; a document holding another inode is
 * {@link IndexDriftRow.Status#STALE}.
 */
public class DriftPageStep {

    /** Database keys read per iteration. */
    public static final int WINDOW = 1000;

    private final DriftDatabase database;
    private final DriftIndex index;

    /**
     * Creates the step.
     *
     * @param database the database statements
     * @param index    the index requests
     */
    public DriftPageStep(final DriftDatabase database, final DriftIndex index) {
        this.database = database;
        this.index = index;
    }

    /**
     * The outcome of one iteration.
     *
     * @param rows        the drifting rows found, at most the {@code remaining} asked for
     * @param resumeAfter the key the next iteration starts after
     * @param exhausted   true when the table has no rows after this window
     */
    public record Iteration(List<IndexDriftRow> rows, DbKey resumeAfter, boolean exhausted) {}

    /**
     * Runs one iteration.
     *
     * @param slot      the slot being walked
     * @param osIndex   the slot's physical OpenSearch index
     * @param after     the last key already scanned or returned, or null to start
     * @param filters   the call's filters
     * @param remaining how many more rows the call may return
     * @return the iteration's rows and where to resume
     */
    public Iteration next(final DriftSlot slot, final String osIndex, final DbKey after,
            final DriftFilters filters, final int remaining) {
        final List<WindowRow> window = database.window(after, WINDOW);
        final boolean lastWindow = window.size() < WINDOW;
        final DbKey endOfWindow = window.isEmpty() ? after : window.get(window.size() - 1).key();

        final Map<String, WindowRow> selected = new LinkedHashMap<>();
        for (final WindowRow row : window) {
            if (inodeFor(slot, row) != null && matches(row, filters)) {
                selected.put(IndexDocumentId.of(row.identifier(), row.lang(), row.variantId()), row);
            }
        }
        if (selected.isEmpty()) {
            return new Iteration(List.of(), endOfWindow, lastWindow);
        }

        final Map<String, String> indexed =
                index.indexedInodes(osIndex, new ArrayList<>(selected.keySet()));
        final List<IndexDriftRow> drift = new ArrayList<>();
        for (final Map.Entry<String, WindowRow> entry : selected.entrySet()) {
            final WindowRow row = entry.getValue();
            final IndexDriftRow found = compare(row, inodeFor(slot, row), indexed.get(entry.getKey()));
            if (found == null) {
                continue;
            }
            drift.add(found);
            if (drift.size() >= remaining) {
                if (!row.key().equals(endOfWindow)) {
                    // Cut inside the window: the rows after this one were not looked at yet.
                    return new Iteration(drift, row.key(), false);
                }
                break;
            }
        }
        return new Iteration(drift, endOfWindow, lastWindow);
    }

    /** The inode the slot expects for a row, or null when the slot has no version of it. */
    private static String inodeFor(final DriftSlot slot, final WindowRow row) {
        return slot == DriftSlot.LIVE ? row.liveInode() : row.workingInode();
    }

    /** Applies the call's filters to a row already read. */
    private static boolean matches(final WindowRow row, final DriftFilters filters) {
        if (filters.hasContentType() && !filters.contentType().equalsIgnoreCase(row.assetSubtype())) {
            return false;
        }
        return !filters.hasSince() || (row.versionTs() != null && !row.versionTs().isBefore(filters.since()));
    }

    /**
     * Classifies one row. The index lower-cases keyword values, so inodes are compared ignoring case.
     *
     * @return the drifting row, or null when the two sides agree
     */
    private static IndexDriftRow compare(final WindowRow row, final String inode,
            final String indexedInode) {
        final Status status;
        if (indexedInode == null) {
            status = Status.MISSING;
        } else if (!inode.equalsIgnoreCase(indexedInode)) {
            status = Status.STALE;
        } else {
            return null;
        }
        return new IndexDriftRow(row.identifier(), row.lang(), row.variantId(), null, inode,
                indexedInode, status, null, null);
    }
}
