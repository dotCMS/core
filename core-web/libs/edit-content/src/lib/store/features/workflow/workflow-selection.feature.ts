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

import { MessageService, SelectItem } from 'primeng/api';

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
    PermissionsType,
    UserPermissions
} from '@dotcms/dotcms-models';
import { GlobalStore } from '@dotcms/store';

import { toWorkflowSlice, WorkflowSlice } from './workflow.updaters';

import { WorkflowAreaStatus } from '../../../models/dot-edit-content.model';
import {
    rememberWorkflowScheme,
    WORKFLOW_SCHEMES_PORTLET_ID
} from '../../../utils/workflows.utils';
import { EditContentState, SchemeAssignState } from '../../edit-content.store.model';

/** Logged when the Workflows portlet access check fails; the link to it is then hidden. */
const PORTLET_ACCESS_CHECK_FAILED =
    '[edit-content] The access check for the ' +
    WORKFLOW_SCHEMES_PORTLET_ID +
    ' portlet failed; the link to it is hidden.';

/** Logged when the content-type write permission check fails; assigning is then allowed. */
const WRITE_PERMISSION_CHECK_FAILED =
    '[edit-content] The content-type write permission check failed; the save decides.';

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
        withComputed((store) => {
            /** The allowed actions of the selected scheme: the sidebar's action buttons. */
            const schemeActions = computed(
                () => store.actionsByScheme()[store.schemeId() ?? ''] ?? []
            );

            /**
             * The selected scheme's reset action: one of its allowed actions, with a reset
             * actionlet and shown on EDITING. The Workflow card shows it as the reset button, and
             * it keeps the author from switching schemes.
             */
            const resetAction = computed(() =>
                schemeActions().find(
                    (action) =>
                        action.hasResetActionlet && action.showOn?.includes(DotRenderMode.EDITING)
                )
            );

            return {
                schemeActions,
                resetAction,

                /** The schemes to pick from, sorted by name like the assign multiselect (#38648). */
                schemeOptions: computed<SelectItem[]>(() =>
                    Object.entries(store.schemesById())
                        .map(([id, data]) => ({ value: id, label: data.scheme.name }))
                        .sort((a, b) => a.label.localeCompare(b.label))
                ),

                /**
                 * What the workflow area of the Actions tab shows. First match wins:
                 *
                 * 1. `loading` while the editor loads, or while the lock permission of existing
                 *    content is unknown, so a read-only user never sees a message flash before it
                 *    goes away.
                 * 2. `ok` when the current scheme has actions. Checked before read-only so a
                 *    historical version keeps showing the actions it shows today.
                 * 3. `none` for read-only content, a historical version or no content type.
                 * 4. When the content type has no scheme (the schemes come with the content type,
                 *    from the render endpoint): `loading` until the user's content-type write
                 *    permission is known, `assign-rejected` if assigning to this type came back
                 *    403, `assign-denied` if the user may not edit content types, `assign`
                 *    otherwise.
                 * 5. `select` with no current scheme and two or more usable ones.
                 * 6. `no-actions` otherwise: schemes are assigned but none offers an action here.
                 */
                workflowAreaStatus: computed<WorkflowAreaStatus>(() => {
                    if (
                        store.state() === ComponentStatus.LOADING ||
                        !store.isPermissionsSettled()
                    ) {
                        return 'loading';
                    }

                    if (schemeActions().length) {
                        return 'ok';
                    }

                    const contentType = store.contentType();

                    if (!contentType || store.isReadOnly() || store.isViewingHistoricalVersion()) {
                        return 'none';
                    }

                    if (!contentType.workflows?.length) {
                        const canEditContentTypes = store.canEditContentTypes();
                        const { isDenied, contentTypeId } = store.schemeAssign();

                        if (canEditContentTypes === null) {
                            return 'loading';
                        }

                        if (isDenied && contentTypeId === contentType.id) {
                            return 'assign-rejected';
                        }

                        return canEditContentTypes ? 'assign' : 'assign-denied';
                    }

                    if (!store.schemeId() && Object.keys(store.schemesById()).length >= 2) {
                        return 'select';
                    }

                    return 'no-actions';
                }),

                /**
                 * Whether the author may switch the current scheme from the select above the
                 * action buttons: the rule of the old pencil, plus translation copies. The type has
                 * two or more usable schemes, one is current, the content is new, a translation
                 * copy or reset (not in a workflow step), the scheme has no reset action, and the
                 * content is editable.
                 */
                canSwitchScheme: computed(
                    () =>
                        !!store.schemeId() &&
                        Object.keys(store.schemesById()).length >= 2 &&
                        ['new', 'copy', 'reset'].includes(store.contentletMode()) &&
                        !resetAction() &&
                        !store.isReadOnly() &&
                        !store.isViewingHistoricalVersion()
                ),

                /** Whether the allowed actions are being re-fetched; they are disabled meanwhile. */
                isLoadingActions: computed(() => store.actionsStatus() === ComponentStatus.LOADING),

                /** Whether the schemes offered for assignment are loading. */
                isLoadingSchemeAssignOptions: computed(
                    () => store.schemeAssign().optionsStatus === ComponentStatus.LOADING
                ),

                /** Whether schemes are being assigned to the content type. */
                isAssigningSchemes: computed(
                    () => store.schemeAssign().saveStatus === ComponentStatus.SAVING
                )
            };
        }),
        withMethods(
            (
                store,
                dotContentTypeService = inject(DotContentTypeService),
                dotWorkflowService = inject(DotWorkflowService),
                workflowActionService = inject(DotWorkflowsActionsService),
                dotHttpErrorManagerService = inject(DotHttpErrorManagerService),
                messageService = inject(MessageService),
                dotMessageService = inject(DotMessageService),
                dotCurrentUserService = inject(DotCurrentUserService),
                globalStore = inject(GlobalStore)
            ) => {
                /**
                 * Reloads the workflow schemes and actions with the same requests as the matching
                 * init path: initial actions for new content and translation copies, the content
                 * type's schemes plus this inode's actions for saved content. A single scheme, or
                 * else the preferred one, is selected with its first step, as `selectScheme`
                 * does.
                 *
                 * @param contentType The content type whose workflow is reloaded.
                 * @param preferredSchemeId The scheme to select when there are two or more.
                 */
                const reloadWorkflow = (
                    contentType: DotCMSContentType,
                    preferredSchemeId: string | null
                ): Observable<WorkflowSlice> => {
                    const inode = store.contentlet()?.inode;
                    const contentletMode = store.contentletMode();

                    if (inode && contentletMode !== 'new' && contentletMode !== 'copy') {
                        return forkJoin([
                            workflowActionService.getWorkFlowActions(contentType.variable),
                            workflowActionService.getByInode(inode, DotRenderMode.EDITING)
                        ]).pipe(
                            map(([schemes, actions]) =>
                                toWorkflowSlice(schemes, preferredSchemeId, actions)
                            )
                        );
                    }

                    return workflowActionService
                        .getDefaultActions(contentType.variable)
                        .pipe(map((schemes) => toWorkflowSlice(schemes, preferredSchemeId)));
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
                        .schemeAssign()
                        .options.filter(({ id }) => schemeIds.includes(id))
                });

                /** Patches the assign state with the given changes. */
                const patchSchemeAssign = (changes: Partial<SchemeAssignState>) =>
                    patchState(store, {
                        schemeAssign: { ...store.schemeAssign(), ...changes }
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

                                // The app loads the logged user on sign-in; ask only if it
                                // has not arrived yet.
                                const loggedUser = globalStore.loggedUser();
                                const user$ = loggedUser
                                    ? of(loggedUser)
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
                    loadSchemeAssignOptions: rxMethod<void>(
                        pipe(
                            // Checked before switchMap, so a call while the options load (the
                            // multiselect opened during the automatic load) is dropped instead
                            // of cancelling the running request; another content type still
                            // replaces it.
                            map(() => store.contentType()),
                            filter((contentType): contentType is DotCMSContentType => {
                                const assign = store.schemeAssign();
                                const isSameType = assign.contentTypeId === contentType?.id;
                                const isLoadingOrLoaded =
                                    assign.optionsStatus === ComponentStatus.LOADING ||
                                    assign.optionsStatus === ComponentStatus.LOADED;

                                return !!contentType && !(isSameType && isLoadingOrLoaded);
                            }),
                            switchMap((contentType) => {
                                const assign = store.schemeAssign();
                                const isSameType = assign.contentTypeId === contentType.id;

                                patchSchemeAssign({
                                    contentTypeId: contentType.id,
                                    options: [],
                                    optionsStatus: ComponentStatus.LOADING,
                                    isDenied: isSameType && assign.isDenied
                                });

                                return dotWorkflowService.getSchemaContentType(contentType.id).pipe(
                                    tapResponse({
                                        next: ({ schemes }) =>
                                            patchSchemeAssign({
                                                options: schemes ?? [],
                                                optionsStatus: ComponentStatus.LOADED
                                            }),
                                        error: (error: HttpErrorResponse) => {
                                            dotHttpErrorManagerService.handle(error);
                                            patchSchemeAssign({
                                                optionsStatus: ComponentStatus.ERROR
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
                    assignSchemesToContentType: rxMethod<string[]>(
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

                                patchSchemeAssign({
                                    contentTypeId: contentType.id,
                                    saveStatus: ComponentStatus.SAVING
                                });

                                // In the options' list order, not the order they were ticked in.
                                const firstAssignedId =
                                    store
                                        .schemeAssign()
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
                                                patchSchemeAssign({
                                                    saveStatus: ComponentStatus.IDLE
                                                });

                                                return;
                                            }

                                            const schemeId = workflow?.schemeId;

                                            // Remember the default picked among several.
                                            if (
                                                schemeId &&
                                                Object.keys(workflow.schemesById).length >= 2
                                            ) {
                                                rememberWorkflowScheme(contentType.id, schemeId);
                                            }

                                            patchState(store, {
                                                ...workflow,
                                                // The copy the item shown was loaded with.
                                                contentType: withAssignedSchemes(
                                                    store.contentType() ?? contentType,
                                                    schemeIds
                                                )
                                            });
                                            patchSchemeAssign({
                                                saveStatus: ComponentStatus.IDLE,
                                                isDenied: false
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
                                            patchSchemeAssign({
                                                saveStatus: ComponentStatus.IDLE,
                                                ...(hasLeftType() ? {} : { isDenied: forbidden })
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
                    const state = store.workflowAreaStatus();
                    // Once the editor and the lock permission have loaded, `loading` means the
                    // content-type write permission is awaited.
                    const awaitsWritePermission =
                        state === 'loading' &&
                        store.state() !== ComponentStatus.LOADING &&
                        store.isPermissionsSettled();

                    untracked(() => {
                        if (awaitsWritePermission) {
                            store.loadContentTypeWritePermission();
                        }

                        if (state === 'assign') {
                            store.loadSchemeAssignOptions();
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
