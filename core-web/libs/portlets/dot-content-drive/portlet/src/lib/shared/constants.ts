import {
    DOT_FOLDER_TREE_PAGE_SIZE,
    DotCMSBaseTypesContentTypes,
    DotSite
} from '@dotcms/dotcms-models';
import { DotUVEPaletteListTypes } from '@dotcms/portlets/dot-ema/ui';
import { CHIP_FILTER_SCROLL_HEIGHT, SYSTEM_HOST_ID } from '@dotcms/ui';
import { DOT_PANEL_URL_PARAM } from '@dotcms/utils';

import {
    DOT_CONTENT_DRIVE_SEARCH_SCOPE,
    DOT_CONTENT_DRIVE_VIEW_TYPE,
    DotContentDriveBaseTypeMenuOption,
    DotContentDrivePage,
    DotContentDrivePagination,
    DotContentDriveSearchScope,
    DotContentDriveSortOrder,
    DotContentDriveViewType
} from './models';

// We only need the host and the identifier from this, the other properties are mostly to comply with SiteEntity interface
export const SYSTEM_HOST: DotSite = {
    aliases: '',
    archived: false,
    hostname: SYSTEM_HOST_ID,
    identifier: SYSTEM_HOST_ID
};

// Default pagination
export const DEFAULT_PAGINATION: DotContentDrivePagination = {
    limit: 20,
    page: 1,
    offset: 0
};

/**
 * Page size for interactive folder-tree expand and load-more.
 * Re-exports the shared limit used by Host Folder Field so both stay in sync.
 */
export const FOLDER_TREE_PAGE_SIZE = DOT_FOLDER_TREE_PAGE_SIZE;

/**
 * Page size for the deep-link / initial hierarchy fetch only. One request per ancestor level
 * (parallel). Expand and load-more keep using {@link FOLDER_TREE_PAGE_SIZE}.
 *
 * Pinned to the backend's cap for `includePermissions=true`
 * (`content.drive.folder.search.permissions.max.per.page`, default 200): anything larger is
 * rejected with a 400, and the hierarchy load must carry permissions so every node the tree
 * renders on first paint can gate its context menu without a second round-trip.
 *
 * An ancestor sorting past this page is fetched individually instead of by widening the page,
 * see `getFolderHierarchyByPath`.
 *
 * Deliberately a whole multiple of {@link FOLDER_TREE_PAGE_SIZE}: load-more resumes in
 * 40-sized pages, so the hierarchy's page count has to convert to a clean page boundary.
 */
export const FOLDER_TREE_HIERARCHY_PAGE_SIZE = 200;

/** Minimum length the folder-search `name` filter accepts; shorter values are rejected with a 400. */
export const FOLDER_NAME_FILTER_MIN_LENGTH = 2;

/**
 * The search scope a drive starts on. Title, from feedback: an author typing into the box is
 * usually looking for an item by its name, and matching every field buried the item under
 * everything that mentioned the word. It is also the cheaper search. All Fields stays one click away.
 *
 * The server's own default is still All Fields, so the request names the scope whenever there is a
 * term (see the store's `$request`), rather than leaving Title to be read as "nothing chosen".
 */
export const DEFAULT_SEARCH_SCOPE: DotContentDriveSearchScope =
    DOT_CONTENT_DRIVE_SEARCH_SCOPE.TITLE;

/** The key the search scope travels under, in the filter state and in the address. */
export const SEARCH_SCOPE_FILTER_KEY = 'searchScope';

/**
 * Content Drive's own portlet id: the screen the editor's content type handoff is for (#38092), and
 * the portlet the legacy editor is told hosts it (`angularCurrentPortlet`).
 */
export const CONTENT_DRIVE_PORTLET_ID = 'content-drive';

export const DEFAULT_SORT = {
    field: 'modDate',
    order: DotContentDriveSortOrder.DESC
};

