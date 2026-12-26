import { httpResource } from '@angular/common/http';
import { Component, computed, inject, linkedSignal, model, signal } from '@angular/core';
import { form, FormField, max, min } from '@angular/forms/signals';

import { AutoCompleteCompleteEvent, AutoCompleteModule } from 'primeng/autocomplete';
import { ButtonModule } from 'primeng/button';
import { DialogModule } from 'primeng/dialog';
import { InputNumberModule } from 'primeng/inputnumber';

import { DotMessagePipe } from '@dotcms/ui';
import { isEqual } from '@dotcms/utils';

import { UVEStore, UVEStoreInstance } from '../../../store/dot-uve.store';
import {
    addContainer,
    containersIn,
    detailsOf,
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

interface LayoutItemForm {
    classes: string[];
    width: number;
    space: number;
}

/**
 * Edits one row or column: its style classes, and for a column also its width, the empty space
 * before it and its containers. Opened from the page and from Layers.
 */
@Component({
    selector: 'dot-uve-layout-item-dialog',
    imports: [
        AutoCompleteModule,
        ButtonModule,
        DialogModule,
        DotMessagePipe,
        DotUveContainerSelectComponent,
        FormField,
        InputNumberModule
    ],
    templateUrl: './dot-uve-layout-item-dialog.component.html'
})
export class DotUveLayoutItemDialogComponent {
    readonly #store = inject(UVEStore) as UVEStoreInstance;

    /** The row or column to edit; `null` closes the dialog. */
    readonly $target = model<LayoutTarget | null>(null, { alias: 'target' });

    readonly #rows = computed(() => this.#store.pageAsset()?.layout?.body?.rows ?? []);

    /** The target, once the layout still has it. */
    protected readonly $item = computed(() => {
        const target = this.$target();
        const row = target && this.#rows()[target.row];

        return row && (target.column === undefined || row.columns[target.column]) ? target : null;
    });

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

    readonly #saved = computed<LayoutItemForm>(() => {
        const item = this.$item();
        const at = this.$column();

        return {
            classes: item
                ? detailsOf(this.#rows(), item).styleClass.split(/\s+/).filter(Boolean)
                : [],
            width: at ? this.#rows()[at.row].columns[at.column].width : 1,
            space: at ? spaceBefore(this.#rows(), at.row, at.column) : 0
        };
    });
    protected readonly $values = linkedSignal(() => this.#saved());
    protected readonly itemForm = form(this.$values, (item) => {
        min(item.width, 1);
        max(item.width, () => this.$limits().width);
        min(item.space, 0);
        max(item.space, () => this.$limits().space);
    });

    readonly #classes = httpResource<{ classes?: string[] }>(() =>
        this.$item() ? STYLE_CLASSES_URL : undefined
    );
    protected readonly $suggestions = signal<string[]>([]);

    protected suggest({ query }: AutoCompleteCompleteEvent): void {
        const classes = this.#classes.hasValue() ? (this.#classes.value()?.classes ?? []) : [];

        // What the user types comes first, because any class is valid and not only the suggested ones
        this.$suggestions.set(
            [...new Set([query.trim(), ...classes.filter((name) => name.includes(query))])].filter(
                Boolean
            )
        );
    }

    protected submit(event: Event): void {
        event.preventDefault();
        const item = this.$item();
        const at = this.$column();

        if (!item || this.itemForm().invalid()) {
            return;
        }

        const { classes, width, space } = this.$values();
        const saved = this.#saved();

        if (isEqual(this.$values(), saved)) {
            this.close();

            return;
        }

        const { name } = detailsOf(this.#rows(), item);
        let rows = setDetails(this.#rows(), item, { name, styleClass: classes.join(' ') });

        if (at && space !== saved.space) {
            rows = setSpaceBefore(rows, at.row, at.column, space);
        }
        // Moving the left edge changes the width too, so a width the user typed is set last
        if (at && width !== saved.width) {
            rows = resizeColumn(rows, at.row, at.column, width);
        }

        this.close();
        this.#store.layoutChange(rows);
    }

    protected add(identifier: string): void {
        const at = this.$column();

        if (at) {
            this.close();
            this.#store.layoutChange(addContainer(this.#rows(), at.row, at.column, identifier));
        }
    }

    protected remove(index: number): void {
        const at = this.$column();

        if (at) {
            const removed = containersIn(this.#rows(), at)[index];

            this.close();
            this.#store.layoutRemove(removeContainer(this.#rows(), at.row, at.column, index), [
                removed
            ]);
        }
    }

    protected close(): void {
        this.$target.set(null);
    }
}
