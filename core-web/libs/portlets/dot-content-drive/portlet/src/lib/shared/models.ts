import { MenuItem } from 'primeng/api';

import {
    ComponentStatus,
    DotBatchItemResult,
    DotBulkUploadFailureReason,
    DotCMSContentType,
    DotCMSContentTypeField,
    DotCMSWorkflow,
    DotContentDriveActionableFolder,
    DotContentDriveActionableItem,
    DotContentDriveItem,
    DotFolder,
    DotFolderBulkDuplicateReason,
    DotFolderDeleteFailureReason,
    DotLanguage,
    DotSite
} from '@dotcms/dotcms-models';
import { DotFolderTreeNodeItem } from '@dotcms/portlets/content-drive/ui';
import { DotUVEPaletteListTypes } from '@dotcms/portlets/dot-ema/ui';
import { DotUploadBaseType, DotUploadSelection, DotUploadSelectorPayload } from '@dotcms/ui';
import type { DotPanelUrlIntent } from '@dotcms/utils';

import { DIALOG_TYPE } from './constants';

/**
 * The parameters for the buildTreeFolderNodes function.
 *
 * @export
 * @interface BuildTreeFolderNodesParams
 */
export interface BuildTreeFolderNodesParams {
    folderHierarchyLevels: DotFolder[][];
    targetPath: string;
    rootNode: DotFolderTreeNodeItem;
}

/**
 * Upload-flow types now live in `@dotcms/ui`, shared with the AssetPicker. Aliased here so the
 * portlet keeps its own naming.
 */
export type DotContentDriveUploadBaseType = DotUploadBaseType;
/**
 * What the Upload menu or the drop prompt shows. The Upload button's menu (#37896) also offers
 * Import CSV, and narrows the upload types to what the folder allows; a drop never imports.
 */
export type DotContentDriveUploadSelectorPayload = DotUploadSelectorPayload & {
    /** Opened from the Upload button, so Import CSV is offered too. */
    fromButton?: boolean;
    /** Whether the user may upload into the folder at all; `false` hides the upload types. */
    showUploadTypes?: boolean;
    /** The upload types to offer when the folder pins one; all when unset. */
    allowedBaseTypes?: DotUploadBaseType[];
};
export type DotContentDriveUploadSelection = DotUploadSelection;

/**
 * The status of the content drive.
 *
 * @export
 * @enum {string}
 */
export enum DotContentDriveStatus {
    LOADING = 'loading',
    LOADED = 'loaded',
    ERROR = 'error'
}

/**
 * Which fields a Content Drive search term is matched against.
 *
 * Not to be confused with a *browse* scope, which says where you are browsing. A browse scope says
 * where you are; a search scope says how a search reads what is there.
 *
 * `as const` rather than a TS `enum`, per TYPESCRIPT_STANDARDS.md. The values are the wire contract
 * and must match the server's `SearchScope`.
 */
export const DOT_CONTENT_DRIVE_SEARCH_SCOPE = {
    /** The term is matched against every indexed field. The default, and today's behaviour. */
    ALL_FIELDS: 'ALL_FIELDS',
    /** The term is matched against the contentlet title only. */
    TITLE: 'TITLE'
} as const;

export type DotContentDriveSearchScope =
    (typeof DOT_CONTENT_DRIVE_SEARCH_SCOPE)[keyof typeof DOT_CONTENT_DRIVE_SEARCH_SCOPE];

/**
 * The sort order of the content drive.
 *
 * @export
 * @enum {string}
 */
export enum DotContentDriveSortOrder {
    ASC = 'asc',
    DESC = 'desc'
}

/**
 * The pagination of the content drive.
 *
 * @export
 * @interface DotContentDrivePagination
 */
export interface DotContentDrivePagination {
    limit: number;
    page: number;
    offset: number;
}

/**
 * The sort of the content drive.
 *
 * @export
 * @interface DotContentDriveSort
 */
export interface DotContentDriveSort {
    field: string;
    order: DotContentDriveSortOrder;
}

/**
 * The init of the content drive.
 *
 * @export
 * @interface DotContentDriveInit
 */