// Sort order from PrimeNG to dotCMS
export const SORT_ORDER: Record<number, DotContentDriveSortOrder> = {
    1: DotContentDriveSortOrder.ASC,
    [-1]: DotContentDriveSortOrder.DESC
};

// Default tree expanded
export const DEFAULT_TREE_EXPANDED = true;

/** The listing the Drive opens in when nothing says otherwise (FR-020). */
export const DEFAULT_VIEW_TYPE: DotContentDriveViewType = DOT_CONTENT_DRIVE_VIEW_TYPE.LIST;

// Default path, it needs to be undefined to show the root folder
export const DEFAULT_PATH = undefined;

/**
 * The site root as a browsable path.
 *
 * Distinct from {@link DEFAULT_PATH}: that is the *absence* of a path in the URL, while this is an
 * explicit "go to the root" the drive can be sent to — used when the folder being browsed stops
 * existing.
 */
export const ROOT_PATH = '/';

/**
 * The location value that means System Host rather than a place inside the current site.
 *
 * A reserved word can never be mistaken for a folder, because every real path begins with `/` and
 * this does not. That is what lets one value in the URL say all four things the sidebar can
 * select — absent for all site content, `/` for the site root, a path for a folder, and this —
 * without a second value beside it that could disagree.
 */
export const SYSTEM_HOST_PATH = 'SYSTEM_HOST';

/**
 * The `folder` a contentlet saved at its site's root carries: the site's root, not a folder that
 * can be looked up (#38089).
 */
export const SYSTEM_FOLDER_ID = 'SYSTEM_FOLDER';

export const DEFAULT_PAGE: DotContentDrivePage = {
    hasMoreContent: true,
    hasMoreFolders: true,
    folderCursor: 0,
    contentCursor: 0,
    offset: 0
};

// Map numbers to base types, ticket: https://github.com/dotCMS/core/issues/32991
export const MAP_NUMBERS_TO_BASE_TYPES = {
    1: DotCMSBaseTypesContentTypes.CONTENT,
    2: DotCMSBaseTypesContentTypes.WIDGET,
    3: DotCMSBaseTypesContentTypes.FORM,
    4: DotCMSBaseTypesContentTypes.FILEASSET,
    5: DotCMSBaseTypesContentTypes.HTMLPAGE,
    6: DotCMSBaseTypesContentTypes.PERSONA,
    7: DotCMSBaseTypesContentTypes.VANITY_URL,
    8: DotCMSBaseTypesContentTypes.KEY_VALUE,
    9: DotCMSBaseTypesContentTypes.DOTASSET
};

/**
 * Inverse of `MAP_NUMBERS_TO_BASE_TYPES` — base type variable → numeric key.
 * Avoids `Object.entries(...).find(...)` linear scans when persisting filters.
 *
 * Typed as `Partial<...>` because the map only covers the 9 entries above; if
 * `DotCMSBaseTypesContentTypes` ever gains a new variant, callers will need
 * to handle a possible `undefined` (the existing `.filter(Boolean)` guards do).
 */
export const MAP_BASE_TYPES_TO_NUMBERS: Partial<Record<DotCMSBaseTypesContentTypes, string>> =
    Object.fromEntries(
        Object.entries(MAP_NUMBERS_TO_BASE_TYPES).map(([key, value]) => [value, key])
    );

// Also re-exported: the shared chips write these keys, and the portlet's URL layer reads them.
export { USER_SEARCHABLE_PREFIX } from '@dotcms/ui';

// The "Show Shared Assets" key, which drives `includeSystemHost` on the search request. Living in
// the filter bag rather than its own query param is what gives it the URL encode/decode, the
// back/forward guard and the legacy-editor `CD_` round-trip for free, and it is always seeded so
// the applied state is visible in the URL rather than implied by an absent key.
//
// Re-exported rather than redefined: the chip that writes it now lives in `@dotcms/ui` and is
// shared with the AssetPicker, so one definition serves both. Kept exported from here so the
// portlet's existing importers — the URL encode/decode pair, the back/forward guard, the legacy
// `CD_` round-trip and `withFilterDefaults` — are untouched.
export {
    SHARED_ASSETS_DISABLED_VALUE,
    SHARED_ASSETS_ENABLED_VALUE,
    SHARED_ASSETS_FILTER_KEY
} from '@dotcms/ui';

