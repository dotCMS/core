import { vi } from 'vitest';

import { signal } from '@angular/core';

import { ComponentStatus } from '@dotcms/dotcms-models';

import { createLogViewerFilter } from './log-viewer.mocks';

import type {
    LogEntries,
    LogEntry,
    LogLevelNote,
    LogNodeAnswer,
    LogNotHeld,
    LogViewerFilter
} from '../models/log-viewer.models';

/**
 * A stand-in for `LogViewerStore` in the section spec: writable signals for the state the
 * section reads, and spies for the actions it calls.
 */
export function createLogViewerStoreMock() {
    return {
        filter: signal<LogViewerFilter>(createLogViewerFilter()),
        entries: signal<LogEntry[]>([]),
        matched: signal(0),
        skipped: signal(0),
        missed: signal(0),
        heldEntries: signal(0),
        earliestTimestamp: signal<number | null>(null),
        notHeld: signal<LogNotHeld>({ count: 0, first: null, last: null }),
        levelNotes: signal<LogLevelNote[]>([]),
        node: signal<LogEntries['node'] | null>(null),
        status: signal<string>(ComponentStatus.LOADING),
        stale: signal(false),
        lastGoodAt: signal<number | null>(null),
        following: signal(true),
        hasOlder: signal(false),
        unansweredNodes: signal<LogNodeAnswer[]>([]),
        setFilter: vi.fn(),
        loadOlder: vi.fn(),
        pause: vi.fn(),
        resume: vi.fn(),
        retry: vi.fn()
    };
}

export type LogViewerStoreMock = ReturnType<typeof createLogViewerStoreMock>;

/** Puts the mock in the loaded state with the given answer's values. */
export function setLoadedLogs(store: LogViewerStoreMock, answer: LogEntries): void {
    store.entries.set(answer.entries);
    store.matched.set(answer.matched);
    store.heldEntries.set(answer.heldEntries);
    store.earliestTimestamp.set(answer.earliestTimestamp);
    store.notHeld.set(answer.notHeld);
    store.levelNotes.set(answer.levelNotes);
    store.node.set(answer.node);
    store.status.set(ComponentStatus.LOADED);
}
