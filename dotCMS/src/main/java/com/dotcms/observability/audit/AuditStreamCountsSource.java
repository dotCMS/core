package com.dotcms.observability.audit;

/**
 * Where the Observability portlet's Audit stream section gets the audit stream's counts (FR-037). Until a bean
 * exists the section says the audit stream is not available in this version. Exactly one bean may implement it, so
 * the portlet ships no default.
 * <p>
 * The implementing bean must be {@code @ApplicationScoped}: the portlet looks it up on every read, and a
 * {@code @Dependent} bean would be created each time and never destroyed.
 */
public interface AuditStreamCountsSource {

    /**
     * Returns the audit stream's counts since the node started and whether the stream is switched on. It is called on
     * request threads, about every 30 seconds for each open portlet tab, so it must return at once from counters held
     * in memory and must not block or do I/O. Implementations should not throw, also when the stream is off; a
     * failure is shown as "not reported".
     *
     * @return the counts; {@code since} is never null and no count is negative
     */
    AuditStreamCounts counts();
}
