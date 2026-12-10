import {
    byTestId,
    createComponentFactory,
    mockProvider,
    Spectator
} from '@openng/spectator/vitest';
import { vi } from 'vitest';

import { Clipboard } from '@angular/cdk/clipboard';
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
    setLoadedHealth,
    setLoadedProfiles
} from '../../testing/observability-store.mock';
import {
    createDegradedHealth,
    createDegradedSearchCheck,
    createHealth,
    createHealthCheck,
    createIndexingProfile,
    createLoggingChange,
    createLogProfile,
    createOverallHealth,
    createSwitchedOffCheck
} from '../../testing/observability.mocks';

describe('DotObservabilityOverviewComponent', () => {
    let spectator: Spectator<DotObservabilityOverviewComponent>;
    let store: ObservabilityStoreMock;

    const createComponent = createComponentFactory({
        component: DotObservabilityOverviewComponent,
        detectChanges: false,
        providers: [
            provideNoopAnimations(),
            mockProvider(Clipboard),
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

        it('should say when no logging change is in effect', () => {
            setActiveChanges(store, []);
            spectator.detectChanges();

            expect(spectator.query(byTestId('overview-logging-summary'))).toHaveText(
                'No logging changes are in effect.'
            );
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
});
