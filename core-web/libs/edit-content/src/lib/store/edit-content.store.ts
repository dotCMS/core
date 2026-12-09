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

import { ComponentStatus, DotCMSWorkflowAction, DotContentletDepths } from '@dotcms/dotcms-models';

import { EditContentQueryParams, EditContentState } from './edit-content.store.model';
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

import { EDIT_CONTENT_HOST } from '../services/host/edit-content-host.model';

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
    actionsStatus: { status: ComponentStatus.INIT, error: null },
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

    // Form state
    form: { values: {}, baseline: {}, editedFields: {}, itemKey: null },
    loadingFields: {},
    hasAttemptedSubmit: false,

    // Locales state
    locales: null,
    systemDefaultLocale: null,
    currentLocale: null,
    currentIdentifier: null,
    localesStatus: { status: ComponentStatus.INIT, error: null },
    translationSourceInode: null,

    // Activities state
    activities: [],
    activitiesStatus: { status: ComponentStatus.INIT, error: null },

    // Versions state
    versions: [], // All accumulated versions for infinite scroll
    versionsPagination: null,
    versionsStatus: { status: ComponentStatus.INIT, error: null },

    // Push Publish History state
    pushPublishHistory: [], // All accumulated push publish history items
    pushPublishHistoryPagination: null,
    pushPublishHistoryStatus: { status: ComponentStatus.INIT, error: null },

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
