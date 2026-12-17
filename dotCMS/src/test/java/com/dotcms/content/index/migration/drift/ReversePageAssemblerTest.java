package com.dotcms.content.index.migration.drift;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.dotcms.content.index.migration.drift.DriftCursor.OsKey;
import com.dotcms.content.index.migration.drift.ReversePageAssembler.Page;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * {@code search_after} resumes strictly after the sort values it is given, so a page that ended in
 * the middle of a group of documents sharing all four values would silently skip the rest of the
 * group. These tests prove a page never ends inside such a group, that the group then starts the
 * next page, and that a group too large for any page fails the call instead of dropping documents.
 */
class ReversePageAssemblerTest {

    private static final int W = ReversePageAssembler.WINDOW;

    private static final Comparator<OsKey> ORDER = Comparator.comparing(OsKey::identifier)
            .thenComparingLong(OsKey::languageId)
            .thenComparing(OsKey::variant)
            .thenComparing(OsKey::inode);

    private static OsKey key(final int n) {
        return new OsKey(String.format("id%06d", n), 1, "default", "inode");
    }

    /** {@code count} distinct documents numbered from {@code from}. */
    private static List<OsHit> distinct(final int from, final int count) {
        final List<OsHit> hits = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            hits.add(new OsHit(String.format("id%06d_1_DEFAULT", from + i), key(from + i)));
        }
        return hits;
    }

    /** {@code count} documents that all share the sort values of document {@code n}. */
    private static List<OsHit> group(final int n, final int count) {
        final List<OsHit> hits = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            hits.add(new OsHit("dup" + n + "_" + i, key(n)));
        }
        return hits;
    }

    /** Fewer hits than a window: they are the whole page and nothing comes after them. */
    @Test
    void shortPage_isLast() {
        final Page page = ReversePageAssembler.assemble(distinct(0, 3));
        assertEquals(3, page.hits().size());
        assertEquals(key(2), page.resumeKey());
        assertTrue(page.exhausted());
    }

    /** No hits at all: empty and last. */
    @Test
    void emptyPage_isLast() {
        final Page page = ReversePageAssembler.assemble(List.of());
        assertTrue(page.hits().isEmpty());
        assertTrue(page.exhausted());
    }

    /** Exactly a window and no extra hit: last page. */
    @Test
    void exactWindow_isLast() {
        final Page page = ReversePageAssembler.assemble(distinct(0, W));
        assertEquals(W, page.hits().size());
        assertTrue(page.exhausted());
    }

    /** Window plus one, the extra one distinct: the extra one is dropped and starts the next page. */
    @Test
    void windowPlusOne_untied_extraDropped() {
        final Page page = ReversePageAssembler.assemble(distinct(0, W + 1));
        assertEquals(W, page.hits().size());
        assertEquals(key(W - 1), page.resumeKey());
        assertFalse(page.exhausted());
    }

    /**
     * The extra hit ties with the last one: the group straddles the boundary, so the page ends right
     * before the group and the group starts the next page.
     */
    @Test
    void tiedBoundary_pageEndsBeforeGroup() {
        final List<OsHit> hits = new ArrayList<>(distinct(0, W - 2));
        hits.addAll(group(W - 2, 3));
        final Page page = ReversePageAssembler.assemble(hits);
        assertEquals(W - 2, page.hits().size());
        assertEquals(key(W - 3), page.resumeKey());
        assertFalse(page.exhausted());
    }

    /** A group shorter than a window that opened the request and ends before the boundary is kept. */
    @Test
    void groupAtStart_endingBeforeBoundary_isKept() {
        final List<OsHit> hits = new ArrayList<>(group(0, 600));
        hits.addAll(distinct(1, 401));
        final Page page = ReversePageAssembler.assemble(hits);
        assertEquals(W, page.hits().size());
        assertEquals(key(400), page.resumeKey());
        assertFalse(page.exhausted());
    }

    /** Every hit of the request shares one value: the group is larger than a window, the call fails. */
    @Test
    void groupLargerThanWindow_fails() {
        final DriftException e = assertThrows(DriftException.class,
                () -> ReversePageAssembler.assemble(group(0, W + 1)));
        assertEquals(DriftException.Kind.UNAVAILABLE, e.kind());
        assertTrue(e.getMessage().contains(key(0).identifier()), "names the tied values");
    }

    /** No document is lost: walking every page of an index with groups yields each document once. */
    @Test
    void walkingPages_neverSkipsADocument() {
        final List<OsHit> index = new ArrayList<>(distinct(0, 990));
        index.addAll(group(990, 20));
        index.addAll(distinct(1010, 1490));
        index.addAll(group(2500, 1000));
        index.addAll(distinct(2501, 3));
        final List<OsHit> seen = new ArrayList<>();
        OsKey after = null;
        boolean exhausted = false;
        int pages = 0;
        while (!exhausted && pages++ < 20) {
            final OsKey from = after;
            final List<OsHit> request = index.stream()
                    .filter(h -> from == null || ORDER.compare(h.key(), from) > 0)
                    .limit(W + 1L).toList();
            final Page page = ReversePageAssembler.assemble(request);
            seen.addAll(page.hits());
            after = page.resumeKey();
            exhausted = page.exhausted();
        }
        assertEquals(index, seen);
    }
}
