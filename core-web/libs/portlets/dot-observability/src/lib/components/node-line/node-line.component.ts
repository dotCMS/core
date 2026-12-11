import { ChangeDetectionStrategy, Component, input } from '@angular/core';

import { DotMessagePipe } from '@dotcms/ui';

import { ObservabilityNode } from '../../models/observability.models';
import { DotObservabilityTimeComponent } from '../time/time.component';

/**
 * Names the node that answered and says when the data was updated, or, after a failed refresh,
 * that the data on screen is out of date and how old it is.
 */
@Component({
    selector: 'dot-observability-node-line',
    imports: [DotMessagePipe, DotObservabilityTimeComponent],
    changeDetection: ChangeDetectionStrategy.OnPush,
    template: `
        <p class="m-0 flex flex-wrap items-center gap-x-3 text-sm text-gray-700">
            <span data-testid="node-line-node">
                {{ 'observability.node-line.node' | dm: [node().name] }}
            </span>
            @if (stale()) {
                <span class="text-red-800" data-testid="node-line-stale">
                    {{ 'observability.node-line.stale' | dm }}
                    <dot-observability-time [value]="updatedAt()" />
                </span>
            } @else {
                <span data-testid="node-line-updated">
                    {{ 'observability.node-line.updated' | dm }}
                    <dot-observability-time [value]="updatedAt()" />
                </span>
            }
        </p>
    `
})
export class DotObservabilityNodeLineComponent {
    readonly node = input.required<ObservabilityNode>();
    readonly updatedAt = input<string | null>(null);
    readonly stale = input(false);
}
