import { createServiceFactory, mockProvider, SpectatorService } from '@openng/spectator/vitest';
import { of, throwError } from 'rxjs';
import { vi } from 'vitest';

import { HttpErrorResponse } from '@angular/common/http';

import {
    DotHttpErrorManagerService,
    DotLicenseService,
    DotPublishingEnvironmentsService
} from '@dotcms/data-access';
import { DotPublishingEnvironmentsListing } from '@dotcms/dotcms-models';

import { DotPublishingEnvironmentsStore } from './dot-publishing-environments.store';

import { DotEndpointValues, DotEnvironmentValues } from '../dot-publishing-environments.models';

const LISTING: DotPublishingEnvironmentsListing = {
    canRequestToken: true,
    environments: [
        {
            id: 'env-prod',
            name: 'Prod',
            pushMode: 'PUSH_TO_ONE',
            whoCanSend: [],
            endpoints: [
                {
                    id: 'ep-a',
                    name: 'A',
                    protocol: 'http',
                    address: 'a.example.com',
                    port: '80',
                    enabled: true,
                    hasKey: true,
                    properties: null
                }
            ]
        },
        {
            id: 'env-staging',
            name: 'Staging',
            pushMode: 'PUSH_TO_ALL',
            whoCanSend: [],
            endpoints: []
        }
    ]
};

const NEW_ENDPOINT: DotEndpointValues = {
    name: 'C',
    protocol: 'http',
    address: 'c.example.com',
    port: '80',
    enabled: true,
    token: 'token-c',
    properties: null
};

/** A refusal from the server, with its message. */
const refused = (message: string) =>
    throwError(() => new HttpErrorResponse({ status: 400, error: { message } }));

/** A request that got no answer: the connection was lost. */
const lost = () => throwError(() => new HttpErrorResponse({ status: 0 }));

