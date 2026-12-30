import { createHttpFactory, HttpMethod, SpectatorHttp } from '@openng/spectator/vitest';

import { HttpErrorResponse, HttpRequest } from '@angular/common/http';

import { DotObservabilityLogsService } from './dot-observability-logs.service';

import { createLogEntries, createLogViewerFilter } from '../testing/log-viewer.mocks';

import type { LogEntries } from '../models/log-viewer.models';

describe('DotObservabilityLogsService', () => {
    let spectator: SpectatorHttp<DotObservabilityLogsService>;

    const createService = createHttpFactory(DotObservabilityLogsService);

    beforeEach(() => {
        spectator = createService();
    });

    describe('getLogs', () => {
        it('should GET /api/v1/observability/logs with only the paging set when no filter is set', () => {
            const entity = createLogEntries();
            let received: unknown;

            spectator.service
                .getLogs(createLogViewerFilter(), { after: -1, limit: 2000 })
                .subscribe((answer: LogEntries) => (received = answer));

            const req = spectator.controller.expectOne(
                (request: HttpRequest<unknown>) =>
                    request.method === HttpMethod.GET &&
                    request.url === '/api/v1/observability/logs'
            );
            expect(req.request.params.keys().sort()).toEqual(['after', 'limit']);
            expect(req.request.params.get('after')).toBe('-1');
            expect(req.request.params.get('limit')).toBe('2000');
            req.flush({ entity, errors: [], messages: [] });

            expect(received).toEqual(entity);
        });

        it('should send every set filter, names and parts joined by commas', () => {
            spectator.service
                .getLogs(
                    createLogViewerFilter({
                        level: 'WARN',
                        logger: ['auth', 'Saver'],
                        names: ['com.dotcms.auth', 'com.dotcms.content.Saver'],
                        text: 'denied',
                        from: '2026-12-09T14:00:00.000Z',
                        to: '2026-12-09T15:00:00.000Z'
                    }),
                    { before: 18001, limit: 2000 }
                )
                .subscribe();

            const req = spectator.controller.expectOne(
                (request: HttpRequest<unknown>) =>
                    request.method === HttpMethod.GET &&
                    request.url === '/api/v1/observability/logs'
            );
            const params = req.request.params;
            expect(params.get('level')).toBe('WARN');
            expect(params.get('logger')).toBe('auth,Saver');
            expect(params.get('names')).toBe('com.dotcms.auth,com.dotcms.content.Saver');
            expect(params.get('text')).toBe('denied');
            expect(params.get('from')).toBe('2026-12-09T14:00:00.000Z');
            expect(params.get('to')).toBe('2026-12-09T15:00:00.000Z');
            expect(params.get('before')).toBe('18001');
            expect(params.has('after')).toBe(false);
            expect(params.has('follow')).toBe(false);
            req.flush({ entity: createLogEntries() });
        });

        it('should pass a failure on to the caller', () => {
            let error: HttpErrorResponse | undefined;

            spectator.service
                .getLogs(createLogViewerFilter(), { after: 4 })
                .subscribe({ error: (e: HttpErrorResponse) => (error = e) });
            spectator.controller
                .expectOne(
                    (request: HttpRequest<unknown>) => request.url === '/api/v1/observability/logs'
                )
                .flush(null, { status: 500, statusText: 'Server Error' });

            expect(error?.status).toBe(500);
        });
    });

    describe('all nodes', () => {
        it('should read every node at /logs/cluster with each node cursor in after', () => {
            spectator.service
                .getLogs(createLogViewerFilter({ nodes: 'all', level: 'WARN' }), {
                    after: { a: 12, b: 30 },
                    limit: 2000
                })
                .subscribe();

            const req = spectator.controller.expectOne(
                (request: HttpRequest<unknown>) =>
                    request.url === '/api/v1/observability/logs/cluster'
            );
            expect(req.request.params.get('after')).toBe('a:12,b:30');
            expect(req.request.params.get('level')).toBe('WARN');
            expect(req.request.params.has('limit')).toBe(false);
            req.flush({ entity: createLogEntries() });
        });

        it('should ask every node for its newest page when there is no cursor yet', () => {
            spectator.service
                .getLogs(createLogViewerFilter({ nodes: 'all' }), { after: -1, limit: 2000 })
                .subscribe();

            const req = spectator.controller.expectOne(
                (request: HttpRequest<unknown>) =>
                    request.url === '/api/v1/observability/logs/cluster'
            );
            expect(req.request.params.has('after')).toBe(false);
            req.flush({ entity: createLogEntries() });
        });

        it('should download every node when all nodes are chosen', () => {
            const url = spectator.service.downloadUrl(
                createLogViewerFilter({ nodes: 'all' }),
                'UTC'
            );

            expect(new URLSearchParams(url.split('?')[1]).get('nodes')).toBe('all');
        });
    });

    describe('downloadUrl', () => {
        it('should build the download address with the filters, this node and the zone', () => {
            const url = spectator.service.downloadUrl(
                createLogViewerFilter({ level: 'ERROR', names: ['com.dotcms.auth'], text: 'a b' }),
                'Europe/Paris'
            );

            const [path, query] = url.split('?');
            const params = new URLSearchParams(query);
            expect(path).toBe('/api/v1/observability/logs/download');
            expect(params.get('level')).toBe('ERROR');
            expect(params.get('names')).toBe('com.dotcms.auth');
            expect(params.get('text')).toBe('a b');
            expect(params.get('nodes')).toBe('this');
            expect(params.get('tz')).toBe('Europe/Paris');
            expect(params.has('logger')).toBe(false);
        });
    });
});