export interface DotContentDriveInit {
    currentSite: DotSite;
    /**
     * The browsed location, or `undefined` when the URL carries none (`DEFAULT_PATH`).
     *
     * Declared as a required property holding `string | undefined` rather than an optional
     * `path?: string`. The difference matters here: this interface is extended by
     * {@link DotContentDriveState}, and an optional property makes the *signal* optional, so
     * every `store.path()` call becomes "cannot invoke possibly undefined". This form keeps the
     * signal required and puts the uncertainty where it actually lives, in the value.
     */
    path: string | undefined;
    filters: DotContentDriveFilters;
    isTreeExpanded: boolean;
    /**
     * The sort to show (#38092, FR-009): the address's, or the restored one. Absent keeps the sort
     * already shown, so a run before the site loads never undoes a sort the user picked.
     */
    sort?: DotContentDriveSort;
}

/**
 * What Content Drive keeps per user and screen to open where the user left it (#38092): the
 * filters in the shape the address decodes into, the folder, the sort and the tree toggle.
 */
export interface DotContentDriveSavedState {
    filters: DotContentDriveFilters;
    /** The folder as the address writes it; absent for all of the site's content. */
    path?: string;
    sort: DotContentDriveSort;
    isTreeExpanded: boolean;
}

/** What a saved value that was dropped was, so the user is told in words they know (FR-025c). */
export const DOT_CONTENT_DRIVE_DROPPED_KIND = {
    SEARCH_TERM: 'searchTerm',
    SORT: 'sort',
    TREE: 'tree',
    FOLDER: 'folder',
    FILTERS: 'filters',
    FILTER: 'filter',
    CONTENT_TYPE: 'contentType',
    LANGUAGE: 'language',
    WORKFLOW: 'workflow'
} as const;

export type DotContentDriveDroppedKind =
    (typeof DOT_CONTENT_DRIVE_DROPPED_KIND)[keyof typeof DOT_CONTENT_DRIVE_DROPPED_KIND];

/** One saved value Content Drive dropped, with the value as it was saved when it names one. */
export interface DotContentDriveDroppedValue {
    kind: DotContentDriveDroppedKind;
    value?: string;
}

/** A screen's saved state as read: what restores, and what could not be read (FR-025, FR-025a). */
export interface DotContentDriveSavedStateRead {
    /** `null` when nothing restores. */
    state: DotContentDriveSavedState | null;
    /** Whether the saved state was there but could not be read as a whole. */
    unreadable: boolean;
    /** The fields dropped while reading, in the order they were found. */
    dropped: DotContentDriveDroppedValue[];
}

/** What Content Drive tells the user about a saved state it could not restore whole. */
export const DOT_CONTENT_DRIVE_NOTICE_KIND = {
    UNREADABLE: 'unreadable',
    DROPPED: 'dropped'
} as const;

/**
 * One message about the saved state (FR-025, FR-025c). The id tells each message apart, so the
 * shell shows every one once, even two that arrive together.
 */
export type DotContentDriveSavedStateNotice =
    | { id: number; kind: typeof DOT_CONTENT_DRIVE_NOTICE_KIND.UNREADABLE }
    | {
          id: number;
          kind: typeof DOT_CONTENT_DRIVE_NOTICE_KIND.DROPPED;
          values: DotContentDriveDroppedValue[];
      };

/** The content type the editor handed over, offered above the list (#38092, FR-027). */
export interface DotContentDriveContentTypeOffer {
    variable: string;
    name: string;
}

/**
 * The values of a restored saved state that wait for a check that needs a request. Each is
 * reported if that first check drops it (FR-025c); after it, the value is like any other.
 */
export interface DotContentDriveRestoredChecks {
    contentTypes: string[];
    languages: string[];
    workflow: string[];
    /** The restored folder, until its first search answers (FR-020). */
    folder: string | null;
}

/** The restored list values whose first check is a request answering for many at once. */
export type DotContentDriveRestoredListCheck = Exclude<
    keyof DotContentDriveRestoredChecks,
    'folder'
>;

/**
 * The context menu data for the content drive.
 *
 * @export
 * @interface DotContentDriveContextMenu
 */
export interface DotContentDriveContextMenu {
    triggeredEvent: Event | null;
    /**
     * The item the menu acts on. Folders arrive from two sources — a full row from the table and a
     * search view from the sidebar tree — so this is the narrower actionable shape both satisfy.
     */
    contentlet: DotContentDriveActionableItem | null;
    showAddToBundle: boolean;
}

