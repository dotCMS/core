import { byTestId, createHostFactory, mockProvider, SpectatorHost } from '@openng/spectator/vitest';
import { vi } from 'vitest';

import { Component, signal } from '@angular/core';
import { provideNoopAnimations } from '@angular/platform-browser/animations';

import { DotMessageService } from '@dotcms/data-access';
import { LoginService } from '@dotcms/dotcms-js';
import { ComponentStatus } from '@dotcms/dotcms-models';

import { DotObservabilityProfileDialogComponent } from './profile-dialog.component';

import { ObservabilityStore } from '../../store/observability.store';
import { createObservabilityMessageService } from '../../testing/observability-messages.mock';
import {
    createObservabilityStoreMock,
    ObservabilityStoreMock,
    setLoadedProfiles
} from '../../testing/observability-store.mock';
import {
    createConfirmation,
    createIndexingProfile,
    createLoggingChange,
    createLogProfile,
    createNodeConfirmation
} from '../../testing/observability.mocks';

import type { ObservabilityLoggingChange } from '../../models/observability.models';

// Spectator declares the host in its testing module, so it cannot be standalone.
// eslint-disable-next-line @angular-eslint/prefer-standalone
@Component({ selector: 'dot-host', template: '', standalone: false })
class HostComponent {
    readonly open = signal(false);
    profileId: string | null = null;
    change: ObservabilityLoggingChange | null = null;
}

const NOW = new Date('2026-12-09T14:05:00Z');

