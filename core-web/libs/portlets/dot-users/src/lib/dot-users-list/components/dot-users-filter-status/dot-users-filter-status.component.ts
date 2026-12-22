import { Component, computed, inject, linkedSignal } from '@angular/core';
import { FormsModule } from '@angular/forms';

import { ListboxModule } from 'primeng/listbox';
import { PopoverModule } from 'primeng/popover';

import { DotMessageService } from '@dotcms/data-access';
import { DotChipFilterComponent, DotFilterListItemComponent, DotMessagePipe } from '@dotcms/ui';

import { DotUsersListStore, DotUsersStatusFilter } from '../../store/dot-users-list.store';

/** Value of the All option: no status filter. */
const STATUS_ALL: DotUsersStatusFilter = '';

interface FilterOption {
    value: DotUsersStatusFilter;
    label: string;
}

/**
 * Status chip filter (All / Active / Inactive) for the users list, shown to
 * everyone who can open the list: they already see which accounts are
 * inactive. The selection lives in {@link DotUsersListStore}, which sends it
 * to the backend as the `status` filter.
 */
@Component({
    selector: 'dot-users-filter-status',
    imports: [
        FormsModule,
        ListboxModule,
        PopoverModule,
        DotChipFilterComponent,
        DotFilterListItemComponent,
        DotMessagePipe
    ],
    templateUrl: './dot-users-filter-status.component.html'
})
export class DotUsersFilterStatusComponent {
    readonly #store = inject(DotUsersListStore);
    readonly #dotMessageService = inject(DotMessageService);

    protected readonly options: FilterOption[] = [
        {
            value: STATUS_ALL,
            label: this.#dotMessageService.get('users.filter.status.all')
        },
        {
            value: 'active',
            label: this.#dotMessageService.get('users.filter.status.active')
        },
        {
            value: 'inactive',
            label: this.#dotMessageService.get('users.filter.status.inactive')
        }
    ];

    /** Two-way bound to the listbox. Kept in sync with the store's statusFilter. */
    protected readonly $selectedValue = linkedSignal<DotUsersStatusFilter>(() =>
        this.#store.statusFilter()
    );

    /**
     * Chip label list: empty when All is selected so the chip stays in its inactive state,
     * the selected label otherwise so the chip shows it with the remove button.
     */
    protected readonly $selections = computed(() => {
        const value = this.$selectedValue();
        if (!value) return [];
        const option = this.options.find((opt) => opt.value === value);

        return option ? [option.label] : [];
    });

    /** Sends the listbox selection to the store, which reloads the list on page 1. */
    protected onChange(): void {
        this.#store.setStatusFilter(this.$selectedValue() ?? STATUS_ALL);
    }

    /** Clears the chip back to All and reloads the list without a status filter. */
    protected onRemove(): void {
        this.$selectedValue.set(STATUS_ALL);
        this.onChange();
    }
}
