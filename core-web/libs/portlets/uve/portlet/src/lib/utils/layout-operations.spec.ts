import { DotPageAssetLayoutColumn, DotPageAssetLayoutRow } from '@dotcms/types';

import {
    addColumn,
    addColumnAt,
    addContainer,
    addRow,
    canAddColumnAt,
    canMoveColumn,
    containersIn,
    deleteColumn,
    deleteRow,
    moveColumn,
    moveContainer,
    moveRow,
    removeContainer,
    resizeColumn
} from './layout-operations';

/** A column described by its position, its width and the containers in it. */
const column = (leftOffset: number, width: number, ...containers: string[]) =>
    ({
        leftOffset,
        width,
        containers: containers.map((identifier) => ({
            identifier,
            uuid: '1',
            historyUUIDs: ['1']
        }))
    }) as DotPageAssetLayoutColumn;

const row = (...columns: DotPageAssetLayoutColumn[]) =>
    ({ identifier: 1, columns }) as DotPageAssetLayoutRow;

/** Each row as `[leftOffset, width, containers]`, to compare whole layouts at a glance. */
const shape = (rows: DotPageAssetLayoutRow[]) =>
    rows.map((r) =>
        r.columns.map((c) => [
            c.leftOffset,
            c.width,
            c.containers.map((container) => container.identifier).join()
        ])
    );

