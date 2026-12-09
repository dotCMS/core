import {
    ComponentStatus,
    DotCMSContentlet,
    DotCMSContentletVersion,
    DotCMSContentType,
    DotCMSWorkflow,
    DotCurrentUser,
    DotLanguage,
    DotPagination,
    WorkflowStep,
    WorkflowTask
} from '@dotcms/dotcms-models';

import { CurrentContentActionsWithScheme } from '../models/dot-edit-content-field.type';
import { EditContentFormState } from '../models/dot-edit-content-form.interface';
import {
    Activity,
    DotContentletState,
    UIState,
    DotPushPublishHistoryItem
} from '../models/dot-edit-content.model';
import { ParsedWorkflowSchemes } from '../utils/workflows.utils';

/** Progress of one request the store makes, with its error message when it fails. */
export interface RequestState {
    status: ComponentStatus;
    error: string | null;
}

/**
 * Assigning workflow schemes to a content type that has none, from the Actions tab (#38648).
 * Keyed by `contentTypeId`: the options and the denied flag belong to that type only, so another
 * content type starts clean without any reset in the init paths.
 */
export interface WorkflowAssignState {
    contentTypeId: string | null;
    /** Non-archived schemes offered for assignment, as the backend returns them. */
    options: DotCMSWorkflow[];
    /** Load status of `options`: INIT, LOADING, LOADED or ERROR. */
    optionsStatus: ComponentStatus;
    /** IDLE, or SAVING while the assign request chain runs. */
    status: ComponentStatus;
    /** True once assigning to `contentTypeId` came back 403. */
    denied: boolean;
}

/**
 * Supported query params for the edit-content route, captured when initializing as a portlet
 * to pre-fill form fields. Add new properties here as more params are needed.
 */
export interface EditContentQueryParams {
    /** Pre-fill path for the Host or Folder field. Format: "hostname/folder1/folder2/" */
    folderPath?: string;
}

export interface EditContentState {
    // Root state
    state: ComponentStatus;
    error: string | null;

    // Content state
    contentType: DotCMSContentType | null;
    contentlet: DotCMSContentlet | null;
    compareContentlet: DotCMSContentlet | null;
    schemes: ParsedWorkflowSchemes;
    /** What the content is (new, in a step, reset, translation copy); not a request status. */
    initialContentletState: DotContentletState;
    isManualTranslation: boolean;

    // Workflow state
    /** The selected scheme; `null` while none is (the author picks one among several). */
    schemeId: string | null;
    currentContentActions: CurrentContentActionsWithScheme;
    /** The content's step: the workflow status's, or the selected scheme's first step. */
    step: WorkflowStep | null;
    /** The content's workflow task (its Assignee), from the same status as `step`. */
    task: WorkflowTask | null;
    /**
     * Status of the allowed-actions re-fetch (`updateCurrentContentActions`), so the UI disables
     * the workflow actions while the list refreshes (e.g. after a lock toggle). Not a form status.
     */
    actionsStatus: ComponentStatus;
    /**
     * The contentlet a workflow action just saved (or, for delete/destroy, the one it removed).
     * Both the "saved" event the layout reports to the host and, while set, the free pass the
     * unsaved-changes guard and the close check give to the navigation that follows the action.
     */
    workflowActionSuccess: DotCMSContentlet | null;
    workflowAssign: WorkflowAssignState;
    /**
     * Whether the user can open the Workflows portlet, for the link in the "no workflow actions"
     * message. `null` until asked; asked only when that message shows.
     */
    canAccessWorkflowSchemes: boolean | null;
    /**
     * Whether the user may edit content types in general (STRUCTURES write permission), so the
     * assign controls start disabled for users who may not. `null` until asked; asked once, when a
     * content type with no scheme is shown. Not per type: a 403 on assign still means denied.
     */
    canEditContentTypes: boolean | null;

    // User state: `null` until `loadCurrentUser` answers, or when it fails
    currentUser: DotCurrentUser | null;

    // UI state
    /** UI preferences saved in sessionStorage on every change (see `withUI`). */
    uiState: UIState;
    /**
     * Index of the form tab shown now, into `tabs`. Kept outside `uiState` so it is never saved:
     * only the tab of the contentlet just closed is remembered, in `uiState.lastTab` (#38858).
     */
    activeTab: number;
    /**
     * Opens or closes the sidebar for the current item only, over the saved `uiState.isSidebarOpen`
     * (`null`: no override). Set when content locked by someone else opens a sidebar the user keeps
     * closed; kept outside `uiState` so it is never saved to sessionStorage (#38655).
     */
    sidebarOpenOverride: boolean | null;

    // Information state
    information: RequestState & { relatedContent: string };

    // Lock state
    lockStatus: ComponentStatus;
    /**
     * The backend's answer to `_canlock` for the current contentlet: `null` until it has
     * answered, so an unchecked lock is never mistaken for a denied one (see `isReadOnly`).
     */
    canLock: boolean | null;

    // Form state
    /** Values, saved baseline and edited fields of the form; the source of truth for dirty. */
    form: EditContentFormState;
    /**
     * Open loading reports per field variable; values those fields take are load-time writes. A
     * count, so a torn-down form and its rebuild can't clear each other's report; outside `form`
     * so rebuilding the form state keeps it.
     */
    loadingFields: Record<string, number>;
    /**
     * Whether the author has tried to save or publish at least once.
     *
     * Required-field errors are gated on this rather than on the control's `touched` flag, so
     * tabbing through an empty required field no longer turns it red before the author has
     * attempted anything. One-way for the item: once a save has been attempted, later errors
     * surface immediately, which is the intent — the editor has moved from "being filled in" to
     * "being corrected". Reset only when the form is built for another item (`initFormState`).
     *
     * Deliberately not a form-wide status: after one field is fixed the form can still be
     * invalid because of another, yet the fixed field must clear on its own.
     */
    hasAttemptedSubmit: boolean;

    // Locales state
    locales: DotLanguage[] | null;
    systemDefaultLocale: DotLanguage | null;
    currentLocale: DotLanguage | null;
    currentIdentifier: string | null;
    localesStatus: RequestState;
    /**
     * Inode of the content we were editing right before switching to an untranslated locale
     * (populate/manual). The new translation has no inode yet, so related-content navigation uses
     * this as the trail origin (the version we came from) instead of starting a fresh trail.
     */
    translationSourceInode: string | null;

    // Activities state
    activities: Activity[];
    activitiesStatus: RequestState;

    // Versions and push publish history: items accumulate page by page for infinite scroll
    versions: DotCMSContentletVersion[];
    versionsPagination: DotPagination | null;
    versionsStatus: RequestState;
    pushPublishHistory: DotPushPublishHistoryItem[];
    pushPublishHistoryPagination: DotPagination | null;
    pushPublishHistoryStatus: RequestState;

    // Historical version viewing state
    isViewingHistoricalVersion: boolean;
    historicalVersionInode: string | null;
    originalContentlet: DotCMSContentlet | null;
    /** Inode of the version being fetched (view/compare click), for loading feedback. */
    loadingVersionInode: string | null;

    /**
     * Field variables hidden through the BridgeAPI show()/hide() methods: `true` means hidden,
     * absent means visible. A Record rather than a Set so the state stays JSON-serializable
     * (Redux DevTools, state snapshots, hydration).
     */
    hiddenFields: Record<string, boolean>;

    queryParams: EditContentQueryParams;

    /**
     * The experiment variant the editor was opened on, from the host's identity (#38303). Every
     * workflow action fires in it; `null` means the default variant.
     */
    variantName: string | null;
}
