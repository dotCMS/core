import { Component, computed, input, output } from '@angular/core';

import { DotColorIconComponent } from '@dotcms/ui';

export const CopyMode = {
    ALL_PAGES: 'all-pages',
    THIS_PAGE: 'this-page'
} as const;

export type CopyMode = (typeof CopyMode)[keyof typeof CopyMode];

/** One of the two answers, in the words of what is being changed. */
export interface CopyDecisionOption {
    title: string;
    /** What it does, or why it cannot be chosen. */
    description: string;
    disabled?: boolean;
}

/**
 * Asks whether a change to something that pages share is for all of them or only for this page. It
 * only asks: what uses it says what the answers mean and acts on them. What is put inside it shows
 * over the answers.
 */
@Component({
    selector: 'dot-uve-copy-decision',
    imports: [DotColorIconComponent],
    templateUrl: './dot-uve-copy-decision.component.html',
    host: { class: 'flex flex-1 min-h-0' }
})
export class DotUveCopyDecisionComponent {
    /** Left out where something around it already has a title, such as a dialog. */
    readonly title = input('');
    readonly description = input.required<string>();
    readonly allPages = input.required<CopyDecisionOption>();
    readonly thisPage = input.required<CopyDecisionOption>();

    /** The answer to show as chosen. */
    readonly selected = input<CopyMode | null>(null);

    /** Whether an answer is being acted on, and none can be given. */
    readonly busy = input(false);

    readonly chosen = output<CopyMode>();

    protected readonly $choices = computed(() => [
        { mode: CopyMode.ALL_PAGES, icon: 'dynamic_feed', option: this.allPages() },
        { mode: CopyMode.THIS_PAGE, icon: 'article', option: this.thisPage() }
    ]);
}
