import {
    patchState,
    signalStore,
    signalStoreFeature,
    type,
    withComputed,
    withMethods,
    withState
} from '@ngrx/signals';
import { createServiceFactory, SpectatorService, SpyObject } from '@openng/spectator/vitest';
import { NEVER, of, Subject, throwError } from 'rxjs';
import { afterEach, expect, vi } from 'vitest';

import { HttpErrorResponse, provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { computed } from '@angular/core';
import { fakeAsync, flush, tick } from '@angular/core/testing';
import { Router } from '@angular/router';

import { MessageService } from 'primeng/api';

import {
    DOT_STORAGE,
    DotContentTypeService,
    DotHttpErrorManagerService,
    DotMessageService,
    DotSiteService,
    DotSystemConfigService,
    DotWorkflowActionsFireService,
    DotWorkflowsActionsService,
    DotWorkflowService,
    dotStorage
} from '@dotcms/data-access';
import {
    ComponentStatus,
    DotCMSContentlet,
    DotCMSContentType,
    DotCMSContentTypeLayoutRow,
    DotCMSWorkflowStatus,
    DotContentletDepths
} from '@dotcms/dotcms-models';
import { GlobalStore } from '@dotcms/store';

import { withWorkflow } from './workflow.feature';

import { ActionsByScheme } from '../../../models/dot-edit-content-field.type';
import { DotEditContentService } from '../../../services/dot-edit-content.service';
import { EDIT_CONTENT_HOST } from '../../../services/host/edit-content-host.model';
import {
    MOCK_CONTENTLET_1_TAB,
    MOCK_WORKFLOW_ACTIONS_NEW_ITEMNTTYPE_1_TAB,
    MOCK_WORKFLOW_DATA,
    MOCK_WORKFLOW_STATUS
} from '../../../utils/edit-content.mock';
import { transformFormDataFn } from '../../../utils/functions.util';
import { CONTENT_TYPE_MOCK, TAB_DIVIDER_MOCK, TAB_SINGLE_ROW_MOCK } from '../../../utils/mocks';
import {
    getRememberedWorkflowScheme,
    parseActionsByScheme,
    WORKFLOW_SCHEME_STORAGE_KEY
} from '../../../utils/workflows.utils';
import { initialRootState } from '../../edit-content.store';
import { EditContentState } from '../../edit-content.store.model';
import { withContent } from '../content/content.feature';
import { resolveTabOnLoad } from '../ui/remembered-tab';

type DeleteFlags = { hasDeleteActionlet?: boolean; hasDestroyActionlet?: boolean };

/**
 * What withUI gives the features below it: `isSidebarOpen` for the content feature, and `tabs`,
 * which the workflow feature reads to remember the tab a save leaves shown.
 */
const withUIStandIn = () =>
    signalStoreFeature(
        { state: type<EditContentState>() },
        withComputed(({ contentType, sidebarOpenOverride, isSidebarOpenSaved }) => ({
            isSidebarOpen: computed(() => sidebarOpenOverride() ?? isSidebarOpenSaved()),
            tabs: computed(() => transformFormDataFn(contentType()))
        }))
    );

/**
 * The workflow feature over the editor's root state (one scheme preloaded) and the content
 * feature it reads, plus setters the tests use to arrange state.
 */
const TestStore = signalStore(
    // Unprotected so the tests can arrange state with patchState.
    { protectedState: false },
    withState<EditContentState>({
        ...initialRootState,
        schemesById: {
            [MOCK_WORKFLOW_DATA[0].scheme.id]: {
                scheme: MOCK_WORKFLOW_DATA[0].scheme,
                actions: [MOCK_WORKFLOW_DATA[0].action],
                firstStep: MOCK_WORKFLOW_DATA[0].firstStep
            }
        }
    }),
    withUIStandIn(),
    withContent(),
    withWorkflow(),
    withMethods((store) => ({
        updateContent: (content: DotCMSContentlet) => {
            patchState(store, { contentlet: content });
        },
        setCurrentContentActions: (actionsByScheme: ActionsByScheme) => {
            patchState(store, { actionsByScheme });
        },
        setContentType: (contentType: DotCMSContentType) => {
            patchState(store, { contentType });
        }
    }))
);

describe('WorkflowFeature', () => {
    let spectator: SpectatorService<InstanceType<typeof TestStore>>;
    let store: InstanceType<typeof TestStore>;
    let workflowActionService: SpyObject<DotWorkflowsActionsService>;
    let workflowActionsFireService: SpyObject<DotWorkflowActionsFireService>;
    let messageService: SpyObject<MessageService>;
    let dotMessageService: SpyObject<DotMessageService>;
    let dotWorkflowService: SpyObject<DotWorkflowService>;
    let dotEditContentService: SpyObject<DotEditContentService>;

    // Post-save navigation is delegated to the EditContentHost port.
    const mockHost = {
        setContentTitle: vi.fn(),
        addBreadcrumb: vi.fn(),
        goToSavedContent: vi.fn(),
        leaveDeletedContent: vi.fn(),
        goToRestoredVersion: vi.fn()
    };

    const createStore = createServiceFactory({
        service: TestStore,
        mocks: [
            DotEditContentService,
            DotWorkflowsActionsService,
            DotWorkflowActionsFireService,
            DotHttpErrorManagerService,
            DotMessageService,
            MessageService,
            Router,
            DotWorkflowService,
            DotContentTypeService,
            DotSiteService,
            DotSystemConfigService,
            GlobalStore
        ],
        providers: [
            { provide: EDIT_CONTENT_HOST, useValue: mockHost },
            provideHttpClient(),
            provideHttpClientTesting()
        ]
    });

    beforeEach(() => {
        Object.values(mockHost).forEach((fn) => fn.mockClear());
        spectator = createStore();
        store = spectator.service;
        workflowActionService = spectator.inject(DotWorkflowsActionsService);
        workflowActionsFireService = spectator.inject(DotWorkflowActionsFireService);
        messageService = spectator.inject(MessageService);
        dotMessageService = spectator.inject(DotMessageService);
        dotWorkflowService = spectator.inject(DotWorkflowService);
        dotEditContentService = spectator.inject(DotEditContentService);
        dotMessageService.get.mockReturnValue('Success Message');

        // Initialize the workflow actions
        workflowActionService.getByInode.mockReturnValue(
            of(MOCK_WORKFLOW_ACTIONS_NEW_ITEMNTTYPE_1_TAB)
        );
    });

    describe('methods', () => {
        describe('fireWorkflowAction', () => {
            const mockOptions = {
                inode: '123',
                actionId: MOCK_WORKFLOW_ACTIONS_NEW_ITEMNTTYPE_1_TAB[0].id,
                data: {}
            };

            // The editor fires every action in the experiment variant it was opened on
            // (#38303, FR-022), so an edit from a variant page never leaks into DEFAULT.
            it('should fire in the variant the editor was opened on', fakeAsync(() => {
                const updatedContentlet = { ...MOCK_CONTENTLET_1_TAB, inode: '456' };
                dotEditContentService.getContentById.mockReturnValue(of(updatedContentlet));
                workflowActionsFireService.fireTo.mockReturnValue(of(updatedContentlet));
                dotWorkflowService.getWorkflowStatus.mockReturnValue(of(MOCK_WORKFLOW_STATUS));
                store.initializeExistingContent({
                    inode: MOCK_CONTENTLET_1_TAB.inode,
                    depth: DotContentletDepths.TWO
                });
                patchState(store, { variantName: 'variant-a' });

                store.fireWorkflowAction(mockOptions);
                tick();
                flush();

                expect(workflowActionsFireService.fireTo).toHaveBeenCalledWith(
                    expect.objectContaining({ ...mockOptions, variantName: 'variant-a' })
                );
            }));

            it('should fire with no variant when the editor was opened on none', fakeAsync(() => {
                const updatedContentlet = { ...MOCK_CONTENTLET_1_TAB, inode: '456' };
                dotEditContentService.getContentById.mockReturnValue(of(updatedContentlet));
                workflowActionsFireService.fireTo.mockReturnValue(of(updatedContentlet));
                dotWorkflowService.getWorkflowStatus.mockReturnValue(of(MOCK_WORKFLOW_STATUS));
                store.initializeExistingContent({
                    inode: MOCK_CONTENTLET_1_TAB.inode,
                    depth: DotContentletDepths.TWO
                });

                store.fireWorkflowAction(mockOptions);
                tick();
                flush();

                const [options] = workflowActionsFireService.fireTo.mock.calls[0];
                expect(options).not.toHaveProperty('variantName');
            }));

            // Developer, 2026-12-01 (bug 1): the dialog host doesn't reload after an action, so
            // the editor itself must stop treating the content as new / a copy / reset once it
            // is in a workflow step; otherwise the scheme switch stays on screen.
            describe('content state after the action', () => {
                /** Fires an action on content that is new, a translation or reset (no step). */
                const fireOn = (content: 'create' | 'translate' | 'reset') => {
                    const savedContentlet = { ...MOCK_CONTENTLET_1_TAB, inode: '456' };
                    dotEditContentService.getContentById.mockReturnValue(of(savedContentlet));
                    workflowActionsFireService.fireTo.mockReturnValue(of(savedContentlet));
                    patchState(store, {
                        editMode: content === 'reset' ? 'edit' : content,
                        hasWorkflowStep: false
                    });

                    store.fireWorkflowAction(mockOptions);
                    tick();
                    flush();
                };

                it('should be edit in a workflow step for new content now in a step', fakeAsync(() => {
                    dotWorkflowService.getWorkflowStatus.mockReturnValue(of(MOCK_WORKFLOW_STATUS));

                    fireOn('create');

                    expect(store.editMode()).toBe('edit');
                    expect(store.hasWorkflowStep()).toBe(true);
                }));

                it('should be edit in a workflow step for a translation now in a step', fakeAsync(() => {
                    dotWorkflowService.getWorkflowStatus.mockReturnValue(of(MOCK_WORKFLOW_STATUS));

                    fireOn('translate');

                    expect(store.editMode()).toBe('edit');
                    expect(store.hasWorkflowStep()).toBe(true);
                }));

                it('should no longer be a translation being created once saved', fakeAsync(() => {
                    dotWorkflowService.getWorkflowStatus.mockReturnValue(of(MOCK_WORKFLOW_STATUS));
                    patchState(store, { translationMode: 'manual' });

                    fireOn('translate');

                    expect(store.translationMode()).toBeNull();
                }));

                it('should be edit in a workflow step for reset content now in a step', fakeAsync(() => {
                    dotWorkflowService.getWorkflowStatus.mockReturnValue(of(MOCK_WORKFLOW_STATUS));

                    fireOn('reset');

                    expect(store.editMode()).toBe('edit');
                    expect(store.hasWorkflowStep()).toBe(true);
                }));

                it('should have no workflow step when the content is still in none', fakeAsync(() => {
                    // The API answers `null` scheme and step for content outside any workflow;
                    // the model types them as always present.
                    const statusWithoutStep = {
                        ...MOCK_WORKFLOW_STATUS,
                        scheme: null,
                        step: null
                    } as unknown as DotCMSWorkflowStatus;
                    dotWorkflowService.getWorkflowStatus.mockReturnValue(of(statusWithoutStep));

                    fireOn('create');

                    expect(store.editMode()).toBe('edit');
                    expect(store.hasWorkflowStep()).toBe(false);
                }));
            });

            it('should fire workflow action successfully', fakeAsync(() => {
                const updatedContentlet = { ...MOCK_CONTENTLET_1_TAB, inode: '456' };
                dotEditContentService.getContentById.mockReturnValue(of(updatedContentlet));
                workflowActionsFireService.fireTo.mockReturnValue(of(updatedContentlet));
                dotWorkflowService.getWorkflowStatus.mockReturnValue(of(MOCK_WORKFLOW_STATUS));
                store.initializeExistingContent({
                    inode: MOCK_CONTENTLET_1_TAB.inode,
                    depth: DotContentletDepths.TWO
                });

                store.fireWorkflowAction(mockOptions);
                tick();
                flush();

                expect(store.contentStatus()).toBe(ComponentStatus.LOADED);
                expect(store.contentlet()).toEqual(updatedContentlet);
                expect(store.actionsByScheme()).toEqual(
                    parseActionsByScheme(MOCK_WORKFLOW_ACTIONS_NEW_ITEMNTTYPE_1_TAB)
                );

                expect(mockHost.goToSavedContent).toHaveBeenCalled();
                const [savedArg] = mockHost.goToSavedContent.mock.calls[0];
                expect(savedArg).toEqual({
                    inode: updatedContentlet.inode,
                    title: updatedContentlet.title
                });
                expect(messageService.add).toHaveBeenCalled();
            }));

            // #38858 review: in the full-screen editor the first save of new content navigates
            // from `new/:contentType` to `:id`, which builds a new store that reads the remembered
            // tab from sessionStorage. New content had no identifier to remember a tab under, so
            // the saved content reopened on the first tab instead of the one it was saved from.
            describe('the tab new content is saved from', () => {
                const tabDivider = (name: string): DotCMSContentTypeLayoutRow => ({
                    ...TAB_DIVIDER_MOCK,
                    divider: { ...TAB_DIVIDER_MOCK.divider, id: `tab-${name}`, name }
                });
                // Tabs: Content (0), SEO (1), Advanced (2).
                const THREE_TABS_TYPE: DotCMSContentType = {
                    ...CONTENT_TYPE_MOCK,
                    layout: [TAB_SINGLE_ROW_MOCK, tabDivider('SEO'), tabDivider('Advanced')]
                };
                const saved: DotCMSContentlet = {
                    ...MOCK_CONTENTLET_1_TAB,
                    inode: 'saved-inode',
                    identifier: 'new-identifier'
                };
                const advancedTab = { identifier: 'new-identifier', title: 'Advanced', index: 2 };

                beforeEach(() => {
                    sessionStorage.clear();
                    dotEditContentService.getContentById.mockReturnValue(of(saved));
                    workflowActionsFireService.fireTo.mockReturnValue(of(saved));
                    dotWorkflowService.getWorkflowStatus.mockReturnValue(of(MOCK_WORKFLOW_STATUS));
                    patchState(store, {
                        contentType: THREE_TABS_TYPE,
                        contentlet: null,
                        activeTab: 2,
                        lastTab: null
                    });
                });

                afterEach(() => sessionStorage.clear());

                it('should remember the tab under the saved identifier before navigating', fakeAsync(() => {
                    let storedAtNavigation: unknown = null;
                    mockHost.goToSavedContent.mockImplementationOnce(() => {
                        storedAtNavigation = dotStorage.get(DOT_STORAGE.editContent.lastTab);
                    });

                    store.fireWorkflowAction(mockOptions);
                    tick();
                    flush();

                    expect(store.lastTab()).toEqual(advancedTab);
                    // What the store the navigation builds reads when it starts.
                    expect(storedAtNavigation).toEqual(advancedTab);
                }));

                it('should reopen the saved content on that tab in a fresh store', fakeAsync(() => {
                    store.fireWorkflowAction(mockOptions);
                    tick();
                    flush();

                    const lastTab = dotStorage.get(DOT_STORAGE.editContent.lastTab);
                    const tabs = transformFormDataFn(THREE_TABS_TYPE);

                    expect(resolveTabOnLoad(tabs, 'new-identifier', null, lastTab).activeTab).toBe(
                        2
                    );
                    // The remembered tab belongs to the saved contentlet only.
                    expect(
                        resolveTabOnLoad(tabs, 'other-identifier', null, lastTab).activeTab
                    ).toBe(0);
                }));
            });

            it('should handle error when firing workflow action', fakeAsync(() => {
                const mockError = new HttpErrorResponse({ status: 500 });
                workflowActionsFireService.fireTo.mockReturnValue(throwError(() => mockError));

                store.fireWorkflowAction(mockOptions);
                tick();

                expect(store.contentStatus()).toBe(ComponentStatus.LOADED);
            }));

            // #38858 defect 4: the "processing" spinner toast must not outlive a failed save.
            it('should clear the processing toast when the action fails', () => {
                const response$ = new Subject<DotCMSContentlet>();
                workflowActionsFireService.fireTo.mockReturnValue(response$);

                store.fireWorkflowAction(mockOptions);
                expect(store.contentStatus()).toBe(ComponentStatus.SAVING);
                messageService.clear.mockClear();

                response$.error(new HttpErrorResponse({ status: 500 }));

                expect(messageService.clear).toHaveBeenCalled();
                expect(store.contentStatus()).toBe(ComponentStatus.LOADED);
            });

            // #38858 QA-4.2: a save that gets no answer (blocked, offline, aborted, timed out)
            // comes back with status 0, which DotHttpErrorManagerService shows nothing for. The
            // server may still have applied it, so the author is told the outcome is unknown.
            describe('when the save gets no answer from the server', () => {
                const unreachableToast = {
                    severity: 'error',
                    sticky: true,
                    summary: 'edit.content.error.workflow.unreachable.title',
                    detail: 'edit.content.error.workflow.unreachable.message'
                };

                beforeEach(() => {
                    dotMessageService.get.mockImplementation((key: string) => key);
                });

                it('should show an error and keep the form editable', () => {
                    const response$ = new Subject<DotCMSContentlet>();
                    workflowActionsFireService.fireTo.mockReturnValue(response$);
                    store.fireWorkflowAction(mockOptions);

                    response$.error(new HttpErrorResponse({ status: 0 }));

                    expect(messageService.add).toHaveBeenLastCalledWith(
                        expect.objectContaining(unreachableToast)
                    );
                    expect(store.contentStatus()).toBe(ComponentStatus.LOADED);
                });

                it('should show an error when a delete gets no answer from the server', () => {
                    store.updateContent({ ...MOCK_CONTENTLET_1_TAB, inode: '123' });
                    store.setCurrentContentActions({
                        'scheme-1': [
                            {
                                ...MOCK_WORKFLOW_ACTIONS_NEW_ITEMNTTYPE_1_TAB[0],
                                hasDeleteActionlet: true
                            }
                        ]
                    });
                    const response$ = new Subject<DotCMSContentlet>();
                    workflowActionsFireService.fireTo.mockReturnValue(response$);
                    store.fireWorkflowAction(mockOptions);

                    response$.error(new HttpErrorResponse({ status: 0 }));

                    expect(messageService.add).toHaveBeenLastCalledWith(
                        expect.objectContaining(unreachableToast)
                    );
                    expect(mockHost.leaveDeletedContent).not.toHaveBeenCalled();
                });

                it('should leave a server answer to the error manager, with no extra toast', () => {
                    const response$ = new Subject<DotCMSContentlet>();
                    workflowActionsFireService.fireTo.mockReturnValue(response$);
                    store.fireWorkflowAction(mockOptions);
                    messageService.add.mockClear();
                    const serverError = new HttpErrorResponse({ status: 500 });

                    response$.error(serverError);

                    expect(
                        spectator.inject(DotHttpErrorManagerService).handle
                    ).toHaveBeenCalledWith(serverError);
                    expect(messageService.add).not.toHaveBeenCalled();
                });
            });

            // #38858 review: the action itself succeeded and only the reload after it failed.
            // Reporting a failed or unconfirmed action would invite a retry of an action the
            // server has already applied.
            describe('when the action is applied but the editor cannot reload it', () => {
                const unconfirmedToast = {
                    summary: 'edit.content.error.workflow.unreachable.title'
                };
                const refreshFailedToast = {
                    severity: 'warn',
                    sticky: true,
                    summary: 'edit.content.error.workflow.refresh.title',
                    detail: 'edit.content.error.workflow.refresh.message'
                };

                let refetch$: Subject<DotCMSContentlet>;

                beforeEach(() => {
                    dotMessageService.get.mockImplementation((key: string) => key);
                    refetch$ = new Subject<DotCMSContentlet>();
                    dotEditContentService.getContentById.mockReturnValue(refetch$);
                    dotWorkflowService.getWorkflowStatus.mockReturnValue(of(MOCK_WORKFLOW_STATUS));
                });

                it.each([
                    ['never answers', 0],
                    ['answers with an error', 500]
                ])(
                    'should say the action was applied and to reload when the reload %s',
                    (_case, status) => {
                        const saved = { ...MOCK_CONTENTLET_1_TAB, inode: '456' };
                        workflowActionsFireService.fireTo.mockReturnValue(of(saved));
                        store.fireWorkflowAction(mockOptions);
                        messageService.add.mockClear();

                        refetch$.error(new HttpErrorResponse({ status }));

                        expect(messageService.add).toHaveBeenCalledTimes(1);
                        expect(messageService.add).toHaveBeenCalledWith(
                            expect.objectContaining(refreshFailedToast)
                        );
                        expect(messageService.add).not.toHaveBeenCalledWith(
                            expect.objectContaining(unconfirmedToast)
                        );
                        // A server error dialog would read as a failed action.
                        expect(
                            spectator.inject(DotHttpErrorManagerService).handle
                        ).not.toHaveBeenCalled();
                        // Editable again; the author's edits stay in the form.
                        expect(store.contentStatus()).toBe(ComponentStatus.LOADED);
                        expect(store.savedContentlet()).toBeNull();
                    }
                );

                it('should still say the outcome is unconfirmed when the action itself gets no answer', () => {
                    const response$ = new Subject<DotCMSContentlet>();
                    workflowActionsFireService.fireTo.mockReturnValue(response$);
                    store.fireWorkflowAction(mockOptions);

                    response$.error(new HttpErrorResponse({ status: 0 }));

                    expect(messageService.add).toHaveBeenLastCalledWith(
                        expect.objectContaining(unconfirmedToast)
                    );
                    expect(messageService.add).not.toHaveBeenCalledWith(
                        expect.objectContaining({ summary: refreshFailedToast.summary })
                    );
                });

                it('should report a later unanswered action as unconfirmed after an earlier one was applied', () => {
                    const saved = { ...MOCK_CONTENTLET_1_TAB, inode: '456' };
                    workflowActionsFireService.fireTo.mockReturnValue(of(saved));
                    store.fireWorkflowAction(mockOptions);
                    refetch$.error(new HttpErrorResponse({ status: 0 }));

                    const response$ = new Subject<DotCMSContentlet>();
                    workflowActionsFireService.fireTo.mockReturnValue(response$);
                    store.fireWorkflowAction(mockOptions);
                    response$.error(new HttpErrorResponse({ status: 0 }));

                    expect(messageService.add).toHaveBeenLastCalledWith(
                        expect.objectContaining(unconfirmedToast)
                    );
                });
            });

            it('should handle reset action correctly', fakeAsync(() => {
                // Initialize contentlet first
                const mockContentlet = { ...MOCK_CONTENTLET_1_TAB, inode: '123' };
                store.updateContent(mockContentlet);

                workflowActionsFireService.fireTo.mockReturnValue(of({} as DotCMSContentlet));
                dotWorkflowService.getWorkflowStatus.mockReturnValue(of(MOCK_WORKFLOW_STATUS));
                workflowActionService.getByInode.mockReturnValue(of([]));
                dotEditContentService.getContentById.mockReturnValue(of(mockContentlet));

                store.fireWorkflowAction(mockOptions);
                tick();
                flush();

                expect(store.workflowStep()).toBeNull();
                // A reset leaves every step, even when the status still names one.
                expect(store.editMode()).toBe('edit');
                expect(store.hasWorkflowStep()).toBe(false);
                expect(messageService.add).toHaveBeenCalledWith(
                    expect.objectContaining({
                        detail: 'Success Message',
                        icon: 'pi pi-spin pi-spinner',
                        severity: 'info',
                        summary: 'Success Message'
                    })
                );
            }));

            describe('when the action deletes the content', () => {
                const deletedContentlet = { ...MOCK_CONTENTLET_1_TAB, inode: '123' };

                const withDeletingAction = (flags: DeleteFlags) => {
                    store.updateContent(deletedContentlet);
                    store.setCurrentContentActions({
                        'scheme-1': [{ ...MOCK_WORKFLOW_ACTIONS_NEW_ITEMNTTYPE_1_TAB[0], ...flags }]
                    });
                    // Reset calls made by the contentlet-change effect.
                    workflowActionService.getByInode.mockClear();
                    dotEditContentService.getContentById.mockClear();
                    dotWorkflowService.getWorkflowStatus.mockClear();
                };

                it.each([
                    ['Delete', { hasDeleteActionlet: true }],
                    ['Destroy', { hasDestroyActionlet: true }]
                ])(
                    'should leave the editor without reloading the content after %s',
                    fakeAsync((_name: string, flags: DeleteFlags) => {
                        withDeletingAction(flags);
                        workflowActionsFireService.fireTo.mockReturnValue(
                            of({} as DotCMSContentlet)
                        );

                        store.fireWorkflowAction(mockOptions);
                        tick();
                        flush();

                        expect(mockHost.leaveDeletedContent).toHaveBeenCalledWith(
                            deletedContentlet.contentType
                        );
                        expect(mockHost.goToSavedContent).not.toHaveBeenCalled();
                        expect(dotEditContentService.getContentById).not.toHaveBeenCalled();
                        expect(workflowActionService.getByInode).not.toHaveBeenCalled();
                        expect(dotWorkflowService.getWorkflowStatus).not.toHaveBeenCalled();
                        expect(store.contentStatus()).toBe(ComponentStatus.LOADED);
                        expect(store.savedContentlet()).toEqual(deletedContentlet);
                        expect(messageService.add).toHaveBeenCalledWith(
                            expect.objectContaining({ severity: 'success' })
                        );
                    })
                );

                it('should keep the error handling and stay on the content when the delete fails', fakeAsync(() => {
                    withDeletingAction({ hasDeleteActionlet: true });
                    const mockError = new HttpErrorResponse({ status: 500 });
                    workflowActionsFireService.fireTo.mockReturnValue(throwError(() => mockError));

                    store.fireWorkflowAction(mockOptions);
                    tick();

                    expect(
                        spectator.inject(DotHttpErrorManagerService).handle
                    ).toHaveBeenCalledWith(mockError);
                    expect(mockHost.leaveDeletedContent).not.toHaveBeenCalled();
                }));

                it('should clear the processing toast when the delete fails (#38858)', () => {
                    withDeletingAction({ hasDeleteActionlet: true });
                    const response$ = new Subject<DotCMSContentlet>();
                    workflowActionsFireService.fireTo.mockReturnValue(response$);

                    store.fireWorkflowAction(mockOptions);
                    messageService.clear.mockClear();

                    response$.error(new HttpErrorResponse({ status: 500 }));

                    expect(messageService.clear).toHaveBeenCalled();
                    expect(store.contentStatus()).toBe(ComponentStatus.LOADED);
                });

                it('should keep the reload path for actions that do not delete the content', fakeAsync(() => {
                    withDeletingAction({ hasDeleteActionlet: false, hasDestroyActionlet: false });
                    const savedContentlet = { ...deletedContentlet, inode: '456' };
                    workflowActionsFireService.fireTo.mockReturnValue(of(savedContentlet));
                    dotEditContentService.getContentById.mockReturnValue(of(savedContentlet));
                    dotWorkflowService.getWorkflowStatus.mockReturnValue(of(MOCK_WORKFLOW_STATUS));

                    store.fireWorkflowAction(mockOptions);
                    tick();
                    flush();

                    expect(dotEditContentService.getContentById).toHaveBeenCalled();
                    expect(mockHost.goToSavedContent).toHaveBeenCalled();
                    expect(mockHost.leaveDeletedContent).not.toHaveBeenCalled();
                }));
            });
        });

        describe('selectScheme', () => {
            it('should set selected workflow', () => {
                const newSchemeId = MOCK_WORKFLOW_DATA[0].scheme.id;
                store.selectScheme(newSchemeId);
                expect(store.schemeId()).toBe(newSchemeId);
                expect(store.workflowStep()).toEqual(MOCK_WORKFLOW_DATA[0].firstStep);
            });

            // Developer review 2026-12-01 (AC-011): the pick is remembered per content type.
            describe('remembering the pick', () => {
                afterEach(() => localStorage.clear());

                it('should remember the scheme for the content type', () => {
                    const schemeId = MOCK_WORKFLOW_DATA[0].scheme.id;
                    store.setContentType(CONTENT_TYPE_MOCK);

                    store.selectScheme(schemeId);

                    expect(getRememberedWorkflowScheme(CONTENT_TYPE_MOCK.id)).toBe(schemeId);
                });

                it('should remember nothing without a content type', () => {
                    store.selectScheme(MOCK_WORKFLOW_DATA[0].scheme.id);

                    expect(localStorage.getItem(WORKFLOW_SCHEME_STORAGE_KEY)).toBeNull();
                });
            });
        });
    });

    describe('computed properties', () => {
        describe('fireWorkflowAction', () => {
            const mockOptions = {
                inode: '123',
                actionId: MOCK_WORKFLOW_ACTIONS_NEW_ITEMNTTYPE_1_TAB[0].id,
                data: {}
            };

            it('should show processing message when action starts', fakeAsync(() => {
                workflowActionsFireService.fireTo.mockReturnValue(of(MOCK_CONTENTLET_1_TAB));

                store.fireWorkflowAction(mockOptions);
                tick();
                flush();

                expect(messageService.add).toHaveBeenCalledWith(
                    expect.objectContaining({
                        severity: 'info',
                        icon: 'pi pi-spin pi-spinner'
                    })
                );
                tick();
            }));
        });

        describe('workflow status after an action', () => {
            it('should keep the step and the task from the status the action refetched', fakeAsync(() => {
                const updatedContentlet = { ...MOCK_CONTENTLET_1_TAB, inode: '456' };
                dotEditContentService.getContentById.mockReturnValue(of(updatedContentlet));
                workflowActionsFireService.fireTo.mockReturnValue(of(updatedContentlet));
                dotWorkflowService.getWorkflowStatus.mockReturnValue(of(MOCK_WORKFLOW_STATUS));

                store.fireWorkflowAction({
                    inode: '123',
                    actionId: MOCK_WORKFLOW_ACTIONS_NEW_ITEMNTTYPE_1_TAB[0].id,
                    data: {}
                });
                tick();

                expect(store.workflowStep()).toEqual(MOCK_WORKFLOW_STATUS.step);
                // The Assignee follows the action instead of keeping the one loaded with the content
                expect(store.workflowTask()).toEqual(MOCK_WORKFLOW_STATUS.task);
            }));
        });
    });

    describe('effects', () => {
        describe('contentlet change effect', () => {
            it('should automatically update workflow actions when contentlet changes', fakeAsync(() => {
                // Reset any previous calls
                workflowActionService.getByInode.mockClear();

                // Update the contentlet using the proper method
                const updatedContentlet = { ...MOCK_CONTENTLET_1_TAB, inode: '456' };

                // Use the updateContent method to update the contentlet
                store.updateContent(updatedContentlet);

                spectator.flushEffects();

                // Verify the effect called loadActions
                expect(workflowActionService.getByInode).toHaveBeenCalledWith(
                    updatedContentlet.inode,
                    'EDITING'
                );

                // Verify the state was updated with the new actions
                expect(store.actionsByScheme()).toEqual(
                    parseActionsByScheme(MOCK_WORKFLOW_ACTIONS_NEW_ITEMNTTYPE_1_TAB)
                );

                // The actions re-fetch should settle into a non-loading state
                expect(store.actionsStatus()).toBe(ComponentStatus.LOADED);
            }));

            it('should flag the actions as loading while they are being re-fetched', fakeAsync(() => {
                workflowActionService.getByInode.mockClear();
                // A request that never resolves keeps the re-fetch in flight
                workflowActionService.getByInode.mockReturnValue(NEVER);

                store.updateContent({ ...MOCK_CONTENTLET_1_TAB, inode: '789' });

                spectator.flushEffects();

                expect(store.actionsStatus()).toBe(ComponentStatus.LOADING);
            }));

            it('should clear the loading flag when the actions re-fetch fails', fakeAsync(() => {
                workflowActionService.getByInode.mockClear();
                workflowActionService.getByInode.mockReturnValue(
                    throwError(() => new HttpErrorResponse({ status: 500 }))
                );

                store.updateContent({ ...MOCK_CONTENTLET_1_TAB, inode: '999' });

                spectator.flushEffects();
                tick();

                // A failed re-fetch must not leave the workflow actions disabled forever
                expect(store.actionsStatus()).toBe(ComponentStatus.ERROR);
            }));

            it('should not update workflow actions when contentlet has no inode', fakeAsync(() => {
                // Setup
                workflowActionService.getByInode.mockClear();

                // Update with a contentlet that has no inode
                const contentletWithoutInode = { ...MOCK_CONTENTLET_1_TAB, inode: '' };

                // Use the updateContent method to update the contentlet
                store.updateContent(contentletWithoutInode);

                tick();

                // Verify the service was not called
                expect(workflowActionService.getByInode).not.toHaveBeenCalled();
            }));
        });
    });
});
