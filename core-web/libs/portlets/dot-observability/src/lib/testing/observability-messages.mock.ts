import { MockDotMessageService } from '@dotcms/utils-testing';

/** English text for the keys the section specs assert on, in the shape of Language.properties. */
export const OBSERVABILITY_TEST_MESSAGES: Record<string, string> = {
    'observability.status.UP': 'Up',
    'observability.status.DEGRADED': 'Degraded',
    'observability.status.DOWN': 'Down',
    'observability.status.UNKNOWN': 'Unknown',
    'observability.status.SWITCHED_OFF': 'Switched off',
    'observability.refresh': 'Refresh',
    'observability.time.never': 'Never',
    'observability.node-line.node': 'Node {0}',
    'observability.node-line.updated': 'Updated',
    'observability.node-line.stale':
        'This data is out of date: the last refresh failed. Last updated',
    'observability.copy-name.copy': 'Copy {0}',
    'observability.overview.health.title': 'Health',
    'observability.overview.health.all-healthy': 'All {0} checks are healthy',
    'observability.overview.health.attention': '{0} of {1} checks need attention',
    'observability.overview.health.none-switched-on': 'Every check is switched off.',
    'observability.overview.health.loading': 'Loading health',
    'observability.overview.health.empty': 'This node has no health checks to show.',
    'observability.overview.health.error': 'Health could not be loaded.',
    'observability.health.rerun': 'Re-run checks',
    'observability.health.rerun.progress':
        'Re-running the checks. The results below are from before.',
    'observability.health.rerun.incomplete':
        'Some checks were still running when the wait ran out. The results shown are the latest each check has.',
    'observability.health.rerun.error':
        'The checks could not be re-run. The results shown are from before.',
    'observability.health.filter': 'Filter checks by name',
    'observability.health.attention-only': 'Needs attention only',
    'observability.health.loading': 'Loading health checks',
    'observability.health.empty': 'This node has no health checks to show.',
    'observability.health.no-match': 'No check matches the filter.',
    'observability.health.error': 'Health checks could not be loaded.',
    'observability.health.column.check': 'Check',
    'observability.health.column.status': 'Status',
    'observability.health.column.message': 'Message',
    'observability.health.column.error': 'Error',
    'observability.health.column.last-run': 'Last run',
    'observability.health.column.duration': 'Duration',
    'observability.health.column.probes': 'Probes',
    'observability.health.duration.ms': '{0} ms',
    'observability.health.readiness': 'Readiness',
    'observability.health.liveness': 'Liveness',
    'observability.health.reported-as-degraded': 'Failures are reported as Degraded, never Down.',
    'observability.health.tolerance':
        'A failure shows as Degraded at first and as Down after at most {0} seconds of failures or {1} failed runs in a row. Some checks go Down sooner.',
    'observability.health.tolerance.off': 'A failure shows as Down at once.',
    'observability.audit.not-in-this-version': 'The audit stream is not available in this version.',
    'observability.audit.switched-off': 'The audit stream is switched off on this node.',
    'observability.audit.not-reported': 'The audit stream did not report its counts.',
    'observability.audit.written': 'Written',
    'observability.audit.dropped': 'Dropped',
    'observability.audit.failed': 'Failed',
    'observability.audit.count-not-reported': 'Not reported',
    'observability.audit.since': 'Counting since',
    'observability.audit.attention':
        'Some audit events were dropped or could not be written, so your monitoring system may be missing them.',
    'observability.audit.empty': 'No audit events have been written since the node started.',
    'observability.audit.loading': 'Loading the audit stream',
    'observability.audit.error': 'The audit stream could not be loaded.',
    'observability.overview.audit.title': 'Audit stream',
    'observability.overview.audit.counts': '{0} written, {1} dropped, {2} failed',
    'observability.overview.audit.loading': 'Loading the audit stream',
    'observability.overview.audit.error': 'The audit stream could not be loaded.',
    'observability.health.check.elasticsearch': 'Search cluster',
    'observability.health.check.database': 'Database',
    'observability.health.check.cache': 'Cache',
    'observability.health.check.threads': 'Threads'
};

export function createObservabilityMessageService(): MockDotMessageService {
    return new MockDotMessageService(OBSERVABILITY_TEST_MESSAGES);
}
