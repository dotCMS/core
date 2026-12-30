import {
    byTestId,
    createComponentFactory,
    mockProvider,
    Spectator
} from '@openng/spectator/vitest';
import { vi } from 'vitest';

import { DotMessageService } from '@dotcms/data-access';
import { LoginService } from '@dotcms/dotcms-js';
import { ComponentStatus } from '@dotcms/dotcms-models';

import { DotObservabilityHealthComponent } from './health.component';

import { ObservabilityStore } from '../../store/observability.store';
import { createObservabilityMessageService } from '../../testing/observability-messages.mock';
import {
    createObservabilityStoreMock,
    ObservabilityStoreMock,
    setLoadedHealth
} from '../../testing/observability-store.mock';
import {
    createDegradedSearchCheck,
    createHealth,
    createHealthCheck,
    createOverallHealth,
    createSwitchedOffCheck
} from '../../testing/observability.mocks';

describe('DotObservabilityHealthComponent', () => {
    let spectator: Spectator<DotObservabilityHealthComponent>;
    let store: ObservabilityStoreMock;

    const createComponent = createComponentFactory({
        component: DotObservabilityHealthComponent,
        detectChanges: false,
        providers: [
            // as after a page reload: only the signed-in user's language is known
            mockProvider(LoginService, { currentUserLanguageId: 'en_US' }),
            { provide: DotMessageService, useFactory: createObservabilityMessageService }
        ]
    });

    /** Server order: DOWN, DEGRADED, UNKNOWN, UP, SWITCHED_OFF, then name. */
    const CHECKS = [
        createDegradedSearchCheck(),
        createHealthCheck({
            name: 'database',
            liveness: true,
            readiness: true,
            toleranceEnabled: true,
            toleranceSeconds: 30,
            maxConsecutiveFailures: 3
        }),
        createHealthCheck({ name: 'cache', toleranceEnabled: false }),
        createSwitchedOffCheck()
    ];

    function rows(): HTMLElement[] {
        return spectator.queryAll(byTestId('health-check-row'));
    }

    function row(name: string): HTMLElement {
        const found = rows().find((element) =>
            element
                .querySelector('[data-testid="copy-name-technical"]')
                ?.textContent?.includes(name)
        );
        expect(found).toBeDefined();

        return found as HTMLElement;
    }

    function within(element: HTMLElement, testId: string): HTMLElement | null {
        return element.querySelector(`[data-testid="${testId}"]`);
    }

    beforeEach(() => {
        vi.useFakeTimers();
        vi.setSystemTime(new Date('2026-12-09T14:01:00Z'));
        store = createObservabilityStoreMock();
        spectator = createComponent({
            providers: [{ provide: ObservabilityStore, useValue: store }]
        });
    });

    afterEach(() => {
        vi.useRealTimers();
    });

    describe('every check', () => {
        beforeEach(() => {
            // The fixtures ran at 13:59:41, so this is exactly two minutes later.
            vi.setSystemTime(new Date('2026-12-09T14:01:41Z'));
            setLoadedHealth(
                store,
                createHealth({
                    overall: createOverallHealth({ status: 'DEGRADED', attentionCount: 1 }),
                    checks: CHECKS
                })
            );
            spectator.detectChanges();
        });

        it('should list every check, switched-off checks included', () => {
            expect(rows()).toHaveLength(4);
            expect(within(row('threads'), 'health-check-status')).toContainText('Switched off');
        });

        it('should keep the order the server sent', () => {
            const names = rows().map((element) =>
                within(element, 'copy-name-technical')?.textContent?.trim()
            );

            expect(names).toEqual(['elasticsearch', 'database', 'cache', 'threads']);
        });

        it('should show the status in words with its icon', () => {
            const status = within(row('elasticsearch'), 'health-check-status');

            expect(status).toContainText('Degraded');
            expect(status?.querySelector('[data-testid="status-tag-icon"]')).not.toBeNull();
        });

        it('should show the message and the error', () => {
            const search = row('elasticsearch');

            expect(within(search, 'health-check-message')).toHaveText(
                'Search cluster did not answer within 750 ms'
            );
            expect(within(search, 'health-check-error')).toHaveText('connect timed out');
            expect(within(search, 'health-check-error')).toContainText('Error:');
        });

        it('should show the last run and how long it took', () => {
            const search = row('elasticsearch');

            expect(within(search, 'health-check-last-run')).toContainText('2 minutes ago');
            expect(within(search, 'health-check-duration')).toHaveText('752 ms');
        });

        it('should format the duration for the locale', () => {
            setLoadedHealth(
                store,
                createHealth({ checks: [createHealthCheck({ name: 'cache', durationMs: 1500 })] })
            );
            spectator.detectChanges();

            expect(within(row('cache'), 'health-check-duration')).toHaveText('1,500 ms');
        });

        it('should format the duration in German for a German user after a reload', () => {
            spectator.inject(LoginService).currentUserLanguageId = 'de_DE';
            setLoadedHealth(
                store,
                createHealth({ checks: [createHealthCheck({ name: 'cache', durationMs: 1500 })] })
            );
            spectator.detectChanges();

            expect(within(row('cache'), 'health-check-duration')).toHaveText('1.500 ms');
        });

        it('should say "Never" for a check that has not run', () => {
            expect(within(row('threads'), 'health-check-last-run')).toContainText('Never');
        });

        it('should show whether the check counts for readiness and liveness', () => {
            const search = row('elasticsearch');
            const database = row('database');

            expect(within(search, 'health-check-readiness')).toHaveText('Readiness');
            expect(within(search, 'health-check-liveness')).toBeNull();
            expect(within(database, 'health-check-readiness')).toHaveText('Readiness');
            expect(within(database, 'health-check-liveness')).toHaveText('Liveness');
        });

        it('should say when failures are reported as Degraded', () => {
            expect(within(row('elasticsearch'), 'health-check-tolerance')).toHaveText(
                'Failures are reported as Degraded, never Down.'
            );
        });

        it('should build the tolerance explanation from the seconds and the failures in a row', () => {
            expect(within(row('database'), 'health-check-tolerance')).toHaveText(
                'A failure shows as Degraded, then as Down after at most 30 seconds or 3 failed runs in a row.'
            );
        });

        it('should say a failure shows as Down at once when tolerance is off', () => {
            expect(within(row('cache'), 'health-check-tolerance')).toHaveText(
                'A failure shows as Down at once.'
            );
        });

        it('should show the readable name first with the technical name and a copy button', () => {
            const search = row('elasticsearch');

            expect(within(search, 'copy-name-label')).toHaveText('Search cluster');
            expect(within(search, 'copy-name-technical')).toHaveText('elasticsearch');
            expect(within(search, 'copy-name-button')).not.toBeNull();
        });
    });

    describe('order', () => {
        it('should not re-sort what the server sent', () => {
            setLoadedHealth(
                store,
                createHealth({
                    checks: [createHealthCheck({ name: 'database' }), createDegradedSearchCheck()]
                })
            );
            spectator.detectChanges();

            const names = rows().map((element) =>
                within(element, 'copy-name-technical')?.textContent?.trim()
            );
            expect(names).toEqual(['database', 'elasticsearch']);
        });
    });

    describe('filters', () => {
        beforeEach(() => {
            setLoadedHealth(store, createHealth({ checks: CHECKS }));
            spectator.detectChanges();
        });

        it('should filter by technical name', () => {
            spectator.typeInElement('data', byTestId('health-filter-input'));
            spectator.detectChanges();

            expect(rows()).toHaveLength(1);
            expect(within(rows()[0], 'copy-name-technical')).toHaveText('database');
        });

        it('should filter by readable name, ignoring case', () => {
            spectator.typeInElement('SEARCH', byTestId('health-filter-input'));
            spectator.detectChanges();

            expect(rows()).toHaveLength(1);
            expect(within(rows()[0], 'copy-name-technical')).toHaveText('elasticsearch');
        });

        it('should show only the switched-on checks that are not Up with "needs attention only"', () => {
            spectator.click(byTestId('health-attention-only'));
            spectator.detectChanges();

            const names = rows().map((element) =>
                within(element, 'copy-name-technical')?.textContent?.trim()
            );
            expect(names).toEqual(['elasticsearch']);
        });

        it('should say when no check matches', () => {
            spectator.typeInElement('nothing-matches', byTestId('health-filter-input'));
            spectator.detectChanges();

            expect(rows()).toHaveLength(0);
            expect(spectator.query(byTestId('health-no-match'))).toHaveText(
                'No check matches the filter.'
            );
        });
    });

    describe('actions', () => {
        beforeEach(() => {
            setLoadedHealth(store, createHealth({ checks: CHECKS }));
            spectator.detectChanges();
        });

        it('should re-run the checks through the re-run endpoint only', () => {
            spectator.click(byTestId('health-rerun-button'));

            expect(store.rerunHealth).toHaveBeenCalledTimes(1);
            expect(store.refresh).not.toHaveBeenCalled();
        });

        it('should offer a separate, labelled Refresh action', () => {
            const refresh = spectator.query(byTestId('health-refresh-button'));
            const rerun = spectator.query(byTestId('health-rerun-button'));

            expect(refresh).not.toBe(rerun);
            expect(refresh?.getAttribute('aria-label') ?? refresh?.textContent?.trim()).toBe(
                'Refresh'
            );
        });

        it('should make one read-only load on Refresh and never re-run the checks', () => {
            spectator.click(byTestId('health-refresh-button'));

            expect(store.refresh).toHaveBeenCalledTimes(1);
            expect(store.rerunHealth).not.toHaveBeenCalled();
        });

        it('should keep the results on screen and show progress while re-running', () => {
            store.healthRerunning.set(true);
            spectator.detectChanges();

            expect(rows()).toHaveLength(4);
            expect(spectator.query(byTestId('health-rerun-progress'))).toHaveText(
                'Re-running the checks. The results below are from before.'
            );
            expect(spectator.query(byTestId('health-rerun-button'))).toBeDisabled();
        });

        it('should say on screen when the last re-run did not complete', () => {
            // A later read carries no re-run outcome; the note comes from the store
            setLoadedHealth(store, createHealth({ checks: CHECKS }));
            store.healthRerunIncomplete.set(true);
            spectator.detectChanges();

            expect(rows()).toHaveLength(4);
            expect(spectator.query(byTestId('health-rerun-incomplete'))).toHaveText(
                'Some checks were still running when the wait ran out. The results shown are the latest each check has.'
            );
        });

        it('should say the re-run failed, above the results from before', () => {
            setLoadedHealth(store, createHealth({ checks: CHECKS }));
            store.healthRerunFailed.set(true);
            spectator.detectChanges();

            expect(rows()).toHaveLength(4);
            expect(spectator.query(byTestId('health-rerun-failed'))).toHaveText(
                'The checks could not be re-run. The results shown are from before.'
            );
        });

        it('should say the re-run failed before any results have loaded', () => {
            store.healthStatus.set(ComponentStatus.LOADING);
            store.healthRerunFailed.set(true);
            spectator.detectChanges();

            expect(spectator.query(byTestId('health-rerun-failed'))).toExist();
        });

        it('should not say the re-run failed when it did not', () => {
            setLoadedHealth(store, createHealth({ checks: CHECKS }));
            spectator.detectChanges();

            expect(spectator.query(byTestId('health-rerun-failed'))).toBeNull();
        });

        it('should show no re-run note when the last re-run completed', () => {
            setLoadedHealth(store, createHealth({ checks: CHECKS }));
            store.healthRerunIncomplete.set(false);
            spectator.detectChanges();

            expect(spectator.query(byTestId('health-rerun-incomplete'))).toBeNull();
        });
    });

    describe('states', () => {
        it('should show a loading state before the first answer', () => {
            store.healthStatus.set(ComponentStatus.LOADING);
            spectator.detectChanges();

            expect(spectator.query(byTestId('health-loading'))).toExist();
            expect(rows()).toHaveLength(0);
        });

        it('should show an empty state when the node has no checks', () => {
            setLoadedHealth(store, createHealth({ checks: [] }));
            spectator.detectChanges();

            expect(spectator.query(byTestId('health-empty'))).toHaveText(
                'This node has no health checks to show.'
            );
        });

        it('should show an error state when the checks could not be loaded', () => {
            store.healthStatus.set(ComponentStatus.ERROR);
            spectator.detectChanges();

            expect(spectator.query(byTestId('health-error'))).toHaveText(
                'Health checks could not be loaded.'
            );
        });

        it('should keep the rows and say the data is out of date after a failed refresh', () => {
            setLoadedHealth(store, createHealth({ checks: CHECKS }));
            store.healthStale.set(true);
            store.healthLastGoodAt.set(new Date('2026-12-09T14:00:00Z').getTime());
            spectator.detectChanges();

            expect(rows()).toHaveLength(4);
            expect(spectator.query(byTestId('node-line-stale'))).toExist();
        });
    });

    describe('another node', () => {
        it('should offer the node picker', () => {
            spectator.detectChanges();

            expect(spectator.query('dot-observability-node-picker')).toExist();
        });

        it('should not say this node is being re-run under another node results', () => {
            store.healthRerunning.set(true);
            store.selectedNode.set('b');
            spectator.detectChanges();

            expect(spectator.query(byTestId('health-rerun-progress'))).toBeNull();
        });

        it('should not offer a re-run, which runs only this node checks', () => {
            store.selectedNode.set('b');
            spectator.detectChanges();

            expect(spectator.query(byTestId('health-rerun-button'))).toBeNull();
        });

        it('should say that a chosen node is not answering, by name', () => {
            store.nodes.set([
                { serverId: 'a', name: 'node-1', self: true },
                { serverId: 'b', name: 'node-2', self: false }
            ]);
            store.selectedNode.set('b');
            store.healthNodeProblem.set('NOT_ANSWERING');
            spectator.detectChanges();

            expect(spectator.query(byTestId('health-node-problem'))).toHaveText(
                'node-2 is not answering'
            );
            expect(spectator.query(byTestId('health-error'))).toBeNull();
        });
    });
});