/**
 * Header override for a dialog that has drilled into a sub-screen.
 *
 * The shared dialog's header lives in the shell, but a dialog body can navigate within itself — the
 * Workflow Center drilling from its action list into an action's preview. Rather than the body
 * rendering a second title (which reads as a duplicated header), it publishes the replacement here
 * and the shell's one header renders it.
 */
export interface DotContentDriveDialogDrillDown {
    /** Replaces the dialog title. Already-resolved text, not an i18n key. */
    header: string;
    /** Number of items the sub-screen is about to act on; rendered as the header's sub-line. */
    itemCount: number;
}

export interface DotContentDriveDialog {
    type: keyof typeof DIALOG_TYPE;
    header: string;
    payload?:
        | DotContentDriveActionableFolder
        | DotContentDriveContentTypeSelectorPayload
        | DotContentDriveUploadSelectorPayload
        | DotContentDriveFolderPermissionsPayload;
}

/** What Edit Permissions needs: the folder, by identifier only (#37759). */
export interface DotContentDriveFolderPermissionsPayload {
    identifier: string;
}

/**
 * What a Content Drive URL asks to open when the portlet loads (#37759, FR-023): a panel, read as
 * every surface reads it (`DotPanelUrlIntent`, #38303), or one of Content Drive's folder dialogs.
 * `refused` (from `DotPanelUrlIntent`) also covers params that can't hold together across panels
 * and folder dialogs: nothing opens, the author is told, and all of them are removed (T172).
 */
export type DotContentDriveUrlIntent =
    | DotPanelUrlIntent
    | { kind: 'createFolder' }
    | { kind: 'editFolder'; identifier: string }
    | { kind: 'folderPermissions'; identifier: string };

/**
 * A workflow action currently being applied to the selection.
 *
 * Held in the store rather than in the Action Center dialog so it survives the dialog being closed:
 * the run continues, the toolbar keeps reporting it, and reopening the dialog sees a run already in
 * progress instead of offering to fire it again.
 */
export interface DotContentDriveActionExecution {
    /** Number of contentlets the run was fired over. */
    total: number;
    /**
     * Copy this run names itself with, instead of the indicator's "Applying X to Y" form.
     *
     * For a run whose words are simply different: an upload's server phase is not applying anything
     * to the folder, it is finishing files inside it, and the author has just been told they may
     * leave — so the indicator has to read as the reassurance it now is rather than as an
     * operation. Resolved with the target label and the total as arguments, in that order.
     */
    labelKey?: string;
}

/**
 * A batch this store submitted, kept until its completion signal arrives.
 *
 * Two things travel with it. The folders let the shell decide whether the listing the author is
 * looking at by then can show the result at all; the run id is what is still reporting the server
 * phase on the indicator, and nothing but the completion knows to end it.
 */
export interface DotContentDriveUploadJob {
    /** Where the batch landed, as `//hostname/path` refs. */
    affectedFolders: string[];
    /** The run reporting the server phase, if one is. */
    runId?: string;
    /**
     * Which base type the batch was submitted as.
     *
     * Needed to describe its own outcome. A resubmitted `FILEASSET` batch is refused a second copy
     * by the unique index over the lower-cased path; a `DOTASSET` one is not, because a dotAsset's
     * `asset_name` is generated per contentlet and never contends — so the identical
     * `duplicateSubmission` flag means "nothing was duplicated" for one and "everything was
     * duplicated" for the other (FR-040b).
     */
    baseType?: string;
}

/**
 * One run held in the store's registry.
 *
 * Several may be in flight at once (FR-015), so each carries its own identity and the items it is
 * acting on. `runId` is allocated by the client at submission rather than taken from a server
 * handle: the window a double-click has to fire twice is exactly the window before any handle has
 * come back, so a server-side id would leave it unguarded.
 */
export interface DotContentDriveRun extends DotContentDriveActionExecution {
    runId: string;
    /**
     * Which operation this is. Paired with {@link targets} it forms the repeat-fire guard, which is
     * scoped to *this operation over these items* rather than to the portlet as a whole (FR-016) —
     * so an upload running for minutes no longer blocks locking a row.
     */
    operation: string;
    /** The inodes the run is acting on. Drives the guard, and the per-row busy marks. */
    targets: string[];
    /**
     * Reported on the status indicator, but locks nothing.
     *
     * For work that leaves everything it touches usable while it runs, such as a folder duplicate:
     * the author is told it is under way without the Action Center being refused meanwhile.
     */
    backgrounded?: boolean;
}

