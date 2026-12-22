import { signalMethod } from '@ngrx/signals';

import { NgTemplateOutlet } from '@angular/common';
import {
    ChangeDetectionStrategy,
    Component,
    computed,
    DestroyRef,
    effect,
    inject,
    input,
    OnInit,
    output,
    signal,
    untracked,
    ViewChild,
    viewChild
} from '@angular/core';
import { takeUntilDestroyed, toObservable } from '@angular/core/rxjs-interop';
import { FormControl, ReactiveFormsModule } from '@angular/forms';

import { MenuItem, MessageService } from 'primeng/api';
import { ButtonModule } from 'primeng/button';
import { ContextMenu } from 'primeng/contextmenu';
import { IconFieldModule } from 'primeng/iconfield';
import { InputIconModule } from 'primeng/inputicon';
import { InputTextModule } from 'primeng/inputtext';
import { Menu } from 'primeng/menu';
import { PaginatorModule, PaginatorState } from 'primeng/paginator';
import { PopoverModule } from 'primeng/popover';
import { SkeletonModule } from 'primeng/skeleton';

import { debounceTime, distinctUntilChanged, filter, skipWhile, take } from 'rxjs/operators';

import { DotFavoriteContentTypeService, DotMessageService } from '@dotcms/data-access';
import {
    DEFAULT_VARIANT_ID,
    DotPaletteSortOption,
    DotPaletteViewMode
} from '@dotcms/dotcms-models';
import { GlobalStore } from '@dotcms/store';
import { DotMessagePipe } from '@dotcms/ui';

import { DotPaletteListStore } from './store/store';

import {
    DotCMSPaletteContentType,
    DotPaletteListStatus,
    DotPaletteSearchParams,
    DotUVEPaletteListTypes,
    DotUVEPaletteListView
} from '../../models';
import {
    buildPaletteMenuItems,
    DotUVEPaletteEmptyMessage,
    EMPTY_MESSAGE_CONTENTLETS,
    EMPTY_MESSAGE_SEARCH,
    EMPTY_MESSAGES,
    LOADING_ROWS_MOCK,
    PALETTE_MENU_VIEW_SECTION_ID
} from '../../utils';
import { DotFavoriteSelectorComponent } from '../dot-favorite-selector/dot-favorite-selector.component';
import { DotUvePaletteContentletComponent } from '../dot-uve-palette-contentlet/dot-uve-palette-contentlet.component';
import { DotUVEPaletteContenttypeComponent } from '../dot-uve-palette-contenttype/dot-uve-palette-contenttype.component';

const EMPTY_SEARCH_PARAMS: Partial<DotPaletteSearchParams> = {
    selectedContentType: '',
    filter: '',
    page: 1
};

const DEBOUNCE_TIME = 300;

/**
 * Presentational component for displaying and managing a list of content types in the UVE palette.
 * Supports grid/list view modes, sorting, filtering, and pagination.
 *
 * Receives all required state via @Input properties from parent container.
 * Does not inject UVEStore directly - follows container/presentational pattern.
 *
 * @example
 * ```html
 * <dot-uve-palette-list
 *   [listType]="type"
 *   [languageId]="languageId"
 *   [pagePath]="pagePath"
 *   [variantId]="variantId" />
 * ```
 */
@Component({
    selector: 'dot-uve-palette-list',
    imports: [
        NgTemplateOutlet,
        ReactiveFormsModule,
        DotUVEPaletteContenttypeComponent,
        DotUvePaletteContentletComponent,
        ButtonModule,
        IconFieldModule,
        InputIconModule,
        InputTextModule,
        Menu,
        PaginatorModule,
        SkeletonModule,
        PopoverModule,
        DotFavoriteSelectorComponent,
        DotMessagePipe,
        ContextMenu
    ],
    templateUrl: './dot-uve-palette-list.component.html',
    changeDetection: ChangeDetectionStrategy.OnPush,
    host: {
        class: 'flex flex-col w-full h-full min-h-0 overflow-hidden'
    }
})
export class DotUvePaletteListComponent implements OnInit {
    @ViewChild('menu') menu!: Menu;
    @ViewChild('cm') contextMenu?: ContextMenu;
    readonly $favoritesPanel = viewChild<DotFavoriteSelectorComponent>('favoritesPanel');

