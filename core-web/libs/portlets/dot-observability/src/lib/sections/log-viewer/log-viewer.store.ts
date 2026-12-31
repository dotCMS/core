import { patchState, signalStore, withMethods, withState } from '@ngrx/signals';
import { Observable, Subscription } from 'rxjs';

import { DOCUMENT } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { DestroyRef, inject } from '@angular/core';

import { DotHttpErrorManagerService } from '@dotcms/data-access';
import { ComponentStatus } from '@dotcms/dotcms-models';

import {
    LogEntries,
    LogEntry,
    LogLevelNote,
    LogNodeAnswer,
    LogNotHeld,
    LogPaging,
    LogViewerFilter,
    logEntryKey
} from '../../models/log-viewer.models';
import { ObservabilityNode } from '../../models/observability.models';
import { DotObservabilityLogsService } from '../../services/dot-observability-logs.service';

/** Entries asked for on open and on each filter change: only the newest page. */
export const LOG_VIEWER_PAGE_SIZE = 2000;

/** How often new entries are asked for while following. */
export const LOG_VIEWER_POLL_MS = 2000;

export interface LogViewerState {
    filter: LogViewerFilter | null;
    entries: LogEntry[];
    matched: number;
    /** Entries skipped since the filter was set, while following or resuming. */
    skipped: number;
    /** Entries that left the buffer before they could be read, since the filter was set. */
    missed: number;
    heldEntries: number;
    earliestTimestamp: number | null;
    notHeld: LogNotHeld;
    levelNotes: LogLevelNote[];
    node: ObservabilityNode | null;
    /** LOADING until the first page arrives; ERROR only when there is nothing to show. */
    status: ComponentStatus;
    /** True when the last poll failed and the entries on screen may be out of date. */
    stale: boolean;
    /** When the last answer arrived, in epoch milliseconds. */
    lastGoodAt: number | null;
    following: boolean;
    /** True while older matching entries can be loaded. */
    hasOlder: boolean;
    /** In the all-nodes view, the running nodes that did not answer the last request. */
    unansweredNodes: LogNodeAnswer[];
}

const initialState: LogViewerState = {
    filter: null,
    entries: [],
    matched: 0,
    skipped: 0,
    missed: 0,
    heldEntries: 0,
    earliestTimestamp: null,
    notHeld: { count: 0, first: null, last: null },
    levelNotes: [],
    node: null,
    status: ComponentStatus.LOADING,
    stale: false,
    lastGoodAt: null,
    following: true,
    hasOlder: false,
    unansweredNodes: []
};

/** The parts of an answer that describe the buffer rather than the page. */
function bufferState(answer: LogEntries): Partial<LogViewerState> {
    return {
        matched: answer.matched,
        heldEntries: answer.heldEntries,
        earliestTimestamp: answer.earliestTimestamp,
        notHeld: answer.notHeld,
        levelNotes: answer.levelNotes,
        node: answer.node,
        unansweredNodes: (answer.nodes ?? []).filter((node) => node.answer !== 'ANSWERED'),
        lastGoodAt: Date.now(),
        stale: false
    };
}

/**
 * Where the next poll starts: the node's cursor, or in the all-nodes view each node's cursor by
 * server id.
 */
type LogCursor = number | Record<string, number>;

function cursorOf(answer: LogEntries): LogCursor {
    return answer.cursors ?? answer.cursor;
}

/**
 * The cursor after a poll. In the all-nodes view a node that did not answer is not in the answer,
 * so it keeps the cursor it had.
 */
function advanced(cursor: LogCursor, answer: LogEntries): LogCursor {
    const next = cursorOf(answer);

    return typeof cursor === 'object' && typeof next === 'object' ? { ...cursor, ...next } : next;
}

/**
 * How many of the answer's skipped entries are from nodes that had no cursor yet: what such a node
 * held before its first answer did not arrive faster than it could be shown.
 */
