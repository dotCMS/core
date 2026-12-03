package com.dotcms.content.index.migration.drift;

import java.time.Instant;

/**
 * The optional filters of a drift call. They never widen what a step reads: the page step applies them
 * in memory to a database window it has already read, so a filter that matches little cannot make one
 * statement walk more of the table. The reverse step sends {@code contentType} to OpenSearch as a
 * {@code term} filter, which only narrows its page.
 *
 * @param contentType the content type variable to keep, compared ignoring case; null for all types
 * @param since       keep only rows whose {@code version_ts} is at or after this instant; null for all
 */
public record DriftFilters(String contentType, Instant since) {

    /** No filter. */
    public static final DriftFilters NONE = new DriftFilters(null, null);

    /**
     * Whether a content type filter was given.
     *
     * @return true when {@code contentType} is set
     */
    public boolean hasContentType() {
        return contentType != null && !contentType.isEmpty();
    }

    /**
     * Whether a {@code since} filter was given.
     *
     * @return true when {@code since} is set
     */
    public boolean hasSince() {
        return since != null;
    }
}
