package com.dotcms.observability.audit;

/**
 * Where the Observability portlet's Audit stream section gets the audit stream's counts (FR-037). The audit events
 * feature implements it as an {@code @ApplicationScoped} CDI bean; until a bean exists the section says the audit
 * stream is not available in this version. Exactly one bean may implement it, so the portlet ships no default.
 */
public interface AuditStreamCountsSource {

    /**
     * Returns the audit stream's counts since the node started and whether the stream is switched on. Implementations
     * should not throw, also when the stream is off; a failure is shown as "not reported".
     *
     * @return the counts
     */
    AuditStreamCounts counts();
}
