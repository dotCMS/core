import { Component, computed, effect, inject } from '@angular/core';

import { ButtonModule } from 'primeng/button';
import { DialogModule } from 'primeng/dialog';
import { MessageModule } from 'primeng/message';

import { DotMessagePipe } from '@dotcms/ui';

import { UVEStore, UVEStoreInstance } from '../../../store/dot-uve.store';
import {
    CopyMode,
    DotUveCopyDecisionComponent
} from '../dot-uve-copy-decision/dot-uve-copy-decision.component';

/**
 * Everything the user is asked and told about layout changes: whether they apply to this page or to
 * every page on its template, whether to go on with a delete, and when a save did not go through.
 */
@Component({
    selector: 'dot-uve-layout-scope',
    imports: [
        ButtonModule,
        DialogModule,
        DotMessagePipe,
        DotUveCopyDecisionComponent,
        MessageModule
    ],
    templateUrl: './dot-uve-layout-scope.component.html',
    host: { class: 'contents' }
})
export class DotUveLayoutScopeComponent {
    protected readonly store = inject(UVEStore) as UVEStoreInstance;

    /** The message of a change that went wrong, or `null` when there is none. */
    protected readonly $errorMessage = computed(() => {
        const status = this.store.layoutSaveStatus();

        return ['failed', 'stale', 'unloaded'].includes(status)
            ? `uve.layout.save.${status}`
            : null;
    });

    /** Ends the key of the text that says how many other pages use the template. */
    protected readonly $others = computed(() => {
        const others = (this.store.layoutScopeQuestion()?.pageCount ?? 0) - 1;

        return others > 1 ? '' : others === 1 ? '.one' : '.none';
    });

    protected readonly $canRetry = computed(() =>
        ['failed', 'unloaded'].includes(this.store.layoutSaveStatus())
    );

    protected readonly $deleteMessage = computed(() =>
        this.store.layoutDeleteQuestion() === 'TEMPLATE'
            ? 'uve.layout.delete.message.template'
            : 'uve.layout.delete.message.page'
    );

    protected readonly $isAsking = computed(
        () => !!this.store.layoutScopeQuestion() || !!this.store.layoutDeleteQuestion()
    );

    /** What had the focus before a question opened. */
    #opener: Element | null = null;

    constructor() {
        effect(() => {
            if (this.$isAsking()) {
                this.#opener ??= document.activeElement;
            }
        });
    }

    /** Gives the focus back once a question is closed, as the PrimeNG dialog leaves it nowhere. */
    protected restoreFocus(): void {
        // A delete asks two questions, one after the other
        if (this.$isAsking()) {
            return;
        }

        const opener = this.#opener;

        this.#opener = null;

        if (opener instanceof HTMLElement && document.activeElement === document.body) {
            opener.focus();
        }
    }

    /** Goes on with the change that waited for the answer. */
    protected choose(mode: CopyMode): void {
        this.store.layoutChooseScope(mode === CopyMode.ALL_PAGES ? 'TEMPLATE' : 'PAGE');
    }
}
