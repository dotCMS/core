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
    createAvailableAudit,
    createHealth,
    createMetrics
} from '../../testing/observability.mocks';
import { ObservabilityStore } from '../observability.store';

import type { ObservabilityAuditStream } from '../../models/observability.models';

/**
 * The audit area, exercised through the composed store: what it holds after each answer or
 * failure, and which reads the shared refresh makes for the sections that show it.
 */
describe('withAudit', () => {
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

    function setUp(getAudit: Mock): void {
        spectator = createService({
            providers: [
                // The feature is on, so the access gate goes on to read the user.
                mockProvider(DotPropertiesService, { getKey: vi.fn().mockReturnValue(of(true)) }),
                mockProvider(DotCurrentUserService, {
                    getCurrentUser: vi.fn().mockReturnValue(of({ admin: true, userId: 'u1' }))
                }),
                mockProvider(DotObservabilityService, {
                    getNodes: vi.fn().mockReturnValue(of([])),
                    getHealth: vi.fn().mockReturnValue(of(createHealth())),
                    rerunHealth: vi.fn().mockReturnValue(of(createHealth())),
                    getAudit,
                    getMetrics: vi.fn().mockReturnValue(of(createMetrics())),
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
            setUp(vi.fn().mockReturnValue(new Subject<ObservabilityAuditStream>()));

            expect(store.audit()).toBeNull();
            expect(store.auditStatus()).toBe(ComponentStatus.LOADING);
        });

        it('should hold the "not in this version" answer as it is', () => {
            setUp(vi.fn().mockReturnValue(of(createAudit())));

            expect(store.audit()).toEqual(createAudit());
            expect(store.auditStatus()).toBe(ComponentStatus.LOADED);
            expect(store.auditStale()).toBe(false);
            expect(store.auditLastGoodAt()).toBe(START);
        });

        it('should hold the counts once they arrive', () => {
            setUp(vi.fn().mockReturnValue(of(createAvailableAudit())));

            expect(store.audit()).toEqual(createAvailableAudit());
        });

        it('should have one request in flight at most', () => {
            setUp(vi.fn().mockReturnValue(new Subject<ObservabilityAuditStream>()));

            store.loadAudit();
            store.loadAudit();

            expect(service.getAudit).toHaveBeenCalledTimes(1);
        });
    });

    describe('failure', () => {
        it('should report an error with no data when the first load fails', () => {
            setUp(
                vi.fn().mockReturnValue(throwError(() => new HttpErrorResponse({ status: 500 })))
            );

            expect(store.audit()).toBeNull();
            expect(store.auditStatus()).toBe(ComponentStatus.ERROR);
        });

        it('should keep the counts and mark them stale when a later load fails', () => {
            setUp(
                vi
                    .fn()
                    .mockReturnValueOnce(of(createAvailableAudit()))
                    .mockReturnValue(throwError(() => new HttpErrorResponse({ status: 500 })))
            );

            store.loadAudit();

            expect(store.audit()).toEqual(createAvailableAudit());
            expect(store.auditStatus()).toBe(ComponentStatus.LOADED);
            expect(store.auditStale()).toBe(true);
            expect(store.auditLastGoodAt()).toBe(START);
        });

        it('should open no dialog for a failure other than 401', () => {
            setUp(
                vi
                    .fn()
                    .mockReturnValueOnce(of(createAvailableAudit()))
                    .mockReturnValue(throwError(() => new HttpErrorResponse({ status: 503 })))
            );

            store.loadAudit();

            expect(httpErrorManager.handle).not.toHaveBeenCalled();
        });

        it('should send a 401 to the shared error handler', () => {
            const unauthorized = new HttpErrorResponse({ status: 401 });
            setUp(
                vi
                    .fn()
                    .mockReturnValueOnce(of(createAvailableAudit()))
                    .mockReturnValue(throwError(() => unauthorized))
            );

            store.loadAudit();

            expect(httpErrorManager.handle).toHaveBeenCalledWith(unauthorized);
        });
    });

    describe('a read that never answers', () => {
        const READ_TIMEOUT_MS = 10_000;

        it('should report an error after 10 seconds when the first load hangs', () => {
            setUp(vi.fn().mockReturnValue(new Subject<ObservabilityAuditStream>()));

            vi.advanceTimersByTime(READ_TIMEOUT_MS - 1);
            expect(store.auditStatus()).toBe(ComponentStatus.LOADING);

            vi.advanceTimersByTime(1);
            expect(store.audit()).toBeNull();
            expect(store.auditStatus()).toBe(ComponentStatus.ERROR);
            expect(httpErrorManager.handle).not.toHaveBeenCalled();
        });

        it('should mark the counts stale after 10 seconds when a later load hangs', () => {
            setUp(
                vi
                    .fn()
                    .mockReturnValueOnce(of(createAvailableAudit()))
                    .mockReturnValue(new Subject<ObservabilityAuditStream>())
            );

            store.loadAudit();
            vi.advanceTimersByTime(READ_TIMEOUT_MS);

            expect(store.audit()).toEqual(createAvailableAudit());
            expect(store.auditStale()).toBe(true);
            expect(httpErrorManager.handle).not.toHaveBeenCalled();
        });

        it('should read again on the next load once a hung read has ended', () => {
            setUp(vi.fn().mockReturnValue(new Subject<ObservabilityAuditStream>()));

            vi.advanceTimersByTime(READ_TIMEOUT_MS);
            store.loadAudit();

            expect(service.getAudit).toHaveBeenCalledTimes(2);
        });
    });

    describe('refresh', () => {
        it('should load the audit counts on the Overview, which shows their summary', () => {
            setUp(vi.fn().mockReturnValue(of(createAudit())));

            expect(service.getAudit).toHaveBeenCalledTimes(1);
        });

        it('should load the audit counts every 30 seconds on the Audit stream section', () => {
            setUp(vi.fn().mockReturnValue(of(createAudit())));
            store.setActiveSection('audit');
            (service.getAudit as Mock).mockClear();

            vi.advanceTimersByTime(REFRESH_MS);
            expect(service.getAudit).toHaveBeenCalledTimes(1);

            vi.advanceTimersByTime(REFRESH_MS);
            expect(service.getAudit).toHaveBeenCalledTimes(2);
        });

        it('should load only the audit counts on the Audit stream section', () => {
            setUp(vi.fn().mockReturnValue(of(createAudit())));
            store.setActiveSection('audit');
            (service.getHealth as Mock).mockClear();

            store.refresh();

            expect(service.getHealth).not.toHaveBeenCalled();
            expect(service.rerunHealth).not.toHaveBeenCalled();
        });

        it('should not load the audit counts on the Health section', () => {
            setUp(vi.fn().mockReturnValue(of(createAudit())));
            store.setActiveSection('health');
            (service.getAudit as Mock).mockClear();

            store.refresh();

            expect(service.getAudit).not.toHaveBeenCalled();
        });
    });
});
