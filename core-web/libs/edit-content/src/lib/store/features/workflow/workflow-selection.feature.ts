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
import { EMPTY, forkJoin, Observable, of, pipe } from 'rxjs';

import { HttpErrorResponse, HttpStatusCode } from '@angular/common/http';
import { computed, effect, inject, Signal, untracked } from '@angular/core';

import { MessageService } from 'primeng/api';

import { catchError, exhaustMap, filter, map, switchMap } from 'rxjs/operators';

import {
    DotContentTypeService,
    DotCurrentUserService,
    DotHttpErrorManagerService,
    DotMessageService,
    DotRenderMode,
    DotWorkflowsActionsService,
    DotWorkflowService
} from '@dotcms/data-access';
import {
    ComponentStatus,
    DotCMSContentType,
    DotCMSWorkflowAction,
    PermissionsType,
    UserPermissions
} from '@dotcms/dotcms-models';

import { WorkflowSelectionState } from '../../../models/dot-edit-content.model';
import { isSectionHidden } from '../../../utils/content-type-overrides.util';
import {
    parseCurrentActions,
    parseWorkflowsWithDefault,
    rememberWorkflowScheme,
    WORKFLOW_SCHEMES_PORTLET_ID
} from '../../../utils/workflows.utils';
import { EditContentState } from '../../edit-content.store';

/** Logged when the Workflows portlet access check fails; the link to it is then hidden. */
const PORTLET_ACCESS_CHECK_FAILED =
    '[edit-content] The access check for the ' +
    WORKFLOW_SCHEMES_PORTLET_ID +
    ' portlet failed; the link to it is hidden.';

