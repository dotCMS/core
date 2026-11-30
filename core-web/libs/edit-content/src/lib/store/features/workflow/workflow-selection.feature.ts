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
import { EMPTY, forkJoin, Observable, pipe } from 'rxjs';

import { HttpErrorResponse, HttpStatusCode } from '@angular/common/http';
import { computed, effect, inject, Signal, untracked } from '@angular/core';

import { MessageService } from 'primeng/api';

import { exhaustMap, map, switchMap, tap } from 'rxjs/operators';

import {
    DotContentTypeService,
    DotCurrentUserService,
    DotHttpErrorManagerService,
    DotMessageService,
    DotRenderMode,
    DotWorkflowsActionsService,
    DotWorkflowService
} from '@dotcms/data-access';
import { ComponentStatus, DotCMSContentType } from '@dotcms/dotcms-models';

import { WorkflowSelectionState } from '../../../models/dot-edit-content.model';
import { parseCurrentActions, parseWorkflows } from '../../../utils/workflows.utils';
import { EditContentState } from '../../edit-content.store';

/** The workflow part of the state, as reloaded after assigning schemes to the content type. */
type ReloadedWorkflow = Pick<
    EditContentState,
    'schemes' | 'currentSchemeId' | 'currentContentActions' | 'currentStep'
>;

/**
 * What the workflow area of the sidebar Actions tab shows, and assigning workflow schemes to a
 * content type that has none, from the editor (#38648).
 *
 * Registered after `withLock()`, because the state depends on the read-only and lock-permission
 * computeds defined there.
 *
 * @returns The feature.
 */
