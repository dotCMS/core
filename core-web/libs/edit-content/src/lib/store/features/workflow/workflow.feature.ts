import { tapResponse } from '@ngrx/operators';
import {
    patchState,
    signalStoreFeature,
    type,
    withComputed,
    withHooks,
    withMethods
} from '@ngrx/signals';
import { rxMethod } from '@ngrx/signals/rxjs-interop';
import { forkJoin, of, pipe } from 'rxjs';

import { HttpErrorResponse } from '@angular/common/http';
import { computed, effect, inject, untracked } from '@angular/core';

import { MessageService, SelectItem } from 'primeng/api';

import { switchMap, tap } from 'rxjs/operators';

import {
    DotFireActionOptions,
    DotHttpErrorManagerService,
    DotMessageService,
    DotRenderMode,
    DotWorkflowActionsFireService,
    DotWorkflowsActionsService,
    DotWorkflowService
} from '@dotcms/data-access';
import {
    ComponentStatus,
    DotCMSWorkflow,
    DotCMSWorkflowAction,
    DotContentletDepths
} from '@dotcms/dotcms-models';

import { DotEditContentService } from '../../../services/dot-edit-content.service';
import { EDIT_CONTENT_HOST } from '../../../services/host/edit-content-host.model';
import { contentHeading } from '../../../utils/content-heading.util';
import { getContentTypeOverrides } from '../../../utils/content-type-overrides.util';
import { saveStoreUIState, transformFormDataFn } from '../../../utils/functions.util';
import {
    getContentletStateFromStatus,
    parseCurrentActions,
    rememberWorkflowScheme
} from '../../../utils/workflows.utils';
import { EditContentState } from '../../edit-content.store';
import { rememberTab } from '../ui/remembered-tab';

/**
 * Status of a request that never got an answer: blocked, offline, aborted or timed out. It says
 * nothing about whether the server applied the action: the connection may have dropped after the
 * server committed it.
 */
const NO_RESPONSE_STATUS = 0;

/** The services that tell the author how a workflow action went. */
interface WorkflowMessageServices {
    messageService: MessageService;
    dotHttpErrorManagerService: DotHttpErrorManagerService;
    dotMessageService: DotMessageService;
}

/**
 * Tells the author a workflow action failed. Drops the "processing" spinner toast and hands the
 * error to {@link DotHttpErrorManagerService}, which shows the server's answer. A request with no
 * answer gets nothing from the manager, so this says the outcome is unknown and asks the author
 * to reload or check the content before trying again (#38858 QA-4.2). It can't say the changes
 * were not applied: the server may have applied the action before the connection dropped, and a
 * retry would then apply it twice (a second copy, for example).
 *
 * @param error The failed request.
 * @param services The services that show the messages.
 */
function showFailedAction(
    error: HttpErrorResponse,
    { messageService, dotHttpErrorManagerService, dotMessageService }: WorkflowMessageServices
): void {
    messageService.clear();
    dotHttpErrorManagerService.handle(error);

    if (error.status === NO_RESPONSE_STATUS) {
        messageService.add({
            severity: 'error',
            // Stays until dismissed or the next action, like the error dialog for a server answer.
            sticky: true,
            summary: dotMessageService.get('edit.content.error.workflow.unreachable.title'),
            detail: dotMessageService.get('edit.content.error.workflow.unreachable.message')
        });
    }
}

/**
 * Tells the author the workflow action was applied but the editor couldn't load the result (the
 * refetch after it failed), so they should reload to see it. Not a failure of the action: the
 * action call answered, so the server applied it, and reporting a failure would invite a retry.
 * The error isn't handed to {@link DotHttpErrorManagerService}, whose dialog would read as one.
 *
 * @param services The services that show the message.
 */
function showRefreshFailure({
    messageService,
    dotMessageService
}: Pick<WorkflowMessageServices, 'messageService' | 'dotMessageService'>): void {
    messageService.clear();
    messageService.add({
        severity: 'warn',
        // Stays until dismissed or the next action: the author has to act on it.
        sticky: true,
        summary: dotMessageService.get('edit.content.error.workflow.refresh.title'),
        detail: dotMessageService.get('edit.content.error.workflow.refresh.message')
    });
}

/**
 * Signal store feature that manages the workflow component state in the edit content sidebar
 * Handles loading states, error handling, and workflow status for the current contentlet
 *
 * @returns
 */
