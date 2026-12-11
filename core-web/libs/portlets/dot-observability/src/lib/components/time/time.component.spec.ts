import {
    byTestId,
    createComponentFactory,
    mockProvider,
    Spectator
} from '@openng/spectator/vitest';
import { vi } from 'vitest';

import { DotMessageService } from '@dotcms/data-access';
import { LoginService } from '@dotcms/dotcms-js';
import { MockDotMessageService } from '@dotcms/utils-testing';

import { DotObservabilityTimeComponent } from './time.component';

const NOW = new Date('2026-12-09T14:00:00Z');
const FIVE_MINUTES_AGO = '2026-12-09T13:55:00Z';
const EXACT_FORMAT: Intl.DateTimeFormatOptions = { dateStyle: 'medium', timeStyle: 'medium' };

describe('DotObservabilityTimeComponent', () => {
    let spectator: Spectator<DotObservabilityTimeComponent>;

    const createComponent = createComponentFactory({
        component: DotObservabilityTimeComponent,
        providers: [
            {
                provide: DotMessageService,
                useValue: new MockDotMessageService({ 'observability.time.never': 'Never' })
            }
        ]
    });

    // As after a page reload: only the signed-in user's language is known
    function render(value: string | null, languageId = 'en_US'): void {
        spectator = createComponent({
            detectChanges: false,
            providers: [mockProvider(LoginService, { currentUserLanguageId: languageId })]
        });
        spectator.setInput('value', value);
        spectator.detectChanges();
    }

    beforeEach(() => {
        vi.useFakeTimers();
        vi.setSystemTime(NOW);
    });

    afterEach(() => {
        vi.useRealTimers();
    });

    it('should show the time relative to now with Intl.RelativeTimeFormat', () => {
        render(FIVE_MINUTES_AGO);

        expect(spectator.query(byTestId('time-relative'))).toHaveText('5 minutes ago');
    });

    it('should move the relative time on as time passes while the time itself stays the same', () => {
        render(FIVE_MINUTES_AGO);

        vi.advanceTimersByTime(60_000);
        spectator.detectChanges();

        expect(spectator.query(byTestId('time-relative'))).toHaveText('6 minutes ago');
    });

    it('should show a time that arrives between two ticks as now, not in the future', () => {
        render(FIVE_MINUTES_AGO);

        // 10 seconds on, before the next tick, a re-run stamps its results with the time now
        vi.advanceTimersByTime(10_000);
        spectator.setInput('value', '2026-12-09T14:00:10Z');
        spectator.detectChanges();

        expect(spectator.query(byTestId('time-relative'))).toHaveText('now');
    });

    it('should show a time a few seconds ahead of the browser clock as now', () => {
        render('2026-12-09T14:00:03Z');

        expect(spectator.query(byTestId('time-relative'))).toHaveText('now');
    });

    it("should use the signed-in user's language", () => {
        render(FIVE_MINUTES_AGO, 'es_ES');

        expect(spectator.query(byTestId('time-relative'))).toHaveText(
            new Intl.RelativeTimeFormat('es-ES', { numeric: 'auto' }).format(-5, 'minute')
        );
    });

    it('should show a time well ahead of the browser clock as the future time it is', () => {
        // such as the end of a change set to run for 30 minutes
        render('2026-12-09T14:30:00Z');

        expect(spectator.query(byTestId('time-relative'))).toHaveText('in 30 minutes');
    });

    it('should format in German for a German user after a reload', () => {
        render(FIVE_MINUTES_AGO, 'de_DE');

        expect(spectator.query(byTestId('time-relative'))).toHaveText(
            new Intl.RelativeTimeFormat('de-DE', { numeric: 'auto' }).format(-5, 'minute')
        );
        expect(spectator.query(byTestId('time'))).toHaveAttribute(
            'title',
            new Intl.DateTimeFormat('de-DE', EXACT_FORMAT).format(new Date(FIVE_MINUTES_AGO))
        );
    });

    it('should give the exact locale-formatted time on hover', () => {
        render(FIVE_MINUTES_AGO);
        const exact = new Intl.DateTimeFormat('en-US', EXACT_FORMAT).format(
            new Date(FIVE_MINUTES_AGO)
        );

        expect(spectator.query(byTestId('time'))).toHaveAttribute('title', exact);
    });

    it('should be reachable by keyboard focus', () => {
        render(FIVE_MINUTES_AGO);

        expect(spectator.query(byTestId('time'))).toHaveAttribute('tabindex', '0');
    });

    it('should give screen readers the exact time', () => {
        render(FIVE_MINUTES_AGO);
        const exact = new Intl.DateTimeFormat('en-US', EXACT_FORMAT).format(
            new Date(FIVE_MINUTES_AGO)
        );

        expect(spectator.query(byTestId('time-exact'))).toHaveText(exact);
        expect(spectator.query(byTestId('time-exact'))).toHaveClass('sr-only');
    });

    it('should carry the machine-readable time', () => {
        render(FIVE_MINUTES_AGO);

        expect(spectator.query(byTestId('time'))).toHaveAttribute('datetime', FIVE_MINUTES_AGO);
    });

    it('should say "Never" when there is no time', () => {
        render(null);

        expect(spectator.query(byTestId('time-missing'))).toHaveText('Never');
        expect(spectator.query(byTestId('time'))).not.toExist();
    });
});
