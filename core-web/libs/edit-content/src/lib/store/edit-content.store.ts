import {
    patchState,
    signalStore,
    signalStoreFeature,
    type,
    withHooks,
    withState,
    withMethods
} from '@ngrx/signals';

import { effect, inject, Signal, untracked } from '@angular/core';

import { ComponentStatus, DotContentletDepths } from '@dotcms/dotcms-models';

import { EditContentState } from './edit-content.store.model';
import { withActivities } from './features/activities/activities.feature';
import { withContent } from './features/content/content.feature';
import { withFieldVisibility } from './features/field-visibility/field-visibility.feature';
import { withForm } from './features/form/form.feature';
import { withHistory } from './features/history/history.feature';
import { withInformation } from './features/information/information.feature';
import { withLocales } from './features/locales/locales.feature';
import { withLock } from './features/lock/lock.feature';
import { withUI } from './features/ui/ui.feature';
import { withWorkflowSelection } from './features/workflow/workflow-selection.feature';
import { withWorkflow } from './features/workflow/workflow.feature';

import { EDIT_CONTENT_HOST } from '../services/host/edit-content-host.model';

export const initialRootState: EditContentState = {
    // Root state
    contentStatus: ComponentStatus.INIT,

    // Content state
    contentType: null,
    contentlet: null,
    compareContentlet: null,
    editMode: 'create',

    // Workflow state
    schemesById: {},
    schemeId: null,
    actionsByScheme: {},
    workflowStep: null,
    workflowTask: null,
    hasWorkflowStep: false,
    actionsStatus: ComponentStatus.INIT,
    savedContentlet: null,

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
    translationMode: null,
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

    // Host or Folder pre-fill path from the host identity
    folderPath: null,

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
    withUI(),
    withContent(),
    withWorkflow(),
    withInformation(),
    // Grouped because signalStore() has a typed limit on the number of features. The workflow
    // selection reads the read-only and lock-permission computeds, so it comes after withLock.
    signalStoreFeature(
        {
            state: type<EditContentState>(),
            props: type<{ isLoadingOrSaving: Signal<boolean> }>()
        },
        withLock(),
        withWorkflowSelection()
    ),
    withForm(),
    withFieldVisibility(),
    withLocales(),
    withActivities(),
    withHistory(),
    // Add methods after all features to have access to all store methods
    // Now that withUI comes before withContent, this method can access both UI and content methods
    withMethods((store, host = inject(EDIT_CONTENT_HOST)) => ({
        /**
         * Initializes the editor from the identity resolved by the host — the
         * route params in full-screen, the dialog config in overlay mode. This is
         * the single, presentation-agnostic entry point (there is no separate
         * route-vs-dialog path). Called once by the layout after the store exists. The experiment
         * variant, when the host names one, is kept so every save fires in it, and the folder path,
         * when given, is kept as `folderPath` to pre-fill the Host or Folder field.
         */
        initialize(): void {
            const { inode, contentTypeId, folderPath, variantName } = host.resolveIdentity();

            // Store the folder path first (synchronous) so it is available when the
            // async content initialization completes and the form reads it.
            patchState(store, {
                folderPath: folderPath || null,
                variantName: variantName ?? null
            });

            if (inode) {
                store.initializeExistingContent({ inode, depth: DotContentletDepths.TWO });
            } else if (contentTypeId) {
                store.initializeNewContent(contentTypeId);
            }
        }
    })),
    // Hooks that join several features go last, where every feature is in the store.
    withHooks({
        onInit(store) {
            /**
             * Content locked by someone else explains the lock in the sidebar (above the lock
             * button), so a sidebar the user keeps closed opens for that item, once the
             * release permission is known. Temporary and once per item: the saved preference
             * is untouched, and a sidebar the user then closes stays closed (#38655).
             */
            effect(() => {
                if (store.isLoaded() && store.canLock() !== null && store.isLockedByAnotherUser()) {
                    untracked(() => store.openSidebarTemporarily());
                }
            });
        }
    })
);
