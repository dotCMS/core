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

import { DotObservabilityMetricsComponent } from './metrics.component';

import { ObservabilityStore } from '../../store/observability.store';
import { createObservabilityMessageService } from '../../testing/observability-messages.mock';
import {
    createObservabilityStoreMock,
    ObservabilityStoreMock,
    setLoadedMetrics
} from '../../testing/observability-store.mock';
import {
    createMetricList,
    createMetrics,
    createMissingMetric,
    createSwitchedOffMetrics
} from '../../testing/observability.mocks';

/** The Metrics section: every figure with its unit and period, and its own states (US3). */
describe('DotObservabilityMetricsComponent', () => {
    let spectator: Spectator<DotObservabilityMetricsComponent>;
    let store: ObservabilityStoreMock;

    const createComponent = createComponentFactory({
        component: DotObservabilityMetricsComponent,
        detectChanges: false,
        providers: [
            mockProvider(LoginService, { currentUserLanguageId: 'en_US' }),
            { provide: DotMessageService, useFactory: createObservabilityMessageService }
        ]
    });

    function figures(): HTMLElement[] {
        return spectator.queryAll(byTestId('metrics-figure'));
    }

    function figure(label: string): HTMLElement {
        const found = figures().find((element) =>
            element.querySelector('[data-testid="metric-label"]')?.textContent?.includes(label)
        );
        expect(found).toBeDefined();

        return found as HTMLElement;
    }

    beforeEach(() => {
        vi.useFakeTimers();
        vi.setSystemTime(new Date('2026-12-09T14:01:00Z'));
        store = createObservabilityStoreMock();
        store.activeSection.set('metrics');
        spectator = createComponent({
            providers: [{ provide: ObservabilityStore, useValue: store }]
        });
    });

    afterEach(() => {
        vi.useRealTimers();
    });

    describe('figures', () => {
        beforeEach(() => {
            setLoadedMetrics(store, createMetrics());
            spectator.detectChanges();
        });

        it('should show every figure the node answered, in its order', () => {
            const labels = figures().map((element) =>
                element.querySelector('[data-testid="metric-label"]')?.textContent?.trim()
            );

            expect(labels).toEqual([
                'Database connections in use',
                'Requests per minute',
                'Server errors',
                'Search cluster state',
                'Cache invalidations dropped'
            ]);
        });

        it('should show each figure with its unit and the period it covers', () => {
            const rate = figure('Requests per minute');

            expect(rate).toContainText('604.2 per minute');
            expect(rate).toContainText('Last 62 seconds');
        });

        it('should say a figure is not ready yet instead of showing 0', () => {
            const share = figure('Server errors');

            expect(share).toContainText('Not enough data yet');
            expect(share.querySelector('[data-testid="metric-value"]')).toBeNull();
        });

        it('should say a figure the node does not report is not reported, never 0', () => {
            setLoadedMetrics(
                store,
                createMetrics({
                    metrics: [
                        createMissingMetric('NOT_REPORTED', {
                            key: 'db.connections.active',
                            unit: 'COUNT',
                            period: 'CURRENT'
                        })
                    ]
                })
            );
            spectator.detectChanges();

            const connections = figure('Database connections in use');
            expect(connections).toContainText('Not reported');
            expect(connections.querySelector('[data-testid="metric-value"]')).toBeNull();
        });

        it('should name the node and say when the figures were read', () => {
            const section = spectator.query(byTestId('metrics-section'));

            expect(section).toContainText('Node dotcms-node-1');
            expect(section).toContainText('Updated');
        });

        it('should not say collection is switched off when it is on', () => {
            expect(spectator.query(byTestId('metrics-switched-off'))).not.toExist();
        });
    });

    describe('collection switched off', () => {
        it('should say so and how to switch it on', () => {
            setLoadedMetrics(store, createSwitchedOffMetrics({ configurationManaged: false }));
            spectator.detectChanges();

            const message = spectator.query(byTestId('metrics-switched-off'));
            expect(message).toContainText('Metrics collection is switched off on this node.');
            expect(message).toContainText('set metrics.enabled to true');
            expect(message).not.toContainText('contact dotCMS support');
        });

        it('should say to contact dotCMS support where the configuration is managed', () => {
            setLoadedMetrics(store, createSwitchedOffMetrics({ configurationManaged: true }));
            spectator.detectChanges();

            const message = spectator.query(byTestId('metrics-switched-off'));
            expect(message).toContainText('Metrics collection is switched off on this node.');
            expect(message).toContainText('contact dotCMS support');
            expect(message).not.toContainText('metrics.enabled');
        });

        it('should still show the figures that come from health checks', () => {
            setLoadedMetrics(store, createSwitchedOffMetrics());
            spectator.detectChanges();

            expect(figures()).toHaveLength(4);
            expect(figure('Search cluster state')).toContainText('Green');
        });

        it('should not list the figures it cannot collect', () => {
            setLoadedMetrics(store, createSwitchedOffMetrics());
            spectator.detectChanges();

            expect(spectator.query(byTestId('metrics-section'))).not.toContainText(
                'Requests per minute'
            );
        });
    });

    describe('refresh', () => {
        beforeEach(() => {
            setLoadedMetrics(store, createMetrics());
            spectator.detectChanges();
        });

        it('should offer a labelled Refresh action', () => {
            const button = spectator.query(byTestId('metrics-refresh-button'));
            const name = button?.getAttribute('aria-label') ?? button?.textContent?.trim();

            expect(name).toBe('Refresh');
        });

        it('should make one read-only load and never re-run the checks', () => {
            spectator.click(byTestId('metrics-refresh-button'));

            expect(store.refresh).toHaveBeenCalledTimes(1);
            expect(store.rerunHealth).not.toHaveBeenCalled();
        });
    });

    describe('states', () => {
        it('should show a loading state before the first answer', () => {
            store.metrics.set(null);
            store.metricsStatus.set(ComponentStatus.LOADING);
            spectator.detectChanges();

            expect(spectator.query(byTestId('metrics-loading'))).toHaveAttribute(
                'aria-label',
                'Loading metrics'
            );
            expect(figures()).toHaveLength(0);
        });

        it('should not add the empty state to the notice that collection is switched off', () => {
            setLoadedMetrics(store, createMetrics({ collection: 'SWITCHED_OFF', metrics: [] }));
            spectator.detectChanges();

            expect(spectator.query(byTestId('metrics-switched-off'))).toExist();
            expect(spectator.query(byTestId('metrics-empty'))).not.toExist();
        });

        it('should show an empty state when the node lists no figures', () => {
            setLoadedMetrics(store, createMetrics({ metrics: [] }));
            spectator.detectChanges();

            expect(spectator.query(byTestId('metrics-empty'))).toHaveText(
                'This node reports no metrics.'
            );
        });

        it('should show an error state when the figures could not be loaded', () => {
            store.metrics.set(null);
            store.metricsStatus.set(ComponentStatus.ERROR);
            spectator.detectChanges();

            expect(spectator.query(byTestId('metrics-error'))).toHaveText(
                'Metrics could not be loaded.'
            );
        });

        it('should keep the figures and say they are out of date after a failed refresh', () => {
            setLoadedMetrics(store, createMetrics());
            store.metricsStale.set(true);
            spectator.detectChanges();

            expect(figures()).toHaveLength(createMetricList().length);
            expect(spectator.query(byTestId('metrics-section'))).toContainText(
                'This data is out of date'
            );
        });
    });

    describe('another node', () => {
        it('should offer the node picker', () => {
            spectator.detectChanges();

            expect(spectator.query('dot-observability-node-picker')).toExist();
        });

        it('should say that a chosen node could not answer, by name, instead of an error', () => {
            store.nodes.set([
                { serverId: 'a', name: 'node-1', self: true },
                { serverId: 'b', name: 'node-2', self: false }
            ]);
            store.selectedNode.set('b');
            store.metricsNodeProblem.set('FAILED');
            store.metricsStatus.set(ComponentStatus.ERROR);
            spectator.detectChanges();

            expect(spectator.query(byTestId('metrics-node-problem'))).toHaveText(
                'node-2 could not answer'
            );
            expect(spectator.query(byTestId('metrics-error'))).toBeNull();
        });
    });
});
