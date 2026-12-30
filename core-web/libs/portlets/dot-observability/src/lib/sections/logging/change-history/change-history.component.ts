import {
    ChangeDetectionStrategy,
    Component,
    computed,
    DOCUMENT,
    effect,
    ElementRef,
    inject,
    untracked,
    viewChild
} from '@angular/core';
import { RouterLink } from '@angular/router';

import { ButtonModule } from 'primeng/button';
import { MessageModule } from 'primeng/message';
import { SkeletonModule } from 'primeng/skeleton';

import { DotMessageService } from '@dotcms/data-access';
import { ComponentStatus } from '@dotcms/dotcms-models';
import { DotMessagePipe } from '@dotcms/ui';

import { DotObservabilityTimeComponent } from '../../../components/time/time.component';
import {
    ObservabilityChangeRecordAction,
    ObservabilityChangeRecordEntry
} from '../../../models/observability.models';
import { OBSERVABILITY_PAGE_SIZE } from '../../../services/dot-observability.service';
import { ObservabilityStore } from '../../../store/observability.store';
import { loggerNames, profileLabel } from '../../../utils/logging-text';
import { logViewerLink } from '../../log-viewer/log-viewer-query-params';

/** Actions that start a change; the Log viewer link starts from the time of one of these. */
const START_ACTIONS: readonly ObservabilityChangeRecordAction[] = ['TURNED_ON', 'LEVEL_SET'];

/** Actions that end a change; the Log viewer link ends at the time of one of these. */
const END_ACTIONS: readonly ObservabilityChangeRecordAction[] = [
    'TURNED_OFF',
    'ENDED_BY_TIME',
    'LEVEL_REVERTED'
];

/** Actions after which the change runs, so the entry says until when. */
const RUNNING_ACTIONS: readonly ObservabilityChangeRecordAction[] = [
    'TURNED_ON',
    'EXTENDED',
    'LEVEL_SET'
];

/**
 * The record of changes of the last 30 days, newest first and paged: the action, who made it
 * ("System" for a profile that ended by itself), what changed, when and until when, with the old
 * and new end times of an extension and a mark on changes made through the logger API (FR-034).
 * Each entry links to the Log viewer on its names, from the start to the end of its change when
 * those entries are on the page (FR-050). It is read when it opens and again after each change
 * made in the portlet, never on a timer.
 */
@Component({
    selector: 'dot-observability-change-history',
    imports: [
        MessageModule,
        ButtonModule,
        RouterLink,
        SkeletonModule,
        DotMessagePipe,
        DotObservabilityTimeComponent
    ],
    changeDetection: ChangeDetectionStrategy.OnPush,
    templateUrl: './change-history.component.html'
})
export class DotObservabilityChangeHistoryComponent {
    protected readonly store = inject(ObservabilityStore);
    readonly #messages = inject(DotMessageService);
    readonly #document = inject(DOCUMENT);
    private readonly titleEl = viewChild<ElementRef<HTMLElement>>('titleEl');
    private readonly staleRetry = viewChild('staleRetry', { read: ElementRef });
    /** The answer count when Try again was pressed, until the read it started is answered. */
    #retryFrom: number | null = null;

    constructor() {
        this.store.loadHistory(1);

        // Try again goes away with its error or note once the entries arrive; focus moves to the
        // section title, unless the person has moved on meanwhile.
        // Only the answer to the press counts: a failed retry ends it, so a later reload does not.
        effect(() => {
            const answers = this.store.historyAnswers();
            if (this.#retryFrom === null || answers <= this.#retryFrom) {
                return;
            }

            this.#retryFrom = null;
            if (untracked(this.store.historyStatus) !== ComponentStatus.LOADED) {
                return;
            }

            const active = this.#document.activeElement;
            const button = this.staleRetry()?.nativeElement;
            if (active === this.#document.body || (button && active === button)) {
                this.titleEl()?.nativeElement.focus();
            }
        });
    }

    protected retry(): void {
        this.#retryFrom = this.store.historyAnswers();
        this.store.loadHistory(this.store.historyRequestedPage());
    }

    protected readonly isLoading = computed(() => {
        const status = this.store.historyStatus();

        return status === ComponentStatus.LOADING || status === ComponentStatus.INIT;
    });

    protected readonly isError = computed(
        () => this.store.historyStatus() === ComponentStatus.ERROR
    );

    protected readonly pageCount = computed(() =>
        Math.max(1, Math.ceil(this.store.historyTotal() / OBSERVABILITY_PAGE_SIZE))
    );

    /**
     * The last page the pager offers. A page after the last one with entries can come back empty
     * when entries leave the 30 days between reads; the pager stays so the person can go back.
     */
    protected readonly lastPage = computed(() =>
        Math.max(this.pageCount(), this.store.historyPage())
    );

    /** The page Previous reads: the one before, or the last page with entries from past it. */
    protected readonly previousPage = computed(() =>
        Math.min(this.store.historyPage() - 1, this.pageCount())
    );

    protected readonly rows = computed(() => {
        const entries = this.store.history();
        const timeOf = (changeId: string, actions: readonly ObservabilityChangeRecordAction[]) =>
            entries.find((entry) => entry.changeId === changeId && actions.includes(entry.action))
                ?.at ?? null;

        return entries.map((entry) => {
            const names = loggerNames(this.#messages, entry.names);
            const area =
                entry.type === 'PROFILE' && entry.profileId
                    ? profileLabel(this.#messages, entry.profileId)
                    : names;

            return {
                entry,
                names,
                area,
                who: this.#who(entry),
                running: RUNNING_ACTIONS.includes(entry.action),
                link: logViewerLink({
                    names: entry.names,
                    from: timeOf(entry.changeId, START_ACTIONS),
                    to: timeOf(entry.changeId, END_ACTIONS)
                })
            };
        });
    });

    #who(entry: ObservabilityChangeRecordEntry): string {
        if (entry.by) {
            return entry.by.name ?? entry.by.userId;
        }

        return this.#messages.get(
            entry.action === 'ENDED_BY_TIME'
                ? 'observability.logging.history.system'
                : 'observability.logging.history.not-recorded'
        );
    }
}