function skippedByNewNodes(cursor: LogCursor, answer: LogEntries): number {
    return (answer.nodes ?? [])
        .filter((node) => node.matched != null && !(node.serverId in (cursor as object)))
        .reduce((total, node) => {
            const shown = answer.entries.filter((entry) => entry.serverId === node.serverId);

            return total + Math.max(0, (node.matched as number) - shown.length);
        }, 0);
}

/**
 * When each node in the answer started capturing, by server id in the all-nodes view and under ''
 * for this node; a node that is not capturing or did not answer is left out.
 */
function captureStarts(answer: LogEntries): Record<string, number> {
    const starts = answer.nodes
        ? answer.nodes.map((node) => [node.serverId, node.capturingSince] as const)
        : [['', answer.capturingSince] as const];

    return Object.fromEntries(
        starts.filter((start): start is readonly [string, number] => start[1] != null)
    );
}

/** The order of the all-nodes view: time, then node name, then sequence number. */
function byTime(a: LogEntry, b: LogEntry): number {
    const [first, second] = [a.nodeName ?? '', b.nodeName ?? ''];

    return (
        a.timestamp - b.timestamp ||
        Number(first > second) - Number(first < second) ||
        a.seq - b.seq
    );
}

/**
 * The all-nodes list with a poll's entries put in their places, none twice: a node that answers
 * late brings entries older than some already shown.
 */
function mergedByTime(held: LogEntry[], added: LogEntry[]): LogEntry[] {
    const keys = new Set(held.map(logEntryKey));

    return [...held, ...added.filter((entry) => !keys.has(logEntryKey(entry)))].sort(byTime);
}

/**
 * The Log viewer section's state. Opening and each filter change load only the newest page;
 * older pages load on demand. While following, it polls every 2 seconds with the last cursor,
 * one request at a time, and stops while paused or while the tab is hidden; on resuming it asks
 * for everything since the cursor. A failed poll keeps the entries and marks them stale. With
 * all nodes chosen, every node is polled from its own cursor, entries are labelled with their
 * node and kept in time order, the nodes that did not answer are listed, and older pages are not
 * offered; each node sends at most a page per poll, a catch-up too, and the rest counts as skipped.
 */
