import { DotDeviceListItem, FeaturedFlags } from '@dotcms/dotcms-models';
import { DotFeatureFlags } from '@dotcms/store';
import { DotCMSViewAsPersona } from '@dotcms/types';
import { StyleEditorFieldType } from '@dotcms/types/internal';

import { CommonErrors } from './enums';
import { CommonErrorsInfo } from './models';

export const LAYOUT_URL = '/c/portal/layout';

export const PERSONA_KEY = 'com.dotmarketing.persona.id';

/**
 * Default relationship expansion depth sent to the Page API.
 *
 * The backend (`ContentUtils.addRelationships`) only expands relationship
 * fields on the page's contentlets when the `depth` query param is present
 * at all — omitting it skips relationship expansion entirely rather than
 * falling back to a default. UVE's REST page fetch (used for the editor's
 * own state on every page type, and as the pre-CLIENT_READY fetch for
 * headless pages) must always send a value so relationship data isn't
 * silently dropped from the page response.
 */
export const DEFAULT_PAGE_DEPTH = '0';

export const CONTENTLET_SELECTOR_URL = `/html/ng-contentlet-selector.jsp`;

export const HOST = 'http://localhost:3000';

export const EDIT_CONTENT_CALLBACK_FUNCTION = 'saveAssignCallBackAngular';

export const VIEW_CONTENT_CALLBACK_FUNCTION = 'angularWorkflowEventCallback';

export const IFRAME_SCROLL_ZONE = 100;

/**
 * The page's scroll speed during a drag, in px per 60fps frame, by how deep the pointer is in the
 * edge zone: `MIN` just inside the zone, rising on a quadratic ease to `MAX` at the edge. `MAX`
 * matches the cap `@dotcms/uve` applies to the velocity it receives.
 */
export const IFRAME_SCROLL_VELOCITY = {
    MIN: 2,
    MAX: 40
} as const;

/**
 * The least time (ms) between two one-step scroll requests sent for pages on an older
 * `@dotcms/uve`, which scroll 120px smoothly on each and ignore the velocity.
 */
export const IFRAME_LEGACY_SCROLL_THROTTLE_MS = 250;

export const CONTENTLET_CONTROLS_DRAG_ORIGIN = 'contentlet-controls';

/**
 * Coalescing window (ms) for persisting style-editor changes.
 *
 * This is intentionally small: it only batches a rapid burst of commits (e.g.
 * several quick radio clicks, or a blur landing right after a change) into a
 * single save. It is NOT used to "wait for typing to finish" — that is handled
 * by blur/Enter and by STYLE_EDITOR_INPUT_IDLE_SAVE_TIME.
 */
export const STYLE_EDITOR_SAVE_DEBOUNCE_TIME = 250;

/**
 * Idle window (ms) after the last keystroke before a continuous field
 * (text/number input) auto-commits without requiring blur/Enter.
 *
 * Deliberately much longer than any inter-keystroke gap, so even a slow typist
 * never triggers a save (or a traditional page reload) mid-word. Blur/Enter
 * still commits immediately — this is the "user stopped typing" fallback.
 */
export const STYLE_EDITOR_INPUT_IDLE_SAVE_TIME = 2000;

export const DEFAULT_IFRAME_HEIGHT = 1080;

export const DEFAULT_IFRAME_DOC_WIDTH = 1520;

export const MIN_IFRAME_WIDTH = 320;
export const MIN_IFRAME_HEIGHT = 400;

export const DEFAULT_VIEW_ZOOM_LEVEL = 100;

/**
 * The width a page gets on the canvas, whatever the size of the screen and of the panels, so that
 * everyone edits the same layout. It is wide enough for the layouts that sites have for desktops.
 */
export const DEFAULT_CANVAS_PAGE_WIDTH = 1440;

/**
 * Room around the page on the canvas, in pixels. The row bar takes 45 of those on the left, and the
 * column headers of the first row 29 of those at the top. The 28 over them are for the label that
 * names whose layout it is, which is down at the page while no such headers show.
 */
export const CANVAS_MARGIN = { TOP: 58, RIGHT: 24, BOTTOM: 24, LEFT: 56 } as const;

/** How wide a side panel of the editor can be, in pixels. */
export interface PanelWidth {
    MIN: number;
    DEFAULT: number;
    MAX: number;
}