/** Logged when the content-type write permission check fails; assigning is then allowed. */
const WRITE_PERMISSION_CHECK_FAILED =
    '[edit-content] The content-type write permission check failed; the save decides.';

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
                getResetWorkflowAction: Signal<DotCMSWorkflowAction | undefined>;
                getActions: Signal<DotCMSWorkflowAction[]>;
            }>()
        },
        withComputed((store) => ({
            /**
             * Whether the user's content-type write permission is still needed: an editable
             * content type with no scheme is shown and the permission is not known yet. The state
             * is `loading` meanwhile, and the permission is asked for. Read-only content and
             * historical versions never need it, nor do types outside workflows, and nothing is asked
             * before the editor and the lock permission have loaded.
             */
            awaitsContentTypeWritePermission: computed(() => {
                const contentType = store.contentType();

                return (
                    store.state() !== ComponentStatus.LOADING &&
                    store.isPermissionsSettled() &&
                    !!contentType &&
                    !isSectionHidden(contentType, 'workflow') &&
                    !contentType.workflows?.length &&
                    !store.isReadOnly() &&
                    !store.isViewingHistoricalVersion() &&
                    store.canEditContentTypes() === null
                );
            }),

            /**
             * Whether the server refused to assign schemes to the shown content type (403). This
             * tells that denial apart from one known up front, before any request: both are
             * `assign-denied`, but only this one is shown as an error.
             */
            isWorkflowAssignRejected: computed(() => {
                const contentType = store.contentType();
                const { denied, contentTypeId } = store.workflowAssign();

                return (
                    !!contentType &&
                    !contentType.workflows?.length &&
                    denied &&
                    contentTypeId === contentType.id
                );
            })
        })),
        withComputed((store) => ({
            /**
             * What the workflow area of the Actions tab shows. First match wins:
             *
             * 1. `loading` while the editor loads, or while the lock permission of existing content
             *    is unknown, so a read-only user never sees a message flash before it goes away.
             * 2. `none` for read-only content, even when the backend lists actions: it does for a
             *    user who can edit the content type but only read the content (#39178).
             * 3. `ok` when there are actions (see `getActions`). Checked before the historical
             *    version so that one keeps showing the actions it shows today.
             * 4. `none` for a historical version, no content type, or one outside workflows, such
             *    as sites (#39145).
             * 5. When the content type has no scheme (the schemes come with the content type, from
             *    the render endpoint): `loading` until the user's content-type write permission is
             *    known, then `assign-denied` if the user may not edit content types or assigning to
             *    this type came back 403, `assign` otherwise.
             * 6. `select` with no current scheme and two or more usable ones.
             * 7. `no-actions` otherwise: schemes are assigned but none offers an action here.
             */
            workflowSelectionState: computed<WorkflowSelectionState>(() => {
                if (store.state() === ComponentStatus.LOADING || !store.isPermissionsSettled()) {
                    return 'loading';
                }

                if (store.isReadOnly()) {
                    return 'none';
                }

                if (store.getActions().length) {
                    return 'ok';
                }

                const contentType = store.contentType();

                if (
                    !contentType ||
                    isSectionHidden(contentType, 'workflow') ||
                    store.isViewingHistoricalVersion()
                ) {
                    return 'none';
                }

                if (!contentType.workflows?.length) {
                    if (store.awaitsContentTypeWritePermission()) {
                        return 'loading';
                    }

                    const canEditContentTypes = store.canEditContentTypes();

                    return !canEditContentTypes || store.isWorkflowAssignRejected()
                        ? 'assign-denied'
                        : 'assign';
                }

                if (!store.currentSchemeId() && Object.keys(store.schemes()).length >= 2) {
                    return 'select';
                }

                return 'no-actions';
            }),

            /**
             * Whether the author may switch the current scheme from the select above the action
             * buttons: the rule of the old pencil, plus translation copies. The type has two or
             * more usable schemes, one is current, the content is new, a translation copy or reset
             * (not in a workflow step), the scheme has no reset action, and the content is
             * editable.
             */
            canSwitchWorkflow: computed(() => {
                const contentletState = store.initialContentletState();

                return (
                    !isSectionHidden(store.contentType(), 'workflow') &&
                    !!store.currentSchemeId() &&
                    Object.keys(store.schemes()).length >= 2 &&
                    (contentletState === 'new' ||
                        contentletState === 'copy' ||
                        contentletState === 'reset') &&
                    !store.getResetWorkflowAction() &&
                    !store.isReadOnly() &&
                    !store.isViewingHistoricalVersion()
                );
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
                 * Reloads the workflow schemes and actions with the same requests as the matching
                 * init path: initial actions for new content and translation copies, the content
                 * type's schemes plus this inode's actions for saved content. A single scheme, or
                 * else the preferred one, is selected with its first step, as `setSelectedWorkflow`
                 * does.
                 *
                 * @param contentType The content type whose workflow is reloaded.
                 * @param preferredSchemeId The scheme to select when there are two or more.
                 */
                const reloadWorkflow = (
                    contentType: DotCMSContentType,
                    preferredSchemeId: string | null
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
                                const {
                                    schemes: parsedSchemes,
                                    defaultSchemeId,
                                    defaultScheme
                                } = parseWorkflowsWithDefault(schemes, preferredSchemeId);

                                return {
                                    schemes: parsedSchemes,
                                    currentSchemeId: defaultSchemeId,
                                    currentContentActions: parseCurrentActions(actions),
                                    currentStep: defaultScheme?.firstStep ?? null
                                };
                            })
                        );
                    }

                    return workflowActionService.getDefaultActions(contentType.variable).pipe(
                        map((schemes) => {
                            const {
                                schemes: parsedSchemes,
                                defaultSchemeId,
                                defaultScheme
                            } = parseWorkflowsWithDefault(schemes, preferredSchemeId);

                            return {
                                schemes: parsedSchemes,
                                currentSchemeId: defaultSchemeId,
                                currentContentActions: parseCurrentActions(
                                    defaultScheme?.actions ?? []
                                ),
                                currentStep: defaultScheme?.firstStep ?? null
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
                     * counts as no access: the plain message is shown, with no error toast, and
                     * the failure is logged to the console.
                     */
                    loadWorkflowSchemesPortletAccess: rxMethod<void>(
                        pipe(
                            exhaustMap(() => {
                                if (store.canAccessWorkflowSchemes() !== null) {
                                    return EMPTY;
                                }

                                return dotCurrentUserService
                                    .hasAccessToPortlet(WORKFLOW_SCHEMES_PORTLET_ID)
                                    .pipe(
                                        tapResponse({
                                            next: (canAccess) =>
                                                patchState(store, {
                                                    canAccessWorkflowSchemes: canAccess
                                                }),
                                            error: (error: unknown) => {
                                                console.warn(PORTLET_ACCESS_CHECK_FAILED, error);
                                                patchState(store, {
                                                    canAccessWorkflowSchemes: false
                                                });
                                            }
                                        })
                                    );
                            })
                        )
                    ),

                    /**
                     * Asks once whether the user may edit content types (STRUCTURES write), so
                     * the assign controls start disabled, with no request, for users who may not.
                     * A failed check, or an answer without STRUCTURES, counts as allowed: the
                     * save's 403 still decides. A failed check is logged to the console.
                     */
                    loadContentTypeWritePermission: rxMethod<void>(
                        pipe(
                            exhaustMap(() => {
                                if (store.canEditContentTypes() !== null) {
                                    return EMPTY;
                                }

                                // The editor loads the current user at init; ask only if it
                                // has not arrived yet.
                                const currentUser = store.currentUser();
                                const user$ = currentUser
                                    ? of(currentUser)
                                    : dotCurrentUserService.getCurrentUser();

                                return user$.pipe(
                                    switchMap(({ userId }) =>
                                        dotCurrentUserService.getUserPermissions(
                                            userId,
                                            [UserPermissions.WRITE],
                                            [PermissionsType.STRUCTURES]
                                        )
                                    ),
                                    tapResponse({
                                        next: (permissions) =>
                                            patchState(store, {
                                                canEditContentTypes:
                                                    permissions?.[PermissionsType.STRUCTURES]
                                                        ?.canWrite !== false
                                            }),
                                        error: (error: unknown) => {
                                            console.warn(WRITE_PERMISSION_CHECK_FAILED, error);
                                            patchState(store, { canEditContentTypes: true });
                                        }
                                    })
                                );
                            })
                        )
                    ),

                    /**
                     * Loads the schemes that can be assigned to the content type, once per content
                     * type. Archived schemes are already left out by the backend. A failure shows
                     * the error and leaves the list empty; the editor itself is not affected, and
                     * the next call (opening the multiselect) tries again.
                     */
                    loadWorkflowSchemeOptions: rxMethod<void>(
                        pipe(
                            // Checked before switchMap, so a call while the options load (the
                            // multiselect opened during the automatic load) is dropped instead
                            // of cancelling the running request; another content type still
                            // replaces it.
                            map(() => store.contentType()),
                            filter((contentType): contentType is DotCMSContentType => {
                                const assign = store.workflowAssign();
                                const isSameType = assign.contentTypeId === contentType?.id;
                                const isLoadingOrLoaded =
                                    assign.optionsStatus === ComponentStatus.LOADING ||
                                    assign.optionsStatus === ComponentStatus.LOADED;

                                return !!contentType && !(isSameType && isLoadingOrLoaded);
                            }),
                            switchMap((contentType) => {
                                const assign = store.workflowAssign();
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
                     * With two or more usable schemes, the first assigned one in the options' list
                     * order is selected and remembered for the type, and the author can switch.
                     * If only that reload fails, the copy still gets the schemes and the toast
                     * shows, and the reload error is reported.
                     * A 403 on the save means the user may not edit the type: the state becomes
                     * `assign-denied`. A second call while one is running is ignored. A result
                     * that arrives after the editor moved to another content type only stops the
                     * saving flag. If it moved to another item of the same type while the actions
                     * reloaded, they are reloaded once more for that item, and its copy of the
                     * type gets the schemes.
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

                                // The dialog reuses the store when it moves to related content, so
                                // the editor may show another content type by the time this ends.
                                const hasLeftType = () =>
                                    store.contentType()?.id !== contentType.id;

                                patchState(store, {
                                    workflowAssign: {
                                        ...store.workflowAssign(),
                                        contentTypeId: contentType.id,
                                        status: ComponentStatus.SAVING
                                    }
                                });

                                // In the options' list order, not the order they were ticked in.
                                const firstAssignedId =
                                    store
                                        .workflowAssign()
                                        .options.find(({ id }) => schemeIds.includes(id))?.id ??
                                    schemeIds[0];

                                // Reloads the workflow for the item shown, with its inode. A
                                // failed reload is reported, and the type still follows the
                                // saved schemes. On another content type there is nothing to
                                // reload.
                                const reloadForItemShown = () => {
                                    const inode = store.contentlet()?.inode;
                                    const reload$ = hasLeftType()
                                        ? of(null)
                                        : reloadWorkflow(contentType, firstAssignedId).pipe(
                                              catchError((error: HttpErrorResponse) => {
                                                  dotHttpErrorManagerService.handle(error);

                                                  return of(null);
                                              })
                                          );

                                    return reload$.pipe(map((workflow) => ({ workflow, inode })));
                                };

                                return dotContentTypeService.getContentType(contentType.id).pipe(
                                    switchMap((rawContentType) => {
                                        // The content-type API takes `workflow` (ids) on save and
                                        // returns `workflows` (objects); send only the former.
                                        // The system action mappings come back as objects but
                                        // are saved as action ids, so they are left out, and
                                        // the backend keeps them as they are.
                                        const {
                                            // eslint-disable-next-line @typescript-eslint/no-unused-vars
                                            workflows: _workflows,
                                            // eslint-disable-next-line @typescript-eslint/no-unused-vars
                                            systemActionMappings: _systemActionMappings,
                                            ...rest
                                        } = rawContentType;

                                        return dotContentTypeService.updateContentType(
                                            contentType.id,
                                            { ...rest, workflow: schemeIds }
                                        );
                                    }),
                                    // The save went through. The dialog may have moved to
                                    // another item of the same type (a self-relationship)
                                    // before the reload ended: its copy of the type may predate
                                    // the save, so the actions are reloaded once more for it.
                                    switchMap(() => reloadForItemShown()),
                                    switchMap((reloaded) =>
                                        hasLeftType() ||
                                        store.contentlet()?.inode === reloaded.inode
                                            ? of(reloaded)
                                            : reloadForItemShown()
                                    ),
                                    tapResponse({
                                        next: ({ workflow, inode }) => {
                                            // The editor moved to another content type, or
                                            // moved again during the second reload (the dialog
                                            // reuses the store): only stop saving.
                                            if (
                                                hasLeftType() ||
                                                store.contentlet()?.inode !== inode
                                            ) {
                                                patchState(store, {
                                                    workflowAssign: {
                                                        ...store.workflowAssign(),
                                                        status: ComponentStatus.IDLE
                                                    }
                                                });

                                                return;
                                            }

                                            const schemeId = workflow?.currentSchemeId;

                                            // Remember the default picked among several.
                                            if (
                                                schemeId &&
                                                Object.keys(workflow.schemes).length >= 2
                                            ) {
                                                rememberWorkflowScheme(contentType.id, schemeId);
                                            }

                                            patchState(store, {
                                                ...workflow,
                                                // The copy the item shown was loaded with.
                                                contentType: withAssignedSchemes(
                                                    store.contentType() ?? contentType,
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
                                        // Only the fetch or the save failed here.
                                        error: (error: HttpErrorResponse) => {
                                            const forbidden =
                                                error.status === HttpStatusCode.Forbidden;

                                            if (!forbidden) {
                                                dotHttpErrorManagerService.handle(error);
                                            }

                                            // The editor moved to another content type
                                            // meanwhile: only stop saving, so a late 403 does not
                                            // deny the type now shown.
                                            const stillOnType = !hasLeftType();

                                            patchState(store, {
                                                workflowAssign: stillOnType
                                                    ? {
                                                          ...store.workflowAssign(),
                                                          status: ComponentStatus.IDLE,
                                                          denied: forbidden
                                                      }
                                                    : {
                                                          ...store.workflowAssign(),
                                                          status: ComponentStatus.IDLE
                                                      }
                                            });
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
                 * Loads what the current state needs, when it needs it: the user's content-type
                 * write permission (when a type with no scheme is shown, once), the schemes that
                 * can be assigned (only in `assign`, once per content type), and
                 * whether the user can open the Workflows portlet (only for `no-actions`, once).
                 */
                effect(() => {
                    const state = store.workflowSelectionState();
                    const awaitsWritePermission = store.awaitsContentTypeWritePermission();

                    untracked(() => {
                        if (awaitsWritePermission) {
                            store.loadContentTypeWritePermission();
                        }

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