describe('DotPublishingEnvironmentsStore — a Save that partly fails (US6)', () => {
    let spectator: SpectatorService<InstanceType<typeof DotPublishingEnvironmentsStore>>;
    let store: InstanceType<typeof DotPublishingEnvironmentsStore>;

    const service = {
        getEnvironments: vi.fn(),
        getEndpointStatus: vi.fn(() => of([])),
        createEnvironment: vi.fn(),
        updateEnvironment: vi.fn(),
        deleteEnvironment: vi.fn(),
        createEndpoint: vi.fn(),
        updateEndpoint: vi.fn(),
        deleteEndpoint: vi.fn(),
        integrityStatus: vi.fn(() => of({ status: 'nopresent', message: '' }))
    };

    const createService = createServiceFactory({
        service: DotPublishingEnvironmentsStore,
        providers: [
            mockProvider(DotPublishingEnvironmentsService, service),
            mockProvider(DotHttpErrorManagerService),
            mockProvider(DotLicenseService, {
                isProfessional: vi.fn(() => of(true)),
                isPlatform: vi.fn(() => of(false))
            })
        ]
    });

    beforeEach(() => {
        service.getEnvironments.mockReset().mockReturnValue(of(structuredClone(LISTING)));
        service.createEnvironment
            .mockReset()
            .mockImplementation((values: DotEnvironmentValues) => of({ id: `srv-${values.name}` }));
        service.updateEnvironment.mockReset().mockImplementation((id: string) => of({ id }));
        service.deleteEnvironment.mockReset().mockReturnValue(of(true));
        service.createEndpoint
            .mockReset()
            .mockImplementation((_env: string, values: DotEndpointValues) =>
                of({ id: `srv-${values.name}` })
            );
        service.updateEndpoint.mockReset().mockImplementation((id: string) => of({ id }));
        service.deleteEndpoint.mockReset().mockReturnValue(of(true));

        spectator = createService();
        store = spectator.service;
        store.load();
    });

    /** Makes three changes: rename Prod, switch endpoint A off, delete Staging. */
    function threeChanges(): void {
        store.updateEnvironment('env-prod', {
            name: 'Production',
            pushMode: 'PUSH_TO_ONE',
            whoCanSend: []
        });
        store.setEndpointEnabled('env-prod', 'ep-a', false);
        store.deleteEnvironment('env-staging');
    }

    it('reports how many were saved and failed, and marks the failure with the message', () => {
        service.updateEnvironment.mockReturnValue(
            refused('An Environment with the given name already exists.')
        );
        threeChanges();

        store.save();

        expect(store.saveResult()).toEqual({ saved: 2, failed: 1 });
        expect(store.failures()['env-prod']).toEqual({
            reason: 'error',
            message: 'An Environment with the given name already exists.'
        });
    });

    it('keeps only the failed change pending, still editable, and sends only it again', () => {
        service.updateEnvironment.mockReturnValueOnce(refused('Name taken'));
        threeChanges();
        store.save();

        expect(store.pendingChanges()).toEqual([
            { kind: 'environment', action: 'update', id: 'env-prod' }
        ]);
        store.updateEnvironment('env-prod', {
            name: 'Production 2',
            pushMode: 'PUSH_TO_ONE',
            whoCanSend: []
        });
        service.deleteEnvironment.mockClear();
        service.updateEndpoint.mockClear();

        store.save();

        expect(service.updateEnvironment).toHaveBeenLastCalledWith(
            'env-prod',
            expect.objectContaining({ name: 'Production 2' })
        );
        expect(service.deleteEnvironment).not.toHaveBeenCalled();
        expect(service.updateEndpoint).not.toHaveBeenCalled();
        expect(store.failures()).toEqual({});
        expect(store.hasPendingChanges()).toBe(false);
    });

    it('holds back an endpoint of an environment whose creation failed, marked as waiting on it', () => {
        service.createEnvironment.mockReturnValue(refused('Name taken'));
        const qa = store.addEnvironment({ name: 'QA', pushMode: 'PUSH_TO_ONE', whoCanSend: [] });
        const endpoint = store.addEndpoint(qa, NEW_ENDPOINT);

        store.save();

        expect(service.createEndpoint).not.toHaveBeenCalled();
        expect(store.failures()[qa]).toEqual({ reason: 'error', message: 'Name taken' });
        expect(store.failures()[endpoint]).toEqual({ reason: 'waiting', on: qa });
        expect(store.saveResult()).toEqual({ saved: 0, failed: 2 });
    });

    it('shows nothing as saved when every change fails', () => {
        service.updateEnvironment.mockReturnValue(refused('No'));
        service.updateEndpoint.mockReturnValue(refused('No'));
        service.deleteEnvironment.mockReturnValue(refused('No'));
        threeChanges();

        store.save();

        expect(store.saveResult()).toEqual({ saved: 0, failed: 3 });
        expect(store.pendingChanges().length).toBe(3);
    });

    it('keeps a change whose outcome is unknown pending, reloads what is saved, and loses nothing', () => {
        service.updateEndpoint.mockReturnValue(lost());
        threeChanges();
        service.getEnvironments.mockClear();

        store.save();

        expect(store.failures()['ep-a']).toEqual({ reason: 'unknown' });
        expect(service.getEnvironments).toHaveBeenCalledTimes(1);
        expect(store.environments().find((e) => e.id === 'env-prod')?.endpoints[0].enabled).toBe(
            false
        );
        expect(store.pendingChanges()).toContainEqual({
            kind: 'endpoint',
            action: 'update',
            id: 'ep-a',
            environmentId: 'env-prod'
        });
    });

    it('keeps trying to reload what is saved until the server answers (FR-029)', () => {
        vi.useFakeTimers();
        try {
            service.updateEndpoint.mockReturnValue(lost());
            threeChanges();
            service.getEnvironments
                .mockClear()
                .mockReturnValueOnce(lost())
                .mockReturnValueOnce(lost())
                .mockReturnValue(
                    of({
                        ...structuredClone(LISTING),
                        environments: structuredClone(LISTING).environments.filter(
                            (env) => env.id !== 'env-staging'
                        )
                    })
                );

            store.save();
            vi.advanceTimersByTime(30_000);

            expect(service.getEnvironments).toHaveBeenCalledTimes(3);
            expect(store.saved().map((env) => env.id)).not.toContain('env-staging');
        } finally {
            vi.useRealTimers();
        }
    });

    // Names are unique on the server, so an environment with the same name after the reload is the
    // one the lost request created. Sending it again would be refused as a duplicate.
    it('treats a create that reached the server as saved once the reload shows it', () => {
        service.createEnvironment.mockReturnValue(lost());
        const qa = store.addEnvironment({ name: 'QA', pushMode: 'PUSH_TO_ONE', whoCanSend: [] });
        service.getEnvironments.mockReturnValue(
            of({
                ...structuredClone(LISTING),
                environments: [
                    ...structuredClone(LISTING).environments,
                    {
                        id: 'srv-QA',
                        name: 'QA',
                        pushMode: 'PUSH_TO_ONE',
                        whoCanSend: [],
                        endpoints: []
                    }
                ]
            })
        );

        store.save();

        expect(store.environments().some((e) => e.id === qa)).toBe(false);
        expect(store.environments().find((e) => e.name === 'QA')?.id).toBe('srv-QA');
        expect(store.failures()[qa]).toBeUndefined();
        expect(store.pendingChanges()).toEqual([]);
    });

    it('lists an environment whose deletion was refused, with the message, still pending (FR-027)', () => {
        service.deleteEnvironment.mockReturnValue(refused('Environment has bundles in the queue'));
        threeChanges();

        store.save();

        expect(store.failedRemovals()).toEqual([
            expect.objectContaining({ id: 'env-staging', name: 'Staging' })
        ]);
        expect(store.failures()['env-staging']).toEqual({
            reason: 'error',
            message: 'Environment has bundles in the queue'
        });
        expect(store.pendingChanges()).toContainEqual({
            kind: 'environment',
            action: 'delete',
            id: 'env-staging'
        });
    });

    it('lists an environment whose deletion has an unknown outcome, for review (FR-029)', () => {
        service.deleteEnvironment.mockReturnValue(lost());
        threeChanges();

        store.save();

        expect(store.failedRemovals().map((env) => env.id)).toEqual(['env-staging']);
        expect(store.failures()['env-staging']).toEqual({ reason: 'unknown' });
    });

    it('lists no environment once its deletion is saved', () => {
        service.deleteEnvironment.mockReturnValueOnce(refused('Busy'));
        threeChanges();
        store.save();

        store.save();

        expect(store.failedRemovals()).toEqual([]);
    });

    it('discards only what is still pending after a partial save', () => {
        service.updateEndpoint.mockReturnValue(refused('No'));
        threeChanges();
        store.save();

        store.discard();

        // The rename and the deletion were saved and stay; the switch goes back.
        expect(store.environments().map((e) => e.name)).toEqual(['Production']);
        expect(store.environments()[0].endpoints[0].enabled).toBe(true);
        expect(store.hasPendingChanges()).toBe(false);
    });

    describe('editing a change whose last Save failed', () => {
        const EDITED_A: DotEndpointValues = {
            name: 'A renamed',
            protocol: 'http',
            address: 'a.example.com',
            port: '80',
            enabled: true,
            token: null,
            properties: null
        };

        it("clears the endpoint's old error once the endpoint is edited", () => {
            service.updateEndpoint.mockReturnValueOnce(refused('Name taken'));
            store.updateEndpoint('env-prod', 'ep-a', { ...EDITED_A, name: 'B' });
            store.save();
            expect(store.failures()['ep-a']).toBeDefined();

            store.updateEndpoint('env-prod', 'ep-a', EDITED_A);

            expect(store.failures()['ep-a']).toBeUndefined();
        });

        it("clears the environment's old error once the environment is edited", () => {
            service.updateEnvironment.mockReturnValueOnce(refused('Name taken'));
            threeChanges();
            store.save();
            expect(store.failures()['env-prod']).toBeDefined();

            store.updateEnvironment('env-prod', {
                name: 'Production 2',
                pushMode: 'PUSH_TO_ONE',
                whoCanSend: []
            });

            expect(store.failures()['env-prod']).toBeUndefined();
        });

        it('keeps the errors of the other changes when one is edited', () => {
            service.updateEnvironment.mockReturnValueOnce(refused('Name taken'));
            service.updateEndpoint.mockReturnValueOnce(refused('No'));
            threeChanges();
            store.save();

            store.updateEndpoint('env-prod', 'ep-a', EDITED_A);

            expect(store.failures()['ep-a']).toBeUndefined();
            expect(store.failures()['env-prod']).toEqual({
                reason: 'error',
                message: 'Name taken'
            });
        });
    });
});
