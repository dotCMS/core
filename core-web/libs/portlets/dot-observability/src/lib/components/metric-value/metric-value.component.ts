import { ChangeDetectionStrategy, Component, computed, inject, input } from '@angular/core';

import { DotFormatDateService, DotMessageService } from '@dotcms/data-access';
import { DotMessagePipe } from '@dotcms/ui';

import { ObservabilityMetric } from '../../models/observability.models';
import { DotObservabilityTimeComponent } from '../time/time.component';

const MEBIBYTE = 1024 ** 2;
const GIBIBYTE = 1024 ** 3;

/**
 * One figure: its readable name, its value with the unit in the admin UI locale, and the period
 * it covers. A figure without a value says why in words instead of showing 0.
 */
@Component({
    selector: 'dot-observability-metric-value',
    imports: [DotMessagePipe, DotObservabilityTimeComponent],
    changeDetection: ChangeDetectionStrategy.OnPush,
    template: `
        <div class="flex flex-col gap-1">
            <span class="text-sm text-gray-700" data-testid="metric-label">{{ label() }}</span>
            @if (shown(); as shown) {
                <span class="text-xl font-semibold" data-testid="metric-value">{{ shown }}</span>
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
    readonly #formatDate = inject(DotFormatDateService);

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
            ? `${this.#number(bytes / GIBIBYTE)} GB`
            : `${this.#number(bytes / MEBIBYTE)} MB`;
    }

    #number(value: number): string {
        return new Intl.NumberFormat(this.#formatDate.localeOptions?.locale?.code, {
            maximumFractionDigits: 1
        }).format(value);
    }

    #translateOr(key: string, fallback: string): string {
        const translated = this.#messages.get(key);

        return translated && translated !== key ? translated : fallback;
    }
}
