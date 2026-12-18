import { ChangeDetectionStrategy, Component, input } from '@angular/core';

import { SkeletonModule } from 'primeng/skeleton';

import { DotMessagePipe } from '@dotcms/ui';

import { getStoredUIState } from '../../utils/functions.util';

/** One field's placeholder: how wide its label is and how tall its input. */
interface SkeletonField {
    labelWidth: string;
    inputHeight: string;
}

/**
 * The fields the skeleton stands in for: short inputs, then a tall one (a WYSIWYG, a Block Editor,
 * a text area), then short ones again, as most content types are laid out.
 */
const SKELETON_FIELDS: readonly SkeletonField[] = [
    { labelWidth: '6rem', inputHeight: '2.5rem' },
    { labelWidth: '9rem', inputHeight: '2.5rem' },
    { labelWidth: '7rem', inputHeight: '10rem' },
    { labelWidth: '5rem', inputHeight: '2.5rem' },
    { labelWidth: '8rem', inputHeight: '2.5rem' }
];

/**
 * What the Edit Content editor shows while it loads, shaped like the editor itself: the tab bar,
 * a column of fields (a label and an input each) and, when it is open, the sidebar. The layout
 * does not jump when the content arrives (#38965).
 *
 * The editor shows it until the content loads, and the side panel shows it from the moment it
 * opens, while the editor's chunk loads, so the two read as one continuous loading.
 */
@Component({
    selector: 'dot-edit-content-skeleton',
    imports: [SkeletonModule, DotMessagePipe],
    templateUrl: './dot-edit-content-skeleton.component.html',
    changeDetection: ChangeDetectionStrategy.OnPush,
    host: { class: 'block size-full' }
})
export class DotEditContentSkeletonComponent {
    /**
     * Whether to stand in for the sidebar too. Defaults to the author's saved preference, which is
     * what the editor opens with, for when the skeleton shows before the editor's store exists.
     */
    readonly $showSidebar = input<boolean>(getStoredUIState().isSidebarOpen, {
        alias: 'showSidebar'
    });

    protected readonly fields = SKELETON_FIELDS;

    /** The sidebar's tabs: Actions, History and Comments. */
    protected readonly sidebarTabs = [0, 1, 2];
}
