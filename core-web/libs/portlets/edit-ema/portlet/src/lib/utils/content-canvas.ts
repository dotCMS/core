import { DotPageAssetLayoutRow } from '@dotcms/types';

import { LayoutBox } from './layout-bounds';
import { LAYOUT_HEADER_HEIGHT } from './layout-canvas';
import { LayoutColumnPosition } from './layout-operations';

import { Container } from '../edit-ema-editor/components/ema-page-dropzone/types';
import { ActionPayload, ClientData, VTLFile } from '../shared/models';

/** Height of the bar over the selected content. */
export const CONTENT_BAR_HEIGHT = 28;

/** Height of the name of the content under the pointer. */
export const CONTENT_NAME_HEIGHT = 20;

/** Half the size of an add button, which is centered on its place. */
const ADD_RADIUS = 11;

/** The least distance between the two add buttons of the same content, so that they do not touch. */
const ADD_DISTANCE = 25;

/** Content lower than this has no room for its name and its add buttons. */
const ROOM_FOR_NAME = 48;

/** The least distance between the center of an add button and the lines of the selected row. */
const LINE_DISTANCE = ADD_RADIUS + 2;

/** Pixels two pieces of content may overlap by and still count as one under the other. */
const TOLERANCE = 1;

/** A piece of content on the page, with where it is in its container. */
export interface PlacedContent {
    box: LayoutBox;
    /** The container it is in and its place there, for example to know which gap is next to it. */
    container: string;
    index: number;
    /** The content before and after it, when they are above and below it. */
    before: LayoutBox | null;
    after: LayoutBox | null;
}

/** The row the layout controls are on, in pixels of the canvas. Its headers are over its top edge. */
export type OpenRow = Pick<LayoutBox, 'y' | 'height'>;

/** Where an add button and all that goes with it is drawn, in pixels of the canvas. */
export interface ContentInsert {
    /** The gap it adds to. Content next to each other shares one. */
    key: string;
    position: 'before' | 'after';
    /** The gap, which can be clicked as well. It has no height when the content touches. */
    gap: LayoutBox;
    /** The center of the button. */
    x: number;
    y: number;
    /** Where the line that shows the place of new content goes. */
    line: number;
}

/** The data the page sends with a place, which it sends as text. */
export function clientDataOf(payload: ClientData | string | undefined): ClientData | null {
    if (typeof payload !== 'string') {
        return payload ?? null;
    }

    try {
        return JSON.parse(payload);
    } catch {
        return null;
    }
}

const containerKey = (data: Partial<ClientData> | null | undefined) =>
    `${data?.container?.identifier}#${data?.container?.uuid}`;

/** Whether two payloads are about the same content in the same container. */
export function isSameContent(
    a: Partial<ActionPayload> | null | undefined,
    b: Partial<ActionPayload> | null | undefined
): boolean {
    return (
        !!a?.contentlet?.inode &&
        a.contentlet.inode === b?.contentlet?.inode &&
        containerKey(a) === containerKey(b)
    );
}

/**
 * Finds a piece of content among those the page reports, to know what is next to it.
 *
 * @param box where the content is
 * @param payload what the page says of it
 * @param containers all containers of the page with their content
 */
export function placeContent(
    box: LayoutBox,
    payload: ActionPayload,
    containers: Container[]
): PlacedContent {
    for (const container of containers) {
        const boxes = container.contentlets.map((contentlet) => ({
            x: container.x + contentlet.x,
            y: container.y + contentlet.y,
            width: contentlet.width,
            height: contentlet.height
        }));
        const index = container.contentlets.findIndex((contentlet) =>
            isSameContent(clientDataOf(contentlet.payload), payload)
        );

        if (index !== -1) {
            const before = boxes[index - 1];
            const after = boxes[index + 1];

            return {
                box,
                container: containerKey(payload),
                index,
                before: before && before.y + before.height <= box.y + TOLERANCE ? before : null,
                after: after && after.y >= box.y + box.height - TOLERANCE ? after : null
            };
        }
    }

    return { box, container: containerKey(payload), index: 0, before: null, after: null };
}

/**
 * Places the two add buttons of a piece of content: in the middle of its top and bottom edges, on
 * the line of its outline. Both step aside for the bar and the name, so that they stay in one line,
 * and up or down for the headers and the outline of the row the user works on.
 *
 * @param content the content, in pixels of the page
 * @param zoom how much the page is scaled, 1 for its own size
 * @param frame the size the page is shown at; the buttons stay on it
 * @param taken what the buttons may not be drawn over, in pixels of the canvas
 * @param openRow the row the user works on, or has selected a column of
 */
