import { CdkDrag, CdkDragDrop, CdkDragHandle, CdkDropList } from '@angular/cdk/drag-drop';
import {
    ChangeDetectionStrategy,
    Component,
    computed,
    effect,
    inject,
    output,
    signal,
    untracked,
    viewChild
} from '@angular/core';

import { MenuItem } from 'primeng/api';
import { ButtonModule } from 'primeng/button';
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
    LayoutTarget,
    moveColumn,
    moveRow,
    removeContainer
} from '../../../../../utils/layout-operations';
import { DotUveContainerSelectComponent } from '../../../dot-uve-container-select/dot-uve-container-select.component';

/** Payload emitted when the user selects a layout row in the palette (for editor focus). */
export interface DotRowReorderSelectEvent {
    selector: string;
    type: string;
}

/**
 * The rows and columns of the page as a tree. Every layout change is possible here without a mouse:
 * each row and column has a menu to add, move and delete it, and to show its properties in the edit
 * panel, as a click on it does.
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
        DotMessagePipe,
        ButtonModule,
        TooltipModule,
        MenuModule,
        DotUveContainerSelectComponent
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
    protected readonly $isSaving = computed(() => this.uveStore.layoutSaveStatus() === 'saving');

    /** Fired when the user clicks a row label to focus that section in the editor. */
    readonly onRowSelect = output<DotRowReorderSelectEvent>();

    // --- Expand/collapse ---

    private readonly expandedRowIndexes = signal<Set<number>>(new Set());
    private readonly expandedColumnKeys = signal<Set<string>>(new Set());

    // --- Drag state (disables row drag while a column is dragging) ---

    private readonly columnDragging = signal<boolean>(false);

    constructor() {
        // A column selected on the page is only visible here in an open row
        effect(() => {
            const selected = this.uveStore.$layoutItem();

            if (selected?.column !== undefined) {
                untracked(() => this.expandRow(selected.row));
            }
        });
    }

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

    protected isSelected(row: number, column?: number): boolean {
        const selected = this.uveStore.$layoutItem();

        return selected?.row === row && selected.column === column;
    }

    /** Selects a row or column, and tells the parent to bring its row into view on the page. */
    protected select(target: LayoutTarget): void {
        this.uveStore.layoutSelect(target);
        this.onRowSelect.emit({
            // Sections count from 1
            selector: `#section-${target.row + 1}`,
            type: 'row'
        });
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
                moveRow(this.rows(), event.previousIndex, event.currentIndex),
                { row: event.currentIndex }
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

        const to = { row, column: event.currentIndex };

        this.uveStore.layoutChange(
            moveColumn(this.rows(), { row, column: event.previousIndex }, to),
            to
        );
    }

    protected addRow(index: number): void {
        this.uveStore.layoutChange(addRow(this.rows(), index), { row: index });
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
        const move = (to: number) => () =>
            this.uveStore.layoutChange(moveRow(rows, row, to), { row: to });

        this.$menuItems.set([
            this.#item('properties', () => this.select({ row })),
            this.#item(
                'column.add',
                () => {
                    this.expandRow(row);
                    this.uveStore.layoutChange(addColumn(rows, row), { row });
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
                () =>
                    this.uveStore.layoutRemove(
                        deleteRow(rows, row),
                        containersIn(rows, { row }),
                        null
                    ),
                rows.length === 1
            )
        ]);
        this.$menu().toggle(event);
    }

    protected openColumnMenu(event: Event, row: number, column: number): void {
        const rows = this.rows();
        const from = { row, column };
        const move = (toRow: number, toColumn: number) => () => {
            const to = { row: toRow, column: toColumn };

            this.uveStore.layoutChange(moveColumn(rows, from, to), to);
        };

        this.$menuItems.set([
            this.#item('properties', () => this.select(from)),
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
                    containersIn(rows, from),
                    null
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
