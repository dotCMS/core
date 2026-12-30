import { createServiceFactory, mockProvider, SpectatorService } from '@openng/spectator/vitest';
import { of, Subject, throwError } from 'rxjs';
import { Mock, vi } from 'vitest';

import { HttpErrorResponse } from '@angular/common/http';

import {
    DotCurrentUserService,
    DotHttpErrorManagerService,
    DotPropertiesService
} from '@dotcms/data-access';
import { ComponentStatus } from '@dotcms/dotcms-models';

import { DotObservabilityService } from '../../services/dot-observability.service';
import {
    createAudit,
    createHealth,
    createMetrics,
    createSwitchedOffMetrics
} from '../../testing/observability.mocks';
import { ObservabilityStore } from '../observability.store';

import type { ObservabilityMetrics } from '../../models/observability.models';

/**
 * The metrics area, exercised through the composed store: which section is active decides
 * whether a refresh reads it, so the observable behaviour is the service calls and the state.
 */
describe('withMetrics', () => {
    const REFRESH_MS = 30_000;
    const START = new Date('2026-12-09T14:00:00Z').getTime();

    let spectator: SpectatorService<InstanceType<typeof ObservabilityStore>>;
    let store: InstanceType<typeof ObservabilityStore>;
    let service: DotObservabilityService;
    let httpErrorManager: DotHttpErrorManagerService;

    const createService = createServiceFactory({
        service: ObservabilityStore,
        providers: [mockProvider(DotHttpErrorManagerService)]
    });

    function setUp(getMetrics: Mock, admin = true): void {
        spectator = createService({
            providers: [
                // The feature is on, so the access gate goes on to read the user.
                mockProvider(DotPropertiesService, { getKey: vi.fn().mockReturnValue(of(true)) }),
                mockProvider(DotCurrentUserService, {
                    getCurrentUser: vi.fn().mockReturnValue(of({ admin, userId: 'u1' }))
                }),
                mockProvider(DotObservabilityService, {
                    getNodes: vi.fn().mockReturnValue(of([])),
                    getHealth: vi.fn().mockReturnValue(of(createHealth())),
                    rerunHealth: vi.fn().mockReturnValue(of(createHealth())),
                    getMetrics,
                    getAudit: vi.fn().mockReturnValue(of(createAudit())),
                    getActiveChanges: vi
                        .fn()
                        .mockReturnValue(of({ changes: [], generatedAt: null }))
                })
            ]
        });
        store = spectator.service;
        service = spectator.inject(DotObservabilityService);
        httpErrorManager = spectator.inject(DotHttpErrorManagerService);
        spectator.flushEffects();
    }

    beforeEach(() => {
        vi.useFakeTimers();
        vi.setSystemTime(START);
        Object.defineProperty(document, 'hidden', { configurable: true, get: () => false });
    });

    afterEach(() => {
        vi.useRealTimers();
    });

    describe('load', () => {
        it('should start empty and loading until the first answer', () => {
            setUp(vi.fn().mockReturnValue(new Subject<ObservabilityMetrics>()));

            expect(store.metrics()).toBeNull();
            expect(store.metricsStatus()).toBe(ComponentStatus.LOADING);
        });

        it('should hold the answer once it arrives, with when it arrived', () => {
            setUp(vi.fn().mockReturnValue(of(createMetrics())));

            expect(store.metrics()).toEqual(createMetrics());
            expect(store.metricsStatus()).toBe(ComponentStatus.LOADED);
            expect(store.metricsStale()).toBe(false);
            expect(store.metricsLastGoodAt()).toBe(START);
        });

        it('should hold a switched-off answer as loaded data, not as an error', () => {
            setUp(vi.fn().mockReturnValue(of(createSwitchedOffMetrics())));

            expect(store.metrics()?.collection).toBe('SWITCHED_OFF');
            expect(store.metricsStatus()).toBe(ComponentStatus.LOADED);
        });

        it('should have one request in flight at most', () => {
            setUp(vi.fn().mockReturnValue(new Subject<ObservabilityMetrics>()));

            store.loadMetrics();
            store.loadMetrics();

            expect(service.getMetrics).toHaveBeenCalledTimes(1);
        });
    });

    describe('failure', () => {
        it('should report an error with no data when the first load fails', () => {
            setUp(
                vi.fn().mockReturnValue(throwError(() => new HttpErrorResponse({ status: 500 })))
            );

            expect(store.metrics()).toBeNull();
            expect(store.metricsStatus()).toBe(ComponentStatus.ERROR);
        });

        it('should keep the data, mark it stale and keep when it was last good', () => {
            const getMetrics = vi
                .fn()
                .mockReturnValueOnce(of(createMetrics()))
                .mockReturnValue(throwError(() => new HttpErrorResponse({ status: 500 })));
            setUp(getMetrics);

            vi.advanceTimersByTime(REFRESH_MS);

            expect(store.metrics()).toEqual(createMetrics());
            expect(store.metricsStatus()).toBe(ComponentStatus.LOADED);
            expect(store.metricsStale()).toBe(true);
            expect(store.metricsLastGoodAt()).toBe(START);
        });

        it('should clear the stale mark once a load succeeds again', () => {
            const getMetrics = vi
                .fn()
                .mockReturnValueOnce(of(createMetrics()))
                .mockReturnValueOnce(throwError(() => new HttpErrorResponse({ status: 500 })))
                .mockReturnValue(of(createMetrics({ generatedAt: '2026-12-09T14:01:00Z' })));
            setUp(getMetrics);

            vi.advanceTimersByTime(REFRESH_MS);
            vi.advanceTimersByTime(REFRESH_MS);

            expect(store.metricsStale()).toBe(false);
            expect(store.metrics()?.generatedAt).toBe('2026-12-09T14:01:00Z');
        });

        it('should open no dialog for a failure other than 401', () => {
            setUp(
                vi.fn().mockReturnValue(throwError(() => new HttpErrorResponse({ status: 503 })))
            );

            expect(httpErrorManager.handle).not.toHaveBeenCalled();
        });

        it('should send a 401 to the shared error handler', () => {
            const unauthorized = new HttpErrorResponse({ status: 401 });
            setUp(vi.fn().mockReturnValue(throwError(() => unauthorized)));

            expect(httpErrorManager.handle).toHaveBeenCalledWith(unauthorized);
        });

        it('should leave health alone when metrics fail', () => {
            setUp(
                vi.fn().mockReturnValue(throwError(() => new HttpErrorResponse({ status: 500 })))
            );

            expect(store.health()).toEqual(createHealth());
            expect(store.healthStatus()).toBe(ComponentStatus.LOADED);
        });
    });

    describe('refresh by section', () => {
        it('should read metrics and health for the Overview, which shows both', () => {
            setUp(vi.fn().mockReturnValue(of(createMetrics())));

            expect(service.getMetrics).toHaveBeenCalledTimes(1);
            expect(service.getHealth).toHaveBeenCalledTimes(1);
        });

        it('should read only metrics for the Metrics section', () => {
            setUp(vi.fn().mockReturnValue(of(createMetrics())));
            store.setActiveSection('metrics');
            (service.getMetrics as Mock).mockClear();
            (service.getHealth as Mock).mockClear();

            store.refresh();

            expect(service.getMetrics).toHaveBeenCalledTimes(1);
            expect(service.getHealth).not.toHaveBeenCalled();
        });

        it('should not read metrics for the Health section', () => {
            setUp(vi.fn().mockReturnValue(of(createMetrics())));
            store.setActiveSection('health');
            (service.getMetrics as Mock).mockClear();

            store.refresh();

            expect(service.getMetrics).not.toHaveBeenCalled();
        });

        it('should read metrics every 30 seconds on the Metrics section and never re-run the checks', () => {
            setUp(vi.fn().mockReturnValue(of(createMetrics())));
            store.setActiveSection('metrics');
            (service.getMetrics as Mock).mockClear();

            vi.advanceTimersByTime(REFRESH_MS * 2);

            expect(service.getMetrics).toHaveBeenCalledTimes(2);
            expect(service.rerunHealth).not.toHaveBeenCalled();
        });

        it('should make no request for a user who is not a CMS Administrator', () => {
            setUp(vi.fn().mockReturnValue(of(createMetrics())), false);
            store.setActiveSection('metrics');

            vi.advanceTimersByTime(REFRESH_MS * 2);
            store.refresh();

            expect(service.getMetrics).not.toHaveBeenCalled();
        });
    });

    describe('choosing another node', () => {
        it('should not let a read of the previous node repopulate the figures', () => {
            const read = new Subject<ObservabilityMetrics>();
            setUp(vi.fn().mockReturnValue(read));

            // The Overview read of this node is still in flight when the picker is used.
            store.setActiveSection('health');
            store.selectNode('node-b');
            read.next(createMetrics());
            read.complete();

            expect(store.metrics()).toBeNull();
        });

        it('should read again when this node is chosen back while the old read is in flight', () => {
            const read = new Subject<ObservabilityMetrics>();
            setUp(vi.fn().mockReturnValueOnce(read).mockReturnValue(of(createMetrics())));

            store.setActiveSection('metrics');
            store.selectNode('node-b');
            store.selectNode(null);

            expect(store.metrics()).toEqual(createMetrics());
        });
    });
});