// Re-exported rather than redefined: the field-filter chips that read these now live in
// `@dotcms/ui` and are shared with the AssetPicker, so one definition serves both. Kept exported
// from here so the portlet's own importers — the URL encode/decode pair and the store's request
// builder — are untouched.
export {
    FIELD_FILTER_BINARY_TYPE,
    FIELD_FILTER_CATEGORY_TYPE,
    FIELD_FILTER_CHECKBOX_TYPE,
    FIELD_FILTER_CUSTOM_TYPE,
    FIELD_FILTER_DATE_TIME_TYPE,
    FIELD_FILTER_DATE_TYPES,
    FIELD_FILTER_JSON_TYPE,
    FIELD_FILTER_KEY_VALUE_TYPE,
    FIELD_FILTER_MULTI_SELECT_TYPES,
    FIELD_FILTER_MULTI_VALUE_TYPES,
    FIELD_FILTER_MULTISELECT_TYPE,
    FIELD_FILTER_RADIO_TYPE,
    FIELD_FILTER_RELATIONSHIP_TYPE,
    FIELD_FILTER_SELECT_TYPE,
    FIELD_FILTER_SINGLE_SELECT_TYPES,
    FIELD_FILTER_STORY_BLOCK_TYPE,
    FIELD_FILTER_TEXT_FALLBACK_TYPES,
    FIELD_FILTER_TEXT_TYPES,
    FIELD_FILTER_TIME_ONLY_TYPE,
    TITLE_FIELD_VARIABLE,
    USER_SEARCHABLE_FIELD_TYPES,
    USER_SEARCHABLE_VALUE_SEPARATOR
} from '@dotcms/ui';

// Re-exported rather than redefined: the Status chip moved to `@dotcms/ui` and is shared with the
// AssetPicker, and the portlet's URL decode layer sanitizes against the same three values.
export { CONTENT_STATUS, STATUS_FILTER_KEY, STATUS_FILTER_OPTIONS } from '@dotcms/ui';

// Aliased rather than redefined: the portlet's panels are chip-filter popovers, so this is the
// same measurement `@dotcms/ui` already owns, not a second one that happens to match.
export const PANEL_SCROLL_HEIGHT = CHIP_FILTER_SCROLL_HEIGHT;

// Dialog type
export const DIALOG_TYPE = {
    FOLDER: 'FOLDER',
    CONTENT_TYPE_SELECTOR: 'CONTENT_TYPE_SELECTOR',
    ACTION_CENTER: 'ACTION_CENTER',
    /**
     * Edit Permissions for a folder. Opened through the store like the other folder dialogs, so
     * the URL can name it while it is open (#37759, FR-030); the shell renders it as the JSP
     * permissions dialog rather than in its own `p-dialog`.
     */
    FOLDER_PERMISSIONS: 'FOLDER_PERMISSIONS',
    /**
     * Import content from a CSV (#37896). Opened from the Upload menu; not named in the URL, since
     * the file the form holds can't survive a reload anyway.
     */
    IMPORT: 'IMPORT'
} as const;

/**
 * Root sizing for the Action Center dialog, as classes rather than inline styles.
 *
 * Fixed height so the content box has something to flex against — without it the column sizes to
 * content and the body never scrolls.
 *
 * **Classes, not `[style]`, and that is the whole point.** One `p-dialog` serves every dialog type
 * in this portlet, so whatever styles a type applies have to come back off when the next type opens.
 * PrimeNG's dialog root carries `[style]="sx('root')"` *and* `[ngStyle]="style"` on the same
 * element; NgStyle's additions land, but its removals are overwritten by the template's own style
 * map on the next change detection. The result was that the Action Center's `width`/`height` stayed
 * on the root for the rest of the session — open the workflow center once and Folder Settings was
 * sized wrong from then on. `[styleClass]` feeds `[class]`, an ordinary Angular class binding that
 * reconciles properly. The content box is unaffected: it has `[ngStyle]` alone, nothing competing.
 *
 * `display: flex` and `flex-direction: column` are deliberately absent — `sx('root')` already sets
 * both inline, which no class could override anyway.
 *
 * `max-h-[80vh]!` is the one that needs `!`: the theme puts `max-height: 90%` on `.p-dialog`, and
 * a bare utility only ties with it on specificity.
 */
