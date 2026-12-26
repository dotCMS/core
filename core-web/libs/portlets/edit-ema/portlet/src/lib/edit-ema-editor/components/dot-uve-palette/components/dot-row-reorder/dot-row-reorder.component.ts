import { CdkDrag, CdkDragDrop, CdkDragHandle, CdkDropList } from '@angular/cdk/drag-drop';
import {
    ChangeDetectionStrategy,
    Component,
    computed,
    inject,
    output,
    signal,
    viewChild
} from '@angular/core';
import { FormControl, ReactiveFormsModule } from '@angular/forms';

import { MenuItem } from 'primeng/api';
import { ButtonModule } from 'primeng/button';
import { DialogModule } from 'primeng/dialog';
import { InputTextModule } from 'primeng/inputtext';
import { Menu, MenuModule } from 'primeng/menu';
import { TooltipModule } from 'primeng/tooltip';

import { DotMessageService } from '@dotcms/data-access';
import { DotPageAssetLayoutColumn, DotPageAssetLayoutRow } from '@dotcms/types';
import { DotMessagePipe } from '@dotcms/ui';

import { UVEStore, UVEStoreInstance } from '../../../../../store/dot-uve.store';
import {
    addColumn,
    addContainer,
    addRow,
    canAddColumn,
    canMoveColumn,
    containersIn,
    deleteColumn,
    deleteRow,
    detailsOf,
    LayoutTarget,
    moveColumn,
    moveRow,
    removeContainer,
    setDetails
} from '../../../../../utils/layout-operations';
import { DotUveContainerSelectComponent } from '../../../dot-uve-container-select/dot-uve-container-select.component';
import { DotUveLayoutItemDialogComponent } from '../../../dot-uve-layout-item-dialog/dot-uve-layout-item-dialog.component';

/** Payload emitted when the user selects a layout row in the palette (for editor focus). */
export interface DotRowReorderSelectEvent {
    selector: string;
    type: string;
}

/**
 * The rows and columns of the page as a tree. Every layout change is possible here without a mouse:
 * each row and column has a menu to add, move, change and delete, next to dragging and renaming.
 *
 * Changes go through the store, which asks what they apply to, shows them and saves them.
 */
@Component({
    selector: 'dot-row-reorder',
    standalone: true,
    imports: [
        CdkDrag,
        CdkDragHandle,
        CdkDropList,
        DialogModule,
        ReactiveFormsModule,
        InputTextModule,
        DotMessagePipe,
        ButtonModule,
        TooltipModule,
        MenuModule,
        DotUveContainerSelectComponent,
        DotUveLayoutItemDialogComponent
    ],
    templateUrl: './dot-row-reorder.component.html',
    styles: [
        `
            .cdk-drag-animating {
                transition: transform 250ms cubic-bezier(0, 0, 0.2, 1);
            }
            .cdk-drop-list-dragging .cdk-drag:not(.cdk-drag-placeholder) {
                transition: transform 250ms cubic-bezier(0, 0, 0.2, 1);
            }
            .cdk-drag-placeholder {
                opacity: 0.4;
            }
        `
    ],
    changeDetection: ChangeDetectionStrategy.OnPush
})
export class DotRowReorderComponent {
    protected readonly uveStore = inject(UVEStore) as UVEStoreInstance;
    readonly #messages = inject(DotMessageService);

    protected readonly $menu = viewChild.required<Menu>('menu');
    protected readonly $menuItems = signal<MenuItem[]>([]);
    /** The row or column whose settings are open. */
    protected readonly $settings = signal<LayoutTarget | null>(null);
    protected readonly $isSaving = computed(() => this.uveStore.layoutSaveStatus() === 'saving');

    /** Fired when the user clicks a row label to focus that section in the editor. */
    readonly onRowSelect = output<DotRowReorderSelectEvent>();

    // --- Edit dialog (row or column name) ---

    readonly editRowDialogOpen = signal<boolean>(false);
    readonly editingColumn = signal<{ rowIndex: number; columnIndex: number } | null>(null);
    readonly rowNameControl = new FormControl<string>('', { nonNullable: true });

    private readonly editingRowIndex = signal<number | null>(null);

    // --- Expand/collapse ---

    private readonly expandedRowIndexes = signal<Set<number>>(new Set());
    private readonly expandedColumnKeys = signal<Set<string>>(new Set());

