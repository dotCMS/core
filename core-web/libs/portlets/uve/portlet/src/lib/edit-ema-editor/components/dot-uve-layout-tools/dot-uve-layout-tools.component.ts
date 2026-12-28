import { NgTemplateOutlet } from '@angular/common';
import {
    Component,
    computed,
    DestroyRef,
    ElementRef,
    inject,
    input,
    linkedSignal,
    output,
    signal,
    viewChild
} from '@angular/core';

import { ButtonModule } from 'primeng/button';
import { TooltipModule } from 'primeng/tooltip';

import { DotMessageService } from '@dotcms/data-access';
import { DotPageAssetLayoutRow } from '@dotcms/types';
import { DotMessagePipe } from '@dotcms/ui';

import { UVEStore, UVEStoreInstance } from '../../../store/dot-uve.store';
import { LayoutBox, LayoutRowBounds } from '../../../utils/layout-bounds';
import {
    CanvasColumn,
    CanvasRow,
    LAYOUT_HEADER_HEIGHT,
    placeRows,
    rowEdge
} from '../../../utils/layout-canvas';
import {
    addColumnAt,
    addContainer,
    addRow,
    containersIn,
    detailsOf,
    GRID_COLUMNS,
    LayoutTarget,
    maxColumnWidth,
    moveColumn,
    moveRow,
    resizeColumn
} from '../../../utils/layout-operations';
import { DotUveContainerSelectComponent } from '../dot-uve-container-select/dot-uve-container-select.component';

/** Pixels the pointer moves before a press on an edge counts as a drag. */
const DRAG_THRESHOLD = 4;

/** Where Escape has a use of its own: a field being typed in, a menu or a dialog. */
const OWN_ESCAPE = 'input, [role="dialog"], [role="alertdialog"], [role="menu"]';

/** The least room, in pixels, for what a header or the row bar shows. */
const ROOM = {
    ROW_NUMBER: 16,
    ROW_ARROWS: 66,
    ROW_ARROWS_AND_NUMBER: 92,
    ROW_ADD: 48,
    COLUMN_SHARE: 60,
    COLUMN_ARROWS: 118,
    INSERT: 44
};

/** What a header takes besides its name: the space around it, its width and its two arrows. */
const LABEL = { PADDING: 32, CHARACTER: 7, SHARE: 42, ARROWS: 50 };

/** The look all add buttons of the layout share. An odd size has a middle pixel, for the line. */
const ADD_BUTTON =
    'flex size-[21px] shrink-0 items-center justify-center rounded-sm border border-solid bg-white';

/** A button that moves the selected row or column one place. */
interface MoveArrow {
    icon: string;
    label: string;
    /** Whether there is nowhere further to go. */
    isEnd: boolean;
    move: () => void;
}

/** What the header of a column shows: as much of it as fits. */
interface HeaderLabel {
    name: string;
    share: string;
    isCentered: boolean;
    arrows: MoveArrow[];
}

/** A place in the layer the controls are drawn in. */
interface Point {
    x: number;
    y: number;
}

/** The layout with where it is on the page. */
interface ShownLayout {
    rows: DotPageAssetLayoutRow[];
    bounds: (LayoutRowBounds | null)[];
    selected: LayoutTarget | null;
    isSaving: boolean;
}

/** How much of a layout can be placed on the page: its rows, and those with a grid once more. */
const placedParts = ({ rows, bounds }: ShownLayout) =>
    placeRows(rows, bounds, 0, 1).reduce((count, { grid }) => count + (grid ? 2 : 1), 0);

/** What a drag shows and does for each place the pointer goes to. */
interface Drag {
    move: (to: Point) => void;
    drop: () => void;
}

/**
 * The layout controls over the page: a bar beside it with a cell for each row, buttons to add a row
 * between them, and on the row the user works on a strip with the headers of its columns. The
 * selected row or column has arrows to move it; dragging is only in Layers.
 *
 * One set of rules for all of it: a gray line of one pixel separates, a blue line of two pixels goes
 * around what is selected, solid blue is its handle, and every control is centered on its line.
 *
 * The controls are drawn by the editor over the page, at the same size at any zoom, and only where
 * the page says its rows and columns are.
 */
