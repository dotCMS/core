import { DotPageAssetLayoutRow } from '@dotcms/types';

import { LayoutBox, LayoutRowBounds } from './layout-bounds';
import { canAddColumnAt, GRID_COLUMNS, spaceBefore } from './layout-operations';

/** Height of the strip with the column headers, over the top edge of the row the user works on. */
export const LAYOUT_HEADER_HEIGHT = 29;

/**
 * A stretch of the page's width, in whole pixels of the canvas. Both of its ends are the pixel a line
 * is drawn on, so what is next to each other shares one line.
 */
interface Span {
    x: number;
    width: number;
}

/** A column as it is drawn over the page. */
export interface CanvasColumn {
    index: number;
    /** Its part of the row's strip of column headers, which it fills up to the edge of the page. */
    header: Span;
    /** The column itself: all of the row under its header, or its own place on a narrow page. */
    box: LayoutBox;
    /** Out of the 12 columns of the grid. */
    width: number;
    isEmpty: boolean;
}

/** A row as it is drawn over the page. It takes the full width of the page. */
export interface CanvasRow {
    index: number;
    y: number;
    height: number;
    columns: CanvasColumn[];
    /** The 12 columns of the grid on the page; `null` when the columns are not side by side. */
    grid: { x: number; width: number } | null;
    /** Empty space in the row, by the column that would fill it. */
    spaces: (Span & { index: number })[];
    /** Where a column can be added between two others, or at either end. */
    inserts: { index: number; x: number }[];
}

type Rows = DotPageAssetLayoutRow[];
type Bounds = (LayoutRowBounds | null)[];

const spanOf = (start: number, end: number): Span => {
    const x = Math.round(start);

    return { x, width: Math.round(end) - x };
};

/**
 * Where the row at `index` starts: halfway between it and the row before, so that rows leave no gap
 * between them. `null` when the page reports neither.
 */
export function rowEdge(bounds: Bounds, index: number): number | null {
    const next = bounds[index]?.bounds;
    const previous = bounds[index - 1]?.bounds;

    if (next && previous) {
        return (previous.y + previous.height + next.y) / 2;
    }

    return next?.y ?? (previous ? previous.y + previous.height : null);
}

/**
 * Where each grid column of a row starts on the page, from the columns the page reports. `null` when
 * they are not side by side, as on a narrow page.
 */
function gridOf(
    { columns }: DotPageAssetLayoutRow,
    boxes: (LayoutBox | null)[]
): ((offset: number) => number) | null {
    const known = columns.flatMap(({ leftOffset, width }, i) => {
        const box = boxes[i];

        return box ? [{ start: leftOffset - 1, end: leftOffset - 1 + width, box }] : [];
    });
    const [first] = known;
    const last = known.at(-1);

    if (
        !first ||
        !last ||
        known.some(({ box }, i) => i && box.x < known[i - 1].box.x + known[i - 1].box.width - 2)
    ) {
        return null;
    }

    const right = last.box.x + last.box.width;
    const unit = (right - first.box.x) / (last.end - first.start);

    return (offset) => first.box.x + (offset - first.start) * unit;
}

/**
 * Places the rows and columns on the canvas. The rows cover the full width of the page and touch each
 * other. All edges are whole pixels, so that the lines drawn on them meet at any zoom.
 *
 * @param rows the rows of the layout
 * @param bounds where the page says they are
 * @param pageWidth the width of the page
 * @param zoom how much the page is scaled, 1 for its own size
 * @returns the rows whose place is known
 */
export function placeRows(
    rows: Rows,
    bounds: Bounds,
    pageWidth: number,
    zoom: number
): CanvasRow[] {
    return rows.flatMap((row, index) => {
        const placed = bounds[index];
        const start = rowEdge(bounds, index);
        const end = rowEdge(bounds, index + 1);

        if (!placed || start === null || end === null || !row.columns?.length) {
            return [];
        }

        const { x: y, width: height } = spanOf(start * zoom, end * zoom);
        const grid = gridOf(row, placed.columns);
        // Columns under each other still get headers side by side, in proportion to their widths
        const headerGrid = grid ?? ((offset: number) => (offset * pageWidth) / GRID_COLUMNS);
        // The page's own margins belong to what is next to them, so the strip has no holes
        const lineAt = (offset: number) =>
            offset <= 0
                ? 0
                : offset >= GRID_COLUMNS
                  ? Math.round(pageWidth * zoom) - 1
                  : headerGrid(offset) * zoom;
        const spanAt = (from: number, to: number) => spanOf(lineAt(from), lineAt(to));

        const columns = row.columns.map((column, i): CanvasColumn => {
            const from = column.leftOffset - 1;
            const header = spanAt(from, from + column.width);
            const own = placed.columns[i];
            const box =
                grid || !own
                    ? { ...header, y, height }
                    : {
                          ...spanOf(own.x * zoom, (own.x + own.width) * zoom),
                          y: Math.round(own.y * zoom),
                          height: Math.round(own.height * zoom)
                      };

            return {
                index: i,
                header,
                box,
                width: column.width,
                isEmpty: !column.containers?.length
            };
        });

        const ends = row.columns.map(({ leftOffset, width }) => leftOffset - 1 + width);
        const spaces = row.columns.flatMap(({ leftOffset }, i) => {
            const space = spaceBefore(rows, index, i);

            return space > 0
                ? [{ index: i, ...spanAt(leftOffset - 1 - space, leftOffset - 1) }]
                : [];
        });
        const lastEnd = ends.at(-1) ?? 0;

        if (lastEnd < GRID_COLUMNS) {
            spaces.push({ index: columns.length, ...spanAt(lastEnd, GRID_COLUMNS) });
        }

        const inserts = Array.from({ length: columns.length + 1 }, (_, i) => i)
            .filter(
                (i) => !spaces.some((space) => space.index === i) && canAddColumnAt(rows, index, i)
            )
            .map((i) => {
                const { header } = columns[Math.max(i - 1, 0)];

                return { index: i, x: i ? header.x + header.width : header.x };
            });

        return [
            {
                index,
                y,
                height,
                columns,
                grid: grid && {
                    x: grid(0) * zoom,
                    width: (grid(GRID_COLUMNS) - grid(0)) * zoom
                },
                spaces,
                inserts
            }
        ];
    });
}
