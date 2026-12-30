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

/** A running node the administrator can choose to look at (`GET /nodes`). */
export interface ObservabilityNodeOption extends ObservabilityNode {
    /** True for the node that answered the request. */
    self: boolean;
}

/** How a node answered an every-node request. */
export type ObservabilityNodeAnswer = 'ANSWERED' | 'NOT_ANSWERING' | 'FAILED';

/** Why the chosen node's data could not be shown: it did not answer in time, or it failed. */
export type ObservabilityNodeProblem = Exclude<ObservabilityNodeAnswer, 'ANSWERED'>;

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

/** How many log lines a profile tends to write, which decides the warning before turning it on. */
export const OBSERVABILITY_LOG_PROFILE_VOLUMES = ['LOW', 'MODERATE', 'HIGH'] as const;

export type ObservabilityLogProfileVolume = (typeof OBSERVABILITY_LOG_PROFILE_VOLUMES)[number];

export interface ObservabilityLogProfile {
    id: string;
    nameKey: string;
    descriptionKey: string;
    name: string;
    description: string;
    volume: ObservabilityLogProfileVolume;
    loggerCount: number;
    packages: string[];
    classes: string[];
    /** The id of the profile's active change, if it is on. */
    activeChangeId: string | null;
}

export interface ObservabilityUserRef {
    userId: string;
    name: string | null;
}

export type ObservabilityNodeConfirmationState =
    | 'CONFIRMED'
    | 'NOT_CONFIRMED'
    | 'FAILED'
    | 'HEARTBEAT_STALE'
    /** Started after a change that lasts until restart was made; the change ended there by design. */
    | 'RESTARTED';

export interface ObservabilityNodeConfirmation {
    serverId: string;
    name: string;
    self: boolean;
    state: ObservabilityNodeConfirmationState;
    confirmedAt: string | null;
    message: string | null;
}

export interface ObservabilityConfirmation {
    changeId: string;
    version: number;
    /** The nodes expected to confirm; nodes with a stale heartbeat or restarted since the change are not counted. */
    requested: number;
    confirmed: number;
    complete: boolean;
    waitedMillis: number;
    nodes: ObservabilityNodeConfirmation[];
}

export interface ObservabilityLoggingChange {
    changeId: string;
    type: 'PROFILE' | 'LEVEL';
    profileId: string | null;
    names: string[];
    level: string;
    state: 'ACTIVE' | 'ENDED_BY_TIME' | 'TURNED_OFF' | 'ENDED_BY_RESTART';
    origin: 'PORTLET' | 'API' | 'SYSTEM';
    createdBy: ObservabilityUserRef | null;
    createdAt: string;
    /** Null for a change that lasts until restart. */
    endsAt: string | null;
    latestAllowedEndsAt: string | null;
    endedBy: ObservabilityUserRef | null;
    endedAt: string | null;
    /** Only in the answer to a write or to a read of one change. */
    confirmation: ObservabilityConfirmation | null;
}

/** What a level change answers: the change, and the notes the server sent with it for the person. */
export interface ObservabilityLevelChangeResult {
    change: ObservabilityLoggingChange;
    messages: string[];
}

/** The active changes, with the server time the answer was built (null when it has none). */
export interface ObservabilityActiveChanges {
    changes: ObservabilityLoggingChange[];
    generatedAt: string | null;
}

/** Every error code the logging endpoints answer with; each has `observability.error.<CODE>`. */
export const OBSERVABILITY_LOGGING_ERROR_CODES = [
    'DURATION_OUT_OF_RANGE',
    'DURATION_NOT_ALLOWED',
    'INVALID_LEVEL',
    'INVALID_LOGGER_NAME',
    'PROTECTED_LOGGER',
    'INVALID_CHANGE_TYPE',
    'END_TIME_BEYOND_MAXIMUM',
    'NOT_EXTENDABLE',
    'INVALID_PAGING',
    'INVALID_RANGE',
    'UNKNOWN_PROFILE',
    'CHANGE_NOT_FOUND',
    'PROFILE_ALREADY_ACTIVE',
    'CHANGE_NOT_ACTIVE'
] as const;

export type ObservabilityLoggingErrorCode = (typeof OBSERVABILITY_LOGGING_ERROR_CODES)[number];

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
    { id: 'logging', labelKey: 'observability.section.logging' },
    { id: 'logs', labelKey: 'observability.section.logs' },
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

/** Where a logger's level comes from, as the logger search reports it (FR-028). */
export const OBSERVABILITY_LOGGER_SOURCES = [
    'CONFIGURATION',
    'PROFILE',
    'PERSON',
    'INHERITED'
] as const;

export type ObservabilityLoggerSource = (typeof OBSERVABILITY_LOGGER_SOURCES)[number];

/** The levels a logger can be set to, least detailed first. */
export const OBSERVABILITY_LOGGER_LEVELS = [
    'OFF',
    'FATAL',
    'ERROR',
    'WARN',
    'INFO',
    'DEBUG',
    'TRACE',
    'ALL'
] as const;

export type ObservabilityLoggerLevel = (typeof OBSERVABILITY_LOGGER_LEVELS)[number];

/** The name the logger-level API uses for the root logger. */
export const OBSERVABILITY_ROOT_LOGGER = 'ROOT';

/** One logger from `GET /logging/loggers`. */
export interface ObservabilityLoggerState {
    name: string;
    level: string;
    /** Null when the level is inherited. */
    ownLevel: string | null;
    source: ObservabilityLoggerSource;
    /** The profile that holds the logger, when the source is PROFILE. */
    profileId: string | null;
    changeId: string | null;
    /** The logger the level is inherited from, when the source is INHERITED. */
    inheritedFrom: string | null;
    /** True for the loggers of the security, admin and activity lines, which cannot be changed. */
    protected: boolean;
}

/** Every action the record of changes holds. */
export const OBSERVABILITY_CHANGE_RECORD_ACTIONS = [
    'TURNED_ON',
    'EXTENDED',
    'TURNED_OFF',
    'ENDED_BY_TIME',
    'LEVEL_SET',
    'LEVEL_REVERTED'
] as const;

export type ObservabilityChangeRecordAction = (typeof OBSERVABILITY_CHANGE_RECORD_ACTIONS)[number];

/** One entry of `GET /logging/history`. */
export interface ObservabilityChangeRecordEntry {
    id: number;
    changeId: string;
    action: ObservabilityChangeRecordAction;
    type: 'PROFILE' | 'LEVEL';
    profileId: string | null;
    names: string[];
    level: string;
    origin: 'PORTLET' | 'API' | 'SYSTEM';
    /** Null when a profile ended by itself. */
    by: ObservabilityUserRef | null;
    at: string;
    /** Null for a change that lasts until restart, and for entries that end a change. */
    endsAt: string | null;
    /** The end time before an extension; only on EXTENDED. */
    previousEndsAt: string | null;
}

/** One page of a paged list, with the total across every page. */
export interface ObservabilityPage<T> {
    items: T[];
    totalEntries: number;
}

/** True when audit events were dropped or could not be written, which needs attention. */
export function auditNeedsAttention(audit: ObservabilityAuditStream): boolean {
    return (audit.dropped ?? 0) > 0 || (audit.failed ?? 0) > 0;
}