export const ACTION_CENTER_DIALOG_CLASS =
    'w-168 max-w-[92vw] h-[80vh] max-h-[80vh]! overflow-hidden';

/**
 * Content-box styles for the Action Center dialog — the dialog's only scroll container.
 *
 * Applied as inline styles via `[contentStyle]` rather than utility classes: the theme sets
 * `overflow-y: auto` on `.p-dialog-content` and its runtime-injected CSS outranks a Tailwind
 * `overflow-hidden`. Inline styles win without needing `!` overrides. `min-height: 0` lets the box
 * shrink inside the flex column; without it a flex item refuses to go below its content height.
 */
/**
 * Root classes for the Import dialog: the Import form's width, and a height capped at 80vh so a
 * long form or preview scrolls inside the dialog. With {@link ACTION_CENTER_DIALOG_CONTENT_STYLE}
 * on its content box, the body scrolls and the buttons stay pinned below it.
 */
export const IMPORT_DIALOG_CLASS = 'w-175 max-w-[92vw] max-h-[80vh]! overflow-hidden';

/**
 * Root classes for the content type selector: room for about four cards per row, and a height of
 * at most 46rem or 80vh. With {@link ACTION_CENTER_DIALOG_CONTENT_STYLE} on its content box the
 * card list scrolls inside the dialog, however short the window is.
 */
export const CONTENT_TYPE_SELECTOR_DIALOG_CLASS =
    'w-152 max-w-[92vw] h-[min(80vh,46rem)] max-h-[80vh]! overflow-hidden';

export const ACTION_CENTER_DIALOG_CONTENT_STYLE = {
    display: 'flex',
    'flex-direction': 'column',
    flex: '1',
    'min-height': '0',
    overflow: 'hidden',
    padding: '0'
} as const;

export const DEFAULT_FILE_ASSET_TYPES = [{ id: 'FileAsset', name: 'File' }];

/**
 * Options for the folder settings "Upload Behavior" radio group. `value` is persisted to the
 * folder's `defaultBaseType`: `null` means "ask each time" (the upload menu is shown on every
 * upload), `DOTASSET`/`FILEASSET` force every upload to that base type. The backend routes the
 * concrete content type by file type.
 */
export const FOLDER_UPLOAD_BEHAVIOR_OPTIONS: {
    value: DotCMSBaseTypesContentTypes | null;
    labelKey: string;
    descriptionKey: string;
}[] = [
    {
        value: null,
        labelKey: 'content-drive.dialog.folder.upload-behavior.ask-each-time',
        descriptionKey: 'content-drive.dialog.folder.upload-behavior.ask-each-time.description'
    },
    {
        value: DotCMSBaseTypesContentTypes.DOTASSET,
        labelKey: 'content-drive.dialog.folder.upload-behavior.always-assets',
        descriptionKey: 'content-drive.dialog.folder.upload-behavior.always-assets.description'
    },
    {
        value: DotCMSBaseTypesContentTypes.FILEASSET,
        labelKey: 'content-drive.dialog.folder.upload-behavior.always-files',
        descriptionKey: 'content-drive.dialog.folder.upload-behavior.always-files.description'
    }
];

