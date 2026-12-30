import { signalMethod } from '@ngrx/signals';

import { Clipboard } from '@angular/cdk/clipboard';
import {
    afterNextRender,
    ChangeDetectionStrategy,
    Component,
    computed,
    DestroyRef,
    ElementRef,
    forwardRef,
    inject,
    Injector,
    input,
    signal,
    viewChild,
    booleanAttribute
} from '@angular/core';
import { NG_VALUE_ACCESSOR } from '@angular/forms';

import { ButtonModule } from 'primeng/button';
import { IconFieldModule } from 'primeng/iconfield';
import { InputGroupModule } from 'primeng/inputgroup';
import { InputGroupAddonModule } from 'primeng/inputgroupaddon';
import { InputIconModule } from 'primeng/inputicon';
import { InputTextModule } from 'primeng/inputtext';
import { Popover, PopoverModule } from 'primeng/popover';
import { ScrollerLazyLoadEvent, ScrollerModule } from 'primeng/scroller';
import { SkeletonModule } from 'primeng/skeleton';
import { TooltipModule } from 'primeng/tooltip';

import { TreeNodeItem, TreeNodeSelectItem } from '@dotcms/dotcms-models';
import {
    DotFolderSearchResultsComponent,
    DotFolderTreeComponent,
    DotFolderNamePipe,
    DotMessagePipe,
    DotTruncatedLabelComponent
} from '@dotcms/ui';

import { alignOverlayLeftToTrigger } from './host-folder-field-overlay.utils';

import { BaseControlValueAccessor } from '../../../shared/base-control-value-accesor';
import { HostFolderFiledStore } from '../../store/host-folder-field.store';

/**
 * Site/Folder selector field: a trigger showing the current selection that opens an
 * overlay with a Sites list and a lazily-loaded, paginated Folders tree. The selection
 * is staged in the overlay and only persisted to the form control when "Select" is
 * clicked; closing the overlay without selecting discards the pending change.
 *
 * @export
 * @class DotHostFolderFieldComponent
 */
@Component({
    selector: 'dot-host-folder-field',
    imports: [
        InputGroupModule,
        InputGroupAddonModule,
        PopoverModule,
        ScrollerModule,
        SkeletonModule,
        DotFolderTreeComponent,
        DotTruncatedLabelComponent,
        DotFolderSearchResultsComponent,
        ButtonModule,
        TooltipModule,
        IconFieldModule,
        InputIconModule,
        InputTextModule,
        DotMessagePipe,
        DotFolderNamePipe
    ],
    templateUrl: './host-folder-field.component.html',
    changeDetection: ChangeDetectionStrategy.OnPush,
    host: {
        class: 'flex items-center w-full',
        // Here, not on `dot-card-field`: the picker also renders outside the editor's fields.
        '[attr.aria-busy]': '$isLoading() || null'
    },
    providers: [
        HostFolderFiledStore,
        {
            multi: true,
            provide: NG_VALUE_ACCESSOR,
            useExisting: forwardRef(() => DotHostFolderFieldComponent)
        }
    ]
})
export class DotHostFolderFieldComponent extends BaseControlValueAccessor<string> {
    /**
     * A signal that holds the error state of the field.
     * It is used to display the error state of the field.
     */
    $hasError = input.required<boolean>({ alias: 'hasError' });
    /**
     * A signal that holds the required state of the field.
     * It is used to display the required state of the field.
     */
    $isRequired = input.required<boolean>({ alias: 'isRequired' });

    /**
     * The id the field's label points at, so the two are associated.
     *
     * This field has no native form control — the affordance is a button that opens a tree picker
     * — so without an explicit id there is nothing for `<label for>` to reach, and a screen reader
     * announces the control with no name.
     */
    $controlId = input<string>('', { alias: 'controlId' });

