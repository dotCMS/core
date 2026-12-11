package com.dotcms.content.index.migration.vtl;

import java.util.List;

/**
 * The result of one VTL audit (issue #37520): every finding, with totals the operator reads first.
 * It contains locations only, never code.
 *
 * @param generatedAt       when the audit ran, as an ISO-8601 instant
 * @param totals            counts by classification and state
 * @param noEquivalentUsage for every old member with no neutral equivalent, how many findings use it,
 *                          so the gaps can be closed in order of real use (FR-007a)
 * @param findings          every finding, after the request's filters
 */
public record AuditReport(
        String generatedAt,
        Totals totals,
        List<NoEquivalentUsage> noEquivalentUsage,
        List<Finding> findings) {

    /**
     * @param findings                 all findings in the report
     * @param autoRewritable           findings the tool can rewrite
     * @param manual                   findings a person must rewrite
     * @param informational            findings reported for completeness only
     * @param convertedPublishPending  findings converted in the draft but still in the published version
     * @param lockedObjects            distinct objects that are locked and would be skipped by a rewrite
     * @param unresolvableIncludes     includes whose path is computed at render time; counted here and
     *                                 in no other classification
     */
    public record Totals(
            int findings,
            int autoRewritable,
            int manual,
            int informational,
            int convertedPublishPending,
            int lockedObjects,
            int unresolvableIncludes) {
    }

    /**
     * @param type      the simple name of the old type that declares the member
     * @param member    the member as Velocity writes it, e.g. {@code maxScore}
     * @param findings  how many findings use it
     * @param trackedIn the issue tracking its neutral equivalent, if any
     */
    public record NoEquivalentUsage(String type, String member, int findings, String trackedIn) {
    }
}
