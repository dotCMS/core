import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';

import { ButtonModule } from 'primeng/button';
import { InputTextModule } from 'primeng/inputtext';
import { MessageModule } from 'primeng/message';
import { SkeletonModule } from 'primeng/skeleton';
import { TagModule } from 'primeng/tag';

import { DotMessageService } from '@dotcms/data-access';
import { LoginService } from '@dotcms/dotcms-js';
import { ComponentStatus } from '@dotcms/dotcms-models';
import { DotMessagePipe } from '@dotcms/ui';

import { DotObservabilityCopyNameComponent } from '../../components/copy-name/copy-name.component';
import { DotObservabilityNodeLineComponent } from '../../components/node-line/node-line.component';
import { DotObservabilityNodePickerComponent } from '../../components/node-picker/node-picker.component';
import { DotObservabilityStatusTagComponent } from '../../components/status-tag/status-tag.component';
import { DotObservabilityTimeComponent } from '../../components/time/time.component';
import {
    checkLabel,
    needsAttention,
    ObservabilityHealthCheck
} from '../../models/observability.models';
import { nodeName } from '../../store/features/with-nodes';
import { ObservabilityStore } from '../../store/observability.store';
import { userLocale } from '../../utils/user-locale';

/**
 * The Health section: every check, switched-off ones included, in the order the server sent
 * (most serious first), with its status, last result, probes and tolerance. Refresh reads the
 * stored results again; Re-run runs every check once.
 */
@Component({
    selector: 'dot-observability-health',
    imports: [
        TagModule,
        MessageModule,
        ButtonModule,
        InputTextModule,
        SkeletonModule,
        DotMessagePipe,
        DotObservabilityCopyNameComponent,
        DotObservabilityNodeLineComponent,
        DotObservabilityNodePickerComponent,
        DotObservabilityStatusTagComponent,
        DotObservabilityTimeComponent
    ],
    changeDetection: ChangeDetectionStrategy.OnPush,
    templateUrl: './health.component.html'
})
export class DotObservabilityHealthComponent {
    protected readonly store = inject(ObservabilityStore);
    readonly #messages = inject(DotMessageService);
    readonly #login = inject(LoginService);

    protected readonly filterText = signal('');
    protected readonly attentionOnly = signal(false);

    protected readonly isError = computed(
        () =>
            !this.store.health() &&
            !this.store.healthNodeProblem() &&
            this.store.healthStatus() === ComponentStatus.ERROR
    );

    /** The chosen node's name, for the message when it does not answer. */
    protected readonly chosenNodeName = computed(() =>
        nodeName(this.store.nodes(), this.store.selectedNode())
    );

    protected readonly rows = computed(() => {
        const filter = this.filterText().trim().toLowerCase();

        return (this.store.health()?.checks ?? [])
            .map((check) => ({
                ...check,
                label: checkLabel((key) => this.#messages.get(key), check.name)
            }))
            .filter(
                (check) =>
                    (!this.attentionOnly() || needsAttention(check)) &&
                    (!filter ||
                        check.name.toLowerCase().includes(filter) ||
                        check.label.toLowerCase().includes(filter))
            );
    });

    /** A duration in milliseconds, formatted in the signed-in user's language ("1,500" in en-US). */
    protected duration(durationMs: number): string {
        return new Intl.NumberFormat(userLocale(this.#login.currentUserLanguageId)).format(
            durationMs
        );
    }

    /** The sentence that says when a failure of this check shows as Down. */
    protected tolerance(check: ObservabilityHealthCheck): string {
        if (check.failuresReportedAsDegraded) {
            return this.#messages.get('observability.health.reported-as-degraded');
        }

        return check.toleranceEnabled
            ? this.#messages.get(
                  'observability.health.tolerance',
                  `${check.toleranceSeconds}`,
                  `${check.maxConsecutiveFailures}`
              )
            : this.#messages.get('observability.health.tolerance.off');
    }
}
