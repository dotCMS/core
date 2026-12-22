import {
    ChangeDetectionStrategy,
    Component,
    computed,
    DestroyRef,
    inject,
    input,
    NgZone,
    signal
} from '@angular/core';

import { LoginService } from '@dotcms/dotcms-js';
import { DotMessagePipe } from '@dotcms/ui';

import { userLocale } from '../../utils/user-locale';

const UNITS: [Intl.RelativeTimeFormatUnit, number][] = [
    ['year', 31_536_000],
    ['month', 2_592_000],
    ['day', 86_400],
    ['hour', 3_600],
    ['minute', 60],
    ['second', 1]
];

/** How often the relative time is worked out again, so it ages while the time stays the same. */
const TICK_MS = 15_000;

const EXACT_FORMAT: Intl.DateTimeFormatOptions = { dateStyle: 'medium', timeStyle: 'medium' };

/**
 * A time shown relative to now ("5 minutes ago") in the signed-in user's language, with the exact time on
 * hover and keyboard focus and for screen readers. "Never" when there is no time.
 */
@Component({
    selector: 'dot-observability-time',
    imports: [DotMessagePipe],
    changeDetection: ChangeDetectionStrategy.OnPush,
    template: `
        @if (value(); as value) {
            <time [attr.datetime]="value" [title]="exact()" tabindex="0" data-testid="time">
                <span aria-hidden="true" data-testid="time-relative">{{ relative() }}</span>
                <span class="sr-only" data-testid="time-exact">{{ exact() }}</span>
            </time>
        } @else {
            <span data-testid="time-missing">{{ 'observability.time.never' | dm }}</span>
        }
    `
})
export class DotObservabilityTimeComponent {
    readonly value = input<string | null>(null);

    readonly #login = inject(LoginService);
    readonly #now = signal(Date.now());

    constructor() {
        // Outside the zone so the timer does not keep the app from settling; the signal still
        // marks the view for checking.
        const timer = inject(NgZone).runOutsideAngular(() =>
            setInterval(() => this.#now.set(Date.now()), TICK_MS)
        );
        inject(DestroyRef).onDestroy(() => clearInterval(timer));
    }

    protected readonly relative = computed(() => {
        const value = this.value();
        if (!value) {
            return '';
        }

        // The ticking signal only makes the label age; the time is measured against the clock
        // as it is now, because the signal can be up to one tick old when a new time arrives.
        // A time less than one tick ahead of the browser clock is a time just produced by a
        // server whose clock runs slightly ahead, so it reads as now; a time further ahead, such
        // as when a change ends, is shown as the future time it is.
        this.#now();
        const ahead = Math.round((new Date(value).getTime() - Date.now()) / 1000);
        const seconds = ahead > 0 && ahead < TICK_MS / 1000 ? 0 : ahead;
        const [unit, size] =
            UNITS.find(([, unitSeconds]) => Math.abs(seconds) >= unitSeconds) ?? UNITS[5];

        return new Intl.RelativeTimeFormat(this.#locale(), { numeric: 'auto' }).format(
            Math.round(seconds / size),
            unit
        );
    });

    protected readonly exact = computed(() => {
        const value = this.value();

        return value
            ? new Intl.DateTimeFormat(this.#locale(), EXACT_FORMAT).format(new Date(value))
            : '';
    });

    /** The signed-in user's locale, read when formatting because it is set once auth loads. */
    #locale(): string | undefined {
        return userLocale(this.#login.currentUserLanguageId);
    }
}
