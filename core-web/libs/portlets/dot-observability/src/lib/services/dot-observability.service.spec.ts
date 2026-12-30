import { createHttpFactory, HttpMethod, SpectatorHttp } from '@openng/spectator/vitest';

import { HttpErrorResponse } from '@angular/common/http';

import { DotObservabilityService } from './dot-observability.service';

import {
    createAvailableAudit,
    createChangeRecordEntry,
    createConfirmation,
    createDegradedHealth,
    createHealth,
    createIndexingProfile,
    createLevelChange,
    createLoggerState,
    createLoggingChange,
    createLogProfile,
    createMetrics
} from '../testing/observability.mocks';

const LOGGING_URL = '/api/v1/observability/logging';

describe('DotObservabilityService', () => {
    let spectator: SpectatorHttp<DotObservabilityService>;

    const createService = createHttpFactory(DotObservabilityService);

    beforeEach(() => {
        spectator = createService();
    });

    describe('getHealth', () => {
        it('should GET /api/v1/observability/health and unwrap the entity', () => {
            const entity = createDegradedHealth();
            let received: unknown;

            spectator.service.getHealth().subscribe((health: unknown) => (received = health));

            const req = spectator.expectOne('/api/v1/observability/health', HttpMethod.GET);
            req.flush({ entity, errors: [], messages: [] });

            expect(received).toEqual(entity);
        });

        it('should pass a failure on to the caller', () => {
            let error: HttpErrorResponse | undefined;

            spectator.service
                .getHealth()
                .subscribe({ error: (e: HttpErrorResponse) => (error = e) });
            spectator
                .expectOne('/api/v1/observability/health', HttpMethod.GET)
                .flush({ message: 'Unauthorized' }, { status: 401, statusText: 'Unauthorized' });

            expect(error?.status).toBe(401);
        });
    });

    describe('every node', () => {
        it('should GET the running nodes and unwrap the entity', () => {
            const nodes = [
                { serverId: 'a', name: 'node-1', self: true },
                { serverId: 'b', name: 'node-2', self: false }
            ];
            let received: unknown;

            spectator.service.getNodes().subscribe((answer: unknown) => (received = answer));
            spectator
                .expectOne('/api/v1/observability/nodes', HttpMethod.GET)
                .flush({ entity: { generatedAt: '2026-12-30T10:00:00Z', nodes } });

            expect(received).toEqual(nodes);
        });

        it('should read another node health and metrics at its own address, encoded', () => {
            spectator.service.getHealth('b 2').subscribe();
            spectator
                .expectOne('/api/v1/observability/nodes/b%202/health', HttpMethod.GET)
                .flush({ entity: createHealth() });

            spectator.service.getMetrics('b 2').subscribe();
            spectator
                .expectOne('/api/v1/observability/nodes/b%202/metrics', HttpMethod.GET)
                .flush({ entity: createMetrics() });
        });

        it('should read this node at the plain address when no node is chosen', () => {
            spectator.service.getHealth(null).subscribe();
            spectator.expectOne('/api/v1/observability/health', HttpMethod.GET).flush({});

            spectator.service.getMetrics(null).subscribe();
            spectator.expectOne('/api/v1/observability/metrics', HttpMethod.GET).flush({});
        });
    });

    describe('rerunHealth', () => {
        it('should POST /api/v1/observability/health/rerun and unwrap the entity', () => {
            const entity = createHealth({
                rerun: { requestedAt: '2026-12-09T14:00:03Z', completed: true }
            });
            let received: unknown;

            spectator.service.rerunHealth().subscribe((health: unknown) => (received = health));

            const req = spectator.expectOne('/api/v1/observability/health/rerun', HttpMethod.POST);
            req.flush({ entity, errors: [], messages: [] });

            expect(received).toEqual(entity);
        });
    });

    describe('getLogProfiles', () => {
        it('should GET the profiles and unwrap the entity', () => {
            const entity = [createLogProfile(), createIndexingProfile()];
            let received: unknown;

            spectator.service
                .getLogProfiles()
                .subscribe((profiles: unknown) => (received = profiles));
            spectator
                .expectOne(`${LOGGING_URL}/profiles`, HttpMethod.GET)
                .flush({ entity, errors: [], messages: [] });

            expect(received).toEqual(entity);
        });
    });

    describe('getActiveChanges', () => {
        it('should GET the active changes with the server time the answer was built at', () => {
            const entity = [createLoggingChange()];
            let received: unknown;

            spectator.service
                .getActiveChanges()
                .subscribe((active: unknown) => (received = active));
            spectator.expectOne(`${LOGGING_URL}/changes/active`, HttpMethod.GET).flush(
                {
                    entity,
                    generatedAt: '2026-12-09T14:00:00.120Z',
                    errors: [],
                    messages: []
                },
                // A proxy may rewrite the Date header, so it is never the server time.
                { headers: { Date: 'Wed, 09 Dec 2026 09:00:00 GMT' } }
            );

            expect(received).toEqual({
                changes: entity,
                generatedAt: '2026-12-09T14:00:00.120Z'
            });
        });

        it('should report no server time when the answer has none', () => {
            let received: { generatedAt: string | null } | undefined;

            spectator.service
                .getActiveChanges()
                .subscribe((active: { generatedAt: string | null }) => (received = active));
            spectator
                .expectOne(`${LOGGING_URL}/changes/active`, HttpMethod.GET)
                .flush({ entity: [], errors: [], messages: [] });

            expect(received?.generatedAt).toBeNull();
        });
    });

    describe('turnOnProfile', () => {
        it('should POST a PROFILE change with the duration and unwrap the entity', () => {
            const entity = createLoggingChange({ confirmation: createConfirmation() });
            let received: unknown;

            spectator.service
                .turnOnProfile('sign-in', 30)
                .subscribe((change: unknown) => (received = change));
            const req = spectator.expectOne(`${LOGGING_URL}/changes`, HttpMethod.POST);
            req.flush({ entity, errors: [], messages: [] }, { status: 201, statusText: 'Created' });

            expect(req.request.body).toEqual({
                type: 'PROFILE',
                profileId: 'sign-in',
                durationMinutes: 30
            });
            expect(received).toEqual(entity);
        });

        it('should pass a refusal on to the caller with its error code', () => {
            let error: HttpErrorResponse | undefined;

            spectator.service
                .turnOnProfile('sign-in', 30)
                .subscribe({ error: (e: HttpErrorResponse) => (error = e) });
            spectator.expectOne(`${LOGGING_URL}/changes`, HttpMethod.POST).flush(
                {
                    entity: createLoggingChange(),
                    errors: [{ errorCode: 'PROFILE_ALREADY_ACTIVE', message: 'already on' }]
                },
                { status: 409, statusText: 'Conflict' }
            );

            expect(error?.status).toBe(409);
            expect(error?.error.errors[0].errorCode).toBe('PROFILE_ALREADY_ACTIVE');
        });
    });

    describe('getChange', () => {
        it('should GET one change by its encoded id', () => {
            const entity = createLoggingChange({ changeId: 'c 1/2' });
            let received: unknown;

            spectator.service
                .getChange('c 1/2')
                .subscribe((change: unknown) => (received = change));
            spectator
                .expectOne(`${LOGGING_URL}/changes/c%201%2F2`, HttpMethod.GET)
                .flush({ entity, errors: [], messages: [] });

            expect(received).toEqual(entity);
        });
    });

    describe('extendChange', () => {
        it('should PATCH the change with the minutes to add', () => {
            const entity = createLoggingChange({ endsAt: '2026-12-09T15:30:00Z' });
            let received: unknown;

            spectator.service
                .extendChange('c-7f3e', 60)
                .subscribe((change: unknown) => (received = change));
            const req = spectator.expectOne(`${LOGGING_URL}/changes/c-7f3e`, HttpMethod.PATCH);
            req.flush({ entity, errors: [], messages: [] });

            expect(req.request.body).toEqual({ extendByMinutes: 60 });
            expect(received).toEqual(entity);
        });
    });

    describe('turnOffChange', () => {
        it('should DELETE the change and unwrap the entity', () => {
            const entity = createLoggingChange({ state: 'TURNED_OFF' });
            let received: unknown;

            spectator.service
                .turnOffChange('c-7f3e')
                .subscribe((change: unknown) => (received = change));
            spectator
                .expectOne(`${LOGGING_URL}/changes/c-7f3e`, HttpMethod.DELETE)
                .flush({ entity, errors: [], messages: [] });

            expect(received).toEqual(entity);
        });
    });

    describe('getLoggers', () => {
        it('should GET the loggers matching part of a name, one page at a time', () => {
            const entity = [createLoggerState()];
            let received: unknown;

            spectator.service
                .getLoggers('content business', 2)
                .subscribe((page: unknown) => (received = page));
            spectator
                .expectOne(
                    `${LOGGING_URL}/loggers?filter=content%20business&page=2&per_page=50`,
                    HttpMethod.GET
                )
                .flush({
                    entity,
                    errors: [],
                    messages: [],
                    pagination: { currentPage: 2, perPage: 50, totalEntries: 51 }
                });

            expect(received).toEqual({ items: entity, totalEntries: 51 });
        });

        it('should send an empty filter to list every logger', () => {
            spectator.service.getLoggers('', 1).subscribe();

            spectator
                .expectOne(`${LOGGING_URL}/loggers?filter=&page=1&per_page=50`, HttpMethod.GET)
                .flush({
                    entity: [],
                    pagination: { currentPage: 1, perPage: 50, totalEntries: 0 }
                });
        });
    });

    describe('setLevel', () => {
        it('should POST a timed LEVEL change for a level more detailed than INFO', () => {
            const entity = createLevelChange({ confirmation: createConfirmation() });
            let received: unknown;

            spectator.service
                .setLevel('com.dotcms.content', 'DEBUG', 15)
                .subscribe((change: unknown) => (received = change));
            const req = spectator.expectOne(`${LOGGING_URL}/changes`, HttpMethod.POST);
            req.flush({ entity, errors: [], messages: [] }, { status: 201, statusText: 'Created' });

            expect(req.request.body).toEqual({
                type: 'LEVEL',
                name: 'com.dotcms.content',
                level: 'DEBUG',
                durationMinutes: 15
            });
            expect(received).toEqual({ change: entity, messages: [] });
        });

        it('should return the notes the server sent with the change', () => {
            let received: { messages: string[] } | undefined;

            spectator.service.setLevel('', 'WARN', null).subscribe((result) => (received = result));
            spectator.expectOne(`${LOGGING_URL}/changes`, HttpMethod.POST).flush({
                entity: createLevelChange({ names: [''], level: 'WARN', endsAt: null }),
                errors: [],
                messages: [
                    { message: 'The security, admin and activity loggers were left unchanged.' },
                    { message: 'A profile is holding this logger.' }
                ]
            });

            expect(received?.messages).toEqual([
                'The security, admin and activity loggers were left unchanged.',
                'A profile is holding this logger.'
            ]);
        });

        it('should send no duration for an untimed change', () => {
            spectator.service.setLevel('com.dotcms.rendering', 'WARN', null).subscribe();
            const req = spectator.expectOne(`${LOGGING_URL}/changes`, HttpMethod.POST);
            req.flush({ entity: createLevelChange({ level: 'WARN', endsAt: null }) });

            expect(req.request.body).toEqual({
                type: 'LEVEL',
                name: 'com.dotcms.rendering',
                level: 'WARN'
            });
        });
    });

    describe('getHistory', () => {
        it('should GET one page of the record of changes', () => {
            const entity = [createChangeRecordEntry()];
            let received: unknown;

            spectator.service.getHistory(3).subscribe((page: unknown) => (received = page));
            spectator.expectOne(`${LOGGING_URL}/history?page=3&per_page=50`, HttpMethod.GET).flush({
                entity,
                errors: [],
                messages: [],
                pagination: { currentPage: 3, perPage: 50, totalEntries: 137 }
            });

            expect(received).toEqual({ items: entity, totalEntries: 137 });
        });
    });

    describe('the root logger', () => {
        // The server lists the root logger under the empty name; the portlet calls it ROOT.
        it('should name the root logger ROOT in the logger list, also where it is inherited from', () => {
            let received: { items: { name: string; inheritedFrom: string | null }[] } | undefined;

            spectator.service.getLoggers('', 1).subscribe((page) => (received = page));
            spectator
                .expectOne(`${LOGGING_URL}/loggers?filter=&page=1&per_page=50`, HttpMethod.GET)
                .flush({
                    entity: [
                        createLoggerState({ name: '', level: 'WARN', ownLevel: 'WARN' }),
                        createLoggerState({
                            name: 'com.dotcms.content',
                            ownLevel: null,
                            source: 'INHERITED',
                            inheritedFrom: ''
                        })
                    ],
                    pagination: { currentPage: 1, perPage: 50, totalEntries: 2 }
                });

            expect(received?.items.map((logger) => logger.name)).toEqual([
                'ROOT',
                'com.dotcms.content'
            ]);
            expect(received?.items[1].inheritedFrom).toBe('ROOT');
        });

        it('should name the root logger ROOT in a change the server answers a write with', () => {
            let received: { names: string[] } | undefined;

            spectator.service
                .setLevel('ROOT', 'WARN', null)
                .subscribe((result) => (received = result.change));
            const req = spectator.expectOne(`${LOGGING_URL}/changes`, HttpMethod.POST);
            req.flush({ entity: createLevelChange({ names: [''], level: 'WARN' }) });

            expect(req.request.body.name).toBe('ROOT');
            expect(received?.names).toEqual(['ROOT']);
        });

        it('should name the root logger ROOT in the active changes', () => {
            let received: { changes: { names: string[] }[] } | undefined;

            spectator.service.getActiveChanges().subscribe((active) => (received = active));
            spectator.expectOne(`${LOGGING_URL}/changes/active`, HttpMethod.GET).flush({
                entity: [createLevelChange({ names: ['', 'com.dotcms.auth'] })]
            });

            expect(received?.changes[0].names).toEqual(['ROOT', 'com.dotcms.auth']);
        });

        it('should name the root logger ROOT in the record of changes', () => {
            let received: { items: { names: string[] }[] } | undefined;

            spectator.service.getHistory(1).subscribe((page) => (received = page));
            spectator.expectOne(`${LOGGING_URL}/history?page=1&per_page=50`, HttpMethod.GET).flush({
                entity: [createChangeRecordEntry({ names: [''] })],
                pagination: { currentPage: 1, perPage: 50, totalEntries: 1 }
            });

            expect(received?.items[0].names).toEqual(['ROOT']);
        });
    });

    describe('getAudit', () => {
        it('should GET /api/v1/observability/audit and unwrap the entity', () => {
            const entity = createAvailableAudit();
            let received: unknown;

            spectator.service.getAudit().subscribe((audit: unknown) => (received = audit));

            spectator
                .expectOne('/api/v1/observability/audit', HttpMethod.GET)
                .flush({ entity, errors: [], messages: [] });

            expect(received).toEqual(entity);
        });
    });

    describe('getMetrics', () => {
        it('should GET /api/v1/observability/metrics and unwrap the entity', () => {
            const entity = createMetrics();
            let received: unknown;

            spectator.service.getMetrics().subscribe((metrics: unknown) => (received = metrics));

            spectator
                .expectOne('/api/v1/observability/metrics', HttpMethod.GET)
                .flush({ entity, errors: [], messages: [] });

            expect(received).toEqual(entity);
        });

        it('should pass a failure on to the caller', () => {
            let error: HttpErrorResponse | undefined;

            spectator.service
                .getMetrics()
                .subscribe({ error: (e: HttpErrorResponse) => (error = e) });
            spectator
                .expectOne('/api/v1/observability/metrics', HttpMethod.GET)
                .flush({ message: 'Server error' }, { status: 500, statusText: 'Server Error' });

            expect(error?.status).toBe(500);
        });
    });
});