@Component({
    selector: 'dot-uve-layout-tools',
    imports: [
        ButtonModule,
        DotMessagePipe,
        DotUveContainerSelectComponent,
        NgTemplateOutlet,
        TooltipModule
    ],
    templateUrl: './dot-uve-layout-tools.component.html',
    host: {
        class: 'contents',
        '(document:keydown.escape)': 'onEscape($event)',
        '(document:pointermove)': 'onPointerMove($event)',
        '(document:pointerup)': 'onPointerUp()',
        '(document:pointercancel)': 'stop()'
    }
})
export class DotUveLayoutToolsComponent {
    protected readonly store = inject(UVEStore) as UVEStoreInstance;
    readonly #dotMessageService = inject(DotMessageService);
    protected readonly HEADER_HEIGHT = LAYOUT_HEADER_HEIGHT;
    protected readonly ADD_BUTTON = ADD_BUTTON;
    protected readonly GRID = Array.from({ length: GRID_COLUMNS }, (_, index) => index);

    /** Where each row and its columns are on the page; `null` for one the page does not report. */
    readonly $bounds = input<(LayoutRowBounds | null)[]>([], { alias: 'bounds' });

    /** The rows as they would be if the current resize ended now; `null` when it ends. */
    readonly layoutPreview = output<DotPageAssetLayoutRow[] | null>();

    protected readonly $layer = viewChild<ElementRef<HTMLElement>>('layer');

    protected readonly $isSaving = this.store.$layoutIsBusy;

