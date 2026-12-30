import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';

import { SelectModule } from 'primeng/select';

import { DotMessageService } from '@dotcms/data-access';
import { DotMessagePipe } from '@dotcms/ui';

import { ObservabilityStore } from '../../store/observability.store';

/**
 * Chooses whose health and metrics the Health and Metrics sections show: this node by default,
 * or any other running node. Shown only on a cluster, or while another node is chosen, so a
 * chosen node that has left the running list stays visible instead of disappearing.
 */
@Component({
    selector: 'dot-observability-node-picker',
    imports: [FormsModule, SelectModule, DotMessagePipe],
    changeDetection: ChangeDetectionStrategy.OnPush,
    template: `
        @if (visible()) {
            <div class="flex items-center gap-2" data-testid="node-picker">
                <label for="observability-node-picker" class="text-sm">
                    {{ 'observability.node-picker.label' | dm }}
                </label>
                <p-select
                    inputId="observability-node-picker"
                    size="small"
                    optionLabel="label"
                    optionValue="value"
                    [options]="options()"
                    [ngModel]="value()"
                    (onChange)="choose($event.value)"
                    data-testid="node-picker-select" />
            </div>
        }
    `
})
export class DotObservabilityNodePickerComponent {
    protected readonly store = inject(ObservabilityStore);
    readonly #messages = inject(DotMessageService);

    /** This node's server id, from the list; null until the list arrives. */
    readonly #self = computed(() => this.store.nodes().find((node) => node.self)?.serverId ?? null);

    protected readonly options = computed(() => {
        const options = this.store.nodes().map((node) => ({
            value: node.serverId,
            label: node.self
                ? this.#messages.get('observability.node-picker.this-node', node.name)
                : node.name
        }));
        const chosen = this.store.selectedNode();
        if (chosen !== null && !options.some((option) => option.value === chosen)) {
            options.push({ value: chosen, label: chosen });
        }

        return options;
    });

    protected readonly visible = computed(
        () => this.store.nodes().length > 1 || this.store.selectedNode() !== null
    );

    protected readonly value = computed(() => this.store.selectedNode() ?? this.#self());

    /** Chooses a node; this node is no choice at all. */
    protected choose(serverId: string): void {
        this.store.selectNode(serverId === this.#self() ? null : serverId);
    }
}
