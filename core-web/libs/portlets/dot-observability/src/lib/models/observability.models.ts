/**
 * Types for `/api/v1/observability/*`, matching the backend views. Times are ISO-8601 strings;
 * values a check does not have yet are null.
 */

/** Every status a check can have, most serious first: the order the server sorts by. */
export const OBSERVABILITY_CHECK_STATUSES = [
    'DOWN',
    'DEGRADED',
    'UNKNOWN',
    'UP',
    'SWITCHED_OFF'
] as const;

export type ObservabilityCheckStatus = (typeof OBSERVABILITY_CHECK_STATUSES)[number];

export interface ObservabilityNode {
    serverId: string;
    name: string;
}

export interface ObservabilityHealthCheck {
    name: string;
    status: ObservabilityCheckStatus;
    hasRun: boolean;
    message: string | null;
    error: string | null;
    lastChecked: string | null;
    durationMs: number | null;
    liveness: boolean;
    readiness: boolean;
    failuresReportedAsDegraded: boolean;
    toleranceEnabled: boolean;
    toleranceSeconds: number;
    maxConsecutiveFailures: number;
}

export interface ObservabilityOverallHealth {
    status: ObservabilityCheckStatus;
    switchedOnCount: number;
    attentionCount: number;
    switchedOffCount: number;
}

export interface ObservabilityRerun {
    requestedAt: string;
    completed: boolean;
}

export interface ObservabilityHealth {
    node: ObservabilityNode;
    generatedAt: string;
    overall: ObservabilityOverallHealth;
    checks: ObservabilityHealthCheck[];
    /** Only in the answer to a re-run. */
    rerun?: ObservabilityRerun;
}

/** Whether the audit stream's counts can be shown, and if not, why (FR-037). */
export type ObservabilityAuditAvailability =
    | 'AVAILABLE'
    | 'SWITCHED_OFF'
    | 'NOT_IN_THIS_VERSION'
    | 'NOT_REPORTED';

/**
 * The audit stream's counts since the node started. They are null when the stream is not in this
 * version or did not report them.
 */
export interface ObservabilityAuditStream {
    node: ObservabilityNode;
    generatedAt: string;
    availability: ObservabilityAuditAvailability;
    written: number | null;
    dropped: number | null;
    failed: number | null;
    since: string | null;
}

/** Why a figure has a value or not; a figure without one is never shown as 0. */
export type ObservabilityMetricState =
    | 'OK'
    | 'NOT_REPORTED'
    | 'NOT_ENOUGH_DATA'
    | 'NO_TRAFFIC'
    | 'NOT_APPLICABLE';

export type ObservabilityMetricUnit =
    | 'COUNT'
    | 'PER_MINUTE'
    | 'PERCENT'
    | 'MILLISECONDS'
    | 'BYTES'
    | 'STATE';

/** What a figure covers: now, the last sampling interval, since the node started, or a check. */
export type ObservabilityMetricPeriod = 'CURRENT' | 'LAST_INTERVAL' | 'SINCE_START' | 'AS_OF_CHECK';

export interface ObservabilityMetric {
    key: string;
    /** True for the figures the Overview shows. */
    headline: boolean;
    state: ObservabilityMetricState;
    /** The number, or null when the state is not OK or the unit is STATE. */
    value: number | null;
    /** The named state (for example GREEN) for the STATE unit, otherwise null. */
    text: string | null;
    unit: ObservabilityMetricUnit;
    period: ObservabilityMetricPeriod;
    /** The real length of the interval, for LAST_INTERVAL only. */
    intervalSeconds: number | null;
    /** When the check ran, for AS_OF_CHECK only. */
    asOf: string | null;
}

export interface ObservabilityMetrics {
    node: ObservabilityNode;
    generatedAt: string;
    /** SWITCHED_OFF lists only the figures that come from health checks. */
    collection: 'ENABLED' | 'SWITCHED_OFF';
    /** True where dotCMS manages the node's configuration, so the user cannot switch it on. */
    configurationManaged: boolean;
    metrics: ObservabilityMetric[];
}

export type ObservabilitySectionId =
    | 'overview'
    | 'health'
    | 'metrics'
    | 'logging'
    | 'logs'
    | 'audit';

export interface ObservabilitySection {
    id: ObservabilitySectionId;
    labelKey: string;
}

/**
 * The sections built so far, in the fixed order of the portlet (Overview, Health, Metrics,
 * Logging, Log viewer, Audit stream). A section is added here together with its route.
 */
export const OBSERVABILITY_SECTIONS: readonly ObservabilitySection[] = [
    { id: 'overview', labelKey: 'observability.section.overview' },
    { id: 'health', labelKey: 'observability.section.health' },
    { id: 'metrics', labelKey: 'observability.section.metrics' },
    { id: 'audit', labelKey: 'observability.section.audit' }
];

/** True for a switched-on check that is not Up. */
export function needsAttention(check: ObservabilityHealthCheck): boolean {
    return check.status !== 'UP' && check.status !== 'SWITCHED_OFF';
}

/**
 * The readable name of a check from `observability.health.check.<name>`; the technical name
 * when there is none, as for a check a plugin adds.
 */
export function checkLabel(translate: (key: string) => string, name: string): string {
    const key = `observability.health.check.${name}`;
    const label = translate(key);

    return label && label !== key ? label : name;
}

/** True when audit events were dropped or could not be written, which needs attention. */
export function auditNeedsAttention(audit: ObservabilityAuditStream): boolean {
    return (audit.dropped ?? 0) > 0 || (audit.failed ?? 0) > 0;
}