/**
 * Outcome of a finished run, published for the shell to present as a toast.
 *
 * Counts come from the response, never from the number of items submitted: both endpoints answer 200
 * with per-item failures inside, so an item locked by another user would otherwise read as a success.
 */
/**
 * Which vocabulary an outcome's failures speak.
 *
 * A named constant rather than the bare strings: the producer in `withActionExecution` and the
 * consumer in the shell both test it, and two literals that must agree are two chances to typo one.
 */
export const OUTCOME_KIND = {
    UPLOAD: 'upload',
    FOLDER_DELETE: 'folderDelete',
    FOLDER_DUPLICATE: 'folderDuplicate',
    IMPORT: 'import'
} as const;

export type DotContentDriveOutcomeKind = (typeof OUTCOME_KIND)[keyof typeof OUTCOME_KIND];

export interface DotContentDriveActionExecutionResult {
    actionName: string;
    /**
     * Whether this run was a resubmission of a batch that had already succeeded.
     *
     * Changes what the same counts mean: all-failed-on-collision is "already uploaded" when it is a
     * retry, and a real problem when it is not.
     *
     * **Not sufficient on its own** — see {@link baseType}. The flag says the batch repeats an
     * earlier successful run; whether that left a second copy depends on the base type.
     */
    duplicateSubmission?: boolean;
    /**
     * The base type an upload ran as, where the outcome came from one.
     *
     * A resubmission means opposite things by base type (FR-040b): a `FILEASSET` batch is refused
     * its second copy by the unique index, a `DOTASSET` batch creates one and reports clean
     * success. Describing the outcome without this would tell half of all authors the opposite of
     * what happened to their folder.
     */
    baseType?: string;
    /**
     * Per-file results, for a run that reports them.
     *
     * Counts alone tell an author three files failed and nothing they can act on. The names and
     * reasons are the point of a partial outcome, and the reason codes are what map to product copy
     * rather than the server's diagnostic message, which is never shown.
     */
    failures?: DotBatchItemResult<
        DotBulkUploadFailureReason | DotFolderDeleteFailureReason | DotFolderBulkDuplicateReason
    >[];
    /**
     * Which vocabulary {@link failures} speaks, and therefore which describer resolves it to copy.
     *
     * The reason sets do not overlap beyond `PERMISSION_DENIED` and `UNCLASSIFIED`, so guessing
     * from the values would resolve a delete's `IN_USE` through upload's mapping and land on the
     * unclassified fallback — a reason with copy, rendered as though it had none.
     *
     * Absent means upload, which is the only producer that predates this field.
     */
    outcomeKind?: DotContentDriveOutcomeKind;
    /**
     * The folders whose contents this run changed, as `//hostname/path` references.
     *
     * Used to decide whether the listing the author is *currently* looking at can show the outcome
     * at all (FR-044): a move out of `/images/` says nothing about `/docs/`, so refetching `/docs/`
     * costs a request and — since `loadItems` empties `selectedItems` — takes their selection, for a
     * listing identical afterwards.
     *
     * Omitted means "reload regardless", which is what every synchronous caller wants: those act on
     * rows in front of the author, so the browsed folder is the changed one by construction. Only a
     * backgrounded run can settle after they have navigated away.
     */
    affectedFolders?: string[];
    successCount: number;
    skippedCount: number;
    /**
     * Spelled to match every job-backed producer rather than the view.
     *
     * `BulkRefreshContentletsProcessor` emits `failedCount`, and so does the bulk upload contract
     * (`specs/37166-bulk-file-upload/contracts/bulk-upload-api.md` §3), which says so explicitly.
     * Naming it `failCount` here meant a pushed outcome was translated on the way in, and every
     * future job-backed consumer would translate it again for nothing (FR-032).
     *
     * The one place a translation remains is the workflow bulk-fire adapter, which reads
     * `summary.failCount` — that API reports a `fails[]` list and no count at all, so a conversion
     * there is real work rather than a rename.
     */
    failedCount: number;
    /**
     * i18n key for the partial-outcome copy, when the default does not fit.
     *
     * The default names workflow-specific causes next to each number — permissions and locks for
     * failures, "not on their workflow step" for skips. Those are the right causes for a bulk fire and
     * the wrong ones for anything else, and a shortfall explained by the wrong cause sends the user off
     * to fix something that was never the problem. An action whose failures and skips mean something
     * different supplies its own copy rather than borrowing that one.
     */
    partialDetailKey?: string;
    /**
     * Whether the run was stopped before it finished (#37062).
     *
     * Said as cancelled whatever the counts, so a run stopped after every folder it reached had
     * succeeded does not read as a clean success. The bell says it the same way.
     */
    cancelled?: boolean;
    /**
     * Whether a clean success still needs saying.
     *
     * Success is silent by default: for most operations the listing visibly reflects it — the row
     * publishes, moves, unlocks or disappears — and a notification then repeats what the author can
     * already see. That repetition is the noise this feature set out to remove.
     *
     * It is not true for every operation. Add to Bundle and Push Publish change nothing in the
     * listing, so without this the author gets a dialog that closes and no other sign anything
     * happened — the "non-responding" complaint that started this. Those set it.
     *
     * A shortfall is always reported, with or without this.
     */
    confirmSuccess?: boolean;
    /**
     * Whether this outcome arrived unprompted, from a job that finished in the background.
     *
     * Every other result settles a request the user is waiting on, so closing the dialog and reloading
     * the grid is the natural next step. A backgrounded one can land at any moment — minutes later,
     * while the user is filling in a different action's form — and doing either would throw away work
     * they are in the middle of.
     */
    backgrounded?: boolean;
    /**
     * Items a CSV import created (#37896).
     *
     * An import reports created and updated separately, because "12 imported" hides whether the
     * author just added content or overwrote what was there. `successCount` stays their sum, so
     * the code that only asks "did anything work" needs no special case.
     */
    createdCount?: number;
    /** Items a CSV import updated (#37896). See {@link createdCount}. */
    updatedCount?: number;
    /**
     * The server's own message for a run that failed outright (#37896).
     *
     * An import that never got to its rows has no per-item results to describe; its single error
     * is the only thing that tells the author what to fix in the file or the form.
     */
    message?: string;
}