describe('DotObservabilityProfileDialogComponent', () => {
    let spectator: SpectatorHost<DotObservabilityProfileDialogComponent, HostComponent>;
    let store: ObservabilityStoreMock;

    const createHost = createHostFactory({
        component: DotObservabilityProfileDialogComponent,
        host: HostComponent,
        detectChanges: false,
        providers: [
            provideNoopAnimations(),
            mockProvider(LoginService, { currentUserLanguageId: 'en_US' }),
            { provide: DotMessageService, useFactory: createObservabilityMessageService }
        ]
    });

    function setUp(hostProps: Partial<HostComponent> = {}): void {
        store = createObservabilityStoreMock();
        setLoadedProfiles(store, [createLogProfile(), createIndexingProfile()]);
        spectator = createHost(
            `<button type="button" data-testid="dialog-opener" (click)="open.set(true)">Open</button>
             <dot-observability-profile-dialog
                [(visible)]="open"
                [profileId]="profileId"
                [change]="change" />`,
            {
                hostProps,
                providers: [{ provide: ObservabilityStore, useValue: store }]
            }
        );
        spectator.detectChanges();
    }

    /** Opens the dialog the way a person does, so the opener has focus first. */
    function open(): void {
        spectator.focus(byTestId('dialog-opener'));
        spectator.click(byTestId('dialog-opener'));
        spectator.detectChanges();
    }

    function dialog(): HTMLElement | null {
        return spectator.query(byTestId('profile-dialog'), { root: true });
    }

    function submit(): HTMLButtonElement | null {
        return spectator.query<HTMLButtonElement>(byTestId('profile-dialog-submit'), {
            root: true
        });
    }

    function pick(testId: string): void {
        spectator.click(spectator.query(byTestId(testId), { root: true }) as HTMLElement);
        spectator.detectChanges();
    }

    function typeMinutes(value: string): void {
        spectator.typeInElement(
            value,
            spectator.query(byTestId('profile-dialog-custom-minutes'), {
                root: true
            }) as HTMLElement
        );
        spectator.detectChanges();
    }

    beforeEach(() => {
        vi.useFakeTimers({ toFake: ['Date'] });
        vi.setSystemTime(NOW);
    });

    afterEach(() => {
        vi.useRealTimers();
    });

    describe('opening', () => {
        it('should be closed until opened', () => {
            setUp();

            expect(dialog()).not.toExist();
        });

        it('should load the profiles and clear any earlier result when opened', () => {
            setUp();

            open();

            expect(dialog()).toExist();
            expect(store.loadProfiles).toHaveBeenCalled();
            expect(store.clearLoggingResult).toHaveBeenCalled();
        });
    });

    describe('profiles that cannot be loaded', () => {
        it('should say so, not show an empty list, when the profiles fail to load', () => {
            setUp();
            store.loggingProfiles.set([]);
            store.loggingProfilesStatus.set(ComponentStatus.ERROR);

            open();

            expect(
                spectator.query(byTestId('profile-dialog-profiles-error'), { root: true })
            ).toHaveText('Log profiles could not be loaded.');
        });

        it('should not show the message when the profiles loaded', () => {
            setUp();

            open();

            expect(
                spectator.query(byTestId('profile-dialog-profiles-error'), { root: true })
            ).not.toExist();
        });
    });

    describe('profiles', () => {
        beforeEach(() => {
            setUp();
            open();
        });

        it('should list the profiles as radio cards with name, description and volume', () => {
            const card = spectator.query(byTestId('profile-dialog-option-sign-in'), {
                root: true
            });

            expect(
                spectator.query(byTestId('profile-dialog-radio-sign-in'), { root: true })
            ).toHaveAttribute('type', 'radio');
            expect(card).toContainText('Sign-in and authentication');
            expect(card).toContainText('Signing in, single sign-on');
            expect(card).toContainText('Moderate volume');
        });

        it('should keep the turn-on button disabled until a profile is chosen', () => {
            expect(submit()).toBeDisabled();

            pick('profile-dialog-option-sign-in');

            expect(submit()).not.toBeDisabled();
        });

        it('should show the package and class names of the chosen profile before turning on', () => {
            pick('profile-dialog-option-sign-in');
            const names = spectator.query(byTestId('profile-dialog-names'), { root: true });

            expect(names).toContainText('com.dotcms.auth');
            expect(names).toContainText('com.dotcms.cms.login');
            expect(names).toContainText('com.dotcms.rest.WebResource');
        });

        it('should warn before turning on a high-volume profile', () => {
            pick('profile-dialog-option-sign-in');
            expect(
                spectator.query(byTestId('profile-dialog-high-volume'), { root: true })
            ).not.toExist();

            pick('profile-dialog-option-indexing');

            expect(
                spectator.query(byTestId('profile-dialog-high-volume'), { root: true })
            ).toContainText('large volume of log lines');
        });
    });

    describe('a profile chosen by the opener', () => {
        it('should start with that profile selected', () => {
            setUp({ profileId: 'indexing' });
            open();

            expect(
                spectator.query<HTMLInputElement>(byTestId('profile-dialog-radio-indexing'), {
                    root: true
                })?.checked
            ).toBe(true);
            expect(submit()).not.toBeDisabled();
        });
    });

    describe('durations', () => {
        beforeEach(() => {
            setUp({ profileId: 'sign-in' });
            open();
        });

        it('should offer 30 minutes, 1 hour, 2 hours and a custom value, and no 4-hour choice', () => {
            const choices = spectator
                .queryAll('[data-testid^="profile-dialog-duration-"]', { root: true })
                .map((choice) => choice.getAttribute('data-testid'));

            expect(choices).toEqual([
                'profile-dialog-duration-30',
                'profile-dialog-duration-60',
                'profile-dialog-duration-120',
                'profile-dialog-duration-custom'
            ]);
        });

        it('should default to 30 minutes and name it on the button', () => {
            expect(submit()).toHaveText('Turn on for 30 minutes');
        });

        it('should name 1 hour and 2 hours on the button', () => {
            pick('profile-dialog-duration-60');
            expect(submit()).toHaveText('Turn on for 1 hour');

            pick('profile-dialog-duration-120');
            expect(submit()).toHaveText('Turn on for 2 hours');
        });

        it('should accept a custom value and name it on the button', () => {
            pick('profile-dialog-duration-custom');
            typeMinutes('45');

            expect(submit()).toHaveText('Turn on for 45 minutes');
            expect(submit()).not.toBeDisabled();
        });

        it('should name one minute in the singular', () => {
            pick('profile-dialog-duration-custom');
            typeMinutes('1');

            expect(submit()?.textContent?.trim()).toBe('Turn on for 1 minute');
        });

        it('should accept the 1 and 240 minute bounds', () => {
            pick('profile-dialog-duration-custom');

            typeMinutes('1');
            expect(submit()).not.toBeDisabled();

            typeMinutes('240');
            expect(submit()).not.toBeDisabled();
        });

        for (const value of ['0', '241', '1.5', '']) {
            it(`should refuse "${value}" with an explanation`, () => {
                pick('profile-dialog-duration-custom');
                typeMinutes(value);

                expect(
                    spectator.query(byTestId('profile-dialog-duration-error'), { root: true })
                ).toHaveText('Enter a whole number of minutes from 1 to 240.');
                expect(submit()).toBeDisabled();
            });
        }

        it('should not call the custom minutes invalid, or name 0 minutes, before anything is typed', () => {
            pick('profile-dialog-duration-custom');

            expect(
                spectator.query(byTestId('profile-dialog-duration-error'), { root: true })
            ).not.toExist();
            expect(submit()?.textContent?.trim()).toBe('Turn on');
            expect(submit()).toBeDisabled();
        });

        it('should turn on the chosen profile for the chosen duration', () => {
            pick('profile-dialog-duration-120');

            spectator.click(submit() as HTMLElement);

            expect(store.turnOnProfile).toHaveBeenCalledWith({
                profileId: 'sign-in',
                durationMinutes: 120
            });
        });

        it('should not send the same change again once it has succeeded', () => {
            store.loggingLastChange.set(
                createLoggingChange({ confirmation: createConfirmation() })
            );
            spectator.detectChanges();

            expect(submit()).toBeDisabled();
        });

        it('should offer Close, not Cancel, once the change has been made', () => {
            const cancel = () =>
                spectator.query(byTestId('profile-dialog-cancel'), { root: true })?.textContent;
            const headerClose = () =>
                spectator
                    .query('.p-dialog-close-button', { root: true })
                    ?.getAttribute('aria-label');
            expect(cancel()?.trim()).toBe('Cancel');
            expect(headerClose()).toBe('Cancel');

            store.loggingLastChange.set(
                createLoggingChange({ confirmation: createConfirmation() })
            );
            spectator.detectChanges();

            expect(cancel()?.trim()).toBe('Close');
            expect(headerClose()).toBe('Close');
        });

        it('should name the profile in an unknown-profile refusal', () => {
            store.loggingErrorKey.set('observability.error.UNKNOWN_PROFILE');
            spectator.detectChanges();

            expect(spectator.query(byTestId('profile-dialog-error'), { root: true })).toHaveText(
                'There is no log profile with the id sign-in.'
            );
        });

        it('should not let the profile change while a change is being saved', () => {
            store.loggingSaving.set(true);
            spectator.detectChanges();

            const radio = spectator.query(byTestId('profile-dialog-radio-sign-in'), { root: true });
            expect(radio?.matches(':disabled')).toBe(true);
        });

        it('should not send while a change is being saved', () => {
            store.loggingSaving.set(true);
            spectator.detectChanges();

            expect(submit()).toBeDisabled();
        });
    });

    describe('result', () => {
        beforeEach(() => {
            setUp({ profileId: 'sign-in' });
            open();
        });

        it('should say every node confirmed', () => {
            store.loggingLastChange.set(
                createLoggingChange({ confirmation: createConfirmation() })
            );
            spectator.detectChanges();

            expect(spectator.query(byTestId('profile-dialog-result'), { root: true })).toHaveText(
                'Confirmed on all 2 nodes.'
            );
            expect(
                spectator.query(byTestId('profile-dialog-unconfirmed'), { root: true })
            ).not.toExist();
        });

        it('should say this node confirmed when it is the only one', () => {
            store.loggingLastChange.set(
                createLoggingChange({
                    confirmation: createConfirmation({
                        requested: 1,
                        confirmed: 1,
                        nodes: [createNodeConfirmation()]
                    })
                })
            );
            spectator.detectChanges();

            expect(spectator.query(byTestId('profile-dialog-result'), { root: true })).toHaveText(
                'Confirmed on this node.'
            );
        });

        it('should say no node confirmed when no node was asked', () => {
            store.loggingLastChange.set(
                createLoggingChange({
                    confirmation: createConfirmation({
                        requested: 0,
                        confirmed: 0,
                        complete: false,
                        nodes: []
                    })
                })
            );
            spectator.detectChanges();

            expect(spectator.query(byTestId('profile-dialog-result'), { root: true })).toHaveText(
                'No node has confirmed the change yet.'
            );
            expect(spectator.query(byTestId('profile-dialog-recheck'), { root: true })).toExist();
        });

        it('should name a node that restarted since the change, and not count it as confirmed', () => {
            store.loggingLastChange.set(
                createLoggingChange({
                    confirmation: createConfirmation({
                        requested: 1,
                        confirmed: 1,
                        complete: true,
                        nodes: [
                            createNodeConfirmation(),
                            createNodeConfirmation({
                                serverId: 'e5f6a7b8',
                                name: 'dotcms-node-2',
                                self: false,
                                state: 'RESTARTED',
                                confirmedAt: null
                            })
                        ]
                    })
                })
            );
            spectator.detectChanges();

            expect(spectator.query(byTestId('profile-dialog-result'), { root: true })).toHaveText(
                'Confirmed on this node.'
            );
            expect(
                spectator.query(byTestId('profile-dialog-restarted'), { root: true })
            ).toContainText('dotcms-node-2');
            expect(
                spectator.query(byTestId('profile-dialog-unconfirmed'), { root: true })
            ).not.toExist();
        });

        it('should count the confirmations, name the nodes that did not confirm, and offer a recheck', () => {
            store.loggingLastChange.set(
                createLoggingChange({
                    confirmation: createConfirmation({
                        requested: 3,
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
                            }),
                            createNodeConfirmation({
                                serverId: 'c9d0e1f2',
                                name: 'dotcms-node-3',
                                self: false,
                                state: 'FAILED',
                                confirmedAt: null,
                                message: 'could not apply'
                            }),
                            createNodeConfirmation({
                                serverId: 'f3a4b5c6',
                                name: 'dotcms-node-4',
                                self: false,
                                state: 'HEARTBEAT_STALE',
                                confirmedAt: null
                            })
                        ]
                    })
                })
            );
            spectator.detectChanges();

            expect(spectator.query(byTestId('profile-dialog-result'), { root: true })).toHaveText(
                '1 of 3 nodes confirmed.'
            );
            const unconfirmed = spectator.query(byTestId('profile-dialog-unconfirmed'), {
                root: true
            });
            expect(unconfirmed).toContainText('dotcms-node-2');
            expect(unconfirmed).toContainText('dotcms-node-3');
            expect(unconfirmed).not.toContainText('dotcms-node-4');

            pick('profile-dialog-recheck');

            expect(store.recheckConfirmations).toHaveBeenCalledWith('c-7f3e');
        });

        it('should show a refusal as translated text', () => {
            store.loggingErrorKey.set('observability.error.DURATION_OUT_OF_RANGE');
            spectator.detectChanges();

            const error = spectator.query(byTestId('profile-dialog-error'), { root: true });
            expect(error).toHaveText('Duration must be between 1 and 240 minutes.');
            expect(error).toHaveAttribute('role', 'alert');
        });
    });

    describe('a profile that is already on', () => {
        const current = createLoggingChange({
            changeId: 'c-current',
            createdBy: { userId: 'dotcms.org.2', name: 'Second Admin' }
        });

        beforeEach(() => {
            setUp({ profileId: 'sign-in' });
            open();
            store.loggingConflict.set(current);
            spectator.detectChanges();
        });

        it('should say who turned it on and offer to extend it instead', () => {
            expect(
                spectator.query(byTestId('profile-dialog-conflict'), { root: true })
            ).toContainText('This profile is already on, turned on by Second Admin.');
        });

        it('should clear the earlier refusal when another profile is chosen', () => {
            store.clearLoggingResult.mockClear();

            pick('profile-dialog-radio-indexing');

            expect(store.clearLoggingResult).toHaveBeenCalledTimes(1);
        });

        it('should extend the active change when that is chosen', () => {
            pick('profile-dialog-extend-instead');

            expect(submit()).toHaveText('Extend by 30 minutes');

            spectator.click(submit() as HTMLElement);

            expect(store.extendChange).toHaveBeenCalledWith({
                changeId: 'c-current',
                extendByMinutes: 30
            });
            expect(store.turnOnProfile).not.toHaveBeenCalled();
        });
    });

    describe('extend mode', () => {
        const change = createLoggingChange({
            endsAt: '2026-12-09T14:30:00Z',
            latestAllowedEndsAt: '2026-12-09T18:00:00Z'
        });

        beforeEach(() => {
            setUp({ change });
            open();
        });

        function datetimeOf(testId: string): string {
            const value =
                spectator
                    .query(byTestId(testId), { root: true })
                    ?.querySelector('time')
                    ?.getAttribute('datetime') ?? '';

            return value ? new Date(value).toISOString() : '';
        }

        it('should name the extension on the button', () => {
            expect(submit()).toHaveText('Extend by 30 minutes');

            pick('profile-dialog-duration-60');

            expect(submit()).toHaveText('Extend by 1 hour');
        });

        it('should name an extension of one minute in the singular', () => {
            pick('profile-dialog-duration-custom');
            typeMinutes('1');

            expect(submit()?.textContent?.trim()).toBe('Extend by 1 minute');
        });

        it('should show the resulting end time', () => {
            expect(datetimeOf('profile-dialog-extend-ends')).toBe('2026-12-09T15:00:00.000Z');

            pick('profile-dialog-duration-120');

            expect(datetimeOf('profile-dialog-extend-ends')).toBe('2026-12-09T16:30:00.000Z');
        });

        it('should show the latest time it may end', () => {
            expect(datetimeOf('profile-dialog-extend-cap')).toBe('2026-12-09T18:00:00.000Z');
        });

        it('should write the latest time it may end in the language of the signed-in user', () => {
            // The language is read each time a time is written, so it applies at the next render.
            spectator.inject(LoginService).currentUserLanguageId = 'de_DE';
            pick('profile-dialog-duration-60');

            const shown = spectator
                .query(byTestId('profile-dialog-extend-cap'), { root: true })
                ?.querySelector('time')?.textContent;
            expect(shown?.trim()).toBe(
                new Intl.DateTimeFormat('de-DE', {
                    dateStyle: 'medium',
                    timeStyle: 'short'
                }).format(new Date('2026-12-09T18:00:00Z'))
            );
        });

        it('should refuse an extension past the cap with an explanation', () => {
            pick('profile-dialog-duration-custom');
            typeMinutes('211');

            expect(
                spectator.query(byTestId('profile-dialog-extend-beyond-cap'), { root: true })
            ).toContainText('Choose a shorter extension.');
            expect(submit()).toBeDisabled();
        });

        it('should allow an extension that ends exactly at the cap', () => {
            pick('profile-dialog-duration-custom');
            typeMinutes('210');

            expect(
                spectator.query(byTestId('profile-dialog-extend-beyond-cap'), { root: true })
            ).not.toExist();
            expect(submit()).not.toBeDisabled();
        });

        it('should name the latest allowed end time in a refusal past the cap', () => {
            store.loggingErrorKey.set('observability.error.END_TIME_BEYOND_MAXIMUM');
            spectator.detectChanges();

            const cap =
                spectator
                    .query(byTestId('profile-dialog-extend-cap'), { root: true })
                    ?.querySelector('time')?.textContent ?? '';
            expect(cap).not.toBe('');
            expect(spectator.query(byTestId('profile-dialog-error'), { root: true })).toHaveText(
                `The new end time would be later than ${cap.trim()}, four hours after the change was first turned on.`
            );
        });

        it('should name the change in a refusal saying it no longer exists', () => {
            store.loggingErrorKey.set('observability.error.CHANGE_NOT_FOUND');
            spectator.detectChanges();

            expect(spectator.query(byTestId('profile-dialog-error'), { root: true })).toHaveText(
                'There is no logging change with the id c-7f3e.'
            );
        });

        it('should extend the change by the chosen minutes', () => {
            pick('profile-dialog-duration-60');

            spectator.click(submit() as HTMLElement);

            expect(store.extendChange).toHaveBeenCalledWith({
                changeId: 'c-7f3e',
                extendByMinutes: 60
            });
        });

        it('should not offer other profiles', () => {
            expect(
                spectator.query(byTestId('profile-dialog-option-indexing'), { root: true })
            ).not.toExist();
        });
    });

    describe('keyboard and focus', () => {
        beforeEach(() => {
            setUp({ profileId: 'sign-in' });
            open();
        });

        it('should be a modal dialog with an accessible name', () => {
            const element = spectator.query('[role="dialog"]', { root: true });

            expect(element).toHaveAttribute('aria-modal', 'true');
            expect(element?.getAttribute('aria-labelledby')).toBeTruthy();
        });

        it('should move focus into the dialog when it opens', async () => {
            // PrimeNG moves focus once its opening motion ends, after the app is stable.
            await vi.waitFor(() =>
                expect(dialog()?.closest('[role="dialog"]')?.contains(document.activeElement)).toBe(
                    true
                )
            );
        });

        it('should close on Escape and return focus to the control that opened it', async () => {
            spectator.dispatchKeyboardEvent(document, 'keydown', 'Escape');
            spectator.detectChanges();
            await spectator.fixture.whenStable();

            expect(spectator.hostComponent.open()).toBe(false);
            expect(document.activeElement).toBe(
                spectator.query(byTestId('dialog-opener'), { root: true })
            );
        });

        it('should return focus to the opener when closed with Cancel', async () => {
            pick('profile-dialog-cancel');
            await spectator.fixture.whenStable();

            expect(spectator.hostComponent.open()).toBe(false);
            expect(document.activeElement).toBe(
                spectator.query(byTestId('dialog-opener'), { root: true })
            );
        });

        it('should give the close button an accessible name', () => {
            const close = spectator.query('[role="dialog"] button[aria-label]', { root: true });

            expect(close?.getAttribute('aria-label')).toBeTruthy();
        });
    });
});
