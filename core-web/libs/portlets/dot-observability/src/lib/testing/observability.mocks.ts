import type {
    ObservabilityAuditStream,
    ObservabilityHealth,
    ObservabilityHealthCheck,
    ObservabilityNode,
    ObservabilityOverallHealth
} from '../models/observability.models';

/**
 * Test factories for the observability portlet. Defaults are copied from the examples in
 * `specs/38932-observability-portlet/contracts/observability-api.md`; each factory takes
 * overrides so a test states only what it is about. Later phases add their factories here.
 */

export const MOCK_GENERATED_AT = '2026-12-09T14:00:00.120Z';

export function createNode(overrides: Partial<ObservabilityNode> = {}): ObservabilityNode {
    return { serverId: 'a1b2c3d4', name: 'dotcms-node-1', ...overrides };
}

export function createHealthCheck(
    overrides: Partial<ObservabilityHealthCheck> = {}
): ObservabilityHealthCheck {
    return {
        name: 'database',
        status: 'UP',
        hasRun: true,
        message: 'Database connection is healthy',
        error: null,
        lastChecked: '2026-12-09T13:59:41Z',
        durationMs: 12,
        liveness: false,
        readiness: true,
        failuresReportedAsDegraded: false,
        toleranceEnabled: true,
        toleranceSeconds: 30,
        maxConsecutiveFailures: 3,
        ...overrides
    };
}

/** The degraded search check from the contract example. */
export function createDegradedSearchCheck(
    overrides: Partial<ObservabilityHealthCheck> = {}
): ObservabilityHealthCheck {
    return createHealthCheck({
        name: 'elasticsearch',
        status: 'DEGRADED',
        message: 'Search cluster did not answer within 750 ms',
        error: 'connect timed out',
        lastChecked: '2026-12-09T13:59:41Z',
        durationMs: 752,
        liveness: false,
        readiness: true,
        failuresReportedAsDegraded: true,
        toleranceEnabled: true,
        toleranceSeconds: 30,
        maxConsecutiveFailures: 3,
        ...overrides
    });
}

/** The switched-off `threads` check from the contract example. */
export function createSwitchedOffCheck(
    overrides: Partial<ObservabilityHealthCheck> = {}
): ObservabilityHealthCheck {
    return createHealthCheck({
        name: 'threads',
        status: 'SWITCHED_OFF',
        hasRun: false,
        message: null,
        error: null,
        lastChecked: null,
        durationMs: null,
        liveness: true,
        readiness: false,
        failuresReportedAsDegraded: false,
        toleranceEnabled: true,
        toleranceSeconds: 120,
        maxConsecutiveFailures: 3,
        ...overrides
    });
}

export function createOverallHealth(
    overrides: Partial<ObservabilityOverallHealth> = {}
): ObservabilityOverallHealth {
    return {
        status: 'UP',
        switchedOnCount: 12,
        attentionCount: 0,
        switchedOffCount: 1,
        ...overrides
    };
}

export function createHealth(overrides: Partial<ObservabilityHealth> = {}): ObservabilityHealth {
    return {
        node: createNode(),
        generatedAt: MOCK_GENERATED_AT,
        overall: createOverallHealth(),
        checks: [
            createHealthCheck({ name: 'database' }),
            createHealthCheck({ name: 'cache' }),
            createSwitchedOffCheck()
        ],
        ...overrides
    };
}

/** The degraded answer from the contract example: one search check needs attention. */
export function createDegradedHealth(
    overrides: Partial<ObservabilityHealth> = {}
): ObservabilityHealth {
    return createHealth({
        overall: createOverallHealth({
            status: 'DEGRADED',
            switchedOnCount: 12,
            attentionCount: 1,
            switchedOffCount: 1
        }),
        checks: [
            createDegradedSearchCheck(),
            createHealthCheck({ name: 'database' }),
            createSwitchedOffCheck()
        ],
        ...overrides
    });
}

/** The audit counts before the audit stream ships, from the contract example. */
export function createAudit(
    overrides: Partial<ObservabilityAuditStream> = {}
): ObservabilityAuditStream {
    return {
        node: createNode(),
        generatedAt: '2026-12-09T14:00:00Z',
        availability: 'NOT_IN_THIS_VERSION',
        written: null,
        dropped: null,
        failed: null,
        since: null,
        ...overrides
    };
}

/** The available audit counts from the contract example: three events failed to be written. */
export function createAvailableAudit(
    overrides: Partial<ObservabilityAuditStream> = {}
): ObservabilityAuditStream {
    return createAudit({
        availability: 'AVAILABLE',
        written: 18342,
        dropped: 0,
        failed: 3,
        since: '2026-12-09T08:00:00Z',
        ...overrides
    });
}
