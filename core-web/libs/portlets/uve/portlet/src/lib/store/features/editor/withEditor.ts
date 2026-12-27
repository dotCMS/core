import { patchState, signalStoreFeature, type, withComputed, withMethods } from '@ngrx/signals';

import { computed, inject, Signal, untracked } from '@angular/core';

import {
    DotCMSContentlet,
    DotTreeNode,
    SeoMetaTags,
    SeoMetaTagsResult
} from '@dotcms/dotcms-models';
import { UVE_MODE } from '@dotcms/types';
import { StyleEditorFormSchema } from '@dotcms/types/internal';
import { WINDOW } from '@dotcms/utils';
import { getContentletsInContainer } from '@dotcms/uve/internal';

import {
    ContentletEditData,
    PageData,
    PageDataContainer,
    ReloadEditorContent,
    UVE_EDIT_PANEL_TABS
} from './models';

import {
    Container,
    ContentletArea,
    EmaDragItem
} from '../../../edit-ema-editor/components/ema-page-dropzone/types';
import { DEFAULT_PERSONA } from '../../../shared/consts';
import { EDITOR_STATE, UVE_STATUS } from '../../../shared/enums';
import {
    ActionPayload,
    ContainerPayload,
    ContentletPayload,
    DotPageAssetParams,
    PositionPayload,
    SelectedContentlet
} from '../../../shared/models';
import {
    areContainersEquals,
    getContentTypeVarRecord,
    getFullPageURL,
    getPersonalization,
    mapContainerStructureToArrayOfContainers,
    sanitizeURL
} from '../../../utils';
import { PageType, UVEState } from '../../models';
import { PageComputed, PageLoadingConfigState } from '../page/withPage';

import type { WorkflowLockComputed } from '../workflow/withWorkflow';

export interface ViewComputed {
    viewMode: Signal<UVE_MODE>;
}

export interface EditorComputed {
    editorCanEditContent: Signal<boolean>;
    editorCanEditLayout: Signal<boolean>;
    editorCanEditStyles: Signal<boolean>;
    editorEnableInlineEdit: Signal<boolean>;
    editorHasAccessToEditMode: Signal<boolean>;
}

export interface SetSeoDataParams {
    ogTags: SeoMetaTags;
    ogTagsResults: SeoMetaTagsResult[];
}

const buildIframeURL = ({
    url,
    params,
    dotCMSHost
}: {
    url: string;
    params: DotPageAssetParams;
    dotCMSHost: string;
}) => {
    const host = (params.clientHost || dotCMSHost).replace(/\/$/, '');
    const pageURL = getFullPageURL({ url, params, userFriendlyParams: true });
    const iframeURL = new URL(`${host}/${pageURL}&dotCMSHost=${dotCMSHost}`);

    return iframeURL.toString();
};

/**
 * Editor feature - Manages editor UI state and capabilities
 *
 * Responsibilities:
 * - Editor UI state (drag/drop, bounds, active contentlet, content area)
 * - Editor panel preferences (palette, right sidebar)
 * - Edit capabilities (canEditContent, canEditLayout, canEditStyles)
 * - Inline editing mode (based on edit mode)
 * - Page render data and iframe URL generation
 * - Style schemas for contentlet styling
 * - SEO/OG tags management
 *
 * Dependencies:
 * - UVEState: Flat editor state (editorDragItem, editorBounds, etc.)
 * - PageLoadingConfigState: Client readiness, for the iframe loading state
 * - PageComputed: Access to page data for edit checks
 * - WorkflowLockComputed: Access to lock state for permission checks
 * - ViewComputed: Access to viewMode for edit/preview mode checks
 */
