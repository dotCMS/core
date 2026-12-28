package com.dotcms.observability.audit;

/** Whether the audit stream's counts can be shown, and if not, why (FR-037). */
public enum AuditAvailability {
    /** The stream is switched on and reported its counts. */
    AVAILABLE,
    /** The stream is switched off on this node; its counts are passed on as reported. */
    SWITCHED_OFF,
    /** Nothing implements {@link AuditStreamCountsSource}: the audit stream is not part of this release. */
    NOT_IN_THIS_VERSION,
    /** The counts source could not be found or failed to answer. */
    NOT_REPORTED
}
