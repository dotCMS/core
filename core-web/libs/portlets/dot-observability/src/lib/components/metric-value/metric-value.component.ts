import { ChangeDetectionStrategy, Component, computed, inject, input } from '@angular/core';

import { DotMessageService } from '@dotcms/data-access';
import { LoginService } from '@dotcms/dotcms-js';
import { DotMessagePipe } from '@dotcms/ui';

import { ObservabilityMetric } from '../../models/observability.models';
import { userLocale } from '../../utils/user-locale';
import { DotObservabilityTimeComponent } from '../time/time.component';

const MEBIBYTE = 1024 ** 2;
const GIBIBYTE = 1024 ** 3;
/** Below this a positive value shows as 0 with one decimal. */
const ROUNDS_TO_ZERO = 0.05;
/** The smallest positive value shown as itself; anything under it shows as "<" this. */
const SMALLEST_SHOWN = 0.01;

/** Icon per named state. Each has its own shape, so colour is never the only cue. */
const STATE_ICONS: Record<string, string> = {
    GREEN: 'check_circle',
    YELLOW: 'warning',
    RED: 'cancel',
    REACHABLE: 'check_circle',
    UNREACHABLE: 'cancel'
};

/**
 * One figure: its readable name, its value with the unit in the signed-in user's language, and
 * the period it covers. A figure without a value says why in words instead of showing 0.
 */
@Component({
    selector: 'dot-observability-metric-value',
    imports: [DotMessagePipe, DotObservabilityTimeComponent],
    changeDetection: ChangeDetectionStrategy.OnPush,
    template: `
        <div class="flex flex-col gap-1">
            <span class="text-sm text-gray-700" data-testid="metric-label">{{ label() }}</span>
            @if (shown(); as shown) {
                <span class="inline-flex items-center gap-1">
                    @if (stateIcon(); as icon) {
                        <span
                            class="material-symbols-rounded text-xl! leading-none!"
                            aria-hidden="true"
                            data-testid="metric-state-icon">
                            {{ icon }}
                        </span>
                    }
                    <span class="text-xl font-semibold" data-testid="metric-value">
                        {{ shown }}
                    </span>
                </span>
            } @else {
                <span class="text-xl" data-testid="metric-state">{{ missing() }}</span>
            }
            @let figure = metric();
            @switch (figure.period) {
                @case ('LAST_INTERVAL') {
                    @if (figure.intervalSeconds !== null) {
                        <span class="text-sm text-gray-700" data-testid="metric-period">
                            {{
                                'observability.metric.period.LAST_INTERVAL'
                                    | dm: [figure.intervalSeconds + '']
                            }}
                        </span>
                    }
                }
                @case ('AS_OF_CHECK') {
                    <span class="text-sm text-gray-700" data-testid="metric-period">
                        {{ 'observability.metric.period.AS_OF_CHECK' | dm }}
                        @if (figure.asOf) {
                            <dot-observability-time [value]="figure.asOf" />
                        }
                    </span>
                }
                @default {
                    <span class="text-sm text-gray-700" data-testid="metric-period">
                        {{ 'observability.metric.period.' + figure.period | dm }}
                    </span>
                }
            }
        </div>
    `
})
export class DotObservabilityMetricValueComponent {
    readonly metric = input.required<ObservabilityMetric>();

    readonly #messages = inject(DotMessageService);
    readonly #login = inject(LoginService);

    protected readonly label = computed(() =>
        this.#translateOr(`observability.metric.${this.metric().key}`, this.metric().key)
    );

    /** The value with its unit, or null when the figure has none to show. */
    protected readonly shown = computed(() => {
        const { state, unit, value, text } = this.metric();
        if (state !== 'OK') {
            return null;
        }

        if (unit === 'STATE') {
            return text ? this.#translateOr(`observability.metric.text.${text}`, text) : null;
        }

        if (value === null) {
            return null;
        }

        const formatted = unit === 'BYTES' ? this.#bytes(value) : this.#number(value);

        return this.#messages.get(`observability.metric.unit.${unit}`, formatted);
    });

    /** The icon for a named state the portlet has words for, otherwise null. */
    protected readonly stateIcon = computed(() => {
        const { state, unit, text } = this.metric();

        return state === 'OK' && unit === 'STATE' && text ? (STATE_ICONS[text] ?? null) : null;
    });

    /** Why there is no value; a figure that says OK but has none counts as not reported. */
    protected readonly missing = computed(() => {
        const state = this.metric().state;

        return this.#messages.get(
            `observability.metric.state.${state === 'OK' ? 'NOT_REPORTED' : state}`
        );
    });

    /** Memory in megabytes below a gibibyte and in gigabytes from there, counted in 1024s. */
    #bytes(bytes: number): string {
        return bytes >= GIBIBYTE
            ? this.#messages.get('observability.metric.bytes.GB', this.#number(bytes / GIBIBYTE))
            : this.#messages.get('observability.metric.bytes.MB', this.#number(bytes / MEBIBYTE));
    }

    /**
     * A number in the signed-in user's language, read when formatting because it is set once auth
     * loads. One decimal is enough except for a real value that would round to 0 and so read as
     * "none": that one gets two decimals, and below 0.01 shows as "<0.01".
     */
    #number(value: number): string {
        const locale = userLocale(this.#login.currentUserLanguageId);
        const format = (digits: number, n: number) =>
            new Intl.NumberFormat(locale, { maximumFractionDigits: digits }).format(n);

        if (value > 0 && value < ROUNDS_TO_ZERO) {
            return value < SMALLEST_SHOWN ? `<${format(2, SMALLEST_SHOWN)}` : format(2, value);
        }

        return format(1, value);
    }

    #translateOr(key: string, fallback: string): string {
        const translated = this.#messages.get(key);

        return translated && translated !== key ? translated : fallback;
    }
}