    /**
     * Whether to render this component's own trigger — the input-styled button and its
     * copy-to-clipboard action.
     *
     * Set it to `false` and project a trigger through the `[hostFolderTrigger]` slot instead. The
     * component keeps owning the browser — sites, folder tree, in-site search, Select/Cancel — and
     * the caller decides what summons it.
     *
     * The seam exists because the relationship picker needs a **filter chip**, matching the Locale
     * chip beside it, not something shaped like a form input. Restyling this trigger for that case
     * would put picker looks inside a content-type field, and hiding its parts one input at a time
     * (`showCopy`, then the next one) is a slope with no bottom.
     *
     * Defaults to `true`, so every existing call site is unchanged.
     */
    $showDefaultTrigger = input(true, {
        alias: 'showDefaultTrigger',
        transform: booleanAttribute
    });
    /**
     * Reference to the overlay panel, used to close it programmatically after
     * committing a selection.
     */
    $overlay = viewChild<Popover>(Popover);
    /**
     * References to the overlay search inputs, used to restore focus after clearing.
     */
    $sitesSearchInput = viewChild<ElementRef<HTMLInputElement>>('sitesSearchInput');
    $folderSearchInput = viewChild<ElementRef<HTMLInputElement>>('folderSearchInput');
    /**
     * Reference to the folders tree, used to scroll the selected node into view when the
     * overlay opens.
     */
    $folderTree = viewChild<DotFolderTreeComponent>('folderTree');
    /**
     * A readonly instance of the HostFolderFiledStore injected into the component.
     * This store is used to manage the state and actions related to the host folder field.
     */
    readonly store = inject(HostFolderFiledStore);

    /** Whether the sites and folder tree are still loading; ends on error too. */
    override readonly $isLoading = this.store.showTriggerLoading;

    /**
     * Whether the path was just copied, used to briefly show a check icon on the copy button.
     */
    readonly $pathCopied = signal(false);

    /**
     * The trigger button's width, applied to the overlay panel so it matches the field's width.
     */
    readonly $overlayWidth = signal<string | null>(null);

    /**
     * Removes PrimeNG's default popover content padding; sections manage their own spacing.
     * PrimeNG's own (unlayered) styles set `border: 1px solid var(--p-popover-border-color)`,
     * which beats a Tailwind `border-gray-300` utility class regardless of source order since
     * Tailwind utilities live in a CSS layer. Overriding the CSS variable via inline style is
     * the only way to make the popover border match the internal border-gray-300 dividers.
     */
    protected readonly popoverPt = {
        root: {
            class: 'overflow-hidden',
            style: { '--p-popover-border-color': 'var(--p-inputtext-border-color)' }
        },
        content: { class: '!p-0 overflow-hidden' }
    };

    /**
     * PrimeNG tooltip text uses `white-space: pre-line` and `word-break: break-word`, and the
     * root caps width at `--p-tooltip-max-width` (12.5rem). Inline overrides keep site hostnames
     * on one line; Tailwind classes on tooltipStyleClass do not reach `.p-tooltip-text`.
     */
    protected readonly siteTooltipPt = {
        root: { style: { maxWidth: 'none' } },
        text: { style: { whiteSpace: 'nowrap', wordBreak: 'normal' } }
    };

    /**
     * Removes PrimeNG's default tree padding; the folders section manages its own spacing.
     * Search results use top-aligned icons and roomier row spacing to match the design.
     * PrimeNG sets node gap/padding via CSS variables (`--p-tree-node-gap`, etc.) which beat
     * Tailwind gap utilities, so search-mode spacing is applied through inline style overrides.
     */
    protected readonly treePt = computed(() => {
        const isSearching = this.store.isSearching();

        return {
            root: { class: '!p-0 flex h-full min-h-0 min-w-0 w-full flex-col overflow-hidden' },
            wrapper: { class: 'min-w-0 overflow-x-hidden' },
            rootChildren: isSearching
                ? {
                      class: 'min-w-0 w-full overflow-x-hidden',
                      style: { '--p-tree-gap': '0.5rem' }
                  }
                : { class: 'min-w-0 w-full overflow-x-hidden' },
            node: { class: 'min-w-0 max-w-full' },
            nodeChildren: { class: 'min-w-0 overflow-x-hidden' },
            nodeContent: isSearching
                ? {
                      class: 'max-w-full overflow-hidden !items-start',
                      style: {
                          '--p-tree-node-gap': '1rem',
                          '--p-tree-node-padding': '0.5rem'
                      }
                  }
                : { class: 'max-w-full overflow-hidden' },
            nodeIcon: isSearching ? { class: 'mt-1 shrink-0 self-start' } : undefined,
            nodeLabel: { class: 'leading-snug' }
        };
    });

    /**
     * Clips horizontal overflow from PrimeNG Scroller so long site names do not scroll sideways.
     */
    protected readonly scrollerPt = {
        root: { class: 'min-h-0 h-full w-full overflow-x-hidden' },
        content: { class: 'w-full max-w-full overflow-x-hidden' }
    };

    protected readonly trackBySiteKey = (_index: number, site: TreeNodeItem) => site.key;

