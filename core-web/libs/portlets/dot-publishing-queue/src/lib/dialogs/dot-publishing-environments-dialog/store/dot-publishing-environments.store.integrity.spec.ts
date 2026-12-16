import { createServiceFactory, mockProvider, SpectatorService } from '@openng/spectator/vitest';
import { of, throwError } from 'rxjs';
import { vi } from 'vitest';

import { HttpErrorResponse } from '@angular/common/http';

import {
    DotHttpErrorManagerService,
    DotLicenseService,
    DotMessageService,
    DotPublishingEnvironmentsService
} from '@dotcms/data-access';
import { DotPublishingEnvironmentsListing } from '@dotcms/dotcms-models';
import { MockDotMessageService } from '@dotcms/utils-testing';

import { DotPublishingEnvironmentsStore } from './dot-publishing-environments.store';

import {
    createEndpoint,
    createEnvironmentsServiceMock
} from '../testing/dot-publishing-environments.mocks';

const LISTING: DotPublishingEnvironmentsListing = {
    canRequestToken: true,
    environments: [
        {
            id: 'env-one',
            name: 'One',
            pushMode: 'PUSH_TO_ONE',
            whoCanSend: [],
            endpoints: [createEndpoint('a'), createEndpoint('b')]
        },
        {
            id: 'env-all',
            name: 'All',
            pushMode: 'PUSH_TO_ALL',
            whoCanSend: [],
            endpoints: [createEndpoint('c'), createEndpoint('d'), createEndpoint('s3', 'awss3')]
        }
    ]
};

/** Polling interval of a running check, as the legacy tab polls. */
const POLL_MS = 5000;

