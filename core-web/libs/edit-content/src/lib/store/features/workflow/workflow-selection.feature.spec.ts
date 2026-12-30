import {
    patchState,
    signalStore,
    signalStoreFeature,
    withComputed,
    withMethods,
    withState
} from '@ngrx/signals';
import {
    createServiceFactory,
    mockProvider,
    SpectatorService,
    SpyObject
} from '@openng/spectator/vitest';
import { NEVER, of, Subject, throwError } from 'rxjs';
import { afterEach, expect, Mock, vi } from 'vitest';

import { HttpErrorResponse } from '@angular/common/http';
import { computed, signal } from '@angular/core';

import { MessageService } from 'primeng/api';

import {
    DotContentletService,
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
    DotCMSContentlet,
    DotCMSContentletWorkflowActions,
    DotCMSContentType,
    DotCMSWorkflow,
    DotCMSWorkflowAction,
    DotCurrentUser,
    DotPermissionsType,
    PermissionsType,
    UserPermissions
} from '@dotcms/dotcms-models';

import { withWorkflowSelection } from './workflow-selection.feature';

import { EDIT_CONTENT_HOST } from '../../../services/host/edit-content-host.model';
import { attachContentPermissions } from '../../../utils/content-permissions.util';
import {
    MOCK_CONTENTLET_1_TAB,
    MOCK_CONTENTTYPE_1_TAB,
    MOCK_WORKFLOW_DATA
} from '../../../utils/edit-content.mock';
import {
    getRememberedWorkflowScheme,
    parseCurrentActions,
    parseWorkflows,
    WORKFLOW_SCHEMES_PORTLET_ID
} from '../../../utils/workflows.utils';
import { EditContentState, initialRootState } from '../../edit-content.store';
import { withLock } from '../lock/lock.feature';

/**
 * The state the workflow area of the Actions tab shows, and assigning schemes to a content type
 * that has none, from the editor (#38648).
 */
