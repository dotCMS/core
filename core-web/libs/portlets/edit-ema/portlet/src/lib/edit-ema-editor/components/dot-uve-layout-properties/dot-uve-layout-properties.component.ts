import { httpResource } from '@angular/common/http';
import {
    Component,
    computed,
    DestroyRef,
    effect,
    ElementRef,
    inject,
    linkedSignal,
    signal,
    untracked,
    viewChildren
} from '@angular/core';
import { FormsModule } from '@angular/forms';
import { form, FormField } from '@angular/forms/signals';

import { AutoCompleteCompleteEvent, AutoCompleteModule } from 'primeng/autocomplete';
import { ButtonModule } from 'primeng/button';
import { InputNumberModule } from 'primeng/inputnumber';
import { InputTextModule } from 'primeng/inputtext';
import { SelectModule } from 'primeng/select';
import { TableModule } from 'primeng/table';

import { DotMessageService } from '@dotcms/data-access';
import { DotPageAssetLayoutRow } from '@dotcms/types';
import { DotMessagePipe } from '@dotcms/ui';
import { isEqual } from '@dotcms/utils';

import { UVEStore, UVEStoreInstance } from '../../../store/dot-uve.store';
import {
    addContainer,
    canMoveColumn,
    containersIn,
    deleteColumn,
    deleteRow,
    detailsOf,
    hasTarget,
    LayoutColumnPosition,
    LayoutTarget,
    maxColumnWidth,
    maxSpaceBefore,
    moveColumn,
    moveContainer,
    moveRow,
    removeContainer,
    resizeColumn,
    setDetails,
    setSpaceBefore,
    spaceBefore
} from '../../../utils/layout-operations';
import { DotUveContainerSelectComponent } from '../dot-uve-container-select/dot-uve-container-select.component';

/** Classes a site suggests for rows and columns. The file is optional. */
const STYLE_CLASSES_URL = '/application/templates/classes.json';

/** Milliseconds a number stays the same before it is saved, so that its steps save once. */
const NUMBER_DELAY = 500;

interface LayoutProperties {
    name: string;
    classes: string[];
    /** `null` while its field is empty. */
    width: number | null;
    space: number | null;
}

/** A container of the column, as its list shows it. */
interface ColumnContainer {
    title: string;
    /** The titles of the content in it. */
    content: string;
}

const isSameTarget = (a: LayoutTarget | null, b: LayoutTarget | null) =>
    a?.row === b?.row && a?.column === b?.column;

/** The properties of a row or column. A row has only a name and classes. */
const propertiesOf = (rows: DotPageAssetLayoutRow[], target: LayoutTarget): LayoutProperties => {
    const { row, column } = target;
    const { name, styleClass } = detailsOf(rows, target);

    return {
        name,
        classes: styleClass.split(/\s+/).filter(Boolean),
        width: column === undefined ? null : rows[row].columns[column].width,
        space: column === undefined ? null : spaceBefore(rows, row, column)
    };
};

/**
 * Changes the given properties of a row or column, and leaves the others as they are. Gives the
 * same rows when that changes nothing.
 */
const changeProperties = (
    rows: DotPageAssetLayoutRow[],
    target: LayoutTarget,
    changes: Partial<LayoutProperties>
) => {
    // The layout may have changed while this waited for another save
    if (!hasTarget(rows, target)) {
        return rows;
    }

    const { row, column } = target;
    const current = propertiesOf(rows, target);
    const wanted = { ...current, ...changes };
    let next = rows;

    if (wanted.name !== current.name || !isEqual(wanted.classes, current.classes)) {
        next = setDetails(next, target, {
            name: wanted.name,
            styleClass: wanted.classes.join(' ')
        });
    }
    if (column !== undefined && wanted.space !== null && wanted.space !== current.space) {
        next = setSpaceBefore(next, row, column, wanted.space);
    }
    // Moving the left edge changes the width too, so a width the user typed is set last
    if (column !== undefined && wanted.width !== null && wanted.width !== current.width) {
        next = resizeColumn(next, row, column, wanted.width);
    }

    return next;
};

