import {
    Component,
    computed,
    DestroyRef,
    ElementRef,
    inject,
    input,
    output,
    signal,
    viewChild
} from '@angular/core';

import { ButtonModule } from 'primeng/button';
import { TooltipModule } from 'primeng/tooltip';

import { DotPageAssetLayoutRow } from '@dotcms/types';
import { DotMessagePipe } from '@dotcms/ui';

import { UVEStore, UVEStoreInstance } from '../../../store/dot-uve.store';
import { LayoutBox, LayoutRowBounds } from '../../../utils/layout-bounds';
import {
    addColumn,
    addRow,
    canAddColumn,
    canMoveColumn,
    containersIn,
    deleteColumn,
    deleteRow,
    GRID_COLUMNS,
    LayoutColumnPosition,
    LayoutTarget,
    maxColumnWidth,
    moveColumn,
    moveRow,
    resizeColumn
} from '../../../utils/layout-operations';
import { DotUveLayoutItemDialogComponent } from '../dot-uve-layout-item-dialog/dot-uve-layout-item-dialog.component';

/** Pixels the pointer moves before a press on a handle counts as a drag. */
const DRAG_THRESHOLD = 4;

/** A place in the layer the controls are drawn in. */
interface Point {
    x: number;
    y: number;
}

/** What a drag shows and does for each place the pointer goes to. */
interface Drag {
    move: (to: Point) => void;
    drop: () => void;
}

/**
 * The layout controls over the page: a handle beside each row, a button to add a row between them,
 * and on the selected row its columns with their handles and edges. The controls are drawn by the
 * editor over the page and only where the page says its rows and columns are.
 */
@Component({
    selector: 'dot-uve-layout-tools',
    imports: [ButtonModule, DotMessagePipe, DotUveLayoutItemDialogComponent, TooltipModule],
    templateUrl: './dot-uve-layout-tools.component.html',
    host: {
        class: 'contents',
        '(document:keydown.escape)': 'giveUp()',
        '(document:pointermove)': 'onPointerMove($event)',
        '(document:pointerup)': 'onPointerUp()',
        '(document:pointercancel)': 'giveUp()'
    }
})
export class DotUveLayoutToolsComponent {
    protected readonly store = inject(UVEStore) as UVEStoreInstance;
    protected readonly GRID = Array.from({ length: GRID_COLUMNS }, (_, index) => index);

    /** Where each row and its columns are on the page; `null` for one the page does not report. */
    readonly $bounds = input<(LayoutRowBounds | null)[]>([], { alias: 'bounds' });

    /** The rows as they would be if the current resize ended now; `null` when it ends. */
    readonly layoutPreview = output<DotPageAssetLayoutRow[] | null>();

    protected readonly $layer = viewChild<ElementRef<HTMLElement>>('layer');

    protected readonly $rows = computed(() => this.store.pageAsset()?.layout?.body?.rows ?? []);
    protected readonly $isSaving = computed(() => this.store.layoutSaveStatus() === 'saving');

    /** The row or column the user works on. */
    protected readonly $selected = signal<LayoutTarget | null>(null);
    /** The row or column whose settings are open. */
    protected readonly $settings = signal<LayoutTarget | null>(null);

    /** The new width of a column being resized, with the line that shows it. */
    protected readonly $resize = signal<{
        row: LayoutBox;
        line: LayoutBox;
        width: number;
    } | null>(null);
    /** Where a row or column being dragged would land. */
    protected readonly $dropLine = signal<LayoutBox | null>(null);

    /** The rows whose place is known, with their columns. */
    protected readonly $placedRows = computed(() =>
        this.$rows().flatMap((row, index) => {
            const bounds = this.$bounds()[index];

            if (!bounds) {
                return [];
            }

            const columns = row.columns.map((column, i) => ({
                index: i,
                box: bounds.columns[i] ?? null,
                width: column.width,
                isEmpty: !column.containers?.length
            }));

            return [
                {
                    index,
                    box: bounds.bounds,
                    columns: columns.filter(({ box }) => box),
                    unplacedColumns: columns.filter(({ box }) => !box)
                }
            ];
        })
    );

