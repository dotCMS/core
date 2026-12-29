/**
 * Health answers in the shape of `contracts/observability-api.md`, for mocking
 * `GET /api/v1/observability/health` in the observability specs.
 */

const NODE = { serverId: 'a1b2c3d4', name: 'dotcms-node-1' };

function check(name: string, overrides: Record<string, unknown> = {}) {
    return {
        name,
        status: 'UP',
        hasRun: true,
        message: `${name} is healthy`,
        error: null,
        lastChecked: new Date(Date.now() - 20_000).toISOString(),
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

const UP_NAMES = [
    'application',
    'cache',
    'cache-transport',
    'cdi-initialization',
    'database',
    'gc',
    'reindex-mapping',
    'servlet-container',
    'shutdown',
    'system',
    'velocity'
];

const SWITCHED_OFF = check('threads', {
    status: 'SWITCHED_OFF',
    hasRun: false,
    message: null,
    lastChecked: null,
    durationMs: null,
    liveness: true,
    readiness: false,
    toleranceSeconds: 120
});

export function healthyResponse() {
    return {
        node: NODE,
        generatedAt: new Date().toISOString(),
        overall: { status: 'UP', switchedOnCount: 12, attentionCount: 0, switchedOffCount: 1 },
        checks: [check('elasticsearch'), ...UP_NAMES.map((name) => check(name)), SWITCHED_OFF]
    };
}

export function degradedResponse() {
    return {
        node: NODE,
        generatedAt: new Date().toISOString(),
        overall: {
            status: 'DEGRADED',
            switchedOnCount: 12,
            attentionCount: 1,
            switchedOffCount: 1
        },
        checks: [
            check('elasticsearch', {
                status: 'DEGRADED',
                message: 'Search cluster did not answer within 750 ms',
                error: 'connect timed out',
                durationMs: 752,
                failuresReportedAsDegraded: true
            }),
            ...UP_NAMES.map((name) => check(name)),
            SWITCHED_OFF
        ]
    };
}

export function emptyResponse() {
    return {
        node: NODE,
        generatedAt: new Date().toISOString(),
        overall: { status: 'UNKNOWN', switchedOnCount: 0, attentionCount: 0, switchedOffCount: 0 },
        checks: []
    };
}
