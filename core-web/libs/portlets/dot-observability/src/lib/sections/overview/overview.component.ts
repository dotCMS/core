import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';

import { ButtonModule } from 'primeng/button';
import { SkeletonModule } from 'primeng/skeleton';

import { DotMessageService } from '@dotcms/data-access';
import { ComponentStatus } from '@dotcms/dotcms-models';
import { DotMessagePipe } from '@dotcms/ui';

import { DotObservabilityCopyNameComponent } from '../../components/copy-name/copy-name.component';
import { DotObservabilityMetricValueComponent } from '../../components/metric-value/metric-value.component';
import { DotObservabilityNodeLineComponent } from '../../components/node-line/node-line.component';
import { DotObservabilityStatusTagComponent } from '../../components/status-tag/status-tag.component';
import { checkLabel, needsAttention } from '../../models/observability.models';
import { ObservabilityStore } from '../../store/observability.store';

/**
 * The Overview: one card per area. The health card states the node's overall status in words,
 * how many checks need attention, and lists only those checks with their message. The key
 * figures card shows the headline figures, each with its unit and period.
 */
@Component({
    selector: 'dot-observability-overview',
    imports: [
        ButtonModule,
        SkeletonModule,
        DotMessagePipe,
        DotObservabilityCopyNameComponent,
        DotObservabilityMetricValueComponent,
        DotObservabilityNodeLineComponent,
        DotObservabilityStatusTagComponent
    ],
    changeDetection: ChangeDetectionStrategy.OnPush,
    templateUrl: './overview.component.html'
})
export class DotObservabilityOverviewComponent {
    protected readonly store = inject(ObservabilityStore);
    readonly #messages = inject(DotMessageService);

    protected readonly isError = computed(
        () => !this.store.health() && this.store.healthStatus() === ComponentStatus.ERROR
    );

    protected readonly isMetricsError = computed(
        () => !this.store.metrics() && this.store.metricsStatus() === ComponentStatus.ERROR
    );

    protected readonly headlineMetrics = computed(() =>
        (this.store.metrics()?.metrics ?? []).filter((metric) => metric.headline)
    );

    protected readonly attention = computed(() =>
        (this.store.health()?.checks ?? []).filter(needsAttention).map((check) => ({
            ...check,
            label: checkLabel((key) => this.#messages.get(key), check.name)
        }))
    );
}
