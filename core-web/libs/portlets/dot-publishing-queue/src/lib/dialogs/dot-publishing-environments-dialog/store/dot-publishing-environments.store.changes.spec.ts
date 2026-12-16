import { createServiceFactory, mockProvider, SpectatorService } from '@openng/spectator/vitest';
import { of } from 'rxjs';
import { vi } from 'vitest';

import {
    DotHttpErrorManagerService,
    DotLicenseService,
    DotPublishingEnvironmentsService
} from '@dotcms/data-access';
import { DotPublishingEnvironmentsListing } from '@dotcms/dotcms-models';

import { DotPublishingEnvironmentsStore } from './dot-publishing-environments.store';

import { DotEndpointValues, DotEnvironmentValues } from '../dot-publishing-environments.models';

/** Production has two endpoints; Staging has none. */
const LISTING: DotPublishingEnvironmentsListing = {
    canRequestToken: true,
    environments: [
        {
            id: 'env-prod',
            name: 'Prod',
            pushMode: 'PUSH_TO_ONE',
            whoCanSend: [{ id: 'r1', name: 'Publishers', type: 'ROLE' }],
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
                },
                {
                    id: 'ep-b',
                    name: 'B',
                    protocol: 'https',
                    address: 'b.example.com',
                    port: '443',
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

const NEW_ENVIRONMENT: DotEnvironmentValues = {
    name: 'QA',
    pushMode: 'PUSH_TO_ONE',
    whoCanSend: []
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

describe('DotPublishingEnvironmentsStore — pending changes and Save', () => {
    let spectator: SpectatorService<InstanceType<typeof DotPublishingEnvironmentsStore>>;
    let store: InstanceType<typeof DotPublishingEnvironmentsStore>;

    /** Every server write, in the order Save sent it. */
    let calls: string[];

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
        calls = [];
        service.getEnvironments.mockReset().mockReturnValue(of(structuredClone(LISTING)));
        service.createEnvironment.mockReset().mockImplementation((values: DotEnvironmentValues) => {
            calls.push(`create environment ${values.name}`);
            return of({ id: `srv-${values.name}` });
        });
        service.updateEnvironment.mockReset().mockImplementation((id: string) => {
            calls.push(`update environment ${id}`);
            return of({ id });
        });
        service.deleteEnvironment.mockReset().mockImplementation((id: string) => {
            calls.push(`delete environment ${id}`);
            return of(true);
        });
        service.createEndpoint
            .mockReset()
            .mockImplementation((environmentId: string, values: DotEndpointValues) => {
                calls.push(`create endpoint ${values.name} in ${environmentId}`);
                return of({ id: `srv-${values.name}` });
            });
        service.updateEndpoint.mockReset().mockImplementation((id: string) => {
            calls.push(`update endpoint ${id}`);
            return of({ id });
        });
        service.deleteEndpoint.mockReset().mockImplementation((id: string) => {
            calls.push(`delete endpoint ${id}`);
            return of(true);
        });

        spectator = createService();
        store = spectator.service;
        store.load();
    });

    /** The working copy of an environment. */
    const environment = (id: string) => store.environments().find((env) => env.id === id);

    /** The working copy of an endpoint. */
    const endpoint = (environmentId: string, id: string) =>
        environment(environmentId)?.endpoints.find((ep) => ep.id === id);

    describe('changes are held until Save (FR-024, FR-025)', () => {
        it('starts with nothing pending', () => {
            expect(store.hasPendingChanges()).toBe(false);
            expect(store.pendingChanges()).toEqual([]);
        });

        it('shows a new environment at once, selected, without calling the server', () => {
            const id = store.addEnvironment(NEW_ENVIRONMENT);

            expect(environment(id)?.name).toBe('QA');
            expect(store.selectedId()).toBe(id);
            expect(store.pendingStates()[id]).toBe('created');
            expect(store.hasPendingChanges()).toBe(true);
            expect(service.createEnvironment).not.toHaveBeenCalled();
        });

        it('marks an edited environment as updated', () => {
            store.updateEnvironment('env-prod', {
                name: 'Production',
                pushMode: 'PUSH_TO_ALL',
                whoCanSend: []
            });

            expect(environment('env-prod')?.name).toBe('Production');
            expect(store.pendingStates()['env-prod']).toBe('updated');
        });

        it('takes a deleted environment out of the list and selects the first remaining one', () => {
            store.deleteEnvironment('env-prod');

            expect(environment('env-prod')).toBeUndefined();
            expect(store.selectedId()).toBe('env-staging');
            expect(store.hasPendingChanges()).toBe(true);
        });

        it('marks endpoint changes, keeping a deleted endpoint listed as pending removal', () => {
            const created = store.addEndpoint('env-prod', NEW_ENDPOINT);
            store.updateEndpoint('env-prod', 'ep-a', {
                ...endpointValues('ep-a'),
                address: 'a2.example.com'
            });
            store.deleteEndpoint('env-prod', 'ep-b');

            expect(store.pendingStates()[created]).toBe('created');
            expect(store.pendingStates()['ep-a']).toBe('updated');
            expect(store.pendingStates()['ep-b']).toBe('deleted');
            expect(endpoint('env-prod', 'ep-b')?.deleted).toBe(true);
            expect(service.createEndpoint).not.toHaveBeenCalled();
            expect(service.deleteEndpoint).not.toHaveBeenCalled();
        });

        it('marks an Enabled switch as a pending change', () => {
            store.setEndpointEnabled('env-prod', 'ep-a', false);

            expect(endpoint('env-prod', 'ep-a')?.enabled).toBe(false);
            expect(store.pendingStates()['ep-a']).toBe('updated');
            expect(service.updateEndpoint).not.toHaveBeenCalled();
        });

        it('puts everything back as saved on discard', () => {
            store.addEnvironment(NEW_ENVIRONMENT);
            store.deleteEnvironment('env-prod');

            store.discard();

            expect(store.environments().map((env) => env.id)).toEqual(['env-prod', 'env-staging']);
            expect(store.hasPendingChanges()).toBe(false);
        });
    });

    describe('only the net effect is sent (FR-027)', () => {
        it('sends nothing for an environment created and then deleted', () => {
            const id = store.addEnvironment(NEW_ENVIRONMENT);
            store.deleteEnvironment(id);

            expect(store.pendingChanges()).toEqual([]);
        });

        it('sends one create with the final values for a created and then edited environment', () => {
            const id = store.addEnvironment(NEW_ENVIRONMENT);
            store.updateEnvironment(id, { ...NEW_ENVIRONMENT, name: 'QA2' });

            expect(store.pendingChanges()).toEqual([{ kind: 'environment', action: 'create', id }]);
            expect(environment(id)?.name).toBe('QA2');
        });

        it('sends one update for an environment edited twice', () => {
            store.updateEnvironment('env-prod', {
                name: 'P1',
                pushMode: 'PUSH_TO_ONE',
                whoCanSend: []
            });
            store.updateEnvironment('env-prod', {
                name: 'P2',
                pushMode: 'PUSH_TO_ALL',
                whoCanSend: []
            });

            expect(store.pendingChanges()).toEqual([
                { kind: 'environment', action: 'update', id: 'env-prod' }
            ]);
        });

        it('sends only the delete for an endpoint edited and then deleted', () => {
            store.updateEndpoint('env-prod', 'ep-a', { ...endpointValues('ep-a'), port: '8080' });
            store.deleteEndpoint('env-prod', 'ep-a');

            expect(store.pendingChanges()).toEqual([
                { kind: 'endpoint', action: 'delete', id: 'ep-a', environmentId: 'env-prod' }
            ]);
        });

        it('sends nothing for an Enabled switch turned back to its saved value', () => {
            store.setEndpointEnabled('env-prod', 'ep-a', false);
            store.setEndpointEnabled('env-prod', 'ep-a', true);

            expect(store.pendingChanges()).toEqual([]);
        });

        it("drops an environment's endpoint changes when the environment is deleted", () => {
            store.updateEndpoint('env-prod', 'ep-a', { ...endpointValues('ep-a'), port: '8080' });
            store.addEndpoint('env-prod', NEW_ENDPOINT);

            store.deleteEnvironment('env-prod');

            expect(store.pendingChanges()).toEqual([
                { kind: 'environment', action: 'delete', id: 'env-prod' }
            ]);
        });
    });

    describe('Save sends the changes in order (FR-027)', () => {
        it('sends deletions, then updates, then creations, environments before their endpoints', () => {
            store.deleteEndpoint('env-prod', 'ep-b');
            store.updateEndpoint('env-prod', 'ep-a', { ...endpointValues('ep-a'), port: '8080' });
            store.updateEnvironment('env-prod', {
                name: 'Prod',
                pushMode: 'PUSH_TO_ALL',
                whoCanSend: []
            });
            store.deleteEnvironment('env-staging');
            const qa = store.addEnvironment(NEW_ENVIRONMENT);
            store.addEndpoint(qa, NEW_ENDPOINT);

            store.save();

            expect(calls).toEqual([
                'delete endpoint ep-b',
                'delete environment env-staging',
                'update environment env-prod',
                'update endpoint ep-a',
                'create environment QA',
                'create endpoint C in srv-QA'
            ]);
        });

        it('frees a name in the same Save before reusing it', () => {
            store.deleteEnvironment('env-prod');
            store.updateEnvironment('env-staging', {
                name: 'Prod',
                pushMode: 'PUSH_TO_ALL',
                whoCanSend: []
            });

            store.save();

            expect(calls).toEqual([
                'delete environment env-prod',
                'update environment env-staging'
            ]);
        });

        it('sends the new token, or none to keep the stored one', () => {
            store.updateEndpoint('env-prod', 'ep-a', { ...endpointValues('ep-a'), token: 'fresh' });
            store.updateEndpoint('env-prod', 'ep-b', { ...endpointValues('ep-b'), port: '8443' });

            store.save();

            expect(service.updateEndpoint).toHaveBeenCalledWith(
                'ep-a',
                'env-prod',
                expect.objectContaining({ token: 'fresh' })
            );
            expect(service.updateEndpoint).toHaveBeenCalledWith(
                'ep-b',
                'env-prod',
                expect.objectContaining({ token: null })
            );
        });

        it('keeps the typed token of an unsaved endpoint edited with the token left empty', () => {
            const created = store.addEndpoint('env-prod', NEW_ENDPOINT);
            store.updateEndpoint('env-prod', created, {
                ...NEW_ENDPOINT,
                port: '8080',
                token: null
            });

            store.save();

            expect(service.createEndpoint).toHaveBeenCalledWith(
                'env-prod',
                expect.objectContaining({ port: '8080', token: 'token-c' })
            );
        });

        it('keeps a replacement token typed earlier when the endpoint is edited again with the token left empty', () => {
            store.updateEndpoint('env-prod', 'ep-a', { ...endpointValues('ep-a'), token: 'fresh' });
            store.updateEndpoint('env-prod', 'ep-a', { ...endpointValues('ep-a'), port: '8080' });

            store.save();

            expect(service.updateEndpoint).toHaveBeenCalledWith(
                'ep-a',
                'env-prod',
                expect.objectContaining({ port: '8080', token: 'fresh' })
            );
        });

        it('reports the save and leaves nothing pending when every change succeeds', () => {
            store.addEnvironment(NEW_ENVIRONMENT);
            store.setEndpointEnabled('env-prod', 'ep-a', false);

            store.save();

            expect(store.saveResult()).toEqual({ saved: 2, failed: 0 });
            expect(store.hasPendingChanges()).toBe(false);
            expect(store.saving()).toBe(false);
        });
    });

    /** The form values of a saved endpoint, as the endpoint form would start with them. */
    function endpointValues(id: string): DotEndpointValues {
        const ep = endpoint('env-prod', id);

        return {
            name: ep?.name ?? '',
            protocol: ep?.protocol ?? 'http',
            address: ep?.address ?? '',
            port: ep?.port ?? '',
            enabled: ep?.enabled ?? true,
            token: null,
            properties: ep?.properties ?? null
        };
    }
});
