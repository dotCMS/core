import {
    DotCMSColumnContainer,
    DotPageAssetLayoutColumn,
    DotPageAssetLayoutRow
} from '@dotcms/types';

type Rows = DotPageAssetLayoutRow[];
type Columns = DotPageAssetLayoutColumn[];

/** Where a column is in the layout, both counted from 0. */
export interface LayoutColumnPosition {
    row: number;
    column: number;
}

/** A row, or one of its columns when `column` is given. */
export interface LayoutTarget {
    row: number;
    column?: number;
}

/** Columns in the grid of a row. Widths and offsets count in them, and offsets start at 1. */
export const GRID_COLUMNS = 12;

/** The instance number of a container the server has not saved yet. The server gives it a real one. */
const NEW_CONTAINER_UUID = '-1';

const newColumn = (leftOffset: number, width: number) =>
    ({ leftOffset, width, containers: [], styleClass: '' }) as unknown as DotPageAssetLayoutColumn;

const newRow = () =>
    ({ columns: [newColumn(1, GRID_COLUMNS)], styleClass: '' }) as unknown as DotPageAssetLayoutRow;

const replaceAt = <T>(items: T[], index: number, change: (item: T) => T) =>
    items.map((item, i) => (i === index ? change(item) : item));

const without = <T>(items: T[], index: number) => items.filter((_, i) => i !== index);

const insertAt = <T>(items: T[], index: number, item: T) => [
    ...items.slice(0, index),
    item,
    ...items.slice(index)
];

const changeColumns = (rows: Rows, row: number, change: (columns: Columns) => Columns) =>
    replaceAt(rows, row, (current) => ({ ...current, columns: change(current.columns ?? []) }));

const changeColumn = (
    rows: Rows,
    { row, column }: LayoutColumnPosition,
    change: (column: DotPageAssetLayoutColumn) => DotPageAssetLayoutColumn
) => changeColumns(rows, row, (columns) => replaceAt(columns, column, change));

/** Where a column ends, as the offset of the first grid column after it. */
const endOf = (column: DotPageAssetLayoutColumn) => column.leftOffset + column.width;

const usedWidth = (columns: Columns) => columns.reduce((used, { width }) => used + width, 0);

/** Places columns one after the other from the left, without space between them. */
const packed = (columns: Columns) => {
    let leftOffset = 1;

    return columns.map((column) => {
        const placed = { ...column, leftOffset };
        leftOffset += column.width;

        return placed;
    });
};

const clamp = (value: number, min: number, max: number) => Math.min(Math.max(value, min), max);

/** Adds an empty row, with one full-width column, before the row at `index`. */
export function addRow(rows: Rows, index: number): Rows {
    return insertAt(rows, index, newRow());
}

/** Moves a row, with everything in it. */
export function moveRow(rows: Rows, from: number, to: number): Rows {
    return insertAt(without(rows, from), to, rows[from]);
}

/** Deletes a row. A page always keeps at least one. */
export function deleteRow(rows: Rows, index: number): Rows {
    return rows.length > 1 ? without(rows, index) : rows;
}

/**
 * Whether a row can take one more column: it has empty space, or a column wide enough to share.
 */
export function canAddColumn(rows: Rows, row: number): boolean {
    return (rows[row]?.columns ?? []).length < GRID_COLUMNS;
}

/**
 * Adds an empty column to a row. It takes the widest empty space. In a full row it takes half of
 * the widest column, and goes after it.
 */
export function addColumn(rows: Rows, row: number): Rows {
    if (!canAddColumn(rows, row)) {
        return rows;
    }

    return changeColumns(rows, row, (columns) => {
        const spaces = [...columns.map((column) => column.leftOffset), GRID_COLUMNS + 1].map(
            (end, index) => {
                const start = index ? endOf(columns[index - 1]) : 1;

                return { index, start, width: end - start };
            }
        );
        const space = spaces.reduce((widest, next) => (next.width > widest.width ? next : widest));

        if (space.width > 0) {
            return insertAt(columns, space.index, newColumn(space.start, space.width));
        }

        const widest = columns.reduce(
            (found, column, index) => (column.width > columns[found].width ? index : found),
            0
        );
        const added = Math.floor(columns[widest].width / 2);
        const kept = columns[widest].width - added;

        return insertAt(
            replaceAt(columns, widest, (column) => ({ ...column, width: kept })),
            widest + 1,
            newColumn(columns[widest].leftOffset + kept, added)
        );
    });
}