export const SUGGESTED_ALLOWED_FILE_EXTENSIONS = [
    '*.jpg',
    '*.jpeg',
    '*.gif',
    '*.png',
    '*.csv',
    '*.xls',
    '*.xlsx',
    '*.pdf',
    '*.doc',
    '*.docx',
    '*.txt',
    '*.zip',
    '*.rar',
    '*.tar',
    '*.gz'
];

export const SUCCESS_MESSAGE_LIFE = 4500;
/**
 * Longer than a success, deliberately (FR-023). Both messages that use it are shortfalls the
 * author has to act on, and one of them now carries a counts line plus a grouped line per
 * failure reason. It was 4200, which put the outcome an author has to read on screen for less
 * time than the one they can ignore.
 */
export const WARNING_MESSAGE_LIFE = 7000;
export const ERROR_MESSAGE_LIFE = 4500;

/**
 * How long an exported file stays in memory after its download starts (#37900). Releasing it at
 * once can abort a large download in some browsers; after this the browser has it.
 */
export const EXPORT_DOWNLOAD_URL_LIFETIME = 10_000;

/**
 * The default selection limit for an export, mirroring the server's default. The real limit is
 * `CONTENT_DRIVE_EXPORT_MAX_SELECTED_ITEMS`, read through the export state; this value is only used
 * until that read answers, or when the key is missing or not a positive whole number. Changing it
 * does not move the server's limit.
 */
export const MAX_SELECTION_ITEMS = 60;

/**
 * The configuration key holding the export selection limit; the server enforces the same value
 * (#37900).
 */
export const MAX_SELECTED_ITEMS_KEY = 'CONTENT_DRIVE_EXPORT_MAX_SELECTED_ITEMS';
export const MOVE_TO_FOLDER_WORKFLOW_ACTION_ID = 'dd4c4b7c-e9d3-4dc0-8fbf-36102f9c6324';

/**
 * The Content Drive URL params that say which side panel or folder dialog is open (#37759). They are
 * a supported entry point: other screens may link to them, and at most one of them is in the URL at
 * a time (FR-023). The panel ones are every surface's (`DOT_PANEL_URL_PARAM`), written by the opener
 * through `DotPanelUrlStateService` (#38303); the folder dialog ones are Content Drive's own.
 */
export const CONTENT_DRIVE_URL_PARAM = {
    /** Identifier of the content open for edit, in either editor. */
    EDIT_CONTENT: DOT_PANEL_URL_PARAM.EDIT_CONTENT,
    /** Language of the version open for edit. Read only together with `editContent`. */
    EDIT_CONTENT_LANG: DOT_PANEL_URL_PARAM.EDIT_CONTENT_LANG,
    /** Variable of the content type being created, in either editor. */
    CREATE_CONTENT: DOT_PANEL_URL_PARAM.CREATE_CONTENT,
    /** `true` while New Folder is open; its parent is the folder in `path`. */
    CREATE_FOLDER: 'createFolder',
    /** Identifier of the folder whose Folder Settings are open. */
    EDIT_FOLDER: 'editFolder',
    /** Identifier of the folder whose Edit Permissions dialog is open. */
    FOLDER_PERMISSIONS: 'folderPermissions'
} as const;

/**
 * Inode of the file open in Edit Code (#37965), every surface's `DOT_PANEL_URL_PARAM.EDIT_CODE`.
 * Unlike {@link CONTENT_DRIVE_URL_PARAM}, not an entry point in Content Drive: it is written so
 * that browser Back pops the panel through its unsaved-changes prompt instead of leaving Content
 * Drive, and a URL that carries it opens nothing.
 */
export const CONTENT_DRIVE_EDIT_CODE_PARAM = DOT_PANEL_URL_PARAM.EDIT_CODE;

/**
 * URL params that choose the listing (#37930). Kept apart from {@link CONTENT_DRIVE_URL_PARAM}: those
 * name something to open and are all cleared together when they conflict, and the view must survive
 * that.
 */