export const LogViewerStore = signalStore(
    withState(initialState),
    withMethods((store) => {
        const service = inject(DotObservabilityLogsService);
        const httpErrorManager = inject(DotHttpErrorManagerService);
        const document = inject(DOCUMENT);

        let cursor: LogCursor | null = null;
        let maxEntries = LOG_VIEWER_PAGE_SIZE;
        /** In the all-nodes view, the most entries each running node holds, by server id. */
        let capacities: Record<string, number> = {};
        /** When each node started capturing; a new value means it restarted. */
        let startedAt: Record<string, number> = {};
        /** True from following again until everything the node holds after the cursor has been asked for. */
        let catchUpDue = false;
        let request: Subscription | null = null;
        let older: Subscription | null = null;
        let timer: ReturnType<typeof setInterval> | null = null;

        const inFlight = () => request !== null && !request.closed;
        /** Whether every node is read; older pages, which need one node's numbering, are not offered then. */
        const allNodes = () => store.filter()?.nodes === 'all';

        function fetch(paging: LogPaging): Observable<LogEntries> {
            return service.getLogs(store.filter() as LogViewerFilter, paging);
        }

        function failed(error: HttpErrorResponse): void {
            if (error.status === 401) {
                httpErrorManager.handle(error);
            }
        }

        /** Whether a node started capturing at another time than the entries held came from. */
        function restarted(answer: LogEntries): boolean {
            return Object.entries(captureStarts(answer)).some(
                ([node, start]) => node in startedAt && startedAt[node] !== start
            );
        }

        /**
         * The most entries the list may hold. In the all-nodes view it is the sum of each running
         * node's own capacity: a node's value is remembered from its last answer, so one that is
         * silent keeps its share, and a node no longer listed drops out.
         */
        function capacityOf(answer: LogEntries): number {
            if (!allNodes() || !answer.nodes) {
                return answer.maxEntries;
            }
            capacities = Object.fromEntries(
                answer.nodes.flatMap((node) => {
                    const capacity = node.maxEntries ?? capacities[node.serverId];

                    return capacity == null ? [] : [[node.serverId, capacity]];
                })
            );

            return (
                Object.values(capacities).reduce((total, each) => total + each, 0) ||
                answer.maxEntries
            );
        }

        function loadNewest(): void {
            request?.unsubscribe();
            request = fetch({ after: -1, limit: LOG_VIEWER_PAGE_SIZE }).subscribe({
                next: (answer) => {
                    catchUpDue = false;
                    cursor = cursorOf(answer);
                    // Start from this answer's nodes only now: until it arrives the old entries
                    // are still shown and their nodes' capacities still count.
                    capacities = {};
                    maxEntries = capacityOf(answer);
                    startedAt = captureStarts(answer);
                    patchState(store, {
                        ...bufferState(answer),
                        entries: answer.entries,
                        hasOlder: !allNodes() && answer.skipped > 0,
                        status: ComponentStatus.LOADED
                    });
                },
                error: (error: HttpErrorResponse) => {
                    failed(error);
                    patchState(store, { status: ComponentStatus.ERROR });
                }
            });
        }

        /**
         * Polls for one page after the cursor, or for everything after it when a catch-up is due.
         * The all-nodes view takes no limit: each node sends at most a page.
         */
        function loadNewer(): void {
            if (cursor === null) {
                loadNewest();

                return;
            }
            request?.unsubscribe();
            const catchingUp = catchUpDue;
            const limit = catchingUp ? maxEntries : LOG_VIEWER_PAGE_SIZE;
            request = fetch({ after: cursor, limit }).subscribe({
                next: (answer) => {
                    if (answer.reset && allNodes()) {
                        // A node numbered its entries from 1 again; its new entries cannot be put
                        // in place among the others, so start over from every node's newest page.
                        patchState(store, { skipped: 0, missed: 0 });
                        loadNewest();

                        return;
                    }
                    if (answer.reset) {
                        // The node numbered its entries from 1 again (a restart): start over, as on
                        // opening. An older page still loading belongs to the old run.
                        older?.unsubscribe();
                        catchUpDue = false;
                        cursor = cursorOf(answer);
                        maxEntries = answer.maxEntries;
                        startedAt = captureStarts(answer);
                        patchState(store, {
                            ...bufferState(answer),
                            entries: answer.entries,
                            hasOlder: answer.skipped > 0,
                            skipped: 0,
                            missed: 0,
                            status: ComponentStatus.LOADED
                        });

                        return;
                    }
                    if (restarted(answer)) {
                        // The node restarted and has already numbered past the cursor: the entries
                        // after it belong to another run, so start over from the newest page.
                        older?.unsubscribe();
                        patchState(store, { skipped: 0, missed: 0 });
                        loadNewest();

                        return;
                    }
                    const skipped = answer.skipped - skippedByNewNodes(cursor as LogCursor, answer);
                    cursor = advanced(cursor as LogCursor, answer);
                    startedAt = { ...startedAt, ...captureStarts(answer) };
                    // The all-nodes cap adds up the nodes still listed, so a silent one must not shorten
                    // the list and one answering alone must not hide the others' share.
                    maxEntries = capacityOf(answer);
                    const entries =
                        allNodes() && answer.entries.length
                            ? mergedByTime(store.entries(), answer.entries)
                            : [...store.entries(), ...answer.entries];
                    // Bound the list only when new entries arrive, so older pages the administrator just
                    // loaded stay while nothing new comes in. While an older page is loading, which joins
                    // the list at its current first entry, the list may grow by one page more; past that
                    // the older request is given up, so one that never answers cannot grow the list.
                    let loadingOlder = older !== null && !older.closed;
                    if (loadingOlder && entries.length > maxEntries + LOG_VIEWER_PAGE_SIZE) {
                        older?.unsubscribe();
                        loadingOlder = false;
                    }
                    const dropped =
                        answer.entries.length && !loadingOlder
                            ? Math.max(0, entries.length - maxEntries)
                            : 0;
                    patchState(store, {
                        ...bufferState(answer),
                        entries: dropped ? entries.slice(dropped) : entries,
                        hasOlder: !allNodes() && (store.hasOlder() || dropped > 0),
                        skipped: store.skipped() + Math.max(0, skipped),
                        missed: store.missed() + answer.missed,
                        status: ComponentStatus.LOADED
                    });
                    if (catchingUp) {
                        catchUpDue = false;
                    } else if (catchUpDue && timer !== null) {
                        loadNewer();
                    }
                },
                error: (error: HttpErrorResponse) => {
                    failed(error);
                    patchState(store, { stale: true });
                }
            });
        }

        function stopTimer(): void {
            if (timer !== null) {
                clearInterval(timer);
                timer = null;
            }
        }

        function startTimer(): void {
            stopTimer();
            if (store.following() && !document.hidden) {
                timer = setInterval(() => {
                    if (!inFlight()) {
                        loadNewer();
                    }
                }, LOG_VIEWER_POLL_MS);
            }
        }

        /**
         * Catches up on everything since the cursor, then follows again. A first page or poll
         * already on its way is left to finish rather than cancelled and sent again; the catch-up
         * then starts from the cursor that poll answers with, or at the next poll if it fails.
         */
        function catchUp(): void {
            catchUpDue = true;
            if (!inFlight()) {
                loadNewer();
            }
            startTimer();
        }

        const onVisibilityChange = () => {
            if (document.hidden) {
                stopTimer();
            } else if (store.following() && timer === null) {
                catchUp();
            }
        };
        document.addEventListener('visibilitychange', onVisibilityChange);
        inject(DestroyRef).onDestroy(() => {
            document.removeEventListener('visibilitychange', onVisibilityChange);
            stopTimer();
            request?.unsubscribe();
            older?.unsubscribe();
        });

        return {
            /** Loads the newest page for a new filter and follows when the filter says so. */
            setFilter(filter: LogViewerFilter): void {
                older?.unsubscribe();
                cursor = null;
                patchState(store, {
                    filter,
                    entries: [],
                    skipped: 0,
                    missed: 0,
                    hasOlder: false,
                    unansweredNodes: [],
                    stale: false,
                    status: ComponentStatus.LOADING,
                    following: filter.follow
                });
                loadNewest();
                startTimer();
            },

            /** Loads the page before the oldest loaded entry and puts it in front. */
            loadOlder(): void {
                const first = store.entries()[0];
                if (!first || allNodes() || (older !== null && !older.closed)) {
                    return;
                }
                older = fetch({ before: first.seq, limit: LOG_VIEWER_PAGE_SIZE }).subscribe({
                    next: (answer) => {
                        if (restarted(answer)) {
                            // The older entries belong to another run of the node: start over.
                            patchState(store, { skipped: 0, missed: 0 });
                            loadNewest();

                            return;
                        }
                        patchState(store, {
                            entries: [...answer.entries, ...store.entries()],
                            hasOlder: answer.skipped > 0
                        });
                    },
                    error: (error: HttpErrorResponse) => {
                        failed(error);
                        patchState(store, { stale: true });
                    }
                });
            },

            /** Loads the newest page again after it could not be loaded. */
            retry(): void {
                patchState(store, { status: ComponentStatus.LOADING });
                loadNewest();
            },

            pause(): void {
                stopTimer();
                if (store.status() !== ComponentStatus.LOADING) {
                    // A poll still pending would change the paused list; resuming polls again from the
                    // cursor. A reload of the newest page after a restart, if pending, is cancelled
                    // too: the list keeps the old entries until Resume, whose poll sees the restart
                    // and loads the newest page again. A first page still loading is left to finish.
                    request?.unsubscribe();
                }
                patchState(store, { following: false });
            },

            resume(): void {
                patchState(store, { following: true });
                catchUp();
            }
        };
    })
);