    /** The places between rows, and before and after them all, where a row can be added. */
    protected readonly $rowGaps = computed(() => {
        const count = this.$rows().length;

        return Array.from({ length: count + 1 }, (_, index) => ({
            index,
            y: this.#gapAt(index)
        })).filter((gap): gap is { index: number; y: number } => gap.y !== null);
    });

    /** Rows without any container that the page does not report, with where they come in it. */
    protected readonly $emptyRows = computed(() =>
        this.$rows().flatMap((_, index) => {
            const y = this.#gapAt(index);

            return !this.$bounds()[index] &&
                y !== null &&
                !containersIn(this.$rows(), { row: index }).length
                ? [{ index, y }]
                : [];
        })
    );

    #drag: Drag | null = null;
    #dragStart: Point | null = null;
    #isDragging = false;
    /** A click follows the end of a drag on the same handle, and must not select it. */
    #wasDragged = false;

    constructor() {
        inject(DestroyRef).onDestroy(() => (this.#drag = null));
    }

    protected isRowSelected(row: number): boolean {
        return this.$selected()?.row === row;
    }

    protected isColumnSelected(row: number, column: number): boolean {
        return this.isRowSelected(row) && this.$selected()?.column === column;
    }

    protected canAddColumn(row: number): boolean {
        return canAddColumn(this.$rows(), row);
    }

    /**
     * Where the toolbar of a row goes: on its bottom edge, or at the bottom of the page's view while
     * that edge is further down. It leaves the view with the row.
     */
    protected toolbarTop({ y, height }: LayoutBox): string {
        const HALF = 20;

        return `min(${y + height}px, max(100% - ${HALF}px, ${y + HALF}px))`;
    }

    protected select(target: LayoutTarget): void {
        if (this.#wasDragged) {
            this.#wasDragged = false;

            return;
        }

        const selected = this.$selected();
        const isSame = selected?.row === target.row && selected?.column === target.column;

        this.$selected.set(isSame ? null : target);
    }

    protected addRow(index: number): void {
        this.$selected.set({ row: index });
        this.store.layoutChange(addRow(this.$rows(), index));
    }

    protected addColumn(row: number): void {
        this.store.layoutChange(addColumn(this.$rows(), row));
    }

    protected deleteRow(row: number): void {
        this.$selected.set(null);
        this.store.layoutRemove(deleteRow(this.$rows(), row), containersIn(this.$rows(), { row }));
    }

    protected deleteColumn(row: number, column: number): void {
        this.$selected.set(null);
        this.store.layoutRemove(
            deleteColumn(this.$rows(), row, column),
            containersIn(this.$rows(), { row, column })
        );
    }

    /** Drags the right edge of a column along the grid. Saves once, when it is released. */
    protected startResize(event: Event, row: number, column: number): void {
        const bounds = this.$bounds()[row];
        const box = bounds?.columns[column];

        if (!bounds || !box) {
            return;
        }

        const rows = this.$rows();
        const { width: current } = rows[row].columns[column];
        const gridColumn = box.width / current;
        const limit = maxColumnWidth(rows, row, column);
        let width = current;

        this.#start(event, {
            move: ({ x }) => {
                const asked = Math.round((x - box.x) / gridColumn);
                const next = Math.min(Math.max(asked, 1), limit);

                if (next !== width) {
                    this.layoutPreview.emit(resizeColumn(rows, row, column, next));
                }
                width = next;
                this.$resize.set({
                    row: bounds.bounds,
                    line: { ...bounds.bounds, x: box.x + next * gridColumn, width: 0 },
                    width
                });
            },
            drop: () => {
                if (width !== current) {
                    this.store.layoutChange(resizeColumn(rows, row, column, width));
                }
            }
        });
    }

