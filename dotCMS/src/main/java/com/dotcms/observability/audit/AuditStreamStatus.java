package com.dotcms.observability.audit;

import java.time.Instant;

/**
 * The audit stream's status as the Observability portlet shows it. The counts and start time are null, never 0, when
 * the availability is {@link AuditAvailability#NOT_IN_THIS_VERSION} or {@link AuditAvailability#NOT_REPORTED}.
 *
 * @param availability whether the counts can be shown
 * @param written      events written since the node started, or null
 * @param dropped      events dropped since the node started, or null
 * @param failed       events that could not be written since the node started, or null
 * @param since        when counting started, or null
 */
public record AuditStreamStatus(AuditAvailability availability, Long written, Long dropped, Long failed,
        Instant since) {

    /**
     * A status without counts.
     *
     * @param availability why there are no counts
     * @return the status
     */
    static AuditStreamStatus withoutCounts(final AuditAvailability availability) {
        return new AuditStreamStatus(availability, null, null, null, null);
    }
}
