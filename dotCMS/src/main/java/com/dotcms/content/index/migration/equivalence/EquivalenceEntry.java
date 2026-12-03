package com.dotcms.content.index.migration.equivalence;

import java.util.List;

/**
 * One public member of an old search-result type and how it maps onto the neutral types. The set of
 * entries is the single rule source shared by every ES→OpenSearch migration audit (FR-009): closing
 * a gap in the neutral types only changes the entry's outcome.
 *
 * @param oldType       fully qualified name of the old type that declares the member
 * @param member        the Java member name, e.g. {@code getTook} or the field {@code value}
 * @param velocityForms every form in which Velocity can write it, e.g. {@code took} and
 *                      {@code getTook()}
 * @param outcome       the replacement, or why there is none
 * @param trackedIn     the issue tracking a missing equivalent, e.g. {@code #38766}; {@code null}
 *                      when nothing is pending
 */
public record EquivalenceEntry(
        String oldType,
        String member,
        List<String> velocityForms,
        Outcome outcome,
        String trackedIn) {
}
