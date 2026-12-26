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

import { DotMessageService } from '@dotcms/data-access';
import { DotPageAssetLayoutRow } from '@dotcms/types';
import { DotMessagePipe } from '@dotcms/ui';

import { UVEStore, UVEStoreInstance } from '../../../store/dot-uve.store';
import { LayoutBox, LayoutRowBounds } from '../../../utils/layout-bounds';
import { CanvasColumn, CanvasRow, placeRows, rowEdge } from '../../../utils/layout-canvas';
import {
    addColumnAt,
    addRow,
    canMoveColumn,
    containersIn,
    detailsOf,
    GRID_COLUMNS,
    LayoutColumnPosition,
    LayoutTarget,
    maxColumnWidth,
    moveColumn,
    moveRow,
    resizeColumn
} from '../../../utils/layout-operations';

/** Pixels the pointer moves before a press on a handle counts as a drag. */
const DRAG_THRESHOLD = 4;

/** Where Escape has a use of its own: a field being typed in, a menu or a dialog. */
const OWN_ESCAPE = 'input, [role="dialog"], [role="alertdialog"], [role="menu"]';

/** Height of the strip with the column headers, over the top edge of its row. */
const HEADER_HEIGHT = 28;

/** The least room, in pixels, for what a header or the row bar shows. */
const ROOM = { ROW_GRIP: 58, COLUMN_GRIP: 58, COLUMN_NAME: 170, INSERT: 44 };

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
 * The layout controls over the page: a bar beside it with a block for each row, buttons to add a row
 * between them, and on the row the user works on a strip with the headers of its columns. Gray lines
 * only separate. Blue only marks what is selected: a row's block, strip and outline are one shape.
 *
 * The controls are drawn by the editor over the page, at the same size at any zoom, and only where
 * the page says its rows and columns are.
 */
