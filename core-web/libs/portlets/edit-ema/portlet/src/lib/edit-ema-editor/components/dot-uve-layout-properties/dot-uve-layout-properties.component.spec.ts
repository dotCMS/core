import {
    byTestId,
    createComponentFactory,
    mockProvider,
    Spectator
} from '@openng/spectator/vitest';
import { MockComponent } from 'ng-mocks';
import { vi } from 'vitest';

import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { signal } from '@angular/core';

import { Table } from 'primeng/table';

import { DotMessageService } from '@dotcms/data-access';
import { DotPageAssetLayoutRow } from '@dotcms/types';

import { DotUveLayoutPropertiesComponent } from './dot-uve-layout-properties.component';

import { UVEStore } from '../../../store/dot-uve.store';
import { LayoutTarget } from '../../../utils/layout-operations';
import { DotUveContainerSelectComponent } from '../dot-uve-container-select/dot-uve-container-select.component';

const CONTAINER = { identifier: 'main', uuid: '1', historyUUIDs: ['1'] };

/** A row with one column that takes the left half, and room beside it. */
const ROWS = [
    {
        identifier: 1,
        styleClass: 'wide',
        metadata: { name: 'Hero' },
        columns: [
            {
                leftOffset: 1,
                left: 0,
                width: 6,
                widthPercent: 50,
                preview: false,
                styleClass: 'a b',
                containers: [CONTAINER]
            }
        ]
    }
] as unknown as DotPageAssetLayoutRow[];

