import {
    ChangeDetectionStrategy,
    Component,
    computed,
    effect,
    ElementRef,
    inject,
    untracked,
    viewChild
} from '@angular/core';

import { ButtonModule } from 'primeng/button';
import { PopoverModule } from 'primeng/popover';

import { DotMessagePipe } from '@dotcms/ui';

import { UVEStore, UVEStoreInstance } from '../../../store/dot-uve.store';

/**
 * Names the template of the page on the canvas, and says how the last change to it was saved. It is
 * about the page and not about the row or column that is selected, so it is over the page, as design
 * tools name a frame.
 */
@Component({
    selector: 'dot-uve-layout-status',
    imports: [ButtonModule, DotMessagePipe, PopoverModule],
    templateUrl: './dot-uve-layout-status.component.html',
    styleUrl: './dot-uve-layout-status.component.scss',
    changeDetection: ChangeDetectionStrategy.OnPush,
    host: { class: 'flex min-w-0 items-center gap-2' }
})
export class DotUveLayoutStatusComponent {
    protected readonly store = inject(UVEStore) as UVEStoreInstance;

    protected readonly $label = viewChild('label', { read: ElementRef<HTMLElement> });

    readonly #$hasOwnLayout = computed(() => !!this.store.$layoutProps().template?.anonymous);
    readonly #$pageId = computed(() => this.store.pageAsset()?.page?.identifier);

    /** `null` until it is known. */
    protected readonly $appliesTo = computed(() => {
        if (this.#$hasOwnLayout()) {
            return {
                isOwn: true,
                isEveryPage: false,
                description: 'uve.layout.scope.active.own.description'
            };
        }

        const template = this.store.layoutTemplate();
        const scope = this.store.layoutScope();

        if (!template) {
            return null;
        }

        const isOnePage = template.pageCount === 1;
        // Until its first change, the page still has the shared template
        const isEveryPage = scope !== 'PAGE' && template.everyPage.available;

        return {
            isOwn: false,
            isEveryPage,
            description: !isEveryPage
                ? 'uve.layout.scope.active.page.description'
                : scope
                  ? 'uve.layout.scope.active.template.description'
                  : isOnePage
                    ? 'uve.layout.scope.active.ask.description.one'
                    : 'uve.layout.scope.active.ask.description',
            template: template.templateTitle,
            pages: `${template.pageCount}`,
            pagesLabel: isOnePage
                ? 'uve.layout.scope.active.template.one'
                : 'uve.layout.scope.active.template',
            canSwitch: isEveryPage && template.page.available
        };
    });

    /** Whether the next change is likely one to the layout of every page. */
    protected readonly $isWarning = computed(
        () => !!this.$appliesTo()?.isEveryPage && !!this.store.$layoutItem()
    );

    /** The message of the save in progress or just done, or `null` when there is none. */
    protected readonly $message = computed(() => {
        const status = this.store.layoutSaveStatus();

        return status === 'saving' || status === 'saved' ? `uve.layout.save.${status}` : null;
    });

    constructor() {
        effect(() => {
            // The store forgets the template when the user goes to another page
            if (this.#$pageId() && !this.#$hasOwnLayout() && !this.store.layoutTemplate()) {
                untracked(() => this.store.layoutLoadTemplate());
            }
        });
    }

    /** Moves the focus off a button that goes away once it is used. */
    protected focusLabel(): void {
        this.$label()?.nativeElement.querySelector('button')?.focus();
    }
}
