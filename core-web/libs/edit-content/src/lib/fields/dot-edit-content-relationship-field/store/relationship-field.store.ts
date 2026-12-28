import { patchState, signalStore, withComputed, withMethods, withState } from '@ngrx/signals';
import { rxMethod } from '@ngrx/signals/rxjs-interop';
import { EMPTY, forkJoin, Observable, of, pipe } from 'rxjs';

import { computed, inject } from '@angular/core';

import { catchError, map, switchMap, tap } from 'rxjs/operators';

import { DotCMSContentlet, ContentTypeRelationshipField, DotLanguage } from '@dotcms/dotcms-models';

import { RelationshipFieldService } from './relationship-field.service';

import { DotEditContentService } from '../../../services/dot-edit-content.service';
import { getRelationshipFromContentlet } from '../../../utils/relationshipFromContentlet';
import { STATIC_COLUMNS } from '../dot-edit-content-relationship-field.constants';
import {
    RelationshipDescriptor,
    RelationshipFieldSettings,
    SelectionMode
} from '../models/relationship.models';
import { buildRelationshipColumns, relatedItemsOf } from '../utils';

/**
 * Rows revealed per step.
 *
 * Matches the Key/Value field and the site/folder selector, which is where this pattern already
 * lives in the product — one page size across the three, so an editor learns the affordance once.
 */
export const RELATED_PAGE_SIZE = 40;

export interface RelationshipFieldState {
    data: DotCMSContentlet[];
    field: ContentTypeRelationshipField | null;
    /**
     * The validated relationship settings, published by `RelationshipFieldService.prepareField`.
     * Null when the field's definition is not usable; read this rather than `field.relationships`, which is raw
     * server JSON that nothing has checked yet.
     */
    relationships: RelationshipDescriptor | null;
    selectionMode: SelectionMode | null;
    /** The related content type, as the field names it. Null when the definition is not usable. */
    contentTypeId: string | null;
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
    field: null,
    relationships: null,
    selectionMode: null,
    contentTypeId: null,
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
        /** The table's data columns. */
        columns: computed(() =>
            buildRelationshipColumns({
                field: state.field(),
                data: state.data()
            })
        ),
        /** Whether the field's definition does not say what it relates, so nothing can be added. */
        isInvalid: computed(() => state.field() !== null && state.contentTypeId() === null),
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
            /** Reads the field's settings; null when they are not usable. */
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
                 * in a new translation, the items' translated versions load in the background and never
                 * change which items are related.
                 *
                 * @param {object} params - The initialization parameters.
                 * @param {ContentTypeRelationshipField} params.field - The relationship field.
                 * @param {DotCMSContentlet} params.contentlet - The contentlet with the related items;
                 * null in a manual translation, which keeps the items already shown.
                 * @param {string} params.formValue - The value the form holds, when the same version of
                 * the contentlet is loaded again: only those items are shown.
                 * @param {number} params.targetLanguageId - The language being translated into, if any.
                 * @param {DotLanguage} params.targetLanguage - That language, for the Locales column.
                 */
                initialize: rxMethod<{
                    field: ContentTypeRelationshipField;
                    contentlet: DotCMSContentlet | null;
                    formValue?: string | null;
                    targetLanguageId?: number;
                    targetLanguage?: DotLanguage;
                }>(
                    pipe(
                        switchMap((params) => {
                            const { field, contentlet, targetLanguageId, targetLanguage } = params;
                            const shown = store.data();
                            const saved = contentlet
                                ? getRelationshipFromContentlet({
                                      contentlet,
                                      variable: field?.variable
                                  })
                                : shown;
                            const data =
                                params.formValue == null
                                    ? saved
                                    : relatedItemsOf(params.formValue, saved, shown);

                            const settings = readSettings(field);

                            patchState(store, {
                                field,
                                data,
                                contentTypeId: settings?.contentTypeId ?? null,
                                relationships: settings?.relationships ?? null,
                                selectionMode: settings?.selectionMode ?? null
                            });

                            return loadTranslations(data, targetLanguageId, targetLanguage);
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
