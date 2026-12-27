import { tapResponse } from '@ngrx/operators';
import { patchState, signalStore, withComputed, withMethods, withState } from '@ngrx/signals';
import { rxMethod } from '@ngrx/signals/rxjs-interop';
import { EMPTY, forkJoin, merge, Observable, of, pipe } from 'rxjs';

import { computed, inject } from '@angular/core';

import { catchError, map, switchMap, tap } from 'rxjs/operators';

import {
    ComponentStatus,
    DotCMSContentlet,
    DotCMSContentType,
    ContentTypeRelationshipField,
    DotLanguage
} from '@dotcms/dotcms-models';

import { RelationshipFieldService } from './relationship-field.service';

import { DotEditContentService } from '../../../services/dot-edit-content.service';
import { getRelationshipFromContentlet } from '../../../utils/relationshipFromContentlet';
import { STATIC_COLUMNS } from '../dot-edit-content-relationship-field.constants';
import {
    RelationshipDescriptor,
    RelationshipFieldSettings,
    SelectionMode
} from '../models/relationship.models';
import { buildRelationshipColumns, isNewEditorEnabled } from '../utils';

/**
 * Rows revealed per step.
 *
 * Matches the Key/Value field and the site/folder selector, which is where this pattern already
 * lives in the product — one page size across the three, so an editor learns the affordance once.
 */
export const RELATED_PAGE_SIZE = 40;

export interface RelationshipFieldState {
    data: DotCMSContentlet[];
    /** Status of the related content type, the only thing the field waits for. */
    status: ComponentStatus;
    field: ContentTypeRelationshipField | null;
    /**
     * The validated relationship settings, published by `RelationshipFieldService.prepareField`.
     * Null when the field's definition is not usable; read this rather than `field.relationships`, which is raw
     * server JSON that nothing has checked yet.
     */
    relationships: RelationshipDescriptor | null;
    selectionMode: SelectionMode | null;
    contentType: DotCMSContentType | null;
    staticColumns: number;
    /**
     * Whether the list is showing every related item or only the first {@link RELATED_PAGE_SIZE}.
     *
     * A flag rather than a count: the control is a two-state toggle — "Show all (N)" and
     * "Show less" — not an incremental reveal, so there is no intermediate amount to track.
     *
     * **Deliberately state, not derived from `data`.** `DotKeyValueComponent` learned this the hard
     * way and records it: derive what is rendered from the list and the table collapses back to the
     * first page the moment anything is added, edited, removed or reordered. A field opened afresh
     * still starts collapsed, because a new field component is built for it.
     */
    showingAll: boolean;
}

const initialState: RelationshipFieldState = {
    data: [],
    status: ComponentStatus.INIT,
    field: null,
    relationships: null,
    selectionMode: null,
    contentType: null,
    staticColumns: STATIC_COLUMNS,
    showingAll: false
};

/**
 * Store for the RelationshipField component.
 * This store manages the state and actions related to the relationship field.
 */
