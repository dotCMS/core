import { patchState, signalStore, withFeature, withMethods, withState } from '@ngrx/signals';

import { withFlags } from '@dotcms/store';
import { DotCMSPageAsset } from '@dotcms/types';

import { withContentTypeCache } from './features/content-type-cache/withContentTypeCache';
import { UVE_EDIT_PANEL_TABS } from './features/editor/models';
import { withView } from './features/editor/toolbar/withView';
import { withEditor } from './features/editor/withEditor';
import { withEditorInsert } from './features/editor/withEditorInsert';
import { withSelectionAnchor } from './features/editor/withSelectionAnchor';
import { withLayout } from './features/layout/withLayout';
import { WithLayoutEditingMembers, withLayoutEditing } from './features/layout/withLayoutEditing';
import { withPage } from './features/page/withPage';
import { WithPageApiMethods, withPageApi } from './features/page-api/withPageApi';
import { withTrack } from './features/track/withTrack';
import { withUve } from './features/uve/withUve';
import { withWorkflow } from './features/workflow/withWorkflow';
import { IframeAccessMode, Orientation, PageType, UVEState } from './models';

import {
    DEFAULT_CANVAS_PAGE_WIDTH,
    DEFAULT_DEVICE,
    DEFAULT_VIEW_ZOOM_LEVEL,
    UVE_FEATURE_FLAGS
} from '../shared/consts';
import { EDITOR_STATE, UVE_STATUS } from '../shared/enums';

// Some properties can be computed
// Ticket: https://github.com/dotCMS/core/issues/30760
const initialState: UVEState = {
    // UVE system state (managed by withUve)
    uveStatus: UVE_STATUS.LOADING,
    uveCurrentUser: null,
    // Flags — withFlags populates this on init; see the note on UVEState.flags for why the slice
    // is also declared here rather than left entirely to the feature.
    flags: {},
    // Page state (managed by withPage)
    pageParams: null,
    pageLanguages: [],
    pageType: PageType.TRADITIONAL,
    iframeAccessMode: IframeAccessMode.LOCAL,
    pageExperiment: null,
    pageErrorCode: null,
    // Workflow state (managed by withWorkflow)
    workflowActions: [],
    workflowIsLoading: false,
    workflowLockIsLoading: false,
    // Note: Page asset properties removed (page, site, template, containers, viewAs, vanityUrl, urlContentMap, numberContents)
    // Access via computed signal: store.pageAsset()
    // Editor state (flattened with editor* prefix)
    editorDragItem: null,
    editorBounds: [],
    editorScrollY: 0,
    editorState: EDITOR_STATE.IDLE,
    editorContentArea: null,
    editorSelected: null,
    editorPaletteOpen: true,
    editorEditPanelOpen: false,
    editorEditPanelTab: UVE_EDIT_PANEL_TABS.QUICK_EDIT,
    editorContentEditorPlaced: false,
    editorOgTags: null,
    editorStyleSchemas: [],
    // View state (device, orientation, social media, zoom)
    viewDevice: DEFAULT_DEVICE,
    viewDeviceOrientation: Orientation.LANDSCAPE,
    viewSocialMedia: null,
    viewParams: null,
    viewOgTagsResults: null,
    viewZoomLevel: DEFAULT_VIEW_ZOOM_LEVEL,
    // Iframe size is initialized to 0; the editor sets it from the canvas viewport
    // synchronously in ngAfterViewInit before the first paint. Device presets and
    // resize handles update it afterward.
    viewIframeWidth: 0,
    viewIframeHeight: 0,
    viewCanvasAvailableWidth: 0,
    viewCanvasAvailableHeight: 0,
    viewCanvasZoom: 'width',
    viewPageWidth: DEFAULT_CANVAS_PAGE_WIDTH,
    viewPageHeight: 0
};

