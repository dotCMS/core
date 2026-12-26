import { Component, computed, inject } from '@angular/core';

import { ButtonModule } from 'primeng/button';
import { DialogModule } from 'primeng/dialog';
import { MessageModule } from 'primeng/message';
import { TagModule } from 'primeng/tag';

import { DotMessagePipe } from '@dotcms/ui';

import { UVEStore, UVEStoreInstance } from '../../../store/dot-uve.store';
import {
    CopyMode,
    DotUveCopyDecisionComponent
} from '../dot-uve-copy-decision/dot-uve-copy-decision.component';

/**
 * Everything the user is asked and told about layout changes: whether they apply to this page or to
 * every page on its template, how much content a delete takes away, and how the last save went.
 */
@Component({
    selector: 'dot-uve-layout-scope',
    imports: [
        ButtonModule,
        DialogModule,
        DotMessagePipe,
        DotUveCopyDecisionComponent,
        MessageModule,
        TagModule
    ],
    templateUrl: './dot-uve-layout-scope.component.html',
    host: { class: 'contents' }
})
export class DotUveLayoutScopeComponent {
    protected readonly store = inject(UVEStore) as UVEStoreInstance;

    protected readonly $hasOwnLayout = computed(
        () => !!this.store.$layoutProps().template?.anonymous
    );

    protected readonly $isForEveryPage = computed(
        () => !this.$hasOwnLayout() && this.store.layoutScope() === 'TEMPLATE'
    );

    /** The message of the save in progress or just done, or `null` when there is none. */
    protected readonly $statusMessage = computed(() => {
        const status = this.store.layoutSaveStatus();

        return status === 'saving' || status === 'saved' ? `uve.layout.save.${status}` : null;
    });

    /** The message of a save that did not go through, or `null` when there is none. */
    protected readonly $errorMessage = computed(() => {
        const status = this.store.layoutSaveStatus();

        return status === 'failed' || status === 'stale' ? `uve.layout.save.${status}` : null;
    });

    protected readonly $canRetry = computed(() => this.store.layoutSaveStatus() === 'failed');

    protected readonly $deleteMessage = computed(() =>
        this.store.layoutDeleteQuestion()?.scope === 'TEMPLATE'
            ? 'uve.layout.delete.message.template'
            : 'uve.layout.delete.message.page'
    );

    /** Goes on with the change that waited for the answer. */
    protected choose(mode: CopyMode): void {
        this.store.layoutChooseScope(mode === CopyMode.ALL_PAGES ? 'TEMPLATE' : 'PAGE');
    }
}
