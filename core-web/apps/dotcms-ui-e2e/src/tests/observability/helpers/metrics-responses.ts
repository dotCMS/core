/**
 * Metrics answers in the shape of `contracts/observability-api.md`, for mocking
 * `GET /api/v1/observability/metrics` in the observability specs.
 */

const NODE = { serverId: 'a1b2c3d4', name: 'dotcms-node-1' };

function figure(key: string, overrides: Record<string, unknown> = {}) {
    return {
        key,
        headline: false,
        state: 'OK',
        value: 1,
        text: null,
        unit: 'COUNT',
        period: 'CURRENT',
        intervalSeconds: null,
        asOf: null,
        ...overrides
    };
}

function missing(key: string, state: string, overrides: Record<string, unknown> = {}) {
    return figure(key, { state, value: null, ...overrides });
}

const AS_OF_CHECK = () => ({
    period: 'AS_OF_CHECK',
    unit: 'STATE',
    value: null,
    asOf: new Date(Date.now() - 20_000).toISOString()
});

/** Every figure, with at least one of each state and period. */
export function metricsResponse() {
    return {
        node: NODE,
        generatedAt: new Date().toISOString(),
        collection: 'ENABLED',
        configurationManaged: false,
        metrics: [
            figure('db.connections.active', { headline: true, value: 12 }),
            figure('db.connections.max', { value: 60 }),
            figure('db.connections.waiting', { value: 0 }),
            figure('http.requests.perMinute', {
                headline: true,
                value: 604.2,
                unit: 'PER_MINUTE',
                period: 'LAST_INTERVAL',
                intervalSeconds: 62
            }),
            missing('http.errors.serverShare', 'NO_TRAFFIC', {
                headline: true,
                unit: 'PERCENT',
                period: 'LAST_INTERVAL'
            }),
            missing('http.errors.clientShare', 'NOT_ENOUGH_DATA', {
                unit: 'PERCENT',
                period: 'LAST_INTERVAL'
            }),
            figure('http.requests.inProgress', { value: 3 }),
            figure('http.responseTime.averageMs', {
                headline: true,
                value: 84.6,
                unit: 'MILLISECONDS',
                period: 'LAST_INTERVAL',
                intervalSeconds: 62
            }),
            missing('sessions.active', 'NOT_REPORTED'),
            figure('memory.heap.usedBytes', { headline: true, value: 536_870_912, unit: 'BYTES' }),
            figure('memory.heap.availableBytes', { value: 1_610_612_736, unit: 'BYTES' }),
            figure('gc.timePercent', {
                value: 0.4,
                unit: 'PERCENT',
                period: 'LAST_INTERVAL',
                intervalSeconds: 62
            }),
            figure('search.reachable', { ...AS_OF_CHECK(), text: 'REACHABLE' }),
            figure('search.clusterState', { ...AS_OF_CHECK(), headline: true, text: 'GREEN' }),
            figure('cache.hitRatePercent', {
                value: 97.5,
                unit: 'PERCENT',
                period: 'LAST_INTERVAL',
                intervalSeconds: 62
            }),
            missing('cache.invalidations.dropped', 'NOT_APPLICABLE', { period: 'SINCE_START' }),
            missing('cache.invalidations.failed', 'NOT_APPLICABLE', { period: 'SINCE_START' })
        ]
    };
}

/** Collection switched off: only the figures that come from health checks. */
export function switchedOffMetricsResponse(configurationManaged = false) {
    const all = metricsResponse();
    const fromChecks = [
        'search.reachable',
        'search.clusterState',
        'cache.invalidations.dropped',
        'cache.invalidations.failed'
    ];

    return {
        ...all,
        collection: 'SWITCHED_OFF',
        configurationManaged,
        metrics: all.metrics.filter((metric) => fromChecks.includes(metric.key))
    };
}

/** A node that lists no figures. */
export function emptyMetricsResponse() {
    return { ...metricsResponse(), metrics: [] };
}