/**
 * Main UVE Store - Unified Visual Editor state management.
 *
 * This store manages all state for the Universal Visual Editor including:
 * - Page content and metadata
 * - Editor UI state (palette, sidebars, drag/drop)
 * - Workflow actions and permissions
 * - Client configuration and time machine (undo/redo)
 *
 * ## Feature Composition Order (CRITICAL - Do not reorder without reviewing dependencies)
 *
 * 1. withState - Base state
 * 2. withUve - Global system state (status, user)
 * 3. withFlags - Feature flags
 * 4. withPage - Page data + history (composes withHistory)
 * 5. withTrack - Analytics (standalone)
 * 6. withWorkflow - Workflow + lock (needs PageComputed, uses pageReload via type assertion)
 * 7. withMethods - updatePageResponse helper
 * 8. withLayout - Layout operations (needs page data)
 * 9. withView - View modes + zoom (needs page params)
 * 10. withEditor - Editor UI (needs PageComputed, WorkflowLockComputed, ViewComputed)
 * 11. withPageApi - Backend API (needs all above, provides pageReload)
 * 12. withEditorInsert - Inserts into a container and saves (needs editorSave from withPageApi)
 * 13. withLayoutEditing - Changes the layout and saves it (needs updateLayout from withLayout and the
 *     page fetches from withPageApi)
 *
 * Note: withWorkflow needs pageReload() from withPageApi (accessed via type assertion).
 * Workflow fetch runs reactively when page inode changes (withWorkflow onInit effect), not from page-api.
 *
 * @example
 * ```typescript
 * export class MyComponent {
 *   readonly store = inject(UVEStore);
 *
 *   ngOnInit() {
 *     const page = this.store.pageAsset()?.page;
 *   }
 * }
 * ```
 */
export const UVEStore = signalStore(
    { protectedState: false }, // TODO: remove when the unit tests are fixed
    // 1. Base state
    withState<UVEState>(initialState),
    // 2. Global system state
    withUve(),
    // 3. Feature flags
    withFlags(UVE_FEATURE_FLAGS),
    // 4. Page data + history
    withPage(),
    // 5. Analytics
    withTrack(),
    // 6. Workflow + lock
    withWorkflow(),
    // 7. Helper methods
    withMethods((store) => {
        return {
            updatePageResponse(pageAPIResponse: DotCMSPageAsset) {
                // Single source of truth - pageAsset properties accessed via store.pageAsset()
                store.setPageAsset({ pageAsset: pageAPIResponse });
                store.setUveStatus(UVE_STATUS.LOADED);
            },
            resetPageParams() {
                patchState(store, { pageParams: null });
            }
        };
    }),
    // 8. Layout operations
    withLayout(),
    // 9. View modes + zoom
    withView(),
    // 10. Editor UI
    withEditor(),
    // 11. Selection anchor (depends on withEditor's methods/computeds)
    withSelectionAnchor(),
    // 12. Content type cache (on-demand fetch + permanent session cache)
    withContentTypeCache(),
    // 13. Backend API (must be last - needs all dependencies above)
    withFeature((store) =>
        withPageApi({
            // Client configuration
            resetClientConfiguration: () => store.resetClientConfiguration(),
            markPageLoading: () => store.markPageLoading(),
            resetRequestMetadata: () => store.resetRequestMetadata(),

            // Request metadata
            requestMetadata: () => store.requestMetadata(),
            $requestWithParams: store.$requestWithParams,

            // Page asset management
            setPageAsset: (payload) => store.setPageAsset(payload),
            rollbackPageAssetResponse: () => store.rollbackPageAssetResponse(),

            // History management
            addHistory: (response) => store.addToHistory(response),
            resetHistoryToCurrent: () => store.resetHistoryToCurrent(),

            // Page access
            pageAsset: () => store.pageAsset()
        })
    ),
    // 14. Insert into a container and save (needs editorSave from withPageApi above)
    withEditorInsert(),
    // 15. Layout changes (needs the page fetches from withPageApi above)
    withFeature((store) => {
        const pageApi = store as unknown as WithPageApiMethods;

        return withLayoutEditing({
            pageAsset: () => store.pageAsset(),
            updateLayout: (layout) => store.updateLayout(layout),
            reloadPage: () => {
                // A site without a query of its own reloads itself, once for each change
                store.setPageReloadPending(false);

                return pageApi.pageRefetch();
            },
            loadSavedPage: () => pageApi.pageGetWhole(),
            hasSelectedContent: () => !!store.editorSelected(),
            clearSelectedContent: () => store.resetSelected(),
            openEditPanel: () => store.setEditPanelOpen(true)
        });
    })
);

/**
 * The UVE store with the members of `withPageApi` and `withLayoutEditing` typed. Those members
 * (`pageLoad`, `editorSave`, `layoutChange`…) reach `UVEStore`'s own type only through an index signature, as plain `Function`,
 * so a part of the editor that calls them injects the store as this:
 * `inject(UVEStore) as UVEStoreInstance`.
 */
export type UVEStoreInstance = InstanceType<typeof UVEStore> &
    WithPageApiMethods &
    WithLayoutEditingMembers;
