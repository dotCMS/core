import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';

import { ButtonModule } from 'primeng/button';
import { MessageModule } from 'primeng/message';
import { SkeletonModule } from 'primeng/skeleton';

import { DotMessageService } from '@dotcms/data-access';
import { LoginService } from '@dotcms/dotcms-js';
import { ComponentStatus } from '@dotcms/dotcms-models';
import { DotMessagePipe } from '@dotcms/ui';

import { DotObservabilityCopyNameComponent } from '../../components/copy-name/copy-name.component';
import { DotObservabilityMetricValueComponent } from '../../components/metric-value/metric-value.component';
import { DotObservabilityNodeLineComponent } from '../../components/node-line/node-line.component';
import { DotObservabilityStatusTagComponent } from '../../components/status-tag/status-tag.component';
import { DotObservabilityTimeComponent } from '../../components/time/time.component';
import { DotObservabilityProfileDialogComponent } from '../../dialogs/profile-dialog/profile-dialog.component';
import { auditNeedsAttention, checkLabel, needsAttention } from '../../models/observability.models';
import { ObservabilityStore } from '../../store/observability.store';
import { changeLabel } from '../../utils/logging-text';
import { userNumberFormat } from '../../utils/user-number-format';

/**
 * The Overview: one card per area. The health card states the node's overall status in words,
 * how many checks need attention, and lists only those checks with their message. The key
 * figures card shows the headline figures, each with its unit and period. The logging card
 * counts the changes in effect, names their areas, and turns a profile on. The audit card sums up
 * the audit stream in one line and draws attention to dropped or failed events.
 */
@Component({
    selector: 'dot-observability-overview',
    imports: [
        MessageModule,
        ButtonModule,
        SkeletonModule,
        DotMessagePipe,
        DotObservabilityCopyNameComponent,
        DotObservabilityMetricValueComponent,
        DotObservabilityNodeLineComponent,
        DotObservabilityProfileDialogComponent,
        DotObservabilityStatusTagComponent,
        DotObservabilityTimeComponent
    ],
    changeDetection: ChangeDetectionStrategy.OnPush,
    templateUrl: './overview.component.html'
})
export class DotObservabilityOverviewComponent {
    protected readonly store = inject(ObservabilityStore);
    protected readonly status = ComponentStatus;
    readonly #messages = inject(DotMessageService);

    protected readonly isError = computed(
        () => !this.store.health() && this.store.healthStatus() === ComponentStatus.ERROR
    );

    readonly #login = inject(LoginService);

    protected readonly isAuditError = computed(
        () => !this.store.audit() && this.store.auditStatus() === ComponentStatus.ERROR
    );

    protected readonly auditAttention = computed(() => {
        const audit = this.store.audit();

        return !!audit && auditNeedsAttention(audit);
    });

    /**
     * The audit card's one line: the counts when there are all three, otherwise why there are
     * none. A missing count or an availability this screen does not know reads as not reported.
     */
    protected readonly auditSummary = computed(() => {
        const audit = this.store.audit();
        if (!audit) {
            return '';
        }

        const { written, dropped, failed } = audit;
        switch (audit.availability) {
            case 'NOT_IN_THIS_VERSION':
                return this.#messages.get('observability.audit.not-in-this-version');
            case 'SWITCHED_OFF':
                return this.#messages.get('observability.audit.switched-off');
            case 'AVAILABLE':
                if (written !== null && dropped !== null && failed !== null) {
                    // Read each time: the signed-in language is set after the card opens.
                    const numbers = userNumberFormat(this.#login.currentUserLanguageId);

                    return this.#messages.get(
                        'observability.overview.audit.counts',
                        numbers.format(written),
                        numbers.format(dropped),
                        numbers.format(failed)
                    );
                }

                return this.#messages.get('observability.audit.not-reported');
            default:
                return this.#messages.get('observability.audit.not-reported');
        }
    });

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

    protected readonly profileDialogOpen = signal(false);

    protected readonly loggingAreas = computed(() =>
        this.store.loggingActive().map((change) => ({
            id: change.changeId,
            label: changeLabel(this.#messages, change)
        }))
    );
}
