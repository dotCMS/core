import {
    afterNextRender,
    ChangeDetectionStrategy,
    ChangeDetectorRef,
    Component,
    computed,
    DestroyRef,
    effect,
    ElementRef,
    inject,
    Injector,
    input,
    output,
    signal,
    untracked,
    viewChild
} from '@angular/core';

import { ButtonModule } from 'primeng/button';

import { DotMessagePipe } from '@dotcms/ui';

import { LogEntry, logEntryContinues, logEntryKey } from '../../../models/log-viewer.models';
import { formatLogTime, isoTime } from '../log-time';

/** Height of one row, in pixels; rows hold one line so the window can be worked out. */
export const LOG_ROW_HEIGHT = 28;

/** Rows rendered above and below the visible ones. */
const OVERSCAN = 10;

/** Viewport height assumed until it has been measured. */
const DEFAULT_VIEWPORT = 600;

const LEVEL_TONES: Record<string, string> = {
    WARN: 'text-yellow-800',
    ERROR: 'text-red-700',
    FATAL: 'text-red-700'
};

const LEVEL_ICONS: Record<string, string> = {
    TRACE: 'pi pi-search',
    DEBUG: 'pi pi-cog',
    INFO: 'pi pi-info-circle',
    WARN: 'pi pi-exclamation-triangle',
    ERROR: 'pi pi-times-circle',
    FATAL: 'pi pi-ban'
};

/**
 * The entries as a grid of one-line rows, of which only the visible window is rendered, so
 * tens of thousands of entries stay fast. Text is shown as written, never as markup; a message
 * over several lines shows its first line and is marked as continuing. One row is in the tab
 * order: the active entry's, or the first rendered row when the active one is scrolled out of the
 * window. The active entry is kept by sequence number, so it stays the same entry when newer
 * entries push older ones out. The arrow keys, Home and End move between rows and Enter opens the
 * entry. While the view is at the bottom, new entries keep it there.
 */
@Component({
    selector: 'dot-log-entry-table',
    imports: [ButtonModule, DotMessagePipe],
    changeDetection: ChangeDetectionStrategy.OnPush,
    templateUrl: './log-entry-table.component.html',
    host: { class: 'flex min-h-0 flex-1 flex-col' }
})
export class DotLogEntryTableComponent {
    readonly entries = input.required<LogEntry[]>();
    readonly hasOlder = input(false);
    /** Whether to show the node column, in the all-nodes view. */
    readonly showNode = input(false);
    readonly openEntry = output<LogEntry>();
    readonly loadOlder = output<void>();

    protected readonly rowHeight = LOG_ROW_HEIGHT;
    protected readonly format = formatLogTime;
    protected readonly iso = isoTime;
    protected readonly continues = logEntryContinues;
    protected readonly key = logEntryKey;

    readonly #cdr = inject(ChangeDetectorRef);
    readonly #injector = inject(Injector);
    readonly #destroyRef = inject(DestroyRef);
    readonly #host = inject<ElementRef<HTMLElement>>(ElementRef);
    protected readonly viewport = viewChild.required<ElementRef<HTMLElement>>('viewport');
    readonly #scrollTop = signal(0);
    readonly #viewportHeight = signal(DEFAULT_VIEWPORT);
    /** Key of the active entry ({@link logEntryKey}); null for the first entry. */
    readonly #activeKey = signal<string | null>(null);
    #atBottom = true;
    #previous: LogEntry[] = [];