    // --- Drag state (disables row drag while a column is dragging) ---

    private readonly columnDragging = signal<boolean>(false);

    /** Layout rows from the current page asset (empty array when none). */
    readonly rows = computed(() => {
        const pageLayout = this.uveStore.pageAsset()?.layout;
        return pageLayout?.body?.rows ?? [];
    });

    /**
     * Display label for a row: metadata name or a default "Row N".
     */
    getRowLabel(row: DotPageAssetLayoutRow, index: number): string {
        return this.metadataDisplayName(row.metadata) || `Row ${index + 1}`;
    }

    /**
     * Display label for a column: metadata name or a default "Column N".
     */
    getColumnLabel(column: DotPageAssetLayoutColumn, index: number): string {
        return this.metadataDisplayName(column.metadata) || `Column ${index + 1}`;
    }

    /**
     * Resolves each column container to a display title using page asset container data.
     */
    getColumnContainers(column: DotPageAssetLayoutColumn): { title: string }[] {
        const containersData = this.uveStore.pageAsset()?.containers ?? {};

        return (column.containers ?? []).map(({ identifier }) => {
            const title = containersData[identifier]?.container?.title ?? identifier;
            return { title };
        });
    }

    /**
     * Notifies the parent to select the row in the iframe/editor.
     * @param sectionIndex 1-based index used in the DOM selector (`#section-{n}`).
     */
    protected selectRow(sectionIndex: number): void {
        this.onRowSelect.emit({
            selector: `#section-${sectionIndex}`,
            type: 'row'
        });
    }

    /** Opens the rename dialog for the given row. */
    protected openEditRowDialog(rowIndex: number): void {
        const row = this.rows()[rowIndex];
        this.editingRowIndex.set(rowIndex);
        this.editingColumn.set(null);
        this.rowNameControl.setValue(this.metadataDisplayName(row?.metadata) ?? '');
        this.editRowDialogOpen.set(true);
    }

    /** Opens the rename dialog for a column within a row. */
    protected openEditColumnDialog(rowIndex: number, columnIndex: number): void {
        const row = this.rows()[rowIndex];
        const column = row?.columns?.[columnIndex];

        this.editingRowIndex.set(null);
        this.editingColumn.set({ rowIndex, columnIndex });
        this.rowNameControl.setValue(this.metadataDisplayName(column?.metadata) ?? '');
        this.editRowDialogOpen.set(true);
    }

    /** Resets dialog state when the dialog is closed or after a successful save. */
    protected closeEditRowDialog(): void {
        this.editRowDialogOpen.set(false);
        this.editingRowIndex.set(null);
        this.editingColumn.set(null);
    }

    /**
     * Saves the name in the dialog on the row or column it was opened for.
     */
    protected submitEditRow(): void {
        const column = this.editingColumn();
        const row = this.editingRowIndex();
        const target: LayoutTarget | null = column
            ? { row: column.rowIndex, column: column.columnIndex }
            : row === null
              ? null
              : { row };
        const current = target && this.rows()[target.row];

        if (!current || (column && !current.columns?.[column.columnIndex])) {
            return;
        }

        const { styleClass } = detailsOf(this.rows(), target);
        this.closeEditRowDialog();
        this.uveStore.layoutChange(
            setDetails(this.rows(), target, { name: this.rowNameControl.value, styleClass })
        );
    }

    protected isRowExpanded(rowIndex: number): boolean {
        return this.expandedRowIndexes().has(rowIndex);
    }

    protected toggleRow(rowIndex: number): void {
        const next = new Set(this.expandedRowIndexes());
        if (next.has(rowIndex)) {
            next.delete(rowIndex);
        } else {
            next.add(rowIndex);
        }
        this.expandedRowIndexes.set(next);
    }

    protected isColumnExpanded(rowIndex: number, colIndex: number): boolean {
        return this.expandedColumnKeys().has(this.columnExpansionKey(rowIndex, colIndex));
    }

    protected toggleColumn(rowIndex: number, colIndex: number): void {
        const key = this.columnExpansionKey(rowIndex, colIndex);
        const next = new Set(this.expandedColumnKeys());
        if (next.has(key)) {
            next.delete(key);
        } else {
            next.add(key);
        }
        this.expandedColumnKeys.set(next);
    }

    protected isColumnDragging(): boolean {
        return this.columnDragging();
    }

