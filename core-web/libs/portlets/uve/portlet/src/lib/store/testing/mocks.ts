import { DEFAULT_CANVAS_PAGE_WIDTH } from '../../shared/consts';
import { EDITOR_STATE, UVE_STATUS } from '../../shared/enums';
import { UVE_EDIT_PANEL_TABS } from '../features/editor/models';
import { IframeAccessMode, Orientation, PageType, UVEState } from '../models';

/**
 * Base UVEState for store tests.
 * Use createInitialUVEState(overrides) to extend/customize per test.
 */
export const BASE_UVE_STATE: UVEState = {
    uveStatus: UVE_STATUS.LOADED,
    uveCurrentUser: null,
    flags: {},
    pageParams: null,
    pageLanguages: [],
    pageType: PageType.HEADLESS,
    iframeAccessMode: IframeAccessMode.CROSS_ORIGIN,
    pageExperiment: null,
    pageErrorCode: null,
    workflowActions: [],
    workflowIsLoading: false,
    workflowLockIsLoading: false,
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
    viewDevice: null,
    viewDeviceOrientation: Orientation.LANDSCAPE,
    viewSocialMedia: null,
    viewParams: null,
    viewOgTagsResults: null,
    viewZoomLevel: 100,
    viewIframeWidth: 0,
    viewIframeHeight: 0,
    viewCanvasAvailableWidth: 0,
    viewCanvasAvailableHeight: 0,
    viewCanvasZoom: 'width',
    viewPageWidth: DEFAULT_CANVAS_PAGE_WIDTH,
    viewPageHeight: 0
};

/**
 * Creates initial UVEState for tests with optional overrides.
 * @param overrides - Partial state to merge over the base
 */
export function createInitialUVEState(overrides?: Partial<UVEState>): UVEState {
    return { ...BASE_UVE_STATE, ...overrides };
}
