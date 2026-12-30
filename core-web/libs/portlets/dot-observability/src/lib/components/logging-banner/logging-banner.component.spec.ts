import {
    byTestId,
    createComponentFactory,
    mockProvider,
    Spectator
} from '@openng/spectator/vitest';
import { MockInstance, vi } from 'vitest';

import { provideRouter } from '@angular/router';

import { Confirmation, ConfirmationService } from 'primeng/api';

import { DotMessageService } from '@dotcms/data-access';
import { LoginService } from '@dotcms/dotcms-js';
import { ComponentStatus } from '@dotcms/dotcms-models';

import { DotObservabilityLoggingBannerComponent } from './logging-banner.component';

import { ObservabilityStore } from '../../store/observability.store';
import { createObservabilityMessageService } from '../../testing/observability-messages.mock';
import {
    createObservabilityStoreMock,
    ObservabilityStoreMock,
    setActiveChanges
} from '../../testing/observability-store.mock';
import { createLoggingChange } from '../../testing/observability.mocks';

/** The browser clock in these tests: one minute after the profile was turned on. */
const NOW = new Date('2026-12-09T14:01:00Z');

const SOMEONE_ELSES = createLoggingChange({
    changeId: 'c-other',
    createdBy: { userId: 'dotcms.org.2', name: 'Second Admin' },
    createdAt: '2026-12-09T10:00:00Z',
    endsAt: '2026-12-09T14:30:00Z'
});

