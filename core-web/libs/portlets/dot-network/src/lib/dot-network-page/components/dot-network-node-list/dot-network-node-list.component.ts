import { Component, input, output, viewChild } from '@angular/core';
import { FormsModule } from '@angular/forms';

import { Listbox, ListboxModule } from 'primeng/listbox';
import { TagModule } from 'primeng/tag';

import { DotClusterNode } from '@dotcms/dotcms-models';
import { DotMessagePipe } from '@dotcms/ui';

import { DotNetworkElapsedPipe } from '../../../utils/dot-network-elapsed.pipe';
import { NODE_STATUS_TAGS } from '../../../utils/dot-network.utils';

/** Left pane: every cluster node in a single-selection `p-listbox`. */
@Component({
    selector: 'dot-network-node-list',
    imports: [FormsModule, ListboxModule, TagModule, DotMessagePipe, DotNetworkElapsedPipe],
    templateUrl: './dot-network-node-list.component.html',
    host: { class: 'flex min-h-0 flex-col' }
})
export class DotNetworkNodeListComponent {
    readonly nodes = input.required<DotClusterNode[]>();
    readonly selectedServerId = input<string | null>(null);
    readonly currentServerId = input<string>('');

    readonly selectNode = output<string>();

    protected readonly statusTags = NODE_STATUS_TAGS;

    // Not `#private`: Angular cannot query into an ES private field.
    private readonly listbox = viewChild.required(Listbox);

    // The list fills the pane, so the listbox drops its own frame: the pane's border already
    // separates it from the detail, and a second rounded border inside it would read as a nested box.
    // Each node is its own card instead. The list's top padding matches the space above the "Nodes"
    // heading, so the heading sits evenly between the pane edge and the first card. PrimeNG marks
    // every listbox `aria-multiselectable`, even in single selection, so the list overrides it
    // (FR-051).
    protected readonly listboxPt = {
        root: { class: 'flex! flex-col! flex-1! min-h-0! border-0! rounded-none!' },
        listContainer: { class: 'flex-1! min-h-0!' },
        list: { class: 'gap-2! px-3! pt-4! pb-3!', 'aria-multiselectable': 'false' },
        option: ({ context }: { context: { selected: boolean } }) => ({
            class: [
                'rounded-md! border! border-solid! text-color!',
                context.selected ? 'border-primary! bg-primary-50!' : 'border-surface-200!'
            ]
        })
    };

    /**
     * Clicking or activating the selected option again makes a single-selection listbox clear its
     * own value and emit `null`. A node stays selected at all times, so that is not forwarded, and
     * the listbox gets the selection back: the one-way `ngModel` input did not change, so nothing
     * else would restore it, and the entry would look and be announced as deselected.
     */
    protected onChange(serverId: string | null): void {
        if (serverId) {
            this.selectNode.emit(serverId);

            return;
        }

        this.listbox().writeValue(this.selectedServerId());
    }
}