/**
 * Payload for the content-type selector dialog: the palette list type that
 * encodes which base type(s) to show (e.g. ALL_CONTENT_TYPES or a single base type).
 */
export interface DotContentDriveContentTypeSelectorPayload {
    listType: DotUVEPaletteListTypes;
}

export interface DotContentDrivePage {
    hasMoreContent: boolean;
    hasMoreFolders: boolean;
    folderCursor: number;
    contentCursor: number;
    offset: number;
}

/**
 * The state of the content drive.
 *
 * @export
 * @interface DotContentDriveState
 */
export interface DotContentDriveState extends DotContentDriveInit {
    items: DotContentDriveItem[];
    selectedItems: DotContentDriveItem[];
    status: DotContentDriveStatus;
    pagination: DotContentDrivePagination;
    sort: DotContentDriveSort;
    contextMenu?: DotContentDriveContextMenu;
    pages: DotContentDrivePage[];
    /**
     * Eligible searchable fields of the currently-selected single content type. Populated by the
     * field-filter menu after fetching the content type; empty when 0 or >1 content types are
     * selected. Used to render field-filter chips and to reshape the `us.*` filter values into the
     * `userSearchable` payload.
     */
    userSearchableFields: DotCMSContentTypeField[];
    /**
     * Field variables the user has added as chips, in add order. Kept separate from `filters` so
     * adding an (empty) chip doesn't mutate the search request and re-trigger a reload; a `us.*`
     * entry only lands in `filters` once the chip has a value.
     */
    userSearchableActive: string[];
    /**
     * Whether the field metadata for the active content type has been resolved (even to an empty
     * set). Distinguishes "not fetched yet" from "fetched, none eligible" so a cold URL restore can
     * hold the first search until fields load, instead of firing one that drops the `us.*` values.
     */
    userSearchableFieldsLoaded: boolean;
    /**
     * "Show In List" fields (`field.listed`) of the currently-selected single content type.
     * Populated from the same content-type fetch as {@link userSearchableFields}; empty when 0 or
     * >1 content types are selected. Consumed by the results table as extra columns.
     */
    showInListFields: DotCMSContentTypeField[];
    /**
     * Whether the Edit Content side panel is forcing the folder tree visually collapsed on a
     * narrow viewport. Purely transient UI state — never persisted, never read from or written to
     * the URL — kept separate from {@link DotContentDriveInit.isTreeExpanded} (the user's real,
     * shareable preference) so the panel's temporary collapse can never overwrite it. See
     * `isTreeVisuallyExpanded` (the computed both should render from) and `setTreeForceCollapsed`.
     */
    isTreeForceCollapsed: boolean;
    /**
     * How many times the user has switched site while Content Drive was open. The shell watches it
     * to close what is open and to write the new address without a history entry (#38089, FR-007,
     * FR-008a). A counter rather than a flag, so every switch is a change, even two in a row.
     */
    siteSwitchCount: number;
    /**
     * The folder the server last said does not exist on the site, so Content Drive showed all of the
     * site's content instead (#38089, FR-008b). The shell watches it to tell the user and to write
     * the address without a history entry. The count makes every such answer a change, even for
     * the same folder twice. `null` until it first happens.
     */
    missingFolder: { path: string; count: number } | null;
    /** Every message about the saved state, oldest first (#38092, FR-025, FR-025c). */
    savedStateNotices: DotContentDriveSavedStateNotice[];
    /** The restored values still waiting for their first check (#38092, FR-025c). */
    restoredChecks: DotContentDriveRestoredChecks;
    /** The content type the editor handed over, until it is accepted or dismissed (FR-027). */
    contentTypeOffer: string | null;
    /**
     * What the server answered for each content type Content Drive asked about, by variable
     * (#38089, FR-008c). Asked once per type: the toolbar's New button, the Export button and the
     * field filters all read this answer rather than asking again. A type not in here has not
     * answered yet.
     */
    contentTypeChecks: Record<string, DotContentTypeCheck>;
    /**
     * Whether every content type in the address just applied has been checked. The first search
     * waits for it, so it never runs with a type that does not exist (FR-008c).
     */
    contentTypesChecked: boolean;
    /** The workflow schemes of the selected content types, or of every type when none is selected. */
    workflowSchemes: DotCMSWorkflow[];
    /** Where loading {@link workflowSchemes} stands. */
    workflowSchemesStatus: ComponentStatus;
    /** The content types {@link workflowSchemes} were last asked for, joined with commas. */
    workflowSchemesKey: string | null;
    /**
     * Whether the workflow filter in the address just applied has been checked against the schemes.
     * The first search waits for it (FR-008c).
     */
    workflowChecked: boolean;
    /**
     * Every language configured in the environment, from `DotLanguagesService.get()`.
     *
     * Held here rather than fetched per consumer so the Locale filter and the default-language seed
     * share one request instead of issuing the same call twice.
     */
    languages: DotLanguage[];
    /**
     * Id of the environment's default language — the language flagged `defaultLanguage`, which is
     * NOT necessarily id 1 nor the first entry returned.
     *
     * Seeds the `languageId` filter whenever no language is selected: a cold load, a URL without a
     * language, a clear-all, or a Back/Forward restore. "No language" is not a neutral state — the
     * backend omits the language term entirely, so every language version of a contentlet comes
     * back as its own row (see `withDefaultLanguage`).
     *
     * `undefined` while the request is in flight, and if it fails or the environment declares no
     * default — see {@link defaultLanguageLoaded}.
     */
    defaultLanguageId: number | undefined;
    /**
     * Whether the languages request has settled — to a default id, to no default, or to a failure.
     * Distinguishes "not fetched yet" from "fetched, nothing to seed", which lets the first search
     * wait for the seed instead of firing once without a language (a flash of duplicated rows) and
     * again with it. Always ends up `true`, so a failure degrades to the pre-seeding behaviour
     * rather than hanging the portlet in `LOADING`.
     */
    defaultLanguageLoaded: boolean;
    /**
     * Whether the logged-in user holds the CMS Administrator role, from
     * `DotCurrentUserService.getCurrentUser()`.
     *
     * Fetched once on portlet init rather than per consumer: it never changes within a session, and
     * the Action Center needs it the instant the dialog opens.
     *
     * `false` until the request answers, which deliberately means an unresolved flag behaves exactly
     * like a non-admin. The only consumer is the Unlock warning, whose copy says a foreign lock
     * *may* require administrator permission — so an unresolved flag over-warns rather than letting
     * a non-admin fire with no heads-up at all.
     */
    currentUserIsAdmin: boolean;
    /**
     * Which listing is showing: the table (`list`) or the grid of cards (`card`).
     *
     * Decided once when the Drive opens (see `resolveViewType`) and changed by the view switcher.
     * Mirrored into the URL as `viewType`, so a copied link opens in the same view. Back and Forward
     * leave it alone: it is a preference, not a place.
     */
    viewType: DotContentDriveViewType;
    /**
     * The screen the view picked with the switcher is remembered for: the portlet the Drive opened
     * on. Worked out once when the Drive opens, so the view it opened with and the switches saved
     * later always use the same screen, even once one Drive serves several tools (#37931).
     */
    viewTypeScreen: string;
}

