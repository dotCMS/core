import { createServiceFactory, mockProvider, SpectatorService } from '@openng/spectator/vitest';
import { of, Subject, throwError } from 'rxjs';
import { vi } from 'vitest';

import { HttpErrorResponse } from '@angular/common/http';

import {
    DotCurrentUserService,
    DotHttpErrorManagerService,
    DotPropertiesService
} from '@dotcms/data-access';
import { ComponentStatus } from '@dotcms/dotcms-models';

import { DotObservabilityService } from '../../services/dot-observability.service';
import { createAudit, createHealth, createMetrics } from '../../testing/observability.mocks';
import { ObservabilityStore } from '../observability.store';

import type { ObservabilityHealth } from '../../models/observability.models';

const NODES = [
    { serverId: 'a', name: 'node-1', self: true },
    { serverId: 'b', name: 'node-2', self: false }
];

/**
 * Choosing which node's health and metrics to see (User Story 7): the list of running nodes,
 * the chosen node, and a node that does not answer shown as not answering, never as missing.
 */
describe('withNodes', () => {
    let spectator: SpectatorService<InstanceType<typeof ObservabilityStore>>;
    let store: InstanceType<typeof ObservabilityStore>;
    let service: DotObservabilityService;

    const createService = createServiceFactory({
        service: ObservabilityStore,
        providers: [mockProvider(DotHttpErrorManagerService)]
    });

    function setUp(overrides: Partial<Record<keyof DotObservabilityService, unknown>> = {}): void {
        spectator = createService({
            providers: [
                mockProvider(DotPropertiesService, { getKey: vi.fn().mockReturnValue(of(true)) }),
                mockProvider(DotCurrentUserService, {
                    getCurrentUser: vi.fn().mockReturnValue(of({ admin: true, userId: 'u1' }))
                }),
                mockProvider(DotObservabilityService, {
                    getNodes: vi.fn().mockReturnValue(of(NODES)),
                    getHealth: vi.fn().mockReturnValue(of(createHealth())),
                    rerunHealth: vi.fn().mockReturnValue(of(createHealth())),
                    getMetrics: vi.fn().mockReturnValue(of(createMetrics())),
                    getAudit: vi.fn().mockReturnValue(of(createAudit())),
                    getActiveChanges: vi
                        .fn()
                        .mockReturnValue(of({ changes: [], generatedAt: null })),
                    ...overrides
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

    it('should list the running nodes when a section with the picker is shown', () => {
        setUp();

        store.setActiveSection('metrics');

        expect(service.getNodes).toHaveBeenCalled();
        expect(store.nodes()).toEqual(NODES);
        expect(store.selectedNode()).toBeNull();
    });

    it('should read the chosen node, clearing what another node showed', () => {
        setUp();
        store.setActiveSection('health');
        const pending = new Subject<ObservabilityHealth>();
        vi.mocked(service.getHealth).mockReturnValue(pending.asObservable());

        store.selectNode('b');

        expect(store.selectedNode()).toBe('b');
        expect(service.getHealth).toHaveBeenLastCalledWith('b');
        expect(store.health()).toBeNull();
        expect(store.healthStatus()).toBe(ComponentStatus.LOADING);
    });

    it('should drop the answer of a node that is no longer chosen', () => {
        setUp();
        store.setActiveSection('health');
        const fromB = new Subject<ObservabilityHealth>();
        vi.mocked(service.getHealth).mockReturnValueOnce(fromB.asObservable());
        store.selectNode('b');
        const thisNode = createHealth({ node: { serverId: 'a', name: 'node-1' } });
        vi.mocked(service.getHealth).mockReturnValueOnce(of(thisNode));

        store.selectNode(null);
        fromB.next(createHealth({ node: { serverId: 'b', name: 'node-2' } }));

        expect(service.getHealth).toHaveBeenLastCalledWith(null);
        expect(store.health()).toEqual(thisNode);
    });

    it('should mark a chosen node that does not answer as not answering', () => {
        setUp({
            getHealth: vi.fn((node: string | null) =>
                node === 'b'
                    ? throwError(() => new HttpErrorResponse({ status: 504 }))
                    : of(createHealth())
            ),
            getMetrics: vi.fn((node: string | null) =>
                node === 'b'
                    ? throwError(() => new HttpErrorResponse({ status: 502 }))
                    : of(createMetrics())
            )
        });
        store.setActiveSection('overview');

        store.selectNode('b');

        expect(store.healthNodeProblem()).toBe('NOT_ANSWERING');
        expect(store.metricsNodeProblem()).toBe('FAILED');

        store.selectNode(null);

        expect(store.healthNodeProblem()).toBeNull();
        expect(store.metricsNodeProblem()).toBeNull();
        expect(store.healthStatus()).toBe(ComponentStatus.LOADED);
    });

    it('should read this node again on the Overview, which has no picker', () => {
        setUp();
        store.setActiveSection('health');
        store.selectNode('b');

        store.setActiveSection('overview');

        expect(store.selectedNode()).toBeNull();
        expect(service.getHealth).toHaveBeenLastCalledWith(null);
        expect(service.getMetrics).toHaveBeenLastCalledWith(null);
    });

    it('should show a node that left the running list as not answering', () => {
        setUp({
            getMetrics: vi.fn((node: string | null) =>
                node === 'b'
                    ? throwError(() => new HttpErrorResponse({ status: 404 }))
                    : of(createMetrics())
            )
        });
        store.setActiveSection('metrics');

        store.selectNode('b');

        expect(store.metricsNodeProblem()).toBe('NOT_ANSWERING');
    });
});
