import {
    createComponentFactory,
    mockProvider,
    Spectator,
    byTestId
} from '@openng/spectator/vitest';
import { MockComponent } from 'ng-mocks';
import { Mock, vi } from 'vitest';

import { CdkDrag, CdkDragDrop } from '@angular/cdk/drag-drop';
import { computed, signal } from '@angular/core';
import { By } from '@angular/platform-browser';

import { MenuItem } from 'primeng/api';

import { DotMessageService } from '@dotcms/data-access';
import { DotPageAssetLayoutRow, DotPageAssetLayoutColumn, DotCMSLayout } from '@dotcms/types';

import { DotRowReorderComponent } from './dot-row-reorder.component';

import { UVEStore, UVEStoreInstance } from '../../../../../store/dot-uve.store';
import { DotUveContainerSelectComponent } from '../../../dot-uve-container-select/dot-uve-container-select.component';
import { DotUveLayoutItemDialogComponent } from '../../../dot-uve-layout-item-dialog/dot-uve-layout-item-dialog.component';

const MOCK_COLUMNS: DotPageAssetLayoutColumn[] = [
    {
        preview: false,
        containers: [{ identifier: 'container-1', uuid: 'uuid-1', historyUUIDs: [] }],
        widthPercent: 50,
        width: 6,
        leftOffset: 1,
        left: 0,
        metadata: { name: 'column-1' }
    },
    {
        preview: false,
        containers: [{ identifier: 'container-2', uuid: 'uuid-2', historyUUIDs: [] }],
        widthPercent: 50,
        width: 6,
        leftOffset: 7,
        left: 6
    }
];

const MOCK_ROWS: DotPageAssetLayoutRow[] = [
    {
        identifier: 1,
        columns: MOCK_COLUMNS,
        metadata: { name: 'row-1' }
    },
    {
        identifier: 2,
        columns: [
            {
                preview: false,
                containers: [{ identifier: 'container-3', uuid: 'uuid-3', historyUUIDs: [] }],
                widthPercent: 100,
                width: 12,
                leftOffset: 1,
                left: 0
            }
        ]
    }
];

const MOCK_LAYOUT: DotCMSLayout = {
    pageWidth: '100%',
    width: '100%',
    layout: 'test-layout',
    title: 'Test Layout',
    header: false,
    footer: false,
    sidebar: {
        preview: false,
        containers: [],
        location: '',
        widthPercent: 0,
        width: '0'
    },
    body: {
        rows: MOCK_ROWS
    }
};

