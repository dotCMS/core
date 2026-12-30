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
    createChangeRecordEntry,
    createConfirmation,
    createHealth,
    createLevelChange,
    createLoggerState,
    createLoggingChange,
    createLogProfile,
    createMetrics,
    createNodeConfirmation
} from '../../testing/observability.mocks';
import { ObservabilityStore } from '../observability.store';

import type { ObservabilityLoggingChange } from '../../models/observability.models';

/** What the service answers to a level change: the change and the notes the server sent with it. */
function applied(
    change: ObservabilityLoggingChange,
    messages: string[] = []
): { change: ObservabilityLoggingChange; messages: string[] } {
    return { change, messages };
}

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

/**
 * Answers the first read of the active changes and holds the ones after, so a test checks what a
 * write itself put on screen rather than the read that follows it.
 */
function firstReadOnly(): Mock {
    return vi
        .fn()
        .mockReturnValueOnce(of({ changes: [], generatedAt: NOW.toISOString() }))
        .mockReturnValue(new Subject());
}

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
                    getNodes: vi.fn().mockReturnValue(of([])),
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
                    getLoggers: vi
                        .fn()
                        .mockReturnValue(of({ items: [createLoggerState()], totalEntries: 1 })),
                    setLevel: vi.fn(),
                    getHistory: vi
                        .fn()
                        .mockReturnValue(
                            of({ items: [createChangeRecordEntry()], totalEntries: 1 })
                        ),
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
        it('should drop the result of a write still in flight, but keep the change', () => {
            const pending = new Subject<ObservabilityLoggingChange>();
            const change = createLoggingChange();
            setUp({
                getActiveChanges: firstReadOnly(),
                turnOnProfile: vi.fn().mockReturnValue(pending)
            });
            store.turnOnProfile({ profileId: 'sign-in', durationMinutes: 30 });

            store.clearLoggingResult();
            pending.next(change);
            pending.complete();

            expect(store.loggingLastChange()).toBeNull();
            expect(store.loggingSaving()).toBe(false);
            expect(store.loggingActive()).toEqual([change]);
            expect(store.loggingAnnouncement()?.change).toEqual(change);
        });

        it('should drop the refusal of a write still in flight', () => {
            const pending = new Subject<ObservabilityLoggingChange>();
            setUp({ turnOnProfile: vi.fn().mockReturnValue(pending) });
            store.turnOnProfile({ profileId: 'sign-in', durationMinutes: 30 });

            store.clearLoggingResult();
            pending.error(refusal(409, 'PROFILE_ALREADY_ACTIVE', createLoggingChange()));

            expect(store.loggingConflict()).toBeNull();
            expect(store.loggingErrorKey()).toBeNull();
            expect(store.loggingSaving()).toBe(false);
        });

        it('should drop the answer of a recheck still in flight', () => {
            const pending = new Subject<ObservabilityLoggingChange>();
            setUp({ getChange: vi.fn().mockReturnValue(pending) });
            store.recheckConfirmations('c-7f3e');

            store.clearLoggingResult();
            pending.next(createLoggingChange());

            expect(store.loggingLastChange()).toBeNull();
        });

        it('should drop the failure of a recheck still in flight', () => {
            const pending = new Subject<ObservabilityLoggingChange>();
            setUp({ getChange: vi.fn().mockReturnValue(pending) });
            store.recheckConfirmations('c-7f3e');

            store.clearLoggingResult();
            pending.error(new HttpErrorResponse({ status: 500 }));

            expect(store.loggingErrorKey()).toBeNull();
        });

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

    describe('logger search', () => {
        it('should not read the loggers until asked', () => {
            setUp();

            expect(service.getLoggers).not.toHaveBeenCalled();
            expect(store.loggersStatus()).toBe(ComponentStatus.INIT);
        });

        it('should read one page of the loggers matching part of a name', () => {
            const loggers = [
                createLoggerState({ name: 'com.dotcms.content.business' }),
                createLoggerState({ name: 'com.dotcms.content.business.Helper' })
            ];
            setUp({
                getLoggers: vi.fn().mockReturnValue(of({ items: loggers, totalEntries: 120 }))
            });

            store.searchLoggers({ filter: 'content.business', page: 2 });

            expect(service.getLoggers).toHaveBeenCalledWith('content.business', 2);
            expect(store.loggers()).toEqual(loggers);
            expect(store.loggersTotal()).toBe(120);
            expect(store.loggersPage()).toBe(2);
            expect(store.loggersFilter()).toBe('content.business');
            expect(store.loggersStatus()).toBe(ComponentStatus.LOADED);
        });

        it('should count each answered search, whether it loaded or failed', () => {
            setUp({
                getLoggers: vi
                    .fn()
                    .mockReturnValueOnce(of({ items: [createLoggerState()], totalEntries: 1 }))
                    .mockReturnValueOnce(throwError(() => new HttpErrorResponse({ status: 500 })))
                    .mockReturnValue(new Subject())
            });
            const before = store.loggersAnswers();

            store.searchLoggers({ filter: '', page: 1 });
            store.searchLoggers({ filter: '', page: 1 });
            store.searchLoggers({ filter: '', page: 1 });

            expect(store.loggersAnswers()).toBe(before + 2);
        });

        it('should show loading while the first search waits', () => {
            setUp({ getLoggers: vi.fn().mockReturnValue(new Subject()) });

            store.searchLoggers({ filter: '', page: 1 });

            expect(store.loggersStatus()).toBe(ComponentStatus.LOADING);
        });

        it('should keep only the answer to the latest search', () => {
            const first = new Subject<{ items: unknown[]; totalEntries: number }>();
            const latest = [createLoggerState({ name: 'com.dotcms.rendering.Engine' })];
            setUp({
                getLoggers: vi
                    .fn()
                    .mockReturnValueOnce(first)
                    .mockReturnValue(of({ items: latest, totalEntries: 1 }))
            });

            store.searchLoggers({ filter: 'cont', page: 1 });
            store.searchLoggers({ filter: 'rendering', page: 1 });
            first.next({ items: [createLoggerState()], totalEntries: 1 });

            expect(store.loggers()).toEqual(latest);
        });

        it('should not keep the rows of another search while a new search waits', () => {
            setUp({
                getLoggers: vi
                    .fn()
                    .mockReturnValueOnce(of({ items: [createLoggerState()], totalEntries: 1 }))
                    .mockReturnValue(new Subject())
            });
            store.searchLoggers({ filter: 'content', page: 1 });

            store.searchLoggers({ filter: 'rendering', page: 1 });

            expect(store.loggers()).toEqual([]);
            expect(store.loggersStatus()).toBe(ComponentStatus.LOADING);
        });

        it('should not keep the rows of another page after that page fails to load', () => {
            setUp({
                getLoggers: vi
                    .fn()
                    .mockReturnValueOnce(of({ items: [createLoggerState()], totalEntries: 120 }))
                    .mockReturnValue(throwError(() => new HttpErrorResponse({ status: 500 })))
            });
            store.searchLoggers({ filter: 'content', page: 1 });

            store.searchLoggers({ filter: 'content', page: 2 });

            expect(store.loggers()).toEqual([]);
            expect(store.loggersStatus()).toBe(ComponentStatus.ERROR);
        });

        it('should keep the rows while the same search is read again', () => {
            const rows = [createLoggerState()];
            setUp({
                getLoggers: vi
                    .fn()
                    .mockReturnValueOnce(of({ items: rows, totalEntries: 1 }))
                    .mockReturnValue(new Subject())
            });
            store.searchLoggers({ filter: 'content', page: 1 });

            store.searchLoggers({ filter: 'content', page: 1 });

            expect(store.loggers()).toEqual(rows);
            expect(store.loggersStatus()).toBe(ComponentStatus.LOADED);
        });

        it('should report an error when the search fails', () => {
            setUp({
                getLoggers: vi
                    .fn()
                    .mockReturnValue(throwError(() => new HttpErrorResponse({ status: 500 })))
            });

            store.searchLoggers({ filter: 'content', page: 1 });

            expect(store.loggersStatus()).toBe(ComponentStatus.ERROR);
            expect(httpErrorManager.handle).not.toHaveBeenCalled();
        });
    });

    describe('setting a level', () => {
        const timed = createLevelChange({
            confirmation: createConfirmation({ changeId: 'c-lvl1' })
        });

        it('should POST the name, level and duration', () => {
            setUp({ setLevel: vi.fn().mockReturnValue(of(applied(timed))) });

            store.setLevel({ name: 'com.dotcms.content', level: 'DEBUG', durationMinutes: 15 });

            expect(service.setLevel).toHaveBeenCalledWith('com.dotcms.content', 'DEBUG', 15);
        });

        it('should POST no duration for a level of INFO or less detailed', () => {
            setUp({
                setLevel: vi
                    .fn()
                    .mockReturnValue(
                        of(applied(createLevelChange({ level: 'WARN', endsAt: null })))
                    )
            });

            store.setLevel({ name: 'com.dotcms.rendering', level: 'WARN', durationMinutes: null });

            expect(service.setLevel).toHaveBeenCalledWith('com.dotcms.rendering', 'WARN', null);
        });

        it('should show a notice with the change and its node confirmations', () => {
            setUp({
                getActiveChanges: firstReadOnly(),
                setLevel: vi.fn().mockReturnValue(of(applied(timed)))
            });

            store.setLevel({ name: 'com.dotcms.content', level: 'DEBUG', durationMinutes: 15 });

            expect(store.levelNotice()).toEqual(timed);
            expect(store.levelNotice()?.confirmation?.confirmed).toBe(2);
        });

        it('should add the change to the active changes, so the notice above the sections shows it', () => {
            setUp({
                getActiveChanges: vi
                    .fn()
                    .mockReturnValueOnce(of({ changes: [], generatedAt: NOW.toISOString() }))
                    .mockReturnValue(new Subject()),
                setLevel: vi.fn().mockReturnValue(of(applied(timed)))
            });

            store.setLevel({ name: 'com.dotcms.content', level: 'DEBUG', durationMinutes: 15 });

            expect(store.loggingActive()).toEqual([timed]);
        });

        it('should search the loggers again with the same filter and page, to show the new level', () => {
            setUp({ setLevel: vi.fn().mockReturnValue(of(applied(timed))) });
            store.searchLoggers({ filter: 'content', page: 3 });
            (service.getLoggers as Mock).mockClear();

            store.setLevel({ name: 'com.dotcms.content', level: 'DEBUG', durationMinutes: 15 });

            expect(service.getLoggers).toHaveBeenCalledWith('content', 3);
        });

        it('should keep the notice, with no timer, until the next change', () => {
            vi.useFakeTimers();
            vi.setSystemTime(NOW);
            const next = createLevelChange({ changeId: 'c-lvl2', names: ['com.dotcms.rendering'] });
            setUp({
                getActiveChanges: firstReadOnly(),
                setLevel: vi
                    .fn()
                    .mockReturnValueOnce(of(applied(timed)))
                    .mockReturnValue(of(applied(next)))
            });

            store.setLevel({ name: 'com.dotcms.content', level: 'DEBUG', durationMinutes: 15 });
            vi.advanceTimersByTime(10 * 60_000);

            expect(store.levelNotice()).toEqual(timed);

            store.setLevel({
                name: 'com.dotcms.rendering',
                level: 'DEBUG',
                durationMinutes: 15
            });

            expect(store.levelNotice()).toEqual(next);
        });

        it('should hold the notes the server sent with the change, and drop them with the notice', () => {
            setUp({
                getActiveChanges: firstReadOnly(),
                setLevel: vi
                    .fn()
                    .mockReturnValue(
                        of(applied(timed, ['The security loggers were left unchanged.']))
                    )
            });

            store.setLevel({ name: '', level: 'WARN', durationMinutes: 15 });

            expect(store.levelNoticeMessages()).toEqual([
                'The security loggers were left unchanged.'
            ]);

            store.dismissLevelNotice();

            expect(store.levelNoticeMessages()).toEqual([]);
        });

        it('should replace the notes with those of the next change', () => {
            setUp({
                getActiveChanges: firstReadOnly(),
                setLevel: vi
                    .fn()
                    .mockReturnValueOnce(of(applied(timed, ['First note.'])))
                    .mockReturnValue(of(applied(createLevelChange({ changeId: 'c-lvl2' }))))
            });
            store.setLevel({ name: 'com.dotcms.content', level: 'DEBUG', durationMinutes: 15 });

            store.setLevel({ name: 'com.dotcms.rendering', level: 'DEBUG', durationMinutes: 15 });

            expect(store.levelNoticeMessages()).toEqual([]);
        });

        it('should take the notice away when it is dismissed', () => {
            setUp({ setLevel: vi.fn().mockReturnValue(of(applied(timed))) });
            store.setLevel({ name: 'com.dotcms.content', level: 'DEBUG', durationMinutes: 15 });

            store.dismissLevelNotice();

            expect(store.levelNotice()).toBeNull();
        });

        it('should map a refusal to its message key and show no notice', () => {
            setUp({
                setLevel: vi
                    .fn()
                    .mockReturnValue(throwError(() => refusal(400, 'PROTECTED_LOGGER')))
            });

            store.setLevel({ name: 'com.dotcms.security', level: 'DEBUG', durationMinutes: 15 });

            expect(store.loggingErrorKey()).toBe('observability.error.PROTECTED_LOGGER');
            expect(store.levelNotice()).toBeNull();
            expect(store.loggingActive()).toEqual([]);
        });
    });

    describe('undo', () => {
        const timed = createLevelChange({
            confirmation: createConfirmation({ changeId: 'c-lvl1' })
        });
        const undone = createLevelChange({
            state: 'TURNED_OFF',
            endedBy: { userId: 'dotcms.org.1', name: 'Admin User' },
            endedAt: '2026-12-09T14:01:05Z',
            confirmation: createConfirmation({
                changeId: 'c-lvl1',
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

        it('should DELETE the change and report the nodes that confirmed the undo', () => {
            setUp({
                setLevel: vi.fn().mockReturnValue(of(applied(timed))),
                turnOffChange: vi.fn().mockReturnValue(of(undone))
            });
            store.setLevel({ name: 'com.dotcms.content', level: 'DEBUG', durationMinutes: 15 });

            store.undoLevel('c-lvl1');

            expect(service.turnOffChange).toHaveBeenCalledWith('c-lvl1');
            expect(store.levelNotice()).toEqual(undone);
            expect(store.levelNotice()?.confirmation?.confirmed).toBe(1);
            expect(store.loggingActive()).toEqual([]);
        });

        it('should search the loggers again after the undo', () => {
            setUp({
                setLevel: vi.fn().mockReturnValue(of(applied(timed))),
                turnOffChange: vi.fn().mockReturnValue(of(undone))
            });
            store.searchLoggers({ filter: 'content', page: 1 });
            store.setLevel({ name: 'com.dotcms.content', level: 'DEBUG', durationMinutes: 15 });
            (service.getLoggers as Mock).mockClear();

            store.undoLevel('c-lvl1');

            expect(service.getLoggers).toHaveBeenCalledWith('content', 1);
        });

        it('should keep the notice and show the refusal in it when the undo is refused', () => {
            setUp({
                getActiveChanges: firstReadOnly(),
                setLevel: vi.fn().mockReturnValue(of(applied(timed))),
                turnOffChange: vi
                    .fn()
                    .mockReturnValue(throwError(() => new HttpErrorResponse({ status: 500 })))
            });
            store.setLevel({ name: 'com.dotcms.content', level: 'DEBUG', durationMinutes: 15 });

            store.undoLevel('c-lvl1');

            expect(store.levelNoticeErrorKey()).toBe('observability.logging.error.generic');
            expect(store.levelNotice()).toEqual(timed);
        });

        for (const code of ['CHANGE_NOT_ACTIVE', 'CHANGE_NOT_FOUND']) {
            it(`should show the notice as ended, without Undo, when the undo is refused with ${code}`, () => {
                setUp({
                    setLevel: vi.fn().mockReturnValue(of(applied(timed))),
                    turnOffChange: vi.fn().mockReturnValue(throwError(() => refusal(409, code)))
                });
                store.setLevel({
                    name: 'com.dotcms.content',
                    level: 'DEBUG',
                    durationMinutes: 15
                });

                store.undoLevel('c-lvl1');

                expect(store.levelNotice()?.changeId).toBe('c-lvl1');
                expect(store.levelNotice()?.state).not.toBe('ACTIVE');
                expect(store.levelNoticeErrorKey()).toBe(`observability.error.${code}`);
                expect(store.loggingActive()).toEqual([]);
            });
        }

        it('should leave a newer notice alone when an earlier undo is answered after it', () => {
            const answer = new Subject<ObservabilityLoggingChange>();
            const newer = createLevelChange({
                changeId: 'c-lvl2',
                names: ['com.dotcms.rendering']
            });
            setUp({
                getActiveChanges: firstReadOnly(),
                setLevel: vi
                    .fn()
                    .mockReturnValueOnce(of(applied(timed)))
                    .mockReturnValue(of(applied(newer))),
                turnOffChange: vi.fn().mockReturnValue(answer)
            });
            store.setLevel({ name: 'com.dotcms.content', level: 'DEBUG', durationMinutes: 15 });
            store.undoLevel('c-lvl1');
            store.setLevel({ name: 'com.dotcms.rendering', level: 'WARN', durationMinutes: null });

            answer.next(undone);

            expect(store.levelNotice()).toEqual(newer);
            expect(store.levelNoticeErrorKey()).toBeNull();
            expect(store.loggingActive()).toEqual([newer]);
        });

        it('should keep the refusal of an earlier undo out of a newer notice', () => {
            const answer = new Subject<ObservabilityLoggingChange>();
            const newer = createLevelChange({
                changeId: 'c-lvl2',
                names: ['com.dotcms.rendering']
            });
            setUp({
                getActiveChanges: firstReadOnly(),
                setLevel: vi
                    .fn()
                    .mockReturnValueOnce(of(applied(timed)))
                    .mockReturnValue(of(applied(newer))),
                turnOffChange: vi.fn().mockReturnValue(answer)
            });
            store.setLevel({ name: 'com.dotcms.content', level: 'DEBUG', durationMinutes: 15 });
            store.undoLevel('c-lvl1');
            store.setLevel({ name: 'com.dotcms.rendering', level: 'WARN', durationMinutes: null });

            answer.error(new HttpErrorResponse({ status: 500 }));

            expect(store.levelNotice()).toEqual(newer);
            expect(store.levelNoticeErrorKey()).toBeNull();
        });

        it('should keep a refusal from the level dialog out of the notice', () => {
            setUp({
                setLevel: vi
                    .fn()
                    .mockReturnValueOnce(of(applied(timed)))
                    .mockReturnValue(throwError(() => refusal(400, 'PROTECTED_LOGGER')))
            });
            store.setLevel({ name: 'com.dotcms.content', level: 'DEBUG', durationMinutes: 15 });

            store.setLevel({ name: 'com.dotcms.security', level: 'DEBUG', durationMinutes: 15 });

            expect(store.loggingErrorKey()).toBe('observability.error.PROTECTED_LOGGER');
            expect(store.levelNoticeErrorKey()).toBeNull();
        });

        it('should clear the notice’s refusal with the next level change or a dismissal', () => {
            setUp({
                setLevel: vi.fn().mockReturnValue(of(applied(timed))),
                turnOffChange: vi
                    .fn()
                    .mockReturnValue(throwError(() => new HttpErrorResponse({ status: 500 })))
            });
            store.setLevel({ name: 'com.dotcms.content', level: 'DEBUG', durationMinutes: 15 });
            store.undoLevel('c-lvl1');

            store.setLevel({ name: 'com.dotcms.content', level: 'DEBUG', durationMinutes: 15 });
            expect(store.levelNoticeErrorKey()).toBeNull();

            store.undoLevel('c-lvl1');
            store.dismissLevelNotice();
            expect(store.levelNoticeErrorKey()).toBeNull();
        });
    });

    describe('undo beside the dialogs', () => {
        const timed = createLevelChange({
            confirmation: createConfirmation({ changeId: 'c-lvl1' })
        });

        it('should leave the dialogs’ refusal and result alone when an undo is refused', () => {
            setUp({
                getActiveChanges: firstReadOnly(),
                setLevel: vi
                    .fn()
                    .mockReturnValueOnce(of(applied(timed)))
                    .mockReturnValue(throwError(() => refusal(400, 'PROTECTED_LOGGER'))),
                turnOffChange: vi
                    .fn()
                    .mockReturnValue(throwError(() => new HttpErrorResponse({ status: 500 })))
            });
            store.setLevel({ name: 'com.dotcms.content', level: 'DEBUG', durationMinutes: 15 });
            store.setLevel({ name: 'com.dotcms.security', level: 'DEBUG', durationMinutes: 15 });

            store.undoLevel('c-lvl1');

            expect(store.loggingErrorKey()).toBe('observability.error.PROTECTED_LOGGER');
            expect(store.levelNoticeErrorKey()).toBe('observability.logging.error.generic');
        });

        it('should not put the undo’s answer in the dialogs’ result', () => {
            setUp({
                getActiveChanges: firstReadOnly(),
                setLevel: vi.fn().mockReturnValue(of(applied(timed))),
                turnOffChange: vi
                    .fn()
                    .mockReturnValue(of(createLevelChange({ state: 'TURNED_OFF' })))
            });
            store.setLevel({ name: 'com.dotcms.content', level: 'DEBUG', durationMinutes: 15 });
            store.clearLoggingResult();

            store.undoLevel('c-lvl1');

            expect(store.loggingLastChange()).toBeNull();
        });

        it('should say which change’s undo waits, and not use the dialogs’ saving flag', () => {
            const answer = new Subject<ObservabilityLoggingChange>();
            setUp({
                getActiveChanges: firstReadOnly(),
                setLevel: vi.fn().mockReturnValue(of(applied(timed))),
                turnOffChange: vi.fn().mockReturnValue(answer)
            });
            store.setLevel({ name: 'com.dotcms.content', level: 'DEBUG', durationMinutes: 15 });

            store.undoLevel('c-lvl1');

            expect(store.levelUndoing()).toBe('c-lvl1');
            expect(store.loggingSaving()).toBe(false);

            answer.error(new HttpErrorResponse({ status: 500 }));

            expect(store.levelUndoing()).toBeNull();
        });
    });

    describe('recheck from the level notice', () => {
        const partial = createLevelChange({
            confirmation: createConfirmation({
                changeId: 'c-lvl1',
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
        const complete = createLevelChange({
            confirmation: createConfirmation({ changeId: 'c-lvl1' })
        });

        it('should read the change again and update the notice with its confirmations', () => {
            setUp({
                getActiveChanges: firstReadOnly(),
                setLevel: vi.fn().mockReturnValue(of(applied(partial))),
                getChange: vi.fn().mockReturnValue(of(complete))
            });
            store.setLevel({ name: 'com.dotcms.content', level: 'DEBUG', durationMinutes: 15 });

            store.clearLoggingResult();

            store.recheckLevelNotice('c-lvl1');

            expect(service.getChange).toHaveBeenCalledWith('c-lvl1');
            expect(store.levelNotice()).toEqual(complete);
            expect(store.loggingLastChange()).toBeNull();
        });

        it('should keep the notes of the change when the notice is checked again', () => {
            setUp({
                getActiveChanges: firstReadOnly(),
                setLevel: vi.fn().mockReturnValue(of(applied(partial, ['A note.']))),
                getChange: vi.fn().mockReturnValue(of(complete))
            });
            store.setLevel({ name: 'com.dotcms.content', level: 'DEBUG', durationMinutes: 15 });

            store.recheckLevelNotice('c-lvl1');

            expect(store.levelNotice()).toEqual(complete);
            expect(store.levelNoticeMessages()).toEqual(['A note.']);
        });

        it('should say so in the notice when the recheck fails', () => {
            setUp({
                getActiveChanges: firstReadOnly(),
                setLevel: vi.fn().mockReturnValue(of(applied(partial))),
                getChange: vi
                    .fn()
                    .mockReturnValue(throwError(() => new HttpErrorResponse({ status: 500 })))
            });
            store.setLevel({ name: 'com.dotcms.content', level: 'DEBUG', durationMinutes: 15 });

            store.clearLoggingResult();

            store.recheckLevelNotice('c-lvl1');

            expect(store.levelNoticeErrorKey()).toBe('observability.logging.error.generic');
            expect(store.loggingErrorKey()).toBeNull();
            expect(store.levelNotice()).toEqual(partial);
        });

        it('should drop a recheck answer that arrives after an undo of the same change was answered', () => {
            const recheck = new Subject<ObservabilityLoggingChange>();
            const undone = createLevelChange({
                state: 'TURNED_OFF',
                confirmation: createConfirmation({ changeId: 'c-lvl1' })
            });
            setUp({
                getActiveChanges: firstReadOnly(),
                setLevel: vi.fn().mockReturnValue(of(applied(partial))),
                getChange: vi.fn().mockReturnValue(recheck),
                turnOffChange: vi.fn().mockReturnValue(of(undone))
            });
            store.setLevel({ name: 'com.dotcms.content', level: 'DEBUG', durationMinutes: 15 });
            store.recheckLevelNotice('c-lvl1');
            store.undoLevel('c-lvl1');

            // The read was served before the turn-off committed, so it still says ACTIVE.
            recheck.next(partial);

            expect(store.levelNotice()).toEqual(undone);
        });

        it('should drop a recheck that started while an undo was running when it answers after the undo finished', () => {
            const recheck = new Subject<ObservabilityLoggingChange>();
            const undoing = new Subject<ObservabilityLoggingChange>();
            const undone = createLevelChange({
                state: 'TURNED_OFF',
                confirmation: createConfirmation({ changeId: 'c-lvl1' })
            });
            setUp({
                getActiveChanges: firstReadOnly(),
                setLevel: vi.fn().mockReturnValue(of(applied(partial))),
                getChange: vi.fn().mockReturnValue(recheck),
                turnOffChange: vi.fn().mockReturnValue(undoing)
            });
            store.setLevel({ name: 'com.dotcms.content', level: 'DEBUG', durationMinutes: 15 });
            store.undoLevel('c-lvl1');
            store.recheckLevelNotice('c-lvl1');

            undoing.next(undone);
            // The read was served before the Undo took effect, so it still says ACTIVE.
            recheck.next(partial);

            expect(store.levelNotice()).toEqual(undone);
        });

        it('should drop a recheck answer that arrives after the banner turned the change off', () => {
            const recheck = new Subject<ObservabilityLoggingChange>();
            const turnedOff = createLevelChange({
                state: 'TURNED_OFF',
                confirmation: createConfirmation({ changeId: 'c-lvl1' })
            });
            setUp({
                getActiveChanges: firstReadOnly(),
                setLevel: vi.fn().mockReturnValue(of(applied(partial))),
                getChange: vi.fn().mockReturnValue(recheck),
                turnOffChange: vi.fn().mockReturnValue(of(turnedOff))
            });
            store.setLevel({ name: 'com.dotcms.content', level: 'DEBUG', durationMinutes: 15 });
            store.recheckLevelNotice('c-lvl1');
            store.turnOffChange('c-lvl1');

            // The read was served before the turn-off took effect, so it still says ACTIVE.
            recheck.next(partial);

            expect(store.levelNotice()).toEqual(turnedOff);
        });

        it('should drop a recheck answer that arrives after a read showed the change had ended', () => {
            const recheck = new Subject<ObservabilityLoggingChange>();
            setUp({
                getActiveChanges: vi
                    .fn()
                    .mockReturnValueOnce(of({ changes: [], generatedAt: NOW.toISOString() }))
                    .mockReturnValueOnce(of({ changes: [partial], generatedAt: NOW.toISOString() }))
                    .mockReturnValue(of({ changes: [], generatedAt: NOW.toISOString() })),
                setLevel: vi.fn().mockReturnValue(of(applied(partial))),
                getChange: vi.fn().mockReturnValue(recheck)
            });
            store.setLevel({ name: 'com.dotcms.content', level: 'DEBUG', durationMinutes: 15 });
            store.recheckLevelNotice('c-lvl1');
            store.loadActiveChanges();

            recheck.next(partial);

            expect(store.levelNotice()?.state).not.toBe('ACTIVE');
        });

        it('should leave a newer notice alone when the answer is for an earlier change', () => {
            const answer = new Subject<ObservabilityLoggingChange>();
            const newer = createLevelChange({ changeId: 'c-lvl2' });
            setUp({
                getActiveChanges: firstReadOnly(),
                setLevel: vi
                    .fn()
                    .mockReturnValueOnce(of(applied(partial)))
                    .mockReturnValue(of(applied(newer))),
                getChange: vi.fn().mockReturnValue(answer)
            });
            store.setLevel({ name: 'com.dotcms.content', level: 'DEBUG', durationMinutes: 15 });
            store.recheckLevelNotice('c-lvl1');
            store.setLevel({ name: 'com.dotcms.rendering', level: 'WARN', durationMinutes: null });

            answer.next(complete);

            expect(store.levelNotice()).toEqual(newer);
        });
    });

    describe('other logging changes', () => {
        it('should search the loggers again after a profile is turned on, extended or turned off', () => {
            setUp({
                turnOnProfile: vi.fn().mockReturnValue(of(createLoggingChange())),
                extendChange: vi.fn().mockReturnValue(of(createLoggingChange())),
                turnOffChange: vi
                    .fn()
                    .mockReturnValue(of(createLoggingChange({ state: 'TURNED_OFF' })))
            });
            store.searchLoggers({ filter: 'content', page: 2 });

            (service.getLoggers as Mock).mockClear();
            store.turnOnProfile({ profileId: 'sign-in', durationMinutes: 30 });
            expect(service.getLoggers).toHaveBeenCalledWith('content', 2);

            (service.getLoggers as Mock).mockClear();
            store.extendChange({ changeId: 'c-7f3e', extendByMinutes: 30 });
            expect(service.getLoggers).toHaveBeenCalledWith('content', 2);

            (service.getLoggers as Mock).mockClear();
            store.turnOffChange('c-7f3e');
            expect(service.getLoggers).toHaveBeenCalledWith('content', 2);
        });

        it('should not search the loggers when they have not been shown', () => {
            setUp({ turnOnProfile: vi.fn().mockReturnValue(of(createLoggingChange())) });

            store.turnOnProfile({ profileId: 'sign-in', durationMinutes: 30 });

            expect(service.getLoggers).not.toHaveBeenCalled();
        });

        it('should show the notice as ended when its change is turned off from the banner', () => {
            const level = createLevelChange();
            const ended = createLevelChange({ state: 'TURNED_OFF' });
            setUp({
                setLevel: vi.fn().mockReturnValue(of(applied(level))),
                turnOffChange: vi.fn().mockReturnValue(of(ended))
            });
            store.setLevel({ name: 'com.dotcms.content', level: 'DEBUG', durationMinutes: 15 });

            store.turnOffChange('c-lvl1');

            expect(store.levelNotice()).toEqual(ended);
        });

        it('should leave the notice alone when another change is turned off', () => {
            const level = createLevelChange();
            setUp({
                getActiveChanges: firstReadOnly(),
                setLevel: vi.fn().mockReturnValue(of(applied(level))),
                turnOffChange: vi
                    .fn()
                    .mockReturnValue(of(createLoggingChange({ state: 'TURNED_OFF' })))
            });
            store.setLevel({ name: 'com.dotcms.content', level: 'DEBUG', durationMinutes: 15 });

            store.turnOffChange('c-7f3e');

            expect(store.levelNotice()).toEqual(level);
        });

        it('should show the notice as ended and search the loggers again when its change had already ended', () => {
            const level = createLevelChange();
            setUp({
                getActiveChanges: firstReadOnly(),
                setLevel: vi.fn().mockReturnValue(of(applied(level))),
                turnOffChange: vi
                    .fn()
                    .mockReturnValue(throwError(() => refusal(409, 'CHANGE_NOT_ACTIVE')))
            });
            store.searchLoggers({ filter: 'content', page: 2 });
            store.setLevel({ name: 'com.dotcms.content', level: 'DEBUG', durationMinutes: 15 });
            (service.getLoggers as Mock).mockClear();

            store.turnOffChange('c-lvl1');

            expect(store.levelNotice()?.changeId).toBe('c-lvl1');
            expect(store.levelNotice()?.state).not.toBe('ACTIVE');
            expect(service.getLoggers).toHaveBeenCalledWith('content', 2);
        });
    });

    describe('changes made elsewhere', () => {
        const answer = (changes: ReturnType<typeof createLoggingChange>[]) =>
            of({ changes, generatedAt: NOW.toISOString() });

        it('should search the loggers again when the active changes differ from those shown', () => {
            setUp({
                getActiveChanges: vi
                    .fn()
                    .mockReturnValueOnce(answer([]))
                    .mockReturnValue(answer([createLoggingChange()]))
            });
            store.searchLoggers({ filter: 'content', page: 2 });
            (service.getLoggers as Mock).mockClear();

            store.loadActiveChanges();

            expect(service.getLoggers).toHaveBeenCalledWith('content', 2);
        });

        it('should not search the loggers when the active changes are the same', () => {
            setUp({ getActiveChanges: vi.fn().mockReturnValue(answer([createLoggingChange()])) });
            store.searchLoggers({ filter: 'content', page: 2 });
            (service.getLoggers as Mock).mockClear();

            store.loadActiveChanges();

            expect(service.getLoggers).not.toHaveBeenCalled();
        });

        it('should not search the loggers when they have not been shown', () => {
            setUp({
                getActiveChanges: vi
                    .fn()
                    .mockReturnValueOnce(answer([]))
                    .mockReturnValue(answer([createLoggingChange()]))
            });

            store.loadActiveChanges();

            expect(service.getLoggers).not.toHaveBeenCalled();
        });

        it('should keep the notice active when a read that started before the level change answers without it', () => {
            const level = createLevelChange();
            const earlier = new Subject<{ changes: unknown[]; generatedAt: string }>();
            setUp({
                getActiveChanges: vi
                    .fn()
                    .mockReturnValueOnce(answer([]))
                    .mockReturnValueOnce(earlier)
                    .mockReturnValue(new Subject()),
                setLevel: vi.fn().mockReturnValue(of(applied(level)))
            });
            store.loadActiveChanges();

            store.setLevel({ name: 'com.dotcms.content', level: 'DEBUG', durationMinutes: 15 });
            earlier.next({ changes: [], generatedAt: NOW.toISOString() });

            expect(store.levelNotice()?.state).toBe('ACTIVE');
            expect(store.loggingActive()).toEqual([level]);
        });

        it('should show the notice as ended, without Undo, when its change is no longer active', () => {
            const level = createLevelChange();
            setUp({
                getActiveChanges: vi
                    .fn()
                    .mockReturnValueOnce(answer([]))
                    .mockReturnValueOnce(answer([level]))
                    .mockReturnValue(answer([])),
                setLevel: vi.fn().mockReturnValue(of(applied(level)))
            });
            store.setLevel({ name: 'com.dotcms.content', level: 'DEBUG', durationMinutes: 15 });
            expect(store.levelNotice()?.state).toBe('ACTIVE');

            store.loadActiveChanges();

            expect(store.levelNotice()?.changeId).toBe('c-lvl1');
            expect(store.levelNotice()?.state).not.toBe('ACTIVE');
        });

        it('should drop the confirmations of a notice whose change is no longer active', () => {
            const level = createLevelChange({
                confirmation: createConfirmation({ changeId: 'c-lvl1', complete: false })
            });
            setUp({
                getActiveChanges: vi
                    .fn()
                    .mockReturnValueOnce(answer([]))
                    .mockReturnValueOnce(answer([level]))
                    .mockReturnValue(answer([])),
                setLevel: vi.fn().mockReturnValue(of(applied(level)))
            });
            store.setLevel({ name: 'com.dotcms.content', level: 'DEBUG', durationMinutes: 15 });
            expect(store.levelNotice()?.confirmation).not.toBeNull();

            store.loadActiveChanges();

            expect(store.levelNotice()?.confirmation).toBeNull();
        });
    });

    describe('record of changes', () => {
        it('should not read the record until asked, and never with the refresh', () => {
            setUp();

            store.refresh();
            store.setActiveSection('logging');
            store.refresh();

            expect(service.getHistory).not.toHaveBeenCalled();
            expect(store.historyStatus()).toBe(ComponentStatus.INIT);
        });

        it('should read one page of the record', () => {
            const entries = [createChangeRecordEntry(), createChangeRecordEntry({ id: 90 })];
            setUp({
                getHistory: vi.fn().mockReturnValue(of({ items: entries, totalEntries: 137 }))
            });

            store.loadHistory(2);

            expect(service.getHistory).toHaveBeenCalledWith(2);
            expect(store.history()).toEqual(entries);
            expect(store.historyTotal()).toBe(137);
            expect(store.historyPage()).toBe(2);
            expect(store.historyStatus()).toBe(ComponentStatus.LOADED);
        });

        it('should show loading while the first read waits', () => {
            setUp({ getHistory: vi.fn().mockReturnValue(new Subject()) });

            store.loadHistory(1);

            expect(store.historyStatus()).toBe(ComponentStatus.LOADING);
        });

        it('should keep the page asked for when reading it fails, so it can be read again', () => {
            const firstPage = [createChangeRecordEntry({ id: 1 })];
            const secondPage = [createChangeRecordEntry({ id: 2 })];
            setUp({
                getHistory: vi
                    .fn()
                    .mockReturnValueOnce(of({ items: firstPage, totalEntries: 120 }))
                    .mockReturnValueOnce(throwError(() => new HttpErrorResponse({ status: 500 })))
                    .mockReturnValue(of({ items: secondPage, totalEntries: 120 }))
            });
            store.loadHistory(1);

            store.loadHistory(2);

            expect(store.history()).toEqual(firstPage);
            expect(store.historyPage()).toBe(1);
            expect(store.historyRequestedPage()).toBe(2);

            store.loadHistory(store.historyRequestedPage());

            expect(service.getHistory).toHaveBeenLastCalledWith(2);
            expect(store.history()).toEqual(secondPage);
            expect(store.historyPage()).toBe(2);
        });

        it('should count each answered read, whether it loaded or failed', () => {
            setUp({
                getHistory: vi
                    .fn()
                    .mockReturnValueOnce(
                        of({ items: [createChangeRecordEntry()], totalEntries: 1 })
                    )
                    .mockReturnValueOnce(throwError(() => new HttpErrorResponse({ status: 500 })))
                    .mockReturnValue(new Subject())
            });
            const before = store.historyAnswers();

            store.loadHistory(1);
            store.loadHistory(1);
            store.loadHistory(1);

            expect(store.historyAnswers()).toBe(before + 2);
        });

        it('should report an error when the record cannot be read', () => {
            setUp({
                getHistory: vi
                    .fn()
                    .mockReturnValue(throwError(() => new HttpErrorResponse({ status: 500 })))
            });

            store.loadHistory(1);

            expect(store.historyStatus()).toBe(ComponentStatus.ERROR);
        });

        it('should read the record again on its first page after each change made in the portlet', () => {
            setUp({
                setLevel: vi.fn().mockReturnValue(of(applied(createLevelChange()))),
                turnOnProfile: vi.fn().mockReturnValue(of(createLoggingChange())),
                extendChange: vi.fn().mockReturnValue(of(createLoggingChange())),
                turnOffChange: vi
                    .fn()
                    .mockReturnValue(of(createLoggingChange({ state: 'TURNED_OFF' })))
            });
            store.loadHistory(2);
            (service.getHistory as Mock).mockClear();

            store.setLevel({ name: 'com.dotcms.content', level: 'DEBUG', durationMinutes: 15 });
            store.turnOnProfile({ profileId: 'sign-in', durationMinutes: 30 });
            store.extendChange({ changeId: 'c-7f3e', extendByMinutes: 30 });
            store.turnOffChange('c-7f3e');
            store.undoLevel('c-lvl1');

            expect(service.getHistory).toHaveBeenCalledTimes(5);
            expect(service.getHistory).toHaveBeenNthCalledWith(1, 1);
        });

        it('should not read the record after a change when it has not been shown', () => {
            setUp({ setLevel: vi.fn().mockReturnValue(of(applied(createLevelChange()))) });

            store.setLevel({ name: 'com.dotcms.content', level: 'DEBUG', durationMinutes: 15 });

            expect(service.getHistory).not.toHaveBeenCalled();
        });

        it('should not read the record on a timer', () => {
            vi.useFakeTimers();
            vi.setSystemTime(NOW);
            setUp();
            store.loadHistory(1);

            vi.advanceTimersByTime(10 * 60_000);

            expect(service.getHistory).toHaveBeenCalledTimes(1);
        });
    });
});
