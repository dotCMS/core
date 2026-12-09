import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';

import { ButtonModule } from 'primeng/button';
import { InputTextModule } from 'primeng/inputtext';
import { SkeletonModule } from 'primeng/skeleton';

import { DotFormatDateService, DotMessageService } from '@dotcms/data-access';
import { ComponentStatus } from '@dotcms/dotcms-models';
import { DotMessagePipe } from '@dotcms/ui';

import { DotObservabilityCopyNameComponent } from '../../components/copy-name/copy-name.component';
import { DotObservabilityNodeLineComponent } from '../../components/node-line/node-line.component';
import { DotObservabilityStatusTagComponent } from '../../components/status-tag/status-tag.component';
import { DotObservabilityTimeComponent } from '../../components/time/time.component';
import {
    checkLabel,
    needsAttention,
    ObservabilityHealthCheck
} from '../../models/observability.models';
import { ObservabilityStore } from '../../store/observability.store';

/**
 * The Health section: every check, switched-off ones included, in the order the server sent
 * (most serious first), with its status, last result, probes and tolerance. Refresh reads the
 * stored results again; Re-run runs every check once.
 */
@Component({
    selector: 'dot-observability-health',
    imports: [
        ButtonModule,
        InputTextModule,
        SkeletonModule,
        DotMessagePipe,
        DotObservabilityCopyNameComponent,
        DotObservabilityNodeLineComponent,
        DotObservabilityStatusTagComponent,
        DotObservabilityTimeComponent
    ],
    changeDetection: ChangeDetectionStrategy.OnPush,
    templateUrl: './health.component.html'
})
export class DotObservabilityHealthComponent {
    protected readonly store = inject(ObservabilityStore);
    readonly #messages = inject(DotMessageService);
    readonly #formatDate = inject(DotFormatDateService);

    protected readonly filterText = signal('');
    protected readonly attentionOnly = signal(false);

    protected readonly isError = computed(
        () => !this.store.health() && this.store.healthStatus() === ComponentStatus.ERROR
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

    /** A duration in milliseconds, formatted for the admin UI locale ("1,500" in en-US). */
    protected duration(durationMs: number): string {
        return new Intl.NumberFormat(this.#formatDate.localeOptions?.locale?.code).format(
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
