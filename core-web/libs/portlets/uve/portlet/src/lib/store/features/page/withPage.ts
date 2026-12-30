import {
    patchState,
    signalStoreFeature,
    type,
    withComputed,
    withMethods,
    withState
} from '@ngrx/signals';

import { computed, Signal } from '@angular/core';

import { DEFAULT_VARIANT_ID, DotLanguage } from '@dotcms/dotcms-models';
import { DotCMSPage, DotCMSPageAsset } from '@dotcms/types';

import { PERSONA_KEY } from '../../../shared/consts';
import { UVE_STATUS } from '../../../shared/enums';
import { normalizeQueryParams } from '../../../utils';
import { TranslateProps, UVEState } from '../../models';
import { withHistory } from '../history/withHistory';

/**
 * Page loading configuration state
 *
 * Manages the configuration and state for loading page data from the server.
 * This includes request metadata (query/variables) and the loaded page asset.
 *
 * @export
 * @interface PageLoadingConfigState
 */
/**
 * Where a `pageAssetResponse` actually came from. Tracked explicitly on the response itself
 * so consumers (the headless iframe push gate, chiefly) never have to infer provenance from
 * side-signals like `requestMetadata` presence — see dotCMS/core#37097.
 */
export type PageAssetSource = 'rest' | 'graphql';

export interface PageLoadingConfigState {
    isClientReady: boolean;
    requestMetadata: {
        query: string;
        variables: Record<string, string>;
    } | null;
    pageAssetResponse: {
        pageAsset: DotCMSPageAsset;
        content?: Record<string, unknown>;
        source?: PageAssetSource;
    } | null;
    /**
     * Whether a HEADLESS client has already been told (`UVE_RELOAD_PAGE`) to reload itself
     * because the stored asset isn't GraphQL-sourced yet. Bounds the reload effect to one
     * request per non-resolved streak — see dotCMS/core#37097's regression: without this,
     * every CLIENT_READY re-announcement (which unconditionally re-patches `requestMetadata`
     * in `setCustomClient`, changing `pageAsset()`'s reference) re-fires the reload effect,
     * and each reload triggers a fresh CLIENT_READY, looping indefinitely.
     */
    pageReloadPending: boolean;
}

export type PageClientResponse = {
    pageAsset: DotCMSPageAsset;
    content?: Record<string, unknown>;
    source?: PageAssetSource;
    requestMetadata: { query: string; variables: Record<string, string> } | null;
};

export type PageSnapshot =
    | (DotCMSPageAsset & {
          content?: Record<string, unknown>;
          source?: PageAssetSource;
          requestMetadata?: { query: string; variables: Record<string, string> } | null;
          clientResponse?: PageClientResponse | null;
      })
    | null;

export interface PageComputed {
    pageAsset: Signal<PageSnapshot>;

    // Page context properties (merged from withPageContext)
    pageLanguageId: Signal<number>;
    pageLanguage: Signal<DotLanguage | undefined>;
    pageURI: Signal<string>;
    pageVariantId: Signal<string>;
    pageTranslateProps: Signal<TranslateProps>;
    /**
     * The language the page finished loading in when the page has no version in it, or `null`.
     * dotCMS renders such a page through language fallback; the editor warns about it and offers
     * to create that version.
     */
    $pageMissingLanguage: Signal<DotLanguage | null>;
    pageFriendlyParams: Signal<Record<string, string>>;
}

/**
 * Complete interface for withPage feature
 * Combines page data access, page loading configuration, and page operations
 */
export interface WithPageMethods extends PageComputed {
    // Page loading configuration state
    requestMetadata: () => { query: string; variables: Record<string, string> } | null;
    pageAssetResponse: () => {
        pageAsset: DotCMSPageAsset;
        content?: Record<string, unknown>;
        source?: PageAssetSource;
    } | null;
    isClientReady: () => boolean;
    pageReloadPending: () => boolean;

