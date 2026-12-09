import {
    patchState,
    signalStore,
    signalStoreFeature,
    withComputed,
    withMethods,
    withState
} from '@ngrx/signals';
import { createServiceFactory, SpectatorService, SpyObject } from '@openng/spectator/vitest';
import { NEVER } from 'rxjs';
import { expect, vi } from 'vitest';

import { computed, signal } from '@angular/core';

import {
    DotContentletService,
    DotHttpErrorManagerService,
    DotRenderMode
} from '@dotcms/data-access';
import {
    ComponentStatus,
    DotCMSContentlet,
    DotCMSContentletWorkflowActions,
    DotCMSContentType,
    DotCMSWorkflow,
    DotCMSWorkflowAction
} from '@dotcms/dotcms-models';
import { GlobalStore } from '@dotcms/store';

import { withWorkflowSelection } from './workflow-selection.feature';

import { EDIT_CONTENT_HOST } from '../../../services/host/edit-content-host.model';
import {
    MOCK_CONTENTLET_1_TAB,
    MOCK_CONTENTTYPE_1_TAB,
    MOCK_WORKFLOW_DATA
} from '../../../utils/edit-content.mock';
import { parseActionsByScheme, parseWorkflows } from '../../../utils/workflows.utils';
import { initialRootState } from '../../edit-content.store';
import { EditContentState } from '../../edit-content.store.model';
import { withLock } from '../lock/lock.feature';