export function withWorkflowSelection() {
    return signalStoreFeature(
        {
            state: type<EditContentState>(),
            props: type<{
                isReadOnly: Signal<boolean>;
                isPermissionsSettled: Signal<boolean>;
            }>()
        },
        withComputed((store) => ({
            /**
             * What the workflow area of the Actions tab shows. First match wins:
             *
             * 1. `loading` while the editor loads, or while the lock permission of existing content
             *    is unknown, so a read-only user never sees a message flash before it goes away.
             * 2. `ok` when the current scheme has actions. Checked before read-only so a historical
             *    version keeps showing the actions it shows today.
             * 3. `none` for read-only content, a historical version or no content type.
             * 4. `assign-denied` / `assign` when the content type has no scheme. The schemes come with
             *    the content type (render endpoint), so this needs no request.
             * 5. `select` with no current scheme and two or more usable ones.
             * 6. `no-actions` otherwise: schemes are assigned but none offers an action here.
             */
            workflowSelectionState: computed<WorkflowSelectionState>(() => {
                if (store.state() === ComponentStatus.LOADING || !store.isPermissionsSettled()) {
                    return 'loading';
                }

                const currentSchemeId = store.currentSchemeId();
                const currentActions = currentSchemeId
                    ? (store.currentContentActions()[currentSchemeId] ?? [])
                    : [];

                if (currentActions.length) {
                    return 'ok';
                }

                const contentType = store.contentType();

                if (!contentType || store.isReadOnly() || store.isViewingHistoricalVersion()) {
                    return 'none';
                }

                if (!contentType.workflows?.length) {
                    const { denied, contentTypeId } = store.workflowAssign();

                    return denied && contentTypeId === contentType.id ? 'assign-denied' : 'assign';
                }

                if (!currentSchemeId && Object.keys(store.schemes()).length >= 2) {
                    return 'select';
                }

                return 'no-actions';
            }),

            /** Whether the schemes offered for assignment are loading. */
            isLoadingWorkflowAssignOptions: computed(
                () => store.workflowAssign().optionsStatus === ComponentStatus.LOADING
            ),

            /** Whether schemes are being assigned to the content type. */
            isAssigningWorkflow: computed(
                () => store.workflowAssign().status === ComponentStatus.SAVING
            )
        })),
        withMethods(
            (
                store,
                dotContentTypeService = inject(DotContentTypeService),
                dotWorkflowService = inject(DotWorkflowService),
                workflowActionService = inject(DotWorkflowsActionsService),
                dotHttpErrorManagerService = inject(DotHttpErrorManagerService),
                messageService = inject(MessageService),
                dotMessageService = inject(DotMessageService),
                dotCurrentUserService = inject(DotCurrentUserService)
            ) => {
                /**
                 * Reloads the workflow schemes and actions the way the matching init path does:
                 * initial actions for new content and translation copies, the content type's
                 * actions plus this inode's actions for saved content. A single scheme is selected,
                 * as on init.
                 */
                const reloadWorkflow = (
                    contentType: DotCMSContentType
                ): Observable<ReloadedWorkflow> => {
                    const contentlet = store.contentlet();
                    const contentletState = store.initialContentletState();
                    const isSaved =
                        !!contentlet?.inode &&
                        contentletState !== 'new' &&
                        contentletState !== 'copy';

                    if (isSaved) {
                        return forkJoin({
                            schemes: workflowActionService.getWorkFlowActions(contentType.variable),
                            actions: workflowActionService.getByInode(
                                contentlet.inode,
                                DotRenderMode.EDITING
                            )
                        }).pipe(
                            map(({ schemes, actions }) => {
                                const parsedSchemes: EditContentState['schemes'] =
                                    parseWorkflows(schemes);
                                const schemeIds = Object.keys(parsedSchemes);
                                const onlySchemeId = schemeIds.length === 1 ? schemeIds[0] : null;

                                return {
                                    schemes: parsedSchemes,
                                    currentSchemeId: onlySchemeId,
                                    currentContentActions: parseCurrentActions(actions),
                                    currentStep: onlySchemeId
                                        ? parsedSchemes[onlySchemeId].firstStep
                                        : null
                                };
                            })
                        );
                    }

                    return workflowActionService.getDefaultActions(contentType.variable).pipe(
                        map((schemes) => {
                            const parsedSchemes: EditContentState['schemes'] =
                                parseWorkflows(schemes);
                            const schemeIds = Object.keys(parsedSchemes);
                            const onlySchemeId = schemeIds.length === 1 ? schemeIds[0] : null;

                            return {
                                schemes: parsedSchemes,
                                currentSchemeId: onlySchemeId,
                                currentContentActions: onlySchemeId
                                    ? parseCurrentActions(parsedSchemes[onlySchemeId].actions)
                                    : {},
                                currentStep: onlySchemeId
                                    ? parsedSchemes[onlySchemeId].firstStep
                                    : null
                            };
                        })
                    );
                };

                /**
                 * The editor's copy of the content type with the schemes just assigned, so the
                 * state stops offering to assign. The render-only fields are kept.
                 *
                 * @param contentType The type the schemes were assigned to, used if the editor's
                 * copy is gone.
                 * @param schemeIds The ids of the assigned schemes.
                 */
                const withAssignedSchemes = (
                    contentType: DotCMSContentType,
                    schemeIds: string[]
                ): DotCMSContentType => ({
                    ...(store.contentType() ?? contentType),
                    workflows: store
                        .workflowAssign()
                        .options.filter(({ id }) => schemeIds.includes(id))
                });

                /** Tells the author the schemes were assigned to the content type. */
                const showAssignedToast = (contentType: DotCMSContentType) =>
                    messageService.add({
                        severity: 'success',
                        summary: dotMessageService.get('edit.content.success.workflow.title'),
                        detail: dotMessageService.get(
                            'edit.content.sidebar.workflow.assign.success',
                            contentType.name
                        )
                    });

                return {
                    /**
                     * Asks once whether the user can open the Workflows portlet, so the
                     * `no-actions` message links to it only for users who can. A failed check
                     * counts as no access: the plain message is shown, with no error.
                     */
                    loadWorkflowSchemesPortletAccess: rxMethod<void>(
                        pipe(
                            exhaustMap(() => {
                                if (store.canAccessWorkflowSchemes() !== null) {
                                    return EMPTY;
                                }

                                return dotCurrentUserService
                                    .hasAccessToPortlet('workflow-schemes')
                                    .pipe(
                                        tapResponse({
                                            next: (canAccess) =>
                                                patchState(store, {
                                                    canAccessWorkflowSchemes: canAccess
                                                }),
                                            error: () =>
                                                patchState(store, {
                                                    canAccessWorkflowSchemes: false
                                                })
                                        })
                                    );
                            })
                        )
                    ),

                    /**
                     * Loads the schemes that can be assigned to the content type, once per content
                     * type. Archived schemes are already left out by the backend. A failure shows
                     * the error and leaves the list empty; the editor itself is not affected.
                     */
                    loadWorkflowSchemeOptions: rxMethod<void>(
                        pipe(
                            switchMap(() => {
                                const contentType = store.contentType();
                                const assign = store.workflowAssign();

                                if (
                                    !contentType ||
                                    (assign.contentTypeId === contentType.id &&
                                        assign.optionsStatus !== ComponentStatus.INIT)
                                ) {
                                    return EMPTY;
                                }

                                const isSameType = assign.contentTypeId === contentType.id;
                                patchState(store, {
                                    workflowAssign: {
                                        ...assign,
                                        contentTypeId: contentType.id,
                                        options: [],
                                        optionsStatus: ComponentStatus.LOADING,
                                        denied: isSameType && assign.denied
                                    }
                                });

                                return dotWorkflowService.getSchemaContentType(contentType.id).pipe(
                                    tapResponse({
                                        next: ({ schemes }) => {
                                            patchState(store, {
                                                workflowAssign: {
                                                    ...store.workflowAssign(),
                                                    options: schemes ?? [],
                                                    optionsStatus: ComponentStatus.LOADED
                                                }
                                            });
                                        },
                                        error: (error: HttpErrorResponse) => {
                                            dotHttpErrorManagerService.handle(error);
                                            patchState(store, {
                                                workflowAssign: {
                                                    ...store.workflowAssign(),
                                                    optionsStatus: ComponentStatus.ERROR
                                                }
                                            });
                                        }
                                    })
                                );
                            })
                        )
                    ),

                    /**
                     * Assigns workflow schemes to the content type, with no confirmation.
                     *
                     * The content type is fetched raw right before saving, because the save
                     * replaces the whole document and the editor's copy carries render-only data;
                     * only `workflow` changes. On success the editor's copy gets the assigned
                     * schemes (so the state leaves `assign`) and the workflow actions are reloaded.
                     * If only that reload fails, the copy still gets the schemes and the toast
                     * shows, and the reload error is reported.
                     * A 403 on the save means the user may not edit the type: the state becomes
                     * `assign-denied`. A second call while one is running is ignored.
                     *
                     * @param schemeIds The ids of the schemes to assign.
                     */
                    assignWorkflowsToContentType: rxMethod<string[]>(
                        pipe(
                            exhaustMap((schemeIds) => {
                                const contentType = store.contentType();

                                if (!contentType || !schemeIds.length) {
                                    return EMPTY;
                                }

                                patchState(store, {
                                    workflowAssign: {
                                        ...store.workflowAssign(),
                                        contentTypeId: contentType.id,
                                        status: ComponentStatus.SAVING
                                    }
                                });

                                let saved = false;

                                return dotContentTypeService.getContentType(contentType.id).pipe(
                                    switchMap((rawContentType) => {
                                        // The content-type API takes `workflow` (ids) on save and
                                        // returns `workflows` (objects); send only the former.
                                        const payload: Partial<DotCMSContentType> & {
                                            workflow: string[];
                                        } = { ...rawContentType, workflow: schemeIds };
                                        delete payload.workflows;

                                        return dotContentTypeService.updateContentType(
                                            contentType.id,
                                            payload
                                        );
                                    }),
                                    tap(() => (saved = true)),
                                    switchMap(() => reloadWorkflow(contentType)),
                                    tapResponse({
                                        next: (workflow) => {
                                            patchState(store, {
                                                ...workflow,
                                                contentType: withAssignedSchemes(
                                                    contentType,
                                                    schemeIds
                                                ),
                                                workflowAssign: {
                                                    ...store.workflowAssign(),
                                                    status: ComponentStatus.IDLE,
                                                    denied: false
                                                }
                                            });

                                            showAssignedToast(contentType);
                                        },
                                        error: (error: HttpErrorResponse) => {
                                            const denied =
                                                !saved && error.status === HttpStatusCode.Forbidden;

                                            if (!denied) {
                                                dotHttpErrorManagerService.handle(error);
                                            }

                                            // The save went through and only the reload failed:
                                            // the type has the schemes now, so follow it.
                                            patchState(store, {
                                                ...(saved && {
                                                    contentType: withAssignedSchemes(
                                                        contentType,
                                                        schemeIds
                                                    )
                                                }),
                                                workflowAssign: {
                                                    ...store.workflowAssign(),
                                                    status: ComponentStatus.IDLE,
                                                    denied
                                                }
                                            });

                                            if (saved) {
                                                showAssignedToast(contentType);
                                            }
                                        }
                                    })
                                );
                            })
                        )
                    )
                };
            }
        ),
        withHooks({
            onInit(store) {
                /**
                 * Loads what the current state needs, when it needs it: the schemes that can be
                 * assigned (only when the content type has none, once per content type), and
                 * whether the user can open the Workflows portlet (only for `no-actions`, once).
                 */
                effect(() => {
                    const state = store.workflowSelectionState();

                    untracked(() => {
                        if (state === 'assign') {
                            store.loadWorkflowSchemeOptions();
                        }

                        if (state === 'no-actions') {
                            store.loadWorkflowSchemesPortletAccess();
                        }
                    });
                });
            }
        })
    );
}