    // Page loading configuration methods
    setIsClientReady: (isClientReady: boolean) => void;
    /**
     * Marks whether a HEADLESS client has already been asked to reload itself for the
     * current non-GraphQL-sourced streak. Set `true` right before sending `UVE_RELOAD_PAGE`;
     * cleared on a fresh navigation or once the asset resolves to `'graphql'`.
     */
    setPageReloadPending: (pending: boolean) => void;
    setCustomClient: (requestMetadata: {
        query: string;
        variables: Record<string, string>;
    }) => void;
    /**
     * Drops the stored client GraphQL request (CLIENT_READY config).
     * Called on cross-page navigation: the stored query/variables belong
     * to the page being left, so the next page must be fetched through
     * the standard Page API until its own CLIENT_READY installs fresh
     * request metadata.
     */
    resetRequestMetadata: () => void;
    /**
     * Updates page asset (and optionally content). Omit content to merge; include content to
     * replace. Omit source to inherit the current response's source (e.g. a mutate-in-place
     * edit); include it to set it explicitly (every genuine REST/GraphQL fetch must).
     */
    setPageAsset: (payload: {
        pageAsset: DotCMSPageAsset;
        content?: Record<string, unknown>;
        source?: PageAssetSource;
    }) => void;
    resetClientConfiguration: () => void;
    /**
     * Mark the page as loading without unmounting the current asset.
     * Resets `isClientReady` and history so the about-to-arrive page
     * can install its own readiness state, but leaves
     * `pageAssetResponse` intact so chrome (toolbars, sidebars,
     * navigation, overlays) keeps rendering the previous page's data
     * during the in-flight fetch — preventing a full unmount/remount
     * flash on navigation.
     */
    markPageLoading: () => void;
    addCurrentPageToHistory: () => void;
    resetHistoryToCurrent: () => void;

    // Computed
    $requestWithParams: Signal<{ query: string; variables: Record<string, string> } | null>;
}

const pageLoadingConfigState: PageLoadingConfigState = {
    requestMetadata: null,
    pageAssetResponse: null,
    isClientReady: false,
    pageReloadPending: false
};

/**
 * Page data and loading configuration feature
 *
 * Manages all page-related data and the configuration for loading pages from the server.
 * This is the primary feature for accessing page information throughout the UVE store.
 *
 * Responsibilities:
 * - Page asset data (page, site, containers, template, layout, viewAs, etc.)
 * - Page context (language, URI, variant, translation props, friendly params)
 * - Page loading configuration (request metadata, client readiness)
 * - Time machine for undo/redo of page changes
 *
 * @returns Signal store feature with page data and loading configuration
 */