    /**
     * The layout as the page shows it. A page dotCMS renders keeps the old order until a move is
     * saved, and the controls stay as they were with it instead of going away for that time.
     */
    readonly #shown = linkedSignal<ShownLayout, ShownLayout>({
        source: () => ({
            rows: this.store.pageAsset()?.layout?.body?.rows ?? [],
            bounds: this.$bounds(),
            selected: this.store.$layoutItem(),
            isSaving: this.$isSaving()
        }),
        computation: (now, previous) => {
            if (!previous || !now.isSaving || placedParts(now) >= placedParts(previous.value)) {
                return now;
            }

            const isSameSelection =
                !previous.source.isSaving || previous.source.selected === now.selected;

            return isSameSelection ? previous.value : { ...previous.value, selected: now.selected };
        }
    });

    protected readonly $rows = computed(() => this.#shown().rows);

    /** The row or column the user works on. */
    protected readonly $selected = computed(() => this.#shown().selected);

    /** The new width of a column being resized, with the line that shows it. */
    protected readonly $resize = signal<{
        row: LayoutBox;
        line: LayoutBox;
        width: number;
    } | null>(null);
    /** The column whose header the pointer is on. */
    protected readonly $hoveredHeader = signal<number | null>(null);
    /** The place between rows whose add button the pointer or the focus is on. */
    protected readonly $hoveredGap = signal<number | null>(null);

    /** Where the page says the rows are, at the zoom it is shown at. */
    readonly #zoom = this.store.$viewZoomFactor;

    /** The rows whose place is known, with their columns. */
    protected readonly $placedRows = computed(() =>
        placeRows(
            this.$rows(),
            this.#shown().bounds,
            this.store.$viewFrameSize().width / this.#zoom(),
            this.#zoom()
        )
    );

    /** The row the user works on: the selected one, or the one the selected column is in. */
    readonly $openRow = computed(
        () => this.$placedRows().find(({ index }) => index === this.$selected()?.row) ?? null
    );

    /** The column the user works on, while its place is known. */
    protected readonly $selectedColumn = computed(
        () => this.$openRow()?.columns.find(({ index }) => this.isColumnSelected(index)) ?? null
    );

    /** The line around what is selected and its strip, from the top of the strip. */
    protected readonly $outline = computed<LayoutBox | null>(() => {
        const row = this.$openRow();
        const column = this.$selectedColumn();

        if (!row) {
            return null;
        }

        const height = row.height + LAYOUT_HEADER_HEIGHT;

        if (!column) {
            const isRow = this.$selected()?.column === undefined;

            return isRow ? { x: 0, y: 0, width: this.store.$viewFrameSize().width, height } : null;
        }

        return row.grid
            ? { x: column.header.x, y: 0, width: column.header.width + 1, height }
            : { ...column.box, y: column.box.y - row.y + LAYOUT_HEADER_HEIGHT };
    });

    /** The cells of the bar. Each one shares a line with the next. */
    protected readonly $rowBlocks = computed(() => {
        const rows = this.$placedRows();
        const selected = this.$selected();
        const hovered = this.$hoveredRow();
        // The page may scroll in its frame, and then the bar shows only what the frame shows
        const frame = this.store.$viewFrameSize().height;
        const inFrame = (y: number) => Math.min(Math.max(y, 0), frame);

        const blocks = rows.map(({ index, y, height }, place) => {
            const top = inFrame(y);
            const bottom = inFrame(y + height);
            const isSelected = selected?.row === index && selected.column === undefined;
            const canMove = isSelected && rows.length > 1;
            const isWhole = top === y && bottom === y + height;
            const shown = bottom > top ? bottom - top + 1 : 0;
            // A low row still gets its arrows, over the cell after it
            const room = canMove && isWhole ? Math.max(shown, ROOM.ROW_ARROWS) : shown;

            return {
                index,
                top,
                height: room,
                state: isSelected ? 'selected' : selected?.row === index ? 'parent' : 'idle',
                isHovered: hovered === index,
                isFirst: !place,
                isLast: place === rows.length - 1,
                hasArrows: canMove && room >= ROOM.ROW_ARROWS,
                hasNumber: room >= (canMove ? ROOM.ROW_ARROWS_AND_NUMBER : ROOM.ROW_NUMBER)
            };
        });
        const open = blocks.find(({ state }) => state === 'selected');
        const end = open ? open.top + open.height - 1 : 0;

        // What is left of the cells after it keeps its number, and can still be clicked
        return blocks.map((block) => {
            const covered = open && block.index > open.index ? Math.max(end - block.top, 0) : 0;
            const left = Math.max(block.height - covered, 0);

            return covered
                ? {
                      ...block,
                      top: end,
                      height: left,
                      hasNumber: left >= ROOM.ROW_NUMBER
                  }
                : block;
        });
    });

    /** The cell of the selected row. */
    protected readonly $selectedBlock = computed(
        () => this.$rowBlocks().find(({ state }) => state === 'selected') ?? null
    );

    /** The row the pointer is over, from the content the page says it is on. */
    protected readonly $hoveredRow = computed(() => {
        const area = this.store.editorContentArea();
        const middle = area && (area.y + area.height / 2) * this.#zoom();

        return middle === null || middle === undefined
            ? null
            : (this.$placedRows().find(({ y, height }) => middle >= y && middle < y + height)
                  ?.index ?? null);
    });

    /**
     * The places between rows, and before and after them all, where a row can be added. Between low
     * rows the button only shows when it is wanted, to leave the numbers in view.
     */
    protected readonly $rowGaps = computed(() => {
        const blocks = this.$rowBlocks();
        const selected = this.$selectedBlock();
        const end = selected && selected.top + selected.height - 1;

        return Array.from({ length: this.$rows().length + 1 }, (_, index) => {
            const y = this.#gapAt(index);
            const beside = blocks.filter(
                (block) => block.index === index || block.index === index - 1
            );

            return {
                index,
                // The cell of a low row that is selected ends further down
                y: selected && selected.index === index - 1 && y !== null && y >= 0 ? end : y,
                isShown:
                    beside.every(({ height }) => height >= ROOM.ROW_ADD) ||
                    beside.some(({ isHovered, state }) => isHovered || state === 'selected')
            };
        }).filter(
            (gap): gap is { index: number; y: number; isShown: boolean } =>
                gap.y !== null &&
                gap.y >= 0 &&
                gap.y <= this.store.$viewFrameSize().height &&
                !(selected && end && gap.index > selected.index + 1 && gap.y < end + 24)
        );
    });

    /** The line that shows where a row would be added. */
    protected readonly $gapLine = computed(() => {
        const at = this.$hoveredGap();
        const y = at === null ? null : this.#gapAt(at);

        return y === null ? null : { y };
    });

    /**
     * Rows without any container that there is nothing to see of, with where they come in the page:
     * it either does not report them, or gives them too little height for the row bar to show. One
     * the page does report has the controls of its place while it is selected.
     */
    protected readonly $emptyRows = computed(() =>
        this.$rows().flatMap((_, index) => {
            const y = this.#gapAt(index);
            const place = this.#shown().bounds[index]?.bounds;
            const isUnseen =
                !place ||
                (place.height * this.#zoom() < ROOM.ROW_NUMBER && this.$selected()?.row !== index);

            return isUnseen && y !== null && !containersIn(this.$rows(), { row: index }).length
                ? [{ index, y }]
                : [];
        })
    );

    #drag: Drag | null = null;
    #dragStart: Point | null = null;
    #isDragging = false;

    constructor() {
        inject(DestroyRef).onDestroy(() => (this.#drag = null));
    }

    protected isColumnSelected(column: number): boolean {
        return this.$selected()?.column === column;
    }

    /** Whether a row has empty space at its end. */
    protected hasSpaceAfter({ spaces, columns }: CanvasRow): boolean {
        return spaces.some(({ index }) => index === columns.length);
    }

    /** What the header of a column shows: its arrows when it is selected, and what else fits. */
    protected labelOf(row: CanvasRow, { index, width, header }: CanvasColumn): HeaderLabel {
        const share = `${width}/${GRID_COLUMNS}`;
        const name =
            detailsOf(this.$rows(), { row: row.index, column: index }).name ||
            this.#dotMessageService.get('uve.layout.column', (index + 1).toString());
        const canMove = this.isColumnSelected(index) && row.columns.length > 1;
        const hasArrows = canMove && header.width >= ROOM.COLUMN_ARROWS;
        const room = header.width - LABEL.PADDING - (hasArrows ? LABEL.ARROWS : 0);
        const hasName = room >= name.length * LABEL.CHARACTER + LABEL.SHARE;

        return {
            name: hasName ? name : '',
            share:
                header.width >= ROOM.COLUMN_SHARE
                    ? share
                    : header.width >= ROOM.ROW_NUMBER
                      ? `${width}`
                      : '',
            isCentered: !hasArrows && !hasName && header.width < 90,
            arrows: hasArrows
                ? [this.#columnArrow(row, index, -1), this.#columnArrow(row, index, 1)]
                : []
        };
    }

    /** Places to add a column, left out where the headers beside them are too narrow to hit. */
    protected insertsOf({ inserts, columns }: CanvasRow): CanvasRow['inserts'] {
        return inserts.filter(({ index }) =>
            [columns[index - 1], columns[index]].every(
                (column) => !column || column.header.width >= ROOM.INSERT
            )
        );
    }

    /** Whether a column next to this place is pointed at or selected. */
    protected isInsertShown(index: number): boolean {
        const columns = [index - 1, index];

        return columns.some(
            (column) => column === this.$hoveredHeader() || this.isColumnSelected(column)
        );
    }

    /** An arrow that moves a row one place up or down. */
    protected rowArrow(row: number, by: -1 | 1): MoveArrow {
        const to = row + by;

        return {
            icon: by < 0 ? 'arrow_upward' : 'arrow_downward',
            label: by < 0 ? 'uve.layout.move.up' : 'uve.layout.move.down',
            isEnd: !this.$rows()[to],
            move: () => this.store.layoutChange(moveRow(this.$rows(), row, to), { row: to })
        };
    }

    #columnArrow({ index: row, columns }: CanvasRow, column: number, by: -1 | 1): MoveArrow {
        const to = { row, column: column + by };

        return {
            icon: by < 0 ? 'arrow_back' : 'arrow_forward',
            label: by < 0 ? 'uve.layout.move.left' : 'uve.layout.move.right',
            isEnd: !columns[to.column],
            move: () => this.store.layoutChange(moveColumn(this.$rows(), { row, column }, to), to)
        };
    }

    /** Takes the focus from the page, which would keep Escape to itself while it has it. */
    protected takeFocus(event: Event): void {
        event.preventDefault();
        (document.activeElement as HTMLElement | null)?.blur();
    }

    protected addRow(index: number): void {
        this.store.layoutChange(addRow(this.$rows(), index), { row: index });
    }

    /** Adds a column before the one at `index`, or after the last one, and selects it. */
    protected addColumn(row: number, index: number): void {
        this.store.layoutChange(addColumnAt(this.$rows(), row, index), { row, column: index });
    }

    /** Adds the container the user chose to an empty column, and selects the column. */
    protected addContainer(row: number, column: number, identifier: string): void {
        this.store.layoutChange(addContainer(this.$rows(), row, column, identifier), {
            row,
            column
        });
    }

    /** Drags the right edge of a column along the grid. Saves once, when it is released. */
    protected startResize(event: Event, row: number, column: number): void {
        const placed = this.$placedRows().find(({ index }) => index === row);

        if (!placed?.grid) {
            return;
        }

        const rows = this.$rows();
        const { width: current, leftOffset } = rows[row].columns[column];
        const limit = maxColumnWidth(rows, row, column);
        const grid = { ...placed.grid, y: placed.y, height: placed.height };
        const gridColumn = grid.width / GRID_COLUMNS;
        const left = grid.x + (leftOffset - 1) * gridColumn;
        const from = this.#toLayer(event as PointerEvent).x;
        let width = current;

        this.#start(event, {
            move: ({ x }) => {
                const asked = current + Math.round((x - from) / gridColumn);
                const next = Math.min(Math.max(asked, 1), limit);

                if (next !== width) {
                    this.layoutPreview.emit(resizeColumn(rows, row, column, next));
                }
                width = next;
                this.$resize.set({
                    row: grid,
                    line: { ...grid, x: Math.round(left + next * gridColumn), width: 0 },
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

        this.stop();

        if (isDragging) {
            drag?.drop();
        }
    }

    /** Ends a drag without changing anything, or clears the selection when there is no drag. */
    protected onEscape({ target }: Event): void {
        if (this.#drag) {
            this.stop();
        } else if (!(target as Partial<HTMLElement> | null)?.closest?.(OWN_ESCAPE)) {
            this.store.layoutSelect(null);
        }
    }

    #start(event: Event, drag: Drag): void {
        const { button, pointerId, target } = event as PointerEvent;

        if (button || this.$isSaving()) {
            return;
        }

        event.stopPropagation();
        this.takeFocus(event);
        // Without it the page in the iframe would take the pointer as soon as it is over it
        (target as Partial<HTMLElement>).setPointerCapture?.(pointerId);
        this.#drag = drag;
        this.#dragStart = this.#toLayer(event as PointerEvent);
    }

    /** Ends a drag without changing anything. */
    protected stop(): void {
        if (this.$resize()) {
            this.layoutPreview.emit(null);
        }
        this.#drag = null;
        this.#dragStart = null;
        this.#isDragging = false;
        this.$resize.set(null);
    }

    /** Turns a place in the window into one in the layer. */
    #toLayer({ clientX, clientY }: PointerEvent): Point {
        const { x = 0, y = 0 } = this.$layer()?.nativeElement.getBoundingClientRect() ?? {};

        return { x: clientX - x, y: clientY - y };
    }

    /** Where the row at `index` starts on screen; `null` when the page reports nothing around it. */
    #gapAt(index: number): number | null {
        const edge = rowEdge(this.#shown().bounds, index);

        return edge === null ? null : Math.round(edge * this.#zoom());
    }
}