/** The empty grid columns before the column at `index`, or after the last one. */
const spaceAt = (columns: Columns, index: number) =>
    (columns[index]?.leftOffset ?? GRID_COLUMNS + 1) - (index ? endOf(columns[index - 1]) : 1);

/** The column that gives half of its width to one added at `index`: the one before it, if it can. */
const giverAt = (columns: Columns, index: number) =>
    [index - 1, index].find((i) => (columns[i]?.width ?? 0) > 1);

/** Whether a column can be added right before the one at `index`, or after the last one. */
export function canAddColumnAt(rows: Rows, row: number, index: number): boolean {
    const columns = rows[row]?.columns ?? [];

    return spaceAt(columns, index) > 0 || giverAt(columns, index) !== undefined;
}

/**
 * Adds an empty column right before the one at `index`, or after the last one. It fills the empty
 * space there. Where there is none it takes half of the column beside it, so no other column moves.
 */
export function addColumnAt(rows: Rows, row: number, index: number): Rows {
    return changeColumns(rows, row, (columns) => {
        const space = spaceAt(columns, index);
        const start = index ? endOf(columns[index - 1]) : 1;

        if (space > 0) {
            return insertAt(columns, index, newColumn(start, space));
        }

        const giver = giverAt(columns, index);

        if (giver === undefined) {
            return columns;
        }

        const added = Math.floor(columns[giver].width / 2);
        const isBefore = giver < index;
        const shared = replaceAt(columns, giver, (column) => ({
            ...column,
            leftOffset: column.leftOffset + (isBefore ? 0 : added),
            width: column.width - added
        }));

        return insertAt(shared, index, newColumn(isBefore ? start - added : start, added));
    });
}

/**
 * Deletes a column and leaves the others where they are. A row left without columns is deleted too,
 * except the last row, which gets an empty column.
 */
export function deleteColumn(rows: Rows, row: number, column: number): Rows {
    if (rows[row].columns.length > 1) {
        return changeColumns(rows, row, (columns) => without(columns, column));
    }

    return rows.length > 1
        ? deleteRow(rows, row)
        : changeColumns(rows, row, () => [newColumn(1, GRID_COLUMNS)]);
}

/** The widest a column can get without pushing the next one out of the row. */
export function maxColumnWidth(rows: Rows, row: number, column: number): number {
    const { columns } = rows[row];
    const next = columns[column + 1];

    return (next ? endOf(next) - 1 : GRID_COLUMNS + 1) - columns[column].leftOffset;
}

/**
 * Changes the width of a column, by moving its right edge. A next column that touches it gives or
 * takes the difference. Empty space beside it is used before the next column shrinks.
 */
export function resizeColumn(rows: Rows, row: number, column: number, width: number): Rows {
    const target = clamp(Math.round(width), 1, maxColumnWidth(rows, row, column));

    return changeColumns(rows, row, (columns) => {
        const current = columns[column];
        const end = current.leftOffset + target;
        const touching = columns[column + 1]?.leftOffset === endOf(current);

        return columns.map((item, index) => {
            if (index === column) {
                return { ...item, width: target };
            }

            if (index === column + 1 && (touching || item.leftOffset < end)) {
                return { ...item, leftOffset: end, width: endOf(item) - end };
            }

            return item;
        });
    });
}

/** The empty grid columns between a column and the one before it, or the start of the row. */
export function spaceBefore(rows: Rows, row: number, column: number): number {
    const { columns } = rows[row];

    return columns[column].leftOffset - (column ? endOf(columns[column - 1]) : 1);
}

/** The most empty space a column can leave before it and still be one grid column wide. */
export function maxSpaceBefore(rows: Rows, row: number, column: number): number {
    return spaceBefore(rows, row, column) + rows[row].columns[column].width - 1;
}

