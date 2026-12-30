import {
    byTestId,
    createComponentFactory,
    mockProvider,
    Spectator
} from '@openng/spectator/vitest';
import { vi } from 'vitest';

import { provideNoopAnimations } from '@angular/platform-browser/animations';

import { DotMessageService } from '@dotcms/data-access';
import { LoginService } from '@dotcms/dotcms-js';
import { ComponentStatus } from '@dotcms/dotcms-models';

import { DotObservabilityOverviewComponent } from './overview.component';

import { ObservabilityStore } from '../../store/observability.store';
import { createObservabilityMessageService } from '../../testing/observability-messages.mock';
import {
    createObservabilityStoreMock,
    ObservabilityStoreMock,
    setActiveChanges,
    setLoadedAudit,
    setLoadedHealth,
    setLoadedMetrics,
    setLoadedProfiles
} from '../../testing/observability-store.mock';
import {
    createAudit,
    createAvailableAudit,
    createDegradedHealth,
    createDegradedSearchCheck,
    createHealth,
    createHealthCheck,
    createIndexingProfile,
    createLoggingChange,
    createLogProfile,
    createMetric,
    createMetrics,
    createMissingMetric,
    createOverallHealth,
    createSwitchedOffCheck,
    createSwitchedOffMetrics
} from '../../testing/observability.mocks';

import type { ObservabilityAuditAvailability } from '../../models/observability.models';

