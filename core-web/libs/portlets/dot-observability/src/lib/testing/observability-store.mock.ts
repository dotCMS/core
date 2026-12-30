import { vi } from 'vitest';

import { signal } from '@angular/core';

import { ComponentStatus } from '@dotcms/dotcms-models';

import type {
    ObservabilityAuditStream,
    ObservabilityChangeRecordEntry,
    ObservabilityHealth,
    ObservabilityLoggerState,
    ObservabilityLoggingChange,
    ObservabilityLogProfile,
    ObservabilityMetrics,
    ObservabilityNodeOption,
    ObservabilityNodeProblem
} from '../models/observability.models';

/**
 * A stand-in for `ObservabilityStore` in section specs: writable signals for the state the
 * sections read, and spies for the actions they call. Tests set the signals to the state
 * they are about.
 */
export function createObservabilityStoreMock() {
    return {
        nodes: signal<ObservabilityNodeOption[]>([]),
        selectedNode: signal<string | null>(null),
        healthNodeProblem: signal<ObservabilityNodeProblem | null>(null),
        metricsNodeProblem: signal<ObservabilityNodeProblem | null>(null),
        selectNode: vi.fn(),
        loadNodes: vi.fn(),
        health: signal<ObservabilityHealth | null>(null),
        healthStatus: signal<string>(ComponentStatus.LOADING),
        healthStale: signal(false),
        healthLastGoodAt: signal<number | null>(null),
        healthRerunning: signal(false),
        healthRerunIncomplete: signal(false),
        healthRerunFailed: signal(false),
        audit: signal<ObservabilityAuditStream | null>(null),
        auditStatus: signal<string>(ComponentStatus.LOADING),
        auditStale: signal(false),
        auditLastGoodAt: signal<number | null>(null),
        metrics: signal<ObservabilityMetrics | null>(null),
        metricsStatus: signal<string>(ComponentStatus.LOADING),
        metricsStale: signal(false),
        metricsLastGoodAt: signal<number | null>(null),
        activeSection: signal('overview'),
        currentUserId: signal<string | null>('dotcms.org.1'),
        loggingActive: signal<ObservabilityLoggingChange[]>([]),
        loggingActiveStatus: signal<string>(ComponentStatus.LOADING),
        loggingActiveStale: signal(false),
        loggingActiveUpdatedAt: signal<string | null>(null),
        loggingClockOffsetMs: signal(0),
        loggingProfiles: signal<ObservabilityLogProfile[]>([]),
        loggingProfilesStatus: signal<string>(ComponentStatus.LOADING),
        loggingSaving: signal(false),
        loggingLastChange: signal<ObservabilityLoggingChange | null>(null),
        loggingErrorKey: signal<string | null>(null),
        loggingNoticeErrorKey: signal<string | null>(null),
        loggingNoticeErrorChangeId: signal<string | null>(null),
        loggingTurningOff: signal<string[]>([]),
        loggingConflict: signal<ObservabilityLoggingChange | null>(null),
        loggers: signal<ObservabilityLoggerState[]>([]),
        loggersStatus: signal<string>(ComponentStatus.INIT),
        loggersFilter: signal(''),
        loggersPage: signal(1),
        loggersTotal: signal(0),
        loggersAnswers: signal(0),
        levelNotice: signal<ObservabilityLoggingChange | null>(null),
        levelNoticeErrorKey: signal<string | null>(null),
        levelNoticeMessages: signal<string[]>([]),
        levelUndoing: signal<string | null>(null),
        history: signal<ObservabilityChangeRecordEntry[]>([]),
        historyStatus: signal<string>(ComponentStatus.INIT),
        historyPage: signal(1),
        historyTotal: signal(0),
        historyAnswers: signal(0),
        historyRequestedPage: signal(1),
        refresh: vi.fn(),
        loadHealth: vi.fn(),
        loadAudit: vi.fn(),
        loadMetrics: vi.fn(),
        rerunHealth: vi.fn(),
        loadActiveChanges: vi.fn(),
        loadProfiles: vi.fn(),
        turnOnProfile: vi.fn(),
        extendChange: vi.fn(),
        turnOffChange: vi.fn(),
        recheckConfirmations: vi.fn(),
        clearLoggingResult: vi.fn(),
        searchLoggers: vi.fn(),
        setLevel: vi.fn(),
        undoLevel: vi.fn(),
        recheckLevelNotice: vi.fn(),
        dismissLevelNotice: vi.fn(),
        loadHistory: vi.fn()
    };
}

export type ObservabilityStoreMock = ReturnType<typeof createObservabilityStoreMock>;

/** Puts the mock in the loaded state with the given answer. */
export function setLoadedHealth(store: ObservabilityStoreMock, health: ObservabilityHealth): void {
    store.health.set(health);
    store.healthStatus.set(ComponentStatus.LOADED);
    store.healthStale.set(false);
}

/** Puts the mock's audit area in the loaded state with the given answer. */
export function setLoadedAudit(
    store: ObservabilityStoreMock,
    audit: ObservabilityAuditStream
): void {
    store.audit.set(audit);
    store.auditStatus.set(ComponentStatus.LOADED);
    store.auditStale.set(false);
}

/** Puts the mock's metrics area in the loaded state with the given answer. */
export function setLoadedMetrics(
    store: ObservabilityStoreMock,
    metrics: ObservabilityMetrics
): void {
    store.metrics.set(metrics);
    store.metricsStatus.set(ComponentStatus.LOADED);
    store.metricsStale.set(false);
}

/** Puts the mock's profile list in the loaded state. */
export function setLoadedProfiles(
    store: ObservabilityStoreMock,
    profiles: ObservabilityLogProfile[]
): void {
    store.loggingProfiles.set(profiles);
    store.loggingProfilesStatus.set(ComponentStatus.LOADED);
}

/** Puts the mock's active changes in the loaded state. */
export function setActiveChanges(
    store: ObservabilityStoreMock,
    changes: ObservabilityLoggingChange[]
): void {
    store.loggingActive.set(changes);
    store.loggingActiveStatus.set(ComponentStatus.LOADED);
}

/** Puts the mock's logger search in the loaded state, on the given page of the given total. */
export function setLoadedLoggers(
    store: ObservabilityStoreMock,
    loggers: ObservabilityLoggerState[],
    { total = loggers.length, page = 1, filter = '' } = {}
): void {
    store.loggers.set(loggers);
    store.loggersTotal.set(total);
    store.loggersPage.set(page);
    store.loggersFilter.set(filter);
    store.loggersStatus.set(ComponentStatus.LOADED);
    store.loggersAnswers.update((answers) => answers + 1);
}

/** Puts the mock's record of changes in the loaded state, on the given page of the given total. */
export function setLoadedHistory(
    store: ObservabilityStoreMock,
    entries: ObservabilityChangeRecordEntry[],
    { total = entries.length, page = 1 } = {}
): void {
    store.history.set(entries);
    store.historyTotal.set(total);
    store.historyPage.set(page);
    store.historyRequestedPage.set(page);
    store.historyStatus.set(ComponentStatus.LOADED);
    store.historyAnswers.update((answers) => answers + 1);
}
