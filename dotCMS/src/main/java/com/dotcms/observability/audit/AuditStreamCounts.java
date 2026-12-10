package com.dotcms.observability.audit;

import java.time.Instant;

/**
 * The audit stream's counts as its {@link AuditStreamCountsSource} reports them.
 *
 * @param enabled whether the audit stream is switched on
 * @param written events written since the node started
 * @param dropped events dropped since the node started, for example because the queue was full
 * @param failed  events that could not be written since the node started
 * @param since   when counting started, normally the node's start
 */
public record AuditStreamCounts(boolean enabled, long written, long dropped, long failed, Instant since) {
}
