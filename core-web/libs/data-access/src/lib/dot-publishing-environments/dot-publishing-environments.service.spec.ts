import { createServiceFactory, SpectatorService } from '@openng/spectator/vitest';

import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';

import {
    DotEndpointStatus,
    DotEndpointValues,
    DotEnvironmentValues,
    DotPublishingEnvironmentsListing
} from '@dotcms/dotcms-models';

import { DotPublishingEnvironmentsService } from './dot-publishing-environments.service';

import { DOT_KEEP_SESSION_ON_UNAUTHORIZED } from '../dot-http-context/dot-http-context.tokens';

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

    describe('getEndpointStatus', () => {
        it('reads the status of one endpoint, so each receiver answers on its own', () => {
            const status: DotEndpointStatus = {
                endpointId: 'ep-1',
                status: 'SUCCESS',
                reason: null,
                checkedAt: '2026-12-08T15:04:05Z'
            };
            let result: DotEndpointStatus | undefined;

            spectator.service
                .getEndpointStatus('env-1', 'ep-1')
                .subscribe((value) => (result = value));

            const req = httpMock.expectOne('/api/v1/environments/env-1/endpoints/ep-1/_status');
            expect(req.request.method).toBe('GET');
            req.flush({ entity: status });

            expect(result).toEqual(status);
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

        it('answers no warning when the server saved an endpoint without one', () => {
            let warnings: string[] | undefined;
            spectator.service
                .createEndpoint('env-9', endpoint)
                .subscribe((r) => (warnings = r.warnings));

            httpMock.expectOne('/api/v1/environments/endpoints').flush({
                entity: { id: 'ep-9' },
                messages: []
            });
            expect(warnings).toEqual([]);
        });

        it('answers the warning the server saved a new endpoint with', () => {
            let warnings: string[] | undefined;
            spectator.service
                .createEndpoint('env-9', endpoint)
                .subscribe((r) => (warnings = r.warnings));

            httpMock.expectOne('/api/v1/environments/endpoints').flush({
                entity: { id: 'ep-9' },
                messages: [{ message: 'AWS denied access (AccessDenied).' }]
            });
            expect(warnings).toEqual(['AWS denied access (AccessDenied).']);
        });

        it('answers the warning the server saved an updated endpoint with', () => {
            let result: { id: string; warnings: string[] } | undefined;
            spectator.service
                .updateEndpoint('ep-9', 'env-9', endpoint)
                .subscribe((r) => (result = r));

            httpMock.expectOne('/api/v1/environments/endpoints/ep-9').flush({
                entity: { id: 'ep-9' },
                messages: [{ message: 'The bucket ID is not set.' }]
            });
            expect(result).toEqual({ id: 'ep-9', warnings: ['The bucket ID is not set.'] });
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

        /** Searches and answers with the given roles; returns what the service emitted. */
        function searchAnswering(entity: unknown[]): unknown {
            let result: unknown;
            spectator.service.searchWhoCanSend('x').subscribe((value) => (result = value));
            httpMock.expectOne((r) => r.url === '/api/v1/roles/_search').flush({ entity });

            return result;
        }

        it('names a user as the environments listing does, without the "(User)" the search adds', () => {
            expect(
                searchAnswering([
                    { id: 'role-2', name: 'Config Tester (User)', roleKey: 'userid-1', user: true }
                ])
            ).toEqual([{ id: 'role-2', name: 'Config Tester', type: 'USER' }]);
        });

        it('drops only the suffix the search adds to a user whose name has parentheses', () => {
            expect(
                searchAnswering([
                    {
                        id: 'role-3',
                        name: 'Jo (Contractor) (Usuario)',
                        roleKey: 'userid-2',
                        user: true
                    }
                ])
            ).toEqual([{ id: 'role-3', name: 'Jo (Contractor)', type: 'USER' }]);
        });

        it("keeps a role's name whole, parentheses included", () => {
            expect(
                searchAnswering([
                    { id: 'role-4', name: 'Editors (EU)', roleKey: 'editors-eu', user: false }
                ])
            ).toEqual([{ id: 'role-4', name: 'Editors (EU)', type: 'ROLE' }]);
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

        // The server decodes the password as UTF-8 (ApiTokenResource), so it must be encoded as UTF-8:
        // `btoa` alone encodes Latin-1, sending a different password for ñ or á and throwing past U+00FF.
        it.each([
            ['a Latin-1 accent', 'contraseña', 'Y29udHJhc2XDsWE='],
            ['characters past U+00FF', 'clave€🔑', 'Y2xhdmXigqzwn5SR']
        ])('sends a password with %s Base64-encoded as UTF-8', (_case, password, expected) => {
            spectator.service
                .requestRemoteToken({
                    protocol: 'https',
                    host: 'receiver.example.com',
                    port: '443',
                    login: 'admin@dotcms.com',
                    password,
                    expirationDays: 30
                })
                .subscribe();

            const req = httpMock.expectOne('/api/v1/apitoken/remote');
            expect(req.request.body.auth).toEqual({
                login: 'admin@dotcms.com',
                password: expected
            });
            req.flush({ entity: { jwt: 'issued-token' } });
        });
    });

    // These requests reach the receiving server, which answers 401 for a wrong password or a token
    // it refuses. That 401 is about the receiver, not about this session, so it must not sign the
    // user out (the global interceptor signs out on any 401 not flagged this way).
    describe('a 401 from the receiving server keeps the session', () => {
        it('flags Get Token', () => {
            spectator.service
                .requestRemoteToken({
                    protocol: 'http',
                    host: 'receiver.example.com',
                    port: '8082',
                    login: 'admin@dotcms.com',
                    password: 'wrong',
                    expirationDays: 30
                })
                .subscribe({ error: () => undefined });

            const req = httpMock.expectOne('/api/v1/apitoken/remote');
            expect(req.request.context.get(DOT_KEEP_SESSION_ON_UNAUTHORIZED)).toBe(true);
            req.flush({}, { status: 401, statusText: 'Unauthorized' });
        });

        it('flags the start of an integrity check', () => {
            spectator.service.checkIntegrity('ep-9').subscribe({ error: () => undefined });

            const req = httpMock.expectOne('/api/integrity/checkintegrity/endpoint/ep-9');
            expect(req.request.context.get(DOT_KEEP_SESSION_ON_UNAUTHORIZED)).toBe(true);
            req.flush({}, { status: 401, statusText: 'Unauthorized' });
        });

        it('flags a fix of conflicts, which may push to the receiving server', () => {
            spectator.service
                .fixConflicts('ep-9', 'folders', 'remote')
                .subscribe({ error: () => undefined });

            const req = httpMock.expectOne(
                '/api/integrity/fixconflicts/endPoint/ep-9/type/folders/whereToFix/remote'
            );
            expect(req.request.context.get(DOT_KEEP_SESSION_ON_UNAUTHORIZED)).toBe(true);
            req.flush({}, { status: 401, statusText: 'Unauthorized' });
        });
    });

    describe('push history and integrity (reused legacy endpoints)', () => {
        it("deletes an environment's push history, reading the plain-text answer", () => {
            let result: boolean | undefined;
            spectator.service.deletePushHistory('env-9').subscribe((value) => (result = value));

            const req = httpMock.expectOne(
                '/api/bundle/deleteenvironmentpushhistory/environmentid/env-9'
            );
            expect(req.request.method).toBe('GET');
            expect(req.request.responseType).toBe('text');
            req.flush('true');

            expect(result).toBe(true);
        });

        it('starts an integrity check', () => {
            let result: unknown;
            spectator.service.checkIntegrity('ep-9').subscribe((value) => (result = value));

            const req = httpMock.expectOne('/api/integrity/checkintegrity/endpoint/ep-9');
            expect(req.request.method).toBe('GET');
            req.flush({ success: true, message: 'Integrity Checking Initialized...' });

            expect(result).toEqual({ success: true, message: 'Integrity Checking Initialized...' });
        });

        it('reads where a check stands', () => {
            let result: unknown;
            spectator.service.integrityStatus('ep-9').subscribe((value) => (result = value));

            httpMock.expectOne('/api/integrity/checkIntegrityProcessStatus/endPoint/ep-9').flush({
                success: true,
                endPoint: 'ep-9',
                status: 'processing',
                message: 'Success'
            });

            expect(result).toEqual({ status: 'processing', message: 'Success' });
        });

        it('reads the conflicts, keeping only the kinds that have some', () => {
            let result: unknown;
            spectator.service.integrityResult('ep-9').subscribe((value) => (result = value));

            httpMock.expectOne('/api/integrity/getIntegrityResult/endPoint/ep-9').flush({
                success: true,
                message: 'ok',
                folders: [
                    {
                        title: 'Folders',
                        columns: ['folder', 'local_inode', 'remote_inode'],
                        values: [{ folder: '/news', local_inode: 'a', remote_inode: 'b' }]
                    }
                ],
                hosts: [{ title: 'Sites', columns: ['host'], values: [] }]
            });

            expect(result).toEqual({
                folders: {
                    title: 'Folders',
                    columns: ['folder', 'local_inode', 'remote_inode'],
                    values: [{ folder: '/news', local_inode: 'a', remote_inode: 'b' }]
                }
            });
        });

        it('fixes one kind of conflict on the chosen side', () => {
            spectator.service.fixConflicts('ep-9', 'folders', 'remote').subscribe();

            httpMock
                .expectOne(
                    '/api/integrity/fixconflicts/endPoint/ep-9/type/folders/whereToFix/remote'
                )
                .flush({ success: true, message: 'Fixed' });
        });

        // The server answers a discard with an empty body and no result to read.
        it('discards one kind of conflict and completes on the empty answer', () => {
            const next = vi.fn();
            spectator.service.discardConflicts('ep-9', 'folders').subscribe(next);

            httpMock
                .expectOne('/api/integrity/discardconflicts/endPoint/ep-9/type/folders')
                .flush({});

            expect(next).toHaveBeenCalledWith(undefined);
        });
    });
});
