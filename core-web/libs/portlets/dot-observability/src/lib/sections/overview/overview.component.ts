import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';

import { ButtonModule } from 'primeng/button';
import { SkeletonModule } from 'primeng/skeleton';

import { DotMessageService } from '@dotcms/data-access';
import { ComponentStatus } from '@dotcms/dotcms-models';
import { DotMessagePipe } from '@dotcms/ui';

import { DotObservabilityCopyNameComponent } from '../../components/copy-name/copy-name.component';
import { DotObservabilityNodeLineComponent } from '../../components/node-line/node-line.component';
import { DotObservabilityStatusTagComponent } from '../../components/status-tag/status-tag.component';
import { DotObservabilityProfileDialogComponent } from '../../dialogs/profile-dialog/profile-dialog.component';
import { checkLabel, needsAttention } from '../../models/observability.models';
import { ObservabilityStore } from '../../store/observability.store';
import { changeLabel } from '../../utils/logging-text';

/**
 * The Overview: one card per area. The health card states the node's overall status in words,
 * how many checks need attention, and lists only those checks with their message. The logging
 * card counts the changes in effect, names their areas, and turns a profile on.
 */
@Component({
    selector: 'dot-observability-overview',
    imports: [
        ButtonModule,
        SkeletonModule,
        DotMessagePipe,
        DotObservabilityCopyNameComponent,
        DotObservabilityNodeLineComponent,
        DotObservabilityProfileDialogComponent,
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

    protected readonly attention = computed(() =>
        (this.store.health()?.checks ?? []).filter(needsAttention).map((check) => ({
            ...check,
            label: checkLabel((key) => this.#messages.get(key), check.name)
        }))
    );

    protected readonly profileDialogOpen = signal(false);

    protected readonly loggingAreas = computed(() =>
        this.store.loggingActive().map((change) => ({
            id: change.changeId,
            label: changeLabel(this.#messages, change)
        }))
    );
}
