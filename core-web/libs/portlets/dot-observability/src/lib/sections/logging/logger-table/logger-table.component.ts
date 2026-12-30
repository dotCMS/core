import { Subject } from 'rxjs';

import {
    afterRenderEffect,
    ChangeDetectionStrategy,
    Component,
    computed,
    DOCUMENT,
    effect,
    ElementRef,
    inject,
    signal,
    untracked,
    viewChild,
    viewChildren
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';

import { ButtonModule } from 'primeng/button';
import { InputTextModule } from 'primeng/inputtext';
import { MessageModule } from 'primeng/message';
import { SkeletonModule } from 'primeng/skeleton';

import { debounceTime } from 'rxjs/operators';

import { DotMessageService } from '@dotcms/data-access';
import { ComponentStatus } from '@dotcms/dotcms-models';
import { DotMessagePipe } from '@dotcms/ui';

import { DotObservabilityCopyNameComponent } from '../../../components/copy-name/copy-name.component';
import { DotObservabilityLevelDialogComponent } from '../../../dialogs/level-dialog/level-dialog.component';
import { OBSERVABILITY_PAGE_SIZE } from '../../../services/dot-observability.service';
import { ObservabilityStore } from '../../../store/observability.store';
import {
    isLoggerName,
    loggerLabel,
    loggerName,
    loggerNames,
    profileLabel
} from '../../../utils/logging-text';

/** How long typing must pause before the search runs. */
export const LOGGER_SEARCH_DEBOUNCE_MS = 300;

/** The longest logger search text the server accepts; it answers a longer one with an error. */
export const LOGGER_SEARCH_MAX_LENGTH = 300;

/**
 * The logger search: each logger with its level, where the level comes from, a note when a
 * profile holds it, and an action that opens the level dialog, disabled with the reason for a
 * protected logger. A typed name with no logger yet can be set too (FR-028). Above the table, the
 * notice for the last level change states it, its node confirmations and how long it lasts, with
 * Undo; it has no timer and stays until the next change or a dismissal (FR-031).
 */
@Component({
    selector: 'dot-observability-logger-table',
    imports: [
        MessageModule,
        ButtonModule,
        InputTextModule,
        SkeletonModule,
        DotMessagePipe,
        DotObservabilityCopyNameComponent,
        DotObservabilityLevelDialogComponent
    ],
    changeDetection: ChangeDetectionStrategy.OnPush,
    templateUrl: './logger-table.component.html'
})
export class DotObservabilityLoggerTableComponent {
    protected readonly store = inject(ObservabilityStore);
    readonly #messages = inject(DotMessageService);
    readonly #document = inject(DOCUMENT);
    readonly #search = new Subject<string>();

    /** The text in the search box, ahead of the debounced search. */
    protected readonly typed = signal(this.store.loggersFilter());
    protected readonly searchMaxLength = LOGGER_SEARCH_MAX_LENGTH;
    protected readonly dialogOpen = signal(false);
    protected readonly dialogName = signal('');
    protected readonly dialogLevel = signal<string | null>(null);
    private readonly noticeEl = viewChild<ElementRef<HTMLElement>>('noticeEl');
    private readonly previousButton = viewChild('previousButton', { read: ElementRef });
    private readonly nextButton = viewChild('nextButton', { read: ElementRef });
    private readonly titleEl = viewChild<ElementRef<HTMLElement>>('titleEl');
    private readonly staleRetry = viewChild('staleRetry', { read: ElementRef });
    private readonly searchInput = viewChild<ElementRef<HTMLElement>>('searchInput');
    private readonly setTypedButton = viewChild('setTypedButton', { read: ElementRef });
    private readonly setLevelButtons = viewChildren('setLevelButton', { read: ElementRef });
    /** The logger whose level control takes focus back once the rows are there. */
    readonly #returnFocusTo = signal<string | null>(null);
    /** The answer count when Try again was pressed, until the read it started is answered. */
    #retryFrom: number | null = null;
    /** The change whose Undo was pressed here, so focus can move to the notice once it is done. */
    #undoing: string | null = null;

    constructor() {
        this.#search
            .pipe(debounceTime(LOGGER_SEARCH_DEBOUNCE_MS), takeUntilDestroyed())
            .subscribe((filter) => this.store.searchLoggers({ filter, page: 1 }));

        // The Undo button goes away once the undo is done; focus moves to the notice that says so.
        effect(() => {
            const notice = this.notice();
            if (notice?.undone && notice.changeId === this.#undoing) {
                this.#undoing = null;
                // Only when focus is still on the notice or dropped to the page, never from where
                // the person has moved on to, as after a refused Undo the change may end much later.
                const element = this.noticeEl()?.nativeElement;
                const active = this.#document.activeElement;
                if (element && (active === this.#document.body || element.contains(active))) {
                    element.focus();
                }
            }
        });

        // Try again goes away with its error or note once the rows arrive; focus moves to the
        // section title, unless the person has moved on meanwhile.
        // Only the answer to the press counts: a failed retry ends it, so a later reload does not.
        effect(() => {
            const answers = this.store.loggersAnswers();
            if (this.#retryFrom === null || answers <= this.#retryFrom) {
                return;
            }

            this.#retryFrom = null;
            if (untracked(this.store.loggersStatus) !== ComponentStatus.LOADED) {
                return;
            }

            const active = this.#document.activeElement;
            const button = this.staleRetry()?.nativeElement;
            if (active === this.#document.body || (button && active === button)) {
                this.titleEl()?.nativeElement.focus();
            }
        });

        // A search that ran while the level dialog was open replaced the button that opened it.
        // Focus goes to the same logger's control in the new rows, or to the search box when the
        // logger is not listed any more, unless the person has moved on while the rows loaded.
        afterRenderEffect(() => {
            const name = this.#returnFocusTo();
            if (name === null || this.isLoading()) {
                return;
            }

            untracked(() => {
                this.#returnFocusTo.set(null);
                const active = this.#document.activeElement;
                if (active === this.#document.body || active?.closest('[role="dialog"]')) {
                    this.#levelControl(name)?.focus();
                }
            });
        });

        // Read again on every opening: levels may have changed since an earlier visit's rows.
        this.store.searchLoggers({
            filter: this.store.loggersFilter(),
            page: this.store.loggersPage()
        });
    }

    protected readonly isLoading = computed(() => {
        const status = this.store.loggersStatus();

        return status === ComponentStatus.LOADING || status === ComponentStatus.INIT;
    });

    protected readonly isError = computed(
        () => this.store.loggersStatus() === ComponentStatus.ERROR
    );

    protected readonly rows = computed(() =>
        this.store.loggers().map((logger) => ({
            logger,
            label: loggerLabel(this.#messages, logger.name),
            setLevelLabel: this.#messages.get(
                'observability.logging.loggers.set-level.label',
                loggerName(this.#messages, logger.name)
            ),
            inheritedFrom:
                logger.source === 'INHERITED' && logger.inheritedFrom
                    ? loggerName(this.#messages, logger.inheritedFrom)
                    : null,
            heldBy:
                logger.source === 'PROFILE' && logger.profileId
                    ? profileLabel(this.#messages, logger.profileId)
                    : null
        }))
    );

    /** The typed name, when it is a logger name the list does not show, so it can be set anyway. */
    protected readonly typedName = computed(() => {
        const name = this.typed().trim();
        const listed = this.store.loggers().some((logger) => logger.name === name);

        return !this.isLoading() && isLoggerName(name) && !listed ? name : null;
    });

    /** The pages that hold loggers for the current total. */
    protected readonly pageCount = computed(() =>
        Math.max(1, Math.ceil(this.store.loggersTotal() / OBSERVABILITY_PAGE_SIZE))
    );

    /**
     * The last page the pager offers. A page past the last one with loggers can come back empty
     * when the total shrinks between reads; the pager stays so the person can go back.
     */
    protected readonly lastPage = computed(() =>
        Math.max(this.pageCount(), this.store.loggersPage())
    );

    /** The page Previous reads: the one before, or the last page with loggers from past it. */
    protected readonly previousPage = computed(() =>
        Math.min(this.store.loggersPage() - 1, this.pageCount())
    );

    /** What the notice says about the last level change or its Undo, with its confirmations. */
    protected readonly notice = computed(() => {
        const change = this.store.levelNotice();
        if (!change) {
            return null;
        }

        const names = loggerNames(this.#messages, change.names);
        const undone = change.state !== 'ACTIVE';
        let text: string;
        if (undone) {
            text = this.#messages.get('observability.logging.level-notice.undone', names);
        } else if (change.endsAt === null) {
            text = this.#messages.get(
                'observability.logging.level-notice.untimed',
                names,
                change.level
            );
        } else {
            const minutes = Math.round(
                (Date.parse(change.endsAt) - Date.parse(change.createdAt)) / 60_000
            );
            text =
                minutes === 1
                    ? this.#messages.get(
                          'observability.logging.level-notice.timed.minute',
                          names,
                          change.level
                      )
                    : this.#messages.get(
                          'observability.logging.level-notice.timed',
                          names,
                          change.level,
                          `${minutes}`
                      );
        }

        const confirmation = change.confirmation;
        let confirmed = '';
        let unconfirmed = '';
        let restarted = '';
        if (confirmation) {
            if (confirmation.requested === 0) {
                confirmed = this.#messages.get('observability.logging.result.none');
            } else if (confirmation.confirmed < confirmation.requested) {
                confirmed = this.#messages.get(
                    'observability.logging.result.partial',
                    `${confirmation.confirmed}`,
                    `${confirmation.requested}`
                );
            } else if (confirmation.requested === 1) {
                confirmed = this.#messages.get('observability.logging.result.single');
            } else {
                confirmed = this.#messages.get(
                    'observability.logging.result.all',
                    `${confirmation.requested}`
                );
            }
            unconfirmed = confirmation.nodes
                .filter((node) => node.state === 'NOT_CONFIRMED' || node.state === 'FAILED')
                .map((node) => node.name)
                .join(', ');
            restarted = confirmation.nodes
                .filter((node) => node.state === 'RESTARTED')
                .map((node) => node.name)
                .join(', ');
        }

        return {
            changeId: change.changeId,
            text,
            undone,
            messages: undone ? [] : this.store.levelNoticeMessages(),
            confirmed,
            unconfirmed,
            restarted,
            canRecheck: !!confirmation && !confirmation.complete
        };
    });

    protected onSearch(text: string): void {
        this.typed.set(text);
        this.#search.next(text.trim());
    }

    protected retry(): void {
        this.#retryFrom = this.store.loggersAnswers();
        this.goToPage(this.store.loggersPage());
    }

    protected goToPage(page: number): void {
        // The button pressed is disabled on the first or last page; focus moves to the other one.
        const active = this.#document.activeElement;
        const previous: HTMLElement | undefined = this.previousButton()?.nativeElement;
        const next: HTMLElement | undefined = this.nextButton()?.nativeElement;
        if (page >= this.lastPage() && active === next) {
            previous?.focus();
        } else if (page <= 1 && active === previous) {
            next?.focus();
        }

        this.store.searchLoggers({ filter: this.store.loggersFilter(), page });
    }

    protected undo(changeId: string): void {
        this.#undoing = changeId;
        this.store.undoLevel(changeId);
    }

    protected typedLabel(name: string): string {
        return loggerName(this.#messages, name);
    }

    protected returnFocus(name: string): void {
        this.#returnFocusTo.set(name);
    }

    /** The control that sets this logger's level now: in its row, or else for the typed name. */
    #levelControl(name: string): HTMLElement | undefined {
        const index = this.rows().findIndex((row) => row.logger.name === name);
        const control =
            index === -1
                ? this.typedName() === name && this.setTypedButton()
                : this.setLevelButtons()[index];

        return (control || this.searchInput())?.nativeElement;
    }

    protected openDialog(name: string, level: string | null): void {
        this.#returnFocusTo.set(null);
        this.dialogName.set(name);
        this.dialogLevel.set(level);
        this.dialogOpen.set(true);
    }
}