    /** Drags a row to another place among the rows. */
    protected startRowMove(event: Event, row: number): void {
        const rows = this.$rows();
        let target = row;

        this.#start(event, {
            move: ({ y }) => {
                const placed = this.$placedRows();
                const next = placed.find(({ box }) => y < box.y + box.height / 2);
                const gap = next?.index ?? rows.length;
                const lineY = this.#gapAt(gap);

                // The gaps on both sides of the row itself leave it where it is
                target = gap > row ? gap - 1 : gap;
                this.$dropLine.set(
                    target === row || lineY === null
                        ? null
                        : { ...placed[0].box, y: lineY, height: 0 }
                );
            },
            drop: () => {
                if (target !== row) {
                    this.$selected.set({ row: target });
                    this.store.layoutChange(moveRow(rows, row, target));
                }
            }
        });
    }

    /** Drags a column to another place in its row, or to another row with room for it. */
    protected startColumnMove(event: Event, from: LayoutColumnPosition): void {
        const rows = this.$rows();
        let target: LayoutColumnPosition | null = null;

        this.#start(event, {
            move: ({ x, y }) => {
                const over = this.$placedRows().find(
                    ({ box }) => y >= box.y && y <= box.y + box.height
                );

                target = null;
                this.$dropLine.set(null);

                if (!over || !canMoveColumn(rows, from, over.index)) {
                    return;
                }

                const next = over.columns.find(({ box }) => box && x < box.x + box.width / 2);
                const last = over.columns.at(-1);
                const gap = next?.index ?? rows[over.index].columns.length;
                const isSameRow = over.index === from.row;
                const column = isSameRow && gap > from.column ? gap - 1 : gap;

                if (isSameRow && column === from.column) {
                    return;
                }

                target = { row: over.index, column };
                this.$dropLine.set({
                    x: next?.box?.x ?? (last?.box ? last.box.x + last.box.width : over.box.x),
                    y: over.box.y,
                    width: 0,
                    height: over.box.height
                });
            },
            drop: () => {
                if (target) {
                    this.$selected.set(null);
                    this.store.layoutChange(moveColumn(rows, from, target));
                }
            }
        });
    }

    protected onPointerMove(event: PointerEvent): void {
        if (!this.#drag || !this.#dragStart) {
            return;
        }

        const to = this.#toLayer(event);
        const { x, y } = this.#dragStart;

        this.#isDragging ||= Math.hypot(to.x - x, to.y - y) >= DRAG_THRESHOLD;

        if (this.#isDragging) {
            this.#drag.move(to);
        }
    }

    protected onPointerUp(): void {
        const drag = this.#drag;
        const isDragging = this.#isDragging;

        this.#stop();
        this.#wasDragged = isDragging;

        if (isDragging) {
            drag?.drop();
            // Only the click that comes with this release is skipped
            setTimeout(() => (this.#wasDragged = false));
        }
    }

    /** Ends a drag without changing anything, or clears the selection when there is no drag. */
    protected giveUp(): void {
        if (this.#drag) {
            this.#stop();
        } else if (!this.$settings()) {
            this.$selected.set(null);
        }
    }

    #start(event: Event, drag: Drag): void {
        const { button, pointerId, target } = event as PointerEvent;

        if (button || this.$isSaving()) {
            return;
        }

        event.preventDefault();
        event.stopPropagation();
        // Without it the page in the iframe would take the pointer as soon as it is over it
        (target as Partial<HTMLElement>).setPointerCapture?.(pointerId);
        this.#drag = drag;
        this.#dragStart = this.#toLayer(event as PointerEvent);
    }

    #stop(): void {
        if (this.$resize()) {
            this.layoutPreview.emit(null);
        }
        this.#drag = null;
        this.#dragStart = null;
        this.#isDragging = false;
        this.$resize.set(null);
        this.$dropLine.set(null);
    }

    /** Turns a place in the window into one in the layer, which the zoom may scale. */
    #toLayer({ clientX, clientY }: PointerEvent): Point {
        const layer = this.$layer()?.nativeElement;
        const rect = layer?.getBoundingClientRect();
        const scale = (rect && layer && rect.width / layer.offsetWidth) || 1;

        return { x: (clientX - (rect?.x ?? 0)) / scale, y: (clientY - (rect?.y ?? 0)) / scale };
    }

    /** Where the row at `index` starts, from the rows around it; `null` when neither is known. */
    #gapAt(index: number): number | null {
        const next = this.$bounds()[index]?.bounds;
        const previous = this.$bounds()[index - 1]?.bounds;

        if (next && previous) {
            return (previous.y + previous.height + next.y) / 2;
        }

        return next?.y ?? (previous ? previous.y + previous.height : null);
    }
}