    readonly #destroyRef = inject(DestroyRef);
    readonly #injector = inject(Injector);
    readonly #clipboard = inject(Clipboard);
    #copyResetTimer: ReturnType<typeof setTimeout> | undefined;
    #overlayTrigger: HTMLElement | null = null;

    constructor() {
        super();
        this.handlePathToSaveChange(this.store.pathToSave);
        this.handleChangeValue(this.$value);
        this.#destroyRef.onDestroy(() => clearTimeout(this.#copyResetTimer));
    }

    /**
     * Shows the value the form writes, even when it is the value the form wrote last time.
     *
     * The base class only stores the value, and the tree reloads when that stored value changes.
     * Picking a folder in the browser changes the selected node but not the stored value, so when
     * the form writes back its previous value (a reset after the editor picked another folder),
     * the tree is reloaded on that value here. Otherwise the old folder would stay selected and
     * choosing it again would emit nothing, because the selection would not change.
     *
     * @param value The `hostname:/path/` value from the form.
     */
    override writeValue(value: string): void {
        if (value === this.$value() && value !== this.store.pathToSave()) {
            this.store.loadSites({ path: value, isRequired: this.$isRequired() });

            return;
        }

        super.writeValue(value);
    }

    /**
     * Activates a **projected** trigger from the keyboard.
     *
     * Needed because a projected trigger need not be a native `<button>`. The filter chip the
     * relationship picker projects is a `role="button"` host that turns Enter and Space into its
     * own Angular output, and an Angular output does not dispatch a bubbling DOM click — so the
     * wrapper's `click` listener never heard it. The chip was focusable, announced itself as a
     * button, and did nothing on Enter while the mouse worked.
     *
     * `preventDefault` is what keeps this safe for the other case. On a native `<button>` the
     * browser synthesises a click from Enter and Space, which would reach the wrapper's `click`
     * listener and toggle the overlay a second time — opening and closing it in one keystroke.
     * Suppressing the default stops that click being generated, so either kind of trigger
     * activates exactly once.
     */
    onProjectedTriggerKeydown(event: Event): void {
        event.preventDefault();
        this.toggleOverlay(event);
    }

    /**
     * Toggles the selector overlay, keeping the trigger and the store's `overlayOpen`
     * flag in sync (the overlay panel drives visibility; the store drives icon state).
     */
    toggleOverlay(event: Event): void {
        if (this.$isInteractionDisabled()) {
            return;
        }

        const trigger = event.currentTarget as HTMLElement;
        this.#overlayTrigger = trigger;
        this.$overlayWidth.set(`${trigger.offsetWidth}px`);
        this.$overlay()?.toggle(event, trigger);
    }