describe('DotPublishingEnvironmentsStore — push history and integrity (US5)', () => {
    let spectator: SpectatorService<InstanceType<typeof DotPublishingEnvironmentsStore>>;
    let store: InstanceType<typeof DotPublishingEnvironmentsStore>;

    const service = createEnvironmentsServiceMock();

    const createService = createServiceFactory({
        service: DotPublishingEnvironmentsStore,
        providers: [
            mockProvider(DotPublishingEnvironmentsService, service),
            mockProvider(DotHttpErrorManagerService),
            {
                provide: DotMessageService,
                useValue: new MockDotMessageService({
                    push_publish_integrity_conflicts_discarded: 'Conflicts discarded'
                })
            },
            mockProvider(DotLicenseService, {
                isProfessional: vi.fn(() => of(true)),
                isPlatform: vi.fn(() => of(true))
            })
        ]
    });

    beforeEach(() => {
        vi.useFakeTimers();
        service.getEnvironments.mockReset().mockReturnValue(of(structuredClone(LISTING)));
        service.deletePushHistory.mockReset().mockReturnValue(of(true));
        service.checkIntegrity
            .mockReset()
            .mockReturnValue(of({ success: true, message: 'Started' }));
        service.integrityStatus
            .mockReset()
            .mockReturnValue(of({ status: 'nopresent', message: 'No checking process found' }));
        service.integrityResult.mockReset().mockReturnValue(of({}));
        service.fixConflicts.mockReset().mockReturnValue(of({ success: true, message: 'Fixed' }));
        // The server answers a discard with an empty body.
        service.discardConflicts.mockReset().mockReturnValue(of(undefined));

        spectator = createService();
        store = spectator.service;
        store.load();
    });

    afterEach(() => vi.useRealTimers());

    describe('where Check Integrity is offered (FR-032)', () => {
        it('only on the first endpoint of a Push to One environment', () => {
            expect(store.canCheckIntegrity('env-one', 'a')).toBe(true);
            expect(store.canCheckIntegrity('env-one', 'b')).toBe(false);
        });

        it('on every dotCMS endpoint of a Push to All environment, never on a static one', () => {
            expect(store.canCheckIntegrity('env-all', 'c')).toBe(true);
            expect(store.canCheckIntegrity('env-all', 'd')).toBe(true);
            expect(store.canCheckIntegrity('env-all', 's3')).toBe(false);
        });

        it('never on an endpoint that is new or has unsaved changes (FR-030)', () => {
            store.setEndpointEnabled('env-all', 'c', false);
            const created = store.addEndpoint('env-all', {
                name: 'E',
                protocol: 'http',
                address: 'e.example.com',
                port: '80',
                enabled: true,
                token: 't',
                properties: null
            });

            expect(store.canCheckIntegrity('env-all', 'c')).toBe(false);
            expect(store.canCheckIntegrity('env-all', created)).toBe(false);
        });

        it('offers Delete Push History only on a saved environment with no unsaved changes', () => {
            expect(store.canDeletePushHistory('env-one')).toBe(true);

            store.updateEnvironment('env-one', {
                name: 'One!',
                pushMode: 'PUSH_TO_ONE',
                whoCanSend: []
            });
            const created = store.addEnvironment({
                name: 'New',
                pushMode: 'PUSH_TO_ONE',
                whoCanSend: []
            });

            expect(store.canDeletePushHistory('env-one')).toBe(false);
            expect(store.canDeletePushHistory(created)).toBe(false);
        });
    });

    describe('running a check (FR-033)', () => {
        it('shows the check running and follows it every 5 seconds until it finishes in sync', () => {
            service.integrityStatus
                .mockReturnValueOnce(of({ status: 'processing', message: 'Success' }))
                .mockReturnValueOnce(of({ status: 'noConflicts', message: 'Success' }));

            // Opening the dialog already asked each eligible endpoint once; count from here.
            service.integrityStatus.mockClear();
            store.checkIntegrity('env-one', 'a');

            expect(store.integrity()['a']).toEqual({ state: 'checking' });
            expect(store.banner()).toEqual({
                kind: 'checking',
                environmentId: 'env-one',
                endpointName: 'A'
            });

            vi.advanceTimersByTime(POLL_MS);
            expect(store.integrity()['a']).toEqual({ state: 'checking' });

            vi.advanceTimersByTime(POLL_MS);
            expect(store.integrity()['a']).toEqual({ state: 'inSync' });
            expect(store.banner()).toEqual({
                kind: 'inSync',
                environmentId: 'env-one',
                endpointName: 'A'
            });

            vi.advanceTimersByTime(POLL_MS * 3);
            expect(service.integrityStatus).toHaveBeenCalledTimes(2);
        });

        it("reports a check that could not start with the server's message", () => {
            service.checkIntegrity.mockReturnValue(
                throwError(
                    () =>
                        new HttpErrorResponse({
                            status: 500,
                            error: 'Error initializing the integrity checking process for End Point server: [a]'
                        })
                )
            );

            store.checkIntegrity('env-one', 'a');

            expect(store.integrity()['a']).toBeUndefined();
            expect(store.banner()).toEqual({
                kind: 'couldNotStart',
                environmentId: 'env-one',
                endpointName: 'A',
                message:
                    'Error initializing the integrity checking process for End Point server: [a]'
            });
        });

        it('loads the conflicts and opens the results when the check finds some', () => {
            service.integrityStatus.mockReturnValue(of({ status: 'finished', message: 'Success' }));
            const folders = {
                title: 'Folders',
                columns: ['folder'],
                values: [{ folder: '/news' }]
            };
            service.integrityResult.mockReturnValue(of({ folders }));

            store.checkIntegrity('env-one', 'a');
            vi.advanceTimersByTime(POLL_MS);

            expect(store.integrity()['a']).toEqual({ state: 'conflicts' });
            expect(store.conflicts()).toEqual({ endpointId: 'a', results: { folders } });
        });

        it('follows a check already running when the dialog opens', () => {
            service.integrityStatus.mockImplementation((id: string) =>
                of({ status: id === 'c' ? 'processing' : 'nopresent', message: 'Success' })
            );

            spectator = createService();
            store = spectator.service;
            store.load();

            expect(store.integrity()['c']).toEqual({ state: 'checking' });
            expect(store.integrity()['a']).toBeUndefined();
        });

        it('shows the Checking integrity banner for a check already running when the dialog opens', () => {
            service.integrityStatus.mockImplementation((id: string) =>
                of({ status: id === 'a' ? 'processing' : 'nopresent', message: 'Success' })
            );

            spectator = createService();
            store = spectator.service;
            store.load();

            expect(store.banner()).toEqual({
                kind: 'checking',
                environmentId: 'env-one',
                endpointName: 'A'
            });
        });

        it('reports a running check whose status could not be read instead of dropping it', () => {
            service.integrityStatus.mockImplementation((id: string) =>
                id === 'a'
                    ? throwError(
                          () =>
                              new HttpErrorResponse({
                                  status: 500,
                                  error: { message: 'Receiver timed out' }
                              })
                      )
                    : of({ status: 'nopresent', message: '' })
            );

            spectator = createService();
            store = spectator.service;
            store.load();

            expect(store.banner()).toEqual({
                kind: 'checkFailed',
                environmentId: 'env-one',
                endpointName: 'A',
                message: 'Receiver timed out'
            });
        });

        it('reports a check the server no longer has instead of leaving it running', () => {
            service.integrityStatus.mockReturnValue(
                of({ status: 'nopresent', message: 'No checking process found' })
            );

            store.checkIntegrity('env-one', 'a');
            vi.advanceTimersByTime(POLL_MS);

            expect(store.integrity()['a']).toBeUndefined();
            expect(store.banner()).toEqual({
                kind: 'checkFailed',
                environmentId: 'env-one',
                endpointName: 'A',
                message: 'No checking process found'
            });
        });

        it('reports conflicts that could not be loaded instead of leaving the check running', () => {
            service.integrityStatus.mockReturnValue(of({ status: 'finished', message: 'Success' }));
            service.integrityResult.mockReturnValue(
                throwError(
                    () =>
                        new HttpErrorResponse({
                            status: 500,
                            error: { message: 'Results expired' }
                        })
                )
            );

            store.checkIntegrity('env-one', 'a');
            vi.advanceTimersByTime(POLL_MS);

            expect(store.conflicts()).toBeNull();
            expect(store.banner()).toEqual({
                kind: 'checkFailed',
                environmentId: 'env-one',
                endpointName: 'A',
                message: 'Results expired'
            });
        });

        it('clears the banner when another environment is selected', () => {
            store.checkIntegrity('env-one', 'a');

            store.select('env-all');

            expect(store.banner()).toBeNull();
        });
    });

    describe('resolving conflicts (FR-034)', () => {
        beforeEach(() => {
            service.integrityStatus.mockReturnValue(of({ status: 'finished', message: 'Success' }));
            service.integrityResult.mockReturnValue(
                of({
                    folders: { title: 'Folders', columns: ['folder'], values: [{ folder: '/a' }] },
                    hosts: { title: 'Sites', columns: ['host'], values: [{ host: 'b' }] }
                })
            );
            store.checkIntegrity('env-one', 'a');
            vi.advanceTimersByTime(POLL_MS);
        });

        it('fixes one kind on the chosen side and takes it off the results', () => {
            store.fixConflicts('folders', 'remote');

            expect(service.fixConflicts).toHaveBeenCalledWith('a', 'folders', 'remote');
            expect(Object.keys(store.conflicts()?.results ?? {})).toEqual(['hosts']);
            expect(store.conflictMessage()).toEqual({ kind: 'success', message: 'Fixed' });
        });

        it('discards one kind, says so, and keeps the other kinds listed', () => {
            store.discardConflicts('folders');

            expect(service.discardConflicts).toHaveBeenCalledWith('a', 'folders');
            expect(Object.keys(store.conflicts()?.results ?? {})).toEqual(['hosts']);
            expect(store.conflictMessage()).toEqual({
                kind: 'success',
                message: 'Conflicts discarded'
            });
        });

        it('reports a discard the server refused', () => {
            service.discardConflicts.mockReturnValue(
                throwError(() => new HttpErrorResponse({ status: 500, error: { message: 'boom' } }))
            );

            store.discardConflicts('folders');

            expect(Object.keys(store.conflicts()?.results ?? {})).toEqual(['folders', 'hosts']);
            expect(store.conflictMessage()?.kind).toBe('error');
        });

        it('discards one kind and closes the results once nothing is left', () => {
            store.discardConflicts('folders');
            store.discardConflicts('hosts');

            expect(service.discardConflicts).toHaveBeenCalledWith('a', 'hosts');
            expect(store.conflicts()).toBeNull();
        });
    });

    describe('push history (FR-031)', () => {
        it('deletes it at once and says the next push resends everything', () => {
            store.deletePushHistory('env-one');

            expect(service.deletePushHistory).toHaveBeenCalledWith('env-one');
            expect(store.banner()).toEqual({ kind: 'historyDeleted', environmentId: 'env-one' });
        });

        it("shows the server's answer when it could not be deleted", () => {
            service.deletePushHistory.mockReturnValue(of(false));

            store.deletePushHistory('env-one');

            expect(store.banner()).toEqual({ kind: 'historyNotDeleted', environmentId: 'env-one' });
        });

        it("shows the server's message when the request to delete it fails", () => {
            service.deletePushHistory.mockReturnValue(
                throwError(
                    () =>
                        new HttpErrorResponse({
                            status: 403,
                            error: { message: 'You do not have permission' }
                        })
                )
            );

            store.deletePushHistory('env-one');

            expect(store.banner()).toEqual({
                kind: 'historyNotDeleted',
                environmentId: 'env-one',
                message: 'You do not have permission'
            });
        });
    });
});