describe('layout operations', () => {
    const header = row(column(1, 12, 'header'));
    const body = row(column(1, 8, 'main'), column(9, 4, 'side'));
    const rows = [header, body];

    it('should never change the rows it receives', () => {
        const before = JSON.stringify(rows);

        addRow(rows, 1);
        deleteRow(rows, 0);
        moveRow(rows, 0, 1);
        addColumn(rows, 1);
        deleteColumn(rows, 1, 0);
        moveColumn([...rows, row()], { row: 1, column: 1 }, { row: 1, column: 0 });
        resizeColumn(rows, 1, 0, 6);
        addContainer(rows, 0, 0, 'new');
        removeContainer(rows, 0, 0, 0);

        expect(JSON.stringify(rows)).toBe(before);
    });

    describe('rows', () => {
        it('should add an empty row with one full-width column at the given place', () => {
            expect(shape(addRow(rows, 1))).toEqual([
                [[1, 12, 'header']],
                [[1, 12, '']],
                [
                    [1, 8, 'main'],
                    [9, 4, 'side']
                ]
            ]);
        });

        it('should move a row with its columns and containers', () => {
            expect(shape(moveRow(rows, 1, 0))).toEqual([
                [
                    [1, 8, 'main'],
                    [9, 4, 'side']
                ],
                [[1, 12, 'header']]
            ]);
        });

        it('should delete a row', () => {
            expect(shape(deleteRow(rows, 0))).toEqual([
                [
                    [1, 8, 'main'],
                    [9, 4, 'side']
                ]
            ]);
        });

        it('should keep the last row', () => {
            expect(deleteRow([header], 0)).toEqual([header]);
        });
    });

    describe('adding a column', () => {
        it('should fill the free space at the end of the row', () => {
            const result = addColumn([row(column(1, 8, 'main'))], 0);

            expect(shape(result)).toEqual([
                [
                    [1, 8, 'main'],
                    [9, 4, '']
                ]
            ]);
        });

        it('should take half of the widest column when the row is full', () => {
            expect(shape(addColumn(rows, 1))[1]).toEqual([
                [1, 4, 'main'],
                [5, 4, ''],
                [9, 4, 'side']
            ]);
        });

        it('should change nothing when twelve columns are already there', () => {
            const full = [row(...Array.from({ length: 12 }, (_, i) => column(i + 1, 1)))];

            expect(addColumn(full, 0)).toEqual(full);
        });
    });

    describe('adding a column at a place', () => {
        const added = (columns: DotPageAssetLayoutColumn[], index: number) =>
            shape(addColumnAt([row(...columns)], 0, index))[0];

        it.each([
            { place: 'before the first column', index: 0, start: 1, width: 2 },
            { place: 'between two columns', index: 1, start: 5, width: 3 },
            { place: 'after the last column', index: 2, start: 10, width: 3 }
        ])('should fill the empty space $place, and only that', ({ index, start, width }) => {
            const columns = [column(3, 2, 'a'), column(8, 2, 'b')];
            const result = added(columns, index);

            expect(result[index]).toEqual([start, width, '']);
            expect(result.filter((_, i) => i !== index)).toEqual(shape([row(...columns)])[0]);
        });

        it('should take half of the column before it when there is no space', () => {
            expect(added(body.columns, 1)).toEqual([
                [1, 4, 'main'],
                [5, 4, ''],
                [9, 4, 'side']
            ]);
        });

        it('should take half of the first column to come before it', () => {
            expect(added(body.columns, 0)).toEqual([
                [1, 4, ''],
                [5, 4, 'main'],
                [9, 4, 'side']
            ]);
        });

        it('should take from the column after it when the one before is too narrow', () => {
            expect(added([column(1, 1, 'a'), column(2, 11, 'b')], 1)).toEqual([
                [1, 1, 'a'],
                [2, 5, ''],
                [7, 6, 'b']
            ]);
        });

        it('should refuse where neither side has room to give', () => {
            const full = [row(...Array.from({ length: 12 }, (_, i) => column(i + 1, 1)))];

            expect(canAddColumnAt(full, 0, 5)).toBe(false);
            expect(addColumnAt(full, 0, 5)).toEqual(full);
        });
    });

    describe('deleting a column', () => {
        it('should leave the other columns where they are', () => {
            expect(shape(deleteColumn(rows, 1, 0))[1]).toEqual([[9, 4, 'side']]);
        });

        it('should delete the row along with its last column', () => {
            expect(shape(deleteColumn(rows, 0, 0))).toEqual([
                [
                    [1, 8, 'main'],
                    [9, 4, 'side']
                ]
            ]);
        });

        it('should leave one empty column when it was the last one of the page', () => {
            expect(shape(deleteColumn([header], 0, 0))).toEqual([[[1, 12, '']]]);
        });
    });

    describe('resizing a column', () => {
        it('should give the space it releases to the next column', () => {
            expect(shape(resizeColumn(rows, 1, 0, 6))[1]).toEqual([
                [1, 6, 'main'],
                [7, 6, 'side']
            ]);
        });

        it('should take the space it needs from the next column', () => {
            expect(shape(resizeColumn(rows, 1, 0, 10))[1]).toEqual([
                [1, 10, 'main'],
                [11, 2, 'side']
            ]);
        });

        it('should use the empty space beside it before shrinking the next column', () => {
            const withGap = [row(column(1, 4, 'main'), column(7, 6, 'side'))];

            expect(shape(resizeColumn(withGap, 0, 0, 6))).toEqual([
                [
                    [1, 6, 'main'],
                    [7, 6, 'side']
                ]
            ]);
        });

        it('should leave empty space after the last column', () => {
            expect(shape(resizeColumn(rows, 1, 1, 2))[1]).toEqual([
                [1, 8, 'main'],
                [9, 2, 'side']
            ]);
        });

        it.each([
            [0, 1],
            [20, 11]
        ])(
            'should stay in the twelve-column grid and keep the next column (%i)',
            (asked, expected) => {
                const [main, side] = resizeColumn(rows, 1, 0, asked)[1].columns;

                expect(main.width).toBe(expected);
                expect(side.width).toBeGreaterThanOrEqual(1);
                expect(side.leftOffset + side.width).toBe(13);
            }
        );
    });

    describe('moving a column', () => {
        it('should swap places inside its row', () => {
            const result = moveColumn(rows, { row: 1, column: 1 }, { row: 1, column: 0 });

            expect(shape(result)[1]).toEqual([
                [1, 4, 'side'],
                [5, 8, 'main']
            ]);
        });

        it('should take its containers to a row with enough room', () => {
            const target = row(column(1, 6, 'half'));
            const result = moveColumn([target, body], { row: 1, column: 1 }, { row: 0, column: 1 });

            expect(shape(result)).toEqual([
                [
                    [1, 6, 'half'],
                    [7, 4, 'side']
                ],
                [[1, 8, 'main']]
            ]);
        });

        it('should remove a row left without columns', () => {
            const half = row(column(1, 6, 'half'));
            const result = moveColumn(
                [half, row(column(1, 6, 'only'))],
                { row: 1, column: 0 },
                { row: 0, column: 1 }
            );

            expect(shape(result)).toEqual([
                [
                    [1, 6, 'half'],
                    [7, 6, 'only']
                ]
            ]);
        });

        it('should refuse a row without enough room', () => {
            const from = { row: 1, column: 1 };

            expect(canMoveColumn(rows, from, 0)).toBe(false);
            expect(moveColumn(rows, from, { row: 0, column: 1 })).toEqual(rows);
        });
    });

    describe('containers', () => {
        it('should add a container marked as new, so the server gives it its own instance', () => {
            const [added] = addContainer(rows, 0, 0, 'extra')[0].columns[0].containers.slice(-1);

            expect(added).toEqual({ identifier: 'extra', uuid: '-1', historyUUIDs: [] });
        });

        it('should remove only the chosen container', () => {
            const twice = [row(column(1, 12, 'first', 'second'))];

            expect(shape(removeContainer(twice, 0, 0, 0))).toEqual([[[1, 12, 'second']]]);
        });

        it('should move a container within its column, and keep which instance it is', () => {
            const [first, second] = ['1', '2'].map((uuid) => ({
                identifier: 'same',
                uuid,
                historyUUIDs: [uuid]
            }));
            const both = [row({ ...column(1, 12), containers: [first, second] })];

            expect(
                moveContainer(both, { row: 0, column: 0 }, 0, 1)[0].columns[0].containers
            ).toEqual([second, first]);
        });

        it('should list the containers a row or a column holds, to count what a delete affects', () => {
            expect(containersIn(rows, { row: 1 }).map((c) => c.identifier)).toEqual([
                'main',
                'side'
            ]);
            expect(containersIn(rows, { row: 1, column: 1 }).map((c) => c.identifier)).toEqual([
                'side'
            ]);
        });
    });

    it('should keep names, classes and container instances through every move', () => {
        const named = {
            ...body,
            styleClass: 'wide',
            metadata: { name: 'Body' },
            columns: body.columns.map((c) => ({ ...c, metadata: { name: 'Column' } }))
        };

        const [moved] = resizeColumn(moveRow([header, named], 1, 0), 0, 0, 6);

        expect(moved.metadata).toEqual({ name: 'Body' });
        expect(moved.styleClass).toBe('wide');
        expect(moved.columns.map((c) => c.metadata)).toEqual([
            { name: 'Column' },
            { name: 'Column' }
        ]);
        expect(moved.columns[0].containers[0].uuid).toBe('1');
    });
});
