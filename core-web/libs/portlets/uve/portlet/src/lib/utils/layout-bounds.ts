import { DotCMSColumnContainer, DotCMSPageAsset, DotPageAssetLayoutRow } from '@dotcms/types';
import { DotCMSContainerBound } from '@dotcms/types/internal';

/** A place on the page, in pixels from the top left of what the iframe shows. */
export interface LayoutBox {
    x: number;
    y: number;
    width: number;
    height: number;
}

/** Where a row and its columns are. A column is `null` when the page does not say. */
export interface LayoutRowBounds {
    bounds: LayoutBox;
    columns: (LayoutBox | null)[];
}

/** What is known of the places of a row's columns, or `null` when nothing is. */
type ColumnBoxes = (LayoutBox | null)[] | null;

/** Pixels two boxes may overlap by and still count as one after the other, for rounding. */
const TOLERANCE = 2;

const CONTAINER_SELECTOR = '[data-dot-object="container"]';

/** Elements that take no place on the page. */
const NOT_SHOWN = new Set(['SCRIPT', 'STYLE', 'LINK', 'TEMPLATE', 'META', 'NOSCRIPT']);

const union = (boxes: LayoutBox[]): LayoutBox => {
    const x = Math.min(...boxes.map((box) => box.x));
    const y = Math.min(...boxes.map((box) => box.y));

    return {
        x,
        y,
        width: Math.max(...boxes.map((box) => box.x + box.width)) - x,
        height: Math.max(...boxes.map((box) => box.y + box.height)) - y
    };
};

const isKnown = <T>(value: T | null | undefined): value is T => !!value;

const boxOf = (element: Element): LayoutBox => {
    const { x, y, width, height } = element.getBoundingClientRect();

    return { x, y, width, height };
};

/**
 * Whether the columns sit side by side from left to right. On a narrow page they are usually one
 * under the other instead.
 */
const areSideBySide = (boxes: LayoutBox[]) =>
    boxes.every((box, i) => !i || box.x >= boxes[i - 1].x + boxes[i - 1].width - TOLERANCE);

/**
 * Turns the places of the columns into the places of the rows. Columns side by side get the full
 * height of their row. When the rows are not in the order of the layout, the page arranges them its
 * own way, so none is placed: a control in the wrong place is worse than none.
 */
const toRowBounds = (
    rows: ColumnBoxes[],
    rowBoxes: (LayoutBox | null)[] = []
): (LayoutRowBounds | null)[] => {
    const result = rows.map((columns, index) => {
        const known = (columns ?? []).filter(isKnown);
        const rowBox = rowBoxes[index];

        if (!columns || (!known.length && !rowBox)) {
            return null;
        }

        const bounds = union([...known, ...(rowBox ? [rowBox] : [])]);
        const area = known.length ? union(known) : bounds;

        return {
            bounds,
            columns: areSideBySide(known)
                ? columns.map((box) => box && { ...box, y: area.y, height: area.height })
                : columns
        };
    });

    const known = result.filter(isKnown);
    const inOrder = known.every(
        ({ bounds }, i) => !i || bounds.y >= known[i - 1].bounds.y - TOLERANCE
    );

    return inOrder ? result : result.map(() => null);
};

const keyOf = ({ identifier, uuid }: Pick<DotCMSColumnContainer, 'identifier' | 'uuid'>) =>
    `${identifier}#${uuid}`;

const placeColumns = (
    rows: DotPageAssetLayoutRow[],
    boxOfContainer: (container: DotCMSColumnContainer) => LayoutBox | null | undefined
): ColumnBoxes[] =>
    rows.map(({ columns }) =>
        (columns ?? []).map(({ containers }) => {
            const boxes = (containers ?? []).map(boxOfContainer).filter(isKnown);

            return boxes.length ? union(boxes) : null;
        })
    );

/**
 * Finds the rows and columns of a page from the places of its containers. It is all that a page
 * rendered by another application reports, so columns without containers stay unknown.
 *
 * @param rows the rows of the layout
 * @param containers the places the page reports
 * @param sameName gives one name to a container that the layout and the page may call differently,
 * by its identifier or by its path
 * @returns the place of each row, or `null` for one that is not known
 */
