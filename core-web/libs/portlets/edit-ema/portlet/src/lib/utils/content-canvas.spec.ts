import { DotPageAssetLayoutRow } from '@dotcms/types';

import {
    codeFilesOf,
    columnOf,
    isSameContent,
    PlacedContent,
    placeContent,
    placeInserts,
    placeName
} from './content-canvas';

import { Container } from '../edit-ema-editor/components/ema-page-dropzone/types';
import { ActionPayload } from '../shared/models';

const FRAME = { width: 1000, height: 2000 };

const payloadOf = (inode: string, uuid = '1') =>
    ({
        container: { identifier: 'container', uuid },
        contentlet: { identifier: inode, inode }
    }) as ActionPayload;

/** A container at 100, 100 with one piece of content per height, 20 pixels apart. */
const containerOf = (...heights: number[]): Container => ({
    x: 100,
    y: 100,
    width: 400,
    height: 500,
    payload: '',
    contentlets: heights.map((height, index) => ({
        x: 0,
        y: heights.slice(0, index).reduce((y, previous) => y + previous + 20, 0),
        width: 400,
        height,
        // The page sends it as text
        payload: JSON.stringify(payloadOf(`${index}`)) as unknown as ActionPayload
    }))
});

const placed = (content: Partial<PlacedContent> = {}): PlacedContent => ({
    box: { x: 100, y: 200, width: 400, height: 100 },
    container: 'container#1',
    index: 1,
    before: null,
    after: null,
    ...content
});

describe('content canvas', () => {
    describe('isSameContent', () => {
        it('should tell the same content in two containers apart', () => {
            expect(isSameContent(payloadOf('a'), payloadOf('a'))).toBe(true);
            expect(isSameContent(payloadOf('a'), payloadOf('a', '2'))).toBe(false);
            expect(isSameContent(payloadOf('a'), payloadOf('b'))).toBe(false);
        });

        it('should not take nothing for the same as nothing', () => {
            expect(isSameContent(null, undefined)).toBe(false);
        });
    });

    describe('placeContent', () => {
        const boxOf = (y: number, height: number) => ({ x: 100, y, width: 400, height });

        it('should find what is above and below the content', () => {
            const found = placeContent(boxOf(170, 30), payloadOf('1'), [containerOf(50, 30, 40)]);

            expect(found).toEqual({
                box: boxOf(170, 30),
                container: 'container#1',
                index: 1,
                before: boxOf(100, 50),
                after: boxOf(220, 40)
            });
        });

        it('should not count content beside it, as in a grid', () => {
            const container = containerOf(50, 50);
            container.contentlets[1].y = 0;

            expect(placeContent(boxOf(100, 50), payloadOf('0'), [container]).after).toBeNull();
        });

        it('should still place content the page did not report', () => {
            expect(placeContent(boxOf(0, 10), payloadOf('gone'), [])).toEqual(
                expect.objectContaining({ index: 0, before: null, after: null })
            );
        });
    });

    describe('placeInserts', () => {
        it('should put a button just outside both edges of content on its own', () => {
            const [before, after] = placeInserts(placed(), 1, FRAME);

            expect([before.x, before.y, before.line]).toEqual([300, 194, 199]);
            expect([after.x, after.y, after.line]).toEqual([300, 306, 301]);
            expect([before.gap.height, after.gap.height]).toEqual([0, 0]);
        });

        it('should put it in the middle of the gap to other content, all of which can be clicked', () => {
            const after = { x: 100, y: 340, width: 400, height: 50 };
            const [, insert] = placeInserts(placed({ after }), 1, FRAME);

            expect([insert.y, insert.line]).toEqual([320, 320]);
            expect(insert.gap).toEqual({ x: 100, y: 300, width: 400, height: 40 });
        });

        it('should give one key to the gap that two pieces of content share', () => {
            const [, below] = placeInserts(placed({ index: 0 }), 1, FRAME);
            const [above] = placeInserts(placed({ index: 1 }), 1, FRAME);

            expect(below.key).toBe(above.key);
        });

        it('should follow the zoom, but keep the size of the button', () => {
            const [before] = placeInserts(placed(), 0.5, FRAME);

            expect([before.x, before.y]).toEqual([150, 94]);
        });

        it('should keep the buttons of low content from touching', () => {
            const box = { x: 100, y: 200, width: 400, height: 2 };
            const [before, after] = placeInserts(placed({ box }), 1, FRAME);

            expect(after.y - before.y).toBeGreaterThanOrEqual(27);
        });

        it('should step aside for what is already drawn there', () => {
            const bar = { x: 250, y: 172, width: 100, height: 28 };
            const [before, after] = placeInserts(placed(), 1, FRAME, [bar]);

            expect(before.x).toBe(365);
            expect(after.x).toBe(300);
        });
    });

    describe('placeName', () => {
        const box = { x: 100, y: 200, width: 400, height: 100 };

        it('should be over the content', () => {
            expect(placeName(box, 80, null)).toEqual({ x: 100, y: 180, width: 80, height: 20 });
        });

        it('should stay in view when the top of the content does not', () => {
            expect(placeName({ ...box, y: -50 }, 80, null).y).toBe(0);
        });

        it('should go under the content when the bar of the selected one is in the way', () => {
            const bar = { x: 100, y: 172, width: 200, height: 28 };

            expect(placeName(box, 80, bar).y).toBe(300);
        });
    });

    describe('columnOf', () => {
        const rows = [
            { columns: [{ containers: [{ identifier: '//site/a/', uuid: '1' }] }] },
            {
                columns: [
                    { containers: [] },
                    { containers: [{ identifier: '//site/a/', uuid: '2' }] }
                ]
            }
        ] as unknown as DotPageAssetLayoutRow[];
        const sameName = (identifier: string) => (identifier === 'id-a' ? '//site/a/' : identifier);

        it('should find the column of a container the page knows by another name', () => {
            expect(columnOf(rows, { identifier: 'id-a', uuid: '2' }, sameName)).toEqual({
                row: 1,
                column: 1
            });
        });

        it('should find none for a container outside of the layout', () => {
            expect(columnOf(rows, { identifier: 'id-b', uuid: '1' }, sameName)).toBeNull();
            expect(columnOf(rows, null, sameName)).toBeNull();
        });
    });

    describe('codeFilesOf', () => {
        const file = (inode: string, name: string, folder?: string) => ({ inode, name, folder });

        it('should list a file once, however often the content uses it', () => {
            const files = [file('1', 'a.vtl'), file('2', 'b.vtl'), file('1', 'a.vtl')];

            expect(codeFilesOf(files).map((code) => code.file.name)).toEqual(['a.vtl', 'b.vtl']);
        });

        it('should add the last folder only to files with the same name', () => {
            const files = [
                file('1', 'item.vtl', '/widgets/lifts/'),
                file('2', 'item.vtl', '/widgets/trails/'),
                file('3', 'list.vtl', '/widgets/lifts/')
            ];

            expect(codeFilesOf(files).map(({ folder }) => folder)).toEqual([
                'lifts/',
                'trails/',
                ''
            ]);
        });

        it('should add the whole path when the last folder is the same as well', () => {
            const files = [
                file('1', 'item.vtl', '/snow/lifts/'),
                file('2', 'item.vtl', '/sun/lifts/')
            ];

            expect(codeFilesOf(files).map(({ folder }) => folder)).toEqual([
                '/snow/lifts/',
                '/sun/lifts/'
            ]);
        });

        it('should list nothing for content without files', () => {
            expect(codeFilesOf(null)).toEqual([]);
        });
    });
});
