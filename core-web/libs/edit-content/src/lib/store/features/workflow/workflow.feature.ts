import { tapResponse } from '@ngrx/operators';
import { patchState, signalStoreFeature, type, withHooks, withMethods } from '@ngrx/signals';
import { rxMethod } from '@ngrx/signals/rxjs-interop';
import { forkJoin, pipe } from 'rxjs';

import { HttpErrorResponse } from '@angular/common/http';
import { effect, inject, Signal, untracked } from '@angular/core';

import { MessageService } from 'primeng/api';

import { switchMap, tap } from 'rxjs/operators';

import {
    DOT_STORAGE,
    DotFireActionOptions,
    DotHttpErrorManagerService,
    DotMessageService,
    DotRenderMode,
    DotWorkflowActionsFireService,
    DotWorkflowsActionsService,
    DotWorkflowService,
    dotStorage
} from '@dotcms/data-access';
import { ComponentStatus, DotContentletDepths } from '@dotcms/dotcms-models';

import { Tab } from '../../../models/dot-edit-content-form.interface';
import { DotEditContentService } from '../../../services/dot-edit-content.service';
import { EDIT_CONTENT_HOST } from '../../../services/host/edit-content-host.model';
import { parseActionsByScheme, rememberWorkflowScheme } from '../../../utils/workflows.utils';
import { EditContentState } from '../../edit-content.store.model';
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
 * Signal store feature with the workflow methods of the edit content sidebar: picking a scheme,
 * firing an action and refreshing the allowed actions. What the sidebar derives from the workflow
 * state lives in `withWorkflowSelection`.
 *
 * @returns The feature.
 */
