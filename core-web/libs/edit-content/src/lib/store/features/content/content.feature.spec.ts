/* eslint-disable @typescript-eslint/no-explicit-any */

import {
    patchState,
    signalStore,
    signalStoreFeature,
    type,
    withComputed,
    withState
} from '@ngrx/signals';
import {
    createServiceFactory,
    mockProvider,
    SpectatorService,
    SpyObject
} from '@openng/spectator/vitest';
import { NEVER, of, throwError } from 'rxjs';
import { afterEach, vi } from 'vitest';

import { HttpErrorResponse, provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { computed } from '@angular/core';
import { fakeAsync, tick } from '@angular/core/testing';
import { Router } from '@angular/router';

import {
    DotContentTypeService,
    DotHttpErrorManagerService,
    DotMessageService,
    DotSiteService,
    DotSystemConfigService,
    DotWorkflowsActionsService,
    DotWorkflowService
} from '@dotcms/data-access';
import {
    ComponentStatus,
    DotCMSContentlet,
    DotCMSContentletWorkflowActions,
    DotCMSContentType,
    DotCMSContentTypeLayoutRow,
    DotCMSWorkflowAction,
    DotCMSWorkflowStatus,
    FeaturedFlags
} from '@dotcms/dotcms-models';
import {
    DOT_SYSTEM_CONFIG_SERVICE_MOCK,
    MOCK_SINGLE_WORKFLOW_ACTIONS
} from '@dotcms/utils-testing';

import { withContent } from './content.feature';

import { RememberedTab } from '../../../models/dot-edit-content.model';
import { EDIT_CONTENT_NAVIGATION_OVERRIDE } from '../../../models/edit-content-navigation-override';
import { DotEditContentService } from '../../../services/dot-edit-content.service';
import { EDIT_CONTENT_HOST } from '../../../services/host/edit-content-host.model';
import { MOCK_WORKFLOW_DATA, MOCK_WORKFLOW_STATUS } from '../../../utils/edit-content.mock';
import { CONTENT_TYPE_MOCK, TAB_DIVIDER_MOCK, TAB_SINGLE_ROW_MOCK } from '../../../utils/mocks';
import {
    parseActionsByScheme,
    parseWorkflows,
    rememberWorkflowScheme
} from '../../../utils/workflows.utils';
import { initialRootState } from '../../edit-content.store';
import { EditContentState } from '../../edit-content.store.model';

/** Two schemes (System Workflow, Blogs), typed as the API returns them. */
const TWO_SCHEME_ACTIONS: DotCMSContentletWorkflowActions[] = MOCK_WORKFLOW_DATA.map((data) => ({
    ...data,
    action: { ...data.action, owner: undefined, metadata: undefined }
}));
const [SYSTEM_ACTIONS, BLOGS_ACTIONS] = TWO_SCHEME_ACTIONS;

/** withUI's `isSidebarOpen`, which `isEditorReady` reads: the item's override, else the saved one. */
const withSidebarOpen = () =>
    signalStoreFeature(
        { state: type<EditContentState>() },
        withComputed(({ sidebarOpenOverride, uiState }) => ({
            isSidebarOpen: computed(() => sidebarOpenOverride() ?? uiState().isSidebarOpen)
        }))
    );

describe('ContentFeature', () => {
    let spectator: SpectatorService<any>;

    let store: any;
    let contentTypeService: SpyObject<DotContentTypeService>;
    let dotEditContentService: SpyObject<DotEditContentService>;
    let workflowActionService: SpyObject<DotWorkflowsActionsService>;
    let workflowService: SpyObject<DotWorkflowService>;
    let router: SpyObject<Router>;
    let dotMessageService: SpyObject<DotMessageService>;

    // Chrome/navigation concerns are delegated to the EditContentHost port.
    // In full-screen the RouterEditContentHost fulfils these; here we assert
    // the feature states the intent (title/breadcrumb) against the port.
    const mockHost = {
        setContentTitle: vi.fn(),
        addBreadcrumb: vi.fn(),
        goToSavedContent: vi.fn(),
        leaveDeletedContent: vi.fn(),
        goToRestoredVersion: vi.fn()
    };

    const createStore = createServiceFactory({
        service: signalStore(
            withState({ ...initialRootState, ...initialRootState }),
            withSidebarOpen(),
            withContent()
        ),
        mocks: [
            DotContentTypeService,
            DotEditContentService,
            DotHttpErrorManagerService,
            DotWorkflowsActionsService,
            DotWorkflowService,
            DotMessageService
        ],
        providers: [
            mockProvider(Router, {
                navigate: vi.fn().mockReturnValue(Promise.resolve(true)),
                url: '/test-url',
                events: of()
            }),
            mockProvider(DotSiteService),
            mockProvider(DotSystemConfigService, DOT_SYSTEM_CONFIG_SERVICE_MOCK),
            { provide: EDIT_CONTENT_HOST, useValue: mockHost },
            provideHttpClient(),
            provideHttpClientTesting()
        ]
    });

    beforeEach(() => {
        Object.values(mockHost).forEach((fn) => fn.mockClear());
        spectator = createStore();
        store = spectator.service;
        contentTypeService = spectator.inject(DotContentTypeService);
        dotEditContentService = spectator.inject(DotEditContentService);
        workflowActionService = spectator.inject(DotWorkflowsActionsService);
        workflowService = spectator.inject(DotWorkflowService);
        router = spectator.inject(Router);
        dotMessageService = spectator.inject(DotMessageService);

        dotMessageService.get.mockImplementation((key) => {
            const messages = {
                New: 'New',
                'dotcms.content.management.platform.title': 'DotCMS'
            };

            return messages[key] || key;
        });
    });

    describe('computed properties', () => {
        it('should return isNew as true when no contentlet exists', () => {
            expect(store.isNew()).toBe(true);
        });

        it('should return isNew as false when contentlet exists', fakeAsync(() => {
            const mockContentlet = {
                inode: '123',
                contentType: 'testContentType'
            } as DotCMSContentlet;

            dotEditContentService.getContentById.mockReturnValue(of(mockContentlet));
            contentTypeService.getContentTypeWithRender.mockReturnValue(of(CONTENT_TYPE_MOCK));
            workflowActionService.getByInode.mockReturnValue(of([]));
            workflowActionService.getWorkFlowActions.mockReturnValue(of([]));
            workflowService.getWorkflowStatus.mockReturnValue(of(MOCK_WORKFLOW_STATUS));

            store.initializeExistingContent('123');
            tick();

            expect(store.isNew()).toBe(false);
        }));

        it('should return correct computed values for new content', fakeAsync(() => {
            contentTypeService.getContentTypeWithRender.mockReturnValue(of(CONTENT_TYPE_MOCK));
            workflowActionService.getDefaultActions.mockReturnValue(
                of(MOCK_SINGLE_WORKFLOW_ACTIONS)
            );

            store.initializeNewContent('testContentType');
            tick();

            const parsedSchemes = parseWorkflows(MOCK_SINGLE_WORKFLOW_ACTIONS);
            expect(store.schemesById()).toEqual(parsedSchemes);
            expect(store.schemeId()).toBe(MOCK_SINGLE_WORKFLOW_ACTIONS[0].scheme.id);
            // New content starts on the selected scheme's first step, with no task
            expect(store.workflowStep()).toEqual(MOCK_SINGLE_WORKFLOW_ACTIONS[0].firstStep);
            expect(store.workflowTask()).toBeNull();
        }));

        // #36883: this is the seeding point the reported bug takes — a single-scheme content
        // type auto-selects its scheme here and seeds `actionsByScheme` straight from the
        // default-actions payload. The missing `actionInputs` is fixed in
        // DotWorkflowsActionsService (which is mocked here), so this asserts the remaining half:
        // that the store's reshape carries the array through instead of dropping it.
        it('should carry actionInputs through into actionsByScheme for new content', fakeAsync(() => {
            const commentableActions = [
                {
                    ...MOCK_SINGLE_WORKFLOW_ACTIONS[0],
                    action: {
                        ...MOCK_SINGLE_WORKFLOW_ACTIONS[0].action,
                        commentable: true,
                        actionInputs: [{ id: 'commentable', body: {} }]
                    }
                }
            ];
            contentTypeService.getContentTypeWithRender.mockReturnValue(of(CONTENT_TYPE_MOCK));
            workflowActionService.getDefaultActions.mockReturnValue(of(commentableActions));

            store.initializeNewContent('testContentType');
            tick();

            const schemeId = commentableActions[0].scheme.id;
            expect(store.schemeId()).toBe(schemeId);
            expect(store.actionsByScheme()[schemeId][0].actionInputs).toEqual([
                { id: 'commentable', body: {} }
            ]);
        }));

        it('should return correct computed values for existing content', fakeAsync(() => {
            const mockContentlet = {
                inode: '123',
                contentType: 'testContentType'
            } as DotCMSContentlet;

            const expectedActions = [
                {
                    actionInputs: [],
                    assignable: false,
                    commentable: false,
                    condition: '',
                    icon: 'workflowIcon',
                    id: 'ceca71a0-deee-4999-bd47-b01baa1bcfc8',
                    metadata: null,
                    name: 'Save',
                    nextAssign: '654b0931-1027-41f7-ad4d-173115ed8ec1',
                    nextStep: 'ee24a4cb-2d15-4c98-b1bd-6327126451f3',
                    nextStepCurrentStep: false,
                    order: 0,
                    owner: null,
                    roleHierarchyForAssign: false,
                    schemeId: 'd61a59e1-a49c-46f2-a929-db2b4bfa88b2',
                    showOn: ['NEW', 'EDITING', 'LOCKED', 'PUBLISHED', 'UNPUBLISHED']
                }
            ];

            dotEditContentService.getContentById.mockReturnValue(of(mockContentlet));
            contentTypeService.getContentTypeWithRender.mockReturnValue(of(CONTENT_TYPE_MOCK));
            workflowActionService.getByInode.mockReturnValue(of(expectedActions));
            workflowActionService.getWorkFlowActions.mockReturnValue(
                of(MOCK_SINGLE_WORKFLOW_ACTIONS)
            );
            workflowService.getWorkflowStatus.mockReturnValue(of(MOCK_WORKFLOW_STATUS));

            store.initializeExistingContent('123');

            tick();

            // Verify all the expected values
            expect(store.contentlet()).toEqual(mockContentlet);
            expect(store.contentType()).toEqual(CONTENT_TYPE_MOCK);
            expect(store.actionsByScheme()).toEqual(parseActionsByScheme(expectedActions));
            expect(store.schemesById()).toEqual(parseWorkflows(MOCK_SINGLE_WORKFLOW_ACTIONS));
        }));

        it('should return isLoaded as true when state is LOADED', fakeAsync(() => {
            contentTypeService.getContentTypeWithRender.mockReturnValue(of(CONTENT_TYPE_MOCK));
            workflowActionService.getDefaultActions.mockReturnValue(
                of(MOCK_SINGLE_WORKFLOW_ACTIONS)
            );

            store.initializeNewContent('testContentType');
            tick();

            expect(store.isLoaded()).toBe(true);
        }));

        it('should set the error state when the content type fails to load', fakeAsync(() => {
            const mockError = new HttpErrorResponse({ status: 404 });
            workflowActionService.getDefaultActions.mockReturnValue(
                of(MOCK_SINGLE_WORKFLOW_ACTIONS)
            );
            contentTypeService.getContentTypeWithRender.mockReturnValue(
                throwError(() => mockError)
            );

            store.initializeNewContent('testContentType');
            tick();

            expect(store.contentStatus()).toBe(ComponentStatus.ERROR);
        }));

        it('should return isContentEditor2Enabled based on content type metadata', fakeAsync(() => {
            // Test when feature flag is false
            const contentTypeWithoutEditor = {
                ...CONTENT_TYPE_MOCK,
                metadata: {
                    [FeaturedFlags.FEATURE_FLAG_CONTENT_EDITOR2_ENABLED]: false
                }
            };

            contentTypeService.getContentTypeWithRender.mockReturnValue(
                of(contentTypeWithoutEditor)
            );
            workflowActionService.getDefaultActions.mockReturnValue(
                of(MOCK_SINGLE_WORKFLOW_ACTIONS)
            );

            store.initializeNewContent('testContentType');
            tick();

            expect(store.isContentEditor2Enabled()).toBe(false);

            // Test when feature flag is true
            const contentTypeWithEditor = {
                ...CONTENT_TYPE_MOCK,
                metadata: {
                    [FeaturedFlags.FEATURE_FLAG_CONTENT_EDITOR2_ENABLED]: true
                }
            };

            contentTypeService.getContentTypeWithRender.mockReturnValue(of(contentTypeWithEditor));
            workflowActionService.getDefaultActions.mockReturnValue(
                of(MOCK_SINGLE_WORKFLOW_ACTIONS)
            );

            store.initializeNewContent('testContentType');
            tick();

            expect(store.isContentEditor2Enabled()).toBe(true);
        }));
    });

    describe('isEditorReady', () => {
        it('should stay false while the lock permission of an existing content is unknown', () => {
            patchState(store, {
                contentStatus: ComponentStatus.LOADED,
                contentlet: { inode: 'inode-1', identifier: 'id-1' } as DotCMSContentlet,
                uiState: { ...store.uiState(), isSidebarOpen: false },
                canLock: null
            });

            expect(store.isEditorReady()).toBe(false);

            patchState(store, { canLock: true });

            expect(store.isEditorReady()).toBe(true);
        });
    });

    // A sidebar opened only for this item (content locked by someone else) loads its sections,
    // so the editor waits for them as it does for a sidebar the user keeps open (#38655).
    describe('isEditorReady with the sidebar open only for this item', () => {
        it('should wait for reference pages and activities', () => {
            patchState(store, {
                contentStatus: ComponentStatus.LOADED,
                contentlet: { inode: 'inode-1', identifier: 'id-1' } as DotCMSContentlet,
                uiState: { ...store.uiState(), isSidebarOpen: false },
                sidebarOpenOverride: true,
                canLock: false,
                information: { status: ComponentStatus.LOADING, error: null, relatedContent: '0' },
                activitiesStatus: { status: ComponentStatus.LOADING, error: null }
            });

            expect(store.isEditorReady()).toBe(false);

            patchState(store, {
                information: { status: ComponentStatus.LOADED, error: null, relatedContent: '0' },
                activitiesStatus: { status: ComponentStatus.LOADED, error: null }
            });

            expect(store.isEditorReady()).toBe(true);
        });
    });

    describe('initializeNewContent', () => {
        beforeEach(() => {
            contentTypeService.getContentTypeWithRender.mockReturnValue(of(CONTENT_TYPE_MOCK));
            workflowActionService.getDefaultActions.mockReturnValue(
                of(MOCK_SINGLE_WORKFLOW_ACTIONS)
            );
            workflowService.getWorkflowStatus.mockReturnValue(of(MOCK_WORKFLOW_STATUS));
            workflowActionService.getWorkFlowActions.mockReturnValue(
                of(MOCK_SINGLE_WORKFLOW_ACTIONS)
            );
            workflowActionService.getByInode.mockReturnValue(of([]));
        });

        // New content has no lock, so a sidebar opened only for the previous item is forgotten.
        it('should forget a sidebar opened only for the previous item', fakeAsync(() => {
            patchState(store, { sidebarOpenOverride: true });

            store.initializeNewContent('testContentType');
            tick();

            expect(store.sidebarOpenOverride()).toBe(null);
        }));

        // New content is not a translation being created.
        it('should reset translationMode left by a translation', fakeAsync(() => {
            patchState(store, { translationMode: 'manual' });

            store.initializeNewContent('testContentType');
            tick();

            expect(store.translationMode()).toBeNull();
        }));

        it('should initialize new content successfully', fakeAsync(() => {
            store.initializeNewContent('testContentType');
            tick();

            expect(contentTypeService.getContentTypeWithRender).toHaveBeenCalledWith(
                'testContentType'
            );
            expect(workflowActionService.getDefaultActions).toHaveBeenCalledWith('testContentType');
            // The assigned schemes come with the content type: no extra request (#38648).
            expect(workflowService.getSchemaContentType).not.toHaveBeenCalled();

            const parsedSchemes = parseWorkflows(MOCK_SINGLE_WORKFLOW_ACTIONS);

            expect(store.contentType()).toEqual(CONTENT_TYPE_MOCK);
            expect(store.contentStatus()).toBe(ComponentStatus.LOADED);
            expect(store.schemesById()).toEqual(parsedSchemes);
            expect(store.schemeId()).toBe(MOCK_SINGLE_WORKFLOW_ACTIONS[0].scheme.id);
        }));

        // Developer review 2026-12-01 (AC-011): a remembered scheme is pre-selected.
        describe('with two or more schemes', () => {
            beforeEach(() => {
                localStorage.clear();
                workflowActionService.getDefaultActions.mockReturnValue(of(TWO_SCHEME_ACTIONS));
            });

            afterEach(() => localStorage.clear());

            it('should pre-select the scheme remembered for the content type', fakeAsync(() => {
                rememberWorkflowScheme(CONTENT_TYPE_MOCK.id, BLOGS_ACTIONS.scheme.id);

                store.initializeNewContent('testContentType');
                tick();

                expect(store.schemeId()).toBe(BLOGS_ACTIONS.scheme.id);
                expect(store.actionsByScheme()).toEqual(
                    parseActionsByScheme([BLOGS_ACTIONS.action])
                );
            }));

            it('should select nothing when no scheme was remembered', fakeAsync(() => {
                store.initializeNewContent('testContentType');
                tick();

                expect(store.schemeId()).toBeNull();
                expect(store.actionsByScheme()).toEqual({});
            }));
        });

        it('should set the title and breadcrumb via the host for new content', fakeAsync(() => {
            store.initializeNewContent('testContentType');
            tick();

            expect(dotMessageService.get).toHaveBeenCalledWith('New');
            // The feature passes the raw label; the host appends any platform suffix.
            expect(mockHost.setContentTitle).toHaveBeenCalledWith('New Test');
            expect(mockHost.addBreadcrumb).toHaveBeenCalledWith({
                label: 'New Test',
                url: '/dotAdmin/#/content/new/Test'
            });
        }));

        it('should reset hiddenFields immediately when initializing new content', fakeAsync(() => {
            contentTypeService.getContentTypeWithRender.mockReturnValue(NEVER);
            patchState(store, { hiddenFields: { field1: true, field2: true } });

            store.initializeNewContent('testContentType');

            expect(store.hiddenFields()).toEqual({});
            expect(store.contentStatus()).toBe(ComponentStatus.LOADING);

            tick();
        }));

        it('should handle error when initializing new content', fakeAsync(() => {
            const mockError = new HttpErrorResponse({ status: 404 });
            contentTypeService.getContentTypeWithRender.mockReturnValue(
                throwError(() => mockError)
            );

            store.initializeNewContent('testContentType');
            tick();

            expect(store.contentStatus()).toBe(ComponentStatus.ERROR);
        }));
    });

    describe('initializeExistingContent', () => {
        const testInode = '123-test-inode';
        const mockContentlet = {
            inode: testInode,
            contentType: 'testContentType',
            title: 'Test Content Title'
        } as DotCMSContentlet;

        const mockActions = [{ id: '1', name: 'Test Action' }] as DotCMSWorkflowAction[];

        beforeEach(() => {
            dotEditContentService.getContentById.mockReturnValue(of(mockContentlet));
            contentTypeService.getContentTypeWithRender.mockReturnValue(of(CONTENT_TYPE_MOCK));
            workflowActionService.getByInode.mockReturnValue(of(mockActions));
            workflowActionService.getWorkFlowActions.mockReturnValue(
                of(MOCK_SINGLE_WORKFLOW_ACTIONS)
            );
            workflowService.getWorkflowStatus.mockReturnValue(of(MOCK_WORKFLOW_STATUS));
        });

        // Loaded content is saved, so it is not a translation being created.
        it('should reset translationMode left by a translation', fakeAsync(() => {
            patchState(store, { translationMode: 'populate' });

            store.initializeExistingContent({ inode: '123' });
            tick();

            expect(store.translationMode()).toBeNull();
        }));

        it('should initialize existing content successfully', fakeAsync(() => {
            store.initializeExistingContent({ inode: '123' });
            tick();

            expect(store.contentlet()).toEqual(mockContentlet);
            expect(store.contentType()).toEqual(CONTENT_TYPE_MOCK);
            expect(store.actionsByScheme()).toEqual(parseActionsByScheme(mockActions));
            expect(store.contentStatus()).toBe(ComponentStatus.LOADED);
            // The assigned schemes come with the content type: no extra request (#38648).
            expect(workflowService.getSchemaContentType).not.toHaveBeenCalled();
        }));

        // The sidebar opened only for content locked by someone else belongs to that item: a
        // different item goes back to the saved preference, while a save (same identifier, new
        // inode) keeps it, so a sidebar the author closed stays closed (#38655).
        describe('the sidebar opened only for one item', () => {
            it('is forgotten when a different item loads', fakeAsync(() => {
                patchState(store, {
                    contentlet: { inode: 'old', identifier: 'other-id' } as DotCMSContentlet,
                    sidebarOpenOverride: true
                });
                dotEditContentService.getContentById.mockReturnValue(
                    of({ ...mockContentlet, identifier: 'id-1' })
                );

                store.initializeExistingContent({ inode: '123' });
                tick();

                expect(store.sidebarOpenOverride()).toBe(null);
            }));

            it('is kept when the same item reloads on a new inode (a save)', fakeAsync(() => {
                patchState(store, {
                    contentlet: { inode: 'old', identifier: 'id-1' } as DotCMSContentlet,
                    sidebarOpenOverride: false
                });
                dotEditContentService.getContentById.mockReturnValue(
                    of({ ...mockContentlet, identifier: 'id-1' })
                );

                store.initializeExistingContent({ inode: '123' });
                tick();

                expect(store.sidebarOpenOverride()).toBe(false);
            }));
        });

        it('should forget the previous lock permission when the new content lands', fakeAsync(() => {
            // Otherwise the new item renders with the previous item's permission until its
            // own _canlock answers (#38724 R4).
            patchState(store, { canLock: true });

            store.initializeExistingContent({ inode: '123' });
            tick();

            expect(store.contentlet()).toEqual(mockContentlet);
            expect(store.canLock()).toBeNull();
        }));

        it('should keep the previous lock permission while the new content is loading', fakeAsync(() => {
            // The previous item is still the one on screen until the new one lands.
            dotEditContentService.getContentById.mockReturnValue(NEVER);
            patchState(store, { canLock: true });

            store.initializeExistingContent({ inode: '123' });

            expect(store.canLock()).toBe(true);
            tick();
        }));

        it('should keep the permission settled when an in-place reload fails (#38724 review)', fakeAsync(() => {
            // The previous contentlet stays, so its lock is never re-checked: resetting
            // canLock here left `isPermissionsSettled` false and the loader spinning forever.
            dotEditContentService.getContentById.mockReturnValue(
                throwError(() => new HttpErrorResponse({ status: 500 }))
            );
            patchState(store, {
                contentlet: { inode: 'previous', identifier: 'previous-id' } as DotCMSContentlet,
                canLock: true
            });

            store.initializeExistingContent({ inode: '123' });
            tick();

            expect(store.contentStatus()).toBe(ComponentStatus.ERROR);
            expect(store.canLock()).toBe(true);
        }));

        it('should reset hiddenFields immediately when initializing existing content', fakeAsync(() => {
            dotEditContentService.getContentById.mockReturnValue(NEVER);
            patchState(store, { hiddenFields: { field1: true, field2: true } });

            store.initializeExistingContent({ inode: '123' });

            expect(store.hiddenFields()).toEqual({});
            expect(store.contentStatus()).toBe(ComponentStatus.LOADING);

            tick();
        }));

        it('should set the title and breadcrumb via the host for existing content', fakeAsync(() => {
            store.initializeExistingContent({ inode: '123' });
            tick();

            expect(mockHost.setContentTitle).toHaveBeenCalledWith('Test Content Title');
            expect(mockHost.addBreadcrumb).toHaveBeenCalledWith({
                label: 'Test Content Title',
                url: `/dotAdmin/#/content/${testInode}`
            });
        }));

        it('should handle error when initializing existing content', fakeAsync(() => {
            const mockError = new HttpErrorResponse({ status: 404 });
            dotEditContentService.getContentById.mockReturnValue(throwError(() => mockError));

            store.initializeExistingContent({ inode: '123' });
            tick();
            expect(store.contentStatus()).toBe(ComponentStatus.ERROR);

            expect(router.navigate).toHaveBeenCalledWith(['/c/content']);
        }));

        it('should pass inode to getContentTypeWithRender for Velocity variable resolution', fakeAsync(() => {
            store.initializeExistingContent({ inode: testInode });
            tick();

            expect(contentTypeService.getContentTypeWithRender).toHaveBeenCalledWith(
                mockContentlet.contentType,
                testInode
            );
        }));

        it('should load content with no scheme or step as edit with no workflow step', fakeAsync(() => {
            const mockContentlet = {
                inode: '123',
                contentType: 'testContentType',
                title: 'Test Content Title'
            } as DotCMSContentlet;

            const workflowStatusWithoutScheme = {
                ...MOCK_WORKFLOW_STATUS,
                scheme: null,
                step: null
            };

            dotEditContentService.getContentById.mockReturnValue(of(mockContentlet));
            contentTypeService.getContentTypeWithRender.mockReturnValue(of(CONTENT_TYPE_MOCK));
            workflowActionService.getByInode.mockReturnValue(of([]));
            workflowActionService.getWorkFlowActions.mockReturnValue(
                of(MOCK_SINGLE_WORKFLOW_ACTIONS)
            );
            workflowService.getWorkflowStatus.mockReturnValue(of(workflowStatusWithoutScheme));

            store.initializeExistingContent({ inode: '123' });
            tick();

            expect(store.editMode()).toBe('edit');
            expect(store.hasWorkflowStep()).toBe(false);
        }));

        // Developer review 2026-12-01 (AC-011): only content not in a step uses the remembered scheme.
        describe('with two or more schemes and a remembered one', () => {
            beforeEach(() => {
                localStorage.clear();
                rememberWorkflowScheme(CONTENT_TYPE_MOCK.id, BLOGS_ACTIONS.scheme.id);
                workflowActionService.getWorkFlowActions.mockReturnValue(of(TWO_SCHEME_ACTIONS));
            });

            afterEach(() => localStorage.clear());

            it('should pre-select it, with its first step, for reset content', fakeAsync(() => {
                // The API answers `null` scheme and step for content outside any workflow; the
                // model types them as always present.
                const statusWithoutScheme = {
                    ...MOCK_WORKFLOW_STATUS,
                    scheme: null,
                    step: null
                } as unknown as DotCMSWorkflowStatus;
                workflowService.getWorkflowStatus.mockReturnValue(of(statusWithoutScheme));

                store.initializeExistingContent({ inode: '123' });
                tick();

                expect(store.editMode()).toBe('edit');
                expect(store.hasWorkflowStep()).toBe(false);
                expect(store.schemeId()).toBe(BLOGS_ACTIONS.scheme.id);
                expect(store.workflowStep()).toEqual(BLOGS_ACTIONS.firstStep);
            }));

            it('should keep the scheme of content already in a workflow step', fakeAsync(() => {
                workflowService.getWorkflowStatus.mockReturnValue(
                    of({ ...MOCK_WORKFLOW_STATUS, scheme: SYSTEM_ACTIONS.scheme })
                );

                store.initializeExistingContent({ inode: '123' });
                tick();

                expect(store.editMode()).toBe('edit');
                expect(store.hasWorkflowStep()).toBe(true);
                expect(store.schemeId()).toBe(SYSTEM_ACTIONS.scheme.id);
            }));
        });
    });

    // #38858 defect 6: the tab is remembered for the contentlet just closed only. Any other
    // contentlet, new content, or a remembered tab the content type no longer has opens tab 0.
    describe('the remembered tab', () => {
        const tabDivider = (name: string): DotCMSContentTypeLayoutRow => ({
            ...TAB_DIVIDER_MOCK,
            divider: { ...TAB_DIVIDER_MOCK.divider, id: `tab-${name}`, name }
        });
        // Tabs: Content (0), SEO (1), Advanced (2), Extra (3).
        const FOUR_TABS_TYPE: DotCMSContentType = {
            ...CONTENT_TYPE_MOCK,
            layout: [
                TAB_SINGLE_ROW_MOCK,
                tabDivider('SEO'),
                tabDivider('Advanced'),
                tabDivider('Extra')
            ]
        };
        // The same type after an admin removed the "Extra" tab.
        const THREE_TABS_TYPE: DotCMSContentType = {
            ...FOUR_TABS_TYPE,
            layout: FOUR_TABS_TYPE.layout.slice(0, 3)
        };

        const loadItem = (identifier: string, contentType = FOUR_TABS_TYPE) => {
            dotEditContentService.getContentById.mockReturnValue(
                of({
                    inode: `inode-${identifier}`,
                    identifier,
                    title: identifier
                } as DotCMSContentlet)
            );
            contentTypeService.getContentTypeWithRender.mockReturnValue(of(contentType));
            store.initializeExistingContent({ inode: `inode-${identifier}` });
            tick();
        };

        /** What sessionStorage holds when the editor reopens: a fresh store, `lastTab` saved. */
        const reopenWith = (lastTab: RememberedTab | null) =>
            patchState(store, {
                contentlet: null,
                activeTab: 0,
                uiState: { ...store.uiState(), lastTab }
            });

        beforeEach(() => {
            workflowActionService.getByInode.mockReturnValue(of([]));
            workflowActionService.getWorkFlowActions.mockReturnValue(
                of(MOCK_SINGLE_WORKFLOW_ACTIONS)
            );
            workflowActionService.getDefaultActions.mockReturnValue(
                of(MOCK_SINGLE_WORKFLOW_ACTIONS)
            );
            workflowService.getWorkflowStatus.mockReturnValue(of(MOCK_WORKFLOW_STATUS));
        });

        it('(a) reopens the contentlet just closed on the tab it was closed on', fakeAsync(() => {
            reopenWith({ identifier: 'first-blog', title: 'Extra', index: 3 });

            loadItem('first-blog');

            expect(store.activeTab()).toBe(3);
            expect(store.uiState().lastTab).toEqual({
                identifier: 'first-blog',
                title: 'Extra',
                index: 3
            });
        }));

        it('(a) follows the remembered tab by title when the tabs were reordered', fakeAsync(() => {
            reopenWith({ identifier: 'first-blog', title: 'Advanced', index: 1 });

            loadItem('first-blog');

            expect(store.activeTab()).toBe(2);
            expect(store.uiState().lastTab).toEqual({
                identifier: 'first-blog',
                title: 'Advanced',
                index: 2
            });
        }));

        it('(b) opens any other contentlet on the first tab', fakeAsync(() => {
            reopenWith({ identifier: 'first-blog', title: 'Extra', index: 3 });

            loadItem('second-blog');

            expect(store.activeTab()).toBe(0);
            expect(store.uiState().lastTab).toEqual({
                identifier: 'second-blog',
                title: 'Content',
                index: 0
            });
        }));

        it('(c) A on tab 3, then B opened and closed, then A: opens A on the first tab', fakeAsync(() => {
            reopenWith({ identifier: 'item-a', title: 'Extra', index: 3 });
            loadItem('item-a');
            expect(store.activeTab()).toBe(3);

            reopenWith(store.uiState().lastTab);
            loadItem('item-b');
            expect(store.activeTab()).toBe(0);

            reopenWith(store.uiState().lastTab);
            loadItem('item-a');

            expect(store.activeTab()).toBe(0);
        }));

        it('(d) opens the first tab and forgets a remembered tab the content type no longer has', fakeAsync(() => {
            reopenWith({ identifier: 'first-blog', title: 'Extra', index: 3 });

            loadItem('first-blog', THREE_TABS_TYPE);

            expect(store.activeTab()).toBe(0);
            expect(store.uiState().lastTab).toEqual({
                identifier: 'first-blog',
                title: 'Content',
                index: 0
            });
        }));

        it('keeps the tab when the same item reloads in place (a save or a Move)', fakeAsync(() => {
            loadItem('first-blog');
            patchState(store, { activeTab: 2 });

            loadItem('first-blog');

            expect(store.activeTab()).toBe(2);
            expect(store.uiState().lastTab).toEqual({
                identifier: 'first-blog',
                title: 'Advanced',
                index: 2
            });
        }));

        it('keeps the tab moved on new content when its first save reloads it', fakeAsync(() => {
            // The save patches the new identifier into the store before the reload lands.
            patchState(store, {
                contentlet: { inode: 'saved', identifier: 'new-item' } as DotCMSContentlet,
                activeTab: 1,
                uiState: { ...store.uiState(), lastTab: null }
            });

            loadItem('new-item');

            expect(store.activeTab()).toBe(1);
            expect(store.uiState().lastTab).toEqual({
                identifier: 'new-item',
                title: 'SEO',
                index: 1
            });
        }));

        it('(e) opens new content on the first tab and forgets the remembered tab', fakeAsync(() => {
            reopenWith({ identifier: 'first-blog', title: 'Extra', index: 3 });
            patchState(store, { activeTab: 3 });
            contentTypeService.getContentTypeWithRender.mockReturnValue(of(FOUR_TABS_TYPE));

            store.initializeNewContent('testContentType');
            tick();

            expect(store.activeTab()).toBe(0);
            expect(store.uiState().lastTab).toBe(null);
        }));
    });

    describe('disableContentEditor2', () => {
        const mockContentlet = {
            inode: '123',
            stInode: 'st-123',
            contentType: 'testContentType'
        } as any;

        beforeEach(() => {
            // Set up the store to have a contentlet
            patchState(store, { contentlet: mockContentlet });
        });

        it('should call updateContentType and navigate to legacy edit page on success', fakeAsync(() => {
            // Arrange
            const workflow1 = {
                archived: false,
                creationDate: new Date(),
                defaultScheme: false,
                description: 'desc',
                entryActionId: null,
                id: 'workflow-1',
                mandatory: false,
                modDate: new Date(),
                name: 'Workflow 1',
                system: false
            };
            const workflow2 = {
                archived: false,
                creationDate: new Date(),
                defaultScheme: false,
                description: 'desc2',
                entryActionId: null,
                id: 'workflow-2',
                mandatory: false,
                modDate: new Date(),
                name: 'Workflow 2',
                system: false
            };
            const contentType = {
                ...CONTENT_TYPE_MOCK,
                id: 'st-123',
                workflows: [workflow1, workflow2],
                metadata: { foo: 'bar', CONTENT_EDITOR2_ENABLED: true }
            };
            patchState(store, { contentType });
            contentTypeService.updateContentType.mockReturnValue(of(contentType));

            // Act
            store.disableContentEditor2();
            tick();

            // Assert
            expect(contentTypeService.updateContentType).toHaveBeenCalledWith('st-123', {
                ...contentType,
                metadata: {
                    ...contentType.metadata,
                    CONTENT_EDITOR2_ENABLED: false
                },
                workflow: contentType.workflows.map((w: any) => w.id)
            });
            expect(router.navigate).toHaveBeenCalledWith([`/c/content/`, '123']);
        }));
    });
});

/**
 * An opener can take over how the editor leaves for the legacy editor or after a load error
 * (#37759, FR-028, FR-029). Only Content Drive provides the override; without it the editor
 * navigates exactly as above. The override answers for the editor its opener opened, so it gets
 * what this editor was opened with, and declines for any other one.
 */
describe('ContentFeature - with a navigation override', () => {
    let spectator: SpectatorService<any>;
    let store: any;
    let contentTypeService: SpyObject<DotContentTypeService>;
    let dotEditContentService: SpyObject<DotEditContentService>;
    let router: SpyObject<Router>;

    const OPENED = { inode: 'opened-inode', contentTypeId: undefined };
    const override = { switchToLegacyEditor: vi.fn(), leaveOnLoadError: vi.fn() };
    const mockHost = {
        setContentTitle: vi.fn(),
        addBreadcrumb: vi.fn(),
        goToSavedContent: vi.fn(),
        leaveDeletedContent: vi.fn(),
        goToRestoredVersion: vi.fn(),
        resolveIdentity: vi.fn().mockReturnValue(OPENED)
    };

    const createStore = createServiceFactory({
        service: signalStore(withState({ ...initialRootState }), withSidebarOpen(), withContent()),
        mocks: [
            DotContentTypeService,
            DotEditContentService,
            DotHttpErrorManagerService,
            DotWorkflowsActionsService,
            DotWorkflowService,
            DotMessageService
        ],
        providers: [
            mockProvider(Router, {
                navigate: vi.fn().mockReturnValue(Promise.resolve(true)),
                url: '/test-url',
                events: of()
            }),
            mockProvider(DotSiteService),
            mockProvider(DotSystemConfigService, DOT_SYSTEM_CONFIG_SERVICE_MOCK),
            { provide: EDIT_CONTENT_HOST, useValue: mockHost },
            { provide: EDIT_CONTENT_NAVIGATION_OVERRIDE, useValue: override },
            provideHttpClient(),
            provideHttpClientTesting()
        ]
    });

    beforeEach(() => {
        override.switchToLegacyEditor.mockReset();
        override.leaveOnLoadError.mockReset();
        spectator = createStore();
        store = spectator.service;
        contentTypeService = spectator.inject(DotContentTypeService);
        dotEditContentService = spectator.inject(DotEditContentService);
        router = spectator.inject(Router);
        // The Router mock is created once with the factory, so its calls carry over between tests.
        router.navigate.mockClear();
    });

    describe('switch to the old editor', () => {
        const contentlet = { inode: '123', identifier: 'id-1' } as DotCMSContentlet;
        const contentType = { ...CONTENT_TYPE_MOCK, id: 'st-123', variable: 'Blog', workflows: [] };

        beforeEach(() => {
            patchState(store, { contentlet, contentType });
            contentTypeService.updateContentType.mockReturnValue(of(contentType));
        });

        it('lets the override reopen the content, with what the editor was opened with', fakeAsync(() => {
            override.switchToLegacyEditor.mockReturnValue(true);

            store.disableContentEditor2();
            tick();

            expect(override.switchToLegacyEditor).toHaveBeenCalledWith(OPENED, contentlet, 'Blog');
            expect(router.navigate).not.toHaveBeenCalled();
        }));

        it("navigates as main does when the override declines (another opener's editor)", fakeAsync(() => {
            override.switchToLegacyEditor.mockReturnValue(false);

            store.disableContentEditor2();
            tick();

            expect(router.navigate).toHaveBeenCalledWith([`/c/content/`, '123']);
        }));

        it('lets the override reopen a create that was never saved', fakeAsync(() => {
            override.switchToLegacyEditor.mockReturnValue(true);
            patchState(store, { contentlet: null });

            store.disableContentEditor2();
            tick();

            expect(override.switchToLegacyEditor).toHaveBeenCalledWith(OPENED, null, 'Blog');
            expect(router.navigate).not.toHaveBeenCalled();
        }));
    });

    describe('load error', () => {
        const error = new HttpErrorResponse({ status: 404 });

        beforeEach(() => {
            dotEditContentService.getContentById.mockReturnValue(throwError(() => error));
        });

        it('shows the standard error and lets the override close its editor', fakeAsync(() => {
            override.leaveOnLoadError.mockReturnValue(true);

            store.initializeExistingContent({ inode: '123' });
            tick();

            expect(spectator.inject(DotHttpErrorManagerService).handle).toHaveBeenCalledWith(error);
            expect(override.leaveOnLoadError).toHaveBeenCalledWith(OPENED);
            expect(router.navigate).not.toHaveBeenCalled();
        }));

        it("navigates as main does when the override declines (another opener's editor)", fakeAsync(() => {
            override.leaveOnLoadError.mockReturnValue(false);

            store.initializeExistingContent({ inode: '123' });
            tick();

            expect(router.navigate).toHaveBeenCalledWith(['/c/content']);
        }));
    });
});