export const PALETTE_WIDTH = { MIN: 220, DEFAULT: 260, MAX: 480 } as const;
export const EDIT_PANEL_WIDTH = { MIN: 260, DEFAULT: 300, MAX: 480 } as const;

/** The part of the window one side panel may take, so that the page always keeps some room. */
export const SIDE_PANEL_MAX = '35vw';

export const PALETTE_WIDTH_KEY = 'uve.palette.width';
export const EDIT_PANEL_WIDTH_KEY = 'uve.edit-panel.width';

/** The zoom limits of the canvas. A long page needs a lower one than a device to fit whole. */
export const CANVAS_ZOOM = { MIN: 5, MAX: 300 } as const;

export const COMMON_ERRORS: CommonErrorsInfo = {
    [CommonErrors.NOT_FOUND]: {
        icon: 'compass',
        title: 'editema.infopage.notfound.title',
        description: 'editema.infopage.notfound.description',
        buttonPath: '/pages',
        buttonText: 'editema.infopage.button.gotopages'
    },
    [CommonErrors.ACCESS_DENIED]: {
        icon: 'ban',
        title: 'editema.infopage.accessdenied.title',
        description: 'editema.infopage.accessdenied.description',
        buttonPath: '/pages',
        buttonText: 'editema.infopage.button.gotopages'
    }
};

export const DEFAULT_PERSONA: DotCMSViewAsPersona = {
    inode: '',
    host: 'SYSTEM_HOST',
    locked: false,
    stInode: 'c938b15f-bcb6-49ef-8651-14d455a97045',
    contentType: 'persona',
    identifier: 'modes.persona.no.persona',
    folder: 'SYSTEM_FOLDER',
    hasTitleImage: false,
    owner: 'SYSTEM_USER',
    url: 'demo.dotcms.com',
    sortOrder: 0,
    name: 'Default Visitor',
    hostName: 'System Host',
    modDate: '0',
    title: 'Default Visitor',
    personalized: false,
    baseType: 'PERSONA',
    archived: false,
    working: false,
    live: false,
    keyTag: 'dot:persona',
    languageId: 1,
    titleImage: 'TITLE_IMAGE_NOT_FOUND',
    modUserName: 'system user system user',
    hasLiveVersion: false,
    modUser: 'system'
};

// Add the Feature flags we want to fetch for UVE
export const UVE_FEATURE_FLAGS = [
    FeaturedFlags.FEATURE_FLAG_UVE_TOGGLE_LOCK,
    FeaturedFlags.FEATURE_FLAG_UVE_STYLE_EDITOR,
    FeaturedFlags.FEATURE_FLAG_PAGE_SCANNER
] as const;

/**
 * Type of the `flags` slice `withFlags(UVE_FEATURE_FLAGS)` contributes to the store — derived from
 * the list above so it can never drift from the flags actually fetched. Features that read
 * individual flags (not just contribute to the list) extend their `state` type constraint with
 * this, since `UVEState` itself does not declare `flags` (`withFlags` owns that slice).
 */
export type UVEFeatureFlags = DotFeatureFlags<(typeof UVE_FEATURE_FLAGS)[number]>;

export const DEFAULT_DEVICE: DotDeviceListItem = {
    icon: 'pi pi-desktop',
    identifier: 'default-id',
    name: 'uve.device.selector.default',
    cssHeight: '100', // This will be used in %
    inode: 'default',
    cssWidth: '100', // This will be used in %
    _isDefault: true
};

export const DEFAULT_DEVICES: DotDeviceListItem[] = [
    DEFAULT_DEVICE,
    {
        cssWidth: '820',
        name: 'uve.device.selector.tablet',
        icon: 'pi pi-tablet',
        cssHeight: '1180',
        inode: 'tablet',
        identifier: 'tablet-id',
        _isDefault: true
    },
    {
        inode: 'mobile',
        icon: 'pi pi-mobile',
        name: 'uve.device.selector.mobile',
        cssHeight: '844',
        identifier: 'mobile-id',
        cssWidth: '390',
        _isDefault: true
    }
];

/**
 * Constants for style editor field types.
 * Use these constants in templates instead of hardcoded strings.
 */
export const STYLE_EDITOR_FIELD_TYPES = {
    INPUT: 'input',
    DROPDOWN: 'dropdown',
    RADIO: 'radio',
    CHECKBOX_GROUP: 'checkboxGroup'
} as const satisfies Record<string, StyleEditorFieldType>;
