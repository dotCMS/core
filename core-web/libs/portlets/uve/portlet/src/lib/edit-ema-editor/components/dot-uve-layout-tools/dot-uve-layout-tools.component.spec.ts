import {
    byTestId,
    createComponentFactory,
    mockProvider,
    Spectator
} from '@openng/spectator/vitest';
import { of } from 'rxjs';
import { vi } from 'vitest';

import { signal } from '@angular/core';

import { Popover } from 'primeng/popover';

import { DotContainersService, DotMessageService } from '@dotcms/data-access';
import { DotPageAssetLayoutRow } from '@dotcms/types';

import { DotUveLayoutToolsComponent } from './dot-uve-layout-tools.component';

import { UVEStore } from '../../../store/dot-uve.store';
import { LayoutTarget } from '../../../utils/layout-operations';
import { DotUveContainerSelectComponent } from '../dot-uve-container-select/dot-uve-container-select.component';

const box = (x: number, y: number, width: number, height: number) => ({ x, y, width, height });

const ROWS = [
    {
        identifier: 1,
        columns: [
            { leftOffset: 1, width: 8, containers: [{ identifier: 'main', uuid: '1' }] },
            { leftOffset: 9, width: 4, containers: [{ identifier: 'side', uuid: '1' }] }
        ]
    },
    {
        identifier: 2,
        columns: [{ leftOffset: 1, width: 12, containers: [] }]
    }
] as unknown as DotPageAssetLayoutRow[];

/** Twelve grid columns of 100px. */
const BOUNDS = [
    { bounds: box(0, 0, 1200, 100), columns: [box(0, 0, 800, 100), box(800, 0, 400, 100)] },
    { bounds: box(0, 100, 1200, 100), columns: [box(0, 100, 1200, 100)] }
];