/**
 * The properties of the row or column selected on the page or in Layers: its name and style
 * classes, and for a column also its containers and their order, width and the empty space before it.
 * It can be moved and deleted here too. Each change is saved when the user leaves the field, or soon after for one made in steps.
 */
@Component({
    selector: 'dot-uve-layout-properties',
    imports: [
        AutoCompleteModule,
        ButtonModule,
        DotMessagePipe,
        DotUveContainerSelectComponent,
        FormField,
        FormsModule,
        InputNumberModule,
        InputTextModule,
        SelectModule,
        TableModule
    ],
    templateUrl: './dot-uve-layout-properties.component.html',
    host: { class: 'flex h-full flex-col' }
})
export class DotUveLayoutPropertiesComponent {
    readonly #store = inject(UVEStore) as UVEStoreInstance;
    readonly #dotMessageService = inject(DotMessageService);

    /** One place before or after, for the arrows of a container. */
    protected readonly STEPS = [-1, 1] as const;

    readonly #rows = computed(() => this.#store.pageAsset()?.layout?.body?.rows ?? []);

    /** The arrows of the containers, two for each. */
    protected readonly $arrows = viewChildren<string, ElementRef<HTMLElement>>('move', {
        read: ElementRef
    });

    protected readonly $item = this.#store.$layoutItem;
    protected readonly $isSaving = computed(() => this.#store.layoutSaveStatus() === 'saving');

    protected readonly $column = computed(() => {
        const item = this.$item();

        return item?.column === undefined ? null : { row: item.row, column: item.column };
    });

    protected readonly $limits = computed(() => {
        const at = this.$column();

        return at
            ? {
                  width: maxColumnWidth(this.#rows(), at.row, at.column),
                  space: maxSpaceBefore(this.#rows(), at.row, at.column)
              }
            : { width: 1, space: 0 };
    });

    /**
     * The containers of the column. A move shows here at once, so the list is made again when that
     * change is called off or fails.
     */
    protected readonly $containers = linkedSignal<ColumnContainer[]>(() => {
        this.#store.layoutUndone();

        const at = this.$column();
        const known = this.#store.pageAsset()?.containers ?? {};

        return at
            ? containersIn(this.#rows(), at).map(({ identifier, uuid }) => {
                  const { container, contentlets } = known[identifier] ?? {};

                  return {
                      title: container?.title ?? identifier,
                      content: (contentlets?.[`uuid-${uuid}`] ?? [])
                          .map(({ title }) => title)
                          .filter(Boolean)
                          .join(', ')
                  };
              })
            : [];
    });
    /** Keeps the rows of the table, and the focus in them, when a container moves. */
    protected readonly trackByPlace = (index: number) => index;

    /** A page keeps at least one row. */
    protected readonly $canDelete = computed(() => !!this.$column() || this.#rows().length > 1);

    /** One place back or forward: up and down for a row, left and right for a column. */
    protected readonly $moves = computed(() => {
        const item = this.$item();
        const rows = this.#rows();

        if (!item) {
            return [];
        }

        const { row, column } = item;
        const move = (label: string, icon: string, to: LayoutTarget) => ({
            label,
            icon,
            to,
            isPossible: hasTarget(rows, to)
        });

        return column === undefined
            ? [
                  move('uve.layout.move.up', 'arrow_upward', { row: row - 1 }),
                  move('uve.layout.move.down', 'arrow_downward', { row: row + 1 })
              ]
            : [
                  move('uve.layout.move.left', 'arrow_back', { row, column: column - 1 }),
                  move('uve.layout.move.right', 'arrow_forward', { row, column: column + 1 })
              ];
    });

    /** The rows a column can go to. One without room for it is shown, but cannot be chosen. */
    protected readonly $rowOptions = computed(() => {
        const at = this.$column();
        const rows = this.#rows();

        return at
            ? rows.map((_, row) => {
                  const number = (row + 1).toString();
                  const name =
                      detailsOf(rows, { row }).name ||
                      this.#dotMessageService.get('uve.layout.row', number);
                  const isFull = !canMoveColumn(rows, at, row);

                  return {
                      row,
                      isFull,
                      label: isFull
                          ? this.#dotMessageService.get('uve.layout.column.move.row.full', name)
                          : name
                  };
              })
            : [];
    });

    /** The row the column is in, or goes to: back to where it is when a move is called off. */
    protected readonly $rowChoice = linkedSignal(() => {
        this.#store.layoutUndone();

        return this.$column()?.row ?? null;
    });

    protected readonly $title = computed(() => {
        const item = this.$item();
        const numbers = [item?.row, item?.column]
            .filter((index) => index !== undefined)
            .map((index) => `${index + 1}`);

        return {
            key: this.$column() ? 'uve.layout.settings.column' : 'uve.layout.settings.row',
            numbers
        };
    });

    /** The properties as the page shows them. */
    readonly #shown = computed<LayoutProperties>(
        () => {
            const item = this.$item();

            return item
                ? propertiesOf(this.#rows(), item)
                : { name: '', classes: [], width: null, space: null };
        },
        { equal: isEqual }
    );

    /**
     * The properties as the form has them. What the user changed stays while an earlier change is
     * saved, and goes back to what the page shows when their change is called off or fails.
     */
    protected readonly $values = linkedSignal<
        { item: LayoutTarget | null; shown: LayoutProperties; undone: number },
        LayoutProperties
    >({
        source: () => ({
            item: this.$item(),
            shown: this.#shown(),
            undone: this.#store.layoutUndone()
        }),
        computation: ({ item, shown, undone }, previous) => {
            if (
                !previous ||
                previous.source.undone !== undone ||
                !isSameTarget(previous.source.item, item)
            ) {
                return shown;
            }

            const { value, source } = previous;

            return {
                name: value.name === source.shown.name ? shown.name : value.name,
                classes: isEqual(value.classes, source.shown.classes)
                    ? shown.classes
                    : value.classes,
                width: value.width === source.shown.width ? shown.width : value.width,
                space: value.space === source.shown.space ? shown.space : value.space
            };
        }
    });
    protected readonly propertiesForm = form(this.$values);

    readonly #classes = httpResource<{ classes?: string[] }>(() => STYLE_CLASSES_URL);
    protected readonly $suggestions = signal<string[]>([]);

    /** What the user typed last, until it is saved. */
    #waiting: {
        property: keyof LayoutProperties;
        save: () => void;
        timer?: ReturnType<typeof setTimeout>;
    } | null = null;

    constructor() {
        // The handles on the page do not take the focus, so a field is not always left first
        effect(() => {
            this.$item();
            untracked(() => this.saveWaiting());
        });
        inject(DestroyRef).onDestroy(() => this.saveWaiting());
    }

    protected suggest({ query }: AutoCompleteCompleteEvent): void {
        const classes = this.#classes.hasValue() ? (this.#classes.value()?.classes ?? []) : [];

        // What the user types comes first, because any class is valid and not only the suggested ones
        this.$suggestions.set(
            [...new Set([query.trim(), ...classes.filter((name) => name.includes(query))])].filter(
                Boolean
            )
        );
    }

    /** Keeps a name to save once the user leaves the field or selects something else. */
    protected typeName(name: string): void {
        this.#wait('name', name);
    }

    /** Saves a number once the user stops changing it. */
    protected changeNumber(property: 'width' | 'space', value: string | number | null): void {
        if (typeof value === 'number') {
            this.#wait(property, value, NUMBER_DELAY);
        } else {
            this.#stopWaiting();
        }
    }

    protected saveClasses(): void {
        const item = this.$item();

        if (item) {
            this.#edit(item, { classes: this.$values().classes });
        }
    }

    /** Saves what the user typed without waiting longer, on the item it was typed for. */
    protected saveWaiting(): void {
        const save = this.#waiting?.save;

        this.#stopWaiting();
        save?.();
    }

    /** Leaves a number field: saves what was typed, or goes back when the field is empty. */
    protected leaveNumber(property: 'width' | 'space'): void {
        if (this.$values()[property] === null) {
            this.$values.update((values) => ({ ...values, [property]: this.#shown()[property] }));
        }
        this.saveWaiting();
    }

    protected add(identifier: string): void {
        const at = this.$column();

        if (at) {
            this.#store.layoutEdit((rows) =>
                hasTarget(rows, at) ? addContainer(rows, at.row, at.column, identifier) : rows
            );
        }
    }

    protected remove(index: number): void {
        const at = this.$column();

        if (at) {
            const rows = this.#rows();

            this.#store.layoutRemove(removeContainer(rows, at.row, at.column, index), [
                containersIn(rows, at)[index]
            ]);
        }
    }

    /** Moves a container one place up or down, and the focus with it. */
    protected step(from: number, by: -1 | 1): void {
        const at = this.$column();
        const to = from + by;
        const containers = [...this.$containers()];

        if (!at || !containers[to]) {
            return;
        }

        [containers[from], containers[to]] = [containers[to], containers[from]];
        this.$containers.set(containers);
        this.#store.layoutEdit((rows) =>
            hasTarget(rows, at) && containersIn(rows, at)[from]
                ? moveContainer(rows, at, from, to)
                : rows
        );
        this.$arrows()[to * this.STEPS.length + this.STEPS.indexOf(by)]?.nativeElement.focus();
    }

    /** Moves the selected row or column, which stays selected. */
    protected moveItem(to: LayoutTarget): void {
        const item = this.$item();
        const at = this.$column();
        const rows = this.#rows();

        if (at && to.column !== undefined) {
            this.#moveColumn({ row: to.row, column: to.column });
        } else if (item) {
            this.#store.layoutChange(moveRow(rows, item.row, to.row), to);
        }
    }

    /** Moves the selected column to the end of another row. */
    protected moveToRow(row: number): void {
        if (row !== this.$column()?.row) {
            this.#moveColumn({ row, column: this.#rows()[row].columns.length });
        }
    }

    #moveColumn(to: LayoutColumnPosition): void {
        const at = this.$column();

        if (!at) {
            return;
        }

        const rows = this.#rows();
        const next = moveColumn(rows, at, to);
        // A row left without columns is gone, and the ones after it moved up
        const isRowGone = next.length < rows.length && at.row < to.row;

        this.#store.layoutChange(next, { ...to, row: isRowGone ? to.row - 1 : to.row });
    }

    /** Deletes the selected row or column. */
    protected deleteItem(): void {
        const item = this.$item();
        const at = this.$column();
        const rows = this.#rows();

        if (item) {
            this.#store.layoutRemove(
                at ? deleteColumn(rows, at.row, at.column) : deleteRow(rows, item.row),
                containersIn(rows, item),
                null
            );
        }
    }

    protected close(): void {
        this.#store.layoutSelect(null);
        this.#store.setEditPanelOpen(false);
    }

    #wait<Property extends keyof LayoutProperties>(
        property: Property,
        value: LayoutProperties[Property],
        delay?: number
    ): void {
        const item = this.$item();

        if (this.#waiting?.property !== property) {
            this.saveWaiting();
        }
        this.#stopWaiting();

        if (item) {
            this.#waiting = {
                property,
                save: () => this.#edit(item, { [property]: value }),
                timer: delay ? setTimeout(() => this.saveWaiting(), delay) : undefined
            };
        }
    }

    #edit(item: LayoutTarget, properties: Partial<LayoutProperties>): void {
        this.#store.layoutEdit((rows) => changeProperties(rows, item, properties));
    }

    #stopWaiting(): void {
        clearTimeout(this.#waiting?.timer);
        this.#waiting = null;
    }
}
