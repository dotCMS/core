import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';

import { ButtonModule } from 'primeng/button';
import { MessageModule } from 'primeng/message';
import { SkeletonModule } from 'primeng/skeleton';

import { ComponentStatus } from '@dotcms/dotcms-models';
import { DotMessagePipe } from '@dotcms/ui';

import { DotObservabilityMetricValueComponent } from '../../components/metric-value/metric-value.component';
import { DotObservabilityNodeLineComponent } from '../../components/node-line/node-line.component';
import { DotObservabilityNodePickerComponent } from '../../components/node-picker/node-picker.component';
import { nodeName } from '../../store/features/with-nodes';
import { ObservabilityStore } from '../../store/observability.store';

/**
 * The Metrics section: every figure the node answered, in its order, with its unit and period.
 * When collection is switched off it says so and how to switch it on, and still lists the
 * figures that come from health checks. Refresh reads the figures again.
 */
@Component({
    selector: 'dot-observability-metrics',
    imports: [
        MessageModule,
        ButtonModule,
        SkeletonModule,
        DotMessagePipe,
        DotObservabilityMetricValueComponent,
        DotObservabilityNodeLineComponent,
        DotObservabilityNodePickerComponent
    ],
    changeDetection: ChangeDetectionStrategy.OnPush,
    templateUrl: './metrics.component.html'
})
export class DotObservabilityMetricsComponent {
    protected readonly store = inject(ObservabilityStore);

    protected readonly isError = computed(
        () =>
            !this.store.metrics() &&
            !this.store.metricsNodeProblem() &&
            this.store.metricsStatus() === ComponentStatus.ERROR
    );

    /** The chosen node's name, for the message when it does not answer. */
    protected readonly chosenNodeName = computed(() =>
        nodeName(this.store.nodes(), this.store.selectedNode())
    );
}