describe('DotObservabilityLoggingBannerComponent', () => {
    let spectator: Spectator<DotObservabilityLoggingBannerComponent>;
    let store: ObservabilityStoreMock;
    let confirmationService: ConfirmationService;
    let confirmSpy: MockInstance<(confirmation: Confirmation) => ConfirmationService>;
    let windowConfirm: MockInstance<(message?: string) => boolean>;
    let windowAlert: MockInstance<(message?: unknown) => void>;

    const createComponent = createComponentFactory({
        component: DotObservabilityLoggingBannerComponent,
        detectChanges: false,
        providers: [
            provideRouter([]),
            ConfirmationService,
            mockProvider(LoginService, { currentUserLanguageId: 'en_US' }),
            { provide: DotMessageService, useFactory: createObservabilityMessageService }
        ]
    });

    beforeEach(() => {
        vi.useFakeTimers();
        vi.setSystemTime(NOW);
        windowConfirm = vi.spyOn(window, 'confirm').mockReturnValue(true);
        windowAlert = vi.spyOn(window, 'alert').mockImplementation(() => undefined);
        store = createObservabilityStoreMock();
        spectator = createComponent({
            providers: [{ provide: ObservabilityStore, useValue: store }]
        });
        confirmationService = spectator.inject(ConfirmationService);
        confirmSpy = vi.spyOn(confirmationService, 'confirm');
    });

    afterEach(() => {
        expect(windowConfirm).not.toHaveBeenCalled();
        expect(windowAlert).not.toHaveBeenCalled();
        vi.restoreAllMocks();
        vi.useRealTimers();
    });

    function rows(): HTMLElement[] {
        return spectator.queryAll(byTestId('logging-banner-row'));
    }

    describe('with no change in effect', () => {
        it('should show nothing', () => {
            setActiveChanges(store, []);
            spectator.detectChanges();

            expect(spectator.query(byTestId('logging-banner'))).not.toExist();
        });
    });

    describe('with a profile in effect', () => {
        beforeEach(() => {
            setActiveChanges(store, [createLoggingChange()]);
            spectator.detectChanges();
        });

        it('should be a labelled region', () => {
            const banner = spectator.query(byTestId('logging-banner'));

            expect(banner).toHaveAttribute('role', 'region');
            expect(banner).toHaveAttribute('aria-label', 'Logging changes in effect');
        });

        it('should show one row per change, naming the area and who turned it on', () => {
            expect(rows()).toHaveLength(1);
            expect(rows()[0]).toContainText('Sign-in and authentication');
            expect(spectator.query(byTestId('logging-banner-who'))).toHaveText('by Admin User');
        });

        it('should show the time remaining from the end time', () => {
            expect(spectator.query(byTestId('logging-banner-remaining'))).toHaveText(
                '29 minutes left'
            );
        });

        it('should count down as time passes', () => {
            vi.advanceTimersByTime(60_000);
            spectator.detectChanges();

            expect(spectator.query(byTestId('logging-banner-remaining'))).toHaveText(
                '28 minutes left'
            );
        });

        it('should keep the countdown text out of the live region', () => {
            expect(
                spectator.query(byTestId('logging-banner'))?.querySelector('[aria-live]')
            ).toBeNull();
        });

        it('should name the area on the turn-off button', () => {
            expect(spectator.query(byTestId('logging-banner-turn-off'))).toHaveAttribute(
                'aria-label',
                'Turn off Sign-in and authentication'
            );
        });
    });

    it('should call the root logger what the Logging section calls it', () => {
        setActiveChanges(store, [
            createLoggingChange({ type: 'LEVEL', profileId: null, names: ['ROOT'], level: 'WARN' })
        ]);
        spectator.detectChanges();

        expect(rows()[0]).toContainText('Root logger at WARN');
    });

    describe('clock offset', () => {
        it('should count from the server clock, not the browser clock', () => {
            // The browser is one minute ahead of the server, so 30 minutes remain on the server.
            store.loggingClockOffsetMs.set(-60_000);
            setActiveChanges(store, [createLoggingChange()]);
            spectator.detectChanges();

            expect(spectator.query(byTestId('logging-banner-remaining'))).toHaveText(
                '30 minutes left'
            );
        });

        it('should say less than a minute when under a minute remains', () => {
            setActiveChanges(store, [createLoggingChange({ endsAt: '2026-12-09T14:01:30Z' })]);
            spectator.detectChanges();

            expect(spectator.query(byTestId('logging-banner-remaining'))).toHaveText(
                'Less than a minute left'
            );
        });
    });

    describe('a change with no duration', () => {
        it('should say "until restart"', () => {
            setActiveChanges(store, [
                createLoggingChange({
                    changeId: 'c-level',
                    type: 'LEVEL',
                    profileId: null,
                    names: ['com.dotcms.rendering'],
                    level: 'WARN',
                    endsAt: null,
                    latestAllowedEndsAt: null
                })
            ]);
            spectator.detectChanges();

            expect(rows()[0]).toContainText('com.dotcms.rendering at WARN');
            expect(spectator.query(byTestId('logging-banner-remaining'))).toHaveText(
                'Until restart'
            );
        });
    });

    describe('a change made through the logger API', () => {
        it('should be shown like any other', () => {
            setActiveChanges(store, [
                createLoggingChange({
                    changeId: 'c-api',
                    type: 'LEVEL',
                    profileId: null,
                    names: ['com.dotcms.content'],
                    level: 'DEBUG',
                    origin: 'API',
                    endsAt: '2026-12-09T14:16:00Z'
                })
            ]);
            spectator.detectChanges();

            expect(rows()[0]).toContainText('com.dotcms.content at DEBUG');
            expect(spectator.query(byTestId('logging-banner-remaining'))).toHaveText(
                '15 minutes left'
            );
        });
    });

    describe('view output', () => {
        function viewOutput(row: HTMLElement): HTMLAnchorElement {
            return row.querySelector(
                '[data-testid="logging-banner-view-output"]'
            ) as HTMLAnchorElement;
        }

        it('should link a profile to the Log viewer on its names since it was turned on', () => {
            setActiveChanges(store, [createLoggingChange()]);
            spectator.detectChanges();

            const link = viewOutput(rows()[0]);
            const url = new URL(link.href);

            expect(link).toHaveText('View output');
            expect(link).toHaveAttribute('aria-label', 'View output of Sign-in and authentication');
            expect(url.pathname).toBe('/observability-beta/logs');
            expect(url.searchParams.get('names')).toBe(
                'com.dotcms.auth,com.dotcms.cms.login,com.dotcms.rest.WebResource'
            );
            expect(url.searchParams.get('from')).toBe('2026-12-09T14:00:00Z');
            expect(url.searchParams.has('to')).toBe(false);
        });

        it('should link a level change to the Log viewer on its names since it was made', () => {
            setActiveChanges(store, [
                createLoggingChange({
                    changeId: 'c-level',
                    type: 'LEVEL',
                    profileId: null,
                    names: ['com.dotcms.rendering'],
                    level: 'DEBUG',
                    createdAt: '2026-12-09T13:45:00Z'
                })
            ]);
            spectator.detectChanges();

            const link = viewOutput(rows()[0]);
            const url = new URL(link.href);

            expect(link).toHaveAttribute(
                'aria-label',
                'View output of com.dotcms.rendering at DEBUG'
            );
            expect(url.pathname).toBe('/observability-beta/logs');
            expect(url.searchParams.get('names')).toBe('com.dotcms.rendering');
            expect(url.searchParams.get('from')).toBe('2026-12-09T13:45:00Z');
        });
    });

    describe('turning off', () => {
        it('should turn off one’s own change at once, without asking', () => {
            setActiveChanges(store, [createLoggingChange()]);
            spectator.detectChanges();

            spectator.click(byTestId('logging-banner-turn-off'));

            expect(confirmSpy).not.toHaveBeenCalled();
            expect(store.turnOffChange).toHaveBeenCalledWith('c-7f3e');
        });

        it('should ask first, naming who turned it on and when, for someone else’s change', () => {
            setActiveChanges(store, [SOMEONE_ELSES]);
            spectator.detectChanges();

            spectator.click(byTestId('logging-banner-turn-off'));

            expect(confirmSpy).toHaveBeenCalledTimes(1);
            const confirmation = confirmSpy.mock.calls[0][0];
            expect(confirmation.header).toBe('Turn off a change someone else made');
            expect(confirmation.message).toContain('Second Admin');
            expect(confirmation.message).toContain('Sign-in and authentication');
            expect(confirmation.message).toContain('Dec 9, 2026');
            expect(confirmation.acceptLabel).toBe('Turn off');
            expect(confirmation.rejectLabel).toBe('Cancel');
            expect(store.turnOffChange).not.toHaveBeenCalled();
        });

        it('should turn someone else’s change off once confirmed', () => {
            setActiveChanges(store, [SOMEONE_ELSES]);
            spectator.detectChanges();

            spectator.click(byTestId('logging-banner-turn-off'));
            confirmSpy.mock.calls[0][0].accept?.();

            expect(store.turnOffChange).toHaveBeenCalledWith('c-other');
        });

        it('should ask first, saying the creator is not recorded, for a change with no creator', () => {
            setActiveChanges(store, [
                createLoggingChange({ changeId: 'c-unknown', createdBy: null, origin: 'API' })
            ]);
            spectator.detectChanges();

            spectator.click(byTestId('logging-banner-turn-off'));

            expect(confirmSpy).toHaveBeenCalledTimes(1);
            const confirmation = confirmSpy.mock.calls[0][0];
            expect(confirmation.message).toContain('Who turned it on is not recorded');
            expect(confirmation.message).toContain('Sign-in and authentication');
            expect(store.turnOffChange).not.toHaveBeenCalled();

            confirmation.accept?.();

            expect(store.turnOffChange).toHaveBeenCalledWith('c-unknown');
        });

        it('should leave someone else’s change on when the confirmation is declined', () => {
            setActiveChanges(store, [SOMEONE_ELSES]);
            spectator.detectChanges();

            spectator.click(byTestId('logging-banner-turn-off'));
            confirmSpy.mock.calls[0][0].reject?.();

            expect(store.turnOffChange).not.toHaveBeenCalled();
        });
    });

    describe('failures', () => {
        it('should say the active changes could not be loaded when the first read fails', () => {
            store.loggingActiveStatus.set(ComponentStatus.ERROR);
            spectator.detectChanges();

            expect(spectator.query(byTestId('logging-banner-load-error'))).toHaveText(
                'Active logging changes could not be loaded.'
            );
            expect(rows()).toHaveLength(0);
        });

        it('should show a refused turn-off next to the changes', () => {
            setActiveChanges(store, [createLoggingChange()]);
            store.loggingNoticeErrorKey.set('observability.logging.error.generic');
            spectator.detectChanges();

            const error = spectator.query(byTestId('logging-banner-error'));
            expect(error).toHaveText('The change could not be made. Try again.');
            expect(error).toHaveAttribute('role', 'alert');
            expect(rows()).toHaveLength(1);
        });

        it('should show a refused turn-off even when no row is left', () => {
            setActiveChanges(store, []);
            store.loggingNoticeErrorKey.set('observability.logging.error.generic');
            spectator.detectChanges();

            expect(spectator.query(byTestId('logging-banner-error'))).toHaveText(
                'The change could not be made. Try again.'
            );
        });

        it('should disable the turn-off button of a row whose turn-off is waiting', () => {
            setActiveChanges(store, [
                createLoggingChange(),
                createLoggingChange({ changeId: 'c-other' })
            ]);
            store.loggingTurningOff.set(['c-7f3e']);
            spectator.detectChanges();

            const buttons = spectator.queryAll(byTestId('logging-banner-turn-off'));
            expect(buttons[0]).toBeDisabled();
            expect(buttons[1]).not.toBeDisabled();
        });

        it('should name the change in a refusal about a change that does not exist', () => {
            setActiveChanges(store, [createLoggingChange()]);
            store.loggingNoticeErrorKey.set('observability.error.CHANGE_NOT_FOUND');
            store.loggingNoticeErrorChangeId.set('c-7f3e');
            spectator.detectChanges();

            expect(spectator.query(byTestId('logging-banner-error'))).toHaveText(
                'There is no logging change with the id c-7f3e.'
            );
        });

        it('should say the changes shown may be out of date after a failed refresh', () => {
            setActiveChanges(store, [createLoggingChange()]);
            store.loggingActiveStale.set(true);
            spectator.detectChanges();

            expect(spectator.query(byTestId('logging-banner-stale'))).toExist();
        });

        it('should show no failure while there is none', () => {
            setActiveChanges(store, [createLoggingChange()]);
            spectator.detectChanges();

            expect(spectator.query(byTestId('logging-banner-error'))).not.toExist();
            expect(spectator.query(byTestId('logging-banner-load-error'))).not.toExist();
        });
    });
});