export function withWorkflow() {
    return signalStoreFeature(
        {
            state: type<EditContentState>(),
            // From withUI: the content type's tabs, to remember the one a save leaves shown.
            props: type<{ tabs: Signal<Tab[]> }>()
        },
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
            ) => {
                /** Tells the author the workflow action was applied. */
                const showActionApplied = () => {
                    messageService.clear();
                    messageService.add({
                        severity: 'success',
                        summary: dotMessageService.get('edit.content.success.workflow.title'),
                        detail: dotMessageService.get('edit.content.success.workflow.message')
                    });
                };

                /**
                 * The action call failed, so the content is unchanged. LOADED makes the form
                 * editable again (isFormEditable) and the author's edits stay in the form.
                 *
                 * @param error The failed request.
                 */
                const failAction = (error: HttpErrorResponse) => {
                    patchState(store, {
                        contentStatus: ComponentStatus.LOADED
                    });
                    showFailedAction(error, {
                        messageService,
                        dotHttpErrorManagerService,
                        dotMessageService
                    });
                };

                return {
                    /**
                     * Selects a workflow scheme and starts the content on its first step. New
                     * content gets the scheme's initial actions; saved content keeps its allowed
                     * actions. The pick is remembered for the content type in this browser, so the
                     * editor pre-selects it next time (#38648).
                     *
                     * @param schemeId The ID of the workflow scheme to select.
                     */
                    selectScheme: (schemeId: string) => {
                        const contentTypeId = store.contentType()?.id;

                        if (contentTypeId) {
                            rememberWorkflowScheme(contentTypeId, schemeId);
                        }

                        const { actions, firstStep } = store.schemesById()[schemeId];

                        patchState(store, {
                            schemeId,
                            workflowStep: firstStep,
                            ...(store.contentlet()?.inode
                                ? {}
                                : { actionsByScheme: parseActionsByScheme(actions) })
                        });
                    },

                    /**
                     * Fires a workflow action and updates the component state accordingly.
                     *
                     * If the action is successful, it updates the store with the new contentlet,
                     * its allowed actions and its workflow status (step and task), and asks the
                     * host to navigate to the saved content (the host decides how: router
                     * navigation full-screen, in-place/no-op in a dialog). Before that, the tab
                     * shown is remembered under the saved contentlet's identifier, so new content
                     * saved from a later tab reopens on it (#38858).
                     * In case of an error, it sets `contentStatus` back to LOADED
                     * (which makes the form editable again) and clears the "processing" toast.
                     * Every action fires in the experiment variant the editor was opened on, when
                     * there is one (#38303).
                     *
                     * @param options The options required to fire the workflow action.
                     */
                    fireWorkflowAction: rxMethod<
                        DotFireActionOptions<{ [key: string]: string | object | string[] }>
                    >(
                        pipe(
                            tap(() => {
                                patchState(store, { contentStatus: ComponentStatus.SAVING });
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
                                const firedAction = Object.values(store.actionsByScheme())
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
                                                    contentStatus: ComponentStatus.LOADED,
                                                    savedContentlet: currentContentlet
                                                });
                                                showActionApplied();
                                                host.leaveDeletedContent(
                                                    currentContentlet.contentType
                                                );
                                            },
                                            error: failAction
                                        })
                                    );
                                }

                                // Set once the action call has answered, before the refetch: an
                                // error after that point is the refetch's, not the action's.
                                let actionApplied = false;
                                // A reset action answers with an empty object.
                                let isReset = false;

                                return workflowActionsFireService.fireTo(options).pipe(
                                    switchMap((updatedContentlet) => {
                                        actionApplied = true;
                                        isReset = Object.keys(updatedContentlet).length === 0;
                                        const { inode } = isReset
                                            ? currentContentlet
                                            : updatedContentlet;

                                        return forkJoin({
                                            actions: workflowActionService.getByInode(
                                                inode,
                                                DotRenderMode.EDITING
                                            ),
                                            contentlet: dotEditContentService.getContentById({
                                                id: inode,
                                                depth: DotContentletDepths.TWO
                                            }),
                                            status: dotWorkflowService.getWorkflowStatus(inode)
                                        });
                                    }),
                                    tapResponse({
                                        next: ({ contentlet, actions, status }) => {
                                            // Patch state BEFORE navigating so `savedContentlet`
                                            // is set when the route guard runs canDeactivate. The
                                            // guard treats a post-save navigation as a free pass —
                                            // the user's changes have already been committed.
                                            patchState(store, {
                                                contentlet,
                                                actionsByScheme: parseActionsByScheme(actions),
                                                workflowTask: status.task,
                                                contentStatus: ComponentStatus.LOADED,
                                                savedContentlet: contentlet,
                                                // Saved: no longer a translation being created.
                                                translationMode: null,
                                                // The saved content, as loading it would read it: a
                                                // host that does not reload (the dialog) must not
                                                // keep treating it as new or a translation (#38648).
                                                editMode: 'edit',
                                                // A reset leaves every step; with several schemes
                                                // the author picks one again.
                                                ...(isReset
                                                    ? {
                                                          hasWorkflowStep: false,
                                                          workflowStep: null,
                                                          schemeId:
                                                              Object.keys(store.schemesById())
                                                                  .length > 1
                                                                  ? null
                                                                  : store.schemeId()
                                                      }
                                                    : {
                                                          hasWorkflowStep: !!(
                                                              status.scheme && status.step
                                                          ),
                                                          workflowStep: status.step
                                                      })
                                            });

                                            // Remember the tab shown under the saved contentlet, as
                                            // closing it would. The full-screen host's first save of
                                            // new content navigates to a new store, which reads the
                                            // remembered tab from sessionStorage when it starts, so
                                            // it is written to dot-storage now, synchronously,
                                            // rather than by withStoredState's effect, which runs
                                            // later (#38858).
                                            const lastTab = rememberTab(
                                                store.tabs(),
                                                contentlet.identifier,
                                                store.activeTab()
                                            );

                                            if (lastTab) {
                                                patchState(store, { lastTab });
                                                dotStorage.set(
                                                    DOT_STORAGE.editContent.lastTab,
                                                    lastTab
                                                );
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
                                                    title: contentlet.title
                                                },
                                                currentContentlet?.inode
                                            );

                                            showActionApplied();
                                        },
                                        error: (error: HttpErrorResponse) => {
                                            if (!actionApplied) {
                                                failAction(error);

                                                return;
                                            }

                                            // The action was applied but the refetch failed, so the
                                            // form still shows the version before it. Nothing marks
                                            // it saved: the author is told to reload, which shows
                                            // the saved version.
                                            patchState(store, {
                                                contentStatus: ComponentStatus.LOADED
                                            });
                                            showRefreshFailure({
                                                messageService,
                                                dotMessageService
                                            });
                                        }
                                    })
                                );
                            })
                        )
                    ),

                    /**
                     * Re-fetches the allowed actions of the current contentlet, e.g. after a lock
                     * toggle changed what the user may do.
                     */
                    loadActions: rxMethod<void>(
                        pipe(
                            switchMap(() => {
                                const inode = store.contentlet()?.inode;

                                if (!inode) {
                                    return [];
                                }

                                patchState(store, { actionsStatus: ComponentStatus.LOADING });

                                return workflowActionService
                                    .getByInode(inode, DotRenderMode.EDITING)
                                    .pipe(
                                        tapResponse({
                                            next: (actions) =>
                                                patchState(store, {
                                                    actionsByScheme: parseActionsByScheme(actions),
                                                    actionsStatus: ComponentStatus.LOADED
                                                }),
                                            error: (error: HttpErrorResponse) => {
                                                dotHttpErrorManagerService.handle(error);
                                                patchState(store, {
                                                    actionsStatus: ComponentStatus.ERROR
                                                });
                                            }
                                        })
                                    );
                            })
                        )
                    ),

                    /**
                     * Clears `savedContentlet`.
                     * Used to reset the signal after it has been processed to prevent duplicate emissions.
                     */
                    clearSavedContentlet: () => {
                        patchState(store, { savedContentlet: null });
                    }
                };
            }
        ),
        withHooks({
            onInit(store) {
                // Keeps the allowed actions in sync with every contentlet change, including a
                // lock toggle on the same inode. untracked: only the contentlet triggers it.
                effect(() => {
                    const contentlet = store.contentlet();

                    untracked(() => {
                        if (contentlet?.inode) {
                            store.loadActions();
                        }
                    });
                });
            }
        })
    );
}