    /**
     * Input properties passed down from parent container.
     * Container pattern: parent reads from store, child receives via props.
     */
    $type = input.required<DotUVEPaletteListTypes>({ alias: 'listType' });
    // Optional context — only used by the page-scoped list types (UVE). Page-agnostic
    // list types (e.g. Content Drive) ignore these, so they default to safe values.
    $languageId = input<number>(1, { alias: 'languageId' });
    $pagePath = input<string>('', { alias: 'pagePath' });
    $variantId = input<string>(DEFAULT_VARIANT_ID, { alias: 'variantId' });
    /**
     * Selection mode: cards are clickable (not draggable), favorites/context-menu and the
     * grid/list toggle are hidden, and the list emits `selectContentType` instead of
     * drilling into contentlets. Used outside UVE (e.g. the Content Drive "New" dialog).
     */
    $selectionMode = input<boolean>(false, { alias: 'selectionMode' });
    /**
     * The message for an empty list when nothing is being searched, given by a host that explains
     * emptiness its own way (Content Drive, #38089). When not set, the palette's own messages show.
     */
    $emptyMessage = input<DotUVEPaletteEmptyMessage | undefined>(undefined, {
        alias: 'emptyMessage'
    });
    /** Allowed content-type map for favorites filtering, passed down by the consumer (UVE). */
    $allowedContentTypes = input<Record<string, true> | undefined>(undefined, {
        alias: 'allowedContentTypes'
    });
    /** Emits the selected content type variable (selection mode). */
    readonly selectContentType = output<string>();

    /** Currently highlighted content type variable (selection mode, single-select). */
    protected readonly $selectedVariable = signal<string | null>(null);

    readonly #globalStore = inject(GlobalStore);
    readonly #paletteListStore = inject(DotPaletteListStore);
    readonly #dotFavoriteContentTypeService = inject(DotFavoriteContentTypeService);
    readonly #dotMessageService = inject(DotMessageService);
    readonly #messageService = inject(MessageService);
    readonly #destroyRef = inject(DestroyRef);

    readonly searchControl = new FormControl('', { nonNullable: true });
    protected readonly DotUVEPaletteListView = DotUVEPaletteListView;
    protected readonly LOADING_ROWS = LOADING_ROWS_MOCK;

