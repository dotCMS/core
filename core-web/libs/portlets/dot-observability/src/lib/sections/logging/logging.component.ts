import { ChangeDetectionStrategy, Component, inject } from '@angular/core';

import { ButtonModule } from 'primeng/button';

import { DotMessagePipe } from '@dotcms/ui';

import { DotObservabilityChangeHistoryComponent } from './change-history/change-history.component';
import { DotObservabilityLoggerTableComponent } from './logger-table/logger-table.component';
import { DotObservabilityProfileListComponent } from './profile-list/profile-list.component';

import { DotObservabilityTimeComponent } from '../../components/time/time.component';
import { ObservabilityStore } from '../../store/observability.store';

/**
 * The Logging section: the log profiles, the logger levels and the record of changes. The active
 * changes show in the notice above the sections.
 */
@Component({
    selector: 'dot-observability-logging',
    imports: [
        ButtonModule,
        DotMessagePipe,
        DotObservabilityChangeHistoryComponent,
        DotObservabilityLoggerTableComponent,
        DotObservabilityProfileListComponent,
        DotObservabilityTimeComponent
    ],
    changeDetection: ChangeDetectionStrategy.OnPush,
    template: `
        <div class="flex flex-col gap-4 p-4">
            <div class="flex justify-end">
                <button
                    pButton
                    type="button"
                    [outlined]="true"
                    (click)="store.refresh()"
                    data-testid="logging-refresh-button">
                    {{ 'observability.refresh' | dm }}
                </button>
            </div>
            @if (store.loggingActiveStale() && !store.loggingActive().length) {
                <p class="m-0 text-sm text-red-800" data-testid="logging-stale">
                    {{ 'observability.logging.stale' | dm }}
                    <dot-observability-time [value]="store.loggingActiveUpdatedAt()" />
                </p>
            }
            <dot-observability-profile-list />
            <dot-observability-logger-table />
            <dot-observability-change-history />
        </div>
    `
})
export class DotObservabilityLoggingComponent {
    protected readonly store = inject(ObservabilityStore);
}