export const CONTENT_DRIVE_VIEW_PARAM = {
    /** The view asked for explicitly (`list` or `card`). Wins over everything, and is written back. */
    VIEW_TYPE: 'viewType',
    /**
     * A custom tool's default view (#37931). Read only; loses to the view the user remembered for
     * this screen, which is why it is not sent as `viewType`.
     */
    DEFAULT_VIEW_TYPE: 'defaultViewType'
} as const;

/**
 * The address params that say what the Drive shows: the folder, the filters (search term and
 * scope included), the sort and the user's tree toggle. The saved state is a copy of them
 * (#38092, FR-007).
 */
export const CONTENT_DRIVE_BROWSING_PARAM = {
    PATH: 'path',
    FILTERS: 'filters',
    SORT: 'sort',
    IS_TREE_EXPANDED: 'isTreeExpanded'
} as const;

/**
 * Operation key for the upload's own phase, the window before the server answers a handle.
 *
 * Its own key because it is a different run from the one the server then performs: this one can be
 * lost by closing the tab and reports nothing when it is, whereas the server's survives the author
 * leaving. Keying them apart is what lets the indicator hand off from one to the other.
 */
export const UPLOAD_BATCH_OPERATION = 'CONTENT_DRIVE_UPLOAD_BATCH';

/**
 * How many folder names a line prints before it counts them instead.
 *
 * Past this the line leads with the number and names none. Naming the first eight of fifty reads as
 * "eight folders failed", which is worse than saying nothing.
 *
 * **What is lost, stated honestly:** the names past this point are not in the notification. They are
 * in the run's durable record, which the author reaches by following the count (FR-027a) — so this
 * is a readability trade, not information the client threw away.
 */
export const MAX_FOLDER_NAMES = 8;

/**
 * The operation keys bulk folder delete and duplicate runs are registered under.
 *
 * Paired with the run's targets it forms the repeat guard — *this operation over these folders* —
 * so a delete running for minutes never blocks an unrelated action, nor a delete of different
 * folders (FR-018). Kept here rather than imported from the quick-action registry: the store's
 * guard key is its own concern, and tying it to a UI constant would make a rename of one silently
 * change the other.
 */
export const DELETE_FOLDER_OPERATION = 'DELETE_FOLDER';
export const DUPLICATE_FOLDER_OPERATION = 'DUPLICATE_FOLDER';

/**
 * Base-type options in the "New" menu (all base types except FORM, which is deprecated).
 * Each maps to a palette list type, whose base type `LIST_TYPE_BASE_TYPES` gives, and a Material
 * Symbols icon (rendered by the menu's custom item template, following the design's icon pattern).
 */
export const BASE_TYPE_MENU_OPTIONS: DotContentDriveBaseTypeMenuOption[] = [
    {
        labelKey: 'content-drive.base-type.content',
        icon: 'description',
        listType: DotUVEPaletteListTypes.ALL_CONTENT
    },
    {
        labelKey: 'content-drive.base-type.widget',
        icon: 'widgets',
        listType: DotUVEPaletteListTypes.ALL_WIDGET
    },
    {
        labelKey: 'content-drive.base-type.fileasset',
        icon: 'draft',
        listType: DotUVEPaletteListTypes.ALL_FILEASSET
    },
    {
        labelKey: 'content-drive.base-type.dotasset',
        icon: 'deployed_code',
        listType: DotUVEPaletteListTypes.ALL_DOTASSET
    },
    {
        labelKey: 'content-drive.base-type.persona',
        icon: 'person',
        listType: DotUVEPaletteListTypes.ALL_PERSONA
    },
    {
        labelKey: 'content-drive.base-type.vanity_url',
        icon: 'link',
        listType: DotUVEPaletteListTypes.ALL_VANITY_URL
    },
    {
        labelKey: 'content-drive.base-type.key_value',
        icon: 'key',
        listType: DotUVEPaletteListTypes.ALL_KEY_VALUE
    },
    {
        labelKey: 'content-drive.base-type.htmlpage',
        icon: 'article',
        listType: DotUVEPaletteListTypes.ALL_HTMLPAGE
    }
];