    protected readonly first = computed(() =>
        Math.max(0, Math.floor(this.#scrollTop() / LOG_ROW_HEIGHT) - OVERSCAN)
    );

    protected readonly visible = computed(() => {
        const count = Math.ceil(this.#viewportHeight() / LOG_ROW_HEIGHT) + 2 * OVERSCAN;

        return this.entries()
            .slice(this.first(), this.first() + count)
            .map((entry, offset) => ({ entry, index: this.first() + offset }));
    });

    /** Index of the active entry: 0 when there is none yet, -1 when it has left the list. */
    readonly #activeIndex = computed(() => {
        const key = this.#activeKey();

        return key === null ? 0 : this.entries().findIndex((entry) => logEntryKey(entry) === key);
    });

    /** The row in the tab order: the active entry's when it is rendered, else the first rendered. */
    protected readonly tabIndex = computed(() => {
        const active = this.#activeIndex();
        const rows = this.visible();
        if (!rows.length) {
            return -1;
        }

        return rows.some((row) => row.index === active) ? active : rows[0].index;
    });

    constructor() {
        afterNextRender(() => {
            const viewport = this.viewport().nativeElement;
            this.#viewportHeight.set(viewport.clientHeight || DEFAULT_VIEWPORT);
            if (typeof ResizeObserver !== 'undefined') {
                const observer = new ResizeObserver(() =>
                    this.#viewportHeight.set(viewport.clientHeight || DEFAULT_VIEWPORT)
                );
                observer.observe(viewport);
                this.#destroyRef.onDestroy(() => observer.disconnect());
            }
        });

        effect(() => {
            const entries = this.entries();
            untracked(() => this.#keepPosition(entries));
        });
    }

    /** Colour for the levels that report a problem; the icon and the word say the same. */
    protected levelTone(level: string): string {
        return LEVEL_TONES[level] ?? '';
    }

    protected levelIcon(level: string): string {
        return LEVEL_ICONS[level] ?? 'pi pi-circle';
    }

    protected firstLine(message: string): string {
        const end = message.indexOf('\n');

        return end === -1 ? message : message.slice(0, end);
    }

    protected onScroll(viewport: HTMLElement): void {
        this.#scrollTop.set(viewport.scrollTop);
        this.#atBottom =
            viewport.scrollTop + viewport.clientHeight >= viewport.scrollHeight - LOG_ROW_HEIGHT;
    }

    protected onKeydown(event: KeyboardEvent, index: number): void {
        const last = this.entries().length - 1;
        const targets: Record<string, number> = {
            ArrowDown: Math.min(index + 1, last),
            ArrowUp: Math.max(index - 1, 0),
            Home: 0,
            End: last,
            PageDown: Math.min(index + this.#pageRows(), last),
            PageUp: Math.max(index - this.#pageRows(), 0)
        };
        if (event.key === 'Enter') {
            event.preventDefault();
            this.openEntry.emit(this.entries()[index]);
        } else if (event.key in targets) {
            event.preventDefault();
            this.#focusIndex(targets[event.key]);
        }
    }

    protected open(index: number): void {
        this.#activeKey.set(logEntryKey(this.entries()[index]));
        this.openEntry.emit(this.entries()[index]);
    }

    /**
     * Puts focus, and the tab stop, on the row of the entry with this sequence number, of this
     * node in the all-nodes view.
     */
    focusEntry(seq: number, serverId?: string): void {
        const key = logEntryKey({ seq, serverId });
        const index = this.entries().findIndex((entry) => logEntryKey(entry) === key);
        if (index !== -1) {
            this.#focusIndex(index);
        }
    }

    #pageRows(): number {
        return Math.max(1, Math.floor(this.#viewportHeight() / LOG_ROW_HEIGHT) - 1);
    }

    #focusIndex(index: number): void {
        this.#activeKey.set(logEntryKey(this.entries()[index]));
        const viewport = this.viewport().nativeElement;
        const top = index * LOG_ROW_HEIGHT;
        if (
            top < viewport.scrollTop ||
            top + LOG_ROW_HEIGHT > viewport.scrollTop + this.#viewportHeight()
        ) {
            viewport.scrollTop = Math.max(0, top - this.#viewportHeight() / 2);
            this.#scrollTop.set(viewport.scrollTop);
        }
        this.#cdr.detectChanges();
        this.#host.nativeElement.querySelector<HTMLElement>(`[data-row-index="${index}"]`)?.focus();
    }

    /**
     * Keeps the view where it was after the list changes. Rows can come and go anywhere: at the
     * end, in front with an older page, or in between when a node of the all-nodes view answers
     * late. At the bottom the view stays at the bottom; elsewhere the first row in view stays put.
     */
    #keepPosition(entries: LogEntry[]): void {
        const previous = this.#previous;
        this.#previous = entries;
        const moved = this.#atBottom ? 0 : this.#rowsMoved(previous, entries);
        afterNextRender(
            () => {
                const viewport = this.viewport().nativeElement;
                if (this.#atBottom) {
                    viewport.scrollTop = viewport.scrollHeight;
                } else if (moved) {
                    viewport.scrollTop = Math.max(0, viewport.scrollTop + moved * LOG_ROW_HEIGHT);
                }
                this.#scrollTop.set(viewport.scrollTop);
            },
            { injector: this.#injector }
        );
    }

    /**
     * How many rows down the first row in view went, negative for up: of the rows from it on, the
     * first that is still listed says. 0 when none is.
     */
    #rowsMoved(previous: LogEntry[], entries: LogEntry[]): number {
        const top = Math.floor(this.#scrollTop() / LOG_ROW_HEIGHT);
        const indexes = new Map(entries.map((entry, index) => [logEntryKey(entry), index]));
        for (let i = top; i < previous.length; i++) {
            const index = indexes.get(logEntryKey(previous[i]));
            if (index !== undefined) {
                return index - i;
            }
        }

        return 0;
    }
}
