import { NgTemplateOutlet } from '@angular/common';
import { ChangeDetectionStrategy, Component, input } from '@angular/core';

import { DividerModule } from 'primeng/divider';
import { SkeletonModule } from 'primeng/skeleton';
import { TabsModule } from 'primeng/tabs';

import { DotMessagePipe } from '@dotcms/ui';

import { getStoredUIState } from '../../utils/functions.util';

/**
 * What the Edit Content editor shows while it loads, shaped like the editor itself: the tab bar,
 * a sample of the fields a content type is made of (text, rich text, a two-column row, options
 * and a field with a hint) and, when it is open, the sidebar with its workflow actions,
 * information and locales. The layout does not jump when the content arrives (#38965).
 *
 * The editor shows it until the content loads, and the side panel shows it from the moment it
 * opens, while the editor's chunk loads, so the two read as one continuous loading.
 */
@Component({
    selector: 'dot-edit-content-skeleton',
    imports: [NgTemplateOutlet, DividerModule, SkeletonModule, TabsModule, DotMessagePipe],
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

    /** How wide each option's label is in the checkbox field's placeholder. */
    protected readonly options = ['96px', '120px', '80px'];

    /** The sidebar's tabs: Actions, History and Comments. */
    protected readonly sidebarTabs = [0, 1, 2];
}