describe('WorkflowSelectionFeature', () => {
    let spectator: SpectatorService<InstanceType<typeof TestStore>>;
    let store: InstanceType<typeof TestStore>;
    let dotContentletService: SpyObject<DotContentletService>;
    let dotContentTypeService: SpyObject<DotContentTypeService>;
    let dotWorkflowService: SpyObject<DotWorkflowService>;
    let workflowActionService: SpyObject<DotWorkflowsActionsService>;
    let dotHttpErrorManagerService: SpyObject<DotHttpErrorManagerService>;
    let messageService: SpyObject<MessageService>;
    let dotCurrentUserService: SpyObject<DotCurrentUserService>;

    /** The shared mock, typed as the API returns it (its `owner` and `metadata` are `null`, not valid values). */
    const WORKFLOW_DATA: DotCMSContentletWorkflowActions[] = MOCK_WORKFLOW_DATA.map((data) => ({
        ...data,
        action: { ...data.action, owner: undefined, metadata: undefined }
    }));
    const SYSTEM = MOCK_WORKFLOW_DATA[0].scheme as DotCMSWorkflow;
    const BLOGS = MOCK_WORKFLOW_DATA[1].scheme as DotCMSWorkflow;
    const ARCHIVED = { ...BLOGS, id: 'archived-id', name: 'Old', archived: true } as DotCMSWorkflow;

    /** A content type as the render endpoint returns it: rendered fields plus `workflows`. */
    const RENDERED_TYPE: DotCMSContentType = {
        ...MOCK_CONTENTTYPE_1_TAB,
        workflows: [],
        fields: MOCK_CONTENTTYPE_1_TAB.fields.map((field) => ({
            ...field,
            rendered: '<b>rendered</b>'
        })) as DotCMSContentType['fields']
    };
    /** The same type as `GET /api/v1/contenttype/id/{id}` returns it (no render data). */
    const RAW_TYPE = {
        ...MOCK_CONTENTTYPE_1_TAB,
        workflows: [],
        systemActionMappings: { NEW: 'mapping' }
    } as unknown as DotCMSContentType;

    const CURRENT_USER = { userId: 'author-id' } as DotCurrentUser;
    /** The user's general content-type permissions, as `_bypermissiontype` returns them. */
    const structures = (canWrite: boolean): DotPermissionsType => ({
        STRUCTURES: { canRead: canWrite, canWrite }
    });

    const SCHEMES = parseWorkflows(WORKFLOW_DATA);
    const ONE_SCHEME = parseWorkflows([WORKFLOW_DATA[0]]);

    /** The reset action withWorkflow would compute; the tests set it. */
    const resetAction = signal<DotCMSWorkflowAction | undefined>(undefined);

    /**
     * The root state plus what the features under test need from others: `isLoaded` and
     * `openSidebarTemporarily` for withLock, `getResetWorkflowAction` and `getActions` for
     * withWorkflowSelection.
     */
    const withLockInputs = () =>
        signalStoreFeature(
            withState<EditContentState>(initialRootState),
            withComputed((store) => ({
                isLoaded: computed(() => store.state() === ComponentStatus.LOADED),
                getResetWorkflowAction: computed(() => resetAction()),
                getActions: computed(
                    () => store.currentContentActions()[store.currentSchemeId() ?? ''] ?? []
                )
            })),
            withMethods(() => ({ openSidebarTemporarily: vi.fn<() => void>() }))
        );

    const TestStore = signalStore(
        withLockInputs(),
        withLock(),
        withWorkflowSelection(),
        withMethods((store) => ({
            set: (state: Partial<EditContentState>) => patchState(store, state)
        }))
    );

    const createStore = createServiceFactory({
        service: TestStore,
        mocks: [
            DotContentletService,
            DotContentTypeService,
            DotCurrentUserService,
            DotHttpErrorManagerService,
            DotWorkflowsActionsService,
            DotWorkflowService,
            MessageService
        ],
        providers: [
            mockProvider(DotMessageService, {
                get: vi.fn((key: string, ...args: string[]) =>
                    args.length ? `${key}:${args.join(',')}` : key
                )
            }),
            {
                provide: EDIT_CONTENT_HOST,
                useValue: { reportLockChanged: vi.fn() }
            }
        ]
    });

    /**
     * Puts the store in a given state. `canLock` is patched after the effects flush, because
     * withLock re-checks it whenever the content changes.
     */
    const setup = (state: Partial<EditContentState>, canLock: boolean | null = true) => {
        store.set(state);
        spectator.flushEffects();
        store.set({ canLock });
        spectator.flushEffects();
    };

    /** New content of a type with no scheme: the main case of the issue. */
    const NEW_UNASSIGNED: Partial<EditContentState> = {
        state: ComponentStatus.LOADED,
        initialContentletState: 'new',
        contentlet: null,
        contentType: RENDERED_TYPE,
        schemes: {},
        currentSchemeId: null,
        currentContentActions: {}
    };

    /** Existing content on a scheme with actions. */
    const EXISTING_OK: Partial<EditContentState> = {
        state: ComponentStatus.LOADED,
        initialContentletState: 'existing',
        contentlet: MOCK_CONTENTLET_1_TAB as DotCMSContentlet,
        contentType: MOCK_CONTENTTYPE_1_TAB,
        schemes: ONE_SCHEME,
        currentSchemeId: SYSTEM.id,
        currentContentActions: parseCurrentActions([WORKFLOW_DATA[0].action])
    };

    beforeEach(() => {
        resetAction.set(undefined);
        localStorage.clear();
        spectator = createStore();
        store = spectator.service;
        dotContentletService = spectator.inject(DotContentletService);
        dotContentTypeService = spectator.inject(DotContentTypeService);
        dotWorkflowService = spectator.inject(DotWorkflowService);
        workflowActionService = spectator.inject(DotWorkflowsActionsService);
        dotHttpErrorManagerService = spectator.inject(DotHttpErrorManagerService);
        messageService = spectator.inject(MessageService);
        dotCurrentUserService = spectator.inject(DotCurrentUserService);
        dotCurrentUserService.hasAccessToPortlet.mockReturnValue(of(true));
        dotCurrentUserService.getCurrentUser.mockReturnValue(of(CURRENT_USER));
        dotCurrentUserService.getUserPermissions.mockReturnValue(of(structures(true)));

        dotContentletService.canLock.mockReturnValue(NEVER);
        dotWorkflowService.getSchemaContentType.mockReturnValue(
            of({ contentTypeSchemes: [], schemes: [SYSTEM, BLOGS] })
        );
    });

    describe('workflowSelectionState', () => {
        it('should be loading while the editor loads', () => {
            setup({ ...NEW_UNASSIGNED, state: ComponentStatus.LOADING });

            expect(store.workflowSelectionState()).toBe('loading');
        });

        it('should be loading while the lock permission of existing content is unknown', () => {
            setup({ ...EXISTING_OK, currentContentActions: {} }, null);

            expect(store.workflowSelectionState()).toBe('loading');
        });

        it('should be ok with a current scheme that has actions', () => {
            setup(EXISTING_OK);

            expect(store.workflowSelectionState()).toBe('ok');
        });

        it('should stay ok on a historical version that shows actions', () => {
            setup({ ...EXISTING_OK, isViewingHistoricalVersion: true });

            expect(store.workflowSelectionState()).toBe('ok');
        });

        it('should be none for read-only content', () => {
            // `_canlock` false and no action: what the backend answers a user with READ only.
            setup({ ...EXISTING_OK, contentType: RENDERED_TYPE, currentContentActions: {} }, false);

            expect(store.workflowSelectionState()).toBe('none');
        });

        it('should be none on a historical version without actions', () => {
            setup({
                ...EXISTING_OK,
                contentType: RENDERED_TYPE,
                currentContentActions: {},
                isViewingHistoricalVersion: true
            });

            expect(store.workflowSelectionState()).toBe('none');
        });

        it('should be none without a content type', () => {
            setup({ ...NEW_UNASSIGNED, contentType: null });

            expect(store.workflowSelectionState()).toBe('none');
        });

        it('should be assign when the content type has no scheme', () => {
            setup(NEW_UNASSIGNED);

            expect(store.workflowSelectionState()).toBe('assign');
        });

        it('should be assign for existing content of a type with no scheme', () => {
            setup({
                ...EXISTING_OK,
                contentType: RENDERED_TYPE,
                schemes: {},
                currentSchemeId: null,
                currentContentActions: {}
            });

            expect(store.workflowSelectionState()).toBe('assign');
        });

        it('should be assign-denied once assigning to this type came back 403', () => {
            setup({
                ...NEW_UNASSIGNED,
                workflowAssign: {
                    ...initialRootState.workflowAssign,
                    contentTypeId: RENDERED_TYPE.id,
                    denied: true
                }
            });

            expect(store.workflowSelectionState()).toBe('assign-denied');
        });

        it('should be assign when the 403 belongs to another content type', () => {
            setup({
                ...NEW_UNASSIGNED,
                workflowAssign: {
                    ...initialRootState.workflowAssign,
                    contentTypeId: 'another-type',
                    denied: true
                }
            });

            expect(store.workflowSelectionState()).toBe('assign');
        });
    });

    describe('content-type write permission, checked before offering to assign', () => {
        it('should ask once for the current user write permission on content types', () => {
            setup(NEW_UNASSIGNED);

            expect(dotCurrentUserService.getUserPermissions).toHaveBeenCalledTimes(1);
            expect(dotCurrentUserService.getUserPermissions).toHaveBeenCalledWith(
                CURRENT_USER.userId,
                [UserPermissions.WRITE],
                [PermissionsType.STRUCTURES]
            );
            expect(store.canEditContentTypes()).toBe(true);
        });

        it('should be assign-denied up front, with no options request, when the user may not edit content types', () => {
            dotCurrentUserService.getUserPermissions.mockReturnValue(of(structures(false)));

            setup(NEW_UNASSIGNED);

            expect(store.canEditContentTypes()).toBe(false);
            expect(store.workflowSelectionState()).toBe('assign-denied');
            expect(dotWorkflowService.getSchemaContentType).not.toHaveBeenCalled();
            expect(dotContentTypeService.updateContentType).not.toHaveBeenCalled();
        });

        it('should be loading while the permission is unknown, so the picker never shows enabled first', () => {
            dotCurrentUserService.getUserPermissions.mockReturnValue(NEVER);

            setup(NEW_UNASSIGNED);

            expect(store.workflowSelectionState()).toBe('loading');
        });

        it('should offer to assign when the check fails, leaving the 403 to decide', () => {
            dotCurrentUserService.getUserPermissions.mockReturnValue(
                throwError(() => new HttpErrorResponse({ status: 500 }))
            );

            setup(NEW_UNASSIGNED);

            expect(store.workflowSelectionState()).toBe('assign');
            expect(dotHttpErrorManagerService.handle).not.toHaveBeenCalled();
        });

        // Arca's review: a failed check must be told apart from a user who may edit types.
        describe('when the check fails', () => {
            afterEach(() => vi.restoreAllMocks());

            it('should log the error before allowing the assign', () => {
                const warn = vi.spyOn(console, 'warn').mockImplementation(() => undefined);
                const error = new HttpErrorResponse({ status: 500 });
                dotCurrentUserService.getUserPermissions.mockReturnValue(throwError(() => error));

                setup(NEW_UNASSIGNED);

                expect(warn).toHaveBeenCalledTimes(1);
                expect(warn).toHaveBeenCalledWith(
                    expect.stringContaining('content-type write permission'),
                    error
                );
            });
        });

        it('should offer to assign when the current user cannot be read, leaving the 403 to decide', () => {
            dotCurrentUserService.getCurrentUser.mockReturnValue(
                throwError(() => new HttpErrorResponse({ status: 500 }))
            );

            setup(NEW_UNASSIGNED);

            expect(store.workflowSelectionState()).toBe('assign');
            expect(dotCurrentUserService.getUserPermissions).not.toHaveBeenCalled();
            expect(dotHttpErrorManagerService.handle).not.toHaveBeenCalled();
        });

        it('should not ask again for another content type with no scheme (the permission is not per type)', () => {
            setup(NEW_UNASSIGNED);
            setup({ ...NEW_UNASSIGNED, contentType: { ...RENDERED_TYPE, id: 'another-type' } });

            expect(dotCurrentUserService.getUserPermissions).toHaveBeenCalledTimes(1);
        });

        it('should use the editor current user without asking for it again', () => {
            setup({ ...NEW_UNASSIGNED, currentUser: { ...CURRENT_USER, userId: 'editor-user' } });

            expect(dotCurrentUserService.getCurrentUser).not.toHaveBeenCalled();
            expect(dotCurrentUserService.getUserPermissions).toHaveBeenCalledWith(
                'editor-user',
                [UserPermissions.WRITE],
                [PermissionsType.STRUCTURES]
            );
        });

        it('should not ask for read-only content of a type with no scheme, and show nothing', () => {
            setup(
                {
                    ...EXISTING_OK,
                    contentType: RENDERED_TYPE,
                    schemes: {},
                    currentSchemeId: null,
                    currentContentActions: {}
                },
                false
            );

            expect(store.workflowSelectionState()).toBe('none');
            expect(dotCurrentUserService.getUserPermissions).not.toHaveBeenCalled();
        });

        it('should not ask on a historical version of a type with no scheme', () => {
            setup({
                ...EXISTING_OK,
                contentType: RENDERED_TYPE,
                schemes: {},
                currentSchemeId: null,
                currentContentActions: {},
                isViewingHistoricalVersion: true
            });

            expect(store.workflowSelectionState()).toBe('none');
            expect(dotCurrentUserService.getUserPermissions).not.toHaveBeenCalled();
        });

        it('should not ask when the content type already has a scheme', () => {
            setup(EXISTING_OK);

            expect(dotCurrentUserService.getUserPermissions).not.toHaveBeenCalled();
            expect(store.canEditContentTypes()).toBeNull();
        });
    });

    // Developer, 2026-12-01: a 403 after trying shows a red notice; an up-front denial stays yellow.
    describe('isWorkflowAssignRejected: the server refused the assign', () => {
        it('should be true after assigning to this type came back 403', () => {
            setup({
                ...NEW_UNASSIGNED,
                workflowAssign: {
                    ...initialRootState.workflowAssign,
                    contentTypeId: RENDERED_TYPE.id,
                    denied: true
                }
            });

            expect(store.workflowSelectionState()).toBe('assign-denied');
            expect(store.isWorkflowAssignRejected()).toBe(true);
        });

        it('should be false when the denial is known up front, with no request', () => {
            dotCurrentUserService.getUserPermissions.mockReturnValue(of(structures(false)));

            setup(NEW_UNASSIGNED);

            expect(store.workflowSelectionState()).toBe('assign-denied');
            expect(store.isWorkflowAssignRejected()).toBe(false);
        });

        it('should be false when the 403 belongs to another content type', () => {
            setup({
                ...NEW_UNASSIGNED,
                workflowAssign: {
                    ...initialRootState.workflowAssign,
                    contentTypeId: 'another-type',
                    denied: true
                }
            });

            expect(store.isWorkflowAssignRejected()).toBe(false);
        });
    });

    describe('workflowSelectionState with schemes assigned', () => {
        it('should be select with no current scheme and two or more usable ones', () => {
            setup({
                ...NEW_UNASSIGNED,
                contentType: { ...RENDERED_TYPE, workflows: [SYSTEM, BLOGS] },
                schemes: SCHEMES
            });

            expect(store.workflowSelectionState()).toBe('select');
        });

        it('should be no-actions when the assigned schemes offer no action', () => {
            setup({ ...NEW_UNASSIGNED, contentType: { ...RENDERED_TYPE, workflows: [SYSTEM] } });

            expect(store.workflowSelectionState()).toBe('no-actions');
        });

        it('should be no-actions when the only assigned scheme is archived', () => {
            setup({ ...NEW_UNASSIGNED, contentType: { ...RENDERED_TYPE, workflows: [ARCHIVED] } });

            expect(store.workflowSelectionState()).toBe('no-actions');
        });

        it('should be no-actions when the current scheme has no action in this step', () => {
            setup({ ...EXISTING_OK, currentContentActions: {} });

            expect(store.workflowSelectionState()).toBe('no-actions');
        });
    });

    describe('loadWorkflowSchemesPortletAccess', () => {
        const NO_ACTIONS: Partial<EditContentState> = {
            ...NEW_UNASSIGNED,
            contentType: { ...RENDERED_TYPE, workflows: [SYSTEM] }
        };

        it('should ask once whether the user can open the Workflows portlet, in no-actions', () => {
            setup(NO_ACTIONS);
            store.loadWorkflowSchemesPortletAccess();

            expect(dotCurrentUserService.hasAccessToPortlet).toHaveBeenCalledTimes(1);
            expect(dotCurrentUserService.hasAccessToPortlet).toHaveBeenCalledWith(
                'workflow-schemes'
            );
            expect(store.canAccessWorkflowSchemes()).toBe(true);
        });

        it('should not ask in any other state', () => {
            setup(EXISTING_OK);

            expect(dotCurrentUserService.hasAccessToPortlet).not.toHaveBeenCalled();
            expect(store.canAccessWorkflowSchemes()).toBeNull();
        });

        it('should treat a failed check as no access', () => {
            dotCurrentUserService.hasAccessToPortlet.mockReturnValue(
                throwError(() => new HttpErrorResponse({ status: 500 }))
            );

            setup(NO_ACTIONS);

            expect(store.canAccessWorkflowSchemes()).toBe(false);
        });

        // Arca's review: hiding the link is fine, but why it is missing should be traceable.
        describe('when the check fails', () => {
            afterEach(() => vi.restoreAllMocks());

            it('should log the error with the portlet id', () => {
                const warn = vi.spyOn(console, 'warn').mockImplementation(() => undefined);
                const error = new HttpErrorResponse({ status: 500 });
                dotCurrentUserService.hasAccessToPortlet.mockReturnValue(throwError(() => error));

                setup(NO_ACTIONS);

                expect(warn).toHaveBeenCalledTimes(1);
                expect(warn).toHaveBeenCalledWith(
                    expect.stringContaining(WORKFLOW_SCHEMES_PORTLET_ID),
                    error
                );
            });
        });
    });

    describe('loadWorkflowSchemeOptions', () => {
        it('should load the options once the state is assign, and store them as given', () => {
            dotWorkflowService.getSchemaContentType.mockReturnValue(
                of({ contentTypeSchemes: [], schemes: [SYSTEM, ARCHIVED] })
            );

            setup(NEW_UNASSIGNED);

            expect(dotWorkflowService.getSchemaContentType).toHaveBeenCalledTimes(1);
            expect(dotWorkflowService.getSchemaContentType).toHaveBeenCalledWith(RENDERED_TYPE.id);
            expect(store.workflowAssign.options()).toEqual([SYSTEM, ARCHIVED]);
            expect(store.workflowAssign.optionsStatus()).toBe(ComponentStatus.LOADED);
            expect(store.workflowAssign.contentTypeId()).toBe(RENDERED_TYPE.id);
        });

        it('should show the loading flag while the options load', () => {
            dotWorkflowService.getSchemaContentType.mockReturnValue(NEVER);

            setup(NEW_UNASSIGNED);

            expect(store.isLoadingWorkflowAssignOptions()).toBe(true);
        });

        it('should not load them again for the same content type', () => {
            setup(NEW_UNASSIGNED);
            store.set({ hiddenFields: { any: true } });
            spectator.flushEffects();
            store.loadWorkflowSchemeOptions();

            expect(dotWorkflowService.getSchemaContentType).toHaveBeenCalledTimes(1);
        });

        it('should not load them in any other state', () => {
            setup(EXISTING_OK);

            expect(dotWorkflowService.getSchemaContentType).not.toHaveBeenCalled();
        });

        // dotreviewer F2: opening the multiselect during the automatic load cancelled it, and
        // the loading guard then stopped any retry, so the list spun for good.
        it('should keep the running request when the multiselect opens while it loads', () => {
            const options$ = new Subject<{
                contentTypeSchemes: never[];
                schemes: DotCMSWorkflow[];
            }>();
            dotWorkflowService.getSchemaContentType.mockReturnValue(options$);
            setup(NEW_UNASSIGNED);

            store.loadWorkflowSchemeOptions();
            options$.next({ contentTypeSchemes: [], schemes: [SYSTEM] });
            options$.complete();

            expect(dotWorkflowService.getSchemaContentType).toHaveBeenCalledTimes(1);
            expect(store.workflowAssign.options()).toEqual([SYSTEM]);
            expect(store.workflowAssign.optionsStatus()).toBe(ComponentStatus.LOADED);
        });

        it('should report an error without touching the editor state', () => {
            const error = new HttpErrorResponse({ status: 500 });
            dotWorkflowService.getSchemaContentType.mockReturnValue(throwError(() => error));

            setup(NEW_UNASSIGNED);

            expect(dotHttpErrorManagerService.handle).toHaveBeenCalledWith(error);
            expect(store.workflowAssign.optionsStatus()).toBe(ComponentStatus.ERROR);
            expect(store.workflowAssign.options()).toEqual([]);
            expect(store.state()).toBe(ComponentStatus.LOADED);
        });

        it('should try again for the same content type after a failed load', () => {
            dotWorkflowService.getSchemaContentType.mockReturnValueOnce(
                throwError(() => new HttpErrorResponse({ status: 500 }))
            );
            setup(NEW_UNASSIGNED);
            dotWorkflowService.getSchemaContentType.mockReturnValue(
                of({ contentTypeSchemes: [], schemes: [SYSTEM] })
            );

            store.loadWorkflowSchemeOptions();

            expect(dotWorkflowService.getSchemaContentType).toHaveBeenCalledTimes(2);
            expect(store.workflowAssign.options()).toEqual([SYSTEM]);
            expect(store.workflowAssign.optionsStatus()).toBe(ComponentStatus.LOADED);
        });
    });

    /** Developer review 2026-12-01 (AC-010, Q3): the old pencil's rule. */
    describe('canSwitchWorkflow', () => {
        /** New content on one of two schemes, with actions: switching is allowed. */
        const NEW_ON_ONE_OF_TWO: Partial<EditContentState> = {
            ...NEW_UNASSIGNED,
            contentType: { ...RENDERED_TYPE, workflows: [SYSTEM, BLOGS] },
            schemes: SCHEMES,
            currentSchemeId: SYSTEM.id,
            currentContentActions: parseCurrentActions([WORKFLOW_DATA[0].action])
        };

        it('should allow switching on new content of a type with two or more schemes', () => {
            setup(NEW_ON_ONE_OF_TWO);

            expect(store.workflowSelectionState()).toBe('ok');
            expect(store.canSwitchWorkflow()).toBe(true);
        });

        it('should allow switching on reset content (not in a workflow step)', () => {
            setup({
                ...NEW_ON_ONE_OF_TWO,
                initialContentletState: 'reset',
                contentlet: MOCK_CONTENTLET_1_TAB as DotCMSContentlet
            });

            expect(store.canSwitchWorkflow()).toBe(true);
        });

        // Developer, 2026-12-01 (qa r4): a translation copy isn't saved yet, like new content.
        it('should allow switching on a translation copy', () => {
            setup({
                ...NEW_ON_ONE_OF_TWO,
                initialContentletState: 'copy',
                contentlet: { ...MOCK_CONTENTLET_1_TAB, inode: '' } as DotCMSContentlet
            });

            expect(store.canSwitchWorkflow()).toBe(true);
        });

        it('should not allow switching with a single scheme', () => {
            setup({ ...NEW_ON_ONE_OF_TWO, schemes: ONE_SCHEME });

            expect(store.canSwitchWorkflow()).toBe(false);
        });

        it('should not allow switching on content already in a workflow step', () => {
            setup({
                ...NEW_ON_ONE_OF_TWO,
                initialContentletState: 'existing',
                contentlet: MOCK_CONTENTLET_1_TAB as DotCMSContentlet
            });

            expect(store.canSwitchWorkflow()).toBe(false);
        });

        it('should not allow switching when the scheme has a reset action', () => {
            resetAction.set({ ...WORKFLOW_DATA[0].action, hasResetActionlet: true });
            setup(NEW_ON_ONE_OF_TWO);

            expect(store.canSwitchWorkflow()).toBe(false);
        });

        it('should not allow switching on read-only content', () => {
            // Read-only: `_canlock` false and no EDITING action, what a READ-only user gets.
            setup(
                {
                    ...NEW_ON_ONE_OF_TWO,
                    initialContentletState: 'reset',
                    contentlet: MOCK_CONTENTLET_1_TAB as DotCMSContentlet,
                    currentContentActions: {}
                },
                false
            );

            expect(store.isReadOnly()).toBe(true);
            expect(store.canSwitchWorkflow()).toBe(false);
        });

        it('should show no actions to a user who can only read the content (#39178)', () => {
            const saved: Partial<EditContentState> = {
                ...NEW_ON_ONE_OF_TWO,
                initialContentletState: 'existing'
            };
            const content = MOCK_CONTENTLET_1_TAB as DotCMSContentlet;

            setup({ ...saved, contentlet: attachContentPermissions(content, ['READ', 'WRITE']) });
            expect(store.workflowSelectionState()).toBe('ok');

            setup({ ...saved, contentlet: attachContentPermissions(content, ['READ']) });
            expect(store.getActions().length).toBeGreaterThan(0);
            expect(store.workflowSelectionState()).toBe('none');
        });

        it('should not allow switching before a scheme is picked', () => {
            setup({ ...NEW_ON_ONE_OF_TWO, currentSchemeId: null, currentContentActions: {} });

            expect(store.workflowSelectionState()).toBe('select');
            expect(store.canSwitchWorkflow()).toBe(false);
        });
    });

    describe('assignWorkflowsToContentType', () => {
        beforeEach(() => {
            dotContentTypeService.getContentType.mockReturnValue(of(RAW_TYPE));
            dotContentTypeService.updateContentType.mockReturnValue(of(RAW_TYPE));
            workflowActionService.getDefaultActions.mockReturnValue(of([WORKFLOW_DATA[0]]));
        });

        it('should save the raw content type with only the workflow ids added', () => {
            setup(NEW_UNASSIGNED);

            store.assignWorkflowsToContentType([SYSTEM.id]);

            expect(dotContentTypeService.getContentType).toHaveBeenCalledWith(RENDERED_TYPE.id);
            expect(dotContentTypeService.updateContentType).toHaveBeenCalledTimes(1);
            const [id, payload] = (dotContentTypeService.updateContentType as Mock).mock.calls[0];
            expect(id).toBe(RENDERED_TYPE.id);
            // eslint-disable-next-line @typescript-eslint/no-unused-vars
            const { systemActionMappings: _mappings, ...rawWithoutMappings } = RAW_TYPE;
            expect(payload).toEqual({
                ...rawWithoutMappings,
                workflow: [SYSTEM.id],
                workflows: undefined
            });
            expect('workflows' in payload).toBe(false);
        });

        // dotreviewer F1: GET returns the mappings as objects, but the save reads action ids, so
        // they are left out and the backend keeps the type's mappings as they are.
        it('should not send the system action mappings back', () => {
            setup(NEW_UNASSIGNED);

            store.assignWorkflowsToContentType([SYSTEM.id]);

            const [, payload] = (dotContentTypeService.updateContentType as Mock).mock.calls[0];
            expect('systemActionMappings' in payload).toBe(false);
        });

        it('should keep the rendered content type and add the assigned schemes to it', () => {
            setup(NEW_UNASSIGNED);

            store.assignWorkflowsToContentType([SYSTEM.id]);

            expect(store.contentType()?.workflows).toEqual([SYSTEM]);
            expect(store.contentType()?.fields).toEqual(RENDERED_TYPE.fields);
        });

        it('should load the actions of new content and select its only scheme', () => {
            setup(NEW_UNASSIGNED);

            store.assignWorkflowsToContentType([SYSTEM.id]);

            expect(workflowActionService.getDefaultActions).toHaveBeenCalledWith(
                RENDERED_TYPE.variable
            );
            expect(store.currentSchemeId()).toBe(SYSTEM.id);
            expect(store.currentStep()).toEqual(MOCK_WORKFLOW_DATA[0].firstStep);
            expect(store.workflowSelectionState()).toBe('ok');
        });

        it('should load the actions of a translation copy the same way as new content', () => {
            setup({
                ...NEW_UNASSIGNED,
                initialContentletState: 'copy',
                contentlet: { ...MOCK_CONTENTLET_1_TAB, inode: '' } as DotCMSContentlet
            });

            store.assignWorkflowsToContentType([SYSTEM.id]);

            expect(workflowActionService.getDefaultActions).toHaveBeenCalledWith(
                RENDERED_TYPE.variable
            );
        });

        it('should load the actions of existing content for its inode', () => {
            workflowActionService.getWorkFlowActions.mockReturnValue(of([WORKFLOW_DATA[0]]));
            workflowActionService.getByInode.mockReturnValue(of([WORKFLOW_DATA[0].action]));
            setup({
                ...EXISTING_OK,
                initialContentletState: 'reset',
                contentType: RENDERED_TYPE,
                schemes: {},
                currentSchemeId: null,
                currentContentActions: {}
            });

            store.assignWorkflowsToContentType([SYSTEM.id]);

            expect(workflowActionService.getWorkFlowActions).toHaveBeenCalledWith(
                RENDERED_TYPE.variable
            );
            expect(workflowActionService.getByInode).toHaveBeenCalledWith(
                MOCK_CONTENTLET_1_TAB.inode,
                DotRenderMode.EDITING
            );
            expect(workflowActionService.getDefaultActions).not.toHaveBeenCalled();
            expect(store.currentSchemeId()).toBe(SYSTEM.id);
            expect(store.workflowSelectionState()).toBe('ok');
        });

        // Developer review 2026-12-01 (AC-002, Q4/Q5): the first assigned in list order, remembered.
        it('should select the first assigned scheme in list order when two or more result', () => {
            workflowActionService.getDefaultActions.mockReturnValue(of(WORKFLOW_DATA));
            setup(NEW_UNASSIGNED);

            // Blogs is ticked first, but System Workflow comes first in the options list.
            store.assignWorkflowsToContentType([BLOGS.id, SYSTEM.id]);

            expect(store.schemes()).toEqual(SCHEMES);
            expect(store.currentSchemeId()).toBe(SYSTEM.id);
            expect(store.currentContentActions()).toEqual(
                parseCurrentActions([WORKFLOW_DATA[0].action])
            );
            expect(store.currentStep()).toEqual(WORKFLOW_DATA[0].firstStep);
            expect(store.workflowSelectionState()).toBe('ok');
            expect(store.canSwitchWorkflow()).toBe(true);
            expect(getRememberedWorkflowScheme(RENDERED_TYPE.id)).toBe(SYSTEM.id);
        });

        it('should not remember anything when a single scheme results', () => {
            setup(NEW_UNASSIGNED);

            store.assignWorkflowsToContentType([SYSTEM.id]);

            expect(getRememberedWorkflowScheme(RENDERED_TYPE.id)).toBeNull();
        });

        it('should say there is no action when no scheme offers one', () => {
            workflowActionService.getDefaultActions.mockReturnValue(of([]));
            setup(NEW_UNASSIGNED);

            store.assignWorkflowsToContentType([SYSTEM.id]);

            expect(store.workflowSelectionState()).toBe('no-actions');
        });

        it('should show a success toast that names the content type', () => {
            setup(NEW_UNASSIGNED);

            store.assignWorkflowsToContentType([SYSTEM.id]);

            expect(messageService.add).toHaveBeenCalledWith(
                expect.objectContaining({
                    severity: 'success',
                    detail: `edit.content.sidebar.workflow.assign.success:${RENDERED_TYPE.name}`
                })
            );
        });

        it('should flag the assignment as saving until it ends, and ignore a second click', () => {
            const put$ = new Subject<DotCMSContentType>();
            dotContentTypeService.updateContentType.mockReturnValue(put$);
            setup(NEW_UNASSIGNED);

            store.assignWorkflowsToContentType([SYSTEM.id]);
            store.assignWorkflowsToContentType([SYSTEM.id]);

            expect(store.isAssigningWorkflow()).toBe(true);
            expect(dotContentTypeService.updateContentType).toHaveBeenCalledTimes(1);

            put$.next(RAW_TYPE);
            put$.complete();

            expect(store.isAssigningWorkflow()).toBe(false);
        });

        // dotreviewer F4: the dialog reuses the store when it moves to related content.
        it('should ignore the result when the editor moved to another content type, and stop saving', () => {
            const put$ = new Subject<DotCMSContentType>();
            dotContentTypeService.updateContentType.mockReturnValue(put$);
            const OTHER_TYPE: DotCMSContentType = { ...RENDERED_TYPE, id: 'another-type' };
            setup(NEW_UNASSIGNED);

            store.assignWorkflowsToContentType([SYSTEM.id]);
            store.set({ contentType: OTHER_TYPE });
            put$.next(RAW_TYPE);
            put$.complete();

            expect(store.contentType()).toEqual(OTHER_TYPE);
            expect(store.currentSchemeId()).toBeNull();
            expect(store.schemes()).toEqual({});
            expect(store.isAssigningWorkflow()).toBe(false);
            expect(messageService.add).not.toHaveBeenCalled();
        });

        it('should not deny the new content type when a late 403 arrives after moving to it', () => {
            const put$ = new Subject<DotCMSContentType>();
            dotContentTypeService.updateContentType.mockReturnValue(put$);
            const OTHER_TYPE: DotCMSContentType = { ...RENDERED_TYPE, id: 'another-type' };
            setup(NEW_UNASSIGNED);

            store.assignWorkflowsToContentType([SYSTEM.id]);
            store.set({ contentType: OTHER_TYPE });
            spectator.flushEffects();
            put$.error(new HttpErrorResponse({ status: 403 }));

            expect(store.isAssigningWorkflow()).toBe(false);
            expect(store.workflowSelectionState()).not.toBe('assign-denied');
            expect(store.isWorkflowAssignRejected()).toBe(false);
        });

        it('should not reload the workflow when the editor moved to another content type', () => {
            const put$ = new Subject<DotCMSContentType>();
            dotContentTypeService.updateContentType.mockReturnValue(put$);
            setup(NEW_UNASSIGNED);

            store.assignWorkflowsToContentType([SYSTEM.id]);
            store.set({ contentType: { ...RENDERED_TYPE, id: 'another-type' } });
            put$.next(RAW_TYPE);
            put$.complete();

            expect(workflowActionService.getDefaultActions).not.toHaveBeenCalled();
        });

        // dotreviewer, rounds 2 and 3: the dialog can move to another item of the same type (a
        // self-relationship) while the reload is in flight. The first item's result must not be
        // applied to it, and the item shown must not keep offering to assign: its copy of the
        // type may predate the save, so the schemes are added to it and its actions reloaded.
        it('should reload for the item shown when the editor moved to another item of the type', () => {
            const firstItemActions$ = new Subject<DotCMSWorkflowAction[]>();
            const shownItemAction = { ...WORKFLOW_DATA[0].action, id: 'shown-item-action' };
            workflowActionService.getWorkFlowActions.mockReturnValue(of([WORKFLOW_DATA[0]]));
            workflowActionService.getByInode
                .mockReturnValueOnce(firstItemActions$)
                .mockReturnValue(of([shownItemAction]));
            setup({
                ...EXISTING_OK,
                initialContentletState: 'reset',
                contentType: RENDERED_TYPE,
                schemes: {},
                currentSchemeId: null,
                currentContentActions: {}
            });

            store.assignWorkflowsToContentType([SYSTEM.id]);
            // The item shown arrives with a copy of the type loaded before the save.
            store.set({
                contentlet: { ...MOCK_CONTENTLET_1_TAB, inode: 'another-inode' },
                contentType: RENDERED_TYPE
            });
            firstItemActions$.next([WORKFLOW_DATA[0].action]);
            firstItemActions$.complete();

            expect(workflowActionService.getByInode).toHaveBeenLastCalledWith(
                'another-inode',
                DotRenderMode.EDITING
            );
            expect(store.contentType()?.workflows).toEqual([SYSTEM]);
            expect(store.currentContentActions()).toEqual(parseCurrentActions([shownItemAction]));
            expect(store.currentSchemeId()).toBe(SYSTEM.id);
            expect(store.workflowSelectionState()).toBe('ok');
            expect(store.isAssigningWorkflow()).toBe(false);
        });

        // Round 3 review: the reload for the item shown runs once, not in a loop. If the editor
        // moves again before it ends, the assign only stops saving.
        it('should only stop saving when the editor moved again during the second reload', () => {
            const firstItemActions$ = new Subject<DotCMSWorkflowAction[]>();
            const secondItemActions$ = new Subject<DotCMSWorkflowAction[]>();
            workflowActionService.getWorkFlowActions.mockReturnValue(of([WORKFLOW_DATA[0]]));
            workflowActionService.getByInode
                .mockReturnValueOnce(firstItemActions$)
                .mockReturnValueOnce(secondItemActions$);
            setup({
                ...EXISTING_OK,
                initialContentletState: 'reset',
                contentType: RENDERED_TYPE,
                schemes: {},
                currentSchemeId: null,
                currentContentActions: {}
            });

            store.assignWorkflowsToContentType([SYSTEM.id]);
            store.set({ contentlet: { ...MOCK_CONTENTLET_1_TAB, inode: 'second-inode' } });
            firstItemActions$.next([WORKFLOW_DATA[0].action]);
            firstItemActions$.complete();
            store.set({ contentlet: { ...MOCK_CONTENTLET_1_TAB, inode: 'third-inode' } });
            secondItemActions$.next([WORKFLOW_DATA[0].action]);
            secondItemActions$.complete();

            expect(workflowActionService.getByInode).toHaveBeenCalledTimes(2);
            expect(store.contentType()?.workflows).toEqual([]);
            expect(store.currentSchemeId()).toBeNull();
            expect(store.currentContentActions()).toEqual({});
            expect(store.isAssigningWorkflow()).toBe(false);
            expect(messageService.add).not.toHaveBeenCalled();
        });

        // Arca's review: the early return and a failed fetch of the raw type.
        it('should do nothing for an empty list of schemes', () => {
            setup(NEW_UNASSIGNED);

            store.assignWorkflowsToContentType([]);

            expect(dotContentTypeService.getContentType).not.toHaveBeenCalled();
            expect(dotContentTypeService.updateContentType).not.toHaveBeenCalled();
            expect(store.isAssigningWorkflow()).toBe(false);
        });

        it('should do nothing without a content type', () => {
            setup({ ...NEW_UNASSIGNED, contentType: null });

            store.assignWorkflowsToContentType([SYSTEM.id]);

            expect(dotContentTypeService.getContentType).not.toHaveBeenCalled();
            expect(dotContentTypeService.updateContentType).not.toHaveBeenCalled();
            expect(store.isAssigningWorkflow()).toBe(false);
        });

        it('should report a failed fetch of the raw content type and stay in assign', () => {
            const error = new HttpErrorResponse({ status: 500 });
            dotContentTypeService.getContentType.mockReturnValue(throwError(() => error));
            setup(NEW_UNASSIGNED);

            store.assignWorkflowsToContentType([SYSTEM.id]);

            expect(dotHttpErrorManagerService.handle).toHaveBeenCalledWith(error);
            expect(dotContentTypeService.updateContentType).not.toHaveBeenCalled();
            expect(store.workflowSelectionState()).toBe('assign');
            expect(store.workflowAssign.denied()).toBe(false);
            expect(store.isAssigningWorkflow()).toBe(false);
        });

        it('should switch to assign-denied on a 403, without a toast or a reload', () => {
            dotContentTypeService.updateContentType.mockReturnValue(
                throwError(() => new HttpErrorResponse({ status: 403 }))
            );
            setup(NEW_UNASSIGNED);

            store.assignWorkflowsToContentType([SYSTEM.id]);

            expect(store.workflowSelectionState()).toBe('assign-denied');
            expect(store.isAssigningWorkflow()).toBe(false);
            expect(messageService.add).not.toHaveBeenCalled();
            expect(dotHttpErrorManagerService.handle).not.toHaveBeenCalled();
            expect(workflowActionService.getDefaultActions).not.toHaveBeenCalled();
        });

        it('should report any other error and stay in assign', () => {
            const error = new HttpErrorResponse({ status: 400 });
            dotContentTypeService.updateContentType.mockReturnValue(throwError(() => error));
            setup(NEW_UNASSIGNED);

            store.assignWorkflowsToContentType([SYSTEM.id]);

            expect(dotHttpErrorManagerService.handle).toHaveBeenCalledWith(error);
            expect(store.workflowSelectionState()).toBe('assign');
            expect(store.workflowAssign.denied()).toBe(false);
            expect(store.isAssigningWorkflow()).toBe(false);
        });

        // The save went through, so the type has schemes now even though its actions could not
        // be reloaded: the editor must not offer to assign again (review r1 #3).
        it('should follow the saved type when only the reload fails', () => {
            const error = new HttpErrorResponse({ status: 500 });
            workflowActionService.getDefaultActions.mockReturnValue(throwError(() => error));
            setup(NEW_UNASSIGNED);

            store.assignWorkflowsToContentType([SYSTEM.id]);

            expect(store.contentType()?.workflows).toEqual([SYSTEM]);
            expect(store.workflowSelectionState()).toBe('no-actions');
            expect(store.workflowAssign.denied()).toBe(false);
            expect(store.isAssigningWorkflow()).toBe(false);
            expect(dotHttpErrorManagerService.handle).toHaveBeenCalledTimes(1);
            expect(dotHttpErrorManagerService.handle).toHaveBeenCalledWith(error);
            expect(messageService.add).toHaveBeenCalledWith(
                expect.objectContaining({ severity: 'success' })
            );
        });
    });
});
