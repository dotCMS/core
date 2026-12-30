import { byTestId, createHostFactory, mockProvider, SpectatorHost } from '@openng/spectator/vitest';
import { MockInstance, vi } from 'vitest';

import { Component, signal } from '@angular/core';
import { provideNoopAnimations } from '@angular/platform-browser/animations';

import { Confirmation, ConfirmationService } from 'primeng/api';

import { DotMessageService } from '@dotcms/data-access';
import { LoginService } from '@dotcms/dotcms-js';

import { DotObservabilityLevelDialogComponent } from './level-dialog.component';

import { ObservabilityStore } from '../../store/observability.store';
import { createObservabilityMessageService } from '../../testing/observability-messages.mock';
import {
    createObservabilityStoreMock,
    ObservabilityStoreMock
} from '../../testing/observability-store.mock';
import { createLevelChange } from '../../testing/observability.mocks';

// Spectator declares the host in its testing module, so it cannot be standalone.
// eslint-disable-next-line @angular-eslint/prefer-standalone
@Component({ selector: 'dot-host', template: '', standalone: false })
class HostComponent {
    readonly open = signal(false);
    name = 'com.dotcms.content';
    currentLevel: string | null = 'INFO';
}

const LEVELS = ['OFF', 'FATAL', 'ERROR', 'WARN', 'INFO', 'DEBUG', 'TRACE', 'ALL'];