export function withWorkflow() {
    return signalStoreFeature(
        { state: type<EditContentState>() },
        withComputed((store, dotMessageService = inject(DotMessageService)) => ({
            /**
             * The actions the current content can take: the ones of the current workflow scheme, or
             * the editor's own for a content type outside workflows, such as sites (#39145).
             *
             * The backend does not filter the editor's own actions, so they are offered here as
             * the legacy editor does: not on archived content or a historical version, and on
             * saved content only to a user who may lock and publish it. A backend that does not
             * say whether the user may publish leaves it to the save. On new content the user must
             * be able to publish the content type.
             *
             * @returns {DotCMSWorkflowAction[]} The actions, empty when there are none.
             */
            getActions: computed<DotCMSWorkflowAction[]>(() => {
                const staticActions = getContentTypeOverrides(store.contentType())?.actions;

                if (!staticActions) {
                    const currentSchemeId = store.currentSchemeId();

                    return currentSchemeId
                        ? (store.currentContentActions()[currentSchemeId] ?? [])
                        : [];
                }

                const contentlet = store.contentlet();
                const isSaved = !!contentlet?.inode;
                const isAllowed = isSaved
                    ? store.canLock() === true && store.canPublish() !== false
                    : store.canPublishNew() === true;

                if (contentlet?.archived || store.isViewingHistoricalVersion() || !isAllowed) {
                    return [];
                }

                return staticActions.map(
                    ({ id, nameKey }) =>
                        ({
                            id,
                            name: dotMessageService.get(nameKey),
                            actionInputs: []
                        }) as unknown as DotCMSWorkflowAction
                );
            })
        })),
        withComputed((store) => ({
            /**
             * Computed property that determines if the allowed workflow actions are being
             * re-fetched (e.g. after a lock/unlock toggle), so the UI can disable them while
             * the stale list is refreshed.
             *
             * @returns {boolean} True while updateCurrentContentActions is in flight
             */
            isLoadingActions: computed(
                () => store.actionsStatus().status === ComponentStatus.LOADING
            ),

            /**
             * Gets the workflow scheme for the currently selected scheme ID
             *
             * @returns {DotCMSWorkflow | undefined} The workflow scheme if found, undefined otherwise
             */
            getScheme: computed<DotCMSWorkflow | undefined>(() => {
                const currentSchemeId = store.currentSchemeId();

                return currentSchemeId ? store.schemes()[currentSchemeId]?.scheme : undefined;
            }),

            /**
             * Computed property that determines if workflow action buttons should be shown.
             */
            showWorkflowActions: computed(() => store.getActions().length > 0),

            /**
             * Computed property that determines if the reset action should be shown.
             *
             * @returns {boolean} True if the reset action should be shown, false otherwise.
             */
            resetActionState: computed(() => !store.currentStep()),

            /**
             * Gets the first workflow action that has reset capability and is shown on EDITING.
             *
             * @returns {DotCMSWorkflowAction | undefined} First workflow action with reset capability shown on EDITING
             */
            getResetWorkflowAction: computed(() => {
                const currentActions = store.currentContentActions()[store.currentSchemeId()] || [];

                return (
                    currentActions.find(
                        (action) =>
                            action.hasResetActionlet &&
                            action.showOn?.includes(DotRenderMode.EDITING)
                    ) || undefined
                );
            }),

            /**
             * Computed property that transforms the workflow schemes into dropdown options,
             * sorted by name like the assign multiselect (#38648).
             * @returns Array of options with value (scheme id) and label (scheme name)
             */
            workflowSelectOptions: computed<SelectItem[]>(() =>
                Object.entries(store.schemes())
                    .map(([id, data]) => ({ value: id, label: data.scheme.name }))
                    .sort((a, b) => a.label.localeCompare(b.label))
            ),

            /**
             * Computed property that retrieves the current step of the workflow.
             * For new content, returns the first step of the selected scheme.
             * For existing content, returns the current step from the workflow status.
             *
             * @returns {WorkflowStep} The current workflow step
             */
            getCurrentStep: computed(() => {
                const contentlet = store.contentlet();

                if (!contentlet?.inode) {
                    // New content - get first step of selected scheme
                    const schemes = store.schemes();
                    const currentSchemeId = store.currentSchemeId();

                    return schemes[currentSchemeId]?.firstStep;
                }

                // Existing content - get current step from workflow status
                return store.currentStep();
            })
        })),
        withMethods(
            (
                store,
                dotEditContentService = inject(DotEditContentService),
                workflowActionService = inject(DotWorkflowsActionsService),
                workflowActionsFireService = inject(DotWorkflowActionsFireService),
                dotHttpErrorManagerService = inject(DotHttpErrorManagerService),
                messageService = inject(MessageService),
                dotMessageService = inject(DotMessageService),
                dotWorkflowService = inject(DotWorkflowService),
                host = inject(EDIT_CONTENT_HOST)
            ) => ({
                /**
                 * Sets the selected workflow scheme ID and updates related state in the store.
                 * For new content, it sets the current scheme ID, parses and sets the workflow actions,
                 * and sets the first step of the selected scheme.
                 * For existing content, it only updates the current scheme ID and first step.
                 * The pick is remembered for the content type in this browser, so the editor
                 * pre-selects it next time (#38648).
                 *
                 * @param {string} currentSchemeId - The ID of the workflow scheme to be selected
                 */
                setSelectedWorkflow: (currentSchemeId: string) => {
                    const contentTypeId = store.contentType()?.id;

                    if (contentTypeId) {
                        rememberWorkflowScheme(contentTypeId, currentSchemeId);
                    }

                    const schemes = store.schemes();
                    const currentScheme = schemes[currentSchemeId];
                    const actions = currentScheme.actions;
                    const isNew = !store.contentlet()?.inode;

                    if (isNew) {
                        patchState(store, {
                            currentSchemeId,
                            currentContentActions: parseCurrentActions(actions),
                            currentStep: currentScheme.firstStep
                        });
                    } else {
                        // Existing content
                        patchState(store, {
                            currentSchemeId,
                            currentStep: currentScheme.firstStep
                        });
                    }
                },

                /**
                 * Fires a workflow action and updates the component state accordingly.
                 *
                 * This method triggers a sequence of events to fire a workflow action
                 * and handles the response or error. If the action is successful,
                 * it updates the store with the new contentlet and actions and asks the
                 * host to navigate to the saved content (the host decides how: router
                 * navigation full-screen, in-place/no-op in a dialog). Before that, the tab
                 * shown is remembered under the saved contentlet's identifier, so new content
                 * saved from a later tab reopens on it (#38858).
                 * In case of an error, it sets the state back to LOADED with an error message
                 * (which makes the form editable again) and clears the "processing" toast.
                 * Every action fires in the experiment variant the editor was opened on, when
                 * there is one (#38303). The editor's own actions (see `getActions`) fire as system
                 * actions, which save or publish with no workflow (#39145).
                 *
                 * @param options The options required to fire the workflow action.
                 */
                fireWorkflowAction: rxMethod<
                    DotFireActionOptions<{ [key: string]: string | object | string[] }>
                >(
                    pipe(
                        tap(() => {
                            patchState(store, { state: ComponentStatus.SAVING });
                            messageService.clear();
                            messageService.add({
                                severity: 'info',
                                icon: 'pi pi-spin pi-spinner',
                                summary: dotMessageService.get(
                                    'edit.content.processing.workflow.message.title'
                                ),
                                detail: dotMessageService.get(
                                    'edit.content.processing.workflow.message'
                                )
                            });
                        }),
                        switchMap((actionOptions) => {
                            const currentContentlet = store.contentlet();
                            const variantName = store.variantName();
                            // No key at all for the default variant, so nothing is sent for it.
                            const options = variantName
                                ? { ...actionOptions, variantName }
                                : actionOptions;

                            // Delete/Destroy remove the content, so the post-action refetch
                            // below would 404. Leave the editor instead of reloading it.
                            const firedAction = Object.values(store.currentContentActions())
                                .flat()
                                .find((action) => action.id === options.actionId);
                            const deletesContent =
                                !!firedAction?.hasDeleteActionlet ||
                                !!firedAction?.hasDestroyActionlet;

                            if (deletesContent && currentContentlet) {
                                return workflowActionsFireService.fireTo(options).pipe(
                                    tapResponse({
                                        next: () => {
                                            // Set before leaving so the unsaved-changes guard
                                            // lets the navigation through.
                                            patchState(store, {
                                                state: ComponentStatus.LOADED,
                                                error: null,
                                                workflowActionSuccess: currentContentlet
                                            });

                                            messageService.clear();
                                            messageService.add({
                                                severity: 'success',
                                                summary: dotMessageService.get(
                                                    'edit.content.success.workflow.title'
                                                ),
                                                detail: dotMessageService.get(
                                                    'edit.content.success.workflow.message'
                                                )
                                            });

                                            host.leaveDeletedContent(currentContentlet.contentType);
                                        },
                                        error: (error: HttpErrorResponse) => {
                                            // LOADED makes the form editable again
                                            // (isFormEditable); the content is unchanged, so
                                            // the author's edits stay in the form.
                                            patchState(store, {
                                                state: ComponentStatus.LOADED,
                                                error: 'Error firing workflow action'
                                            });
                                            showFailedAction(error, {
                                                messageService,
                                                dotHttpErrorManagerService,
                                                dotMessageService
                                            });
                                        }
                                    })
                                );
                            }

                            // Set once the action call has answered, before the refetch: an
                            // error after that point is the refetch's, not the action's.
                            let actionApplied = false;

                            const isStaticAction = getContentTypeOverrides(
                                store.contentType()
                            )?.actions.some(({ id }) => id === options.actionId);
                            const fired$ = isStaticAction
                                ? workflowActionsFireService.fireSystemAction(options)
                                : workflowActionsFireService.fireTo(options);

                            return fired$.pipe(
                                switchMap((updatedContentlet) => {
                                    actionApplied = true;

                                    // Use current contentlet if response is empty (reset action)
                                    // otherwise use the updated contentlet from response
                                    const contentlet =
                                        Object.keys(updatedContentlet).length === 0
                                            ? currentContentlet
                                            : updatedContentlet;

                                    const inode = contentlet.inode;

                                    // A reset action will return an empty object
                                    const isReset = Object.keys(updatedContentlet).length === 0;

                                    return forkJoin({
                                        currentContentActions: workflowActionService.getByInode(
                                            inode,
                                            DotRenderMode.EDITING
                                        ),
                                        contentlet: dotEditContentService.getContentById({
                                            id: inode,
                                            depth: DotContentletDepths.TWO
                                        }),
                                        isReset: of(isReset),
                                        // Workflow status for this inode
                                        workflowStatus: dotWorkflowService.getWorkflowStatus(inode)
                                    });
                                }),
                                tapResponse({
                                    next: ({
                                        contentlet,
                                        currentContentActions,
                                        isReset,
                                        workflowStatus
                                    }) => {
                                        const parsedCurrentActions =
                                            parseCurrentActions(currentContentActions);

                                        const { step } = workflowStatus;

                                        // Patch state BEFORE navigating so `workflowActionSuccess`
                                        // is set when the route guard runs canDeactivate. The
                                        // guard treats a post-save navigation as a free pass —
                                        // the user's changes have already been committed.
                                        if (isReset) {
                                            patchState(store, {
                                                contentlet,
                                                currentContentActions: parsedCurrentActions,
                                                currentSchemeId:
                                                    Object.keys(store.schemes()).length > 1
                                                        ? null
                                                        : store.currentSchemeId(),
                                                initialContentletState: 'reset',
                                                state: ComponentStatus.LOADED,
                                                currentStep: null,
                                                error: null,
                                                workflowActionSuccess: contentlet
                                            });
                                        } else {
                                            patchState(store, {
                                                contentlet,
                                                currentContentActions: parsedCurrentActions,
                                                currentSchemeId: store.currentSchemeId(),
                                                // The saved content, as loading it would read it: a
                                                // host that does not reload (the dialog) must not
                                                // keep treating it as new, a copy or reset (#38648).
                                                initialContentletState:
                                                    getContentletStateFromStatus(workflowStatus),
                                                state: ComponentStatus.LOADED,
                                                currentStep: step,
                                                error: null,
                                                workflowActionSuccess: contentlet
                                            });
                                        }

                                        // Remember the tab shown under the saved contentlet, as
                                        // closing it would. The full-screen host's first save of
                                        // new content navigates to a new store, which reads the
                                        // remembered tab from sessionStorage when it starts, so
                                        // it is saved now rather than by the UI feature's effect,
                                        // which runs later (#38858).
                                        const lastTab = rememberTab(
                                            transformFormDataFn(store.contentType()),
                                            contentlet.identifier,
                                            store.activeTab()
                                        );

                                        if (lastTab) {
                                            const uiState = { ...store.uiState(), lastTab };
                                            patchState(store, { uiState });
                                            saveStoreUIState(uiState);
                                        }

                                        // Navigate to the saved content. The host decides how:
                                        // the full-screen host reconciles the related-content
                                        // trail and navigates when the inode changed; the dialog
                                        // host does not navigate — it repoints its in-memory
                                        // trail's last crumb to the new inode (and registers the
                                        // new title).
                                        host.goToSavedContent(
                                            {
                                                inode: contentlet.inode,
                                                title: contentHeading(
                                                    contentlet,
                                                    store.contentType()?.name ?? ''
                                                )
                                            },
                                            currentContentlet?.inode
                                        );

                                        messageService.clear();
                                        messageService.add({
                                            severity: 'success',
                                            summary: dotMessageService.get(
                                                'edit.content.success.workflow.title'
                                            ),
                                            detail: dotMessageService.get(
                                                'edit.content.success.workflow.message'
                                            )
                                        });
                                    },
                                    error: (error: HttpErrorResponse) => {
                                        // LOADED makes the form editable again (isFormEditable)
                                        // and the author's edits stay in the form either way.
                                        if (!actionApplied) {
                                            // The content is unchanged.
                                            patchState(store, {
                                                state: ComponentStatus.LOADED,
                                                error: 'Error firing workflow action'
                                            });
                                            showFailedAction(error, {
                                                messageService,
                                                dotHttpErrorManagerService,
                                                dotMessageService
                                            });

                                            return;
                                        }

                                        // The action was applied but the refetch failed, so the
                                        // form still shows the version before it. Nothing marks
                                        // it saved: the author is told to reload, which shows
                                        // the saved version.
                                        patchState(store, {
                                            state: ComponentStatus.LOADED,
                                            error: 'Error reloading the content after a workflow action'
                                        });
                                        showRefreshFailure({ messageService, dotMessageService });
                                    }
                                })
                            );
                        })
                    )
                ),

                /**
                 * Updates the current content actions by fetching the latest allowed actions for the content
                 * This is used to refresh the available workflow actions for the current contentlet
                 */
                updateCurrentContentActions: rxMethod<void>(
                    pipe(
                        switchMap(() => {
                            const contentlet = store.contentlet();
                            if (!contentlet?.inode) {
                                return [];
                            }

                            patchState(store, {
                                actionsStatus: {
                                    status: ComponentStatus.LOADING,
                                    error: null
                                }
                            });

                            return workflowActionService
                                .getByInode(contentlet.inode, DotRenderMode.EDITING)
                                .pipe(
                                    tapResponse({
                                        next: (actions) => {
                                            const parsedCurrentActions =
                                                parseCurrentActions(actions);

                                            patchState(store, {
                                                currentContentActions: parsedCurrentActions,
                                                actionsStatus: {
                                                    status: ComponentStatus.LOADED,
                                                    error: null
                                                }
                                            });
                                        },
                                        error: (error: HttpErrorResponse) => {
                                            dotHttpErrorManagerService.handle(error);
                                            patchState(store, {
                                                actionsStatus: {
                                                    status: ComponentStatus.ERROR,
                                                    error: error.message
                                                }
                                            });
                                        }
                                    })
                                );
                        })
                    )
                ),

                /**
                 * Clears the workflow action success signal.
                 * Used to reset the signal after it has been processed to prevent duplicate emissions.
                 */
                clearWorkflowActionSuccess: () => {
                    patchState(store, {
                        workflowActionSuccess: null
                    });
                }
            })
        ),
        withHooks({
            onInit(store) {
                /**
                 * Effect that updates the allowed workflow actions whenever the content changes
                 * This ensures that the available actions are always in sync with the current state of the contentlet
                 */
                effect(() => {
                    const contentlet = store.contentlet();

                    // Use untracked to prevent circular dependencies in the effect
                    untracked(() => {
                        // Only update actions if we have a contentlet with an inode
                        if (contentlet?.inode) {
                            store.updateCurrentContentActions();
                        }
                    });
                });
            }
        })
    );
}