export const RelationshipFieldStore = signalStore(
    withState(initialState),
    withComputed((state) => ({
        /**
         * The rows to render — a prefix of `data`, never a page of it.
         *
         * There is no paging here any more: every related item is in `data`, and this only decides
         * how much of it reaches the DOM. That is what lets a drag move any item next to any other,
         * which paging made impossible for anything past the first six rows.
         */
        $visibleItems: computed(() =>
            state.showingAll() ? state.data() : state.data().slice(0, RELATED_PAGE_SIZE)
        ),
        /**
         * Whether the toggle row is worth rendering at all: only once the list outgrows one page.
         * Below that there is nothing to expand and nothing to collapse.
         */
        $canToggleAll: computed(() => state.data().length > RELATED_PAGE_SIZE),
        /** The table's data columns; image columns are recognised before the content type loads. */
        columns: computed(() =>
            buildRelationshipColumns({
                field: state.field(),
                contentType: state.contentType(),
                data: state.data()
            })
        ),
        /** Whether the related content type uses the new editor; false until it is loaded. */
        isNewEditorEnabled: computed(() => {
            const contentType = state.contentType();

            return contentType !== null && isNewEditorEnabled(contentType);
        }),
        /** Whether the related content type is being requested. */
        isLoadingContentType: computed(() => state.status() === ComponentStatus.LOADING),
        /** Whether the related content type could not be loaded. */
        hasContentTypeError: computed(() => state.status() === ComponentStatus.ERROR),
        /**
         * Checks if the create new content button is disabled based on the selection mode and the number of items.
         * @returns {boolean} True if the button is disabled, false otherwise.
         */
        isDisabledCreateNewContent: computed(() => {
            const totalItems = state.data().length;
            const selectionMode = state.selectionMode();

            if (selectionMode === 'single') {
                return totalItems >= 1;
            }

            return false;
        }),
        /**
         * Formats the relationship field data into a string of IDs.
         * @returns {string} A string of IDs separated by commas.
         */
        formattedRelationship: computed(() => {
            const data = state.data();
            const identifiers = data.map((item) => item.identifier).join(',');

            return `${identifiers}`;
        }),
        showThumbnail: computed(() =>
            state
                .data()
                .some(
                    (item) =>
                        item.hasTitleImage === true || (item.hasTitleImage as unknown) === 'true'
                )
        )
    })),
    withMethods(
        (
            store,
            relationshipFieldService = inject(RelationshipFieldService),
            dotEditContentService = inject(DotEditContentService)
        ) => {
            /** Reads the field's settings; null, with an error status, when they are not usable. */
            const readSettings = (
                field: ContentTypeRelationshipField
            ): RelationshipFieldSettings | null => {
                try {
                    return relationshipFieldService.prepareField(field);
                } catch (error) {
                    console.error('Relationship field: invalid definition', error);

                    return null;
                }
            };

            /** Loads the related content type, unless the field already has it. */
            const loadContentType = (
                field: ContentTypeRelationshipField
            ): Observable<DotCMSContentType> => {
                const settings = readSettings(field);

                if (!settings) {
                    patchState(store, {
                        relationships: null,
                        selectionMode: null,
                        contentType: null,
                        status: ComponentStatus.ERROR
                    });

                    return EMPTY;
                }

                const { contentTypeId, relationships, selectionMode } = settings;
                const loaded = store.contentType();
                const isLoaded =
                    loaded !== null && [loaded.id, loaded.variable].includes(contentTypeId);

                patchState(store, {
                    relationships,
                    selectionMode,
                    contentType: isLoaded ? loaded : null,
                    status: isLoaded ? ComponentStatus.LOADED : ComponentStatus.LOADING
                });

                if (isLoaded) {
                    return EMPTY;
                }

                return relationshipFieldService.loadContentType(contentTypeId).pipe(
                    tapResponse({
                        next: (contentType) =>
                            patchState(store, { contentType, status: ComponentStatus.LOADED }),
                        // Shown under the field, which stays usable: no global error message.
                        error: (error) => {
                            console.error('Relationship field: content type not loaded', error);
                            patchState(store, { status: ComponentStatus.ERROR });
                        }
                    })
                );
            };

            /**
             * Shows each related item in the language being translated into, when it has that
             * version. Only replaces rows that are still the ones it looked up, so an item the
             * author removed, reordered or edited meanwhile stays as they left it.
             */
            const loadTranslations = (
                items: DotCMSContentlet[],
                languageId?: number,
                language?: DotLanguage
            ): Observable<unknown> => {
                if (!languageId || !items.length) {
                    return EMPTY;
                }

                return forkJoin(
                    items.map((item) =>
                        dotEditContentService
                            .getContentById({ id: item.identifier, languageId })
                            .pipe(
                                map((fetched) => (language ? { ...fetched, language } : fetched)),
                                // No version in that language: the original row stays. Its
                                // Locales cell may be blank, since its language can be a string.
                                catchError(() => of(item))
                            )
                    )
                ).pipe(
                    tap((versions) => {
                        const versionOf = new Map(
                            items.map((item, index) => [item, versions[index]])
                        );

                        patchState(store, {
                            data: store.data().map((item) => versionOf.get(item) ?? item)
                        });
                    })
                );
            };

            return {
                /**
                 * Sets the data in the state.
                 * @param {RelationshipFieldItem[]} data - The data to be set.
                 */
                setData(data: DotCMSContentlet[]) {
                    patchState(store, { data: [...data] });
                },
                /**
                 * Initializes the field. The related items are shown at once, from the contentlet;
                 * the related content type and, in a new translation, the items' translated versions
                 * load in the background and never change which items are related.
                 *
                 * @param {object} params - The initialization parameters.
                 * @param {ContentTypeRelationshipField} params.field - The relationship field.
                 * @param {DotCMSContentlet} params.contentlet - The contentlet with the related items;
                 * null in a manual translation, which keeps the items already shown.
                 * @param {number} params.targetLanguageId - The language being translated into, if any.
                 * @param {DotLanguage} params.targetLanguage - That language, for the Locales column.
                 */
                initialize: rxMethod<{
                    field: ContentTypeRelationshipField;
                    contentlet: DotCMSContentlet | null;
                    targetLanguageId?: number;
                    targetLanguage?: DotLanguage;
                }>(
                    pipe(
                        switchMap(({ field, contentlet, targetLanguageId, targetLanguage }) => {
                            const data = contentlet
                                ? getRelationshipFromContentlet({
                                      contentlet,
                                      variable: field?.variable
                                  })
                                : store.data();

                            patchState(store, { field, data });

                            return merge(
                                loadContentType(field),
                                loadTranslations(data, targetLanguageId, targetLanguage)
                            );
                        })
                    )
                ),
                /**
                 * Deletes an item from the store by inode.
                 * If the current page offset exceeds the new data length, pagination resets to the last valid page.
                 * @param inode - The inode of the item to delete.
                 */
                deleteItem(inode: string) {
                    // Just a filter now. The branch this replaces existed only to keep the current page
                    // valid when a removal emptied it — with no pages, there is nothing to clamp, and
                    // `showingAll` is deliberately left alone so an expanded list stays expanded.
                    patchState(store, {
                        data: store.data().filter((item) => item.inode !== inode)
                    });
                },

                /**
                 * Replaces one item in place, matched by identifier — identifiers are stable across
                 * saves, so this finds the row even though a save mints a new inode. Used when a
                 * related content is edited elsewhere (e.g. in a side panel) and comes back saved, so
                 * its row shows the new title and status.
                 *
                 * The relationship itself did not change, only the version of one entry, so the caller
                 * must not write to the form after it.
                 *
                 * A no-op when the identifier is not in the list.
                 *
                 * @param {DotCMSContentlet} contentlet - The saved contentlet to put in place of its row.
                 */
                refreshItem(contentlet: DotCMSContentlet) {
                    const data = store.data();
                    const index = data.findIndex(
                        (item) => item.identifier === contentlet.identifier
                    );

                    if (index === -1) {
                        return;
                    }

                    patchState(store, {
                        data: data.map((item, i) => (i === index ? contentlet : item))
                    });
                },
                /**
                 * Reorders the data without resetting the current pagination.
                 * Used after drag-and-drop row reorder to preserve the current page.
                 * @param {DotCMSContentlet[]} data - The reordered data array.
                 */
                reorderData(data: DotCMSContentlet[]) {
                    patchState(store, { data: [...data] });
                },
                /**
                 * Reveals the next page of rows.
                 *
                 * Purely a rendering limit: the whole list is already in memory, so unlike the
                 * site/folder selector this fetches nothing. Rows are withheld from the DOM, never from
                 * the data — every operation on the value still sees all of them.
                 */
                toggleShowAll() {
                    patchState(store, { showingAll: !store.showingAll() });
                }
            };
        }
    )
);