    /**
     * Opens the overlay, left-aligns it to the trigger, and scrolls the selected folder into view.
     */
    onOverlayShow(): void {
        this.store.openOverlay();
        afterNextRender(
            () => {
                this.#alignPopoverToTrigger();
                this.#scrollSelectedFolderIntoView();
            },
            { injector: this.#injector }
        );
    }

    /**
     * Selects a site in the overlay's Sites list.
     */
    onSiteSelect(site: TreeNodeItem): void {
        this.store.selectSite(site);
    }

    /**
     * Stages a folder as the pending selection when clicked in the Folders tree.
     */
    onFolderSelect(event: TreeNodeSelectItem): void {
        this.store.setPendingNode(event.node);
    }

    /**
     * Stages a folder picked from the flat search results.
     *
     * Separate from {@link onFolderSelect} only because the shared list emits the node directly,
     * while `p-tree` wraps it in a select event. Same effect.
     */
    onSearchResultSelect(node: TreeNodeItem): void {
        this.store.setPendingNode(node);
    }

    /**
     * Lazily loads a folder's children the first time it's expanded.
     */
    onFolderExpand(event: TreeNodeSelectItem): void {
        this.store.expandNode(event);
    }

    /**
     * Forwards the search input's value to the store, which debounces and validates
     * the minimum length before querying the backend.
     */
    onSearchInput(event: Event): void {
        this.store.search(this.#readInputValue(event));
    }

    /**
     * Forwards the sites search input's value to the store for debounced API search.
     */
    onSiteSearchInput(event: Event): void {
        this.store.filterSites(this.#readInputValue(event));
    }

    /**
     * Clears the sites search and restores focus to the input.
     */
    clearSitesSearch(): void {
        this.store.filterSites('');
        this.#focusSearchInput(this.$sitesSearchInput());
    }

    /**
     * Clears the folders search and restores focus to the input.
     */
    clearFolderSearch(): void {
        this.store.search('');
        this.#focusSearchInput(this.$folderSearchInput());
    }

    /**
     * Loads more sites when the virtual scroller approaches the end of the list.
     */
    onSitesLazyLoad(event: ScrollerLazyLoadEvent): void {
        if (!this.#shouldLoadMoreSites(event)) {
            return;
        }

        this.store.loadMoreSites();
    }

    #shouldLoadMoreSites(event: ScrollerLazyLoadEvent): boolean {
        if (
            event?.first === undefined ||
            Number.isNaN(Number(event.first)) ||
            (event?.last !== undefined && Number.isNaN(Number(event.last)))
        ) {
            return false;
        }

        const pagination = this.store.sitesPagination();

        if (pagination.loading || !pagination.hasMore) {
            return false;
        }

        const currentCount = this.store.sites().length;

        if (currentCount === 0) {
            return false;
        }

        const last = event.last !== undefined ? Number(event.last) : Number(event.first);
        const itemsNeeded = last + 1;

        // Only fetch when the viewport needs items beyond what is already loaded.
        if (itemsNeeded <= currentCount) {
            return false;
        }

        return true;
    }

    #readInputValue(event: Event): string {
        return (event.target as HTMLInputElement).value;
    }

    #focusSearchInput(inputRef: ElementRef<HTMLInputElement> | undefined): void {
        afterNextRender(() => inputRef?.nativeElement.focus(), { injector: this.#injector });
    }

    #alignPopoverToTrigger(): void {
        const trigger = this.#overlayTrigger;
        const container = this.$overlay()?.container;

        if (!trigger || !container) {
            return;
        }

        alignOverlayLeftToTrigger(trigger, container);
    }

    /**
     * Formats a search-result folder node as a human-readable breadcrumb for the
     * secondary label line (hostname + folder segments joined with ` / `).
     */

    /**
     * Loads the next page for the level owning the "Load more" sentinel node clicked.
     * In search mode, that's the next page of search results; otherwise `node.parent` is
     * the folder whose children are being paginated, or `undefined` for the root-level
     * sentinel (which maps to `loadMore(null)`).
     */
    onLoadMoreNode(node: TreeNodeItem, event?: Event): void {
        event?.stopPropagation();

        if (this.store.isSearching()) {
            this.store.loadMoreSearchResults();

            return;
        }

        this.store.loadMore(node.parent ?? null);
    }

    /**
     * Persists the pending selection and closes the overlay.
     */
    onSelect(): void {
        this.store.commit();
        this.$overlay()?.hide();
    }

    /**
     * Copies the full site/folder path to the clipboard.
     */
    copyPath(): void {
        const path = this.store.copyPath();
        if (!path) {
            return;
        }

        clearTimeout(this.#copyResetTimer);
        if (this.#clipboard.copy(path)) {
            this.$pathCopied.set(true);
            this.#copyResetTimer = setTimeout(() => this.$pathCopied.set(false), 1500);
        }
    }

    /**
     * Scrolls the selected folder node into view within the tree. Retries on the next
     * animation frame while the initial folders request is still loading, up to a small
     * bound, since the selected node only exists in the DOM once its ancestors are rendered.
     */
    #scrollSelectedFolderIntoView(attempt = 0): void {
        if (!this.store.overlayOpen() || !this.store.treeSelection()) {
            return;
        }

        if (this.store.foldersLoading()) {
            if (attempt < 10) {
                requestAnimationFrame(() => this.#scrollSelectedFolderIntoView(attempt + 1));
            }

            return;
        }

        const folderTree = this.$folderTree();
        const treeRoot = (folderTree?.tree()?.el?.nativeElement ??
            folderTree?.elementRef.nativeElement) as HTMLElement | undefined;
        const selectedNode = treeRoot?.querySelector<HTMLElement>(
            '.p-tree-node-content.p-tree-node-selected'
        );

        selectedNode?.scrollIntoView({ block: 'nearest' });
    }

    /**
     * A signal that handles the path to save change of the field.
     * It is used to save the path to the field.
     */
    readonly handlePathToSaveChange = signalMethod<string>((pathToSave) => {
        if (pathToSave === null || pathToSave === undefined || !this.onChange || !this.onTouched) {
            return;
        }

        this.onChange(pathToSave);
        this.onTouched();
    });

    /**
     * A signal that handles the change value of the field.
     * It is used to load the sites based on the current path.
     */
    readonly handleChangeValue = signalMethod<string>((currentPath) => {
        this.store.loadSites({
            path: currentPath,
            isRequired: this.$isRequired()
        });
    });
}