    protected setColumnDragging(isDragging: boolean): void {
        this.columnDragging.set(isDragging);
    }

    /** Handles reordering top-level layout rows. */
    protected drop(event: CdkDragDrop<DotPageAssetLayoutRow[]>): void {
        if (event.previousIndex !== event.currentIndex) {
            this.uveStore.layoutChange(
                moveRow(this.rows(), event.previousIndex, event.currentIndex)
            );
        }
    }

    /** Reorders columns within a single row. Ignores drops from another row. */
    protected dropColumn(event: CdkDragDrop<DotPageAssetLayoutColumn[]>, row: number): void {
        if (
            event.previousContainer !== event.container ||
            event.previousIndex === event.currentIndex ||
            !this.rows()[row]?.columns
        ) {
            return;
        }

        this.uveStore.layoutChange(
            moveColumn(
                this.rows(),
                { row, column: event.previousIndex },
                { row, column: event.currentIndex }
            )
        );
    }

    protected addRow(index: number): void {
        this.uveStore.layoutChange(addRow(this.rows(), index));
    }

    protected addContainer(row: number, column: number, identifier: string): void {
        this.uveStore.layoutChange(addContainer(this.rows(), row, column, identifier));
    }

    protected removeContainer(row: number, column: number, container: number): void {
        const removed = containersIn(this.rows(), { row, column })[container];

        this.uveStore.layoutRemove(removeContainer(this.rows(), row, column, container), [removed]);
    }

    protected openRowMenu(event: Event, row: number): void {
        const rows = this.rows();
        const move = (to: number) => () => this.uveStore.layoutChange(moveRow(rows, row, to));

        this.$menuItems.set([
            this.#item('row.rename', () => this.openEditRowDialog(row)),
            this.#item('row.settings', () => this.$settings.set({ row })),
            this.#item(
                'column.add',
                () => {
                    this.expandRow(row);
                    this.uveStore.layoutChange(addColumn(rows, row));
                },
                !canAddColumn(rows, row)
            ),
            { separator: true },
            this.#item('row.add.above', () => this.addRow(row)),
            this.#item('row.add.below', () => this.addRow(row + 1)),
            this.#item('move.up', move(row - 1), row === 0),
            this.#item('move.down', move(row + 1), row === rows.length - 1),
            { separator: true },
            this.#item(
                'row.delete',
                () => this.uveStore.layoutRemove(deleteRow(rows, row), containersIn(rows, { row })),
                rows.length === 1
            )
        ]);
        this.$menu().toggle(event);
    }

    protected openColumnMenu(event: Event, row: number, column: number): void {
        const rows = this.rows();
        const from = { row, column };
        const move = (toRow: number, toColumn: number) => () =>
            this.uveStore.layoutChange(moveColumn(rows, from, { row: toRow, column: toColumn }));

        this.$menuItems.set([
            this.#item('row.rename', () => this.openEditColumnDialog(row, column)),
            this.#item('column.settings', () => this.$settings.set(from)),
            { separator: true },
            this.#item('move.left', move(row, column - 1), column === 0),
            this.#item(
                'move.right',
                move(row, column + 1),
                column === rows[row].columns.length - 1
            ),
            this.#item(
                'column.move.row.above',
                move(row - 1, rows[row - 1]?.columns.length ?? 0),
                !canMoveColumn(rows, from, row - 1)
            ),
            this.#item(
                'column.move.row.below',
                move(row + 1, rows[row + 1]?.columns.length ?? 0),
                !canMoveColumn(rows, from, row + 1)
            ),
            { separator: true },
            this.#item('column.delete', () =>
                this.uveStore.layoutRemove(
                    deleteColumn(rows, row, column),
                    containersIn(rows, from)
                )
            )
        ]);
        this.$menu().toggle(event);
    }

    private expandRow(row: number): void {
        if (!this.isRowExpanded(row)) {
            this.toggleRow(row);
        }
    }

    #item(key: string, command: () => void, disabled = false): MenuItem {
        return { label: this.#messages.get(`uve.layout.${key}`), command, disabled };
    }

    private metadataDisplayName(metadata: DotPageAssetLayoutRow['metadata']): string | undefined {
        const name = metadata?.['name'];
        return typeof name === 'string' ? name : undefined;
    }

    private columnExpansionKey(rowIndex: number, colIndex: number): string {
        return `${rowIndex}-${colIndex}`;
    }
}
