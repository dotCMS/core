package com.dotcms.content.index.migration.drift;

import com.dotcms.content.index.migration.drift.DriftCursor.DbKey;
import com.dotcms.content.index.migration.drift.DriftCursor.OsKey;
import com.dotcms.content.index.migration.drift.DriftDatabase.KeyRow;
import com.dotcms.content.index.migration.drift.DriftIndex.Orphan;
import com.dotcms.content.index.migration.drift.IndexDocumentId.Key;
import com.dotcms.content.index.migration.drift.IndexDriftRow.Status;
import com.dotcms.content.index.migration.drift.ReversePageAssembler.Page;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The index-to-database direction of a walk. It finds {@link IndexDriftRow.Status#EXTRA} documents:
 * those whose key has no database row, or, on the live slot, whose row has no live version.
 *
 * <p>First, once per walk, the documents that have no {@code identifier_dotraw} and therefore no
 * place in the sort order are counted and up to one window of them is reported. Then the index is
 * paged with {@code search_after} on its four key fields and each page is looked up by primary key
 * in one statement.</p>
 */
public class DriftReverseStep {

    private final DriftDatabase database;
    private final DriftIndex index;

    /**
     * Creates the step.
     *
     * @param database the database statements
     * @param index    the index requests
     */
    public DriftReverseStep(final DriftDatabase database, final DriftIndex index) {
        this.database = database;
        this.index = index;
    }

    /**
     * The documents without an identifier.
     *
     * @param rows     the ones reported: the whole block of at most one window, or none
     * @param total    how many exist
     * @param deferred true when the block did not fit in the rows left and none was read
     */
    public record Orphans(List<IndexDriftRow> rows, long total, boolean deferred) {

        /**
         * Orphans that were read (or that do not exist).
         *
         * @param rows  the ones reported
         * @param total how many exist
         */
        public Orphans(final List<IndexDriftRow> rows, final long total) {
            this(rows, total, false);
        }
    }

    /**
     * The outcome of one reverse iteration.
     *
     * @param rows        the {@code EXTRA} rows found, at most the {@code remaining} asked for
     * @param resumeAfter the sort values the next iteration starts after
     * @param exhausted   true when the index has no documents after this page
     */
    public record Iteration(List<IndexDriftRow> rows, OsKey resumeAfter, boolean exhausted) {}

    /**
     * Reports the documents that have no {@code identifier_dotraw}, as one block of at most one
     * window. These documents share no sort value a later call could resume from, so the block is
     * never split: when it does not fit in the rows the call has left, none of it is read and the
     * result is marked deferred, leaving the caller to report it in a call with room for it.
     *
     * @param osIndex   the slot's physical OpenSearch index
     * @param filters   the call's filters
     * @param remaining how many more rows the call may return
     * @return the rows reported and the total, or an empty deferred result when the block does not fit
     */
    public Orphans orphans(final String osIndex, final DriftFilters filters, final int remaining) {
        final long total = index.orphanCount(osIndex, filters);
        if (total == 0) {
            return new Orphans(List.of(), 0);
        }
        final int block = (int) Math.min(total, ReversePageAssembler.WINDOW);
        if (block > remaining) {
            return new Orphans(List.of(), total, true);
        }
        final List<IndexDriftRow> rows = new ArrayList<>();
        for (final Orphan orphan : index.orphans(osIndex, filters, block)) {
            rows.add(extra(null, orphan.documentId(), orphan.indexedInode()));
        }
        return new Orphans(rows, total);
    }

    /**
     * Runs one reverse iteration.
     *
     * @param slot      the slot being walked
     * @param osIndex   the slot's physical OpenSearch index
     * @param after     the sort values to resume after, or null for the first page
     * @param filters   the call's filters
     * @param remaining how many more rows the call may return
     * @return the iteration's rows and where to resume
     */
    public Iteration next(final DriftSlot slot, final String osIndex, final OsKey after,
            final DriftFilters filters, final int remaining) {
        final Page page = ReversePageAssembler.assemble(
                index.reversePage(osIndex, after, filters, ReversePageAssembler.WINDOW + 1));
        final List<OsHit> hits = page.hits();
        if (hits.isEmpty()) {
            return new Iteration(List.of(), after, page.exhausted());
        }

        final Map<OsHit, Key> keys = new HashMap<>();
        for (final OsHit hit : hits) {
            IndexDocumentId.split(hit.documentId(), hit.key().identifier(), hit.key().languageId())
                    .ifPresent(key -> keys.put(hit, key));
        }
        final Map<DbKey, KeyRow> rows = new HashMap<>();
        if (!keys.isEmpty()) {
            final Set<DbKey> lookup = new LinkedHashSet<>();
            keys.values().forEach(k -> lookup.add(dbKey(k)));
            database.findByKeys(lookup).forEach(r ->
                    rows.put(new DbKey(r.identifier(), r.lang(), r.variantId()), r));
        }

        final List<IndexDriftRow> extra = new ArrayList<>();
        for (int i = 0; i < hits.size(); i++) {
            final OsHit hit = hits.get(i);
            final Key key = keys.get(hit);
            if (!isExtra(slot, key == null ? null : rows.get(dbKey(key)), key)) {
                continue;
            }
            extra.add(extra(key, hit.documentId(), hit.key().inode()));
            if (extra.size() >= remaining) {
                if (i < hits.size() - 1) {
                    return cutAt(hits, i, extra);
                }
                break;
            }
        }
        return new Iteration(extra, page.resumeKey(), page.exhausted());
    }

    /**
     * Ends the iteration after hit {@code i}. {@code search_after} skips every document whose sort
     * values are at or before the resume key, so when the next hit ties with hit {@code i} the cut
     * moves back to just before their group, and the rows reported from the group are dropped to be
     * found again on the next call.
     */
    private static Iteration cutAt(final List<OsHit> hits, final int i, final List<IndexDriftRow> extra) {
        final OsKey cutKey = hits.get(i).key();
        if (!hits.get(i + 1).key().equals(cutKey)) {
            return new Iteration(extra, cutKey, false);
        }
        int groupStart = i;
        while (groupStart > 0 && hits.get(groupStart - 1).key().equals(cutKey)) {
            groupStart--;
        }
        if (groupStart == 0) {
            throw new DriftException(DriftException.Kind.UNAVAILABLE,
                    "Documents sharing the sort values (identifier " + cutKey.identifier()
                    + ", language " + cutKey.languageId() + ", variant " + cutKey.variant()
                    + ", inode " + cutKey.inode() + ") drift more than the requested limit; "
                    + "ask again with a larger limit.");
        }
        final Set<String> inGroup = new HashSet<>();
        for (int j = groupStart; j <= i; j++) {
            inGroup.add(hits.get(j).documentId());
        }
        final List<IndexDriftRow> kept = extra.stream()
                .filter(r -> !inGroup.contains(r.documentId())).toList();
        return new Iteration(kept, hits.get(groupStart - 1).key(), false);
    }

    /**
     * Whether a document has no counterpart: its id does not match its own fields, its key has no
     * row, or, on the live slot, the row has no live version.
     */
    private static boolean isExtra(final DriftSlot slot, final KeyRow row, final Key key) {
        if (key == null || row == null) {
            return true;
        }
        return slot == DriftSlot.LIVE && row.liveInode() == null;
    }

    private static DbKey dbKey(final Key key) {
        return new DbKey(key.identifier(), key.languageId(), key.variantId());
    }

    /** An EXTRA row; the key parts are null when the document id could not be read. */
    private static IndexDriftRow extra(final Key key, final String documentId,
            final String indexedInode) {
        return new IndexDriftRow(key == null ? null : key.identifier(),
                key == null ? null : key.languageId(), key == null ? null : key.variantId(),
                documentId, null, indexedInode, Status.EXTRA, null, null);
    }
}
