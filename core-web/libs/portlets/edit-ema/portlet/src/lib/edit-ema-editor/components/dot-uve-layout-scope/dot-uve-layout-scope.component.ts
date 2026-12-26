import { Component, computed, effect, inject, signal, untracked } from '@angular/core';
import { FormsModule } from '@angular/forms';

import { ButtonModule } from 'primeng/button';
import { DialogModule } from 'primeng/dialog';
import { MessageModule } from 'primeng/message';
import { RadioButtonModule } from 'primeng/radiobutton';
import { TagModule } from 'primeng/tag';

import { DotLayoutScope } from '@dotcms/dotcms-models';
import { DotMessagePipe } from '@dotcms/ui';

import { UVEStore, UVEStoreInstance } from '../../../store/dot-uve.store';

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
        FormsModule,
        MessageModule,
        RadioButtonModule,
        TagModule
    ],
    templateUrl: './dot-uve-layout-scope.component.html',
    host: { class: 'contents' }
})
export class DotUveLayoutScopeComponent {
    protected readonly store = inject(UVEStore) as UVEStoreInstance;

    /** Bound with `ngModel`, because a signal form disables all the options of a field or none. */
    protected readonly $choice = signal<DotLayoutScope | null>(null);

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

    constructor() {
        effect(() => {
            this.store.layoutScopeQuestion();
            untracked(() => this.$choice.set(null));
        });
    }

    protected continueWithScope(): void {
        const scope = this.$choice();

        if (scope) {
            this.store.layoutChooseScope(scope);
        }
    }
}