    protected readonly $skipNextSearch = signal(false);
    protected readonly $contextMenuItems = signal<MenuItem[]>([]);
    protected readonly $isSearching = signal<boolean>(false);
    protected readonly $shouldHideControls = signal<boolean>(false);
    protected readonly $siteId = this.#globalStore.currentSiteId;
    protected readonly $contenttypes = this.#paletteListStore.contenttypes;
    protected readonly $contentlets = this.#paletteListStore.contentlets;
    protected readonly $pagination = this.#paletteListStore.pagination;
    protected readonly $currentView = this.#paletteListStore.currentView;
    protected readonly $isLoading = this.#paletteListStore.$isLoading;
    protected readonly $isEmpty = this.#paletteListStore.$isEmpty;
    // Selection mode shows cards only — force grid layout and never the list layout.
    protected readonly $layoutMode = computed<DotPaletteViewMode>(() =>
        this.$selectionMode() ? 'grid' : this.#paletteListStore.layoutMode()
    );
    protected readonly $showListLayout = computed(() =>
        this.$selectionMode() ? false : this.#paletteListStore.$showListLayout()
    );
    protected readonly $isContentletsView = this.#paletteListStore.$isContentletsView;
    protected readonly $isContentTypesView = this.#paletteListStore.$isContentTypesView;
    protected readonly $isFavoritesList = this.#paletteListStore.$isFavoritesList;
    protected readonly status$ = toObservable(this.#paletteListStore.status);

    /**
     * Computed signal to determine the start index for the pagination.
     * @returns The start index for the pagination.
     */
    protected readonly $start = computed(() => {
        const currentPage = this.$pagination().currentPage;
        const perPage = this.$pagination().perPage;
        return (currentPage - 1) * perPage;
    });

    /**
     * Computed signal to determine the action button object.
     * @returns The action button object.
     */
    protected readonly $actionButton = computed(() => {
        if (this.$isFavoritesList()) {
            return {
                testId: 'add-favorites-button',
                icon: 'pi pi-plus',
                onClick: (event: Event) => this.$favoritesPanel()?.toggle(event)
            };
        }

        return {
            testId: 'sort-menu-button',
            icon: 'pi pi-arrow-right-arrow-left',
            onClick: (event: Event) =>
                this.menu.visible ? this.menu.hide() : this.menu.show(event)
        };
    });

    /**
     * Computed signal to determine the menu items.
     * @returns The menu items.
     */
    protected $menuItems = computed(() => {
        const currentSort = this.#paletteListStore.sort();
        const viewMode = this.$layoutMode();
        const onSortSelect = (sortOption: DotPaletteSortOption) => this.onSortSelect(sortOption);
        const onViewSelect = (viewOption: DotPaletteViewMode) => this.onViewSelect(viewOption);

        const menuItems = buildPaletteMenuItems({
            viewMode,
            currentSort,
            onSortSelect,
            onViewSelect
        });

        // Cards-only in selection mode: drop the grid/list view-mode section.
        return this.$selectionMode()
            ? menuItems.filter((item) => item.id !== PALETTE_MENU_VIEW_SECTION_ID)
            : menuItems;
    });

    /**
     * Getter to determine the empty message object.
     * @returns The empty message object.
     */
    protected readonly $emptyState = computed(() => {
        if (this.$isSearching()) {
            return EMPTY_MESSAGE_SEARCH;
        }

        const emptyMessage = this.$emptyMessage();
        if (emptyMessage && !this.$isContentletsView()) {
            return emptyMessage;
        }

        if (this.$isContentletsView()) {
            return EMPTY_MESSAGE_CONTENTLETS;
        }

        // Page-agnostic list types (Content Drive) reuse the generic content-types message.
        return EMPTY_MESSAGES[this.$type()] ?? EMPTY_MESSAGES[DotUVEPaletteListTypes.CONTENT];
    });

    /**
     * Updates controls visibility whenever the current view changes between content types and contentlets.
     *
     * Automatically triggered when `$currentView` signal changes to ensure controls are only shown
     * when the palette has loaded items, following UX/UI design requirements.
     */
    protected readonly $handleViewChange = signalMethod<() => void>((_view) => {
        this.#updateControlsVisibility();
    });

    constructor() {
        // React to input changes and fetch content types
        effect(() => {
            const params = {
                pagePathOrId: this.$pagePath(),
                language: this.$languageId(),
                variantId: this.$variantId(),
                listType: this.$type(),
                host: this.$siteId(),
                allowedContentTypes: this.$allowedContentTypes()
            };

            // Use untracked to prevent writes during effect
            untracked(() => this.#paletteListStore.getContentTypes(params));
        });

        this.$handleViewChange(this.$currentView);
    }

    ngOnInit() {
        this.searchControl.valueChanges
            .pipe(
                debounceTime(DEBOUNCE_TIME),
                distinctUntilChanged(),
                filter(() => this.#shouldRunSearch()),
                takeUntilDestroyed(this.#destroyRef)
            )
            .subscribe((filter) => {
                this.$isSearching.set(filter.trim().length > 0);
                this.#loadItems({ filter, page: 1 });
            });
    }

    /**
     * Handles pagination page change events.
     * Store automatically preserves the current search term and builds queries.
     *
     * @param event - PrimeNG paginator state event
     */
    protected onPageChange(event: PaginatorState) {
        const page = (event.page ?? 0) + 1; // PrimeNG uses 0-based pages

        this.#loadItems({ page });
    }

    /**
     * Handles sort option selection from the options menu: saves the sort, then reloads the
     * content types from the first page. The store keeps the current search term.
     *
     * @param sortOption - Selected sort configuration
     */
    protected onSortSelect(sortOption: DotPaletteSortOption) {
        this.#paletteListStore.setSort(sortOption);
        this.#paletteListStore.getContentTypes({ page: 1 });
    }

    /**
     * Handles view mode selection (grid/list) from the options menu.
     * Updates the view signal to toggle between grid and list layouts.
     *
     * @param viewOption - Selected view mode ('grid grid-cols-12 gap-4' or 'list')
     */
    protected onViewSelect(viewOption: DotPaletteViewMode) {
        this.#paletteListStore.setLayoutMode(viewOption);
    }

    /**
     * Handles the selection of a content type to view its contentlets.
     * Store handles query building, filter reset, and page reset automatically.
     *
     * @param selectedContentType - The content type variable (selection mode) or name (drill-down)
     */
    protected onSelectContentType(selectedContentType: string) {
        // Selection mode: highlight the picked card and emit; do not drill into contentlets.
        if (this.$selectionMode()) {
            this.$selectedVariable.set(selectedContentType);
            this.selectContentType.emit(selectedContentType);
            return;
        }

        this.#paletteListStore.getContentlets({ ...EMPTY_SEARCH_PARAMS, selectedContentType });
        this.#resetSearch();
    }

    /**
     * Handles returning to the content types view from contentlets drill-down.
     * Store handles filter reset and page reset automatically.
     */
    protected onBackToContentTypes() {
        this.#paletteListStore.getContentTypes(EMPTY_SEARCH_PARAMS);
        this.#resetSearch();
    }

    /**
     * Card right-click handler. Suppressed in selection mode (no favorites context menu there).
     */
    protected onCardContextMenu(contentType: DotCMSPaletteContentType, event: MouseEvent) {
        if (this.$selectionMode()) {
            return;
        }
        this.onContextMenu(contentType);
        this.contextMenu?.show(event);
    }

    protected onContextMenu(contentType: DotCMSPaletteContentType) {
        const isFavorite = this.#dotFavoriteContentTypeService.isFavorite(contentType.id);
        const label = isFavorite
            ? 'uve.palette.menu.favorite.option.remove'
            : 'uve.palette.menu.favorite.option.add';
        const command = isFavorite
            ? () => this.#removeFavorite(contentType)
            : () => this.#addFavorite(contentType);
        this.$contextMenuItems.set([{ label: this.#dotMessageService.get(label), command }]);
    }

    /**
     * Handles clicks on the empty state message.
     * Opens the favorites panel when a span element is clicked.
     * @param event - The click event
     */
    protected onEmptyStateClick(event: Event) {
        const target = event.target as HTMLElement;
        const isTargetSpan = target.tagName === 'SPAN' || target.closest('span');

        if (!isTargetSpan) {
            return;
        }

        this.$favoritesPanel()?.toggle(event);
    }

    /**
     * Remove a content type from favorites.
     * @param contentType - The content type to remove.
     */
    #removeFavorite(contentType: DotCMSPaletteContentType) {
        this.#paletteListStore.removeFavorite(contentType.id);
        this.$shouldHideControls.set(this.$contenttypes().length === 0);
        this.#messageService.add({
            severity: 'success',
            summary: this.#dotMessageService.get('uve.palette.favorite.remove.success.summary'),
            detail: this.#dotMessageService.get('uve.palette.favorite.remove.success.detail'),
            life: 3000
        });
    }

    /**
     * Add a content type to favorites.
     * @param contentType - The content type to add.
     */
    #addFavorite(contentType: DotCMSPaletteContentType) {
        this.#paletteListStore.addFavorite(contentType);
        this.$shouldHideControls.set(false);
        this.#messageService.add({
            severity: 'success',
            summary: this.#dotMessageService.get('uve.palette.favorite.add.success.summary'),
            detail: this.#dotMessageService.get('uve.palette.favorite.add.success.detail'),
            life: 3000
        });
    }

    /**
     * Clears the search input without triggering another request.
     * Keeps debounced listeners quiet when switching views manually.
     */
    #resetSearch() {
        if (!this.$isSearching()) {
            // Search is already empty, nothing to do
            return;
        }

        // Search has text, clear it and skip the debounced search trigger
        this.$skipNextSearch.set(true);
        this.$isSearching.set(false);
        this.searchControl.setValue('');
    }

