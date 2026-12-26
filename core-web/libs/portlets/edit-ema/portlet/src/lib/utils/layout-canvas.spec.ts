import { DotPageAssetLayoutRow } from '@dotcms/types';

import { placeRows, rowEdge } from './layout-canvas';

const box = (x: number, y: number, width: number, height: number) => ({ x, y, width, height });
const row = (...columns: [leftOffset: number, width: number][]) =>
    ({
        columns: columns.map(([leftOffset, width]) => ({ leftOffset, width, containers: [{}] }))
    }) as unknown as DotPageAssetLayoutRow;

const PAGE_WIDTH = 1200;

/** An 8 + 4 row of 1000px in the middle of the page, and a full one 20px below it. */
const ROWS = [row([1, 8], [9, 4]), row([1, 12])];
const BOUNDS = [
    { bounds: box(100, 50, 1000, 200), columns: [box(100, 50, 660, 200), box(780, 50, 320, 200)] },
    { bounds: box(100, 270, 1000, 100), columns: [box(100, 270, 1000, 100)] }
];

const place = (rows = ROWS, bounds: Parameters<typeof placeRows>[1] = BOUNDS, zoom = 1) =>
    placeRows(rows, bounds, PAGE_WIDTH, zoom);

describe('placeRows', () => {
    it('should let rows touch, halfway between them', () => {
        const [first, second] = place();

        expect([first.y, first.y + first.height]).toEqual([50, 260]);
        expect([second.y, second.y + second.height]).toEqual([260, 370]);
        expect(rowEdge(BOUNDS, 2)).toBe(370);
    });

    it('should let columns touch, and fill the strip from edge to edge', () => {
        const [{ columns, grid }] = place();
        const [main, side] = columns.map(({ header }) => header);

        expect(grid).toEqual({ x: 100, width: 1000 });
        expect(main.x).toBe(0);
        expect(main.x + main.width).toBe(side.x);
        // The line on the right is the last pixel of the page
        expect(side.x + side.width).toBe(PAGE_WIDTH - 1);
        expect(columns[1].box).toEqual({ ...side, y: 50, height: 210 });
    });

    it.each([0.07, 0.23, 0.93, 1.5])('should use whole pixels that meet at zoom %s', (zoom) => {
        const [first, second] = place(ROWS, BOUNDS, zoom);
        const [main, side] = first.columns.map(({ header }) => header);

        for (const value of [first.y, first.height, main.x, main.width, side.x, side.width]) {
            expect(Number.isInteger(value)).toBe(true);
        }
        expect(first.y + first.height).toBe(second.y);
        expect(main.x + main.width).toBe(side.x);
    });

    it('should leave out a row the page does not report', () => {
        expect(place(ROWS, [null, BOUNDS[1]]).map(({ index }) => index)).toEqual([1]);
    });

    it('should place a column the page does not report from the ones beside it', () => {
        const [first] = place(ROWS, [
            { ...BOUNDS[0], columns: [box(0, 50, 800, 200), null] },
            BOUNDS[1]
        ]);

        expect(first.columns[1].header).toEqual({ x: 800, width: 399 });
    });

    it('should give columns under each other their own place, and headers side by side', () => {
        const stacked = [box(0, 50, 1200, 100), box(0, 150, 1200, 100)];
        const [first] = place(ROWS, [{ ...BOUNDS[0], columns: stacked }, BOUNDS[1]]);

        expect(first.grid).toBeNull();
        expect(first.columns.map((column) => column.box)).toEqual(stacked);
        expect(first.columns.map(({ header }) => header)).toEqual([
            { x: 0, width: 800 },
            { x: 800, width: 399 }
        ]);
    });

    it('should offer empty space where there is some, and an insert point elsewhere', () => {
        const [first] = place([row([3, 4], [7, 4])], [BOUNDS[0]]);

        expect(first.spaces.map(({ index }) => index)).toEqual([0, 2]);
        expect(first.inserts.map(({ index }) => index)).toEqual([1]);
        // It reaches the edges of the page, as the headers do
        expect(first.spaces[0].x).toBe(0);
        expect(first.spaces[1].x + first.spaces[1].width).toBe(PAGE_WIDTH - 1);
    });

    it('should not offer to add a column where none fits', () => {
        const full = row(...Array.from({ length: 12 }, (_, i) => [i + 1, 1] as [number, number]));
        const columns = Array.from({ length: 12 }, (_, i) => box(i * 100, 0, 100, 100));
        const [first] = place([full], [{ bounds: box(0, 0, 1200, 100), columns }]);

        expect(first.inserts).toEqual([]);
        expect(first.spaces).toEqual([]);
    });
});
