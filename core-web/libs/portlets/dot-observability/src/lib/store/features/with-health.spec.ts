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
    createDegradedHealth,
    createHealth,
    createHealthCheck,
    createMetrics
} from '../../testing/observability.mocks';
import { ObservabilityStore } from '../observability.store';

import type { ObservabilityHealth } from '../../models/observability.models';

describe('withHealth', () => {
    let spectator: SpectatorService<InstanceType<typeof ObservabilityStore>>;
    let store: InstanceType<typeof ObservabilityStore>;
    let service: DotObservabilityService;

    const createService = createServiceFactory({
        service: ObservabilityStore,
        providers: [mockProvider(DotHttpErrorManagerService)]
    });

    function setUp(getHealth: Mock, rerunHealth: Mock = vi.fn()): void {
        spectator = createService({
            providers: [
                // The feature is on, so the access gate goes on to read the user.
                mockProvider(DotPropertiesService, { getKey: vi.fn().mockReturnValue(of(true)) }),
                mockProvider(DotCurrentUserService, {
                    getCurrentUser: vi.fn().mockReturnValue(of({ admin: true, userId: 'u1' }))
                }),
                mockProvider(DotObservabilityService, {
                    getNodes: vi.fn().mockReturnValue(of([])),
                    getHealth,
                    rerunHealth,
                    getAudit: vi.fn().mockReturnValue(of(createAudit())),
                    getMetrics: vi.fn().mockReturnValue(of(createMetrics())),
                    getActiveChanges: vi
                        .fn()
                        .mockReturnValue(of({ changes: [], generatedAt: null }))
                })
            ]
        });
        store = spectator.service;
        service = spectator.inject(DotObservabilityService);
        spectator.flushEffects();
    }

    beforeEach(() => {
        Object.defineProperty(document, 'hidden', { configurable: true, get: () => false });
    });

    describe('load', () => {
        it('should start empty and loading until the first answer', () => {
            setUp(vi.fn().mockReturnValue(new Subject<ObservabilityHealth>()));

            expect(store.health()).toBeNull();
            expect(store.healthStatus()).toBe(ComponentStatus.LOADING);
        });

        it('should hold the answer once it arrives', () => {
            setUp(vi.fn().mockReturnValue(of(createDegradedHealth())));

            expect(store.health()).toEqual(createDegradedHealth());
            expect(store.healthStatus()).toBe(ComponentStatus.LOADED);
            expect(store.healthStale()).toBe(false);
        });

        it('should have one request in flight at most', () => {
            setUp(vi.fn().mockReturnValue(new Subject<ObservabilityHealth>()));

            store.loadHealth();
            store.loadHealth();

            expect(service.getHealth).toHaveBeenCalledTimes(1);
        });
    });

    describe('failure', () => {
        it('should report an error with no data when the first load fails', () => {
            setUp(
                vi.fn().mockReturnValue(throwError(() => new HttpErrorResponse({ status: 500 })))
            );

            expect(store.health()).toBeNull();
            expect(store.healthStatus()).toBe(ComponentStatus.ERROR);
        });

        it('should keep the data and mark it stale when a later load fails', () => {
            const getHealth = vi
                .fn()
                .mockReturnValueOnce(of(createHealth()))
                .mockReturnValue(throwError(() => new HttpErrorResponse({ status: 500 })));
            setUp(getHealth);

            store.loadHealth();

            expect(store.health()).toEqual(createHealth());
            expect(store.healthStatus()).toBe(ComponentStatus.LOADED);
            expect(store.healthStale()).toBe(true);
        });
    });

    describe('re-run', () => {
        it('should keep the current results and show progress until the new ones arrive', () => {
            const rerun = new Subject<ObservabilityHealth>();
            setUp(vi.fn().mockReturnValue(of(createHealth())), vi.fn().mockReturnValue(rerun));
            const before = store.health();

            store.rerunHealth();

            expect(store.healthRerunning()).toBe(true);
            expect(store.health()).toEqual(before);

            const after = createHealth({
                generatedAt: '2026-12-09T14:00:09Z',
                checks: [createHealthCheck({ lastChecked: '2026-12-09T14:00:08Z' })],
                rerun: { requestedAt: '2026-12-09T14:00:03Z', completed: true }
            });
            rerun.next(after);
            rerun.complete();

            expect(store.healthRerunning()).toBe(false);
            expect(store.health()).toEqual(after);
        });

        it('should not let a read that started before the re-run replace its results', () => {
            const read = new Subject<ObservabilityHealth>();
            const rerun = new Subject<ObservabilityHealth>();
            setUp(
                vi.fn().mockReturnValueOnce(of(createHealth())).mockReturnValue(read),
                vi.fn().mockReturnValue(rerun)
            );
            const after = createHealth({
                generatedAt: '2026-12-09T14:00:09Z',
                checks: [createHealthCheck({ lastChecked: '2026-12-09T14:00:08Z' })],
                rerun: { requestedAt: '2026-12-09T14:00:03Z', completed: true }
            });

            store.loadHealth();
            store.rerunHealth();
            rerun.next(after);
            rerun.complete();
            read.next(createHealth());
            read.complete();

            expect(store.health()).toEqual(after);
        });

        it('should not let a failed read that started before the re-run mark its results stale', () => {
            const read = new Subject<ObservabilityHealth>();
            const rerun = new Subject<ObservabilityHealth>();
            setUp(
                vi.fn().mockReturnValueOnce(of(createHealth())).mockReturnValue(read),
                vi.fn().mockReturnValue(rerun)
            );

            store.loadHealth();
            store.rerunHealth();
            rerun.next(createHealth());
            rerun.complete();
            read.error(new HttpErrorResponse({ status: 500 }));

            expect(store.healthStale()).toBe(false);
        });

        it('should not let a read that answers during the re-run replace the results on screen', () => {
            const read = new Subject<ObservabilityHealth>();
            const rerun = new Subject<ObservabilityHealth>();
            setUp(
                vi.fn().mockReturnValueOnce(of(createHealth())).mockReturnValue(read),
                vi.fn().mockReturnValue(rerun)
            );
            const before = store.health();
            const partial = createDegradedHealth();

            store.rerunHealth();
            store.loadHealth();
            read.next(partial);
            read.complete();

            expect(store.healthRerunning()).toBe(true);
            expect(store.health()).toEqual(before);
        });

        it('should show a first load that answers during the re-run when nothing is on screen', () => {
            const read = new Subject<ObservabilityHealth>();
            setUp(vi.fn().mockReturnValue(read), vi.fn().mockReturnValue(new Subject()));

            store.rerunHealth();
            read.next(createHealth());
            read.complete();

            expect(store.health()).toEqual(createHealth());
            expect(store.healthStatus()).toBe(ComponentStatus.LOADED);
        });

        it('should keep a first load that was in flight when a re-run failed', () => {
            const read = new Subject<ObservabilityHealth>();
            setUp(
                vi.fn().mockReturnValue(read),
                vi.fn().mockReturnValue(throwError(() => new HttpErrorResponse({ status: 500 })))
            );

            store.rerunHealth();
            read.next(createHealth());
            read.complete();

            expect(store.health()).toEqual(createHealth());
            expect(store.healthStatus()).toBe(ComponentStatus.LOADED);
        });

        it('should say the re-run failed when the request does not reach the server', () => {
            setUp(
                vi.fn().mockReturnValue(of(createHealth())),
                vi.fn().mockReturnValue(throwError(() => new HttpErrorResponse({ status: 0 })))
            );

            store.rerunHealth();

            expect(store.healthRerunFailed()).toBe(true);
            expect(store.healthAnnouncement()).toBe('observability.health.rerun.error');
            expect(store.healthRerunning()).toBe(false);
            expect(store.health()).toEqual(createHealth());
        });

        it('should stop saying the re-run failed when another re-run starts', () => {
            const rerun = vi
                .fn()
                .mockReturnValue(throwError(() => new HttpErrorResponse({ status: 0 })));
            setUp(vi.fn().mockReturnValue(of(createHealth())), rerun);
            store.rerunHealth();

            rerun.mockReturnValue(new Subject<ObservabilityHealth>());
            store.rerunHealth();

            expect(store.healthRerunFailed()).toBe(false);
            expect(store.healthAnnouncement()).toBeNull();
        });

        it('should keep saying the re-run did not complete when a later read answers', () => {
            const getHealth = vi.fn().mockReturnValue(of(createHealth()));
            setUp(
                getHealth,
                vi.fn().mockReturnValue(
                    of(
                        createHealth({
                            rerun: { requestedAt: '2026-12-09T14:00:03Z', completed: false }
                        })
                    )
                )
            );

            store.rerunHealth();
            expect(store.healthRerunIncomplete()).toBe(true);

            const later = createHealth({ generatedAt: '2026-12-09T14:01:00Z' });
            getHealth.mockReturnValue(of(later));
            store.loadHealth();

            expect(store.health()).toEqual(later);
            expect(store.healthRerunIncomplete()).toBe(true);
        });

        it('should stop saying the re-run did not complete when another re-run starts', () => {
            const rerun = vi.fn().mockReturnValue(
                of(
                    createHealth({
                        rerun: { requestedAt: '2026-12-09T14:00:03Z', completed: false }
                    })
                )
            );
            setUp(vi.fn().mockReturnValue(of(createHealth())), rerun);
            store.rerunHealth();

            rerun.mockReturnValue(new Subject<ObservabilityHealth>());
            store.rerunHealth();

            expect(store.healthRerunIncomplete()).toBe(false);
        });

        it('should not say the re-run did not complete when it completed', () => {
            setUp(
                vi.fn().mockReturnValue(of(createHealth())),
                vi.fn().mockReturnValue(
                    of(
                        createHealth({
                            rerun: { requestedAt: '2026-12-09T14:00:03Z', completed: true }
                        })
                    )
                )
            );

            store.rerunHealth();

            expect(store.healthRerunIncomplete()).toBe(false);
        });

        it('should call only the re-run endpoint', () => {
            setUp(
                vi.fn().mockReturnValue(of(createHealth())),
                vi.fn().mockReturnValue(of(createHealth()))
            );
            (service.getHealth as Mock).mockClear();

            store.rerunHealth();

            expect(service.rerunHealth).toHaveBeenCalledTimes(1);
            expect(service.getHealth).not.toHaveBeenCalled();
        });

        it('should ignore a second re-run while one is running', () => {
            setUp(
                vi.fn().mockReturnValue(of(createHealth())),
                vi.fn().mockReturnValue(new Subject<ObservabilityHealth>())
            );

            store.rerunHealth();
            store.rerunHealth();

            expect(service.rerunHealth).toHaveBeenCalledTimes(1);
        });

        it('should keep the results and stop the progress when the re-run fails', () => {
            setUp(
                vi.fn().mockReturnValue(of(createHealth())),
                vi.fn().mockReturnValue(throwError(() => new HttpErrorResponse({ status: 500 })))
            );

            store.rerunHealth();

            expect(store.healthRerunning()).toBe(false);
            expect(store.health()).toEqual(createHealth());
        });
    });

    describe('a re-run that finishes after another node is chosen', () => {
        const fromB = createHealth({ node: { serverId: 'b', name: 'node-2' } });

        /** Starts a re-run of this node, then chooses node b while its read is still pending. */
        function rerunThenChooseB() {
            const rerun = new Subject<ObservabilityHealth>();
            const read = new Subject<ObservabilityHealth>();
            setUp(vi.fn().mockReturnValue(of(createHealth())), vi.fn().mockReturnValue(rerun));
            store.setActiveSection('health');
            store.rerunHealth();
            vi.mocked(service.getHealth).mockReturnValue(read.asObservable());
            store.selectNode('b');

            return { rerun, read };
        }

        it('should not drop the chosen node answer', () => {
            const { rerun, read } = rerunThenChooseB();

            rerun.next(createHealth());
            read.next(fromB);

            expect(store.health()).toEqual(fromB);
        });

        it('should not show its failure under the chosen node', () => {
            const { rerun } = rerunThenChooseB();

            rerun.error(new HttpErrorResponse({ status: 500 }));

            expect(store.healthRerunFailed()).toBe(false);
            expect(store.healthAnnouncement()).toBeNull();
        });
    });

    describe('choosing another node', () => {
        it('should not let a read of the previous node repopulate the health', () => {
            const read = new Subject<ObservabilityHealth>();
            setUp(vi.fn().mockReturnValue(read));

            // The read of this node is still in flight when the picker is used.
            store.setActiveSection('metrics');
            store.selectNode('node-b');
            read.next(createHealth());
            read.complete();

            expect(store.health()).toBeNull();
        });
    });

    describe('choosing another node during a re-run', () => {
        it('should keep the re-run in progress after choosing another node and coming back', () => {
            setUp(
                vi.fn().mockReturnValue(of(createHealth())),
                vi.fn().mockReturnValue(new Subject())
            );

            store.rerunHealth();
            store.selectNode('node-b');
            store.selectNode(null);

            expect(store.healthRerunning()).toBe(true);
        });

        it('should keep reading the other node while this node re-run is running', () => {
            const later = createDegradedHealth();
            // The reads are: the first load, the section change, then two of the other node.
            setUp(
                vi
                    .fn()
                    .mockReturnValueOnce(of(createHealth()))
                    .mockReturnValueOnce(of(createHealth()))
                    .mockReturnValueOnce(of(createHealth()))
                    .mockReturnValue(of(later)),
                vi.fn().mockReturnValue(new Subject())
            );

            store.setActiveSection('health');
            store.rerunHealth();
            store.selectNode('node-b');
            store.loadHealth();

            expect(store.health()).toEqual(later);
        });
    });
});