describe('DotRowReorderComponent', () => {
    let spectator: Spectator<DotRowReorderComponent>;
    let component: DotRowReorderComponent;
    let mockUVEStore: UVEStoreInstance & { layoutChange: Mock };

    let mockLayoutSignal: ReturnType<typeof signal<DotCMSLayout | null>>;

    const createComponent = createComponentFactory({
        component: DotRowReorderComponent,
        overrideComponents: [
            [
                DotRowReorderComponent,
                {
                    remove: {
                        imports: [DotUveContainerSelectComponent, DotUveLayoutItemDialogComponent]
                    },
                    add: {
                        imports: [
                            MockComponent(DotUveContainerSelectComponent),
                            MockComponent(DotUveLayoutItemDialogComponent)
                        ]
                    }
                }
            ]
        ],
        providers: [
            mockProvider(DotMessageService, { get: vi.fn((key: string) => key) }),
            mockProvider(UVEStore, {
                pageAsset: signal(null),
                layoutChange: vi.fn()
            })
        ]
    });

    beforeEach(() => {
        mockLayoutSignal = signal<DotCMSLayout | null>(MOCK_LAYOUT);
        spectator = createComponent({
            providers: [
                {
                    provide: UVEStore,
                    useValue: {
                        pageAsset: computed(() => {
                            const layout = mockLayoutSignal();
                            return layout ? { layout } : null;
                        }),
                        layoutChange: vi.fn(),
                        layoutRemove: vi.fn(),
                        layoutSaveStatus: signal('idle')
                    }
                }
            ]
        });
        component = spectator.component;
        mockUVEStore = spectator.inject(UVEStore, true) as unknown as typeof mockUVEStore;
        spectator.detectChanges();
    });

    describe('Rendering', () => {
        it('should render empty state when no rows', () => {
            mockLayoutSignal.set({ ...MOCK_LAYOUT, body: { rows: [] } });
            spectator.detectChanges();

            const emptyState = spectator.query(byTestId('empty-state'));
            expect(emptyState).toBeTruthy();
            expect(emptyState).toHaveText('No rows available');
        });

        it('should render rows when layout has rows', () => {
            expect(spectator.queryAll(byTestId('row-item')).length).toBe(2);
        });

        it('should render row labels correctly', () => {
            const rowLabels = spectator.queryAll(byTestId('row-label'));
            expect(rowLabels[0]).toHaveText('row-1');
            expect(rowLabels[1]).toHaveText('Row 2');
        });

        it('should render column labels correctly', () => {
            spectator.click(spectator.queryAll(byTestId('row-toggle'))[0]);
            spectator.detectChanges();

            const columnLabels = spectator.queryAll(byTestId('column-label'));
            expect(columnLabels[0]).toHaveText('column-1');
            expect(columnLabels[1]).toHaveText('Column 2');
        });

        it('should not render columns when row is collapsed', () => {
            expect(spectator.queryAll(byTestId('column-label')).length).toBe(0);
        });

        it('should render columns when row is expanded', () => {
            spectator.click(spectator.queryAll(byTestId('row-toggle'))[0]);
            spectator.detectChanges();

            expect(spectator.queryAll(byTestId('column-label')).length).toBe(2);
        });
    });

    describe('Row Labels', () => {
        it('should return metadata.name when available', () => {
            expect(component.getRowLabel(MOCK_ROWS[0], 0)).toBe('row-1');
        });

        it('should return default label when metadata.name is not available', () => {
            expect(component.getRowLabel(MOCK_ROWS[1], 1)).toBe('Row 2');
        });
    });

    describe('Column Labels', () => {
        it('should return metadata.name when available', () => {
            expect(component.getColumnLabel(MOCK_COLUMNS[0], 0)).toBe('column-1');
        });

        it('should return default label when metadata.name is not available', () => {
            expect(component.getColumnLabel(MOCK_COLUMNS[1], 1)).toBe('Column 2');
        });
    });

    describe('Row Selection', () => {
        it('should emit onRowSelect when row label is clicked', () => {
            const onRowSelectSpy = vi.spyOn(component.onRowSelect, 'emit');
            spectator.click(spectator.queryAll(byTestId('row-label'))[0]);
            spectator.detectChanges();

            expect(onRowSelectSpy).toHaveBeenCalledWith({ selector: '#section-1', type: 'row' });
        });
    });

    describe('Row Expansion', () => {
        it('should expand row when toggle button is clicked', () => {
            const toggleButton = spectator.queryAll(byTestId('row-toggle'))[0];
            expect(toggleButton.getAttribute('aria-expanded')).toBe('false');

            spectator.click(toggleButton);
            spectator.detectChanges();

            expect(toggleButton.getAttribute('aria-expanded')).toBe('true');
        });

        it('should collapse row when toggle button is clicked again', () => {
            const toggleButton = spectator.queryAll(byTestId('row-toggle'))[0];

            spectator.click(toggleButton);
            spectator.detectChanges();
            expect(toggleButton.getAttribute('aria-expanded')).toBe('true');

            spectator.click(toggleButton);
            spectator.detectChanges();
            expect(toggleButton.getAttribute('aria-expanded')).toBe('false');
        });

        it('should show chevron-down icon when row is expanded', () => {
            const toggleButton = spectator.queryAll(byTestId('row-toggle'))[0];
            spectator.click(toggleButton);
            spectator.detectChanges();

            expect(toggleButton.querySelector('.pi-chevron-down')).toBeTruthy();
        });

        it('should show chevron-right icon when row is collapsed', () => {
            const toggleButton = spectator.queryAll(byTestId('row-toggle'))[0];
            expect(toggleButton.querySelector('.pi-chevron-right')).toBeTruthy();
        });
    });

    describe('Column Dragging State', () => {
        it('should disable row dragging when column drag starts', () => {
            spectator.click(spectator.queryAll(byTestId('row-toggle'))[0]);
            spectator.detectChanges();

            const rowDrag = spectator.fixture.debugElement
                .query(By.css('[data-testid="row-item"]'))
                ?.injector.get(CdkDrag);
            expect(rowDrag?.disabled).toBe(false);

            spectator.triggerEventHandler('[cdkDrag].row-column', 'cdkDragStarted', {});
            spectator.detectChanges();

            expect(rowDrag?.disabled).toBe(true);
        });

        it('should re-enable row dragging when column drag ends', () => {
            spectator.click(spectator.queryAll(byTestId('row-toggle'))[0]);
            spectator.detectChanges();

            const rowDrag = spectator.fixture.debugElement
                .query(By.css('[data-testid="row-item"]'))
                ?.injector.get(CdkDrag);

            spectator.triggerEventHandler('[cdkDrag].row-column', 'cdkDragStarted', {});
            spectator.detectChanges();
            expect(rowDrag?.disabled).toBe(true);

            spectator.triggerEventHandler('[cdkDrag].row-column', 'cdkDragEnded', {});
            spectator.detectChanges();
            expect(rowDrag?.disabled).toBe(false);
        });
    });

    describe('Edit Row Dialog', () => {
        it('should open edit dialog when row label is double-clicked', () => {
            expect(component.editRowDialogOpen()).toBe(false);

            spectator
                .queryAll(byTestId('row-label'))[0]
                .dispatchEvent(new MouseEvent('dblclick', { bubbles: true }));
            spectator.detectChanges();

            expect(component.editRowDialogOpen()).toBe(true);
        });

        it('should set form control value when opening edit dialog', () => {
            spectator
                .queryAll(byTestId('row-label'))[0]
                .dispatchEvent(new MouseEvent('dblclick', { bubbles: true }));
            spectator.detectChanges();

            expect(component.rowNameControl.value).toBe('row-1');
        });

        it('should close dialog when onHide fires', () => {
            spectator
                .queryAll(byTestId('row-label'))[0]
                .dispatchEvent(new MouseEvent('dblclick', { bubbles: true }));
            spectator.detectChanges();
            expect(component.editRowDialogOpen()).toBe(true);

            spectator.triggerEventHandler('p-dialog', 'onHide', undefined);
            spectator.detectChanges();

            expect(component.editRowDialogOpen()).toBe(false);
        });

        it('should track row editing when row label is double-clicked', () => {
            spectator
                .queryAll(byTestId('row-label'))[0]
                .dispatchEvent(new MouseEvent('dblclick', { bubbles: true }));
            spectator.detectChanges();

            expect(spectator.query('p-dialog')).toBeTruthy();
            expect(component.editingColumn()).toBeNull();
        });

        it('should track column editing when column label is double-clicked', () => {
            spectator.click(spectator.queryAll(byTestId('row-toggle'))[0]);
            spectator.detectChanges();

            spectator
                .queryAll(byTestId('column-label'))[0]
                .dispatchEvent(new MouseEvent('dblclick', { bubbles: true }));
            spectator.detectChanges();

            expect(spectator.query('p-dialog')).toBeTruthy();
            expect(component.editingColumn()).toEqual({ rowIndex: 0, columnIndex: 0 });
        });
    });

    describe('Edit Column Dialog', () => {
        it('should open edit dialog when column label is double-clicked', () => {
            spectator.click(spectator.queryAll(byTestId('row-toggle'))[0]);
            spectator.detectChanges();

            expect(component.editRowDialogOpen()).toBe(false);

            spectator
                .queryAll(byTestId('column-label'))[0]
                .dispatchEvent(new MouseEvent('dblclick', { bubbles: true }));
            spectator.detectChanges();

            expect(component.editRowDialogOpen()).toBe(true);
        });

        it('should set form control value when opening edit column dialog', () => {
            spectator.click(spectator.queryAll(byTestId('row-toggle'))[0]);
            spectator.detectChanges();

            spectator
                .queryAll(byTestId('column-label'))[0]
                .dispatchEvent(new MouseEvent('dblclick', { bubbles: true }));
            spectator.detectChanges();

            expect(component.rowNameControl.value).toBe('column-1');
        });
    });

    describe('Submit Edit Row', () => {
        it('should update row metadata.name and close dialog', () => {
            spectator
                .queryAll(byTestId('row-label'))[0]
                .dispatchEvent(new MouseEvent('dblclick', { bubbles: true }));
            spectator.detectChanges();

            component.rowNameControl.setValue('updated-row-1');
            spectator.click(
                spectator.query<HTMLButtonElement>('button[type="submit"]') as HTMLButtonElement
            );
            spectator.detectChanges();

            expect(mockUVEStore.layoutChange).toHaveBeenCalledTimes(1);
            expect(component.editRowDialogOpen()).toBe(false);
        });

        it('should update column metadata.name and close dialog', () => {
            spectator.click(spectator.queryAll(byTestId('row-toggle'))[0]);
            spectator.detectChanges();

            spectator
                .queryAll(byTestId('column-label'))[0]
                .dispatchEvent(new MouseEvent('dblclick', { bubbles: true }));
            spectator.detectChanges();

            component.rowNameControl.setValue('updated-column-1');
            spectator.click(
                spectator.query<HTMLButtonElement>('button[type="submit"]') as HTMLButtonElement
            );
            spectator.detectChanges();

            expect(mockUVEStore.layoutChange).toHaveBeenCalledTimes(1);
            expect(component.editRowDialogOpen()).toBe(false);
        });

        it('should remove metadata.name when value is empty', () => {
            spectator
                .queryAll(byTestId('row-label'))[0]
                .dispatchEvent(new MouseEvent('dblclick', { bubbles: true }));
            spectator.detectChanges();

            component.rowNameControl.setValue('   ');
            spectator.click(
                spectator.query<HTMLButtonElement>('button[type="submit"]') as HTMLButtonElement
            );
            spectator.detectChanges();

            expect(mockUVEStore.layoutChange).toHaveBeenCalledTimes(1);
        });
    });

    describe('Row Drag and Drop', () => {
        it('should update rows order when dropped', () => {
            const dropEvent = {
                previousIndex: 0,
                currentIndex: 1,
                container: { data: MOCK_ROWS },
                previousContainer: { data: MOCK_ROWS }
            } as CdkDragDrop<DotPageAssetLayoutRow[]>;

            spectator.triggerEventHandler('[cdkDropList]', 'cdkDropListDropped', dropEvent);
            spectator.detectChanges();

            expect(mockUVEStore.layoutChange).toHaveBeenCalledTimes(1);
        });
    });

    describe('Column Drag and Drop', () => {
        it('should update column order when dropped within same row', () => {
            spectator.click(spectator.queryAll(byTestId('row-toggle'))[0]);
            spectator.detectChanges();

            const targetRow = component.rows()[0];
            const container = { data: targetRow.columns };
            const dropEvent = {
                previousIndex: 0,
                currentIndex: 1,
                container,
                previousContainer: container
            } as unknown as CdkDragDrop<DotPageAssetLayoutColumn[]>;

            spectator.triggerEventHandler(
                '[data-testid="row-columns"]',
                'cdkDropListDropped',
                dropEvent
            );
            spectator.detectChanges();

            expect(mockUVEStore.layoutChange).toHaveBeenCalledTimes(1);
        });

        it('should not update if dropped in different container', () => {
            spectator.click(spectator.queryAll(byTestId('row-toggle'))[0]);
            spectator.detectChanges();

            const targetRow = component.rows()[0];
            const dropEvent = {
                previousIndex: 0,
                currentIndex: 1,
                container: { data: [] },
                previousContainer: { data: targetRow.columns }
            } as unknown as CdkDragDrop<DotPageAssetLayoutColumn[]>;

            spectator.triggerEventHandler(
                '[data-testid="row-columns"]',
                'cdkDropListDropped',
                dropEvent
            );
            spectator.detectChanges();

            expect(mockUVEStore.layoutChange).not.toHaveBeenCalled();
        });
    });

    describe('Computed Rows', () => {
        it('should return rows from layout body', () => {
            const rows = component.rows();
            expect(rows.length).toBe(2);
            expect(rows[0].identifier).toBe(1);
            expect(rows[1].identifier).toBe(2);
        });

        it('should return empty array when layout is null', () => {
            mockLayoutSignal.set(null);
            spectator.detectChanges();

            expect(component.rows().length).toBe(0);
        });

        it('should return empty array when layout body is null', () => {
            mockLayoutSignal.set({
                ...MOCK_LAYOUT,
                body: null as unknown as typeof MOCK_LAYOUT.body
            });
            spectator.detectChanges();

            expect(component.rows().length).toBe(0);
        });
    });

    describe('Menus', () => {
        const openMenu = (testId: string, index = 0) =>
            spectator.click(
                spectator.queryAll(`[data-testid="${testId}"] button`)[index] as HTMLElement
            );
        const item = (key: string) => {
            const found = component['$menuItems']().find(({ label }) => label === key);

            return found as MenuItem;
        };
        const choose = (key: string) => item(key).command?.({});

        it('should add a row at the end', () => {
            spectator.click(spectator.query('[data-testid="add-row"] button') as HTMLElement);

            const [rows] = mockUVEStore.layoutChange.mock.calls[0];
            expect(rows).toHaveLength(3);
            expect(rows.slice(0, 2)).toEqual(MOCK_ROWS);
        });

        it('should move a row down, and not past the end', () => {
            openMenu('row-menu');
            expect(item('uve.layout.move.up').disabled).toBe(true);

            choose('uve.layout.move.down');
            expect(mockUVEStore.layoutChange).toHaveBeenCalledExactlyOnceWith([
                MOCK_ROWS[1],
                MOCK_ROWS[0]
            ]);
        });

        it('should delete a row with the containers in it', () => {
            openMenu('row-menu', 1);
            choose('uve.layout.row.delete');

            expect(mockUVEStore.layoutRemove).toHaveBeenCalledExactlyOnceWith(
                [MOCK_ROWS[0]],
                MOCK_ROWS[1].columns[0].containers
            );
        });

        it('should not move a column to a row without room for it', () => {
            spectator.click(spectator.queryAll(byTestId('row-toggle'))[0]);
            spectator.detectChanges();
            openMenu('column-menu');

            expect(item('uve.layout.move.left').disabled).toBe(true);
            expect(item('uve.layout.move.right').disabled).toBe(false);
            expect(item('uve.layout.column.move.row.above').disabled).toBe(true);
            expect(item('uve.layout.column.move.row.below').disabled).toBe(true);
        });
    });
});
