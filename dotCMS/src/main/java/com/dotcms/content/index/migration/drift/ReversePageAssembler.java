package com.dotcms.content.index.migration.drift;

import com.dotcms.content.index.migration.drift.DriftCursor.OsKey;
import java.util.List;

/**
 * Turns the hits of one reverse request into one page of at most {@value #WINDOW} documents without
 * ever splitting a group of documents that share all four sort values.
 *
 * <p>{@code search_after} resumes strictly after the values it is given, so a page that ended in the
 * middle of such a group would skip the rest of it. The request asks for one hit more than a window.
 * When that extra hit ties with the last one, the group straddles the boundary and the page ends
 * right before the group, which then starts the next page. No extra request is needed: a straddling
 * group always includes the extra hit, so it could never fit in this page anyway. When the group
 * opens the request, every hit shares one value and the group is larger than a window: it cannot be
 * paged at all and the call fails.</p>
 */
public final class ReversePageAssembler {

    /** Documents per page. */
    public static final int WINDOW = 1000;

    private ReversePageAssembler() {
    }

    /**
     * One assembled page.
     *
     * @param hits      the documents of the page, in sort order
     * @param resumeKey the sort values the next page starts after; null when the page is empty
     * @param exhausted true when the index has no documents after this page
     */
    public record Page(List<OsHit> hits, OsKey resumeKey, boolean exhausted) {}

    /**
     * Assembles a page from the hits of one request of {@code WINDOW + 1} documents.
     *
     * @param hits the hits, in sort order, at most {@code WINDOW + 1}
     * @return the page
     * @throws DriftException of kind {@link DriftException.Kind#UNAVAILABLE} when one group alone
     *                        holds more than {@code WINDOW} documents
     */
    public static Page assemble(final List<OsHit> hits) {
        throw new UnsupportedOperationException("not implemented yet");
    }
}