export function placeInserts(
    { box, container, index, before, after }: PlacedContent,
    zoom: number,
    frame: { width: number; height: number },
    taken: LayoutBox[] = [],
    openRow: OpenRow | null = null
): ContentInsert[] {
    const top = box.y * zoom;
    const bottom = (box.y + box.height) * zoom;
    const above = before ? (before.y + before.height) * zoom : top;
    const below = after ? after.y * zoom : bottom;
    // The outline is two pixels wide, around the content
    const lines = [Math.round(top) - 1, Math.round(bottom) + 1];
    const spread = Math.max(ADD_DISTANCE - (lines[1] - lines[0]), 0) / 2;
    const edges = [lines[0] - spread, lines[1] + spread].map((y) =>
        Math.round(Math.min(Math.max(y, -ADD_RADIUS), frame.height + ADD_RADIUS))
    );
    const [first, last] = edges.map((y) => clearOfRow(y, (top + bottom) / 2, openRow));
    const middle = (box.x + box.width / 2) * zoom;
    const x = Math.round(
        Math.max(...[first, last].map((y) => asideOf(middle, y, frame.width, taken)))
    );

    const insert = (
        position: ContentInsert['position'],
        x: number,
        y: number,
        [start, end]: [number, number],
        line: number
    ): ContentInsert => ({
        key: `${container}#${position === 'before' ? index : index + 1}`,
        position,
        gap: {
            x: Math.round(box.x * zoom),
            y: Math.round(start),
            width: Math.round(box.width * zoom),
            height: Math.max(Math.round(end) - Math.round(start), 0)
        },
        x,
        y,
        line
    });

    // The row may leave no room for one button under the other. Then they are next to each other
    const beside =
        x + ADD_DISTANCE + ADD_RADIUS > frame.width ? x - ADD_DISTANCE : x + ADD_DISTANCE;

    return [
        insert('before', x, first, [above, top], first === edges[0] ? lines[0] : first),
        insert(
            'after',
            last - first < ADD_DISTANCE ? beside : x,
            last,
            [bottom, below],
            last === edges[1] ? lines[1] : last
        )
    ];
}

/**
 * Moves the center of a button off the headers and the outline of the row the user works on, to the
 * side its content is on.
 *
 * @param middle the middle of the content
 */
function clearOfRow(y: number, middle: number, row: OpenRow | null): number {
    if (!row) {
        return y;
    }

    const end = row.y + row.height;

    if (middle < row.y) {
        return Math.min(y, row.y - LAYOUT_HEADER_HEIGHT - LINE_DISTANCE);
    }

    return middle < end
        ? Math.max(Math.min(y, end - LINE_DISTANCE - 1), row.y + LINE_DISTANCE)
        : Math.max(y, end + LINE_DISTANCE);
}

/** Moves the center of a button to the right of whatever it would be drawn over. */
function asideOf(x: number, y: number, width: number, taken: LayoutBox[]): number {
    const size = 2 * ADD_RADIUS;
    const free = taken.reduce(
        (at, box) =>
            overlaps({ x: at - ADD_RADIUS, y: y - ADD_RADIUS, width: size, height: size }, box)
                ? box.x + box.width + ADD_RADIUS + 4
                : at,
        x
    );

    return Math.min(Math.max(free, ADD_RADIUS + 2), Math.max(width - ADD_RADIUS - 2, 0));
}

function overlaps(a: LayoutBox, b: LayoutBox): boolean {
    return (
        a.x < b.x + b.width && b.x < a.x + a.width && a.y < b.y + b.height && b.y < a.y + a.height
    );
}

/**
 * Where the name of the content under the pointer starts: inside its top edge, or under it when it is
 * too low or the bar of the selected content is in the way.
 *
 * @param box the content, in pixels of the canvas
 * @param width how wide the name is
 * @param bar the bar of the selected content, if there is one
 * @param openRow the row the user works on, whose headers would cover a name under the row before it
 */
export function placeName(
    box: LayoutBox,
    width: number,
    bar: LayoutBox | null,
    openRow: OpenRow | null = null
): LayoutBox {
    const name = {
        x: Math.max(box.x, 0),
        y: Math.max(box.y, 0),
        width,
        height: CONTENT_NAME_HEIGHT
    };

    const under = box.y + box.height;
    const isUnderHeaders =
        !!openRow &&
        under < openRow.y &&
        under + CONTENT_NAME_HEIGHT > openRow.y - LAYOUT_HEADER_HEIGHT;

    return (box.height < ROOM_FOR_NAME && !isUnderHeaders) || (bar && overlaps(name, bar))
        ? { ...name, y: under }
        : name;
}

/**
 * Finds the column of the layout that holds a container.
 *
 * @param rows the rows of the layout
 * @param container the container, as the page names it
 * @param sameName gives one name to a container that the layout and the page may call differently
 */
export function columnOf(
    rows: DotPageAssetLayoutRow[],
    container: Pick<NonNullable<ActionPayload['container']>, 'identifier' | 'uuid'> | null,
    sameName: (identifier: string) => string
): LayoutColumnPosition | null {
    if (!container) {
        return null;
    }

    const name = sameName(container.identifier);

    for (const [row, { columns }] of rows.entries()) {
        const column = (columns ?? []).findIndex(({ containers }) =>
            containers?.some(
                ({ identifier, uuid }) =>
                    sameName(identifier) === name && String(uuid) === String(container.uuid)
            )
        );

        if (column !== -1) {
            return { row, column };
        }
    }

    return null;
}

/** A code file as the menus list it. */
export interface CodeFile {
    file: VTLFile;
    /** What tells it from another file with the same name; empty when nothing needs to. */
    folder: string;
}

/**
 * The files a piece of content is made from, each one once. Older pages list a file once for each
 * time it is used.
 */
export function codeFilesOf(files: VTLFile[] | null | undefined): CodeFile[] {
    const unique = [...new Map((files ?? []).map((file) => [file.inode, file])).values()];

    return unique.map((file) => {
        const namesakes = unique.filter(({ name }) => name === file.name);
        const last = lastFolder(file.folder);
        const isLastEnough = namesakes.every(
            (other) => other === file || lastFolder(other.folder) !== last
        );

        return {
            file,
            folder: namesakes.length < 2 ? '' : isLastEnough ? last : (file.folder ?? '')
        };
    });
}

/** The folder a file is right in, as in `lifts/` for `/widgets/snow/lifts/`. */
function lastFolder(folder = ''): string {
    const name = folder.split('/').filter(Boolean).at(-1);

    return name ? `${name}/` : folder;
}