describe('DotUveLayoutPropertiesComponent', () => {
    let spectator: Spectator<DotUveLayoutPropertiesComponent>;

    const page = (rows = ROWS) => ({
        layout: { body: { rows } },
        containers: { main: { container: { title: 'Main' } } }
    });
    const store = {
        pageAsset: signal(page()),
        $layoutItem: signal<LayoutTarget | null>(null),
        layoutSaveStatus: signal('idle'),
        layoutUndone: signal(0),
        layoutEdit: vi.fn(),
        layoutRemove: vi.fn(),
        layoutSelect: vi.fn(),
        setEditPanelOpen: vi.fn()
    };

    const createComponent = createComponentFactory({
        component: DotUveLayoutPropertiesComponent,
        overrideComponents: [
            [
                DotUveLayoutPropertiesComponent,
                {
                    remove: { imports: [DotUveContainerSelectComponent] },
                    add: { imports: [MockComponent(DotUveContainerSelectComponent)] }
                }
            ]
        ],
        providers: [
            provideHttpClient(),
            provideHttpClientTesting(),
            { provide: UVEStore, useValue: store },
            mockProvider(DotMessageService, { get: vi.fn((key: string) => key) })
        ]
    });

    const open = (target: LayoutTarget) => {
        store.$layoutItem.set(target);
        spectator = createComponent();
        spectator.detectChanges();
    };
    const field = (name: string) =>
        spectator.query(`#layout-properties-${name}`) as HTMLInputElement;
    /** What the first row is after the last change. */
    const edited = () => {
        const edit = store.layoutEdit.mock.lastCall?.[0] as (
            rows: DotPageAssetLayoutRow[]
        ) => DotPageAssetLayoutRow[];

        return edit(ROWS)[0];
    };
    const type = (name: string, value: string) => {
        spectator.typeInElement(value, field(name));
    };
    const step = (name: 'width' | 'space', value: number) => {
        spectator.component['$values'].update((values) => ({ ...values, [name]: value }));
        spectator.triggerEventHandler(`[data-testid="layout-properties-${name}"]`, 'onInput', {
            value
        });
    };

    beforeEach(() => {
        vi.useFakeTimers();
        vi.clearAllMocks();
        store.pageAsset.set(page());
        store.layoutUndone.set(0);
    });

    afterEach(() => vi.useRealTimers());

    it('should offer only a name and style classes for a row', () => {
        open({ row: 0 });

        expect(field('name').value).toBe('Hero');
        expect(field('classes')).not.toBeNull();
        expect(field('width')).toBeNull();
        expect(spectator.component['$values']().classes).toEqual(['wide']);
    });

    it('should show a column as it is', () => {
        open({ row: 0, column: 0 });

        expect(field('width').value).toBe('6');
        expect(field('space').value).toBe('0');
        expect(spectator.query(byTestId('layout-properties-container'))).toHaveText('Main');
    });

    it('should follow the selection', () => {
        open({ row: 0, column: 0 });
        store.$layoutItem.set({ row: 0 });
        spectator.detectChanges();

        expect(field('width')).toBeNull();
        expect(field('name').value).toBe('Hero');
    });

    it('should save a name when the user leaves the field, and keep the rest', () => {
        open({ row: 0 });
        type('name', 'Banner');
        expect(store.layoutEdit).not.toHaveBeenCalled();

        spectator.blur(field('name'));

        expect(store.layoutEdit).toHaveBeenCalledOnce();
        expect(edited()).toMatchObject({ styleClass: 'wide', metadata: { name: 'Banner' } });
    });

    it('should save a name on the row it was typed for when the user selects another part', () => {
        open({ row: 0 });
        type('name', 'Banner');
        store.$layoutItem.set({ row: 0, column: 0 });
        spectator.detectChanges();

        expect(store.layoutEdit).toHaveBeenCalledOnce();
        expect(edited().metadata).toEqual({ name: 'Banner' });
        expect(field('name').value).toBe('');
    });

    it('should change nothing when the user types what was there', () => {
        open({ row: 0 });
        type('name', 'Hero');
        spectator.blur(field('name'));

        expect(store.layoutEdit.mock.lastCall?.[0](ROWS)).toBe(ROWS);
    });

    it('should save the steps of a width once', () => {
        open({ row: 0, column: 0 });
        step('width', 7);
        vi.advanceTimersByTime(300);
        step('width', 8);
        vi.advanceTimersByTime(300);
        expect(store.layoutEdit).not.toHaveBeenCalled();

        vi.advanceTimersByTime(300);

        expect(store.layoutEdit).toHaveBeenCalledOnce();
        expect(edited().columns[0]).toMatchObject({
            width: 8,
            styleClass: 'a b',
            containers: [CONTAINER]
        });
    });

    it('should save a width on the column it was typed for when the user selects another part', () => {
        open({ row: 0, column: 0 });
        step('width', 8);
        store.$layoutItem.set({ row: 0 });
        spectator.detectChanges();
        vi.runAllTimers();

        expect(edited().columns[0].width).toBe(8);
    });

    it('should not lose a width that waits when the panel closes', () => {
        open({ row: 0, column: 0 });
        step('width', 8);
        spectator.fixture.destroy();

        expect(edited().columns[0].width).toBe(8);
    });

    it('should not go past the room in the row', () => {
        open({ row: 0, column: 0 });
        step('width', 20);
        vi.runAllTimers();

        expect(edited().columns[0].width).toBe(12);
    });

    it('should keep what the user types while an earlier change shows', () => {
        open({ row: 0 });
        type('name', 'Banner');
        store.pageAsset.set(page([{ ...ROWS[0], styleClass: 'narrow' }]));
        spectator.detectChanges();

        expect(field('name').value).toBe('Banner');
        expect(spectator.component['$values']().classes).toEqual(['narrow']);
    });

    it('should go back to what the page shows when a change is called off', () => {
        open({ row: 0 });
        type('name', 'Banner');
        store.layoutUndone.set(1);
        spectator.detectChanges();

        expect(field('name').value).toBe('Hero');
    });

    it('should add a container', () => {
        open({ row: 0, column: 0 });
        spectator.triggerEventHandler(DotUveContainerSelectComponent, 'containerChosen', 'extra');

        expect(edited().columns[0].containers).toEqual([
            CONTAINER,
            { identifier: 'extra', uuid: '-1', historyUUIDs: [] }
        ]);
    });

    it('should say which container a removal takes out', () => {
        open({ row: 0, column: 0 });
        spectator.click('[data-testid="layout-properties-remove-container"] button');

        const [[rows, removed]] = store.layoutRemove.mock.calls;
        expect(rows[0].columns[0].containers).toEqual([]);
        expect(removed).toEqual([CONTAINER]);
    });

    describe('the order of the containers', () => {
        const COPY = { identifier: 'main', uuid: '2', historyUUIDs: ['2'] };
        const two = [
            {
                ...ROWS[0],
                columns: [{ ...ROWS[0].columns[0], containers: [CONTAINER, COPY] }]
            }
        ] as unknown as DotPageAssetLayoutRow[];
        const handles = () => spectator.queryAll(byTestId('layout-properties-container-handle'));
        const contents = () =>
            spectator
                .queryAll(byTestId('layout-properties-container-content'))
                .map((element) => element.textContent?.trim());
        const reordered = () => store.layoutEdit.mock.lastCall?.[0](two)[0].columns[0].containers;

        beforeEach(() => {
            store.pageAsset.set({
                layout: { body: { rows: two } },
                containers: {
                    main: {
                        container: { title: 'Main' },
                        contentlets: {
                            'uuid-1': [{ title: 'News' }, { title: 'Events' }],
                            'uuid-2': [{ title: 'Offer' }]
                        }
                    }
                }
            } as never);
            open({ row: 0, column: 0 });
        });

        it('should tell copies of the same container apart by their content', () => {
            expect(contents()).toEqual(['News, Events', 'Offer']);
        });

        it('should save the place a container was dragged to, as the same instance', () => {
            spectator.triggerEventHandler(Table, 'onRowReorder', { dragIndex: 0, dropIndex: 1 });

            expect(reordered()).toEqual([COPY, CONTAINER]);
        });

        it('should mark the drag as one of the editor, not a file dropped on the page', () => {
            const setData = vi.fn();
            const event = Object.assign(new Event('dragstart'), { dataTransfer: { setData } });
            spectator.query(byTestId('layout-properties-container'))?.dispatchEvent(event);

            expect(setData).toHaveBeenCalledWith('dotcms/item', 'container');
        });

        it('should save nothing when it was dropped where it was', () => {
            spectator.triggerEventHandler(Table, 'onRowReorder', { dragIndex: 1, dropIndex: 1 });

            expect(store.layoutEdit).not.toHaveBeenCalled();
        });

        it('should move a container with the arrow keys, but not past the ends', () => {
            spectator.dispatchKeyboardEvent(handles()[0], 'keydown', 'ArrowUp');
            expect(store.layoutEdit).not.toHaveBeenCalled();

            spectator.dispatchKeyboardEvent(handles()[0], 'keydown', 'ArrowDown');
            expect(reordered()).toEqual([COPY, CONTAINER]);
            expect(contents()).toEqual(['Offer', 'News, Events']);
            expect(document.activeElement).toBe(handles()[1]);
        });

        it('should show the order of the page again when the change is called off', () => {
            spectator.dispatchKeyboardEvent(handles()[0], 'keydown', 'ArrowDown');
            store.layoutUndone.set(1);
            spectator.detectChanges();

            expect(contents()).toEqual(['News, Events', 'Offer']);
        });

        it('should offer no handle for the only container', () => {
            store.pageAsset.set(page());
            spectator.detectChanges();

            expect(handles()).toHaveLength(0);
        });
    });

    describe('deleting', () => {
        const button = () =>
            spectator.query('[data-testid="layout-properties-delete"] button') as HTMLButtonElement;

        it('should delete the column, whatever its width, and say what it takes away', () => {
            open({ row: 0, column: 0 });
            spectator.click(button());

            expect(store.layoutRemove).toHaveBeenCalledExactlyOnceWith(
                [
                    expect.objectContaining({
                        columns: [expect.objectContaining({ containers: [] })]
                    })
                ],
                [CONTAINER],
                null
            );
        });

        it('should delete the row, but not the last one', () => {
            open({ row: 0 });
            expect(button().disabled).toBe(true);

            store.pageAsset.set(page([...ROWS, { ...ROWS[0], metadata: { name: 'Second' } }]));
            spectator.detectChanges();
            spectator.click(button());

            const [[rows, removed]] = store.layoutRemove.mock.calls;
            expect(rows).toEqual([expect.objectContaining({ metadata: { name: 'Second' } })]);
            expect(removed).toEqual([CONTAINER]);
        });
    });

    it('should save the style classes as the user picks them', () => {
        open({ row: 0 });
        spectator.component['$values'].update((values) => ({
            ...values,
            classes: ['wide', 'dark']
        }));
        spectator.triggerEventHandler(
            '[data-testid="layout-properties-classes"]',
            'onSelect',
            undefined
        );

        expect(edited()).toMatchObject({ styleClass: 'wide dark', metadata: { name: 'Hero' } });
    });

    it('should offer a class the user types, before the ones the site suggests', () => {
        open({ row: 0 });
        spectator.component['suggest']({ query: 'mine', originalEvent: new Event('input') });

        expect(spectator.component['$suggestions']()).toEqual(['mine']);
    });

    it('should close the panel and select nothing', () => {
        open({ row: 0 });
        spectator.click('[data-testid="layout-properties-close"] button');

        expect(store.layoutSelect).toHaveBeenCalledExactlyOnceWith(null);
        expect(store.setEditPanelOpen).toHaveBeenCalledExactlyOnceWith(false);
    });
});