/**
 * The known filters of the content drive.
 *
 * @export
 * @interface DotKnownContentDriveFilters
 */
export type DotKnownContentDriveFilters = {
    baseType: string[];
    contentType: string[];
    title: string;
    languageId: string[];
    // Each entry is `schemeId` or `schemeId:stepId` (single step pinned per scheme)
    workflow: string[];
    // Content states to filter by: 'ARCHIVED' | 'UNPUBLISHED' | 'LOCKED'. Entries combine with OR,
    // like `contentType` and `languageId` — selecting more returns more. Deliberately NOT seeded by
    // `withFilterDefaults`: empty genuinely means "no status filtering", unlike `languageId` and
    // `sharedAssets` where an absent key is not a neutral state.
    status: string[];
    // `'false'` hides SYSTEM_HOST (shared) assets, `'true'` shows them. Always present: the filter is
    // seeded to `'true'` on a cold load, on "Clear all", and on a Back/Forward restore (see
    // `withFilterDefaults`), so the value is explicit in the URL rather than implied by the key's
    // absence.
    sharedAssets: string;
    // Which fields the `title` search term is matched against: 'TITLE' or 'ALL_FIELDS'.
    //
    // Note the key is NOT `title` — that one holds the search TERM. A scope whose value is 'TITLE'
    // sitting beside a filter key named `title` is a collision waiting to happen, so they are kept
    // apart deliberately.
    //
    // Present only when it differs from the default: `hasNonDefaultFilters` counts every key but
    // two, so writing this one unconditionally would offer "Clear all" on a drive with nothing
    // filtered at all.
    searchScope: string;
};