/** Changes the empty space before a column, by moving its left edge. */
export function setSpaceBefore(rows: Rows, row: number, column: number, space: number): Rows {
    const target = clamp(Math.round(space), 0, maxSpaceBefore(rows, row, column));
    const added = target - spaceBefore(rows, row, column);

    return changeColumn(rows, { row, column }, (current) => ({
        ...current,
        leftOffset: current.leftOffset + added,
        width: current.width - added
    }));
}

/** Whether a column fits in a row, which it always does in its own. */
export function canMoveColumn(rows: Rows, from: LayoutColumnPosition, toRow: number): boolean {
    if (!rows[toRow]) {
        return false;
    }

    return (
        from.row === toRow ||
        usedWidth(rows[toRow].columns) + rows[from.row].columns[from.column].width <= GRID_COLUMNS
    );
}

/**
 * Moves a column, with its containers, inside its row or to another one with enough room. The
 * columns of the row it lands in are placed one after the other. A row left without columns is
 * deleted.
 */
export function moveColumn(rows: Rows, from: LayoutColumnPosition, to: LayoutColumnPosition): Rows {
    if (!canMoveColumn(rows, from, to.row)) {
        return rows;
    }

    const moved = rows[from.row].columns[from.column];
    const left = changeColumns(rows, from.row, (columns) => without(columns, from.column));
    const placed = changeColumns(left, to.row, (columns) =>
        packed(insertAt(columns, to.column, moved))
    );

    return placed[from.row].columns.length ? placed : without(placed, from.row);
}

/** Adds a container at the end of a column. */
export function addContainer(rows: Rows, row: number, column: number, identifier: string): Rows {
    return changeColumn(rows, { row, column }, (current) => ({
        ...current,
        containers: [...(current.containers ?? []), newContainer(identifier)]
    }));
}

/** A container the server has not saved yet. */
export function newContainer(identifier: string): DotCMSColumnContainer {
    return { identifier, uuid: NEW_CONTAINER_UUID, historyUUIDs: [] };
}

/** Removes one container of a column, by its position in it. */
export function removeContainer(rows: Rows, row: number, column: number, container: number): Rows {
    return changeColumn(rows, { row, column }, (current) => ({
        ...current,
        containers: without(current.containers, container)
    }));
}

/** Moves a container to another place in its column. Its content goes with it. */
export function moveContainer(
    rows: Rows,
    { row, column }: LayoutColumnPosition,
    from: number,
    to: number
): Rows {
    return changeColumn(rows, { row, column }, (current) => ({
        ...current,
        containers: insertAt(without(current.containers, from), to, current.containers[from])
    }));
}

/** The containers in a row, or in one of its columns. */
export function containersIn(rows: Rows, { row, column }: LayoutTarget): DotCMSColumnContainer[] {
    const { columns } = rows[row];

    return (column === undefined ? columns : [columns[column]]).flatMap(
        ({ containers }) => containers ?? []
    );
}

/** The name and style classes of a row or a column. */
export interface LayoutTargetDetails {
    name: string;
    styleClass: string;
}

/** Whether a layout has the row or column. */
export function hasTarget(rows: Rows, { row, column }: LayoutTarget): boolean {
    return !!rows[row] && (column === undefined || !!rows[row].columns?.[column]);
}

/** Reads the name and style classes of a row or a column. */
export function detailsOf(rows: Rows, { row, column }: LayoutTarget): LayoutTargetDetails {
    const target = column === undefined ? rows[row] : rows[row]?.columns[column];
    const name = target?.metadata?.['name'];

    return { name: typeof name === 'string' ? name : '', styleClass: target?.styleClass ?? '' };
}

/** Changes the name and style classes of a row or a column. An empty name goes back to the default. */
export function setDetails(
    rows: Rows,
    { row, column }: LayoutTarget,
    { name, styleClass }: LayoutTargetDetails
): Rows {
    const change = <T extends DotPageAssetLayoutRow | DotPageAssetLayoutColumn>(target: T): T => ({
        ...target,
        styleClass,
        metadata: { ...(target.metadata ?? {}), name: name.trim() || undefined }
    });

    return column === undefined
        ? replaceAt(rows, row, change)
        : changeColumn(rows, { row, column }, change);
}
