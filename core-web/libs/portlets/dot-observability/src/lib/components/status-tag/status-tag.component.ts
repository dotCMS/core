import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';

import { DotMessagePipe } from '@dotcms/ui';

import { ObservabilityCheckStatus } from '../../models/observability.models';

/** Icon and colour per status. Each icon has its own shape so colour is never the only cue. */
const STATUS_LOOK: Record<ObservabilityCheckStatus, { icon: string; tone: string }> = {
    UP: { icon: 'check_circle', tone: 'bg-green-50 text-green-800' },
    DEGRADED: { icon: 'warning', tone: 'bg-yellow-50 text-yellow-900' },
    DOWN: { icon: 'cancel', tone: 'bg-red-50 text-red-800' },
    UNKNOWN: { icon: 'help', tone: 'bg-gray-100 text-gray-800' },
    SWITCHED_OFF: { icon: 'block', tone: 'bg-gray-100 text-gray-700' }
};

/** A check status in words, with an icon. */
@Component({
    selector: 'dot-observability-status-tag',
    imports: [DotMessagePipe],
    changeDetection: ChangeDetectionStrategy.OnPush,
    template: `
        <span
            class="inline-flex items-center gap-1 rounded-sm px-2 py-0.5 text-sm font-medium whitespace-nowrap"
            [class]="look().tone"
            data-testid="status-tag">
            <span
                class="material-symbols-rounded text-base! leading-none!"
                [class]="'status-icon-' + status()"
                aria-hidden="true"
                data-testid="status-tag-icon">
                {{ look().icon }}
            </span>
            {{ 'observability.status.' + status() | dm }}
        </span>
    `
})
export class DotObservabilityStatusTagComponent {
    readonly status = input.required<ObservabilityCheckStatus>();

    protected readonly look = computed(() => STATUS_LOOK[this.status()]);
}
