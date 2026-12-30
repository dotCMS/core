import { patchState, signalStore, withMethods, withState } from '@ngrx/signals';
import { createServiceFactory, SpectatorService, SpyObject } from '@openng/spectator/vitest';
import { NEVER, of, Subject, throwError } from 'rxjs';
import { afterEach, expect, vi } from 'vitest';

import { HttpErrorResponse, provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { fakeAsync, flush, tick } from '@angular/core/testing';
import { Router } from '@angular/router';

import { MessageService } from 'primeng/api';

import {
    DotContentTypeService,
    DotHttpErrorManagerService,
    DotMessageService,
    DotSiteService,
    DotSystemConfigService,
    DotWorkflowActionsFireService,
    DotWorkflowsActionsService,
    DotWorkflowService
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

import { CurrentContentActionsWithScheme } from '../../../models/dot-edit-content-field.type';
import { DotEditContentService } from '../../../services/dot-edit-content.service';
import { EDIT_CONTENT_HOST } from '../../../services/host/edit-content-host.model';
import {
    MOCK_CONTENTLET_1_TAB,
    MOCK_WORKFLOW_ACTIONS_NEW_ITEMNTTYPE_1_TAB,
    MOCK_WORKFLOW_DATA,
    MOCK_WORKFLOW_STATUS
} from '../../../utils/edit-content.mock';
import { getStoredUIState, transformFormDataFn } from '../../../utils/functions.util';
import { CONTENT_TYPE_MOCK, TAB_DIVIDER_MOCK, TAB_SINGLE_ROW_MOCK } from '../../../utils/mocks';
import {
    getRememberedWorkflowScheme,
    parseCurrentActions,
    WORKFLOW_SCHEME_STORAGE_KEY
} from '../../../utils/workflows.utils';
import { EditContentState, initialRootState } from '../../edit-content.store';
import { withContent } from '../content/content.feature';
import { resolveTabOnLoad } from '../ui/remembered-tab';

type DeleteFlags = { hasDeleteActionlet?: boolean; hasDestroyActionlet?: boolean };

/**
 * The workflow feature over the editor's root state (one scheme preloaded) and the content
 * feature it reads, plus setters the tests use to arrange state.
 */
const TestStore = signalStore(
    // Unprotected so the tests can arrange state with patchState.
    { protectedState: false },
    withState<EditContentState>({
        ...initialRootState,
        schemes: {
            [MOCK_WORKFLOW_DATA[0].scheme.id]: {
                scheme: MOCK_WORKFLOW_DATA[0].scheme,
                actions: [MOCK_WORKFLOW_DATA[0].action],
                firstStep: MOCK_WORKFLOW_DATA[0].firstStep
            }
        }
    }),
    withContent(),
    withWorkflow(),
    withMethods((store) => ({
        updateContent: (content: DotCMSContentlet) => {
            patchState(store, { contentlet: content });
        },
        setCurrentContentActions: (currentContentActions: CurrentContentActionsWithScheme) => {
            patchState(store, { currentContentActions });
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
                const fireOn = (initialContentletState: 'new' | 'copy' | 'reset') => {
                    const savedContentlet = { ...MOCK_CONTENTLET_1_TAB, inode: '456' };
                    dotEditContentService.getContentById.mockReturnValue(of(savedContentlet));
                    workflowActionsFireService.fireTo.mockReturnValue(of(savedContentlet));
                    patchState(store, { initialContentletState });

                    store.fireWorkflowAction(mockOptions);
                    tick();
                    flush();
                };

                it('should be existing for new content now in a workflow step', fakeAsync(() => {
                    dotWorkflowService.getWorkflowStatus.mockReturnValue(of(MOCK_WORKFLOW_STATUS));

                    fireOn('new');

                    expect(store.initialContentletState()).toBe('existing');
                }));

                it('should be existing for a translation copy now in a workflow step', fakeAsync(() => {
                    dotWorkflowService.getWorkflowStatus.mockReturnValue(of(MOCK_WORKFLOW_STATUS));

                    fireOn('copy');

                    expect(store.initialContentletState()).toBe('existing');
                }));

                it('should be existing for reset content now in a workflow step', fakeAsync(() => {
                    dotWorkflowService.getWorkflowStatus.mockReturnValue(of(MOCK_WORKFLOW_STATUS));

                    fireOn('reset');

                    expect(store.initialContentletState()).toBe('existing');
                }));

                it('should be reset when the content is still in no workflow step', fakeAsync(() => {
                    // The API answers `null` scheme and step for content outside any workflow;
                    // the model types them as always present.
                    const statusWithoutStep = {
                        ...MOCK_WORKFLOW_STATUS,
                        scheme: null,
                        step: null
                    } as unknown as DotCMSWorkflowStatus;
                    dotWorkflowService.getWorkflowStatus.mockReturnValue(of(statusWithoutStep));

                    fireOn('new');

                    expect(store.initialContentletState()).toBe('reset');
                }));
            });

            it('should fire workflow action successfully', fakeAsync(() => {
                const updatedContentlet = {
                    ...MOCK_CONTENTLET_1_TAB,
                    inode: '456',
                    title: 'Updated title'
                };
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

                expect(store.state()).toBe(ComponentStatus.LOADED);
                expect(store.contentlet()).toEqual(updatedContentlet);
                expect(store.currentContentActions()).toEqual(
                    parseCurrentActions(MOCK_WORKFLOW_ACTIONS_NEW_ITEMNTTYPE_1_TAB)
                );

                expect(mockHost.goToSavedContent).toHaveBeenCalled();
                const [savedArg] = mockHost.goToSavedContent.mock.calls[0];
                expect(savedArg).toEqual({
                    inode: updatedContentlet.inode,
                    title: updatedContentlet.title
                });
                expect(messageService.add).toHaveBeenCalled();
            }));

            it("should title saved untitled content with its content type's name, not its identifier", fakeAsync(() => {
                // dotCMS titles content whose type has no title field with its identifier (#38965).
                const untitled = {
                    ...MOCK_CONTENTLET_1_TAB,
                    inode: '456',
                    title: MOCK_CONTENTLET_1_TAB.identifier
                };
                store.setContentType(CONTENT_TYPE_MOCK);
                dotEditContentService.getContentById.mockReturnValue(of(untitled));
                workflowActionsFireService.fireTo.mockReturnValue(of(untitled));
                dotWorkflowService.getWorkflowStatus.mockReturnValue(of(MOCK_WORKFLOW_STATUS));
                store.initializeExistingContent({
                    inode: MOCK_CONTENTLET_1_TAB.inode,
                    depth: DotContentletDepths.TWO
                });

                store.fireWorkflowAction(mockOptions);
                tick();
                flush();

                expect(mockHost.goToSavedContent).toHaveBeenCalledWith(
                    expect.objectContaining({ title: CONTENT_TYPE_MOCK.name }),
                    undefined
                );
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
                        uiState: { ...store.uiState(), lastTab: null }
                    });
                });

                afterEach(() => sessionStorage.clear());

                it('should remember the tab under the saved identifier before navigating', fakeAsync(() => {
                    let storedAtNavigation: ReturnType<typeof getStoredUIState>['lastTab'] = null;
                    mockHost.goToSavedContent.mockImplementationOnce(() => {
                        storedAtNavigation = getStoredUIState().lastTab;
                    });

                    store.fireWorkflowAction(mockOptions);
                    tick();
                    flush();

                    expect(store.uiState().lastTab).toEqual(advancedTab);
                    // What the store the navigation builds reads when it starts.
                    expect(storedAtNavigation).toEqual(advancedTab);
                }));

                it('should reopen the saved content on that tab in a fresh store', fakeAsync(() => {
                    store.fireWorkflowAction(mockOptions);
                    tick();
                    flush();

                    const { lastTab } = getStoredUIState();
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

                expect(store.state()).toBe(ComponentStatus.LOADED);
                expect(store.error()).toBe('Error firing workflow action');
            }));

            // #38858 defect 4: the "processing" spinner toast must not outlive a failed save.
            it('should clear the processing toast when the action fails', () => {
                const response$ = new Subject<DotCMSContentlet>();
                workflowActionsFireService.fireTo.mockReturnValue(response$);

                store.fireWorkflowAction(mockOptions);
                expect(store.state()).toBe(ComponentStatus.SAVING);
                messageService.clear.mockClear();

                response$.error(new HttpErrorResponse({ status: 500 }));

                expect(messageService.clear).toHaveBeenCalled();
                expect(store.state()).toBe(ComponentStatus.LOADED);
                expect(store.error()).toBe('Error firing workflow action');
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
                    expect(store.state()).toBe(ComponentStatus.LOADED);
                    expect(store.error()).toBe('Error firing workflow action');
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
                        expect(store.state()).toBe(ComponentStatus.LOADED);
                        expect(store.workflowActionSuccess()).toBeNull();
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

                expect(store.getCurrentStep()).toBeNull();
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
                        expect(store.state()).toBe(ComponentStatus.LOADED);
                        expect(store.workflowActionSuccess()).toEqual(deletedContentlet);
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
                    expect(store.error()).toBe('Error firing workflow action');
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
                    expect(store.state()).toBe(ComponentStatus.LOADED);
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

        describe('setSelectedWorkflow', () => {
            it('should set selected workflow', () => {
                const newSchemeId = MOCK_WORKFLOW_DATA[0].scheme.id;
                store.setSelectedWorkflow(newSchemeId);
                expect(store.currentSchemeId()).toBe(newSchemeId);
            });

            // Developer review 2026-12-01 (AC-011): the pick is remembered per content type.
            describe('remembering the pick', () => {
                afterEach(() => localStorage.clear());

                it('should remember the scheme for the content type', () => {
                    const schemeId = MOCK_WORKFLOW_DATA[0].scheme.id;
                    store.setContentType(CONTENT_TYPE_MOCK);

                    store.setSelectedWorkflow(schemeId);

                    expect(getRememberedWorkflowScheme(CONTENT_TYPE_MOCK.id)).toBe(schemeId);
                });

                it('should remember nothing without a content type', () => {
                    store.setSelectedWorkflow(MOCK_WORKFLOW_DATA[0].scheme.id);

                    expect(localStorage.getItem(WORKFLOW_SCHEME_STORAGE_KEY)).toBeNull();
                });
            });
        });
    });

    describe('computed properties', () => {
        // Options of the single select shown when 2+ schemes are usable (#38648).
        describe('workflowSelectOptions', () => {
            // Developer, 2026-12-01 (bug 2): the same order as the assign multiselect, which the
            // backend sends sorted by name; the actions endpoint sends them in its own order.
            it('should list the schemes by name', () => {
                const [data] = MOCK_WORKFLOW_DATA;
                const entry = (id: string, name: string) => ({
                    scheme: { ...data.scheme, id, name },
                    actions: [],
                    firstStep: data.firstStep
                });
                patchState(store, {
                    schemes: {
                        system: entry('system', 'System Workflow'),
                        blogs: entry('blogs', 'Blogs'),
                        reload: entry('reload', 'Reload Test Workflow')
                    }
                });

                expect(store.workflowSelectOptions()).toEqual([
                    { value: 'blogs', label: 'Blogs' },
                    { value: 'reload', label: 'Reload Test Workflow' },
                    { value: 'system', label: 'System Workflow' }
                ]);
            });

            it('should list the schemes of the parsed actions as value and label', () => {
                expect(store.workflowSelectOptions()).toEqual([
                    {
                        value: MOCK_WORKFLOW_DATA[0].scheme.id,
                        label: MOCK_WORKFLOW_DATA[0].scheme.name
                    }
                ]);
            });
        });

        describe('getScheme', () => {
            it('should return undefined when no scheme is selected', () => {
                expect(store.getScheme()).toBeUndefined();
            });

            it('should return the correct scheme when one is selected', () => {
                const schemeId = MOCK_WORKFLOW_DATA[0].scheme.id;
                store.setSelectedWorkflow(schemeId);
                expect(store.getScheme()).toEqual(MOCK_WORKFLOW_DATA[0].scheme);
            });
        });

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

        describe('getCurrentStep', () => {
            it('should return first step for new content with selected workflow', () => {
                // Set up a new content scenario by selecting a workflow
                const schemeId = MOCK_WORKFLOW_DATA[0].scheme.id;
                store.setSelectedWorkflow(schemeId);

                expect(store.getCurrentStep()).toEqual(MOCK_WORKFLOW_DATA[0].firstStep);
            });

            it('should return current step for existing content', fakeAsync(() => {
                // Mock a workflow action that would update the current step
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

                expect(store.getCurrentStep()).toBeDefined();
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

                // Verify the effect called updateCurrentContentActions
                expect(workflowActionService.getByInode).toHaveBeenCalledWith(
                    updatedContentlet.inode,
                    'EDITING'
                );

                // Verify the state was updated with the new actions
                expect(store.currentContentActions()).toEqual(
                    parseCurrentActions(MOCK_WORKFLOW_ACTIONS_NEW_ITEMNTTYPE_1_TAB)
                );

                // The actions re-fetch should settle into a non-loading state
                expect(store.actionsStatus().status).toBe(ComponentStatus.LOADED);
                expect(store.isLoadingActions()).toBe(false);
            }));

            it('should flag the actions as loading while they are being re-fetched', fakeAsync(() => {
                workflowActionService.getByInode.mockClear();
                // A request that never resolves keeps the re-fetch in flight
                workflowActionService.getByInode.mockReturnValue(NEVER);

                store.updateContent({ ...MOCK_CONTENTLET_1_TAB, inode: '789' });

                spectator.flushEffects();

                expect(store.actionsStatus().status).toBe(ComponentStatus.LOADING);
                expect(store.isLoadingActions()).toBe(true);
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
                expect(store.actionsStatus().status).toBe(ComponentStatus.ERROR);
                expect(store.isLoadingActions()).toBe(false);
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
