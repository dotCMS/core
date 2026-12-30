import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { RouterLink } from '@angular/router';

import { ConfirmationService } from 'primeng/api';
import { ButtonModule } from 'primeng/button';

import { DotMessageService } from '@dotcms/data-access';
import { LoginService } from '@dotcms/dotcms-js';
import { ComponentStatus } from '@dotcms/dotcms-models';
import { DotMessagePipe } from '@dotcms/ui';

import { ObservabilityLoggingChange } from '../../models/observability.models';
import { logViewerLink } from '../../sections/log-viewer/log-viewer-query-params';
import { ObservabilityStore } from '../../store/observability.store';
import { changeLabel, injectTickingNow, remainingText } from '../../utils/logging-text';
import { userLocale } from '../../utils/user-locale';
import { DotObservabilityTimeComponent } from '../time/time.component';

const WHEN_FORMAT: Intl.DateTimeFormatOptions = { dateStyle: 'medium', timeStyle: 'short' };

/**
 * The notice above the sections: one row per active logging change with its area, who made it,
 * the time remaining on the server clock (or "Until restart"), a link to the Log viewer on the
 * names the change covers since it began, and a turn-off button. Turning off
 * someone else's change, or one whose creator is not recorded, asks first, through the shell's
 * confirm dialog. The countdown is never in a live region; the shell announces only turning on,
 * turning off and five minutes left.
 */
@Component({
    selector: 'dot-observability-logging-banner',
    imports: [ButtonModule, DotMessagePipe, DotObservabilityTimeComponent, RouterLink],
    changeDetection: ChangeDetectionStrategy.OnPush,
    template: `
        @if (loadFailed()) {
            <p
                class="m-0 border-b border-red-300 bg-red-50 px-4 py-2 text-sm text-red-800"
                role="alert"
                data-testid="logging-banner-load-error">
                {{ 'observability.logging.notice.load-error' | dm }}
            </p>
        }
        @if (store.loggingNoticeErrorKey(); as errorKey) {
            <p
                class="m-0 border-b border-red-300 bg-red-50 px-4 py-2 text-sm text-red-800"
                role="alert"
                data-testid="logging-banner-error">
                {{ errorKey | dm: [store.loggingNoticeErrorChangeId() ?? ''] }}
            </p>
        }
        @if (rows().length) {
            <section
                class="flex flex-col gap-2 border-b border-yellow-300 bg-yellow-50 px-4 py-2"
                role="region"
                [attr.aria-label]="'observability.logging.notice.label' | dm"
                data-testid="logging-banner">
                @if (store.loggingActiveStale()) {
                    <p class="m-0 text-sm text-red-800" data-testid="logging-banner-stale">
                        {{ 'observability.logging.stale' | dm }}
                        <dot-observability-time [value]="store.loggingActiveUpdatedAt()" />
                    </p>
                }
                <ul class="m-0 flex max-h-40 list-none flex-col overflow-y-auto p-0">
                    @for (row of rows(); track row.change.changeId) {
                        <li
                            class="flex flex-wrap items-center gap-3"
                            data-testid="logging-banner-row">
                            <span class="font-semibold wrap-anywhere">{{ row.label }}</span>
                            @if (row.change.createdBy; as createdBy) {
                                <span data-testid="logging-banner-who">
                                    {{
                                        'observability.logging.notice.by'
                                            | dm: [createdBy.name ?? createdBy.userId]
                                    }}
                                </span>
                            }
                            <span data-testid="logging-banner-remaining">{{ row.remaining }}</span>
                            <a
                                pButton
                                class="no-underline!"
                                size="small"
                                [text]="true"
                                [routerLink]="row.link.commands"
                                [queryParams]="row.link.queryParams"
                                [attr.aria-label]="
                                    'observability.logging.view-output.label' | dm: [row.label]
                                "
                                data-testid="logging-banner-view-output">
                                {{ 'observability.logging.view-output' | dm }}
                            </a>
                            <button
                                pButton
                                type="button"
                                size="small"
                                [text]="true"
                                [attr.aria-label]="
                                    'observability.logging.notice.turn-off.label' | dm: [row.label]
                                "
                                [disabled]="store.loggingTurningOff().includes(row.change.changeId)"
                                (click)="turnOff(row.change, row.label)"
                                data-testid="logging-banner-turn-off">
                                {{ 'observability.logging.notice.turn-off' | dm }}
                            </button>
                        </li>
                    }
                </ul>
            </section>
        }
    `
})
export class DotObservabilityLoggingBannerComponent {
    protected readonly store = inject(ObservabilityStore);
    readonly #messages = inject(DotMessageService);
    readonly #confirmation = inject(ConfirmationService);
    readonly #login = inject(LoginService);
    readonly #now = injectTickingNow();

    /** True when the first read of the active changes failed, so there is nothing to show. */
    protected readonly loadFailed = computed(
        () => this.store.loggingActiveStatus() === ComponentStatus.ERROR
    );

    protected readonly rows = computed(() => {
        const serverNow = this.#now() + this.store.loggingClockOffsetMs();

        return this.store.loggingActive().map((change) => ({
            change,
            label: changeLabel(this.#messages, change),
            remaining: remainingText(this.#messages, change.endsAt, serverNow),
            link: logViewerLink({ names: change.names, from: change.createdAt })
        }));
    });

    protected turnOff(change: ObservabilityLoggingChange, label: string): void {
        const createdBy = change.createdBy;
        if (createdBy && createdBy.userId === this.store.currentUserId()) {
            this.store.turnOffChange(change.changeId);

            return;
        }

        const when = new Intl.DateTimeFormat(
            userLocale(this.#login.currentUserLanguageId),
            WHEN_FORMAT
        ).format(new Date(change.createdAt));

        this.#confirmation.confirm({
            header: this.#messages.get('observability.logging.confirm.turn-off.header'),
            // A change with no recorded creator may be someone else's, so it asks too.
            message: createdBy
                ? this.#messages.get(
                      'observability.logging.confirm.turn-off.message',
                      createdBy.name ?? createdBy.userId,
                      label,
                      when
                  )
                : this.#messages.get(
                      'observability.logging.confirm.turn-off.message.unknown',
                      label,
                      when
                  ),
            acceptLabel: this.#messages.get('observability.logging.confirm.turn-off.accept'),
            rejectLabel: this.#messages.get('observability.logging.confirm.cancel'),
            rejectButtonStyleClass: 'p-button-outlined',
            accept: () => this.store.turnOffChange(change.changeId)
        });
    }
}