export function boundsFromContainers(
    rows: DotPageAssetLayoutRow[],
    containers: DotCMSContainerBound[],
    sameName: (identifier: string) => string = (identifier) => identifier
): (LayoutRowBounds | null)[] {
    const boxes = new Map<string, LayoutBox>();

    for (const { payload, x, y, width, height } of containers) {
        const { container } = (typeof payload === 'string' ? JSON.parse(payload) : payload) ?? {};

        if (container) {
            boxes.set(keyOf({ ...container, identifier: sameName(container.identifier) }), {
                x,
                y,
                width,
                height
            });
        }
    }

    return toRowBounds(
        placeColumns(rows, (container) =>
            boxes.get(keyOf({ ...container, identifier: sameName(container.identifier) }))
        )
    );
}

/** The host a path may start with, as in `//site.com/application/containers/default/`. */
const HOST = /^\/\/[^/]+/;

/**
 * Tells which names mean the same container. The layout may call one by its identifier and the
 * page by its path, with or without the host.
 *
 * @param containers the containers of the page
 */
export function containerNames(
    containers: DotCMSPageAsset['containers'] = {}
): (name: string) => string {
    const names = new Map<string, string>();

    for (const [key, entry] of Object.entries(containers)) {
        const { identifier = key, path } = (entry?.container ?? {}) as Partial<
            Record<'identifier' | 'path', string>
        >;

        for (const name of [key, identifier, path]) {
            if (name) {
                names.set(name.replace(HOST, ''), identifier);
            }
        }
    }

    return (name) => names.get(name.replace(HOST, '')) ?? name;
}

/** The elements beside each other in a parent, without the ones that take no place. */
const shownChildren = (parent: Element) =>
    [...parent.children].filter(({ tagName }) => !NOT_SHOWN.has(tagName));

/**
 * Climbs from an element until its siblings pair up with the parts of the layout: as many siblings
 * as parts, and each part's containers inside its own.
 *
 * @param start an element inside one of the parts
 * @param parts the container elements of each part; a part may have none
 * @returns the element of each part, or `null` when the page is not built that way
 */
const matchSiblings = (start: Element, parts: Element[][]): Element[] | null => {
    for (let element = start; element.parentElement; element = element.parentElement) {
        const siblings = shownChildren(element.parentElement);

        if (
            siblings.length === parts.length &&
            parts.every((part, i) => part.every((container) => siblings[i].contains(container)))
        ) {
            return siblings;
        }
    }

    return null;
};

/**
 * Finds the rows and columns of a page in its document, which the editor can read when dotCMS
 * renders the page itself. It follows the elements of the theme, which also places columns without
 * containers. Where the theme puts other elements in between, it uses the containers instead.
 *
 * It only reads the document.
 *
 * @param doc the document of the page
 * @param rows the rows of the layout
 * @returns the place of each row, or `null` for one that is not known
 */
export function boundsFromDocument(
    doc: Document,
    rows: DotPageAssetLayoutRow[]
): (LayoutRowBounds | null)[] {
    const elements = new Map(
        [...doc.querySelectorAll<HTMLElement>(CONTAINER_SELECTOR)].map((element) => [
            keyOf({
                identifier: element.dataset['dotIdentifier'] ?? '',
                uuid: element.dataset['dotUuid'] ?? ''
            }),
            element
        ])
    );
    const elementsOf = (containers: DotCMSColumnContainer[] = []) =>
        containers.map((container) => elements.get(keyOf(container))).filter(isKnown);
    const containersByRow = rows.map(({ columns }) =>
        (columns ?? []).map(({ containers }) => elementsOf(containers))
    );
    const byContainer = placeColumns(rows, (container) => {
        const element = elements.get(keyOf(container));

        return element && boxOf(element);
    });

    // Only used for rows that nothing else can place, because a wrapper is often wider than its row
    const firstContainer = containersByRow.flat(2)[0];
    const rowElements =
        rows.length > 1 && firstContainer
            ? matchSiblings(
                  firstContainer,
                  containersByRow.map((columns) => columns.flat())
              )
            : null;
    const rowBoxes = rows.map((_, index) => {
        const isPlaced = containersByRow[index].some((column) => column.length);

        return !isPlaced && rowElements ? boxOf(rowElements[index]) : null;
    });

    return toRowBounds(
        rows.map((_, index) => {
            const columns = containersByRow[index];
            const first = columns.flat()[0];

            if (rowBoxes[index] && columns.length === 1) {
                return [rowBoxes[index]];
            }

            const siblings = columns.length > 1 && first ? matchSiblings(first, columns) : null;

            return siblings ? siblings.map(boxOf) : byContainer[index];
        }),
        rowBoxes
    );
}
