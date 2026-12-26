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
        layoutRemove: vi.fn()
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
        selected.set(null);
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
        expect(spectator.queryAll(byTestId('layout-column'))).toHaveLength(1);
    });

    it('should add a row above, between and below the rows', () => {
        expect(buttons('layout-add-row')).toHaveLength(3);

        spectator.click(buttons('layout-add-row')[1]);

        expect(savedRows()).toHaveLength(3);
        expect(savedRows()[1].columns).toEqual([
            expect.objectContaining({ width: 12, containers: [] })
        ]);
    });

    it('should add a column to the selected row', () => {
        spectator.click(byTestId('layout-row-handle'));
        spectator.click(buttons('layout-add-column')[0]);

        expect(widths(savedRows()[0])).toEqual([4, 4, 4]);
    });

    it('should pass on which containers a delete takes away', () => {
        spectator.click(byTestId('layout-column-handle'));
        spectator.click(buttons('layout-delete-column')[0]);

        expect(store.layoutChange).not.toHaveBeenCalled();
        const [rows, removed] = store.layoutRemove.mock.lastCall as [
            DotPageAssetLayoutRow[],
            unknown[]
        ];
        expect(widths(rows[0])).toEqual([4]);
        expect(removed).toEqual([expect.objectContaining({ identifier: 'main', uuid: '1' })]);
    });

    describe('selecting', () => {
        const escape = (target: EventTarget = document.body) =>
            target.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }));

        it('should select a row or a column with its handle, and keep it on a second click', () => {
            spectator.click(byTestId('layout-column-handle'));
            spectator.click(byTestId('layout-column-handle'));
            expect(selected()).toEqual({ row: 0, column: 0 });

            spectator.click(byTestId('layout-row-handle'));
            expect(selected()).toEqual({ row: 0 });
        });

        it('should let the user select another part while a change is being saved', () => {
            store.layoutSaveStatus.set('saving');
            spectator.detectChanges();

            expect(buttons('layout-row-handle')[1].disabled).toBe(false);
        });

        it('should select an empty column to add a container', () => {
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

    it('should keep the toolbar of a tall row in view', () => {
        // jsdom drops `min()` from a style, so this checks what the template is given
        const top = spectator.component['toolbarTop'](box(0, 50, 1200, 3000));

        expect(top).toBe('min(3050px, max(100% - 20px, 70px))');
    });
});