describe('DotUveLayoutToolsComponent', () => {
    let spectator: Spectator<DotUveLayoutToolsComponent>;

    const selected = signal<LayoutTarget | null>(null);
    const store = {
        $layoutItem: selected,
        layoutSelect: vi.fn((target: LayoutTarget | null) => selected.set(target)),
        pageAsset: signal({ layout: { body: { rows: ROWS } } }),
        editorCanEditLayout: signal(true),
        layoutSaveStatus: signal<string>('idle'),
        $layoutIsBusy: (): boolean => store.layoutSaveStatus() === 'saving',
        layoutChange: vi.fn(),
        editorContentArea: signal(null),
        $viewZoomFactor: signal(1),
        $viewFrameSize: signal({ width: 1200, height: 800 })
    };

    const createComponent = createComponentFactory({
        component: DotUveLayoutToolsComponent,
        providers: [
            { provide: UVEStore, useValue: store },
            mockProvider(DotContainersService, { getFiltered: vi.fn(() => of([])) }),
            mockProvider(DotMessageService, { get: vi.fn((key: string) => key) })
        ]
    });

    const buttons = (id: string) =>
        spectator.queryAll(`[data-testid="${id}"] button`) as HTMLButtonElement[];
    const outline = () => spectator.query<HTMLElement>(byTestId('layout-outline'));
    const moves = () => spectator.queryAll<HTMLButtonElement>(byTestId('layout-move'));
    const savedRows = () => store.layoutChange.mock.lastCall?.[0] as DotPageAssetLayoutRow[];
    const widths = (row: DotPageAssetLayoutRow) => row.columns.map((column) => column.width);

    beforeEach(() => {
        vi.clearAllMocks();
        store.editorCanEditLayout.set(true);
        store.layoutSaveStatus.set('idle');
        store.$viewZoomFactor.set(1);
        store.$viewFrameSize.set({ width: 1200, height: 800 });
        selected.set(null);
        store.pageAsset.set({ layout: { body: { rows: ROWS } } });
        spectator = createComponent({ props: { bounds: BOUNDS } as never });
    });

    it('should show nothing when the layout cannot be edited', () => {
        store.editorCanEditLayout.set(false);
        spectator.detectChanges();

        expect(spectator.query(byTestId('layout-tools'))).toBeNull();
    });

    it('should leave out controls for places the page does not report', () => {
        spectator.setInput('bounds', [
            { bounds: BOUNDS[0].bounds, columns: [BOUNDS[0].columns[0], null] },
            null
        ] as never);

        expect(spectator.queryAll(byTestId('layout-row'))).toHaveLength(1);
    });

    it('should point out an empty row that is too low to see, until it is selected', () => {
        const emptyRows = () => spectator.queryAll<HTMLElement>(byTestId('layout-empty-row'));
        expect(emptyRows()).toHaveLength(0);

        spectator.setInput('bounds', [
            BOUNDS[0],
            { bounds: box(0, 100, 1200, 2), columns: [box(0, 100, 1200, 2)] }
        ] as never);
        expect(emptyRows()).toHaveLength(1);
        expect(emptyRows()[0].style.top).toBe('100px');

        spectator.click(buttons('layout-empty-row')[0]);
        expect(store.layoutSelect).toHaveBeenCalledWith({ row: 1, column: 0 });
        expect(emptyRows()).toHaveLength(0);
    });

    it('should point out an empty row the page does not report', () => {
        spectator.setInput('bounds', [BOUNDS[0], null] as never);

        expect(spectator.queryAll(byTestId('layout-empty-row'))).toHaveLength(1);
    });

    it('should show the columns of the row the user works on, and of no other', () => {
        expect(spectator.queryAll(byTestId('layout-column'))).toHaveLength(0);

        spectator.click(buttons('layout-row-handle')[0]);
        expect(spectator.queryAll(byTestId('layout-column-header'))).toHaveLength(2);
        expect(outline()?.dataset['of']).toBe('row');

        // Only one outline at a time: the column's replaces the row's
        spectator.click(buttons('layout-column-handle')[0]);
        expect(spectator.queryAll(byTestId('layout-outline'))).toHaveLength(1);
        expect(outline()?.dataset['of']).toBe('column');
        expect(spectator.queryAll('[data-selected="true"]')).toHaveLength(1);
    });

    it('should scale where the controls are with the page, but not their size', () => {
        store.$viewZoomFactor.set(0.5);
        store.$viewFrameSize.set({ width: 600, height: 400 });
        spectator.detectChanges();

        const [, second] = spectator.queryAll(byTestId('layout-row')) as HTMLElement[];
        expect([second.style.top, second.style.height]).toEqual(['50px', '51px']);
    });

    it('should keep the row bar within the frame of a page that scrolls in it', () => {
        store.$viewFrameSize.set({ width: 1200, height: 150 });
        spectator.detectChanges();

        const [, second] = spectator.queryAll(byTestId('layout-row')) as HTMLElement[];
        expect(second.style.height).toBe('51px');
        expect(buttons('layout-add-row')).toHaveLength(2);
    });

    it('should draw one line around the strip and what is selected under it', () => {
        const place = () => {
            const { left, top, width, height } = outline()?.style ?? {};

            return [left, top, width, height];
        };

        spectator.click(buttons('layout-row-handle')[0]);
        expect(place()).toEqual(['0px', '0px', '1200px', '129px']);

        spectator.click(buttons('layout-column-handle')[1]);
        expect(place()).toEqual(['800px', '0px', '400px', '129px']);
    });

    it('should show as much of the name and width of a column as fits', () => {
        const labels = () =>
            spectator
                .queryAll(byTestId('layout-column-label'))
                .map((label) =>
                    [...label.children].map((part) => part.textContent?.trim()).join(' ')
                );

        spectator.click(buttons('layout-row-handle')[0]);
        expect(labels()).toEqual(['uve.layout.column 8/12', 'uve.layout.column 4/12']);

        store.$viewZoomFactor.set(0.2);
        store.$viewFrameSize.set({ width: 240, height: 160 });
        spectator.detectChanges();
        expect(labels()).toEqual(['8/12', '4/12']);
    });

    describe('moving with arrows', () => {
        const identifiers = () => savedRows().map(({ identifier }) => identifier);

        it('should move the selected row, but not past the ends', () => {
            expect(moves()).toHaveLength(0);

            spectator.click(buttons('layout-row-handle')[0]);
            const [up, down] = moves();
            expect(up).toHaveAttribute('aria-disabled', 'true');
            spectator.click(up);
            expect(store.layoutChange).not.toHaveBeenCalled();

            spectator.click(down);
            expect(identifiers()).toEqual([2, 1]);
            expect(store.layoutChange.mock.lastCall?.[1]).toEqual({ row: 1 });
        });

        it('should keep the same arrows, and so the focus, while the row moves', () => {
            spectator.click(buttons('layout-row-handle')[0]);
            const [, down] = moves();

            selected.set({ row: 1 });
            spectator.detectChanges();

            expect(moves()[1]).toBe(down);
        });

        it('should move the selected column in its row', () => {
            spectator.click(buttons('layout-row-handle')[0]);
            spectator.click(buttons('layout-column-handle')[0]);
            const [left, right] = moves();
            expect(left).toHaveAttribute('aria-disabled', 'true');

            spectator.click(right);
            expect(widths(savedRows()[0])).toEqual([4, 8]);
            expect(store.layoutChange.mock.lastCall?.[1]).toEqual({ row: 0, column: 1 });
        });

        it('should stay as they are while the page still shows the old order', () => {
            spectator.click(buttons('layout-row-handle')[0]);
            const [, down] = moves();

            // The page reports no places for rows that are not in its order
            store.layoutSaveStatus.set('saving');
            store.pageAsset.set({ layout: { body: { rows: [...ROWS].reverse() } } });
            selected.set({ row: 1 });
            spectator.setInput('bounds', [null, null] as never);
            expect(moves()[1]).toBe(down);
            expect(outline()?.parentElement?.style.top).toBe('-29px');

            store.layoutSaveStatus.set('saved');
            spectator.setInput(
                'bounds',
                BOUNDS.map((row) => ({ ...row, columns: [row.bounds] })) as never
            );
            expect(moves()[1]).toBe(down);
            expect(outline()?.parentElement?.style.top).toBe('71px');
        });

        it('should offer none for the only column of a row', () => {
            spectator.click(buttons('layout-row-handle')[1]);
            spectator.click(buttons('layout-column-handle')[0]);

            expect(moves()).toHaveLength(0);
        });

        it('should wait while a change is being saved', () => {
            spectator.click(buttons('layout-row-handle')[0]);
            store.layoutSaveStatus.set('saving');
            spectator.detectChanges();

            spectator.click(moves()[1]);
            expect(store.layoutChange).not.toHaveBeenCalled();
        });

        it('should give a low row room for them', () => {
            store.$viewZoomFactor.set(0.5);
            store.$viewFrameSize.set({ width: 600, height: 400 });
            spectator.click(buttons('layout-row-handle')[0]);

            const [first, second] = spectator.queryAll(byTestId('layout-row')) as HTMLElement[];
            expect(first.style.height).toBe('66px');
            // The cell after it starts later, so that it can still be clicked
            expect([second.style.top, second.style.height]).toEqual(['65px', '36px']);
            expect(moves()).toHaveLength(2);
        });
    });

    it('should not let a drag of a handle move anything', () => {
        const [handle] = buttons('layout-row-handle');
        handle.dispatchEvent(new MouseEvent('pointerdown', { clientY: 10, bubbles: true }));
        document.dispatchEvent(new MouseEvent('pointermove', { clientY: 180 }));
        document.dispatchEvent(new MouseEvent('pointerup', { clientY: 180 }));

        expect(store.layoutChange).not.toHaveBeenCalled();
    });

    it('should show where a row can be added between low rows only beside the selected one', () => {
        const shown = () =>
            spectator
                .queryAll(byTestId('layout-add-row'))
                .map((button) => button.getAttribute('data-shown'));
        expect(shown()).toEqual(['true', 'true', 'true']);

        store.$viewZoomFactor.set(0.4);
        store.$viewFrameSize.set({ width: 480, height: 320 });
        spectator.detectChanges();
        expect(shown()).toEqual(['false', 'false', 'false']);

        spectator.click(buttons('layout-row-handle')[1]);
        expect(shown()).toEqual(['false', 'true', 'true']);
    });

    it('should add a row above, between and below the rows', () => {
        expect(buttons('layout-add-row')).toHaveLength(3);

        spectator.click(buttons('layout-add-row')[1]);

        expect(savedRows()).toHaveLength(3);
        expect(savedRows()[1].columns).toEqual([
            expect.objectContaining({ width: 12, containers: [] })
        ]);
    });

    it('should add a column between two headers, and select it', () => {
        spectator.click(buttons('layout-row-handle')[0]);
        spectator.click(buttons('layout-insert-column')[1]);

        expect(widths(savedRows()[0])).toEqual([4, 4, 4]);
        expect(store.layoutChange.mock.lastCall?.[1]).toEqual({ row: 0, column: 1 });
    });

    describe('where a column can be added', () => {
        const shown = () =>
            spectator
                .queryAll(byTestId('layout-insert-column'))
                .map((insert) => insert.getAttribute('data-shown'));

        beforeEach(() => spectator.click(buttons('layout-row-handle')[0]));

        it('should show on both sides of the header under the pointer', () => {
            expect(shown()).toEqual(['false', 'false', 'false']);

            const [, second] = spectator.queryAll(byTestId('layout-column-header'));
            spectator.dispatchFakeEvent(second, 'pointerenter');
            expect(shown()).toEqual(['false', 'true', 'true']);

            spectator.dispatchFakeEvent(byTestId('layout-open-row'), 'pointerleave');
            expect(shown()).toEqual(['false', 'false', 'false']);
        });

        it('should stay on both sides of the selected column', () => {
            spectator.click(buttons('layout-column-handle')[0]);

            expect(shown()).toEqual(['true', 'true', 'false']);
        });

        it('should let the pointer through to the headers while it does not show', () => {
            expect(buttons('layout-insert-column')[0]).toHaveClass('pointer-events-none');
        });
    });

    it('should add a column in the empty space of a row', () => {
        const [first, ...rest] = ROWS;
        store.pageAsset.set({
            layout: { body: { rows: [{ ...first, columns: [first.columns[1]] }, ...rest] } }
        });
        spectator.setInput('bounds', [
            { ...BOUNDS[0], columns: [BOUNDS[0].columns[1]] },
            BOUNDS[1]
        ] as never);
        spectator.click(buttons('layout-row-handle')[0]);
        spectator.click(buttons('layout-space')[0]);

        expect(widths(savedRows()[0])).toEqual([8, 4]);
    });

    describe('selecting', () => {
        const escape = (target: EventTarget = document.body) =>
            target.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }));

        it('should select a row or a column with its handle, and keep it on a second click', () => {
            spectator.click(buttons('layout-row-handle')[0]);
            spectator.click(buttons('layout-column-handle')[0]);
            spectator.click(buttons('layout-column-handle')[0]);
            expect(selected()).toEqual({ row: 0, column: 0 });

            spectator.click(buttons('layout-row-handle')[0]);
            expect(selected()).toEqual({ row: 0 });
        });

        it('should take the focus from the page, so that Escape is heard', () => {
            const page = document.body.appendChild(document.createElement('iframe'));
            page.focus();
            expect(document.activeElement).toBe(page);

            spectator.dispatchMouseEvent(buttons('layout-row-handle')[0], 'pointerdown');
            expect(document.activeElement).toBe(document.body);
            page.remove();
        });

        it('should let the user select another part while a change is being saved', () => {
            store.layoutSaveStatus.set('saving');
            spectator.detectChanges();

            expect(buttons('layout-row-handle')[1].disabled).toBe(false);
        });

        it.each([{ row: 1 }, { row: 1, column: 0 }])(
            'should add the chosen container to an empty column, with %o selected',
            (target) => {
                selected.set(target);
                spectator.detectChanges();
                spectator.click(buttons('layout-add-container')[0]);

                // The list opens at the button, so the page must stay where it is
                expect(spectator.query(Popover)?.overlayVisible).toBe(true);
                expect(store.layoutSelect).not.toHaveBeenCalled();

                spectator.triggerEventHandler(
                    DotUveContainerSelectComponent,
                    'containerChosen',
                    'news'
                );

                expect(savedRows()[1].columns[0].containers).toEqual([
                    expect.objectContaining({ identifier: 'news' })
                ]);
                expect(store.layoutChange.mock.lastCall?.[1]).toEqual({ row: 1, column: 0 });
            }
        );

        it('should select nothing on Escape, but not when a field uses the key', () => {
            const field = document.body.appendChild(document.createElement('input'));
            selected.set({ row: 0 });

            escape(field);
            expect(selected()).toEqual({ row: 0 });

            escape();
            expect(selected()).toBeNull();
            field.remove();
        });

        it('should select a new row', () => {
            spectator.click(buttons('layout-add-row')[1]);

            expect(store.layoutChange.mock.lastCall?.[1]).toEqual({ row: 1 });
        });
    });

    describe('resizing', () => {
        const edge = () => spectator.queryAll(byTestId('layout-resize'))[0];
        const pointer = (type: string, clientX: number, target: EventTarget = document) => {
            target.dispatchEvent(new MouseEvent(type, { clientX, bubbles: true }));
            spectator.detectChanges();
        };

        beforeEach(() => spectator.click(buttons('layout-row-handle')[0]));

        it('should follow the grid with a guide, and save once when released', () => {
            pointer('pointerdown', 800, edge());
            pointer('pointermove', 640);

            expect(spectator.query(byTestId('layout-resize-guide'))).not.toBeNull();
            expect(store.layoutChange).not.toHaveBeenCalled();

            pointer('pointerup', 640);

            expect(store.layoutChange).toHaveBeenCalledTimes(1);
            expect(widths(savedRows()[0])).toEqual([6, 6]);
            expect(spectator.query(byTestId('layout-resize-guide'))).toBeNull();
        });

        it('should offer the last edge of a row only with its own column', () => {
            const edges = () => spectator.queryAll(byTestId('layout-resize'));
            expect(edges()).toHaveLength(1);

            spectator.click(buttons('layout-column-handle')[1]);
            expect(edges()).toHaveLength(2);
        });

        it('should save nothing when the width did not change', () => {
            pointer('pointerdown', 800, edge());
            pointer('pointermove', 810);
            pointer('pointerup', 810);

            expect(store.layoutChange).not.toHaveBeenCalled();
        });

        it('should give up with Escape', () => {
            pointer('pointerdown', 800, edge());
            pointer('pointermove', 600);
            document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }));
            pointer('pointerup', 600);

            expect(store.layoutChange).not.toHaveBeenCalled();
        });
    });

    it('should wait while a change is being saved', () => {
        store.layoutSaveStatus.set('saving');
        spectator.detectChanges();

        expect(buttons('layout-add-row').every((button) => button.disabled)).toBe(true);
    });

    it('should let clicks through to the content outside its own controls', () => {
        expect(spectator.query(byTestId('layout-tools'))).toHaveClass('pointer-events-none');
    });
});
