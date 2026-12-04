import { signalStore, withMethods, withState, patchState, withComputed } from '@ngrx/signals';
import { of } from 'rxjs';

import { computed, inject } from '@angular/core';

import { catchError, map } from 'rxjs/operators';

import {
    DOT_STORAGE,
    DotESContentService,
    DotFavoriteContentTypeService,
    DotPageContentTypeService,
    withStoredState
} from '@dotcms/data-access';
import {
    DEFAULT_PALETTE_SORT,
    DEFAULT_VARIANT_ID,
    DotCMSContentType,
    DotPaletteSortOption,
    DotPaletteViewMode
} from '@dotcms/dotcms-models';

import {
    BASETYPES_FOR_CONTENT,
    BASETYPES_FOR_WIDGET,
    DEFAULT_PER_PAGE,
    DotPaletteListState,
    DotPaletteListStatus,
    DotPaletteSearchParams,
    DotUVEPaletteListTypes,
    DotUVEPaletteListView,
    LIST_TYPE_BASE_TYPES
} from '../../../models';
import {
    buildPaletteContent,
    buildESContentParams,
    EMPTY_CONTENTLET_RESPONSE,
    EMPTY_CONTENTTYPE_RESPONSE,
    buildPaletteFavorite,
    getPaletteState,
    EMPTY_PAGINATION
} from '../../../utils';

/** The palette's starting state. `layoutMode`, `sort` and `favorites` are then read from storage. */
export const DEFAULT_STATE: DotPaletteListState = {
    contenttypes: [],
    contentlets: [],
    pagination: EMPTY_PAGINATION,
    searchParams: {
        host: '',
        pagePathOrId: '',
        language: 1,
        variantId: DEFAULT_VARIANT_ID,
        listType: DotUVEPaletteListTypes.CONTENT,
        selectedContentType: '',
        page: 1,
        filter: ''
    },
    currentView: DotUVEPaletteListView.CONTENT_TYPES,
    status: DotPaletteListStatus.LOADING,
    layoutMode: 'grid',
    sort: DEFAULT_PALETTE_SORT,
    favorites: []
};

