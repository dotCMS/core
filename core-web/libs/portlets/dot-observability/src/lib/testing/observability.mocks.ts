import type {
    ObservabilityAuditStream,
    ObservabilityChangeRecordEntry,
    ObservabilityConfirmation,
    ObservabilityHealth,
    ObservabilityHealthCheck,
    ObservabilityLoggerState,
    ObservabilityLoggingChange,
    ObservabilityLogProfile,
    ObservabilityMetric,
    ObservabilityMetrics,
    ObservabilityNode,
    ObservabilityNodeConfirmation,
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

export function createMetric(overrides: Partial<ObservabilityMetric> = {}): ObservabilityMetric {
    return {
        key: 'db.connections.active',
        headline: true,
        state: 'OK',
        value: 12,
        text: null,
        unit: 'COUNT',
        period: 'CURRENT',
        intervalSeconds: null,
        asOf: null,
        ...overrides
    };
}

/** A figure with no value, for the given reason: `value` and `text` are null, never 0. */
export function createMissingMetric(
    state: Exclude<ObservabilityMetric['state'], 'OK'>,
    overrides: Partial<ObservabilityMetric> = {}
): ObservabilityMetric {
    return createMetric({ state, value: null, text: null, intervalSeconds: null, ...overrides });
}

/** The figures from the contract example: two headline values, one not enough data, a state, a count. */
export function createMetricList(): ObservabilityMetric[] {
    return [
        createMetric({ key: 'db.connections.active', headline: true, value: 12 }),
        createMetric({
            key: 'http.requests.perMinute',
            headline: true,
            value: 604.2,
            unit: 'PER_MINUTE',
            period: 'LAST_INTERVAL',
            intervalSeconds: 62
        }),
        createMissingMetric('NOT_ENOUGH_DATA', {
            key: 'http.errors.serverShare',
            headline: true,
            unit: 'PERCENT',
            period: 'LAST_INTERVAL'
        }),
        createMetric({
            key: 'search.clusterState',
            headline: true,
            value: null,
            text: 'GREEN',
            unit: 'STATE',
            period: 'AS_OF_CHECK',
            asOf: '2026-12-09T13:59:41Z'
        }),
        createMissingMetric('NOT_APPLICABLE', {
            key: 'cache.invalidations.dropped',
            headline: false,
            unit: 'COUNT',
            period: 'SINCE_START'
        })
    ];
}

export function createMetrics(overrides: Partial<ObservabilityMetrics> = {}): ObservabilityMetrics {
    return {
        node: createNode(),
        generatedAt: '2026-12-09T14:00:00Z',
        collection: 'ENABLED',
        configurationManaged: false,
        metrics: createMetricList(),
        ...overrides
    };
}

/** Collection switched off: only the figures that come from health checks are listed. */
export function createSwitchedOffMetrics(
    overrides: Partial<ObservabilityMetrics> = {}
): ObservabilityMetrics {
    return createMetrics({
        collection: 'SWITCHED_OFF',
        metrics: [
            createMetric({
                key: 'search.reachable',
                headline: false,
                value: null,
                text: 'REACHABLE',
                unit: 'STATE',
                period: 'AS_OF_CHECK',
                asOf: '2026-12-09T13:59:41Z'
            }),
            createMetric({
                key: 'search.clusterState',
                headline: true,
                value: null,
                text: 'GREEN',
                unit: 'STATE',
                period: 'AS_OF_CHECK',
                asOf: '2026-12-09T13:59:41Z'
            }),
            createMissingMetric('NOT_APPLICABLE', {
                key: 'cache.invalidations.dropped',
                headline: false,
                period: 'SINCE_START'
            }),
            createMissingMetric('NOT_APPLICABLE', {
                key: 'cache.invalidations.failed',
                headline: false,
                period: 'SINCE_START'
            })
        ],
        ...overrides
    });
}

/** The `sign-in` profile from the logging contract example. */
export function createLogProfile(
    overrides: Partial<ObservabilityLogProfile> = {}
): ObservabilityLogProfile {
    return {
        id: 'sign-in',
        nameKey: 'observability.profile.sign-in.name',
        descriptionKey: 'observability.profile.sign-in.description',
        name: 'Sign-in and authentication',
        description: 'Signing in, single sign-on, API tokens, account lockout and WebDAV sign-in.',
        volume: 'MODERATE',
        loggerCount: 3,
        packages: ['com.dotcms.auth', 'com.dotcms.cms.login'],
        classes: ['com.dotcms.rest.WebResource'],
        activeChangeId: null,
        ...overrides
    };
}

/** The high-volume `indexing` profile. */
export function createIndexingProfile(
    overrides: Partial<ObservabilityLogProfile> = {}
): ObservabilityLogProfile {
    return createLogProfile({
        id: 'indexing',
        nameKey: 'observability.profile.indexing.name',
        descriptionKey: 'observability.profile.indexing.description',
        name: 'Indexing and reindexing',
        description: 'Adding content to the search index and full reindexes.',
        volume: 'HIGH',
        loggerCount: 2,
        packages: ['com.dotcms.content.elasticsearch.business'],
        classes: ['com.dotcms.content.index.IndexAPIImpl'],
        ...overrides
    });
}

export function createNodeConfirmation(
    overrides: Partial<ObservabilityNodeConfirmation> = {}
): ObservabilityNodeConfirmation {
    return {
        serverId: 'a1b2c3d4',
        name: 'dotcms-node-1',
        self: true,
        state: 'CONFIRMED',
        confirmedAt: '2026-12-09T14:00:00.412Z',
        message: null,
        ...overrides
    };
}

/** Two nodes, both confirmed, as in the contract example. */
export function createConfirmation(
    overrides: Partial<ObservabilityConfirmation> = {}
): ObservabilityConfirmation {
    return {
        changeId: 'c-7f3e',
        version: 42,
        requested: 2,
        confirmed: 2,
        complete: true,
        waitedMillis: 5310,
        nodes: [
            createNodeConfirmation(),
            createNodeConfirmation({
                serverId: 'e5f6a7b8',
                name: 'dotcms-node-2',
                self: false,
                confirmedAt: '2026-12-09T14:00:05.301Z'
            })
        ],
        ...overrides
    };
}

/** The `sign-in` profile turned on for 30 minutes by `dotcms.org.1`, from the contract example. */
export function createLoggingChange(
    overrides: Partial<ObservabilityLoggingChange> = {}
): ObservabilityLoggingChange {
    return {
        changeId: 'c-7f3e',
        type: 'PROFILE',
        profileId: 'sign-in',
        names: ['com.dotcms.auth', 'com.dotcms.cms.login', 'com.dotcms.rest.WebResource'],
        level: 'DEBUG',
        state: 'ACTIVE',
        origin: 'PORTLET',
        createdBy: { userId: 'dotcms.org.1', name: 'Admin User' },
        createdAt: '2026-12-09T14:00:00Z',
        endsAt: '2026-12-09T14:30:00Z',
        latestAllowedEndsAt: '2026-12-09T18:00:00Z',
        endedBy: null,
        endedAt: null,
        confirmation: null,
        ...overrides
    };
}

/** A package set to DEBUG for 15 minutes by `dotcms.org.1`, from the logging contract example. */
export function createLevelChange(
    overrides: Partial<ObservabilityLoggingChange> = {}
): ObservabilityLoggingChange {
    return createLoggingChange({
        changeId: 'c-lvl1',
        type: 'LEVEL',
        profileId: null,
        names: ['com.dotcms.content'],
        level: 'DEBUG',
        createdAt: '2026-12-09T14:00:00Z',
        endsAt: '2026-12-09T14:15:00Z',
        latestAllowedEndsAt: '2026-12-09T18:00:00Z',
        ...overrides
    });
}

/** A logger with its own level from the logging configuration. */
export function createLoggerState(
    overrides: Partial<ObservabilityLoggerState> = {}
): ObservabilityLoggerState {
    return {
        name: 'com.dotcms.rendering',
        level: 'INFO',
        ownLevel: 'INFO',
        source: 'CONFIGURATION',
        profileId: null,
        changeId: null,
        inheritedFrom: null,
        protected: false,
        ...overrides
    };
}

/** The EXTENDED entry from the logging contract example. */
export function createChangeRecordEntry(
    overrides: Partial<ObservabilityChangeRecordEntry> = {}
): ObservabilityChangeRecordEntry {
    return {
        id: 91,
        changeId: 'c-7f3e',
        action: 'EXTENDED',
        type: 'PROFILE',
        profileId: 'sign-in',
        names: ['com.dotcms.auth', 'com.dotcms.cms.login', 'com.dotcms.rest.WebResource'],
        level: 'DEBUG',
        origin: 'PORTLET',
        by: { userId: 'dotcms.org.2', name: 'Second Admin' },
        at: '2026-12-09T14:20:00Z',
        endsAt: '2026-12-09T15:30:00Z',
        previousEndsAt: '2026-12-09T14:30:00Z',
        ...overrides
    };
}
