import { vi } from 'vitest';

import { ActivatedRoute, Router } from '@angular/router';

import {
    logViewerLink,
    navigateToLogViewerFilter,
    parseLogViewerParams,
    toLogViewerParams
} from './log-viewer-query-params';

import { createLogViewerFilter } from '../../testing/log-viewer.mocks';

describe('log viewer query params', () => {
    describe('parseLogViewerParams', () => {
        it('should give the default filter for an address without parameters', () => {
            expect(parseLogViewerParams({})).toEqual(createLogViewerFilter());
        });

        it('should read every parameter of the address', () => {
            expect(
                parseLogViewerParams({
                    level: 'WARN',
                    logger: 'auth,Saver',
                    names: 'com.dotcms.auth,com.dotcms.content.Saver$Inner',
                    text: 'access denied',
                    from: '2026-12-09T14:00:00.000Z',
                    to: '2026-12-09T15:00:00.000Z',
                    nodes: 'all',
                    follow: 'false'
                })
            ).toEqual(
                createLogViewerFilter({
                    level: 'WARN',
                    logger: ['auth', 'Saver'],
                    names: ['com.dotcms.auth', 'com.dotcms.content.Saver$Inner'],
                    text: 'access denied',
                    from: '2026-12-09T14:00:00.000Z',
                    to: '2026-12-09T15:00:00.000Z',
                    nodes: 'all',
                    follow: false
                })
            );
        });

        it('should ignore an unknown level, empty terms and unknown node or follow values', () => {
            expect(
                parseLogViewerParams({
                    level: 'VERBOSE',
                    logger: 'a,, ,b',
                    nodes: 'some',
                    follow: 'maybe'
                })
            ).toEqual(createLogViewerFilter({ logger: ['a', 'b'] }));
        });
    });

    describe('toLogViewerParams', () => {
        it('should leave out everything that is at its default', () => {
            expect(toLogViewerParams(createLogViewerFilter())).toEqual({});
        });

        it('should round-trip every filter through the address', () => {
            const filter = createLogViewerFilter({
                level: 'DEBUG',
                logger: ['auth'],
                names: ['com.dotcms.auth', 'com.dotcms.rest'],
                text: '<b>literal</b>',
                from: '2026-12-09T14:00:00.000Z',
                to: '2026-12-09T15:00:00.000Z',
                nodes: 'all',
                follow: false
            });

            expect(parseLogViewerParams(toLogViewerParams(filter))).toEqual(filter);
        });
    });

    describe('navigateToLogViewerFilter', () => {
        it('should replace the address, adding no history entry', () => {
            const router = { navigate: vi.fn() } as unknown as Router;
            const route = {} as ActivatedRoute;

            navigateToLogViewerFilter(router, route, createLogViewerFilter({ level: 'ERROR' }));

            expect(router.navigate).toHaveBeenCalledWith([], {
                relativeTo: route,
                queryParams: { level: 'ERROR' },
                replaceUrl: true
            });
        });
    });

    describe('logViewerLink', () => {
        it('should open the Log viewer on the package and class names of an active profile', () => {
            expect(
                logViewerLink({ names: ['com.dotcms.auth', 'com.dotcms.rest.AuthResource'] })
            ).toEqual({
                commands: ['/observability-beta', 'logs'],
                queryParams: { names: 'com.dotcms.auth,com.dotcms.rest.AuthResource' }
            });
        });

        it('should open the Log viewer with no name filter for a change on the root logger', () => {
            expect(logViewerLink({ names: ['ROOT'] })).toEqual({
                commands: ['/observability-beta', 'logs'],
                queryParams: {}
            });
        });

        it('should open the Log viewer with no name filter for a change on the root logger as the server stores it', () => {
            expect(logViewerLink({ names: [''], from: '2026-12-09T14:00:00Z' })).toEqual({
                commands: ['/observability-beta', 'logs'],
                queryParams: { from: '2026-12-09T14:00:00Z' }
            });
        });

        it('should drop the name filter when a change holds the root logger and another name', () => {
            expect(logViewerLink({ names: ['ROOT', 'com.dotcms.content'] }).queryParams).toEqual(
                {}
            );
            expect(logViewerLink({ names: ['com.dotcms.content', ''] }).queryParams).toEqual({});
        });

        it('should open the Log viewer on the names of a level change', () => {
            expect(logViewerLink({ names: ['com.dotcms.content'] }).queryParams).toEqual({
                names: 'com.dotcms.content'
            });
        });

        it('should open a record entry from the time of the change to its end once ended', () => {
            expect(
                logViewerLink({
                    names: ['com.dotcms.content'],
                    from: '2026-12-09T14:00:00.000Z',
                    to: '2026-12-09T14:30:00.000Z'
                }).queryParams
            ).toEqual({
                names: 'com.dotcms.content',
                from: '2026-12-09T14:00:00.000Z',
                to: '2026-12-09T14:30:00.000Z'
            });
        });

        it('should leave the end open for a record entry whose change has not ended', () => {
            expect(
                logViewerLink({
                    names: ['com.dotcms.content'],
                    from: '2026-12-09T14:00:00.000Z',
                    to: null
                }).queryParams
            ).toEqual({ names: 'com.dotcms.content', from: '2026-12-09T14:00:00.000Z' });
        });
    });
});
