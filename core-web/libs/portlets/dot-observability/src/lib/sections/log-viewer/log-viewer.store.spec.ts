import { createServiceFactory, mockProvider, SpectatorService } from '@openng/spectator/vitest';
import { Observable, of, Subject, throwError } from 'rxjs';
import { Mock, vi } from 'vitest';

import { HttpErrorResponse } from '@angular/common/http';

import { DotHttpErrorManagerService } from '@dotcms/data-access';
import { ComponentStatus } from '@dotcms/dotcms-models';

import { LOG_VIEWER_PAGE_SIZE, LOG_VIEWER_POLL_MS, LogViewerStore } from './log-viewer.store';

import { logEntryKey, type LogEntries, type LogEntry } from '../../models/log-viewer.models';
import { DotObservabilityLogsService } from '../../services/dot-observability-logs.service';
import {
    createLogEntries,
    createLogEntry,
    createLogEntryRange,
    createLogViewerFilter,
    LOG_T0
} from '../../testing/log-viewer.mocks';

describe('LogViewerStore', () => {
    let spectator: SpectatorService<InstanceType<typeof LogViewerStore>>;
    let store: InstanceType<typeof LogViewerStore>;
    let getLogs: Mock;
    let httpErrorManager: DotHttpErrorManagerService;
    let hidden: boolean;

    const createService = createServiceFactory({
        service: LogViewerStore,
        providers: [mockProvider(DotHttpErrorManagerService)]
    });

    /** The newest page on open: entries 18,001 to 20,000 of 20,000 matches. */
    const OPEN_PAGE = createLogEntries({
        entries: createLogEntryRange(18_001, 3),
        matched: 20_000,
        skipped: 18_000,
        cursor: 20_000
    });

    function setVisibility(isHidden: boolean): void {
        hidden = isHidden;
        document.dispatchEvent(new Event('visibilitychange'));
    }

    function answers(...pages: Array<LogEntries | Observable<LogEntries>>): void {
        pages.forEach((page) =>
            getLogs.mockReturnValueOnce(page instanceof Observable ? page : of(page))
        );
    }

    /** The paging argument of the n-th call (0-based). */
    function paging(call: number): { after?: number; before?: number; limit?: number } {
        return getLogs.mock.calls[call][1];
    }

    function setUp(): void {
        getLogs = vi.fn().mockReturnValue(of(createLogEntries({ entries: [], cursor: 20_000 })));
        spectator = createService({
            providers: [mockProvider(DotObservabilityLogsService, { getLogs })]
        });
        store = spectator.service;
        httpErrorManager = spectator.inject(DotHttpErrorManagerService);
        spectator.flushEffects();
    }

    function open(filter = createLogViewerFilter()): void {
        answers(OPEN_PAGE);
        store.setFilter(filter);
    }

    beforeEach(() => {
        vi.useFakeTimers();
        hidden = false;
        Object.defineProperty(document, 'hidden', { configurable: true, get: () => hidden });
        Object.defineProperty(document, 'visibilityState', {
            configurable: true,
            get: () => (hidden ? 'hidden' : 'visible')
        });
        setUp();
    });

    afterEach(() => {
        vi.useRealTimers();
    });

    describe('opening and filtering', () => {
        it('should load only the newest page, from the start, on open', () => {
            const filter = createLogViewerFilter({ level: 'WARN' });

            open(filter);

            expect(getLogs).toHaveBeenCalledTimes(1);
            expect(getLogs).toHaveBeenCalledWith(filter, {
                after: -1,
                limit: LOG_VIEWER_PAGE_SIZE
            });
            expect(LOG_VIEWER_PAGE_SIZE).toBe(2000);
            expect(store.entries().map((entry: LogEntry) => entry.seq)).toEqual([
                18_001, 18_002, 18_003
            ]);
            expect(store.matched()).toBe(20_000);
            expect(store.status()).toBe(ComponentStatus.LOADED);
        });

        it('should not count the entries below the newest page as skipped', () => {
            open();

            expect(store.skipped()).toBe(0);
            expect(store.hasOlder()).toBe(true);
        });

        it('should keep the held count, the earliest time and the level notes of the answer', () => {
            answers(
                createLogEntries({
                    heldEntries: 21_183,
                    earliestTimestamp: 1_796_821_200_034,
                    levelNotes: [{ name: 'com.dotcms.auth', effectiveLevel: 'INFO' }],
                    notHeld: { count: 3, first: 1, last: 2 }
                })
            );

            store.setFilter(createLogViewerFilter({ level: 'DEBUG' }));

            expect(store.heldEntries()).toBe(21_183);
            expect(store.earliestTimestamp()).toBe(1_796_821_200_034);
            expect(store.levelNotes()).toEqual([
                { name: 'com.dotcms.auth', effectiveLevel: 'INFO' }
            ]);
            expect(store.notHeld()).toEqual({ count: 3, first: 1, last: 2 });
        });

        it('should replace the entries with the newest page when the filter changes', () => {
            open();
            answers(createLogEntries({ entries: createLogEntryRange(7, 2), cursor: 20_010 }));

            const filter = createLogViewerFilter({ names: ['com.dotcms.auth'] });
            store.setFilter(filter);

            expect(getLogs).toHaveBeenLastCalledWith(filter, {
                after: -1,
                limit: LOG_VIEWER_PAGE_SIZE
            });
            expect(store.entries().map((entry: LogEntry) => entry.seq)).toEqual([7, 8]);
        });
    });

    describe('older pages', () => {
        it('should load the page before the oldest loaded entry and put it first', () => {
            open();
            answers(
                createLogEntries({
                    entries: createLogEntryRange(17_999, 2),
                    skipped: 0,
                    cursor: 20_000
                })
            );

            store.loadOlder();

            expect(paging(1)).toEqual({ before: 18_001, limit: LOG_VIEWER_PAGE_SIZE });
            expect(store.entries().map((entry: LogEntry) => entry.seq)).toEqual([
                17_999, 18_000, 18_001, 18_002, 18_003
            ]);
            expect(store.hasOlder()).toBe(false);
        });

        it('should load the newest page again when an older page comes from a node that started capturing at a new time', () => {
            open(createLogViewerFilter({ follow: false }));
            answers(
                createLogEntries({
                    entries: createLogEntryRange(1, 2),
                    cursor: 30_000,
                    capturingSince: LOG_T0
                }),
                createLogEntries({
                    entries: createLogEntryRange(29_998, 3),
                    cursor: 30_000,
                    skipped: 7,
                    capturingSince: LOG_T0
                })
            );

            store.loadOlder();

            expect(paging(2)).toEqual({ after: -1, limit: LOG_VIEWER_PAGE_SIZE });
            expect(store.entries().map((entry: LogEntry) => entry.seq)).toEqual([
                29_998, 29_999, 30_000
            ]);
            expect(store.skipped()).toBe(0);
            expect(store.hasOlder()).toBe(true);
        });

        it('should not move the follow cursor when an older page loads', () => {
            open();
            answers(createLogEntries({ entries: createLogEntryRange(1, 1), cursor: 99_999 }));
            store.loadOlder();

            vi.advanceTimersByTime(LOG_VIEWER_POLL_MS);

            expect(paging(2).after).toBe(20_000);
        });
    });

    describe('following', () => {
        it('should poll every 2 seconds with the last cursor and add the new entries', () => {
            open();
            answers(createLogEntries({ entries: createLogEntryRange(20_001, 2), cursor: 20_002 }));

            vi.advanceTimersByTime(LOG_VIEWER_POLL_MS);

            expect(getLogs).toHaveBeenCalledTimes(2);
            expect(paging(1)).toEqual({ after: 20_000, limit: LOG_VIEWER_PAGE_SIZE });
            expect(store.entries().map((entry: LogEntry) => entry.seq)).toEqual([
                18_001, 18_002, 18_003, 20_001, 20_002
            ]);

            vi.advanceTimersByTime(LOG_VIEWER_POLL_MS);

            expect(paging(2).after).toBe(20_002);
        });

        it('should keep at most one request in flight', () => {
            open();
            const pending = new Subject<LogEntries>();
            answers(pending);

            vi.advanceTimersByTime(LOG_VIEWER_POLL_MS * 4);

            expect(getLogs).toHaveBeenCalledTimes(2);

            pending.next(createLogEntries({ entries: [], cursor: 20_000 }));
            pending.complete();
            vi.advanceTimersByTime(LOG_VIEWER_POLL_MS);

            expect(getLogs).toHaveBeenCalledTimes(3);
        });

        it('should state how many entries were skipped and missed while following', () => {
            open();
            answers(
                createLogEntries({ entries: [], cursor: 20_100, skipped: 5, missed: 2 }),
                createLogEntries({ entries: [], cursor: 20_200, skipped: 3, missed: 0 })
            );

            vi.advanceTimersByTime(LOG_VIEWER_POLL_MS * 2);

            expect(store.skipped()).toBe(8);
            expect(store.missed()).toBe(2);

            answers(OPEN_PAGE);
            store.setFilter(createLogViewerFilter({ level: 'ERROR' }));

            expect(store.skipped()).toBe(0);
            expect(store.missed()).toBe(0);
        });

        it('should start again from the newest page when the node says its buffer started over', () => {
            open();
            answers(
                createLogEntries({ entries: [], cursor: 20_100, skipped: 5, missed: 2 }),
                createLogEntries({
                    entries: createLogEntryRange(1, 2),
                    cursor: 2,
                    reset: true,
                    skipped: 1
                }),
                createLogEntries({ entries: [], cursor: 2 })
            );

            vi.advanceTimersByTime(LOG_VIEWER_POLL_MS * 2);

            expect(store.entries().map((entry: LogEntry) => entry.seq)).toEqual([1, 2]);
            // As on opening: the older matches are offered through hasOlder, not counted as skipped.
            expect(store.skipped()).toBe(0);
            expect(store.missed()).toBe(0);
            expect(store.hasOlder()).toBe(true);

            vi.advanceTimersByTime(LOG_VIEWER_POLL_MS);

            expect(paging(3).after).toBe(2);
        });

        it('should leave a loaded view when a poll applies an answer after the reload of a restart failed', () => {
            open();
            answers(
                createLogEntries({
                    entries: createLogEntryRange(20_001, 2),
                    cursor: 20_002,
                    capturingSince: LOG_T0
                }),
                throwError(() => new HttpErrorResponse({ status: 500 })) as Observable<LogEntries>,
                createLogEntries({ entries: createLogEntryRange(1, 2), cursor: 2, reset: true })
            );

            vi.advanceTimersByTime(LOG_VIEWER_POLL_MS);

            expect(store.status()).toBe(ComponentStatus.ERROR);

            vi.advanceTimersByTime(LOG_VIEWER_POLL_MS);

            expect(store.entries().map((entry: LogEntry) => entry.seq)).toEqual([1, 2]);
            expect(store.status()).toBe(ComponentStatus.LOADED);
        });

        it('should load the newest page again when the node started capturing at a new time', () => {
            open();
            answers(
                createLogEntries({
                    entries: createLogEntryRange(20_001, 2),
                    cursor: 20_002,
                    capturingSince: LOG_T0
                }),
                createLogEntries({
                    entries: createLogEntryRange(29_001, 3),
                    cursor: 30_000,
                    skipped: 7,
                    capturingSince: LOG_T0
                })
            );

            vi.advanceTimersByTime(LOG_VIEWER_POLL_MS);

            expect(paging(2)).toEqual({ after: -1, limit: LOG_VIEWER_PAGE_SIZE });
            expect(store.entries().map((entry: LogEntry) => entry.seq)).toEqual([
                29_001, 29_002, 29_003
            ]);
            expect(store.hasOlder()).toBe(true);
            expect(store.skipped()).toBe(0);
        });

        it('should drop an older page still loading when the node says its buffer started over', () => {
            open();
            const pending = new Subject<LogEntries>();
            answers(
                pending,
                createLogEntries({ entries: createLogEntryRange(1, 2), cursor: 2, reset: true })
            );
            store.loadOlder();

            vi.advanceTimersByTime(LOG_VIEWER_POLL_MS);
            pending.next(createLogEntries({ entries: createLogEntryRange(17_001, 2) }));
            pending.complete();

            expect(store.entries().map((entry: LogEntry) => entry.seq)).toEqual([1, 2]);
        });

        it('should drop an older page still loading when the node started capturing at a new time', () => {
            open();
            const pending = new Subject<LogEntries>();
            answers(
                pending,
                createLogEntries({ entries: [], cursor: 30_000, capturingSince: LOG_T0 }),
                createLogEntries({
                    entries: createLogEntryRange(29_998, 3),
                    cursor: 30_000,
                    capturingSince: LOG_T0
                })
            );
            store.loadOlder();

            vi.advanceTimersByTime(LOG_VIEWER_POLL_MS);
            pending.next(createLogEntries({ entries: createLogEntryRange(17_001, 2) }));
            pending.complete();

            expect(store.entries().map((entry: LogEntry) => entry.seq)).toEqual([
                29_998, 29_999, 30_000
            ]);
        });

        it('should keep the older pages it loaded when a poll brings nothing new', () => {
            answers(
                createLogEntries({
                    entries: createLogEntryRange(18_001, 3),
                    skipped: 2,
                    cursor: 20_000,
                    maxEntries: 4
                })
            );
            store.setFilter(createLogViewerFilter());
            answers(
                createLogEntries({
                    entries: createLogEntryRange(17_999, 2),
                    cursor: 20_000,
                    maxEntries: 4
                }),
                createLogEntries({ entries: [], cursor: 20_000, maxEntries: 4 })
            );
            store.loadOlder();

            vi.advanceTimersByTime(LOG_VIEWER_POLL_MS);

            expect(store.entries().map((entry: LogEntry) => entry.seq)).toEqual([
                17_999, 18_000, 18_001, 18_002, 18_003
            ]);
        });

        it('should drop the oldest entries beyond the buffer cap when a poll brings new ones', () => {
            answers(
                createLogEntries({
                    entries: createLogEntryRange(18_001, 3),
                    skipped: 2,
                    cursor: 20_000,
                    maxEntries: 4
                })
            );
            store.setFilter(createLogViewerFilter());
            answers(
                createLogEntries({
                    entries: createLogEntryRange(17_999, 2),
                    cursor: 20_000,
                    maxEntries: 4
                }),
                createLogEntries({
                    entries: createLogEntryRange(20_001, 1),
                    cursor: 20_001,
                    maxEntries: 4
                })
            );
            store.loadOlder();

            vi.advanceTimersByTime(LOG_VIEWER_POLL_MS);

            expect(store.entries().map((entry: LogEntry) => entry.seq)).toEqual([
                18_001, 18_002, 18_003, 20_001
            ]);
        });

        it('should keep the oldest entries while an older page loads, so the older page joins without a gap', () => {
            answers(
                createLogEntries({
                    entries: createLogEntryRange(18_001, 3),
                    skipped: 2,
                    cursor: 20_000,
                    maxEntries: 3
                })
            );
            store.setFilter(createLogViewerFilter());
            const olderPage = new Subject<LogEntries>();
            answers(
                olderPage,
                createLogEntries({
                    entries: createLogEntryRange(20_001, 1),
                    cursor: 20_001,
                    maxEntries: 3
                })
            );
            store.loadOlder();

            vi.advanceTimersByTime(LOG_VIEWER_POLL_MS);
            olderPage.next(
                createLogEntries({
                    entries: createLogEntryRange(17_999, 2),
                    cursor: 20_001,
                    maxEntries: 3
                })
            );
            olderPage.complete();

            expect(store.entries().map((entry: LogEntry) => entry.seq)).toEqual([
                17_999, 18_000, 18_001, 18_002, 18_003, 20_001
            ]);
        });

        it('should give up an older page that does not answer once polls bring more than a page beyond the cap, and bound the list again', () => {
            answers(
                createLogEntries({
                    entries: createLogEntryRange(18_001, 3),
                    skipped: 2,
                    cursor: 20_000,
                    maxEntries: 3
                })
            );
            store.setFilter(createLogViewerFilter());
            const olderPage = new Subject<LogEntries>();
            answers(
                olderPage,
                createLogEntries({
                    entries: createLogEntryRange(20_001, LOG_VIEWER_PAGE_SIZE + 1),
                    cursor: 20_000 + LOG_VIEWER_PAGE_SIZE + 1,
                    maxEntries: 3
                })
            );
            store.loadOlder();

            vi.advanceTimersByTime(LOG_VIEWER_POLL_MS);

            const newest = 20_000 + LOG_VIEWER_PAGE_SIZE + 1;
            expect(olderPage.observed).toBe(false);
            expect(store.entries().map((entry: LogEntry) => entry.seq)).toEqual([
                newest - 2,
                newest - 1,
                newest
            ]);
            expect(store.hasOlder()).toBe(true);

            store.loadOlder();

            expect(paging(getLogs.mock.calls.length - 1)).toEqual({
                before: newest - 2,
                limit: LOG_VIEWER_PAGE_SIZE
            });
        });

        it('should not poll when the filter turns following off', () => {
            open(createLogViewerFilter({ follow: false }));

            vi.advanceTimersByTime(LOG_VIEWER_POLL_MS * 3);

            expect(getLogs).toHaveBeenCalledTimes(1);
            expect(store.following()).toBe(false);
        });
    });

    describe('pause and resume', () => {
        it('should stop polling while paused', () => {
            open();

            store.pause();
            vi.advanceTimersByTime(LOG_VIEWER_POLL_MS * 5);

            expect(getLogs).toHaveBeenCalledTimes(1);
            expect(store.following()).toBe(false);
        });

        it('should resume from the saved cursor asking for every entry the buffer holds', () => {
            open();
            store.pause();
            vi.advanceTimersByTime(LOG_VIEWER_POLL_MS * 5);

            store.resume();

            expect(getLogs).toHaveBeenCalledTimes(2);
            expect(paging(1)).toEqual({ after: 20_000, limit: OPEN_PAGE.maxEntries });
            expect(store.following()).toBe(true);
        });

        it('should drop a poll still pending at Pause, and resume from the cursor it had', () => {
            open();
            const pendingPoll = new Subject<LogEntries>();
            answers(pendingPoll);
            vi.advanceTimersByTime(LOG_VIEWER_POLL_MS);

            store.pause();
            pendingPoll.next(
                createLogEntries({ entries: createLogEntryRange(20_001, 2), cursor: 20_002 })
            );

            expect(pendingPoll.observed).toBe(false);
            expect(store.entries().map((entry: LogEntry) => entry.seq)).toEqual([
                18_001, 18_002, 18_003
            ]);

            store.resume();

            expect(paging(getLogs.mock.calls.length - 1)).toEqual({
                after: 20_000,
                limit: OPEN_PAGE.maxEntries
            });
        });

        it('should still finish the first load when paused while it is loading', () => {
            const firstPage = new Subject<LogEntries>();
            answers(firstPage);
            store.setFilter(createLogViewerFilter());

            store.pause();
            firstPage.next(OPEN_PAGE);

            expect(store.status()).toBe(ComponentStatus.LOADED);
            expect(store.entries().map((entry: LogEntry) => entry.seq)).toEqual([
                18_001, 18_002, 18_003
            ]);
        });
    });

    describe('hidden tab', () => {
        it('should not poll while the tab is hidden', () => {
            open();

            setVisibility(true);
            vi.advanceTimersByTime(LOG_VIEWER_POLL_MS * 5);

            expect(getLogs).toHaveBeenCalledTimes(1);
        });

        it('should resume as after a pause when the tab is visible again', () => {
            open();
            setVisibility(true);
            vi.advanceTimersByTime(LOG_VIEWER_POLL_MS * 5);

            setVisibility(false);

            expect(getLogs).toHaveBeenCalledTimes(2);
            expect(paging(1)).toEqual({ after: 20_000, limit: OPEN_PAGE.maxEntries });
        });

        it('should keep the first page loading when the tab is shown again meanwhile', () => {
            const firstPage = new Subject<LogEntries>();
            answers(firstPage);
            store.setFilter(createLogViewerFilter());
            setVisibility(true);

            setVisibility(false);
            firstPage.next(OPEN_PAGE);
            firstPage.complete();

            expect(getLogs).toHaveBeenCalledTimes(1);
            expect(store.entries()).toHaveLength(3);

            vi.advanceTimersByTime(LOG_VIEWER_POLL_MS);

            expect(getLogs).toHaveBeenCalledTimes(2);
        });

        it('should keep a poll in flight when the tab is shown again meanwhile', () => {
            open();
            const poll = new Subject<LogEntries>();
            answers(poll);
            vi.advanceTimersByTime(LOG_VIEWER_POLL_MS);
            setVisibility(true);

            setVisibility(false);

            expect(getLogs).toHaveBeenCalledTimes(2);
            expect(poll.observed).toBe(true);
        });

        it('should catch up from the cursor of a poll that was in flight when the tab was shown again', () => {
            open();
            const poll = new Subject<LogEntries>();
            answers(poll);
            vi.advanceTimersByTime(LOG_VIEWER_POLL_MS);
            setVisibility(true);
            setVisibility(false);

            poll.next(createLogEntries({ entries: [], cursor: 20_500 }));
            poll.complete();

            expect(getLogs).toHaveBeenCalledTimes(3);
            expect(paging(2)).toEqual({ after: 20_500, limit: OPEN_PAGE.maxEntries });

            vi.advanceTimersByTime(LOG_VIEWER_POLL_MS);

            expect(getLogs).toHaveBeenCalledTimes(4);
            expect(paging(3).limit).toBe(LOG_VIEWER_PAGE_SIZE);
        });

        it('should still catch up at the next poll when the poll in flight fails', () => {
            open();
            const poll = new Subject<LogEntries>();
            answers(poll);
            vi.advanceTimersByTime(LOG_VIEWER_POLL_MS);
            setVisibility(true);
            setVisibility(false);

            poll.error(new HttpErrorResponse({ status: 503 }));
            vi.advanceTimersByTime(LOG_VIEWER_POLL_MS);

            expect(getLogs).toHaveBeenCalledTimes(3);
            expect(paging(2)).toEqual({ after: 20_000, limit: OPEN_PAGE.maxEntries });
        });

        it('should leave the catch-up for the next time the tab is shown when it is hidden again', () => {
            open();
            const poll = new Subject<LogEntries>();
            answers(poll);
            vi.advanceTimersByTime(LOG_VIEWER_POLL_MS);
            setVisibility(true);
            setVisibility(false);
            setVisibility(true);

            poll.next(createLogEntries({ entries: [], cursor: 20_500 }));
            poll.complete();

            expect(getLogs).toHaveBeenCalledTimes(2);

            setVisibility(false);

            expect(paging(2)).toEqual({ after: 20_500, limit: OPEN_PAGE.maxEntries });
        });

        it('should not resume on visibility when the administrator had paused', () => {
            open();
            store.pause();
            setVisibility(true);

            setVisibility(false);
            vi.advanceTimersByTime(LOG_VIEWER_POLL_MS * 2);

            expect(getLogs).toHaveBeenCalledTimes(1);
        });
    });

    describe('failures', () => {
        it('should keep the entries and mark them stale when a poll fails, with no dialog', () => {
            vi.setSystemTime(new Date('2026-12-09T14:00:00Z'));
            open();
            answers(
                throwError(
                    () => new HttpErrorResponse({ status: 500, statusText: 'Server Error' })
                ) as Observable<LogEntries>
            );

            vi.advanceTimersByTime(LOG_VIEWER_POLL_MS);

            expect(store.entries()).toHaveLength(3);
            expect(store.stale()).toBe(true);
            expect(store.lastGoodAt()).toBe(new Date('2026-12-09T14:00:00Z').getTime());
            expect(store.status()).toBe(ComponentStatus.LOADED);
            expect(httpErrorManager.handle).not.toHaveBeenCalled();
        });

        it('should clear the stale mark once a poll succeeds again', () => {
            open();
            answers(
                throwError(() => new HttpErrorResponse({ status: 503 })) as Observable<LogEntries>
            );
            vi.advanceTimersByTime(LOG_VIEWER_POLL_MS);

            vi.advanceTimersByTime(LOG_VIEWER_POLL_MS);

            expect(store.stale()).toBe(false);
        });

        it('should show the error state when the first page fails', () => {
            answers(
                throwError(() => new HttpErrorResponse({ status: 500 })) as Observable<LogEntries>
            );

            store.setFilter(createLogViewerFilter());

            expect(store.status()).toBe(ComponentStatus.ERROR);
            expect(store.entries()).toEqual([]);
        });

        it('should load the newest page again on retry after the first page failed', () => {
            answers(
                throwError(() => new HttpErrorResponse({ status: 500 })) as Observable<LogEntries>
            );
            store.setFilter(createLogViewerFilter({ follow: false }));
            answers(OPEN_PAGE);

            store.retry();

            expect(paging(1)).toEqual({ after: -1, limit: LOG_VIEWER_PAGE_SIZE });
            expect(store.status()).toBe(ComponentStatus.LOADED);
            expect(store.entries().map((entry: LogEntry) => entry.seq)).toEqual([
                18_001, 18_002, 18_003
            ]);
        });

        it('should hand a 401 to the shared error handler, which sends the user to sign in', () => {
            const unauthorized = new HttpErrorResponse({ status: 401 });
            answers(throwError(() => unauthorized) as Observable<LogEntries>);

            store.setFilter(createLogViewerFilter());

            expect(httpErrorManager.handle).toHaveBeenCalledWith(unauthorized);
        });
    });

    describe('all nodes', () => {
        const CLUSTER_PAGE = createLogEntries({
            entries: [
                { ...createLogEntryRange(5, 1)[0], serverId: 'a', nodeName: 'node-1' },
                { ...createLogEntryRange(9, 1)[0], serverId: 'b', nodeName: 'node-2' }
            ],
            skipped: 40,
            cursor: 0,
            cursors: { a: 5, b: 9 },
            nodes: [
                { serverId: 'a', name: 'node-1', self: true, answer: 'ANSWERED' },
                { serverId: 'b', name: 'node-2', self: false, answer: 'ANSWERED' },
                { serverId: 'c', name: 'node-3', self: false, answer: 'NOT_ANSWERING' }
            ]
        });

        function openAll(): void {
            answers(CLUSTER_PAGE);
            store.setFilter(createLogViewerFilter({ nodes: 'all' }));
        }

        it('should poll every node from its own cursor', () => {
            openAll();
            answers(createLogEntries({ entries: [], cursor: 0, cursors: { a: 6, b: 9 } }));

            vi.advanceTimersByTime(LOG_VIEWER_POLL_MS);
            vi.advanceTimersByTime(LOG_VIEWER_POLL_MS);

            expect(paging(0)).toEqual({ after: -1, limit: LOG_VIEWER_PAGE_SIZE });
            expect(paging(1)).toEqual({ after: { a: 5, b: 9 }, limit: LOG_VIEWER_PAGE_SIZE });
            expect(paging(2)).toEqual({ after: { a: 6, b: 9 }, limit: LOG_VIEWER_PAGE_SIZE });
        });

        it('should list the nodes that did not answer', () => {
            openAll();

            expect(store.unansweredNodes()).toEqual([
                { serverId: 'c', name: 'node-3', self: false, answer: 'NOT_ANSWERING' }
            ]);
        });

        it('should offer no older page, which needs one node', () => {
            openAll();

            expect(store.hasOlder()).toBe(false);
        });

        it('should start over from every node newest page when a node was reset', () => {
            openAll();
            answers(createLogEntries({ entries: [], cursor: 0, cursors: { a: 1 }, reset: true }));

            vi.advanceTimersByTime(LOG_VIEWER_POLL_MS);

            expect(paging(2)).toEqual({ after: -1, limit: LOG_VIEWER_PAGE_SIZE });
        });

        /** An entry of node `a` or `b`, `second` seconds after the first mocked one. */
        function entryOf(serverId: 'a' | 'b' | 'c', seq: number, second: number): LogEntry {
            return createLogEntry({
                seq,
                timestamp: LOG_T0 + second * 1000,
                serverId,
                nodeName: `node-${serverId.charCodeAt(0) - 96}`
            });
        }

        const keys = () => store.entries().map((entry: LogEntry) => logEntryKey(entry));

        it('should keep the cursor of a node that missed a poll', () => {
            openAll();
            answers(createLogEntries({ entries: [], cursors: { a: 6 } }));

            vi.advanceTimersByTime(LOG_VIEWER_POLL_MS);
            vi.advanceTimersByTime(LOG_VIEWER_POLL_MS);

            expect(paging(2)).toEqual({ after: { a: 6, b: 9 }, limit: LOG_VIEWER_PAGE_SIZE });
        });

        it('should put entries that arrive late in time order, without repeating any', () => {
            answers(
                createLogEntries({
                    entries: [entryOf('a', 1, 10), entryOf('a', 2, 30)],
                    cursors: { a: 2 }
                }),
                createLogEntries({
                    // Node b was silent until now; its entries are older than some shown.
                    entries: [entryOf('b', 1, 20), entryOf('a', 2, 30), entryOf('b', 2, 40)],
                    cursors: { a: 2, b: 2 }
                })
            );
            store.setFilter(createLogViewerFilter({ nodes: 'all' }));

            vi.advanceTimersByTime(LOG_VIEWER_POLL_MS);

            expect(keys()).toEqual(['a:1', 'b:1', 'a:2', 'b:2']);
        });

        it('should start over when a node started capturing at a new time, even after missing a poll', () => {
            const node = (serverId: string, capturingSince: number) => ({
                serverId,
                name: serverId,
                self: serverId === 'a',
                answer: 'ANSWERED' as const,
                capturingSince
            });
            answers(
                createLogEntries({
                    cursors: { a: 5, b: 9 },
                    nodes: [node('a', 100), node('b', 200)]
                }),
                createLogEntries({ entries: [], cursors: { a: 5 }, nodes: [node('a', 100)] }),
                createLogEntries({
                    entries: [],
                    cursors: { a: 5, b: 50 },
                    nodes: [node('a', 100), node('b', 300)]
                })
            );
            store.setFilter(createLogViewerFilter({ nodes: 'all' }));

            vi.advanceTimersByTime(LOG_VIEWER_POLL_MS);
            expect(getLogs).toHaveBeenCalledTimes(2);
            vi.advanceTimersByTime(LOG_VIEWER_POLL_MS);

            expect(getLogs).toHaveBeenCalledTimes(4);
            expect(paging(3)).toEqual({ after: -1, limit: LOG_VIEWER_PAGE_SIZE });
        });

        it('should not shorten the list because a node did not answer', () => {
            answers(
                createLogEntries({
                    entries: [entryOf('a', 1, 1), entryOf('b', 1, 2)],
                    cursors: { a: 1, b: 1 },
                    nodes: [capNode('a', 1), capNode('b', 1)],
                    maxEntries: 2
                }),
                createLogEntries({
                    entries: [entryOf('a', 2, 3)],
                    cursors: { a: 2 },
                    nodes: [capNode('a', 1), capNode('b', null)],
                    maxEntries: 1
                })
            );
            store.setFilter(createLogViewerFilter({ nodes: 'all' }));

            vi.advanceTimersByTime(LOG_VIEWER_POLL_MS);

            expect(keys()).toEqual(['b:1', 'a:2']);
        });

        /** A running node's part of an all-nodes answer; silent when it has no capacity. */
        const capNode = (serverId: 'a' | 'b' | 'c', maxEntries: number | null) => ({
            serverId,
            name: serverId,
            self: serverId === 'a',
            answer: maxEntries === null ? ('NOT_ANSWERING' as const) : ('ANSWERED' as const),
            maxEntries
        });

        it('should keep every node up to its own capacity when nodes answer together, then alone, then together', () => {
            answers(
                createLogEntries({
                    entries: [
                        entryOf('a', 1, 1),
                        entryOf('a', 2, 2),
                        ...[1, 2, 3, 4, 5].map((seq) => entryOf('b', seq, 2 + seq))
                    ],
                    cursors: { a: 2, b: 5 },
                    nodes: [capNode('a', 2), capNode('b', 5)],
                    maxEntries: 7
                }),
                createLogEntries({
                    entries: [entryOf('a', 3, 8)],
                    cursors: { a: 3 },
                    nodes: [capNode('a', 2), capNode('b', null)],
                    maxEntries: 2
                }),
                createLogEntries({
                    entries: [entryOf('a', 4, 9), entryOf('b', 6, 10)],
                    cursors: { a: 4, b: 6 },
                    nodes: [capNode('a', 2), capNode('b', 5)],
                    maxEntries: 7
                })
            );
            store.setFilter(createLogViewerFilter({ nodes: 'all' }));

            vi.advanceTimersByTime(LOG_VIEWER_POLL_MS);
            expect(store.entries().length).toBe(7);
            vi.advanceTimersByTime(LOG_VIEWER_POLL_MS);

            expect(store.entries().length).toBe(7);
            expect(keys()).toContain('a:4');
            expect(keys()).toContain('b:6');
        });

        it('should add the capacity of a node that answers for the first time beside a known one', () => {
            answers(
                createLogEntries({
                    entries: [entryOf('a', 1, 1), entryOf('a', 2, 2)],
                    cursors: { a: 2 },
                    nodes: [capNode('a', 2), capNode('b', null)],
                    maxEntries: 2
                }),
                createLogEntries({
                    entries: [1, 2, 3, 4, 5].map((seq) => entryOf('b', seq, 2 + seq)),
                    cursors: { a: 2, b: 5 },
                    nodes: [capNode('a', 2), capNode('b', 5)],
                    maxEntries: 7
                })
            );
            store.setFilter(createLogViewerFilter({ nodes: 'all' }));

            vi.advanceTimersByTime(LOG_VIEWER_POLL_MS);

            expect(keys()).toEqual(['a:1', 'a:2', 'b:1', 'b:2', 'b:3', 'b:4', 'b:5']);
        });

        it('should keep the capacities of the nodes while a reload that a restart started has not answered', () => {
            const started = (serverId: 'a' | 'b', capturingSince: number, maxEntries: number) => ({
                ...capNode(serverId, maxEntries),
                capturingSince
            });
            answers(
                createLogEntries({
                    entries: [
                        entryOf('a', 1, 1),
                        entryOf('a', 2, 2),
                        ...[1, 2, 3].map((seq) => entryOf('b', seq, 2 + seq))
                    ],
                    cursors: { a: 2, b: 3 },
                    nodes: [started('a', 100, 2), started('b', 200, 3)],
                    maxEntries: 5
                }),
                // Node b restarted: the store reloads, and the reload fails.
                createLogEntries({
                    entries: [],
                    cursors: { a: 2, b: 3 },
                    nodes: [started('a', 100, 2), started('b', 300, 3)],
                    maxEntries: 5
                }),
                throwError(() => new HttpErrorResponse({ status: 500 })),
                // The next poll: only node a answers.
                createLogEntries({
                    entries: [entryOf('a', 3, 9)],
                    cursors: { a: 3 },
                    nodes: [started('a', 100, 2), capNode('b', null)],
                    maxEntries: 2
                })
            );
            store.setFilter(createLogViewerFilter({ nodes: 'all' }));

            vi.advanceTimersByTime(LOG_VIEWER_POLL_MS);
            vi.advanceTimersByTime(LOG_VIEWER_POLL_MS);

            expect(getLogs).toHaveBeenCalledTimes(4);
            expect(store.entries().length).toBe(5);
        });

        it('should stop counting the capacity of a node that is no longer running', () => {
            answers(
                createLogEntries({
                    entries: [
                        entryOf('a', 1, 1),
                        entryOf('a', 2, 2),
                        ...[1, 2, 3].map((seq) => entryOf('b', seq, 2 + seq)),
                        ...[1, 2, 3].map((seq) => entryOf('c', seq, 5 + seq))
                    ],
                    cursors: { a: 2, b: 3, c: 3 },
                    nodes: [capNode('a', 2), capNode('b', 3), capNode('c', 3)],
                    maxEntries: 8
                }),
                createLogEntries({
                    entries: [entryOf('a', 3, 9)],
                    cursors: { a: 3, b: 3 },
                    nodes: [capNode('a', 2), capNode('b', 3)],
                    maxEntries: 5
                })
            );
            store.setFilter(createLogViewerFilter({ nodes: 'all' }));

            vi.advanceTimersByTime(LOG_VIEWER_POLL_MS);

            expect(store.entries().length).toBe(5);
        });

        it('should not count what a node answering for the first time holds as skipped', () => {
            const node = (serverId: string, matched: number) => ({
                serverId,
                name: serverId,
                self: serverId === 'a',
                answer: 'ANSWERED' as const,
                matched
            });
            answers(
                createLogEntries({ entries: [entryOf('a', 1, 10)], cursors: { a: 1 } }),
                createLogEntries({
                    entries: [entryOf('a', 2, 30), entryOf('b', 5000, 20)],
                    // Three of node a's new matches were left out, and 2,999 older ones of node b.
                    skipped: 3 + 2999,
                    cursors: { a: 2, b: 5000 },
                    nodes: [node('a', 100), node('b', 3000)]
                })
            );
            store.setFilter(createLogViewerFilter({ nodes: 'all' }));

            vi.advanceTimersByTime(LOG_VIEWER_POLL_MS);

            expect(store.skipped()).toBe(3);
        });

        it('should forget the unanswered nodes when going back to this node', () => {
            openAll();
            store.setFilter(createLogViewerFilter());

            expect(store.unansweredNodes()).toEqual([]);
        });
    });
});
