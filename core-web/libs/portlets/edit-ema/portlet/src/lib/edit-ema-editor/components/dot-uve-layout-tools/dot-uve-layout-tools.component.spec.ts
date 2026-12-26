import {
    byTestId,
    createComponentFactory,
    mockProvider,
    Spectator
} from '@openng/spectator/vitest';
import { vi } from 'vitest';

import { signal } from '@angular/core';

import { DotMessageService } from '@dotcms/data-access';
import { DotPageAssetLayoutRow } from '@dotcms/types';

import { DotUveLayoutToolsComponent } from './dot-uve-layout-tools.component';

import { UVEStore } from '../../../store/dot-uve.store';
import { LayoutTarget } from '../../../utils/layout-operations';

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
        layoutChange: vi.fn(),
        editorContentArea: signal(null),
        $viewZoomFactor: signal(1),
        $viewFrameSize: signal({ width: 1200, height: 800 })
    };

    const createComponent = createComponentFactory({
        component: DotUveLayoutToolsComponent,
        providers: [
            { provide: UVEStore, useValue: store },
            mockProvider(DotMessageService, { get: vi.fn((key: string) => key) })
        ]
    });

    const buttons = (id: string) =>
        spectator.queryAll(`[data-testid="${id}"] button`) as HTMLButtonElement[];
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

    it('should show the columns of the row the user works on, and of no other', () => {
        expect(spectator.queryAll(byTestId('layout-column'))).toHaveLength(0);

        spectator.click(buttons('layout-row-handle')[0]);
        expect(spectator.queryAll(byTestId('layout-column-header'))).toHaveLength(2);
        expect(spectator.query(byTestId('layout-row-outline'))).not.toBeNull();

        // Only one outline at a time: the column's replaces the row's
        spectator.click(buttons('layout-column-handle')[0]);
        expect(spectator.query(byTestId('layout-row-outline'))).toBeNull();
        expect(spectator.queryAll('[data-selected="true"]')).toHaveLength(1);
    });

    it('should scale where the controls are with the page, but not their size', () => {
        store.$viewZoomFactor.set(0.5);
        store.$viewFrameSize.set({ width: 600, height: 400 });
        spectator.detectChanges();

        const [, second] = spectator.queryAll(byTestId('layout-row')) as HTMLElement[];
        expect([second.style.top, second.style.height]).toEqual(['50px', '50px']);
    });

    it('should keep the row bar within the frame of a page that scrolls in it', () => {
        store.$viewFrameSize.set({ width: 1200, height: 150 });
        spectator.detectChanges();

        const [, second] = spectator.queryAll(byTestId('layout-row')) as HTMLElement[];
        expect(second.style.height).toBe('50px');
        expect(buttons('layout-add-row')).toHaveLength(2);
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

            spectator.dispatchFakeEvent(byTestId('layout-column-strip'), 'pointerleave');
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

        it('should select an empty column to add a container', () => {
            spectator.click(buttons('layout-row-handle')[1]);
            spectator.click(buttons('layout-add-container')[0]);

            expect(selected()).toEqual({ row: 1, column: 0 });
        });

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
