import { httpResource } from '@angular/common/http';
import {
    Component,
    computed,
    DestroyRef,
    effect,
    inject,
    linkedSignal,
    signal,
    untracked
} from '@angular/core';
import { form, FormField } from '@angular/forms/signals';

import { AutoCompleteCompleteEvent, AutoCompleteModule } from 'primeng/autocomplete';
import { ButtonModule } from 'primeng/button';
import { InputNumberModule } from 'primeng/inputnumber';
import { InputTextModule } from 'primeng/inputtext';

import { DotPageAssetLayoutRow } from '@dotcms/types';
import { DotMessagePipe } from '@dotcms/ui';
import { isEqual } from '@dotcms/utils';

import { UVEStore, UVEStoreInstance } from '../../../store/dot-uve.store';
import {
    addContainer,
    containersIn,
    detailsOf,
    hasTarget,
    LayoutTarget,
    maxColumnWidth,
    maxSpaceBefore,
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
 * classes, and for a column also its containers, width and the empty space before it. Each change
 * is saved when the user leaves the field, or soon after for one made in steps.
 */
@Component({
    selector: 'dot-uve-layout-properties',
    imports: [
        AutoCompleteModule,
        ButtonModule,
        DotMessagePipe,
        DotUveContainerSelectComponent,
        FormField,
        InputNumberModule,
        InputTextModule
    ],
    templateUrl: './dot-uve-layout-properties.component.html',
    host: { class: 'flex h-full flex-col' }
})
export class DotUveLayoutPropertiesComponent {
    readonly #store = inject(UVEStore) as UVEStoreInstance;

    readonly #rows = computed(() => this.#store.pageAsset()?.layout?.body?.rows ?? []);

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

    protected readonly $containers = computed(() => {
        const at = this.$column();
        const known = this.#store.pageAsset()?.containers ?? {};

        return at
            ? containersIn(this.#rows(), at).map(
                  ({ identifier }) => known[identifier]?.container?.title ?? identifier
              )
            : [];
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
