import {
    ChangeDetectionStrategy,
    Component,
    computed,
    inject,
    signal,
    viewChild
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ActivatedRoute, Router } from '@angular/router';

import { ButtonModule } from 'primeng/button';
import { MessageModule } from 'primeng/message';
import { SkeletonModule } from 'primeng/skeleton';

import { DotMessageService } from '@dotcms/data-access';
import { LoginService } from '@dotcms/dotcms-js';
import { ComponentStatus } from '@dotcms/dotcms-models';
import { DotMessagePipe } from '@dotcms/ui';

import { DotLogEntryDetailComponent } from './entry-detail/log-entry-detail.component';
import { DotLogEntryTableComponent } from './entry-table/log-entry-table.component';
import { DotLogFilterBarComponent } from './filter-bar/log-filter-bar.component';
import { navigateToLogViewerFilter, parseLogViewerParams } from './log-viewer-query-params';
import { LogViewerStore } from './log-viewer.store';

import { DotObservabilityTimeComponent } from '../../components/time/time.component';
import { LogEntry, LogViewerFilter } from '../../models/log-viewer.models';
import { DotObservabilityLogsService } from '../../services/dot-observability-logs.service';
import { loggerName } from '../../utils/logging-text';
import { userLocale } from '../../utils/user-locale';

/** True when two filters differ only in whether to follow. */
function sameExceptFollow(a: LogViewerFilter | null, b: LogViewerFilter): boolean {
    return a !== null && JSON.stringify({ ...a, follow: b.follow }) === JSON.stringify(b);
}

/**
 * The Log viewer section: this node's held log entries, filtered by what the address holds,
 * newest at the bottom, following new entries until paused. It always states how many entries
 * are held and since when, and explains entries that are not there: skipped while following,
 * gone from the buffer, not held, or not written at the level asked for.
 */
@Component({
    selector: 'dot-observability-log-viewer',
    imports: [
        ButtonModule,
        MessageModule,
        SkeletonModule,
        DotMessagePipe,
        DotObservabilityTimeComponent,
        DotLogEntryDetailComponent,
        DotLogEntryTableComponent,
        DotLogFilterBarComponent
    ],
    providers: [LogViewerStore],
    changeDetection: ChangeDetectionStrategy.OnPush,
    templateUrl: './log-viewer.component.html',
    host: { class: 'flex h-full min-h-0 flex-col gap-3 p-4' }
})
export class DotObservabilityLogViewerComponent {
    protected readonly store = inject(LogViewerStore);
    readonly #router = inject(Router);
    readonly #route = inject(ActivatedRoute);
    readonly #logs = inject(DotObservabilityLogsService);
    readonly #login = inject(LoginService);
    readonly #messages = inject(DotMessageService);
    protected readonly table = viewChild(DotLogEntryTableComponent);

    protected readonly filter = signal<LogViewerFilter | null>(null);
    protected readonly selected = signal<LogEntry | null>(null);

    protected readonly downloadUrl = computed(() => {
        const filter = this.filter();

        return filter
            ? this.#logs.downloadUrl(filter, Intl.DateTimeFormat().resolvedOptions().timeZone)
            : null;
    });

    /** The notes on levels, with the root logger in words. */
    protected readonly levelNotes = computed(() =>
        this.store.levelNotes().map((note) => ({
            ...note,
            label: loggerName(this.#messages, note.name)
        }))
    );

    protected readonly isLoading = computed(() => this.store.status() === ComponentStatus.LOADING);
    protected readonly isError = computed(() => this.store.status() === ComponentStatus.ERROR);
    /** The names of the nodes that did not answer, in the all-nodes view. */
    protected readonly unansweredNames = computed(() =>
        this.store
            .unansweredNodes()
            .map((node) => node.name)
            .join(', ')
    );

    constructor() {
        this.#route.queryParams.pipe(takeUntilDestroyed()).subscribe((params) => {
            const filter = parseLogViewerParams(params);
            const previous = this.filter();
            this.filter.set(filter);
            if (!sameExceptFollow(previous, filter)) {
                this.selected.set(null);
                this.store.setFilter(filter);
            } else if (filter.follow !== this.store.following()) {
                // Only following changed, as when going back or forward or editing the address.
                if (filter.follow) {
                    this.store.resume();
                } else {
                    this.store.pause();
                }
            }
        });
    }

    protected number(value: number): string {
        return value.toLocaleString(userLocale(this.#login.currentUserLanguageId));
    }

    protected iso(timestamp: number | null): string | null {
        return timestamp === null ? null : new Date(timestamp).toISOString();
    }

    protected changeFilter(filter: LogViewerFilter): void {
        navigateToLogViewerFilter(this.#router, this.#route, filter);
    }

    protected toggleFollow(): void {
        const filter = this.filter();
        if (!filter) {
            return;
        }
        const follow = !this.store.following();
        if (follow) {
            this.store.resume();
        } else {
            this.store.pause();
        }
        this.changeFilter({ ...filter, follow });
    }

    protected closeDetail(): void {
        const entry = this.selected();
        this.selected.set(null);
        if (entry) {
            this.table()?.focusEntry(entry.seq, entry.serverId);
        }
    }
}