describe('DotObservabilityOverviewComponent', () => {
    let spectator: Spectator<DotObservabilityOverviewComponent>;
    let store: ObservabilityStoreMock;

    const createComponent = createComponentFactory({
        component: DotObservabilityOverviewComponent,
        detectChanges: false,
        providers: [
            provideNoopAnimations(),
            mockProvider(LoginService, { currentUserLanguageId: 'en_US' }),
            { provide: DotMessageService, useFactory: createObservabilityMessageService }
        ]
    });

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

    describe('health card, all healthy', () => {
        beforeEach(() => {
            setLoadedHealth(
                store,
                createHealth({
                    overall: createOverallHealth({ status: 'UP', switchedOnCount: 12 })
                })
            );
            spectator.detectChanges();
        });

        it('should say so in one line with the number of checks', () => {
            expect(spectator.query(byTestId('overview-health-summary'))).toHaveText(
                'All 12 checks are healthy'
            );
        });

        it('should state the overall status in words', () => {
            expect(spectator.query(byTestId('overview-health-status'))).toContainText('Up');
        });

        it('should name the node and say when the data was updated', () => {
            const card = spectator.query(byTestId('overview-health'));

            expect(card).toContainText('Node dotcms-node-1');
            expect(card).toContainText('Updated');
        });

        it('should list no checks', () => {
            expect(spectator.queryAll(byTestId('overview-attention-check'))).toHaveLength(0);
        });
    });

    describe('health card, one check degraded', () => {
        beforeEach(() => {
            setLoadedHealth(
                store,
                createDegradedHealth({
                    overall: createOverallHealth({
                        status: 'DEGRADED',
                        switchedOnCount: 12,
                        attentionCount: 1,
                        switchedOffCount: 1
                    }),
                    checks: [
                        createDegradedSearchCheck(),
                        createHealthCheck({ name: 'database' }),
                        createSwitchedOffCheck()
                    ]
                })
            );
            spectator.detectChanges();
        });

        it('should state "Degraded" in words', () => {
            expect(spectator.query(byTestId('overview-health-status'))).toContainText('Degraded');
        });

        it('should say how many checks need attention out of how many', () => {
            expect(spectator.query(byTestId('overview-health-summary'))).toHaveText(
                '1 of 12 checks need attention'
            );
        });

        it('should list only the checks that are not Up, with their message', () => {
            const listed = spectator.queryAll(byTestId('overview-attention-check'));

            expect(listed).toHaveLength(1);
            expect(listed[0]).toContainText('Search cluster');
            expect(listed[0]).toContainText('Degraded');
            expect(listed[0]).toContainText('Search cluster did not answer within 750 ms');
        });

        it('should show the technical name of a listed check with a way to copy it', () => {
            const listed = spectator.queryAll(byTestId('overview-attention-check'));

            expect(listed[0].querySelector('[data-testid="copy-name-technical"]')).toHaveText(
                'elasticsearch'
            );
            expect(listed[0].querySelector('[data-testid="copy-name-button"]')).not.toBeNull();
        });

        it('should not list a switched-off check as needing attention', () => {
            expect(spectator.query(byTestId('overview-health'))).not.toContainText('Threads');
        });
    });

    describe('health card states', () => {
        it('should show its own loading state before the first answer', () => {
            store.health.set(null);
            store.healthStatus.set(ComponentStatus.LOADING);
            spectator.detectChanges();

            expect(spectator.query(byTestId('overview-health-loading'))).toExist();
            expect(spectator.query(byTestId('overview-health-summary'))).not.toExist();
        });

        it('should show its own empty state when the node has no checks', () => {
            setLoadedHealth(
                store,
                createHealth({
                    overall: createOverallHealth({
                        status: 'UNKNOWN',
                        switchedOnCount: 0,
                        attentionCount: 0,
                        switchedOffCount: 0
                    }),
                    checks: []
                })
            );
            spectator.detectChanges();

            expect(spectator.query(byTestId('overview-health-empty'))).toHaveText(
                'This node has no health checks to show.'
            );
        });

        it('should not call the checks healthy when every check is switched off', () => {
            setLoadedHealth(
                store,
                createHealth({
                    overall: createOverallHealth({
                        status: 'UNKNOWN',
                        switchedOnCount: 0,
                        attentionCount: 0,
                        switchedOffCount: 12
                    })
                })
            );
            spectator.detectChanges();

            expect(spectator.query(byTestId('overview-health-summary'))).toHaveText(
                'Every check is switched off.'
            );
        });

        it('should show its own error state when health could not be loaded', () => {
            store.health.set(null);
            store.healthStatus.set(ComponentStatus.ERROR);
            spectator.detectChanges();

            expect(spectator.query(byTestId('overview-health-error'))).toHaveText(
                'Health could not be loaded.'
            );
        });

        it('should keep the data and say it is out of date after a failed refresh', () => {
            setLoadedHealth(store, createHealth());
            store.healthStale.set(true);
            store.healthLastGoodAt.set(new Date('2026-12-09T14:00:00Z').getTime());
            spectator.detectChanges();

            expect(spectator.query(byTestId('overview-health-summary'))).toExist();
            expect(spectator.query(byTestId('overview-health'))).toContainText(
                'This data is out of date'
            );
        });
    });

    describe('audit card', () => {
        beforeEach(() => {
            setLoadedHealth(store, createHealth());
        });

        it('should have its own title', () => {
            setLoadedAudit(store, createAudit());
            spectator.detectChanges();

            expect(spectator.query(byTestId('overview-audit'))).toContainText('Audit stream');
        });

        it('should say the audit stream is not available in this version', () => {
            setLoadedAudit(store, createAudit());
            spectator.detectChanges();

            expect(spectator.query(byTestId('overview-audit-summary'))).toHaveText(
                'The audit stream is not available in this version.'
            );
        });

        it('should summarise the counts in one line', () => {
            setLoadedAudit(store, createAvailableAudit({ dropped: 0, failed: 0 }));
            spectator.detectChanges();

            expect(spectator.query(byTestId('overview-audit-summary'))).toHaveText(
                '18,342 written, 0 dropped, 0 failed'
            );
            expect(spectator.query(byTestId('overview-audit-attention'))).not.toExist();
        });

        it('should use the signed-in language that is set after the card was created', () => {
            spectator.inject(LoginService).currentUserLanguageId = 'de_DE';
            setLoadedAudit(store, createAvailableAudit({ dropped: 0, failed: 0 }));
            spectator.detectChanges();

            expect(spectator.query(byTestId('overview-audit-summary'))).toHaveText(
                '18.342 written, 0 dropped, 0 failed'
            );
        });

        it('should use the signed-in language after a page reload, when the date locale was never set', () => {
            spectator.inject(LoginService).currentUserLanguageId = 'de_DE';
            setLoadedAudit(store, createAvailableAudit({ dropped: 0, failed: 0 }));
            spectator.detectChanges();

            expect(spectator.query(byTestId('overview-audit-summary'))).toHaveText(
                '18.342 written, 0 dropped, 0 failed'
            );
        });

        it.each(['', 'not a locale'])(
            'should fall back to the browser default for the signed-in language "%s"',
            (languageId) => {
                spectator.inject(LoginService).currentUserLanguageId = languageId;
                setLoadedAudit(store, createAvailableAudit({ dropped: 0, failed: 0 }));

                expect(() => spectator.detectChanges()).not.toThrow();
                expect(spectator.query(byTestId('overview-audit-summary'))).toHaveText(
                    `${new Intl.NumberFormat().format(18342)} written, 0 dropped, 0 failed`
                );
            }
        );

        it('should draw attention to a non-zero dropped or failed count', () => {
            setLoadedAudit(store, createAvailableAudit({ dropped: 0, failed: 3 }));
            spectator.detectChanges();

            expect(spectator.query(byTestId('overview-audit-summary'))).toHaveText(
                '18,342 written, 0 dropped, 3 failed'
            );
            expect(spectator.query(byTestId('overview-audit-attention'))).toHaveText(
                'Some audit events were dropped or could not be written, so your monitoring system may be missing them.'
            );
        });

        it('should say the stream is switched off', () => {
            setLoadedAudit(
                store,
                createAvailableAudit({
                    availability: 'SWITCHED_OFF',
                    written: 0,
                    dropped: 0,
                    failed: 0
                })
            );
            spectator.detectChanges();

            expect(spectator.query(byTestId('overview-audit-summary'))).toHaveText(
                'The audit stream is switched off on this node.'
            );
        });

        it('should say the counts were not reported rather than show a missing one as 0', () => {
            setLoadedAudit(store, createAvailableAudit({ dropped: null }));
            spectator.detectChanges();

            expect(spectator.query(byTestId('overview-audit-summary'))).toHaveText(
                'The audit stream did not report its counts.'
            );
        });

        it('should treat an availability it does not know as not reported', () => {
            setLoadedAudit(
                store,
                createAvailableAudit({
                    availability: 'PAUSED' as unknown as ObservabilityAuditAvailability
                })
            );
            spectator.detectChanges();

            expect(spectator.query(byTestId('overview-audit-summary'))).toHaveText(
                'The audit stream did not report its counts.'
            );
        });

        it('should say the stream did not report its counts', () => {
            setLoadedAudit(store, createAudit({ availability: 'NOT_REPORTED' }));
            spectator.detectChanges();

            expect(spectator.query(byTestId('overview-audit-summary'))).toHaveText(
                'The audit stream did not report its counts.'
            );
        });

        it('should show its own loading state before the first answer', () => {
            store.audit.set(null);
            store.auditStatus.set(ComponentStatus.LOADING);
            spectator.detectChanges();

            expect(spectator.query(byTestId('overview-audit-loading'))).toExist();
            expect(spectator.query(byTestId('overview-health-summary'))).toExist();
        });

        it('should show its own error state without hiding the health card', () => {
            store.audit.set(null);
            store.auditStatus.set(ComponentStatus.ERROR);
            spectator.detectChanges();

            expect(spectator.query(byTestId('overview-audit-error'))).toHaveText(
                'The audit stream could not be loaded.'
            );
            expect(spectator.query(byTestId('overview-health-summary'))).toExist();
        });

        it('should say the counts are out of date after a failed refresh', () => {
            setLoadedAudit(store, createAvailableAudit());
            store.auditStale.set(true);
            store.auditLastGoodAt.set(new Date('2026-12-09T14:00:00Z').getTime());
            spectator.detectChanges();

            expect(spectator.query(byTestId('overview-audit'))).toContainText(
                'This data is out of date'
            );
        });
    });

    describe('refresh', () => {
        beforeEach(() => {
            setLoadedHealth(store, createHealth());
            spectator.detectChanges();
        });

        it('should offer a labelled Refresh action', () => {
            const button = spectator.query(byTestId('overview-refresh-button'));
            const name = button?.getAttribute('aria-label') ?? button?.textContent?.trim();

            expect(name).toBe('Refresh');
        });

        it('should make one read-only load and never re-run the checks', () => {
            spectator.click(byTestId('overview-refresh-button'));

            expect(store.refresh).toHaveBeenCalledTimes(1);
            expect(store.rerunHealth).not.toHaveBeenCalled();
        });
    });

    describe('logging card', () => {
        beforeEach(() => {
            setLoadedHealth(store, createHealth());
        });

        it('should leave announcing a load failure to the logging banner', () => {
            store.loggingActiveStatus.set(ComponentStatus.ERROR);
            spectator.detectChanges();

            expect(
                spectator.query(byTestId('overview-logging'))?.querySelector('[role="alert"]')
            ).toBeNull();
        });

        it('should say when no logging change is in effect', () => {
            setActiveChanges(store, []);
            spectator.detectChanges();

            expect(spectator.query(byTestId('overview-logging-summary'))).toHaveText(
                'No logging changes are in effect.'
            );
        });

        it('should not say that nothing is in effect before the first answer', () => {
            store.loggingActiveStatus.set(ComponentStatus.LOADING);
            spectator.detectChanges();

            expect(spectator.query(byTestId('overview-logging-loading'))).toHaveAttribute(
                'role',
                'status'
            );
            expect(spectator.query(byTestId('overview-logging-summary'))).not.toExist();
        });

        it('should not say that nothing is in effect when the changes could not be loaded', () => {
            store.loggingActiveStatus.set(ComponentStatus.ERROR);
            spectator.detectChanges();

            expect(spectator.query(byTestId('overview-logging-error'))).toContainText(
                'Active logging changes could not be loaded.'
            );
            expect(spectator.query(byTestId('overview-logging-summary'))).not.toExist();
        });

        it('should say that "no changes" is out of date when the last refresh failed', () => {
            setActiveChanges(store, []);
            store.loggingActiveStale.set(true);
            store.loggingActiveUpdatedAt.set('2026-12-09T14:50:00Z');
            spectator.detectChanges();

            const stale = spectator.query(byTestId('overview-logging-stale'));
            expect(stale).toContainText('The active logging changes are out of date');
            expect(stale?.querySelector('time')).toExist();
        });

        it('should leave the out-of-date message to the notice while changes are listed there', () => {
            setActiveChanges(store, [createLoggingChange()]);
            store.loggingActiveStale.set(true);
            spectator.detectChanges();

            expect(spectator.query(byTestId('overview-logging-stale'))).not.toExist();
        });

        it('should count one change in effect and name its area', () => {
            setActiveChanges(store, [createLoggingChange()]);
            spectator.detectChanges();

            expect(spectator.query(byTestId('overview-logging-summary'))).toHaveText(
                '1 logging change is in effect.'
            );
            expect(spectator.query(byTestId('overview-logging'))).toContainText(
                'Sign-in and authentication'
            );
        });

        it('should count several changes in effect', () => {
            setActiveChanges(store, [
                createLoggingChange(),
                createLoggingChange({ changeId: 'c-2', profileId: 'indexing' })
            ]);
            spectator.detectChanges();

            expect(spectator.query(byTestId('overview-logging-summary'))).toHaveText(
                '2 logging changes are in effect.'
            );
        });

        it('should open the profile dialog from "Turn on a log profile"', () => {
            setLoadedProfiles(store, [createLogProfile(), createIndexingProfile()]);
            setActiveChanges(store, []);
            spectator.detectChanges();

            const button = spectator.query(byTestId('overview-turn-on-profile'));
            expect(button).toHaveText('Turn on a log profile');

            spectator.click(button as HTMLElement);
            spectator.detectChanges();

            expect(spectator.query(byTestId('profile-dialog'), { root: true })).toExist();
            expect(
                spectator.query(byTestId('profile-dialog-option-sign-in'), { root: true })
            ).toExist();
        });

        it('should keep the logging card when health fails to load', () => {
            store.health.set(null);
            store.healthStatus.set(ComponentStatus.ERROR);
            setActiveChanges(store, [createLoggingChange()]);
            spectator.detectChanges();

            expect(spectator.query(byTestId('overview-health-error'))).toExist();
            expect(spectator.query(byTestId('overview-logging-summary'))).toExist();
        });
    });

    /** FR-006: the headline figures, following FR-013 (never 0 for a missing value). */
    describe('key figures card', () => {
        function headlineFigures(): HTMLElement[] {
            return spectator.queryAll(byTestId('overview-metric'));
        }

        function headlineLabels(): (string | undefined)[] {
            return headlineFigures().map((element) =>
                element.querySelector('[data-testid="metric-label"]')?.textContent?.trim()
            );
        }

        beforeEach(() => {
            setLoadedHealth(store, createHealth());
        });

        it('should show only the headline figures, in the order the node gave them', () => {
            setLoadedMetrics(store, createMetrics());
            spectator.detectChanges();

            expect(headlineLabels()).toEqual([
                'Database connections in use',
                'Requests per minute',
                'Server errors',
                'Search cluster state'
            ]);
        });

        it('should show each headline figure with its unit and period', () => {
            setLoadedMetrics(store, createMetrics());
            spectator.detectChanges();

            const rate = headlineFigures()[1];
            expect(rate).toContainText('604.2 per minute');
            expect(rate).toContainText('Last 62 seconds');
        });

        it('should say a headline figure is not reported, never 0', () => {
            setLoadedMetrics(
                store,
                createMetrics({
                    metrics: [
                        createMissingMetric('NOT_REPORTED', {
                            key: 'memory.heap.usedBytes',
                            headline: true,
                            unit: 'BYTES',
                            period: 'CURRENT'
                        }),
                        createMetric({ key: 'sessions.active', headline: false, value: 0 })
                    ]
                })
            );
            spectator.detectChanges();

            expect(headlineFigures()).toHaveLength(1);
            expect(headlineFigures()[0]).toContainText('Not reported');
            expect(headlineFigures()[0].querySelector('[data-testid="metric-value"]')).toBeNull();
        });

        it('should say the node reports no key figures when it lists none', () => {
            setLoadedMetrics(
                store,
                createMetrics({
                    metrics: [createMetric({ key: 'sessions.active', headline: false, value: 3 })]
                })
            );
            spectator.detectChanges();

            expect(headlineFigures()).toHaveLength(0);
            expect(spectator.query(byTestId('overview-metrics-empty'))).toHaveText(
                'This node reports no key figures.'
            );
        });

        it('should not add the empty message when collection is switched off', () => {
            setLoadedMetrics(store, createSwitchedOffMetrics({ metrics: [] }));
            spectator.detectChanges();

            expect(spectator.query(byTestId('overview-metrics-empty'))).not.toExist();
        });

        it('should say metrics collection is switched off, with no figure shown as 0', () => {
            setLoadedMetrics(store, createSwitchedOffMetrics());
            spectator.detectChanges();

            const card = spectator.query(byTestId('overview-metrics'));
            expect(spectator.query(byTestId('overview-metrics-switched-off'))).toHaveText(
                'Metrics collection is switched off on this node.'
            );
            expect(card).not.toContainText('Requests per minute');
            expect(headlineLabels()).toEqual(['Search cluster state']);
        });

        it('should show its own loading state before the first answer', () => {
            spectator.detectChanges();

            expect(spectator.query(byTestId('overview-metrics-loading'))).toHaveAttribute(
                'aria-label',
                'Loading key figures'
            );
        });

        it('should show its own error state and leave the health card working', () => {
            store.metrics.set(null);
            store.metricsStatus.set(ComponentStatus.ERROR);
            spectator.detectChanges();

            expect(spectator.query(byTestId('overview-metrics-error'))).toHaveText(
                'Key figures could not be loaded.'
            );
            expect(spectator.query(byTestId('overview-health-summary'))).toExist();
        });

        it('should keep the figures and say they are out of date after a failed refresh', () => {
            setLoadedMetrics(store, createMetrics());
            store.metricsStale.set(true);
            spectator.detectChanges();

            expect(headlineFigures()).toHaveLength(4);
            expect(spectator.query(byTestId('overview-metrics'))).toContainText(
                'This data is out of date'
            );
        });
    });
});