export function withPage() {
    return signalStoreFeature(
        {
            state: type<UVEState>()
        },
        withState<PageLoadingConfigState>(pageLoadingConfigState),
        // Add history tracking for undo/redo of page changes (style editor, layout, etc.)
        withHistory<PageLoadingConfigState['pageAssetResponse']>({
            selector: (store) => store.pageAssetResponse(),
            maxHistory: 50, // Reasonable limit for undo operations
            deepClone: true // Important: pageAssetResponse has nested objects
        }),
        withMethods((store) => {
            return {
                setIsClientReady: (isClientReady: boolean) => {
                    patchState(store, { isClientReady });
                },
                setPageReloadPending: (pending: boolean) => {
                    patchState(store, { pageReloadPending: pending });
                },
                setCustomClient: ({
                    query,
                    variables
                }: {
                    query: string;
                    variables: Record<string, string>;
                }) => {
                    patchState(store, {
                        requestMetadata: {
                            query,
                            variables
                        }
                    });
                },
                resetRequestMetadata: () => {
                    patchState(store, { requestMetadata: null });
                },
                setPageAsset: (payload: {
                    pageAsset: DotCMSPageAsset;
                    content?: Record<string, unknown>;
                    source?: PageAssetSource;
                }) => {
                    const current = store.pageAssetResponse();
                    const content = 'content' in payload ? payload.content : current?.content;
                    const source = 'source' in payload ? payload.source : current?.source;
                    const nextResponse = {
                        pageAsset: payload.pageAsset,
                        ...(content !== undefined && { content }),
                        ...(source !== undefined && { source })
                    };
                    patchState(store, {
                        pageAssetResponse: nextResponse,
                        editorStyleSchemas: payload.pageAsset.page.styleEditorSchemas ?? [],
                        // A GraphQL-sourced asset resolves the streak a pending reload was
                        // requested for — clear it so a future non-GraphQL streak can ask again.
                        ...(source === 'graphql' && { pageReloadPending: false })
                    });
                },
                setPageAssetResponseOptimistic: (
                    pageAssetResponse: PageLoadingConfigState['pageAssetResponse']
                ) => {
                    const currentResponse = store.pageAssetResponse();
                    // Save snapshot before updating (for optimistic updates rollback)
                    if (currentResponse) {
                        store.addToHistory(currentResponse);
                    }
                    patchState(store, { pageAssetResponse });
                },
                rollbackPageAssetResponse: (): boolean => {
                    const previousState = store.undo();
                    if (previousState !== null) {
                        patchState(store, { pageAssetResponse: previousState });
                        return true;
                    }
                    return false;
                },
                resetClientConfiguration: () => {
                    patchState(store, {
                        pageAssetResponse: null,
                        isClientReady: false,
                        pageReloadPending: false,
                        history: [],
                        historyPointer: -1
                    });
                },
                markPageLoading: () => {
                    // Reset readiness + history so the next page installs
                    // fresh state, but keep `pageAssetResponse` so chrome
                    // and overlays don't unmount mid-navigation. The new
                    // asset will replace the old via setPageAsset when the
                    // fetch resolves. pageReloadPending resets too: a fresh
                    // fetch attempt deserves its own single reload request if
                    // it also lands REST-sourced, rather than inheriting a
                    // stale "already asked" flag from the page being left.
                    patchState(store, {
                        isClientReady: false,
                        pageReloadPending: false,
                        history: [],
                        historyPointer: -1
                    });
                },
                addCurrentPageToHistory: () => {
                    const currentResponse = store.pageAssetResponse();
                    if (currentResponse) {
                        store.addToHistory(currentResponse);
                    }
                },
                resetHistoryToCurrent: () => {
                    const currentResponse = store.pageAssetResponse();
                    if (currentResponse) {
                        store.clearHistory();
                        store.addToHistory(currentResponse);
                    } else {
                        store.clearHistory();
                    }
                }
            };
        }),
        withComputed((store) => {
            const pageAsset = computed<PageSnapshot>(() => {
                const response = store.pageAssetResponse();
                if (!response) {
                    return null;
                }

                const asset = response.pageAsset;
                const requestMetadata = store.requestMetadata();
                const clientResponse = {
                    ...response,
                    requestMetadata
                };

                return {
                    ...asset,
                    content: response.content,
                    source: response.source,
                    requestMetadata,
                    clientResponse
                };
            });

            const $requestWithParams = computed(() => {
                const requestMetadata = store.requestMetadata();

                if (!requestMetadata) {
                    return null;
                }

                const params = store.pageParams()!;
                const { mode, language_id, url, variantName } = params;

                return {
                    ...requestMetadata,
                    variables: {
                        ...requestMetadata.variables,
                        url,
                        mode,
                        languageId: language_id,
                        personaId: params[PERSONA_KEY],
                        variantName
                    } as Record<string, string>
                };
            });

            const pageLanguageId = computed(() => pageAsset()?.viewAs?.language?.id || 1);
            const pageLanguage = computed(() => pageAsset()?.viewAs?.language);
            const pageURI = computed(() => pageAsset()?.page?.pageURI ?? '');
            const pageVariantId = computed(
                () => store.pageParams()?.variantName ?? DEFAULT_VARIANT_ID
            );

            const pageTranslateProps = computed<TranslateProps>(() => {
                const pageDataValue = pageAsset()?.page as DotCMSPage;
                const viewAsData = pageAsset()?.viewAs;
                const languageId = viewAsData?.language?.id;
                // Reactive on both pageAsset and pageLanguages. Angular batches synchronous
                // signal writes before flushing effects, so updating both in the same tap
                // callback results in a single effect execution with consistent state.
                const currentLanguage = store
                    .pageLanguages()
                    .find((lang) => lang.id === languageId);

                return {
                    page: pageDataValue,
                    currentLanguage
                };
            });

            // Only a page that finished loading counts: while one loads, the language may still be
            // the previous page's. A language missing from `pageLanguages` counts as unknown, not
            // as missing; every load refreshes that list with all the system's languages.
            const $pageMissingLanguage = computed<DotLanguage | null>(() => {
                if (store.uveStatus() !== UVE_STATUS.LOADED) {
                    return null;
                }

                const { currentLanguage } = pageTranslateProps();

                return currentLanguage && !currentLanguage.translated ? currentLanguage : null;
            });

            const pageFriendlyParams = computed(() => {
                const params = {
                    ...(store.pageParams() ?? {}),
                    ...(store.viewParams() ?? {})
                };

                return normalizeQueryParams(params);
            });

            return {
                pageAsset,
                $requestWithParams,
                // Page context computeds
                pageLanguageId,
                pageLanguage,
                pageURI,
                pageVariantId,
                pageTranslateProps,
                $pageMissingLanguage,
                pageFriendlyParams
            } satisfies PageComputed & {
                $requestWithParams: Signal<{
                    query: string;
                    variables: Record<string, string>;
                } | null>;
            };
        })
    );
}