/**
 * The filters of the content drive.
 *
 * @export
 * @interface DotContentDriveFilters
 */
export type DotContentDriveFilters = Partial<DotKnownContentDriveFilters> & {
    [key: string]: string | string[];
};

/**
 * The decode function of the content drive.
 *
 * @export
 * @interface DotContentDriveDecodeFunction
 */
export type DotContentDriveDecodeFunction = (value: string) => string | string[];

/** A single workflow filter entry: one scheme, optionally pinned to a step. */
export interface WorkflowFilterEntry {
    scheme: string;
    step?: string;
}

/**
 * One level of the folder hierarchy returned by {@link getFolderHierarchyByPath}.
 * `path` is the parent path that was queried; `folders` are its direct children (first page).
 */
export type FolderTreeHierarchyLevel = {
    path: string;
    folders: DotFolder[];
    totalEntries: number;
    /**
     * The 1-based page "Load more" should request next for this level, expressed in
     * {@link FOLDER_TREE_PAGE_SIZE} units because that is what load-more pages by.
     *
     * Derived from the folders actually fetched, never from the rendered node count: a level can
     * carry one extra folder that {@link resolveHierarchyAncestor} appended out of sort order, and
     * counting that as paged-through would make load-more skip a page of real folders.
     */
    nextPage: number;
};

/** What the outcome path derives from a result before wording it. */
export interface DotContentDriveOutcomeReading {
    result: DotContentDriveActionExecutionResult;
    /** A folder delete or duplication, as opposed to an upload or a workflow action. */
    isFolderOutcome: boolean;
    /** Skipped folders a selected parent already covered, which are not a shortfall. */
    coveredCount: number;
    /** Whether the run fell short of a clean success. */
    isPartial: boolean;
}

/** Resolves a message key with arguments. Narrower than `DotMessageService` on purpose. */
export type ResolveMessage = (key: string, ...args: string[]) => string;

/**
 * The words a folder operation's report is written in: one sentence per failure reason, and one
 * for each of the two kinds of skip.
 *
 * The line builder below is shared, so bulk delete and bulk duplication (#37062) read the same way:
 * the same grouping, the same name threshold, the same count-only overflow. What differs is only
 * the copy, because an ancestor that *removed* a folder and one whose duplicate *carries* it are
 * different facts.
 */