export const DotPaletteListStore = signalStore(
    withState<DotPaletteListState>(DEFAULT_STATE),
    // The view, sort and favorites are saved per user, and follow changes made elsewhere: the
    // favorites service, another tab, or the same palette in another dialog.
    withStoredState({
        layoutMode: DOT_STORAGE.uve.palette.layout,
        sort: DOT_STORAGE.uve.palette.sort,
        favorites: DOT_STORAGE.uve.palette.favorites
    }),
    withComputed((store) => {
        const params = store.searchParams;
        const $isContentTypesView = computed(
            () => store.currentView() === DotUVEPaletteListView.CONTENT_TYPES
        );
        const $isContentletsView = computed(
            () => store.currentView() === DotUVEPaletteListView.CONTENTLETS
        );
        const $isFavoritesList = computed(
            () => params.listType() === DotUVEPaletteListTypes.FAVORITES
        );
        const $isListLayout = computed(() => store.layoutMode() === 'list');

        return {
            $isFavoritesList,
            $isContentletsView,
            $isContentTypesView,
            $isLoading: computed(() => store.status() === DotPaletteListStatus.LOADING),
            $isEmpty: computed(() => store.status() === DotPaletteListStatus.EMPTY),
            $showListLayout: computed(() => $isListLayout() || $isContentletsView()),
            $currentSort: computed(() => store.sort())
        };
    }),
    withMethods((store) => {
        const pageContentTypeService = inject(DotPageContentTypeService);
        const dotESContentService = inject(DotESContentService);

        const getData = () => {
            const { listType, ...searchParams } = store.searchParams();
            // The sort is UI state, kept apart from the search; every request still sends it.
            const params = { ...searchParams, ...store.sort() };

            // Page-agnostic list types (e.g. Content Drive "New" menu): fetch content types of
            // the mapped base types from the global endpoint (no page context), with server-side
            // pagination so it scales on large instances.
            //
            // `system: false` drops the system types (Host, Forms, Favorite Page) — creating those
            // from this picker makes no sense. The backend supports it (see #36072) but defaults to
            // *including* them for backward compatibility, so the flag has to be sent explicitly.
            // Scoped to this branch on purpose: UVE's own palette tabs below keep their behaviour.
            const baseTypes = LIST_TYPE_BASE_TYPES[listType];
            if (baseTypes) {
                return pageContentTypeService.getAllContentTypes({
                    ...params,
                    types: baseTypes,
                    per_page: DEFAULT_PER_PAGE,
                    system: false
                });
            }

            switch (listType) {
                case DotUVEPaletteListTypes.CONTENT:
                    return pageContentTypeService.get({
                        ...params,
                        types: BASETYPES_FOR_CONTENT,
                        per_page: DEFAULT_PER_PAGE
                    });
                case DotUVEPaletteListTypes.WIDGET:
                    return pageContentTypeService.getAllContentTypes({
                        ...params,
                        types: BASETYPES_FOR_WIDGET,
                        per_page: DEFAULT_PER_PAGE
                    });
                case DotUVEPaletteListTypes.FAVORITES:
                    return of(store.favorites()).pipe(
                        map((contentTypes) =>
                            buildPaletteFavorite({
                                contentTypes,
                                filter: params.filter || '',
                                page: params.page,
                                allowedContentTypes: params.allowedContentTypes
                            })
                        )
                    );
                default:
                    // Unhandled list type — return an empty response so every path returns.
                    return of(EMPTY_CONTENTTYPE_RESPONSE);
            }
        };

        return {
            setLayoutMode(layoutMode: DotPaletteViewMode) {
                patchState(store, { layoutMode });
            },
            /**
             * Sets how content types are sorted. The sort is saved; it doesn't fetch on its own,
             * so callers reload the list (e.g. `getContentTypes({ page: 1 })`).
             *
             * @param sort - The field and direction to sort by
             */
            setSort(sort: DotPaletteSortOption) {
                patchState(store, { sort });
            },
            getContentTypes(params: Partial<DotPaletteSearchParams> = {}) {
                patchState(store, {
                    searchParams: {
                        ...store.searchParams(),
                        ...params,
                        selectedContentType: '' // Ensure we're in content types view
                    },
                    status: DotPaletteListStatus.LOADING,
                    currentView: DotUVEPaletteListView.CONTENT_TYPES
                });

                return getData()
                    .pipe(
                        catchError((error) => {
                            console.error(
                                `[DotUVEPalette Store]: Error data fetching contenttypes: ${error}`
                            );
                            return of(EMPTY_CONTENTTYPE_RESPONSE);
                        })
                    )
                    .subscribe(({ contenttypes, pagination }) => {
                        patchState(store, {
                            contenttypes,
                            pagination,
                            status: getPaletteState(contenttypes)
                        });
                    });
            },
            getContentlets(params: Partial<DotPaletteSearchParams> = {}) {
                const searchParams = { ...store.searchParams(), ...params };
                const esParams = buildESContentParams(searchParams);
                const offset = Number(esParams.offset);
                patchState(store, {
                    searchParams,
                    status: DotPaletteListStatus.LOADING,
                    currentView: DotUVEPaletteListView.CONTENTLETS
                });

                dotESContentService
                    .get(esParams)
                    .pipe(
                        map((response) => buildPaletteContent(response, offset)),
                        catchError((error) => {
                            console.error(
                                `[DotUVEPalette Store]: Error data fetching contentlets: ${error}`
                            );
                            return of(EMPTY_CONTENTLET_RESPONSE);
                        })
                    )
                    .subscribe((response) => patchState(store, { ...response }));
            }
        };
    }),
    withMethods((store) => {
        const params = store.searchParams;
        const dotFavoriteContentTypeService = inject(DotFavoriteContentTypeService);
        const updateFavoriteState = (contentTypes: DotCMSContentType[]) => {
            const response = buildPaletteFavorite({
                contentTypes,
                filter: params.filter(),
                page: params.page() || 1,
                // allowedContentTypes is optional, so read it from the snapshot (no deep signal).
                allowedContentTypes: params().allowedContentTypes
            });
            patchState(store, response);
        };

        const $isFavoritesList = computed(
            () => params.listType() === DotUVEPaletteListTypes.FAVORITES
        );

        return {
            /**
             * Manually sets the loading status of the palette.
             * Used when transitioning states or showing loading indicators before data fetches.
             *
             * @param status - The status to set (LOADING, LOADED, or EMPTY)
             */
            setStatus(status: DotPaletteListStatus) {
                patchState(store, { status });
            },
            /**
             * Sets the content types from a favorite list.
             * Used when updating the favorite state of a content type.
             *
             * @param contentTypes - The content types to set
             */
            setContentTypesFromFavorite(contentTypes: DotCMSContentType[]) {
                updateFavoriteState(contentTypes);
            },
            /**
             * Adds a content type to the favorite list.
             * If the list is a favorites list, updates the favorite state.
             *
             * @param contentType - The content type to add
             */
            addFavorite(contentType: DotCMSContentType) {
                const response = dotFavoriteContentTypeService.add(contentType);

                // If the list is a favorites list, update the favorite state
                if ($isFavoritesList()) {
                    updateFavoriteState(response);
                }
            },
            /**
             * Removes a content type from the favorite list.
             * If the list is a favorites list, updates the favorite state.
             *
             * @param contentTypeId - The content type ID to remove
             */
            removeFavorite(contentTypeId: string) {
                const response = dotFavoriteContentTypeService.remove(contentTypeId);

                // If the list is a favorites list, update the favorite state
                if ($isFavoritesList()) {
                    updateFavoriteState(response);
                }
            }
        };
    })
);
