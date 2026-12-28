import { getState } from '@ngrx/signals';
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
    createConfirmation,
    createHealth,
    createLoggingChange,
    createLogProfile,
    createMetrics,
    createNodeConfirmation
} from '../../testing/observability.mocks';
import { ObservabilityStore } from '../observability.store';

import type { ObservabilityLoggingChange } from '../../models/observability.models';

/** A refusal in the shape of the logging contract's error answer. */
function refusal(status: number, errorCode: string, entity: unknown = null): HttpErrorResponse {
    return new HttpErrorResponse({
        status,
        error: {
            entity,
            errors: [{ errorCode, message: `server text for ${errorCode}`, fieldName: null }],
            messages: []
        }
    });
}

const NOW = new Date('2026-12-09T14:01:00Z');

describe('withLogging', () => {
    let spectator: SpectatorService<InstanceType<typeof ObservabilityStore>>;
    let store: InstanceType<typeof ObservabilityStore>;
    let service: DotObservabilityService;
    let httpErrorManager: DotHttpErrorManagerService;

    const createService = createServiceFactory({
        service: ObservabilityStore,
        providers: [mockProvider(DotHttpErrorManagerService)]
    });

    function setUp(overrides: Record<string, Mock> = {}): void {
        spectator = createService({
            providers: [
                // The feature is on, so the access gate goes on to read the user.
                mockProvider(DotPropertiesService, { getKey: vi.fn().mockReturnValue(of(true)) }),
                mockProvider(DotCurrentUserService, {
                    getCurrentUser: vi
                        .fn()
                        .mockReturnValue(of({ admin: true, userId: 'dotcms.org.1' }))
                }),
                mockProvider(DotObservabilityService, {
                    getHealth: vi.fn().mockReturnValue(of(createHealth())),
                    rerunHealth: vi.fn(),
                    getAudit: vi.fn().mockReturnValue(of(createAudit())),
                    getMetrics: vi.fn().mockReturnValue(of(createMetrics())),
                    getActiveChanges: vi
                        .fn()
                        .mockReturnValue(of({ changes: [], generatedAt: NOW.toISOString() })),
                    getLogProfiles: vi.fn().mockReturnValue(of([createLogProfile()])),
                    turnOnProfile: vi.fn(),
                    getChange: vi.fn(),
                    extendChange: vi.fn(),
                    turnOffChange: vi.fn(),
                    ...overrides
                })
            ]
        });
        store = spectator.service;
        service = spectator.inject(DotObservabilityService);
        httpErrorManager = spectator.inject(DotHttpErrorManagerService);
        spectator.flushEffects();
    }

    beforeEach(() => {
        vi.useFakeTimers({ toFake: ['Date'] });
        vi.setSystemTime(NOW);
        Object.defineProperty(document, 'hidden', { configurable: true, get: () => false });
    });

    afterEach(() => {
        vi.useRealTimers();
    });

    describe('current user', () => {
        it('should hold the id of the signed-in administrator', () => {
            setUp();

            expect(store.currentUserId()).toBe('dotcms.org.1');
        });
    });

    describe('active changes', () => {
        it('should load once access is granted', () => {
            const active = [createLoggingChange()];
            setUp({
                getActiveChanges: vi
                    .fn()
                    .mockReturnValue(of({ changes: active, generatedAt: NOW.toISOString() }))
            });

            expect(service.getActiveChanges).toHaveBeenCalledTimes(1);
            expect(store.loggingActive()).toEqual(active);
            expect(store.loggingActiveStatus()).toBe(ComponentStatus.LOADED);
        });

        it('should load again with every refresh and every section switch, on every section', () => {
            setUp();

            store.refresh();
            store.setActiveSection('health');
            store.refresh();
            store.setActiveSection('logging');
            store.refresh();

            // The first read, then a read for each of the three refreshes and the two switches.
            expect(service.getActiveChanges).toHaveBeenCalledTimes(6);
        });

        it('should not read health on the Logging section', () => {
            setUp();
            (service.getHealth as Mock).mockClear();

            store.setActiveSection('logging');
            store.refresh();

            expect(service.getHealth).not.toHaveBeenCalled();
            // The first read, the switch to Logging and the refresh.
            expect(service.getActiveChanges).toHaveBeenCalledTimes(3);
        });

        it('should take the clock offset from the server time of the answer', () => {
            // The browser clock is one minute ahead of the server.
            setUp({
                getActiveChanges: vi
                    .fn()
                    .mockReturnValue(of({ changes: [], generatedAt: '2026-12-09T14:00:00Z' }))
            });

            expect(store.loggingClockOffsetMs()).toBe(-60_000);
        });

        it('should keep a zero offset when the answer has no server time', () => {
            setUp({
                getActiveChanges: vi.fn().mockReturnValue(of({ changes: [], generatedAt: null }))
            });

            expect(store.loggingClockOffsetMs()).toBe(0);
        });

        it('should keep the changes on screen when a later load fails', () => {
            const active = [createLoggingChange()];
            setUp({
                getActiveChanges: vi
                    .fn()
                    .mockReturnValueOnce(of({ changes: active, generatedAt: NOW.toISOString() }))
                    .mockReturnValue(throwError(() => new HttpErrorResponse({ status: 500 })))
            });

            store.loadActiveChanges();

            expect(store.loggingActive()).toEqual(active);
            expect(store.loggingActiveStatus()).toBe(ComponentStatus.LOADED);
            expect(httpErrorManager.handle).not.toHaveBeenCalled();
        });

        it('should say the changes are out of date, with when they last loaded, after a failed load', () => {
            setUp({
                getActiveChanges: vi
                    .fn()
                    .mockReturnValueOnce(
                        of({ changes: [createLoggingChange()], generatedAt: NOW.toISOString() })
                    )
                    .mockReturnValueOnce(throwError(() => new HttpErrorResponse({ status: 500 })))
                    .mockReturnValue(of({ changes: [], generatedAt: NOW.toISOString() }))
            });

            expect(store.loggingActiveStale()).toBe(false);
            expect(store.loggingActiveUpdatedAt()).toBe(NOW.toISOString());

            store.loadActiveChanges();

            expect(store.loggingActiveStale()).toBe(true);
            expect(store.loggingActiveUpdatedAt()).toBe(NOW.toISOString());

            store.loadActiveChanges();

            expect(store.loggingActiveStale()).toBe(false);
        });

        it('should stay in the error state while reads keep failing before any has succeeded', () => {
            setUp({
                getActiveChanges: vi
                    .fn()
                    .mockReturnValue(throwError(() => new HttpErrorResponse({ status: 500 })))
            });
            expect(store.loggingActiveStatus()).toBe(ComponentStatus.ERROR);

            store.loadActiveChanges();

            expect(store.loggingActiveStatus()).toBe(ComponentStatus.ERROR);
            expect(store.loggingActiveStale()).toBe(false);
        });

        it('should drop a read that started before a write, and read again', () => {
            const before = new Subject<{
                changes: ObservabilityLoggingChange[];
                generatedAt: string;
            }>();
            const change = createLoggingChange();
            setUp({
                getActiveChanges: vi
                    .fn()
                    .mockReturnValueOnce(of({ changes: [], generatedAt: NOW.toISOString() }))
                    .mockReturnValueOnce(before)
                    .mockReturnValue(of({ changes: [change], generatedAt: NOW.toISOString() })),
                turnOnProfile: vi.fn().mockReturnValue(of(change))
            });

            store.loadActiveChanges();
            store.turnOnProfile({ profileId: 'sign-in', durationMinutes: 30 });
            before.next({ changes: [], generatedAt: NOW.toISOString() });
            before.complete();

            expect(service.getActiveChanges).toHaveBeenCalledTimes(3);
            expect(store.loggingActive()).toEqual([change]);
        });

        it('should read again when a read that started before a write fails', () => {
            const before = new Subject<{
                changes: ObservabilityLoggingChange[];
                generatedAt: string;
            }>();
            const change = createLoggingChange();
            setUp({
                getActiveChanges: vi
                    .fn()
                    .mockReturnValueOnce(of({ changes: [], generatedAt: NOW.toISOString() }))
                    .mockReturnValueOnce(before)
                    .mockReturnValue(of({ changes: [change], generatedAt: NOW.toISOString() })),
                turnOnProfile: vi.fn().mockReturnValue(of(change))
            });

            store.loadActiveChanges();
            store.turnOnProfile({ profileId: 'sign-in', durationMinutes: 30 });
            before.error(new HttpErrorResponse({ status: 500 }));

            expect(service.getActiveChanges).toHaveBeenCalledTimes(3);
            expect(store.loggingActive()).toEqual([change]);
            expect(store.loggingActiveStale()).toBe(false);
        });

        it('should read the active changes again after a write', () => {
            const change = createLoggingChange();
            setUp({ turnOnProfile: vi.fn().mockReturnValue(of(change)) });

            store.turnOnProfile({ profileId: 'sign-in', durationMinutes: 30 });

            expect(service.getActiveChanges).toHaveBeenCalledTimes(2);
        });

        it('should send an expired session to the shared handler', () => {
            const expired = new HttpErrorResponse({ status: 401 });
            setUp({ getActiveChanges: vi.fn().mockReturnValue(throwError(() => expired)) });

            expect(httpErrorManager.handle).toHaveBeenCalledWith(expired);
        });

        it('should have one request in flight at most', () => {
            setUp({ getActiveChanges: vi.fn().mockReturnValue(new Subject()) });

            store.loadActiveChanges();
            store.loadActiveChanges();

            expect(service.getActiveChanges).toHaveBeenCalledTimes(1);
        });
    });

    describe('profiles', () => {
        it('should load the profiles on request, not with the refresh', () => {
            setUp();

            expect(service.getLogProfiles).not.toHaveBeenCalled();

            store.loadProfiles();

            expect(service.getLogProfiles).toHaveBeenCalledTimes(1);
            expect(store.loggingProfiles()).toEqual([createLogProfile()]);
            expect(store.loggingProfilesStatus()).toBe(ComponentStatus.LOADED);
        });

        it('should report an error when the profiles cannot be loaded', () => {
            setUp({
                getLogProfiles: vi
                    .fn()
                    .mockReturnValue(throwError(() => new HttpErrorResponse({ status: 500 })))
            });

            store.loadProfiles();

            expect(store.loggingProfilesStatus()).toBe(ComponentStatus.ERROR);
        });
        it('should keep the profiles on screen while they load again and after a failed reload', () => {
            const reload = new Subject<never>();
            setUp({
                getLogProfiles: vi
                    .fn()
                    .mockReturnValueOnce(of([createLogProfile()]))
                    .mockReturnValue(reload)
            });

            store.loadProfiles();
            store.loadProfiles();

            expect(store.loggingProfiles()).toEqual([createLogProfile()]);
            expect(store.loggingProfilesStatus()).toBe(ComponentStatus.LOADED);

            reload.error(new HttpErrorResponse({ status: 500 }));

            expect(store.loggingProfiles()).toEqual([createLogProfile()]);
            expect(store.loggingProfilesStatus()).toBe(ComponentStatus.LOADED);
        });
    });

    describe('turn on', () => {
        it('should POST the profile and duration, and hold the result with its confirmations', () => {
            const change = createLoggingChange({ confirmation: createConfirmation() });
            setUp({
                getActiveChanges: vi
                    .fn()
                    .mockReturnValueOnce(of({ changes: [], generatedAt: NOW.toISOString() }))
                    .mockReturnValue(new Subject()),
                turnOnProfile: vi.fn().mockReturnValue(of(change))
            });

            store.turnOnProfile({ profileId: 'sign-in', durationMinutes: 30 });

            expect(service.turnOnProfile).toHaveBeenCalledWith('sign-in', 30);
            expect(store.loggingLastChange()).toEqual(change);
            expect(store.loggingActive()).toEqual([change]);
            expect(store.loggingSaving()).toBe(false);
            expect(store.loggingErrorKey()).toBeNull();
        });

        it('should show progress while the nodes confirm', () => {
            setUp({ turnOnProfile: vi.fn().mockReturnValue(new Subject()) });

            store.turnOnProfile({ profileId: 'sign-in', durationMinutes: 30 });

            expect(store.loggingSaving()).toBe(true);
        });

        it('should offer to extend when the profile is already on', () => {
            const current = createLoggingChange({
                createdBy: { userId: 'dotcms.org.2', name: 'Second Admin' }
            });
            setUp({
                turnOnProfile: vi
                    .fn()
                    .mockReturnValue(
                        throwError(() => refusal(409, 'PROFILE_ALREADY_ACTIVE', current))
                    )
            });

            store.turnOnProfile({ profileId: 'sign-in', durationMinutes: 30 });

            expect(store.loggingConflict()).toEqual(current);
            expect(store.loggingErrorKey()).toBe('observability.error.PROFILE_ALREADY_ACTIVE');
            expect(store.loggingSaving()).toBe(false);
        });

        it('should map the error code to a message key and never keep the server text', () => {
            setUp({
                turnOnProfile: vi
                    .fn()
                    .mockReturnValue(throwError(() => refusal(400, 'DURATION_OUT_OF_RANGE')))
            });

            store.turnOnProfile({ profileId: 'sign-in', durationMinutes: 300 });

            expect(store.loggingErrorKey()).toBe('observability.error.DURATION_OUT_OF_RANGE');
            expect(JSON.stringify(getState(store))).not.toContain('server text');
            expect(httpErrorManager.handle).not.toHaveBeenCalled();
        });

        it('should fall back to a general message when the answer has no error code', () => {
            setUp({
                turnOnProfile: vi
                    .fn()
                    .mockReturnValue(throwError(() => new HttpErrorResponse({ status: 500 })))
            });

            store.turnOnProfile({ profileId: 'sign-in', durationMinutes: 30 });

            expect(store.loggingErrorKey()).toBe('observability.logging.error.generic');
        });

        it('should clear an earlier refusal when a new attempt starts', () => {
            const turnOnProfile = vi
                .fn()
                .mockReturnValueOnce(throwError(() => refusal(400, 'DURATION_OUT_OF_RANGE')))
                .mockReturnValue(new Subject());
            setUp({ turnOnProfile });

            store.turnOnProfile({ profileId: 'sign-in', durationMinutes: 300 });
            store.turnOnProfile({ profileId: 'sign-in', durationMinutes: 30 });

            expect(store.loggingErrorKey()).toBeNull();
            expect(store.loggingConflict()).toBeNull();
        });

        it('should announce that the profile is on', () => {
            setUp({ turnOnProfile: vi.fn().mockReturnValue(of(createLoggingChange())) });

            store.turnOnProfile({ profileId: 'sign-in', durationMinutes: 30 });

            expect(store.loggingAnnouncement()).toEqual({
                key: 'observability.logging.announce.on',
                change: createLoggingChange()
            });
        });
    });

    describe('extend', () => {
        it('should PATCH the minutes and replace the change on screen', () => {
            const before = createLoggingChange();
            const after = createLoggingChange({
                endsAt: '2026-12-09T15:30:00Z',
                confirmation: createConfirmation()
            });
            setUp({
                getActiveChanges: vi
                    .fn()
                    .mockReturnValueOnce(of({ changes: [before], generatedAt: NOW.toISOString() }))
                    .mockReturnValue(new Subject()),
                extendChange: vi.fn().mockReturnValue(of(after))
            });

            store.extendChange({ changeId: 'c-7f3e', extendByMinutes: 60 });

            expect(service.extendChange).toHaveBeenCalledWith('c-7f3e', 60);
            expect(store.loggingActive()).toEqual([after]);
            expect(store.loggingLastChange()).toEqual(after);
        });

        it('should map a refusal past the four-hour cap to its message key', () => {
            setUp({
                extendChange: vi
                    .fn()
                    .mockReturnValue(throwError(() => refusal(400, 'END_TIME_BEYOND_MAXIMUM')))
            });

            store.extendChange({ changeId: 'c-7f3e', extendByMinutes: 240 });

            expect(store.loggingErrorKey()).toBe('observability.error.END_TIME_BEYOND_MAXIMUM');
        });
    });

    describe('turn off', () => {
        it('should DELETE the change, take it off screen and announce it', () => {
            const active = createLoggingChange();
            const ended = createLoggingChange({ state: 'TURNED_OFF' });
            setUp({
                getActiveChanges: vi
                    .fn()
                    .mockReturnValueOnce(of({ changes: [active], generatedAt: NOW.toISOString() }))
                    .mockReturnValue(new Subject()),
                turnOffChange: vi.fn().mockReturnValue(of(ended))
            });

            store.turnOffChange('c-7f3e');

            expect(service.turnOffChange).toHaveBeenCalledWith('c-7f3e');
            expect(store.loggingActive()).toEqual([]);
            expect(store.loggingAnnouncement()).toEqual({
                key: 'observability.logging.announce.off',
                change: ended
            });
        });

        it('should take an already ended change off screen too', () => {
            setUp({
                getActiveChanges: vi
                    .fn()
                    .mockReturnValue(
                        of({ changes: [createLoggingChange()], generatedAt: NOW.toISOString() })
                    ),
                turnOffChange: vi
                    .fn()
                    .mockReturnValue(throwError(() => refusal(409, 'CHANGE_NOT_ACTIVE')))
            });

            store.turnOffChange('c-7f3e');

            expect(store.loggingActive()).toEqual([]);
            expect(store.loggingNoticeErrorKey()).toBe('observability.error.CHANGE_NOT_ACTIVE');
        });
    });

    describe('turn off from the notice', () => {
        it('should send a turn-off for each row, even while another one waits', () => {
            setUp({ turnOffChange: vi.fn().mockReturnValue(new Subject()) });

            store.turnOffChange('c-1');
            store.turnOffChange('c-2');

            expect(service.turnOffChange).toHaveBeenCalledWith('c-1');
            expect(service.turnOffChange).toHaveBeenCalledWith('c-2');
        });

        it('should ignore a second turn-off of a change whose turn-off is still waiting', () => {
            const pending = new Subject<ObservabilityLoggingChange>();
            setUp({ turnOffChange: vi.fn().mockReturnValue(pending) });

            store.turnOffChange('c-1');
            store.turnOffChange('c-1');

            expect(service.turnOffChange).toHaveBeenCalledTimes(1);
            expect(store.loggingTurningOff()).toEqual(['c-1']);

            pending.next(createLoggingChange({ changeId: 'c-1', state: 'TURNED_OFF' }));
            pending.complete();

            expect(store.loggingTurningOff()).toEqual([]);
        });

        it('should leave the saving state and result of the dialog alone', () => {
            const dialogResult = createLoggingChange({ changeId: 'c-dialog' });
            const pending = new Subject<ObservabilityLoggingChange>();
            setUp({
                turnOnProfile: vi.fn().mockReturnValue(of(dialogResult)),
                turnOffChange: vi.fn().mockReturnValue(pending)
            });
            store.turnOnProfile({ profileId: 'sign-in', durationMinutes: 30 });

            store.turnOffChange('c-1');

            expect(store.loggingSaving()).toBe(false);
            expect(store.loggingLastChange()).toEqual(dialogResult);

            pending.next(createLoggingChange({ changeId: 'c-1', state: 'TURNED_OFF' }));
            pending.complete();

            expect(store.loggingSaving()).toBe(false);
            expect(store.loggingLastChange()).toEqual(dialogResult);
            expect(store.loggingErrorKey()).toBeNull();
        });

        it('should keep the error of the dialog when a turn-off is refused', () => {
            setUp({
                turnOnProfile: vi
                    .fn()
                    .mockReturnValue(throwError(() => refusal(400, 'DURATION_OUT_OF_RANGE'))),
                turnOffChange: vi
                    .fn()
                    .mockReturnValue(throwError(() => refusal(409, 'CHANGE_NOT_ACTIVE')))
            });
            store.turnOnProfile({ profileId: 'sign-in', durationMinutes: 30 });

            store.turnOffChange('c-1');

            expect(store.loggingErrorKey()).toBe('observability.error.DURATION_OUT_OF_RANGE');
            expect(store.loggingNoticeErrorKey()).toBe('observability.error.CHANGE_NOT_ACTIVE');
        });

        it('should let the turn-offs of two rows finish without disturbing each other', () => {
            const first = new Subject<ObservabilityLoggingChange>();
            const second = new Subject<ObservabilityLoggingChange>();
            setUp({
                getActiveChanges: vi
                    .fn()
                    .mockReturnValueOnce(
                        of({
                            changes: [
                                createLoggingChange({ changeId: 'c-1' }),
                                createLoggingChange({ changeId: 'c-2' })
                            ],
                            generatedAt: NOW.toISOString()
                        })
                    )
                    .mockReturnValue(new Subject()),
                turnOffChange: vi.fn().mockReturnValueOnce(first).mockReturnValueOnce(second)
            });

            store.turnOffChange('c-1');
            store.turnOffChange('c-2');
            first.next(createLoggingChange({ changeId: 'c-1', state: 'TURNED_OFF' }));
            first.complete();

            expect(store.loggingTurningOff()).toEqual(['c-2']);
            expect(store.loggingActive().map((change) => change.changeId)).toEqual(['c-2']);

            second.next(createLoggingChange({ changeId: 'c-2', state: 'TURNED_OFF' }));
            second.complete();

            expect(store.loggingTurningOff()).toEqual([]);
            expect(store.loggingActive()).toEqual([]);
        });

        it('should let a row be turned off again after a refusal or a network error', () => {
            setUp({
                turnOffChange: vi
                    .fn()
                    .mockReturnValueOnce(throwError(() => refusal(400, 'INVALID_CHANGE_TYPE')))
                    .mockReturnValue(throwError(() => new HttpErrorResponse({ status: 0 })))
            });

            store.turnOffChange('c-1');
            expect(store.loggingTurningOff()).toEqual([]);

            store.turnOffChange('c-1');
            expect(store.loggingTurningOff()).toEqual([]);
            expect(service.turnOffChange).toHaveBeenCalledTimes(2);
        });

        it('should forget a refusal shown in the notice once its change is gone from a read', () => {
            setUp({
                getActiveChanges: vi
                    .fn()
                    .mockReturnValueOnce(
                        of({
                            changes: [createLoggingChange({ changeId: 'c-1' })],
                            generatedAt: NOW.toISOString()
                        })
                    )
                    .mockReturnValue(of({ changes: [], generatedAt: NOW.toISOString() })),
                turnOffChange: vi
                    .fn()
                    .mockReturnValue(throwError(() => new HttpErrorResponse({ status: 500 })))
            });

            store.turnOffChange('c-1');
            expect(store.loggingNoticeErrorKey()).toBe('observability.logging.error.generic');

            store.loadActiveChanges();

            expect(store.loggingNoticeErrorKey()).toBeNull();
        });

        it('should hold a refused turn-off for the notice to show', () => {
            setUp({
                turnOffChange: vi
                    .fn()
                    .mockReturnValue(throwError(() => new HttpErrorResponse({ status: 500 })))
            });

            store.turnOffChange('c-1');

            expect(store.loggingNoticeErrorKey()).toBe('observability.logging.error.generic');
        });

        it('should clear a refusal shown in the notice when a new turn-off starts', () => {
            setUp({
                turnOffChange: vi
                    .fn()
                    .mockReturnValueOnce(throwError(() => new HttpErrorResponse({ status: 500 })))
                    .mockReturnValue(new Subject())
            });

            store.turnOffChange('c-1');
            store.turnOffChange('c-1');

            expect(store.loggingNoticeErrorKey()).toBeNull();
        });
    });

    describe('recheck confirmations', () => {
        it('should read the change again and update its confirmations', () => {
            const partial = createLoggingChange({
                confirmation: createConfirmation({
                    confirmed: 1,
                    complete: false,
                    nodes: [
                        createNodeConfirmation(),
                        createNodeConfirmation({
                            serverId: 'e5f6a7b8',
                            name: 'dotcms-node-2',
                            self: false,
                            state: 'NOT_CONFIRMED',
                            confirmedAt: null
                        })
                    ]
                })
            });
            const complete = createLoggingChange({ confirmation: createConfirmation() });
            setUp({
                turnOnProfile: vi.fn().mockReturnValue(of(partial)),
                getChange: vi.fn().mockReturnValue(of(complete))
            });
            store.turnOnProfile({ profileId: 'sign-in', durationMinutes: 30 });

            store.recheckConfirmations('c-7f3e');

            expect(service.getChange).toHaveBeenCalledWith('c-7f3e');
            expect(store.loggingLastChange()?.confirmation).toEqual(createConfirmation());
        });

        it('should say so when the recheck fails', () => {
            setUp({
                getChange: vi
                    .fn()
                    .mockReturnValue(throwError(() => new HttpErrorResponse({ status: 500 })))
            });

            store.recheckConfirmations('c-7f3e');

            expect(store.loggingErrorKey()).toBe('observability.logging.error.generic');
        });

        it('should never read a change by itself on refresh', () => {
            setUp();

            store.refresh();

            expect(service.getChange).not.toHaveBeenCalled();
        });
    });

    describe('clear result', () => {
        it('should forget the last result, refusal and offer to extend', () => {
            const current: ObservabilityLoggingChange = createLoggingChange();
            setUp({
                turnOnProfile: vi
                    .fn()
                    .mockReturnValue(
                        throwError(() => refusal(409, 'PROFILE_ALREADY_ACTIVE', current))
                    )
            });
            store.turnOnProfile({ profileId: 'sign-in', durationMinutes: 30 });

            store.clearLoggingResult();

            expect(store.loggingLastChange()).toBeNull();
            expect(store.loggingErrorKey()).toBeNull();
            expect(store.loggingConflict()).toBeNull();
        });
    });
});
