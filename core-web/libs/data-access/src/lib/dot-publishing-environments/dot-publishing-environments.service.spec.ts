import { createServiceFactory, SpectatorService } from '@openng/spectator/vitest';

import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';

import {
    DotEndpointValues,
    DotEnvironmentValues,
    DotPublishingEnvironmentsListing
} from '@dotcms/dotcms-models';

import { DotPublishingEnvironmentsService } from './dot-publishing-environments.service';

describe('DotPublishingEnvironmentsService', () => {
    let spectator: SpectatorService<DotPublishingEnvironmentsService>;
    let httpMock: HttpTestingController;

    const createService = createServiceFactory({
        service: DotPublishingEnvironmentsService,
        providers: [provideHttpClient(), provideHttpClientTesting()]
    });

    beforeEach(() => {
        spectator = createService();
        httpMock = spectator.inject(HttpTestingController);
    });

    afterEach(() => {
        httpMock.verify();
    });

    describe('getEnvironments', () => {
        it('reads every environment from GET /api/v1/environments', () => {
            const listing: DotPublishingEnvironmentsListing = {
                canRequestToken: true,
                environments: [
                    {
                        id: 'env-1',
                        name: 'Production',
                        pushMode: 'PUSH_TO_ONE',
                        whoCanSend: [{ id: 'role-1', name: 'Publishers', type: 'ROLE' }],
                        endpoints: []
                    }
                ]
            };
            let result: DotPublishingEnvironmentsListing | undefined;

            spectator.service.getEnvironments().subscribe((value) => (result = value));

            const req = httpMock.expectOne('/api/v1/environments');
            expect(req.request.method).toBe('GET');
            req.flush({ entity: listing });

            expect(result).toEqual(listing);
        });
    });

    describe('writes (sent on Save)', () => {
        const environment: DotEnvironmentValues = {
            name: 'QA',
            pushMode: 'PUSH_TO_ALL',
            whoCanSend: [
                { id: 'role-1', name: 'Publishers', type: 'ROLE' },
                { id: 'role-2', name: 'Jane Doe', type: 'USER' }
            ]
        };
        const endpoint: DotEndpointValues = {
            name: 'qa-1',
            protocol: 'https',
            address: 'qa.example.com',
            port: '443',
            enabled: false,
            token: 'secret-token',
            properties: null
        };

        it('creates an environment with POST /api/environment, sending who can send by role id', () => {
            let id: string | undefined;
            spectator.service.createEnvironment(environment).subscribe((r) => (id = r.id));

            const req = httpMock.expectOne('/api/environment');
            expect(req.request.method).toBe('POST');
            expect(req.request.body).toEqual({
                name: 'QA',
                pushMode: 'PUSH_TO_ALL',
                whoCanSend: ['role-1', 'role-2']
            });
            req.flush({ entity: { id: 'env-9', name: 'QA' } });
            expect(id).toBe('env-9');
        });

        it('updates an environment with PUT /api/environment/{id}', () => {
            spectator.service.updateEnvironment('env-9', environment).subscribe();

            const req = httpMock.expectOne('/api/environment/env-9');
            expect(req.request.method).toBe('PUT');
            expect(req.request.body.whoCanSend).toEqual(['role-1', 'role-2']);
            req.flush({ entity: { id: 'env-9' } });
        });

        it('deletes an environment with DELETE /api/environment/{id}', () => {
            spectator.service.deleteEnvironment('env-9').subscribe();

            const req = httpMock.expectOne('/api/environment/env-9');
            expect(req.request.method).toBe('DELETE');
            req.flush({ entity: true });
        });

        it('creates an endpoint in an environment', () => {
            let id: string | undefined;
            spectator.service.createEndpoint('env-9', endpoint).subscribe((r) => (id = r.id));

            const req = httpMock.expectOne('/api/v1/environments/endpoints');
            expect(req.request.method).toBe('POST');
            expect(req.request.body).toEqual({
                name: 'qa-1',
                protocol: 'https',
                address: 'qa.example.com',
                port: '443',
                authorizationToken: 'secret-token',
                enabled: false,
                sending: false,
                environmentId: 'env-9'
            });
            req.flush({ entity: { id: 'ep-9' } });
            expect(id).toBe('ep-9');
        });

        it('updates an endpoint, sending no token when the stored one is kept', () => {
            spectator.service
                .updateEndpoint('ep-9', 'env-9', { ...endpoint, token: null })
                .subscribe();

            const req = httpMock.expectOne('/api/v1/environments/endpoints/ep-9');
            expect(req.request.method).toBe('PUT');
            expect(req.request.body.authorizationToken).toBeNull();
            expect(req.request.body.environmentId).toBe('env-9');
            req.flush({ entity: { id: 'ep-9' } });
        });

        it('deletes an endpoint', () => {
            spectator.service.deleteEndpoint('ep-9').subscribe();

            const req = httpMock.expectOne('/api/v1/environments/endpoints/ep-9');
            expect(req.request.method).toBe('DELETE');
            req.flush({ entity: true });
        });
    });

    describe('searchWhoCanSend', () => {
        it('searches users and roles together, as the legacy picker does', () => {
            let result: unknown;
            spectator.service.searchWhoCanSend('pub').subscribe((value) => (result = value));

            const req = httpMock.expectOne(
                (r) =>
                    r.url === '/api/v1/roles/_search' &&
                    r.params.get('searchName') === 'pub' &&
                    r.params.get('includeUserRoles') === 'true'
            );
            expect(req.request.method).toBe('GET');
            req.flush({
                entity: [
                    { id: 'role-1', name: 'Publishers', roleKey: 'publishers', user: false },
                    { id: 'role-2', name: 'Jane Doe', roleKey: 'jane', user: true }
                ]
            });

            expect(result).toEqual([
                { id: 'role-1', name: 'Publishers', type: 'ROLE' },
                { id: 'role-2', name: 'Jane Doe', type: 'USER' }
            ]);
        });
    });

    describe('requestRemoteToken', () => {
        it('asks the receiving server for a token through PUT /api/v1/apitoken/remote', () => {
            let token: string | undefined;
            spectator.service
                .requestRemoteToken({
                    protocol: 'https',
                    host: 'receiver.example.com',
                    port: '443',
                    login: 'admin@dotcms.com',
                    password: 'admin',
                    expirationDays: 30
                })
                .subscribe((value) => (token = value));

            const req = httpMock.expectOne('/api/v1/apitoken/remote');
            expect(req.request.method).toBe('PUT');
            expect(req.request.body).toEqual({
                token: {
                    expirationSeconds: 30 * 24 * 60 * 60,
                    network: '0.0.0.0/0',
                    claims: { label: 'Push Publishing' }
                },
                remote: { host: 'receiver.example.com', port: 443, protocol: 'https' },
                // The legacy page sends the password Base64-encoded; the server decodes it.
                auth: { login: 'admin@dotcms.com', password: btoa('admin') }
            });
            req.flush({ entity: { jwt: 'issued-token' } });

            expect(token).toBe('issued-token');
        });
    });
});