/** The state the workflow area of the Actions tab shows, and switching schemes (#38648). */
describe('WorkflowSelectionFeature', () => {
    let spectator: SpectatorService<InstanceType<typeof TestStore>>;
    let store: InstanceType<typeof TestStore>;
    let dotContentletService: SpyObject<DotContentletService>;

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
    const SCHEMES = parseWorkflows(WORKFLOW_DATA);
    const ONE_SCHEME = parseWorkflows([WORKFLOW_DATA[0]]);

    /**
     * The root state plus what the features under test need from others: `isLoadingOrSaving`
     * for withLock.
     */
    const withLockInputs = () =>
        signalStoreFeature(
            withState<EditContentState>(initialRootState),
            withComputed((store) => ({
                isLoadingOrSaving: computed(
                    () =>
                        store.contentStatus() === ComponentStatus.LOADING ||
                        store.contentStatus() === ComponentStatus.SAVING
                )
            }))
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
        mocks: [DotContentletService, DotHttpErrorManagerService],
        providers: [
            {
                provide: EDIT_CONTENT_HOST,
                useValue: { reportLockChanged: vi.fn() }
            },
            // withLock reads the logged user; none is needed here.
            { provide: GlobalStore, useValue: { loggedUser: signal(null) } }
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
        contentStatus: ComponentStatus.LOADED,
        editMode: 'create',
        contentlet: null,
        contentType: RENDERED_TYPE,
        schemesById: {},
        schemeId: null,
        actionsByScheme: {}
    };

    /** Existing content on a scheme with actions. */
    const EXISTING_OK: Partial<EditContentState> = {
        contentStatus: ComponentStatus.LOADED,
        editMode: 'edit',
        hasWorkflowStep: true,
        contentlet: MOCK_CONTENTLET_1_TAB as DotCMSContentlet,
        contentType: MOCK_CONTENTTYPE_1_TAB,
        schemesById: ONE_SCHEME,
        schemeId: SYSTEM.id,
        actionsByScheme: parseActionsByScheme([WORKFLOW_DATA[0].action])
    };

    beforeEach(() => {
        spectator = createStore();
        store = spectator.service;
        dotContentletService = spectator.inject(DotContentletService);
        dotContentletService.canLock.mockReturnValue(NEVER);
    });

    describe('workflowAreaStatus', () => {
        it('should be loading while the editor loads', () => {
            setup({ ...NEW_UNASSIGNED, contentStatus: ComponentStatus.LOADING });

            expect(store.workflowAreaStatus()).toBe('loading');
        });

        it('should be loading while the lock permission of existing content is unknown', () => {
            setup({ ...EXISTING_OK, actionsByScheme: {} }, null);

            expect(store.workflowAreaStatus()).toBe('loading');
        });

        it('should be ok with a current scheme that has actions', () => {
            setup(EXISTING_OK);

            expect(store.workflowAreaStatus()).toBe('ok');
        });

        it('should stay ok on a historical version that shows actions', () => {
            setup({ ...EXISTING_OK, isViewingHistoricalVersion: true });

            expect(store.workflowAreaStatus()).toBe('ok');
        });

        it('should be none for read-only content', () => {
            // `_canlock` false and no action: what the backend answers a user with READ only.
            setup({ ...EXISTING_OK, contentType: RENDERED_TYPE, actionsByScheme: {} }, false);

            expect(store.workflowAreaStatus()).toBe('none');
        });

        it('should be none on a historical version without actions', () => {
            setup({
                ...EXISTING_OK,
                contentType: RENDERED_TYPE,
                actionsByScheme: {},
                isViewingHistoricalVersion: true
            });

            expect(store.workflowAreaStatus()).toBe('none');
        });

        it('should be none without a content type', () => {
            setup({ ...NEW_UNASSIGNED, contentType: null });

            expect(store.workflowAreaStatus()).toBe('none');
        });

        it('should be no-scheme when the content type has no scheme', () => {
            setup(NEW_UNASSIGNED);

            expect(store.workflowAreaStatus()).toBe('no-scheme');
        });

        it('should be no-scheme for existing content of a type with no scheme', () => {
            setup({
                ...EXISTING_OK,
                contentType: RENDERED_TYPE,
                schemesById: {},
                schemeId: null,
                actionsByScheme: {}
            });

            expect(store.workflowAreaStatus()).toBe('no-scheme');
        });

        it('should be no-scheme when the type has no workflows key at all', () => {
            // eslint-disable-next-line @typescript-eslint/no-unused-vars
            const { workflows: _workflows, ...withoutWorkflows } = RENDERED_TYPE;
            setup({ ...NEW_UNASSIGNED, contentType: withoutWorkflows as DotCMSContentType });

            expect(store.workflowAreaStatus()).toBe('no-scheme');
        });

        it('should be none for read-only content of a type with no scheme', () => {
            setup(
                {
                    ...EXISTING_OK,
                    contentType: RENDERED_TYPE,
                    schemesById: {},
                    schemeId: null,
                    actionsByScheme: {}
                },
                false
            );

            expect(store.workflowAreaStatus()).toBe('none');
        });

        it('should be none on a historical version of a type with no scheme', () => {
            setup({
                ...EXISTING_OK,
                contentType: RENDERED_TYPE,
                schemesById: {},
                schemeId: null,
                actionsByScheme: {},
                isViewingHistoricalVersion: true
            });

            expect(store.workflowAreaStatus()).toBe('none');
        });
    });

    describe('schemeOptions', () => {
        // Developer, 2026-12-01 (bug 2): sorted by name; the actions endpoint sends them in its
        // own order.
        it('should list the schemes by name, as value and label', () => {
            const [data] = MOCK_WORKFLOW_DATA;
            const entry = (id: string, name: string) => ({
                scheme: { ...data.scheme, id, name } as DotCMSWorkflow,
                actions: [],
                firstStep: data.firstStep
            });
            store.set({
                schemesById: {
                    system: entry('system', 'System Workflow'),
                    blogs: entry('blogs', 'Blogs'),
                    reload: entry('reload', 'Reload Test Workflow')
                }
            });

            expect(store.schemeOptions()).toEqual([
                { value: 'blogs', label: 'Blogs' },
                { value: 'reload', label: 'Reload Test Workflow' },
                { value: 'system', label: 'System Workflow' }
            ]);
        });
    });

    describe('workflowAreaStatus with schemes assigned', () => {
        it('should be select with no current scheme and two or more usable ones', () => {
            setup({
                ...NEW_UNASSIGNED,
                contentType: { ...RENDERED_TYPE, workflows: [SYSTEM, BLOGS] },
                schemesById: SCHEMES
            });

            expect(store.workflowAreaStatus()).toBe('select');
        });

        it('should be no-actions when the assigned schemes offer no action', () => {
            setup({ ...NEW_UNASSIGNED, contentType: { ...RENDERED_TYPE, workflows: [SYSTEM] } });

            expect(store.workflowAreaStatus()).toBe('no-actions');
        });

        it('should be no-actions when the only assigned scheme is archived', () => {
            setup({ ...NEW_UNASSIGNED, contentType: { ...RENDERED_TYPE, workflows: [ARCHIVED] } });

            expect(store.workflowAreaStatus()).toBe('no-actions');
        });

        it('should be no-actions when the current scheme has no action in this step', () => {
            setup({ ...EXISTING_OK, actionsByScheme: {} });

            expect(store.workflowAreaStatus()).toBe('no-actions');
        });
    });

    /** Developer review 2026-12-01 (AC-010, Q3): the old pencil's rule. */
    describe('canSwitchScheme', () => {
        /** New content on one of two schemes, with actions: switching is allowed. */
        const NEW_ON_ONE_OF_TWO: Partial<EditContentState> = {
            ...NEW_UNASSIGNED,
            contentType: { ...RENDERED_TYPE, workflows: [SYSTEM, BLOGS] },
            schemesById: SCHEMES,
            schemeId: SYSTEM.id,
            actionsByScheme: parseActionsByScheme([WORKFLOW_DATA[0].action])
        };

        it('should allow switching on new content of a type with two or more schemes', () => {
            setup(NEW_ON_ONE_OF_TWO);

            expect(store.workflowAreaStatus()).toBe('ok');
            expect(store.canSwitchScheme()).toBe(true);
        });

        it('should allow switching on reset content (not in a workflow step)', () => {
            setup({
                ...NEW_ON_ONE_OF_TWO,
                editMode: 'edit',
                hasWorkflowStep: false,
                contentlet: MOCK_CONTENTLET_1_TAB as DotCMSContentlet
            });

            expect(store.canSwitchScheme()).toBe(true);
        });

        // Developer, 2026-12-01 (qa r4): a translation copy isn't saved yet, like new content.
        it('should allow switching on a translation copy', () => {
            setup({
                ...NEW_ON_ONE_OF_TWO,
                editMode: 'translate',
                contentlet: { ...MOCK_CONTENTLET_1_TAB, inode: '' } as DotCMSContentlet
            });

            expect(store.canSwitchScheme()).toBe(true);
        });

        it('should not allow switching with a single scheme', () => {
            setup({ ...NEW_ON_ONE_OF_TWO, schemesById: ONE_SCHEME });

            expect(store.canSwitchScheme()).toBe(false);
        });

        it('should not allow switching on content already in a workflow step', () => {
            setup({
                ...NEW_ON_ONE_OF_TWO,
                editMode: 'edit',
                hasWorkflowStep: true,
                contentlet: MOCK_CONTENTLET_1_TAB as DotCMSContentlet
            });

            expect(store.canSwitchScheme()).toBe(false);
        });

        it('should not allow switching when the scheme has a reset action', () => {
            setup({
                ...NEW_ON_ONE_OF_TWO,
                actionsByScheme: parseActionsByScheme([
                    {
                        ...WORKFLOW_DATA[0].action,
                        hasResetActionlet: true,
                        showOn: [DotRenderMode.EDITING]
                    } as DotCMSWorkflowAction
                ])
            });

            expect(store.resetAction()?.hasResetActionlet).toBe(true);

            expect(store.canSwitchScheme()).toBe(false);
        });

        it('should not allow switching on read-only content', () => {
            // Read-only: `_canlock` false and no EDITING action, what a READ-only user gets.
            setup(
                {
                    ...NEW_ON_ONE_OF_TWO,
                    editMode: 'edit',
                    hasWorkflowStep: false,
                    contentlet: MOCK_CONTENTLET_1_TAB as DotCMSContentlet,
                    actionsByScheme: {}
                },
                false
            );

            expect(store.isReadOnly()).toBe(true);
            expect(store.canSwitchScheme()).toBe(false);
        });

        it('should not allow switching before a scheme is picked', () => {
            setup({ ...NEW_ON_ONE_OF_TWO, schemeId: null, actionsByScheme: {} });

            expect(store.workflowAreaStatus()).toBe('select');
            expect(store.canSwitchScheme()).toBe(false);
        });
    });
});
