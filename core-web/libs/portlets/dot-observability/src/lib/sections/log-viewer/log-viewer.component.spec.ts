import {
    byTestId,
    createRoutingFactory,
    mockProvider,
    SpectatorRouting
} from '@openng/spectator/vitest';
import { vi } from 'vitest';

import { Router } from '@angular/router';

import { DotMessageService } from '@dotcms/data-access';
import { LoginService } from '@dotcms/dotcms-js';
import { ComponentStatus } from '@dotcms/dotcms-models';

import { DotLogFilterBarComponent } from './filter-bar/log-filter-bar.component';
import { DotObservabilityLogViewerComponent } from './log-viewer.component';
import { LogViewerStore } from './log-viewer.store';

import { dotObservabilityRoutes } from '../../lib.routes';
import { OBSERVABILITY_SECTIONS } from '../../models/observability.models';
import { DotObservabilityLogsService } from '../../services/dot-observability-logs.service';
import {
    createLogViewerStoreMock,
    LogViewerStoreMock,
    setLoadedLogs
} from '../../testing/log-viewer-store.mock';
import {
    createLogEntries,
    createLogEntryRange,
    createLogViewerFilter,
    LOG_T0
} from '../../testing/log-viewer.mocks';
import { createObservabilityMessageService } from '../../testing/observability-messages.mock';

const DOWNLOAD_URL = '/api/v1/observability/logs/download?nodes=this&tz=Europe%2FParis';

