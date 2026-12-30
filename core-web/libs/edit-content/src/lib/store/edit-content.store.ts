import {
    patchState,
    signalStore,
    signalStoreFeature,
    type,
    withHooks,
    withState,
    withMethods
} from '@ngrx/signals';

import { inject, Signal } from '@angular/core';

import {
    ComponentStatus,
    DotCMSContentlet,
    DotCMSContentletVersion,
    DotCMSContentType,
    DotCMSWorkflow,
    DotCMSWorkflowAction,
    DotContentletDepths,
    DotCurrentUser,
    DotLanguage,
    WorkflowStep,
    WorkflowTask
} from '@dotcms/dotcms-models';

import { withActivities } from './features/activities/activities.feature';
import { withContent } from './features/content/content.feature';
import { withFieldVisibility } from './features/field-visibility/field-visibility.feature';
import { withForm } from './features/form/form.feature';
import { withFormEditability } from './features/form-editability/form-editability.feature';
import { withHistory } from './features/history/history.feature';
import { withInformation } from './features/information/information.feature';
import { withLocales } from './features/locales/locales.feature';
import { withLock } from './features/lock/lock.feature';
import { withUI } from './features/ui/ui.feature';
import { withUser } from './features/user/user.feature';
import { withWorkflowSelection } from './features/workflow/workflow-selection.feature';
import { withWorkflow } from './features/workflow/workflow.feature';

import { CurrentContentActionsWithScheme } from '../models/dot-edit-content-field.type';
import { EditContentFormState } from '../models/dot-edit-content-form.interface';
import {
    Activity,
    DotContentletState,
    UIState,
    DotPushPublishHistoryItem
} from '../models/dot-edit-content.model';
import { EDIT_CONTENT_HOST } from '../services/host/edit-content-host.model';

export interface EditContentState {
    // Root state
    state: ComponentStatus;
    error: string | null;

    // Content state
    contentType: DotCMSContentType | null;
    contentlet: DotCMSContentlet | null;
    compareContentlet: DotCMSContentlet | null;
    schemes: Record<
        string,
        {
            scheme: DotCMSWorkflow;
            actions: DotCMSWorkflowAction[];
            firstStep: WorkflowStep;
        }
    >;
    initialContentletState: DotContentletState;
    isManualTranslation: boolean;

    // Workflow state
    currentSchemeId: string | null;
    currentContentActions: CurrentContentActionsWithScheme;
    currentStep: WorkflowStep | null;
    lastTask: WorkflowTask | null;
    // Status of the allowed-actions re-fetch (updateCurrentContentActions). Lets the UI
    // disable the workflow actions while the list is being refreshed (e.g. after a lock toggle).
    actionsStatus: {
        status: ComponentStatus;
        error: string | null;
    };
    workflowActionSuccess: DotCMSContentlet | null;
    /**
     * Assigning workflow schemes to a content type that has none, from the Actions tab
     * (#38648). Keyed by `contentTypeId`: the options and the denied flag belong to that type
     * only, so another content type starts clean without any reset in the init paths.
     */
    workflowAssign: {
        /** The content type the options and the denied flag belong to. */
        contentTypeId: string | null;
        /** Non-archived schemes offered for assignment, as the backend returns them. */
        options: DotCMSWorkflow[];
        /** Load status of `options`: INIT, LOADING, LOADED or ERROR. */
        optionsStatus: ComponentStatus;
        /** IDLE, or SAVING while the assign request chain runs. */
        status: ComponentStatus;
        /** True once assigning to `contentTypeId` came back 403. */
        denied: boolean;
    };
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

    // User state
    /** The logged-in user; `null` until `loadCurrentUser` answers, or when it fails. */
    currentUser: DotCurrentUser | null;
    /**
     * Whether the user can open the Rules portlet. `null` until asked; asked once, when a content
     * type that offers rules through its overrides is shown.
     */
    canAccessRules: boolean | null;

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
    information: {
        status: ComponentStatus;
        error: string | null;
        relatedContent: string;
    };

