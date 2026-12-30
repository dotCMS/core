import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';

import { ButtonModule } from 'primeng/button';
import { MessageModule } from 'primeng/message';
import { SkeletonModule } from 'primeng/skeleton';

import { DotMessageService } from '@dotcms/data-access';
import { LoginService } from '@dotcms/dotcms-js';
import { ComponentStatus } from '@dotcms/dotcms-models';
import { DotMessagePipe } from '@dotcms/ui';

import { DotObservabilityNodeLineComponent } from '../../components/node-line/node-line.component';
import { DotObservabilityTimeComponent } from '../../components/time/time.component';
import { auditNeedsAttention } from '../../models/observability.models';
import { ObservabilityStore } from '../../store/observability.store';
import { userNumberFormat } from '../../utils/user-number-format';

/**
 * The Audit stream section: how many audit events the node has written, dropped and failed to
 * write since it started, with attention drawn to a non-zero dropped or failed count (FR-037).
 * Says so when the stream is switched off, not part of this release, or did not report; an
 * availability this screen does not know is shown as not reported, and so is a missing count.
 */
@Component({
    selector: 'dot-observability-audit',
    imports: [
        MessageModule,
        ButtonModule,
        SkeletonModule,
        DotMessagePipe,
        DotObservabilityNodeLineComponent,
        DotObservabilityTimeComponent
    ],
    changeDetection: ChangeDetectionStrategy.OnPush,
    templateUrl: './audit.component.html'
})
export class DotObservabilityAuditComponent {
    protected readonly store = inject(ObservabilityStore);
    readonly #messages = inject(DotMessageService);
    readonly #login = inject(LoginService);

    protected readonly isError = computed(
        () => !this.store.audit() && this.store.auditStatus() === ComponentStatus.ERROR
    );

    protected readonly attention = computed(() => {
        const audit = this.store.audit();

        return !!audit && auditNeedsAttention(audit);
    });

    protected readonly isEmpty = computed(() => {
        const audit = this.store.audit();

        return (
            audit?.availability === 'AVAILABLE' &&
            audit.written === 0 &&
            audit.dropped === 0 &&
            audit.failed === 0
        );
    });

    /**
     * A count formatted for the signed-in user's language ("18,342" in en-US), never 0 for a
     * missing one. The language is read each time because it is set after the section opens.
     */
    protected count(value: number | null): string {
        return value === null
            ? this.#messages.get('observability.audit.count-not-reported')
            : userNumberFormat(this.#login.currentUserLanguageId).format(value);
    }
}
