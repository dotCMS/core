import { createServiceFactory, mockProvider, SpectatorService } from '@openng/spectator/vitest';
import { Observable, of, Subject, throwError } from 'rxjs';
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
    createDegradedHealth,
    createHealth,
    createLogProfile,
    createMetrics
} from '../../testing/observability.mocks';
import { ObservabilityStore } from '../observability.store';

/**
 * The refresh slice is exercised through the composed store: what it refreshes is the areas the
 * other slices own, so the observable behaviour is which service calls happen and when.
 */
describe('withRefresh', () => {
    const REFRESH_MS = 30_000;
    const START = new Date('2026-12-09T14:00:00Z').getTime();

    let spectator: SpectatorService<InstanceType<typeof ObservabilityStore>>;
    let store: InstanceType<typeof ObservabilityStore>;
    let service: DotObservabilityService;
    let httpErrorManager: DotHttpErrorManagerService;
    let hidden: boolean;

    const createService = createServiceFactory({
        service: ObservabilityStore,
        providers: [mockProvider(DotHttpErrorManagerService)]
    });

    function setVisibility(isHidden: boolean): void {
        hidden = isHidden;
        document.dispatchEvent(new Event('visibilitychange'));
    }

    function setUp({
        admin = true,
        getHealth = vi.fn().mockReturnValue(of(createHealth())),
        getLogProfiles = vi.fn().mockReturnValue(of([createLogProfile()]))
    }: { admin?: boolean; getHealth?: Mock; getLogProfiles?: Mock } = {}): void {
        spectator = createService({
            providers: [
                // The feature is on, so the access gate goes on to read the user.
                mockProvider(DotPropertiesService, { getKey: vi.fn().mockReturnValue(of(true)) }),
                mockProvider(DotCurrentUserService, {
                    getCurrentUser: vi.fn().mockReturnValue(of({ admin, userId: 'u1' }))
                }),
                mockProvider(DotObservabilityService, {
                    getNodes: vi.fn().mockReturnValue(of([])),
                    getHealth,
                    rerunHealth: vi.fn().mockReturnValue(of(createHealth())),
                    getAudit: vi.fn().mockReturnValue(of(createAudit())),
                    getMetrics: vi.fn().mockReturnValue(of(createMetrics())),
                    getLogProfiles,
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
        hidden = false;
        Object.defineProperty(document, 'hidden', { configurable: true, get: () => hidden });
        Object.defineProperty(document, 'visibilityState', {
            configurable: true,
            get: () => (hidden ? 'hidden' : 'visible')
        });
    });

    afterEach(() => {
        vi.useRealTimers();
    });

    describe('timed refresh', () => {
        it('should load once on start and then once every 30 seconds while the tab is visible', () => {
            setUp();
            expect(service.getHealth).toHaveBeenCalledTimes(1);

            vi.advanceTimersByTime(REFRESH_MS);
            expect(service.getHealth).toHaveBeenCalledTimes(2);

            vi.advanceTimersByTime(REFRESH_MS);
            expect(service.getHealth).toHaveBeenCalledTimes(3);
        });

        it('should not load while the tab is hidden', () => {
            setUp();
            setVisibility(true);
            (service.getHealth as Mock).mockClear();

            vi.advanceTimersByTime(REFRESH_MS * 3);

            expect(service.getHealth).not.toHaveBeenCalled();
        });

        it('should load exactly once when the tab becomes visible again', () => {
            setUp();
            setVisibility(true);
            vi.advanceTimersByTime(REFRESH_MS * 2);
            (service.getHealth as Mock).mockClear();

            setVisibility(false);

            expect(service.getHealth).toHaveBeenCalledTimes(1);
        });

        it('should never re-run the checks', () => {
            setUp();

            vi.advanceTimersByTime(REFRESH_MS * 3);
            setVisibility(true);
            setVisibility(false);

            expect(service.rerunHealth).not.toHaveBeenCalled();
        });
    });

    describe('areas', () => {
        it('should load health for the sections that show it', () => {
            setUp();
            store.setActiveSection('health');
            (service.getHealth as Mock).mockClear();

            vi.advanceTimersByTime(REFRESH_MS);

            expect(service.getHealth).toHaveBeenCalledTimes(1);
        });

        it('should not load health for a section that does not show it', () => {
            setUp();
            // The Log viewer has its own store and polling; the shell's refresh loads nothing
            // for it in this PR (the logging notice's area arrives with PR 2).
            store.setActiveSection('logs');
            (service.getHealth as Mock).mockClear();
            (service.getMetrics as Mock).mockClear();

            vi.advanceTimersByTime(REFRESH_MS);
            store.refresh();

            expect(service.getHealth).not.toHaveBeenCalled();
            expect(service.getMetrics).not.toHaveBeenCalled();
        });
    });

    describe('switching section', () => {
        it('should read the audit counts at once when the user opens the Audit stream section', () => {
            setUp();
            store.setActiveSection('health');
            (service.getAudit as Mock).mockClear();

            store.setActiveSection('audit');

            expect(service.getAudit).toHaveBeenCalledTimes(1);
        });

        it('should read the metrics at once when the user opens the Metrics section', () => {
            setUp();
            store.setActiveSection('health');
            (service.getMetrics as Mock).mockClear();

            store.setActiveSection('metrics');

            expect(service.getMetrics).toHaveBeenCalledTimes(1);
        });

        it('should read health, the audit counts and the metrics at once when the user returns to the Overview', () => {
            setUp();
            store.setActiveSection('health');
            (service.getHealth as Mock).mockClear();
            (service.getAudit as Mock).mockClear();
            (service.getMetrics as Mock).mockClear();

            store.setActiveSection('overview');

            expect(service.getHealth).toHaveBeenCalledTimes(1);
            expect(service.getAudit).toHaveBeenCalledTimes(1);
            expect(service.getMetrics).toHaveBeenCalledTimes(1);
        });

        it('should read nothing when the section stays the same', () => {
            setUp();
            (service.getHealth as Mock).mockClear();
            (service.getAudit as Mock).mockClear();
            (service.getMetrics as Mock).mockClear();

            store.setActiveSection('overview');

            expect(service.getHealth).not.toHaveBeenCalled();
            expect(service.getAudit).not.toHaveBeenCalled();
            expect(service.getMetrics).not.toHaveBeenCalled();
        });

        it('should read nothing on a section change before access is granted', () => {
            setUp({ admin: false });

            store.setActiveSection('audit');

            expect(service.getAudit).not.toHaveBeenCalled();

            store.setActiveSection('metrics');

            expect(service.getMetrics).not.toHaveBeenCalled();
        });

        it('should never re-run the checks', () => {
            setUp();

            store.setActiveSection('health');

            expect(service.rerunHealth).not.toHaveBeenCalled();
        });
    });

    describe('one request in flight', () => {
        it('should ignore a timed refresh while a load is still running', () => {
            const pending = new Subject<ReturnType<typeof createHealth>>();
            setUp({ getHealth: vi.fn().mockReturnValue(pending.asObservable()) });
            expect(service.getHealth).toHaveBeenCalledTimes(1);

            vi.advanceTimersByTime(REFRESH_MS * 2);

            expect(service.getHealth).toHaveBeenCalledTimes(1);
        });

        it('should ignore a chosen refresh while a load is still running', () => {
            const pending = new Subject<ReturnType<typeof createHealth>>();
            setUp({ getHealth: vi.fn().mockReturnValue(pending.asObservable()) });

            store.refresh();
            store.refresh();

            expect(service.getHealth).toHaveBeenCalledTimes(1);
        });
    });

    describe('chosen refresh', () => {
        it('should make exactly one read-only load', () => {
            setUp();
            (service.getHealth as Mock).mockClear();

            store.refresh();

            expect(service.getHealth).toHaveBeenCalledTimes(1);
            expect(service.rerunHealth).not.toHaveBeenCalled();
        });
    });

    describe('failed refresh', () => {
        it('should read the profiles again on refresh after they failed to load', () => {
            setUp({
                getLogProfiles: vi
                    .fn()
                    .mockReturnValueOnce(throwError(() => new HttpErrorResponse({ status: 500 })))
                    .mockReturnValue(of([createLogProfile()]))
            });
            store.loadProfiles();
            expect(store.loggingProfilesStatus()).toBe(ComponentStatus.ERROR);

            store.refresh();

            expect(service.getLogProfiles).toHaveBeenCalledTimes(2);
            expect(store.loggingProfilesStatus()).toBe(ComponentStatus.LOADED);
        });

        it('should not read the profiles again on refresh once they have loaded', () => {
            setUp();
            store.loadProfiles();

            store.refresh();

            expect(service.getLogProfiles).toHaveBeenCalledTimes(1);
        });

        function failingAfterFirst(error: HttpErrorResponse): Mock {
            const fn = vi.fn();
            fn.mockReturnValueOnce(of(createDegradedHealth())).mockImplementation(
                (): Observable<never> => throwError(() => error)
            );

            return fn;
        }

        it('should keep the data, mark it stale and record when it was last good', () => {
            setUp({ getHealth: failingAfterFirst(new HttpErrorResponse({ status: 500 })) });
            const loaded = store.health();
            expect(loaded).toEqual(createDegradedHealth());
            expect(store.healthLastGoodAt()).toBe(START);

            vi.advanceTimersByTime(REFRESH_MS);

            expect(store.health()).toEqual(loaded);
            expect(store.healthStale()).toBe(true);
            expect(store.healthLastGoodAt()).toBe(START);
        });

        it('should open no dialog for a failure other than 401', () => {
            setUp({ getHealth: failingAfterFirst(new HttpErrorResponse({ status: 503 })) });

            vi.advanceTimersByTime(REFRESH_MS);

            expect(httpErrorManager.handle).not.toHaveBeenCalled();
        });

        it('should clear the stale mark once a refresh succeeds again', () => {
            const getHealth = vi
                .fn()
                .mockReturnValueOnce(of(createHealth()))
                .mockReturnValueOnce(throwError(() => new HttpErrorResponse({ status: 500 })))
                .mockReturnValue(of(createDegradedHealth()));
            setUp({ getHealth });

            vi.advanceTimersByTime(REFRESH_MS);
            expect(store.healthStale()).toBe(true);

            vi.advanceTimersByTime(REFRESH_MS);
            expect(store.healthStale()).toBe(false);
            expect(store.health()).toEqual(createDegradedHealth());
            expect(store.healthLastGoodAt()).toBe(START + REFRESH_MS * 2);
        });

        it('should send a 401 for a known administrator to the shared error handler', () => {
            const unauthorized = new HttpErrorResponse({ status: 401 });
            setUp({ getHealth: failingAfterFirst(unauthorized) });

            vi.advanceTimersByTime(REFRESH_MS);

            expect(httpErrorManager.handle).toHaveBeenCalledTimes(1);
            expect(httpErrorManager.handle).toHaveBeenCalledWith(unauthorized);
        });
    });

    describe('before access is known', () => {
        it('should make no request for a user who is not a CMS Administrator', () => {
            setUp({ admin: false });

            vi.advanceTimersByTime(REFRESH_MS * 3);
            setVisibility(true);
            setVisibility(false);
            store.refresh();

            expect(service.getHealth).not.toHaveBeenCalled();
        });
    });
});
