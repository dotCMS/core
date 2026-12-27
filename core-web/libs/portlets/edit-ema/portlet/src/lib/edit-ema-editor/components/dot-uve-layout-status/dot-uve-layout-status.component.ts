import { Component, computed, inject } from '@angular/core';

import { ButtonModule } from 'primeng/button';
import { PopoverModule } from 'primeng/popover';

import { DotMessagePipe } from '@dotcms/ui';

import { UVEStore, UVEStoreInstance } from '../../../store/dot-uve.store';

/**
 * What layout changes apply to, and how the last one was saved. It is about the page and not about
 * the row or column that is selected, so it is in the bar over the page.
 */
@Component({
    selector: 'dot-uve-layout-status',
    imports: [ButtonModule, DotMessagePipe, PopoverModule],
    templateUrl: './dot-uve-layout-status.component.html',
    host: { class: 'flex items-center gap-2' }
})
export class DotUveLayoutStatusComponent {
    protected readonly store = inject(UVEStore) as UVEStoreInstance;

    /** `null` until it is known: the user chooses at the first change to a shared layout. */
    protected readonly $appliesTo = computed(() => {
        if (this.store.$layoutProps().template?.anonymous) {
            return {
                isEveryPage: false,
                label: 'uve.layout.scope.active.own',
                shortLabel: 'uve.layout.scope.active.own.short',
                description: 'uve.layout.scope.active.own.description',
                pages: '',
                template: ''
            };
        }

        if (this.store.layoutScope() !== 'TEMPLATE') {
            return null;
        }

        const { pageCount = 0, templateTitle = '' } = this.store.layoutTemplate() ?? {};

        return {
            isEveryPage: true,
            label:
                pageCount === 1
                    ? 'uve.layout.scope.active.template.one'
                    : 'uve.layout.scope.active.template',
            shortLabel:
                pageCount === 1
                    ? 'uve.layout.scope.active.template.one.short'
                    : 'uve.layout.scope.active.template.short',
            description: 'uve.layout.scope.active.template.description',
            pages: `${pageCount}`,
            template: templateTitle
        };
    });

    /** The message of the save in progress or just done, or `null` when there is none. */
    protected readonly $message = computed(() => {
        const status = this.store.layoutSaveStatus();

        return status === 'saving' || status === 'saved' ? `uve.layout.save.${status}` : null;
    });
}