@Component({
    selector: 'dot-uve-layout-tools',
    imports: [ButtonModule, DotMessagePipe, TooltipModule],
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
    protected readonly HEADER_HEIGHT = HEADER_HEIGHT;
    protected readonly GRID = Array.from({ length: GRID_COLUMNS }, (_, index) => index);

    /** Where each row and its columns are on the page; `null` for one the page does not report. */
    readonly $bounds = input<(LayoutRowBounds | null)[]>([], { alias: 'bounds' });

    /** The rows as they would be if the current resize ended now; `null` when it ends. */
    readonly layoutPreview = output<DotPageAssetLayoutRow[] | null>();

    protected readonly $layer = viewChild<ElementRef<HTMLElement>>('layer');

    protected readonly $rows = computed(() => this.store.pageAsset()?.layout?.body?.rows ?? []);
    protected readonly $isSaving = computed(() => this.store.layoutSaveStatus() === 'saving');

    /** The row or column the user works on. */
    protected readonly $selected = this.store.$layoutItem;

    /** The new width of a column being resized, with the line that shows it. */
    protected readonly $resize = signal<{
        row: LayoutBox;
        line: LayoutBox;
        width: number;
    } | null>(null);
    /** The column whose header the pointer is on. */
    protected readonly $hoveredHeader = signal<number | null>(null);
    /** Where a row or column being dragged would land. */
    protected readonly $dropLine = signal<LayoutBox | null>(null);

    /** Where the page says the rows are, at the zoom it is shown at. */
    readonly #zoom = this.store.$viewZoomFactor;

    /** The rows whose place is known, with their columns. */
    protected readonly $placedRows = computed(() =>
        placeRows(
            this.$rows(),
            this.$bounds(),
            this.store.$viewFrameSize().width / this.#zoom(),
            this.#zoom()
        )
    );

    /** The row the user works on: the selected one, or the one the selected column is in. */
    protected readonly $openRow = computed(
        () => this.$placedRows().find(({ index }) => index === this.$selected()?.row) ?? null
    );

    /** The blocks of the bar. The one of the open row also covers the height of its strip. */
    protected readonly $rowBlocks = computed(() => {
        const open = this.$openRow();
        const selected = this.$selected();
        const hovered = this.$hoveredRow();
        // The page may scroll in its frame, and then the bar shows only what the frame shows
        const frame = this.store.$viewFrameSize().height;
        const inFrame = (y: number) => Math.min(Math.max(y, -HEADER_HEIGHT), frame);

        return this.$placedRows().map(({ index, y, height }) => {
            const isOpen = open?.index === index;
            const top = inFrame(isOpen ? y - HEADER_HEIGHT : y);
            const bottom = inFrame(y + height - (open?.index === index + 1 ? HEADER_HEIGHT : 0));

            return {
                index,
                top,
                height: Math.max(bottom - top, 0),
                /** Where its line to the page starts: below the strip. */
                rule: Math.max(y - top, 0),
                state: !isOpen ? 'idle' : selected?.column === undefined ? 'selected' : 'parent',
                isHovered: hovered === index,
                hasGrip: bottom - top >= ROOM.ROW_GRIP
            };
        });
    });

    /** The row the pointer is over, from the content the page says it is on. */
    protected readonly $hoveredRow = computed(() => {
        const area = this.store.editorContentArea();
        const middle = area && (area.y + area.height / 2) * this.#zoom();

        return middle === null || middle === undefined
            ? null
            : (this.$placedRows().find(({ y, height }) => middle >= y && middle < y + height)
                  ?.index ?? null);
    });

    /** The places between rows, and before and after them all, where a row can be added. */
    protected readonly $rowGaps = computed(() =>
        Array.from({ length: this.$rows().length + 1 }, (_, index) => {
            const y = this.#gapAt(index);

            return {
                index,
                // On top of the shape of the open row, which starts at its strip
                y: y !== null && this.$openRow()?.index === index ? y - HEADER_HEIGHT : y
            };
        }).filter(
            (gap): gap is { index: number; y: number } =>
                gap.y !== null &&
                gap.y >= -HEADER_HEIGHT &&
                gap.y <= this.store.$viewFrameSize().height
        )
    );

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

    protected isColumnSelected(column: number): boolean {
        return this.$selected()?.column === column;
    }

    /** What the header of a column says: as much of its name and width as fits. */
    protected headerLabel(row: number, { index, width, header }: CanvasColumn): string {
        const share = `${width}/${GRID_COLUMNS}`;

        if (header.width < ROOM.COLUMN_NAME) {
            return header.width < HEADER_HEIGHT ? `${width}` : share;
        }

        const name =
            detailsOf(this.$rows(), { row, column: index }).name ||
            this.#dotMessageService.get('uve.layout.column', (index + 1).toString());

        return `${name}  ${share}`;
    }

    protected hasRoomForGrip({ header }: CanvasColumn): boolean {
        return header.width >= ROOM.COLUMN_GRIP;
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

    protected select(target: LayoutTarget): void {
        if (this.#wasDragged) {
            this.#wasDragged = false;

            return;
        }

        this.store.layoutSelect(target);
    }

    protected addRow(index: number): void {
        this.store.layoutChange(addRow(this.$rows(), index), { row: index });
    }

    /** Adds a column before the one at `index`, or after the last one, and selects it. */
    protected addColumn(row: number, index: number): void {
        this.store.layoutChange(addColumnAt(this.$rows(), row, index), { row, column: index });
    }

    /** Drags the right edge of a column along the grid. Saves once, when it is released. */
    protected startResize(event: Event, row: number, column: number): void {
        const placed = this.$placedRows().find(({ index }) => index === row);

        if (!placed?.isSideBySide) {
            return;
        }

        const { box } = placed.columns[column];
        const rows = this.$rows();
        const { width: current } = rows[row].columns[column];
        const gridColumn = box.width / current;
        const limit = maxColumnWidth(rows, row, column);
        const [first] = placed.columns;
        const { leftOffset } = rows[row].columns[0];
        const grid = {
            x: first.box.x - (leftOffset - 1) * gridColumn,
            y: placed.y,
            width: GRID_COLUMNS * gridColumn,
            height: placed.height
        };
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
                    row: grid,
                    line: { ...grid, x: box.x + next * gridColumn, width: 0 },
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
                const next = placed.find((other) => y < other.y + other.height / 2);
                const gap = next?.index ?? rows.length;
                const lineY = this.#gapAt(gap);

                // The gaps on both sides of the row itself leave it where it is
                target = gap > row ? gap - 1 : gap;
                this.$dropLine.set(
                    target === row || lineY === null
                        ? null
                        : {
                              x: 0,
                              y: lineY,
                              width: this.store.$viewFrameSize().width,
                              height: 0
                          }
                );
            },
            drop: () => {
                if (target !== row) {
                    this.store.layoutChange(moveRow(rows, row, target), { row: target });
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
                    (row) => y >= row.y && y <= row.y + row.height
                );

                target = null;
                this.$dropLine.set(null);

                if (!over || !canMoveColumn(rows, from, over.index)) {
                    return;
                }

                const next = over.columns.find(({ header }) => x < header.x + header.width / 2);
                const last = over.columns.at(-1);
                const gap = next?.index ?? rows[over.index].columns.length;
                const isSameRow = over.index === from.row;
                const column = isSameRow && gap > from.column ? gap - 1 : gap;

                if (isSameRow && column === from.column) {
                    return;
                }

                target = { row: over.index, column };
                this.$dropLine.set({
                    x: next?.header.x ?? (last ? last.header.x + last.header.width : 0),
                    y: over.y,
                    width: 0,
                    height: over.height
                });
            },
            drop: () => {
                if (target) {
                    this.store.layoutChange(moveColumn(rows, from, target), target);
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
        this.#wasDragged = isDragging;

        if (isDragging) {
            drag?.drop();
            // Only the click that comes with this release is skipped
            setTimeout(() => (this.#wasDragged = false));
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

        event.preventDefault();
        event.stopPropagation();
        // The default would have moved the focus, and Escape is not heard while the page has it
        (document.activeElement as HTMLElement | null)?.blur();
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
        this.$dropLine.set(null);
    }

    /** Turns a place in the window into one in the layer. */
    #toLayer({ clientX, clientY }: PointerEvent): Point {
        const { x = 0, y = 0 } = this.$layer()?.nativeElement.getBoundingClientRect() ?? {};

        return { x: clientX - x, y: clientY - y };
    }

    /** Where the row at `index` starts on screen; `null` when the page reports nothing around it. */
    #gapAt(index: number): number | null {
        const edge = rowEdge(this.$bounds(), index);

        return edge === null ? null : Math.round(edge * this.#zoom());
    }
}