    // Lock state
    lockStatus: ComponentStatus;
    /**
     * The backend's answer to `_canlock` for the current contentlet: `null` until it has
     * answered, so an unchecked lock is never mistaken for a denied one (see `isReadOnly`).
     */
    canLock: boolean | null;
    /**
     * Whether the user may publish the current contentlet, from the same `_canlock` answer.
     * `null` until it has answered, or when the backend does not say.
     */
    canPublish: boolean | null;
    /**
     * Whether the user may publish new content of the current type. `null` until known; asked
     * only for a type with its own actions (see `getContentTypeOverrides`).
     */
    canPublishNew: boolean | null;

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
    localesStatus: {
        status: ComponentStatus;
        error: string | null;
    };
    /**
     * Inode of the content we were editing right before switching to an
     * untranslated locale (populate/manual). The new translation has no inode yet,
     * so related-content navigation uses this as the trail origin (the version we
     * came from) instead of starting a fresh trail.
     */
    translationSourceInode: string | null;

    // Activities state
    activities: Activity[];
    activitiesStatus: {
        status: ComponentStatus;
        error: string | null;
    };

    // Versions state
    versions: DotCMSContentletVersion[]; // All accumulated versions for infinite scroll
    versionsPagination: {
        currentPage: number;
        perPage: number;
        totalEntries: number;
    } | null;
    versionsStatus: {
        status: ComponentStatus;
        error: string | null;
    };

    // Push Publish History state
    pushPublishHistory: DotPushPublishHistoryItem[]; // All accumulated push publish history items
    pushPublishHistoryPagination: {
        currentPage: number;
        perPage: number;
        totalEntries: number;
    } | null;
    pushPublishHistoryStatus: {
        status: ComponentStatus;
        error: string | null;
    };

    // Historical version viewing state
    isViewingHistoricalVersion: boolean;
    historicalVersionInode: string | null;
    originalContentlet: DotCMSContentlet | null;
    /** Inode of the version currently being fetched (view/compare click), for loading feedback */
    loadingVersionInode: string | null;

    /**
     * Map of field variable names currently hidden via the BridgeAPI show()/hide() methods.
     * A key present with `true` means the field is hidden; absent keys are visible.
     * Uses Record<string, boolean> instead of Set for JSON serializability
     * (Redux DevTools, state snapshots, hydration).
     */
    hiddenFields: Record<string, boolean>;

    /**
     * Query params captured from the URL when initializing as a portlet.
     * Used to pre-fill form fields (e.g., folderPath for Host or Folder).
     */
    queryParams: EditContentQueryParams;

    /**
     * The experiment variant the editor was opened on, from the host's identity (#38303). Every
     * workflow action fires in it; `null` means the default variant.
     */
    variantName: string | null;
}

/**
 * Supported query params for the edit-content route.
 * Add new properties here as more params are needed.
 */
export interface EditContentQueryParams {
    /** Pre-fill path for the Host or Folder field. Format: "hostname/folder1/folder2/" */
    folderPath?: string;
}