export interface DotFolderOutcomeVocabulary {
    /** The message key explaining a failure reason, with its own unclassified fallback. */
    keyForFailure: (reason: string | undefined) => string;
    /** A folder an ancestor in the same submission already covered. Not a problem. */
    skippedByParentKey: string;
    /** A folder the run never reached, because it was cancelled first. */
    skippedCancelledKey: string;
}

/** One page of a level's folders, as the folder search answers it. */
export interface DotContentDriveFolderPage {
    folders: DotFolderTreeNodeItem[];
    totalEntries: number;
}

/** One level of a path being revealed, and where in the tree it hangs. */
export interface DotContentDriveRevealLevel {
    /** The folder this level has to hold. */
    path: string;
    /** The folder above it; undefined for the top level, which hangs from the site row. */
    parentPath: string | undefined;
    /** The path the level's folders are listed under. */
    levelPath: string;
    site: DotSite;
}

/** What a level's load answered: the page fetched, if any, and the folder to pin, if any. */
export interface DotContentDriveRevealedLevel {
    page: DotContentDriveFolderPage | undefined;
    pinned: DotFolder | undefined;
}

/**
 * The two listings Content Drive can show. The values are the ones the URL, the browser storage and
 * a custom tool's `dataViewMode` all use, so one parser serves every source.
 */
export const DOT_CONTENT_DRIVE_VIEW_TYPE = {
    LIST: 'list',
    CARD: 'card'
} as const;

export type DotContentDriveViewType =
    (typeof DOT_CONTENT_DRIVE_VIEW_TYPE)[keyof typeof DOT_CONTENT_DRIVE_VIEW_TYPE];

/**
 * The server's answer about one content type (#38089, FR-008c): it exists, with the user's
 * permissions on it; it does not exist; or the server could not say.
 */
export const DOT_CONTENT_TYPE_CHECK_STATUS = {
    FOUND: 'found',
    MISSING: 'missing',
    FAILED: 'failed'
} as const;

export type DotContentTypeCheck =
    | {
          status: typeof DOT_CONTENT_TYPE_CHECK_STATUS.FOUND;
          contentType: DotCMSContentType;
          permissions: string[];
      }
    | { status: typeof DOT_CONTENT_TYPE_CHECK_STATUS.MISSING }
    | { status: typeof DOT_CONTENT_TYPE_CHECK_STATUS.FAILED };

/**
 * What the Export button exports (#38089): the results of the filters, or the selected items.
 */
export const DOT_CONTENT_DRIVE_EXPORT_MODE = {
    FILTER: 'filter',
    SELECTION: 'selection'
} as const;

export type DotContentDriveExportMode =
    (typeof DOT_CONTENT_DRIVE_EXPORT_MODE)[keyof typeof DOT_CONTENT_DRIVE_EXPORT_MODE];

/** A base type option of the New menu, with the palette list it opens (#38089). */
export interface DotContentDriveBaseTypeMenuOption {
    labelKey: string;
    /** Material Symbols icon, rendered by the menu's item template. */
    icon: string;
    listType: DotUVEPaletteListTypes;
}

/**
 * What the New menu knows about the base types the user has content types of (#38089, FR-012):
 * not asked yet (every base type, as before), asking, or the answer.
 */
export type DotContentDriveAvailableBaseTypes =
    | { status: typeof ComponentStatus.INIT }
    | { status: typeof ComponentStatus.LOADING }
    | { status: typeof ComponentStatus.LOADED; baseTypes: string[] };

/**
 * A New menu entry the button can run on its own (#38089, FR-013a): every entry the menu builds
 * has a label, and a usable one has a command.
 */
export type DotContentDriveSingleMenuEntry = MenuItem & {
    label: string;
    command: NonNullable<MenuItem['command']>;
};

/**
 * What the toolbar knows about the one content type the filter names (#38089, FR-009): still
 * asking, or the type's name and whether the user may create content of it. `null` when the
 * filter names none or several types, or when the question failed: the button is then the New
 * button (FR-010).
 */
export type DotContentDriveCreateTypeState =
    | { status: typeof ComponentStatus.LOADING }
    | {
          status: typeof ComponentStatus.LOADED;
          variable: string;
          name: string;
          canCreate: boolean;
      }
    | null;