export function withEditor() {
    return signalStoreFeature(
        {
            state: type<UVEState & Pick<PageLoadingConfigState, 'isClientReady'>>(),
            props: type<PageComputed & WorkflowLockComputed & ViewComputed>()
        },
        withComputed((store) => {
            const dotWindow = inject(WINDOW);

            const editorHasAccessToEditMode = computed(() => {
                const isPageEditable = store.pageAsset()?.page?.canEdit;

                // A live experiment no longer freezes the page (#37308). Editors can fix a variant
                // mid-run; the shell's warning banner is what tells them the run's results will
                // then mix data from before and after the change. Nothing here gates on
                // experiment status any more — and nothing else here may be dropped with it.
                if (!isPageEditable) {
                    return false;
                }

                // Editing always requires lock ownership: not locked at all, or
                // locked by the current user. A lock held by someone else must be
                // released (and re-locked by this user) before editing is allowed —
                // this applies with or without the toggle-lock feature flag.
                return !store.$lockIsPageLocked();
            });

            const hasPermissionToEditLayout = computed(() => {
                const canEditPage = store.pageAsset()?.page?.canEdit;
                // Layout editing only works on standard (drawed) templates.
                // Advanced templates are hand-coded HTML/CSS and have no
                // structured row/column layout the editor can mutate, so
                // even a user with full page-edit permission can't edit
                // their layout — the nav button stays disabled with the
                // "advanced-template" tooltip.
                const canDrawTemplate = store.pageAsset()?.template?.drawed;

                // A live experiment no longer blocks the layout either (#37308). Exactly one term
                // left this expression; the other three still decide it, and each refuses for its
                // own reason — no edit permission, a hand-coded template with no rows to move, or
                // a lock held by someone else.
                return canEditPage && canDrawTemplate && !store.$lockIsPageLocked();
            });

            // Public capabilities (exported via EditorComputed interface)
            const editorCanEditContent = computed(() => {
                return editorHasAccessToEditMode() && store.viewMode() === UVE_MODE.EDIT;
            });

            const editorCanEditLayout = computed(() => {
                return hasPermissionToEditLayout();
            });

            const editorCanEditStyles = computed(() => {
                return store.flags()?.FEATURE_FLAG_UVE_STYLE_EDITOR;
            });

            const editorEnableInlineEdit = computed(() => {
                return store.viewMode() === UVE_MODE.EDIT;
            });

            /**
             * The selected contentlet as the edit panel shows it: the page-asset version when the
             * page holds it, which is the latest saved one, otherwise the selection's own payload.
             */
            const $editorContentletEditData = computed<ContentletEditData>(() => {
                const { container, contentlet: contentletPayload } =
                    store.editorSelected()?.payload ?? {};

                // Get the full contentlet from containers using the SDK utility.
                // It handles both uuid-${uuid} and uuid-dotParser_${uuid} key formats.
                let contentlet: DotCMSContentlet = contentletPayload as DotCMSContentlet;
                const pageAsset = store.pageAsset();

                if (
                    container?.identifier &&
                    container?.uuid &&
                    contentletPayload?.identifier &&
                    pageAsset?.containers?.[container.identifier]
                ) {
                    const contentlets = getContentletsInContainer(pageAsset, {
                        identifier: container.identifier,
                        uuid: container.uuid,
                        historyUUIDs: []
                    });
                    const foundContentlet = contentlets.find(
                        (c) => c.identifier === contentletPayload.identifier
                    );

                    if (foundContentlet) {
                        // The page-asset contentlet is the fresher one (new inode after
                        // a save), but it carries no permission — `canEdit` only exists
                        // on the DOM payload. Carry it across the swap or the quick-edit
                        // panel has nothing to gate on.
                        contentlet = {
                            ...(foundContentlet as DotCMSContentlet),
                            ...(contentletPayload?.canEdit === undefined
                                ? {}
                                : { canEdit: contentletPayload.canEdit })
                        };
                    }
                }

                return { container, contentlet };
            });

            /**
             * Whether the selected contentlet may be modified. Drives the edit panel's style tab
             * and the style-editor guard, mirroring the quick-edit gate so neither tab offers a
             * way to change a contentlet the user has no permission on. Fail-open when the
             * permission is absent.
             */
            const editorCanEditSelectedContentlet = computed(
                () => $editorContentletEditData()?.contentlet?.['canEdit'] !== false
            );

            return {
                editorCanEditContent,
                editorCanEditLayout,
                editorCanEditStyles,
                editorEnableInlineEdit,
                editorHasAccessToEditMode,
                $editorContentletEditData,
                editorCanEditSelectedContentlet,
                /**
                 * Whether the page in the iframe is still loading: the page itself is loading,
                 * or a headless page in edit mode is still waiting for its client to be ready.
                 */
                $editorIsIframeLoading: computed<boolean>(() => {
                    const isEditMode = store.viewMode() === UVE_MODE.EDIT;
                    const isPageReady =
                        store.pageType() === PageType.TRADITIONAL ||
                        store.isClientReady() ||
                        !isEditMode;

                    return !isPageReady || store.uveStatus() === UVE_STATUS.LOADING;
                }),

                $allowContentDelete: computed<boolean>(() => {
                    const numberContents = store.pageAsset()?.numberContents;
                    const viewAs = store.pageAsset()?.viewAs;
                    const persona = viewAs?.persona;
                    const isDefaultPersona = persona?.identifier === DEFAULT_PERSONA.identifier;

                    return numberContents! > 1 || !persona || isDefaultPersona;
                }),
                $allowedContentTypes: computed<Record<string, true>>(() => {
                    return getContentTypeVarRecord(store.pageAsset()?.containers);
                }),
                /** Whether the page can have tools for its content now, whatever they show. */
                $showContentletControls: computed<boolean>(
                    () => editorCanEditContent() && store.editorState() === EDITOR_STATE.IDLE
                ),
                $styleSchema: computed<StyleEditorFormSchema | undefined>(() => {
                    const selected = store.editorSelected();
                    const styleSchemas = store.editorStyleSchemas();
                    const contentSchema = styleSchemas.find(
                        (schema) =>
                            schema.contentType === selected?.payload?.contentlet?.contentType
                    );
                    return contentSchema;
                }),
                $isDragging: computed<boolean>(() => {
                    const editorState = store.editorState();
                    return (
                        editorState === EDITOR_STATE.DRAGGING ||
                        editorState === EDITOR_STATE.SCROLL_DRAG
                    );
                }),
                /**
                 * "The iframe layout is mid-flux; bounds are stale." True
                 * during scroll, scroll+drag, and any kind of resize
                 * (canvas, device, zoom, manual handle, sidebar reflow).
                 *
                 * Consumers should treat this as a lock: hide overlays,
                 * skip layout-dependent computations. The lock releases
                 * when SET_BOUNDS arrives with fresh coords (the actions
                 * handler flips state back to IDLE).
                 *
                 * Naming this predicate decouples consumers from the
                 * specific enum members that compose it — if the state
                 * machine grows new transient phases, only this computed
                 * needs to know about them.
                 */
                $iframeLayoutLocked: computed<boolean>(() => {
                    const editorState = store.editorState();
                    return (
                        editorState === EDITOR_STATE.SCROLLING ||
                        editorState === EDITOR_STATE.SCROLL_DRAG ||
                        editorState === EDITOR_STATE.RESIZING
                    );
                }),
                $areaContentType: computed<string>(() => {
                    return store.editorContentArea()?.payload?.contentlet?.contentType ?? '';
                }),
                $pageData: computed<PageData>(() => {
                    const page = store.pageAsset()?.page;
                    const viewAs = store.pageAsset()?.viewAs;
                    const containersData = store.pageAsset()?.containers ?? {};

                    const containers: PageDataContainer[] =
                        mapContainerStructureToArrayOfContainers(containersData);
                    const personalization = getPersonalization(viewAs?.persona);

                    return {
                        containers,
                        personalization,
                        id: page?.identifier as string,
                        languageId: viewAs?.language?.id as number,
                        personaTag: viewAs?.persona?.keyTag
                    };
                }),
                $reloadEditorContent: computed<ReloadEditorContent>(
                    () => ({
                        code: store.pageAsset()?.page?.rendered,
                        pageType: store.pageType(),
                        enableInlineEdit: editorEnableInlineEdit(),
                        pageAssetRef: store.pageAsset()
                    }),
                    {
                        // Effects that depend on this fire on every signal
                        // cycle when reading reactive parents — even if values
                        // are unchanged. Compare by field so the reload effect
                        // only runs when something actually changed.
                        //
                        // Include `pageAssetRef` so contentlet edits / removes
                        // / drag-drops (which patch pageAssetResponse to a new
                        // object via setPageAsset) DO trigger a re-emit — the
                        // headless consumer needs UVE_SET_PAGE_DATA to render
                        // the new structure. Without this, only changes to the
                        // server-rendered `code` (traditional pages) would
                        // fire the effect.
                        equal: (a, b) =>
                            a.code === b.code &&
                            a.pageType === b.pageType &&
                            a.enableInlineEdit === b.enableInlineEdit &&
                            a.pageAssetRef === b.pageAssetRef
                    }
                ),
                $pageRender: computed<string | undefined>(() => {
                    return store.pageAsset()?.page?.rendered;
                }),
                $editorIsInDraggingState: computed<boolean>(() => {
                    return store.editorState() === EDITOR_STATE.DRAGGING;
                }),
                $iframeURL: computed<string | InstanceType<typeof String>>(() => {
                    /*
                        Here we need to trigger recomputation when page data changes.
                        This should change in future UVE improvements.
                        More info: https://github.com/dotCMS/core/issues/31475 and https://github.com/dotCMS/core/issues/32139
                     */
                    const vanityUrlData = store.pageAsset()?.vanityUrl;
                    const vanityURL = vanityUrlData?.url;
                    const pageType = untracked(() => store.pageType());
                    const params = untracked(() => store.pageParams())!;

                    if (pageType === PageType.TRADITIONAL) {
                        // Force iframe reload on every page load to avoid caching issues and window dirty state
                        // We need a new reference to avoid the iframe to be cached
                        // More reference: https://github.com/dotCMS/core/issues/30981
                        return new String('');
                    }

                    const url = sanitizeURL(vanityURL ?? params.url);
                    const dotCMSHost = dotWindow?.location?.origin;

                    return buildIframeURL({
                        url,
                        params,
                        dotCMSHost
                    });
                })
            };
        }),
        withMethods((store) => {
            return {
                /**
                 * The page scrolled. During a drag on a page that reports its `scrollY`, the
                 * drop targets stay and move with the page: every container is shifted by how
                 * far the page scrolled since the bounds were taken, and the drag stays in
                 * `DRAGGING`. Otherwise the bounds are cleared until the page sends fresh ones,
                 * in `SCROLL_DRAG` during a drag and `SCROLLING` outside one. Every reported
                 * `scrollY` is recorded, so a later drag measures from it.
                 *
                 * @param scrollY the page's scroll offset; absent on older `@dotcms/uve`
                 */
                updateEditorScrollState(scrollY?: number) {
                    const dragItem = store.editorDragItem();
                    const reportsScrollY = typeof scrollY === 'number' && Number.isFinite(scrollY);

                    if (dragItem && reportsScrollY) {
                        // Contentlets are placed relative to their container, so moving the
                        // containers moves everything. Each report shifts by the change since
                        // the last one, which adds up to the change since the bounds were taken.
                        const delta = scrollY - store.editorScrollY();
                        // The page reports each frame twice with the same scrollY. New bounds
                        // make the dropzone resolve its target again, so a zero shift keeps them.
                        const editorBounds =
                            delta === 0
                                ? store.editorBounds()
                                : store.editorBounds().map((container) => ({
                                      ...container,
                                      y: container.y - delta
                                  }));

                        patchState(store, {
                            editorScrollY: scrollY,
                            editorBounds,
                            editorContentArea: null,
                            editorState: EDITOR_STATE.DRAGGING
                        });

                        return;
                    }

                    // Keep editorSelected: the SDK's auto-bounds
                    // channel pushes fresh SET_BOUNDS once scrolling settles
                    // and the SET_BOUNDS handler re-anchors the selected
                    // toolbar to the contentlet's new on-screen position.
                    // Hover area is dropped because pointer state is
                    // undefined mid-scroll.
                    patchState(store, {
                        editorScrollY: reportsScrollY ? scrollY : store.editorScrollY(),
                        editorBounds: [],
                        editorContentArea: null,
                        editorState: dragItem ? EDITOR_STATE.SCROLL_DRAG : EDITOR_STATE.SCROLLING
                    });
                },
                /**
                 * A new document loaded in the iframe, at the top: later scroll reports are
                 * measured from 0, not from where the previous document was.
                 */
                resetEditorScrollY() {
                    patchState(store, { editorScrollY: 0 });
                },
                updateEditorOnScrollEnd() {
                    const dragItem = store.editorDragItem();
                    patchState(store, {
                        editorState: dragItem ? EDITOR_STATE.DRAGGING : EDITOR_STATE.IDLE
                    });
                },
                /**
                 * Flag the editor as resizing the iframe; clears bounds/hover
                 * area so contentlet-tools and dropzone hide during the drag.
                 *
                 * Keep editorSelected: state = RESIZING already
                 * gates `$showContentletControls` so the toolbar hides; the
                 * inode is needed by the SET_BOUNDS handler to re-anchor the
                 * selected toolbar to fresh coords once the resize ends.
                 */
                updateEditorResizeState() {
                    patchState(store, {
                        editorBounds: [],
                        editorContentArea: null,
                        editorState: EDITOR_STATE.RESIZING
                    });
                },
                /**
                 * Counterpart to updateEditorResizeState — restore IDLE on
                 * release. Used as a safety flip for paths where the SDK's
                 * auto-bounds channel may not emit (e.g. resize-handle
                 * cancellation with no actual size change, component
                 * destroyed mid-drag). When the layout DOES settle, the
                 * SET_BOUNDS handler flips IDLE first; this becomes a no-op.
                 */
                updateEditorOnResizeEnd() {
                    patchState(store, { editorState: EDITOR_STATE.IDLE });
                },
                setEditorState(state: EDITOR_STATE) {
                    patchState(store, {
                        editorState: state
                    });
                },
                setEditorDragItem(dragItem: EmaDragItem) {
                    patchState(store, {
                        editorDragItem: dragItem,
                        editorState: EDITOR_STATE.DRAGGING
                    });
                },
                setEditorBounds(bounds: Container[]) {
                    patchState(store, {
                        editorBounds: bounds
                    });
                },
                setStyleSchemas(styleSchemas: StyleEditorFormSchema[]) {
                    patchState(store, {
                        editorStyleSchemas: styleSchemas
                    });
                },
                resetEditorProperties() {
                    patchState(store, {
                        editorDragItem: null,
                        editorContentArea: null,
                        editorBounds: [],
                        editorState: EDITOR_STATE.IDLE
                    });
                },
                setContentletArea(contentArea: ContentletArea) {
                    const currentArea = store.editorContentArea();
                    const isSameX = currentArea?.x === contentArea?.x;
                    const isSameY = currentArea?.y === contentArea?.y;

                    if (isSameX && isSameY) {
                        // Prevent updating the state if the contentlet area is the same
                        // This is because in inline editing, when we select to not copy the content and edit global
                        // The contentlet area is updated on focus with the same values and IDLE
                        // Losing the INLINE_EDITING state and making the user to open the dialog for checking whether to copy the content or not
                        // Which is an awful UX

                        return;
                    }
                    patchState(store, {
                        editorContentArea: contentArea,
                        editorState: EDITOR_STATE.IDLE
                    });
                },
                resetContentletArea() {
                    patchState(store, {
                        editorContentArea: null,
                        editorState: EDITOR_STATE.IDLE
                    });
                },
                /**
                 * Replace the entire selection record (bounds + payload).
                 * Used by the SDK's CONTENTLET_CLICKED handler and the
                 * hover toolbar's bolt / palette buttons.
                 */
                setSelected(selected: SelectedContentlet) {
                    patchState(store, { editorSelected: selected });
                },
                /**
                 * Patch only the payload of the current selection,
                 * preserving bounds. Used after a save / fork where the
                 * contentlet's data changed but its on-screen position
                 * did not. No-op if nothing is currently selected.
                 */
                setSelectedPayload(payload: ActionPayload) {
                    const current = store.editorSelected();
                    if (current) {
                        patchState(store, { editorSelected: { ...current, payload } });
                    }
                },
                resetSelected() {
                    patchState(store, { editorSelected: null });
                },
                getPageSavePayload(positionPayload: PositionPayload): ActionPayload {
                    const { containers, languageId, id, personaTag } = store.$pageData();

                    const { contentletsId } = containers.find((container) =>
                        areContainersEquals(container, positionPayload.container)
                    ) ?? { contentletsId: [] };

                    const container = positionPayload.container
                        ? {
                              ...positionPayload.container,
                              contentletsId
                          }
                        : null;

                    return {
                        ...positionPayload,
                        language_id: languageId.toString(),
                        pageId: id,
                        pageContainers: containers,
                        personaTag,
                        container: container as ContainerPayload
                    };
                },
                getCurrentTreeNode(
                    container: ContainerPayload,
                    contentlet: ContentletPayload
                ): DotTreeNode {
                    const { identifier: contentId } = contentlet;
                    const {
                        uuid: relationType,
                        contentletsId,
                        identifier: containerId
                    } = container;

                    const { personalization, id: pageId } = store.$pageData();
                    const variantId = store.pageVariantId();
                    const treeOrder = contentletsId!.findIndex((id) => id === contentId).toString();

                    return {
                        contentId,
                        containerId,
                        relationType,
                        variantId,
                        personalization,
                        treeOrder,
                        pageId
                    };
                },
                setOgTags(ogTags: SeoMetaTags) {
                    patchState(store, {
                        editorOgTags: ogTags
                    });
                },
                /** Updates both editor OG tags and view OG tag results in a single state update. */
                setSeoData({ ogTags, ogTagsResults }: SetSeoDataParams) {
                    patchState(store, {
                        editorOgTags: ogTags,
                        viewOgTagsResults: ogTagsResults
                    });
                },
                setPaletteOpen(open: boolean) {
                    patchState(store, {
                        editorPaletteOpen: open
                    });
                },
                setEditPanelOpen(open: boolean) {
                    patchState(store, {
                        editorEditPanelOpen: open
                    });
                },
                /** Shows the given tab of the edit panel; leaves the panel open or closed. */
                editorSetEditPanelTab(tab: UVE_EDIT_PANEL_TABS) {
                    patchState(store, {
                        editorEditPanelTab: tab
                    });
                },
                /** Records whether the content editor is placed; it sets this itself. */
                editorSetContentEditorPlaced(placed: boolean) {
                    patchState(store, {
                        editorContentEditorPlaced: placed
                    });
                },
                cancelContentletEdit() {
                    patchState(store, {
                        editorSelected: null,
                        editorEditPanelOpen: false,
                        editorContentArea: null
                    });
                }
            };
        })
    );
}