export const initialRootState: EditContentState = {
    // Root state
    state: ComponentStatus.INIT,
    error: null,

    // Content state
    contentType: null,
    contentlet: null,
    compareContentlet: null,
    schemes: {},
    initialContentletState: 'new',
    isManualTranslation: false,

    // Workflow state
    currentSchemeId: null,
    currentContentActions: {},
    currentStep: null,
    lastTask: null,
    actionsStatus: {
        status: ComponentStatus.INIT,
        error: null
    },
    workflowActionSuccess: null,
    workflowAssign: {
        contentTypeId: null,
        options: [],
        optionsStatus: ComponentStatus.INIT,
        status: ComponentStatus.IDLE,
        denied: false
    },
    canAccessWorkflowSchemes: null,
    canEditContentTypes: null,

    // User state
    currentUser: null,
    canAccessRules: null,

    // UI state
    uiState: {
        view: 'form',
        lastTab: null,
        isSidebarOpen: true,
        activeSidebarTab: 0,
        isBetaMessageVisible: true,
        localeSelectorTab: 'all'
    },
    activeTab: 0,
    sidebarOpenOverride: null,

    // Information state
    information: {
        status: ComponentStatus.INIT,
        error: null,
        relatedContent: '0'
    },

    // Lock state
    lockStatus: ComponentStatus.IDLE,
    canLock: null,
    canPublish: null,
    canPublishNew: null,

    // Form state
    form: { values: {}, baseline: {}, editedFields: {}, itemKey: null },
    loadingFields: {},
    hasAttemptedSubmit: false,

    // Locales state
    locales: null,
    systemDefaultLocale: null,
    currentLocale: null,
    currentIdentifier: null,
    localesStatus: {
        status: ComponentStatus.INIT,
        error: null
    },
    translationSourceInode: null,

    // Activities state
    activities: [],
    activitiesStatus: {
        status: ComponentStatus.INIT,
        error: null
    },

    // Versions state
    versions: [], // All accumulated versions for infinite scroll
    versionsPagination: null,
    versionsStatus: {
        status: ComponentStatus.INIT,
        error: null
    },

    // Push Publish History state
    pushPublishHistory: [], // All accumulated push publish history items
    pushPublishHistoryPagination: null,
    pushPublishHistoryStatus: {
        status: ComponentStatus.INIT,
        error: null
    },

    // Historical version viewing state
    isViewingHistoricalVersion: false,
    historicalVersionInode: null,
    originalContentlet: null,
    loadingVersionInode: null,

    // Field visibility state (controlled by BridgeAPI)
    hiddenFields: {},

    // Query params from URL
    queryParams: {},

    // Experiment variant from the host identity
    variantName: null
};

/**
 * The DotEditContentStore is a state management store used in the DotCMS content editing application.
 * It provides state, computed properties, methods, and hooks for managing the application state
 * related to content editing and workflow actions.
 */
export const DotEditContentStore = signalStore(
    withState<EditContentState>(initialRootState),
    withUser(),
    withUI(),
    withContent(),
    withWorkflow(),
    withInformation(),
    // Grouped because signalStore() has a typed limit on the number of features. The workflow
    // selection reads the read-only and lock-permission computeds, so it comes after withLock.
    signalStoreFeature(
        {
            state: type<EditContentState>(),
            props: type<{
                isLoaded: Signal<boolean>;
                getResetWorkflowAction: Signal<DotCMSWorkflowAction | undefined>;
                getActions: Signal<DotCMSWorkflowAction[]>;
            }>(),
            methods: type<{ openSidebarTemporarily(): void }>()
        },
        withLock(),
        // The form's single permission model; reads isReadOnly / isPermissionsSettled.
        withFormEditability(),
        withWorkflowSelection()
    ),
    withForm(),
    withFieldVisibility(),
    withLocales(),
    withActivities(),
    withHistory(),
    withHooks({
        onInit(store) {
            // Always load the current user
            store.loadCurrentUser();
        }
    }),
    // Add methods after all features to have access to all store methods
    // Now that withUI comes before withContent, this method can access both UI and content methods
    withMethods((store, host = inject(EDIT_CONTENT_HOST)) => ({
        /**
         * Initializes the editor from the identity resolved by the host — the
         * route params in full-screen, the dialog config in overlay mode. This is
         * the single, presentation-agnostic entry point (there is no separate
         * route-vs-dialog path). Called once by the layout after the store exists. The experiment
         * variant, when the host names one, is kept so every save fires in it.
         */
        initialize(): void {
            const { inode, contentTypeId, folderPath, variantName } = host.resolveIdentity();

            // Store query params first (synchronous) so they are available when the
            // async content initialization completes and the form reads them.
            const supportedQueryParams: EditContentQueryParams = {};
            if (folderPath) {
                supportedQueryParams.folderPath = folderPath;
            }

            patchState(store, {
                queryParams: supportedQueryParams,
                variantName: variantName ?? null
            });

            if (inode) {
                store.initializeExistingContent({ inode, depth: DotContentletDepths.TWO });
            } else if (contentTypeId) {
                store.initializeNewContent(contentTypeId);
            }
        }
    }))
);