describe('DotObservabilityLogViewerComponent', () => {
    let spectator: SpectatorRouting<DotObservabilityLogViewerComponent>;
    let store: LogViewerStoreMock;
    let router: Router;
    const sizes: Array<[string, PropertyDescriptor | undefined]> = [];

    const createComponent = createRoutingFactory({
        component: DotObservabilityLogViewerComponent,
        detectChanges: false,
        componentProviders: [{ provide: LogViewerStore, useFactory: () => store }],
        providers: [
            mockProvider(DotObservabilityLogsService, {
                downloadUrl: vi.fn().mockReturnValue(DOWNLOAD_URL)
            }),
            mockProvider(LoginService, { currentUserLanguageId: 'en_US' }),
            { provide: DotMessageService, useFactory: createObservabilityMessageService }
        ]
    });

    function text(testId: string): string {
        return spectator.query(byTestId(testId))?.textContent?.replace(/\s+/g, ' ').trim() ?? '';
    }

    function setUp(queryParams: Record<string, string> = {}): void {
        spectator = createComponent({ queryParams });
        router = spectator.inject(Router);
        spectator.detectChanges();
    }

    beforeEach(() => {
        // jsdom has no layout; give the virtual scroller a viewport so it renders rows.
        for (const property of ['offsetHeight', 'clientHeight', 'offsetWidth', 'clientWidth']) {
            sizes.push([
                property,
                Object.getOwnPropertyDescriptor(HTMLElement.prototype, property)
            ]);
            Object.defineProperty(HTMLElement.prototype, property, {
                configurable: true,
                get: () => 800
            });
        }
        store = createLogViewerStoreMock();
    });

    afterEach(() => {
        for (const [property, descriptor] of sizes.splice(0)) {
            if (descriptor) {
                Object.defineProperty(HTMLElement.prototype, property, descriptor);
            }
        }
    });

    describe('section registration', () => {
        it('should be the logs route of the shell, listed after Health', () => {
            const children = dotObservabilityRoutes[0].children ?? [];
            const ids = OBSERVABILITY_SECTIONS.map((section) => section.id);

            expect(children.find((route) => route.path === 'logs')?.component).toBe(
                DotObservabilityLogViewerComponent
            );
            expect(ids.indexOf('logs')).toBeGreaterThan(ids.indexOf('health'));
        });
    });

    describe('address', () => {
        it('should load the filters the address holds', () => {
            setUp({ level: 'WARN', names: 'com.dotcms.auth', follow: 'false' });

            expect(store.setFilter).toHaveBeenLastCalledWith(
                createLogViewerFilter({
                    level: 'WARN',
                    names: ['com.dotcms.auth'],
                    follow: false
                })
            );
        });

        it('should load again when the address changes', () => {
            setUp();

            spectator.setRouteQueryParam('text', 'denied');

            expect(store.setFilter).toHaveBeenLastCalledWith(
                createLogViewerFilter({ text: 'denied' })
            );
        });

        it('should pause, without loading again, when only following is turned off in the address', () => {
            setUp();
            store.setFilter.mockClear();

            spectator.setRouteQueryParam('follow', 'false');

            expect(store.pause).toHaveBeenCalled();
            expect(store.setFilter).not.toHaveBeenCalled();
        });

        it('should resume, without loading again, when only following is turned on in the address', () => {
            setUp({ follow: 'false' });
            store.following.set(false);
            store.setFilter.mockClear();

            spectator.setRouteQueryParam('follow', 'true');

            expect(store.resume).toHaveBeenCalled();
            expect(store.setFilter).not.toHaveBeenCalled();
        });

        it('should put a filter change in the address without a history entry', () => {
            setUp();
            const filter = createLogViewerFilter({ level: 'ERROR' });

            spectator.query(DotLogFilterBarComponent)?.filterChange.emit(filter);

            expect(router.navigate).toHaveBeenCalledWith(
                [],
                expect.objectContaining({ queryParams: { level: 'ERROR' }, replaceUrl: true })
            );
        });
    });

    describe('buffer state (always shown)', () => {
        beforeEach(() => {
            setLoadedLogs(
                store,
                createLogEntries({
                    entries: createLogEntryRange(1, 3),
                    matched: 412,
                    heldEntries: 21_183,
                    earliestTimestamp: LOG_T0
                })
            );
            setUp();
        });

        it('should state how many entries are held and the time of the earliest', () => {
            expect(text('log-viewer-held')).toContain('21,183');
            expect(
                spectator.query(byTestId('log-viewer-held'))?.querySelector('time')
            ).toHaveAttribute('datetime', new Date(LOG_T0).toISOString());
        });

        it('should state the counts in German for a German user after a reload', () => {
            spectator.inject(LoginService).currentUserLanguageId = 'de_DE';
            setLoadedLogs(
                store,
                createLogEntries({
                    entries: createLogEntryRange(1, 3),
                    matched: 1_412,
                    heldEntries: 21_183,
                    earliestTimestamp: LOG_T0
                })
            );
            spectator.detectChanges();

            expect(text('log-viewer-held')).toContain('21.183');
            expect(text('log-viewer-matched')).toBe('1.412 matching entries');
        });

        it('should say that nothing is held instead of naming a time that does not exist', () => {
            setLoadedLogs(
                store,
                createLogEntries({ entries: [], heldEntries: 0, earliestTimestamp: null })
            );
            spectator.detectChanges();

            expect(spectator.query(byTestId('log-viewer-held'))?.textContent?.trim()).toBe(
                'No entries are held yet.'
            );
        });

        it('should state no count before the first answer', () => {
            store.status.set(ComponentStatus.LOADING);
            spectator.detectChanges();

            expect(spectator.query(byTestId('log-viewer-held'))).not.toExist();
        });

        it('should state how many entries match', () => {
            expect(text('log-viewer-matched')).toBe('412 matching entries');
        });

        it('should say nothing about entries not held when every entry was held', () => {
            expect(spectator.query(byTestId('log-viewer-not-held'))).toBeNull();
        });

        it('should say how many entries were not held and when', () => {
            store.notHeld.set({ count: 3, first: LOG_T0, last: LOG_T0 + 5000 });
            spectator.detectChanges();

            expect(text('log-viewer-not-held')).toContain('3');
            expect(
                spectator.query(byTestId('log-viewer-not-held'))?.querySelectorAll('time')
            ).toHaveLength(2);
        });
    });

    describe('level notes', () => {
        it('should explain that entries more detailed than a logger writes are not written', () => {
            setLoadedLogs(
                store,
                createLogEntries({
                    levelNotes: [{ name: 'com.dotcms.auth', effectiveLevel: 'INFO' }]
                })
            );
            setUp({ level: 'DEBUG', names: 'com.dotcms.auth' });

            const note = text('log-viewer-level-note');
            expect(note).toContain('com.dotcms.auth');
            expect(note).toContain('INFO');
        });

        it('should call the root logger what the Logging section calls it', () => {
            setLoadedLogs(
                store,
                createLogEntries({ levelNotes: [{ name: 'ROOT', effectiveLevel: 'INFO' }] })
            );
            setUp({ level: 'DEBUG' });

            expect(text('log-viewer-level-note')).toContain('Root logger writes INFO');
        });
    });

    describe('following', () => {
        beforeEach(() => {
            setLoadedLogs(store, createLogEntries());
        });

        it('should state how many entries were skipped and missed', () => {
            store.skipped.set(5);
            store.missed.set(2);
            setUp();

            expect(text('log-viewer-skipped')).toContain('5');
            expect(text('log-viewer-missed')).toContain('2');
        });

        it('should show no skipped notice when nothing was skipped', () => {
            setUp();

            expect(spectator.query(byTestId('log-viewer-skipped'))).toBeNull();
            expect(spectator.query(byTestId('log-viewer-missed'))).toBeNull();
        });

        it('should pause, and record it in the address', () => {
            setUp();
            const button = spectator.query(byTestId('log-viewer-follow'));
            expect(button).toHaveText('Pause');

            spectator.click(button?.querySelector('button') ?? (button as HTMLElement));

            expect(store.pause).toHaveBeenCalled();
            expect(router.navigate).toHaveBeenCalledWith(
                [],
                expect.objectContaining({ queryParams: { follow: 'false' }, replaceUrl: true })
            );
        });

        it('should resume, and take the pause out of the address', () => {
            store.following.set(false);
            setUp({ follow: 'false' });
            const button = spectator.query(byTestId('log-viewer-follow'));
            expect(button).toHaveText('Follow');

            spectator.click(button?.querySelector('button') ?? (button as HTMLElement));

            expect(store.resume).toHaveBeenCalled();
            expect(router.navigate).toHaveBeenCalledWith(
                [],
                expect.objectContaining({ queryParams: {}, replaceUrl: true })
            );
        });
    });

    describe('download', () => {
        it('should link to the server-side download with the filters and the browser time zone', () => {
            setLoadedLogs(store, createLogEntries());
            setUp({ level: 'ERROR' });
            const service = spectator.inject(DotObservabilityLogsService);

            const link = spectator.query(byTestId('log-viewer-download'));

            expect(service.downloadUrl).toHaveBeenCalledWith(
                createLogViewerFilter({ level: 'ERROR' }),
                Intl.DateTimeFormat().resolvedOptions().timeZone
            );
            expect(
                link?.getAttribute('href') ?? link?.querySelector('a')?.getAttribute('href')
            ).toBe(DOWNLOAD_URL);
        });
    });

    describe('entry detail', () => {
        it('should open with Enter on a row and give focus back to that row on Escape', () => {
            setLoadedLogs(store, createLogEntries({ entries: createLogEntryRange(1, 3) }));
            setUp();
            const row = spectator.queryAll<HTMLElement>(byTestId('log-entry-row'))[1];
            row.focus();

            spectator.dispatchKeyboardEvent(row, 'keydown', 'Enter');
            spectator.detectChanges();

            const detail = spectator.query(byTestId('log-entry-detail')) as HTMLElement;
            expect(detail).not.toBeNull();
            expect(detail.textContent).toContain('entry 2');

            // Escape goes wherever focus is, as it does for a keyboard user.
            spectator.dispatchKeyboardEvent(
                document.activeElement as HTMLElement,
                'keydown',
                'Escape'
            );
            spectator.detectChanges();

            expect(spectator.query(byTestId('log-entry-detail'))).toBeNull();
            expect(document.activeElement).toBe(spectator.queryAll(byTestId('log-entry-row'))[1]);
        });
    });

    describe('states', () => {
        it('should show the loading state', () => {
            setUp();

            expect(spectator.query(byTestId('log-viewer-loading'))).not.toBeNull();
        });

        it('should show the error state when nothing could be loaded', () => {
            store.status.set(ComponentStatus.ERROR);
            setUp();

            expect(spectator.query(byTestId('log-viewer-error'))).not.toBeNull();
        });

        it('should load again when Retry is chosen in the error state', () => {
            store.status.set(ComponentStatus.ERROR);
            setUp();

            spectator.click(spectator.query(byTestId('log-viewer-retry')) as HTMLElement);

            expect(store.retry).toHaveBeenCalled();
        });

        it('should say when no entry matches', () => {
            setLoadedLogs(store, createLogEntries({ entries: [], matched: 0 }));
            setUp();

            expect(spectator.query(byTestId('log-viewer-empty'))).not.toBeNull();
        });

        it('should keep the entries and say they are out of date when a refresh failed', () => {
            setLoadedLogs(store, createLogEntries({ entries: createLogEntryRange(1, 2) }));
            store.stale.set(true);
            store.lastGoodAt.set(LOG_T0);
            setUp();

            expect(spectator.query(byTestId('log-viewer-stale'))).not.toBeNull();
            expect(spectator.queryAll(byTestId('log-entry-row'))).toHaveLength(2);
        });
    });

    describe('all nodes', () => {
        it('should label entries with their node and name the nodes that did not answer', () => {
            store.filter.set(createLogViewerFilter({ nodes: 'all' }));
            store.unansweredNodes.set([
                { serverId: 'c', name: 'node-3', self: false, answer: 'NOT_ANSWERING' }
            ]);
            setLoadedLogs(store, createLogEntries());
            setUp({ nodes: 'all' });

            expect(text('log-viewer-unanswered')).toContain('node-3');
            expect(spectator.query(byTestId('log-entry-node-header'))).toExist();
        });

        it('should keep the choice of all nodes in the address', () => {
            setUp({ nodes: 'all' });

            expect(store.setFilter).toHaveBeenCalledWith(expect.objectContaining({ nodes: 'all' }));
        });
    });
});