    /**
     * Dispatches the appropriate store fetch based on the current view.
     * Accepts any partial search params so pagination and filtering can reuse it.
     *
     * @param params - Partial palette search params (filter/page/order/etc.)
     */
    #loadItems(params: Partial<DotPaletteSearchParams>) {
        if (this.$isContentTypesView()) {
            this.#paletteListStore.getContentTypes(params);
            return;
        }

        this.#paletteListStore.getContentlets(params);
    }

    /**
     * Determines if the search should be run.
     * @returns True if the search should be run, false otherwise.
     */
    #shouldRunSearch() {
        if (this.$skipNextSearch()) {
            this.$skipNextSearch.set(false);
            return false;
        }
        return true;
    }

    /**
     * Updates the visibility of palette controls based on the current load status.
     *
     * This method listens for status changes (EMPTY or LOADED) and toggles the controls visibility:
     * - Hides controls when the palette is empty (no items to manage)
     * - Shows controls when the palette has loaded items
     *
     * Called automatically whenever the view changes between content types and contentlets views,
     * ensuring controls are only displayed when they make sense from a UX/UI perspective.
     *
     * @private
     */
    #updateControlsVisibility() {
        this.status$
            .pipe(
                skipWhile((status) => status !== DotPaletteListStatus.LOADING),
                filter(
                    (status) =>
                        status === DotPaletteListStatus.EMPTY ||
                        status === DotPaletteListStatus.LOADED
                ),
                take(1)
            )
            .subscribe((status) => {
                this.$shouldHideControls.set(status === DotPaletteListStatus.EMPTY);
            });
    }
}