describe('DotObservabilityLevelDialogComponent', () => {
    let spectator: SpectatorHost<DotObservabilityLevelDialogComponent, HostComponent>;
    let store: ObservabilityStoreMock;
    let confirmSpy: MockInstance<(confirmation: Confirmation) => ConfirmationService>;
    let windowConfirm: MockInstance<(message?: string) => boolean>;
    let windowAlert: MockInstance<(message?: unknown) => void>;

    const createHost = createHostFactory({
        component: DotObservabilityLevelDialogComponent,
        host: HostComponent,
        detectChanges: false,
        providers: [
            provideNoopAnimations(),
            ConfirmationService,
            mockProvider(LoginService, { currentUserLanguageId: 'en_US' }),
            { provide: DotMessageService, useFactory: createObservabilityMessageService }
        ]
    });

    function setUp(hostProps: Partial<HostComponent> = {}): void {
        store = createObservabilityStoreMock();
        spectator = createHost(
            `<button type="button" data-testid="dialog-opener" (click)="open.set(true)">Open</button>
             <dot-observability-level-dialog
                [(visible)]="open"
                [name]="name"
                [currentLevel]="currentLevel" />`,
            {
                hostProps,
                providers: [{ provide: ObservabilityStore, useValue: store }]
            }
        );
        confirmSpy = vi.spyOn(spectator.inject(ConfirmationService), 'confirm');
        spectator.detectChanges();
    }

    /** Opens the dialog the way a person does, so the opener has focus first. */
    function open(): void {
        spectator.focus(byTestId('dialog-opener'));
        spectator.click(byTestId('dialog-opener'));
        spectator.detectChanges();
    }

    function dialog(): HTMLElement | null {
        return spectator.query(byTestId('level-dialog'), { root: true });
    }

    function query(testId: string): HTMLElement | null {
        return spectator.query(byTestId(testId), { root: true });
    }

    function submit(): HTMLButtonElement | null {
        return spectator.query<HTMLButtonElement>(byTestId('level-dialog-submit'), {
            root: true
        });
    }

    function pick(testId: string): void {
        spectator.click(query(testId) as HTMLElement);
        spectator.detectChanges();
    }

    function chooseLevel(level: string): void {
        pick(`level-dialog-level-${level}`);
    }

    beforeEach(() => {
        windowConfirm = vi.spyOn(window, 'confirm').mockReturnValue(true);
        windowAlert = vi.spyOn(window, 'alert').mockImplementation(() => undefined);
    });

    afterEach(() => {
        expect(windowConfirm).not.toHaveBeenCalled();
        expect(windowAlert).not.toHaveBeenCalled();
        vi.restoreAllMocks();
    });

    describe('opening', () => {
        it('should be closed until opened', () => {
            setUp();

            expect(dialog()).not.toExist();
        });

        it('should name the logger and its current level', () => {
            setUp();
            open();

            const element = spectator.query('[role="dialog"]', { root: true });
            expect(element).toContainText('Set the level of com.dotcms.content');
            expect(query('level-dialog-current')).toHaveText('Current level: INFO');
        });

        it('should call the root logger by name', () => {
            setUp({ name: 'ROOT', currentLevel: 'WARN' });
            open();

            expect(spectator.query('[role="dialog"]', { root: true })).toContainText(
                'Set the level of Root logger'
            );
        });

        it('should clear any earlier result when opened', () => {
            setUp();
            open();

            expect(store.clearLoggingResult).toHaveBeenCalled();
        });
    });

    describe('levels', () => {
        beforeEach(() => {
            setUp();
            open();
        });

        it('should offer every level as a radio button', () => {
            for (const level of LEVELS) {
                const option = query(`level-dialog-level-${level}`);
                expect(option?.querySelector('input[type="radio"]')).toExist();
                expect(option).toContainText(level);
            }
        });

        it('should start on DEBUG', () => {
            expect(
                query('level-dialog-level-DEBUG')?.querySelector<HTMLInputElement>('input')?.checked
            ).toBe(true);
        });
    });

    describe('a level more detailed than INFO', () => {
        beforeEach(() => {
            setUp();
            open();
        });

        it('should ask for a duration as for a profile, defaulting to 30 minutes', () => {
            for (const choice of ['30', '60', '120', 'custom']) {
                expect(query(`level-dialog-duration-${choice}`)).toExist();
            }
            expect(query('level-dialog-duration-240')).not.toExist();
            expect(submit()).toHaveText('Set to DEBUG for 30 minutes');
        });

        it('should name the chosen duration on the button', () => {
            pick('level-dialog-duration-60');
            expect(submit()).toHaveText('Set to DEBUG for 1 hour');

            pick('level-dialog-duration-120');
            expect(submit()).toHaveText('Set to DEBUG for 2 hours');
        });

        it('should accept a custom duration', () => {
            pick('level-dialog-duration-custom');
            spectator.typeInElement('15', query('level-dialog-custom-minutes') as HTMLElement);
            spectator.detectChanges();

            expect(submit()).toHaveText('Set to DEBUG for 15 minutes');
            expect(submit()).not.toBeDisabled();
        });

        it('should name one minute in the singular', () => {
            pick('level-dialog-duration-custom');
            spectator.typeInElement('1', query('level-dialog-custom-minutes') as HTMLElement);
            spectator.detectChanges();

            expect(submit()?.textContent?.trim()).toBe('Set to DEBUG for 1 minute');
        });

        it('should not call an empty custom duration invalid before it is filled in', () => {
            pick('level-dialog-duration-custom');

            expect(query('level-dialog-duration-error')).not.toExist();
            expect(query('level-dialog-custom-minutes')).not.toHaveAttribute(
                'aria-invalid',
                'true'
            );
            expect(submit()).toHaveText('Set to DEBUG');
            expect(submit()).toBeDisabled();
        });

        it('should explain an empty custom duration once the field is left', () => {
            pick('level-dialog-duration-custom');
            const field = query('level-dialog-custom-minutes') as HTMLElement;
            spectator.focus(field);
            spectator.blur(field);
            spectator.detectChanges();

            expect(query('level-dialog-duration-error')).toHaveText(
                'Enter a whole number of minutes from 1 to 240.'
            );
        });

        for (const value of ['0', '241', '1.5', 'ten']) {
            it(`should refuse a custom duration of "${value}" with an explanation`, () => {
                pick('level-dialog-duration-custom');
                spectator.typeInElement(value, query('level-dialog-custom-minutes') as HTMLElement);
                spectator.detectChanges();

                expect(query('level-dialog-duration-error')).toHaveText(
                    'Enter a whole number of minutes from 1 to 240.'
                );
                expect(submit()).toBeDisabled();
            });
        }

        it('should set the level for the chosen duration without asking again', () => {
            pick('level-dialog-duration-60');
            spectator.click(submit() as HTMLElement);

            expect(confirmSpy).not.toHaveBeenCalled();
            expect(store.setLevel).toHaveBeenCalledWith({
                name: 'com.dotcms.content',
                level: 'DEBUG',
                durationMinutes: 60
            });
        });

        it('should say nothing about restart', () => {
            expect(query('level-dialog-until-restart')).not.toExist();
        });
    });

    describe('INFO or less detailed', () => {
        beforeEach(() => {
            setUp();
            open();
        });

        for (const level of ['OFF', 'FATAL', 'ERROR', 'WARN', 'INFO']) {
            it(`should ask no duration for ${level} and say it lasts until restart`, () => {
                chooseLevel(level);

                expect(query('level-dialog-duration-30')).not.toExist();
                expect(query('level-dialog-until-restart')).toHaveText(
                    'This change lasts until it is changed back or the node restarts. A lasting change belongs in the logging configuration.'
                );
                expect(submit()).toHaveText(`Set to ${level} until restart`);
            });
        }

        it('should set the level with no duration and without asking again', () => {
            chooseLevel('WARN');
            spectator.click(submit() as HTMLElement);

            expect(confirmSpy).not.toHaveBeenCalled();
            expect(store.setLevel).toHaveBeenCalledWith({
                name: 'com.dotcms.content',
                level: 'WARN',
                durationMinutes: null
            });
        });
    });

    describe('levels that need a confirmation', () => {
        for (const level of ['TRACE', 'ALL']) {
            describe(level, () => {
                beforeEach(() => {
                    setUp();
                    open();
                    chooseLevel(level);
                });

                it('should note the log volume in the dialog', () => {
                    expect(query('level-dialog-volume-note')).toHaveText(
                        'This can write a large volume of log lines and slow the node down.'
                    );
                });

                it('should ask for confirmation in the product dialog, with the volume note, before setting it', () => {
                    spectator.click(submit() as HTMLElement);

                    expect(confirmSpy).toHaveBeenCalledTimes(1);
                    const confirmation = confirmSpy.mock.calls[0][0];
                    expect(confirmation.header).toBe('Confirm a high-volume level');
                    expect(confirmation.message).toContain('com.dotcms.content');
                    expect(confirmation.message).toContain(level);
                    expect(confirmation.message).toContain('large volume of log lines');
                    expect(confirmation.acceptLabel).toBe('Set level');
                    expect(confirmation.rejectLabel).toBe('Cancel');
                    expect(store.setLevel).not.toHaveBeenCalled();
                });

                it('should set it once confirmed', () => {
                    spectator.click(submit() as HTMLElement);
                    confirmSpy.mock.calls[0][0].accept?.();

                    expect(store.setLevel).toHaveBeenCalledWith({
                        name: 'com.dotcms.content',
                        level,
                        durationMinutes: 30
                    });
                });

                it('should not set it when the confirmation is declined', () => {
                    spectator.click(submit() as HTMLElement);
                    confirmSpy.mock.calls[0][0].reject?.();

                    expect(store.setLevel).not.toHaveBeenCalled();
                });
            });
        }

        it('should ask for confirmation for the root logger at any level', () => {
            setUp({ name: 'ROOT', currentLevel: 'WARN' });
            open();
            chooseLevel('ERROR');

            expect(query('level-dialog-volume-note')).toExist();

            spectator.click(submit() as HTMLElement);

            expect(confirmSpy).toHaveBeenCalledTimes(1);
            expect(confirmSpy.mock.calls[0][0].message).toContain('Root logger');
            expect(store.setLevel).not.toHaveBeenCalled();

            confirmSpy.mock.calls[0][0].accept?.();

            expect(store.setLevel).toHaveBeenCalledWith({
                name: 'ROOT',
                level: 'ERROR',
                durationMinutes: null
            });
        });

        it('should not ask for DEBUG on an ordinary logger', () => {
            setUp();
            open();

            expect(query('level-dialog-volume-note')).not.toExist();
        });
    });

    describe('result', () => {
        beforeEach(() => {
            setUp();
            open();
        });

        it('should not send while a change is being saved', () => {
            store.loggingSaving.set(true);
            spectator.detectChanges();

            expect(submit()).toBeDisabled();
        });

        it('should close once the change is made, so the notice above the table shows it', async () => {
            spectator.click(submit() as HTMLElement);
            store.loggingLastChange.set(createLevelChange());
            spectator.detectChanges();
            await spectator.fixture.whenStable();

            expect(spectator.hostComponent.open()).toBe(false);
        });

        it('should show a refusal from its error code and stay open', () => {
            spectator.click(submit() as HTMLElement);
            store.loggingErrorKey.set('observability.error.PROTECTED_LOGGER');
            spectator.detectChanges();

            expect(query('level-dialog-error')).toHaveText(
                'The logger com.dotcms.content writes the security, admin or activity lines and cannot be changed.'
            );
            expect(query('level-dialog-error')).toHaveAttribute('role', 'alert');
            expect(spectator.hostComponent.open()).toBe(true);
        });
    });

    describe('keyboard and focus', () => {
        beforeEach(() => {
            setUp();
            open();
        });

        it('should be a modal dialog with an accessible name', () => {
            const element = spectator.query('[role="dialog"]', { root: true });

            expect(element).toHaveAttribute('aria-modal', 'true');
            expect(element?.getAttribute('aria-labelledby')).toBeTruthy();
        });

        it('should move focus into the dialog when it opens', async () => {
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
            pick('level-dialog-cancel');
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

        it('should group the levels and the durations under a legend', () => {
            const legends = Array.from(
                spectator.queryAll('[role="dialog"] fieldset legend', { root: true })
            ).map((legend) => legend.textContent?.trim());

            expect(legends).toEqual(['Level', 'Duration']);
        });
    });
});
