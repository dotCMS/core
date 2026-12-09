import { patchState } from '@ngrx/signals';
import { unprotected } from '@ngrx/signals/testing';
import { createServiceFactory, mockProvider, SpectatorService } from '@openng/spectator/vitest';
import { NEVER, of } from 'rxjs';
import { vi } from 'vitest';

import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { signal } from '@angular/core';
import { Router } from '@angular/router';

import { ConfirmationService, MessageService } from 'primeng/api';
import { DialogService } from 'primeng/dynamicdialog';

import {
    DotContentletService,
    DotContentTypeService,
    DotCurrentUserService,
    DotHttpErrorManagerService,
    DotLanguagesService,
    DotMessageService,
    DotSiteService,
    DotSystemConfigService,
    DotVersionableService,
    DotWorkflowActionsFireService,
    DotWorkflowsActionsService,
    DotWorkflowService
} from '@dotcms/data-access';
import {
    ComponentStatus,
    DotContentletDepths,
    DotCMSContentType,
    DotCMSContentlet,
    DotCMSWorkflowStatus,
    DotCurrentUser
} from '@dotcms/dotcms-models';
import { GlobalStore } from '@dotcms/store';
import { DOT_SYSTEM_CONFIG_SERVICE_MOCK } from '@dotcms/utils-testing';

import { DotEditContentStore } from './edit-content.store';

import { DotEditContentService } from '../services/dot-edit-content.service';
import { EDIT_CONTENT_HOST } from '../services/host/edit-content-host.model';

describe('DotEditContentStore', () => {
    let spectator: SpectatorService<InstanceType<typeof DotEditContentStore>>;
    let store: InstanceType<typeof DotEditContentStore>;

    // The host resolves which content to open. Tests set its return value to
    // drive `initialize()` (route params in prod are the host's concern, not the
    // store's).
    const mockHost = {
        resolveIdentity: vi.fn().mockReturnValue({}),
        reportSaved: vi.fn(),
        reloadContent: vi.fn(),
        setContentTitle: vi.fn(),
        addBreadcrumb: vi.fn(),
        goToSavedContent: vi.fn(),
        leaveDeletedContent: vi.fn(),
        goToRestoredVersion: vi.fn()
    };

    // The logged user comes from the app's GlobalStore.
    const loggedUser = signal<DotCurrentUser | null>(null);

    const createService = createServiceFactory({
        service: DotEditContentStore,
        providers: [
            mockProvider(DotHttpErrorManagerService),
            mockProvider(DotEditContentService),
            mockProvider(DotContentTypeService),
            mockProvider(DotWorkflowsActionsService),
            // getSchemaContentType() is piped by withWorkflowSelection's onInit effect once a
            // content type without workflows loads; same unhandled-error reason as below.
            mockProvider(DotWorkflowService, { getSchemaContentType: () => of({ schemes: [] }) }),
            mockProvider(DotWorkflowActionsFireService),
            mockProvider(MessageService),
            mockProvider(DotMessageService),
            // These two are piped from the store's own onInit effects — canLock() by
            // withLock, get() by withLocales. A bare
            // mockProvider returns undefined and the feature dereferences it; rxjs
            // reports that asynchronously, so Jest dropped it while Vitest counts one
            // unhandled error per test. Tests that assert on these set their own value.
            mockProvider(DotContentletService, {
                canLock: () => of({ canLock: false, locked: false, inode: 'inode' })
            }),
            mockProvider(DotLanguagesService, { get: () => of([]) }),
            // Asked by withWorkflowSelection when the logged user is not known yet.
            mockProvider(DotCurrentUserService, { getCurrentUser: () => of(null) }),
            // withLock and withWorkflowSelection read the logged user from the app's store.
            { provide: GlobalStore, useValue: { loggedUser } },
            mockProvider(DialogService),
            mockProvider(DotVersionableService),
            mockProvider(ConfirmationService),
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
        mockHost.resolveIdentity.mockReturnValue({});
        loggedUser.set(null);
        // withUI keeps the UI choices in sessionStorage; start every store from the defaults.
        sessionStorage.clear();
        spectator = createService();
        store = spectator.service;
    });

    it('should create store with initial state', () => {
        expect(store.contentStatus()).toBe(ComponentStatus.INIT);
    });

    it('should initialize push publish history state correctly', () => {
        expect(store.pushPublishHistory()).toEqual([]);
        expect(store.pushPublishHistoryPagination()).toBeNull();
        expect(store.pushPublishHistoryStatus()).toEqual({
            status: ComponentStatus.INIT,
            error: null
        });
    });

    it('should compose with all required features', () => {
        // Verify features are composed into the store
        expect(store.contentType).toBeDefined();
        expect(store.contentlet).toBeDefined();
        expect(store.information).toBeDefined();
        expect(store.locales).toBeDefined();
        expect(store.canLock).toBeDefined();
        expect(store.systemDefaultLocale).toBeDefined();
        expect(store.currentLocale).toBeDefined();
        expect(store.currentIdentifier).toBeDefined();
        expect(store.localesStatus).toBeDefined();
        expect(store.schemeActions).toBeDefined();
        // UI Feature
        expect(store.view).toBeDefined();
        expect(store.lastTab).toBeDefined();
        expect(store.isSidebarOpen).toBeDefined();
        expect(store.activeTab).toBeDefined();
        expect(store.activeSidebarTab).toBeDefined();
        // History Feature - Push Publish History
        expect(store.pushPublishHistory).toBeDefined();
        expect(store.pushPublishHistoryPagination).toBeDefined();
        expect(store.pushPublishHistoryStatus).toBeDefined();
        // Methods
        expect(store.initializeNewContent).toBeDefined();
        expect(store.initializeExistingContent).toBeDefined();
        expect(store.initialize).toBeDefined();
        expect(store.loadPushPublishHistory).toBeDefined();
        expect(store.clearPushPublishHistory).toBeDefined();
        expect(store.deletePushPublishHistory).toBeDefined();
    });

    describe('initialize', () => {
        it('should initialize existing content when the host resolves an inode', () => {
            mockHost.resolveIdentity.mockReturnValue({ inode: 'test-inode-123' });

            const mockContentlet: Partial<DotCMSContentlet> = {
                inode: 'test-inode-123',
                contentType: 'testType'
            };
            spectator
                .inject(DotEditContentService)
                .getContentById.mockReturnValue(of(mockContentlet as DotCMSContentlet));
            spectator
                .inject(DotContentTypeService)
                .getContentTypeWithRender.mockReturnValue(of({} as DotCMSContentType));
            spectator.inject(DotWorkflowsActionsService).getByInode.mockReturnValue(of([]));
            spectator.inject(DotWorkflowsActionsService).getWorkFlowActions.mockReturnValue(of([]));
            spectator
                .inject(DotWorkflowService)
                .getWorkflowStatus.mockReturnValue(of({} as DotCMSWorkflowStatus));

            store.initialize();

            expect(spectator.inject(DotEditContentService).getContentById).toHaveBeenCalledWith({
                id: 'test-inode-123',
                depth: DotContentletDepths.TWO
            });
        });

        // The variant the host resolved is kept so every save fires in it (#38303, FR-022).
        it('should keep the experiment variant the host resolves', () => {
            mockHost.resolveIdentity.mockReturnValue({
                inode: 'test-inode-123',
                variantName: 'variant-a'
            });
            spectator
                .inject(DotEditContentService)
                .getContentById.mockReturnValue(
                    of({ inode: 'test-inode-123', contentType: 'testType' } as DotCMSContentlet)
                );
            spectator
                .inject(DotContentTypeService)
                .getContentTypeWithRender.mockReturnValue(of({} as DotCMSContentType));
            spectator.inject(DotWorkflowsActionsService).getByInode.mockReturnValue(of([]));
            spectator.inject(DotWorkflowsActionsService).getWorkFlowActions.mockReturnValue(of([]));
            spectator
                .inject(DotWorkflowService)
                .getWorkflowStatus.mockReturnValue(of({} as DotCMSWorkflowStatus));

            store.initialize();

            expect(store.variantName()).toBe('variant-a');
        });

        it('should keep no variant when the host resolves none', () => {
            mockHost.resolveIdentity.mockReturnValue({ contentTypeId: 'test-content-type' });
            spectator
                .inject(DotContentTypeService)
                .getContentTypeWithRender.mockReturnValue(of({} as DotCMSContentType));
            spectator.inject(DotWorkflowsActionsService).getDefaultActions.mockReturnValue(of([]));

            store.initialize();

            expect(store.variantName()).toBeNull();
        });

        it('should initialize new content when the host resolves a contentTypeId', () => {
            mockHost.resolveIdentity.mockReturnValue({ contentTypeId: 'test-content-type' });

            const mockContentType: Partial<DotCMSContentType> = {
                id: 'test-content-type',
                name: 'Test Type'
            };
            spectator
                .inject(DotContentTypeService)
                .getContentTypeWithRender.mockReturnValue(of(mockContentType as DotCMSContentType));
            spectator.inject(DotWorkflowsActionsService).getDefaultActions.mockReturnValue(of([]));

            store.initialize();

            expect(
                spectator.inject(DotContentTypeService).getContentTypeWithRender
            ).toHaveBeenCalledWith('test-content-type');
            // An inode was not resolved, so existing-content loading is not triggered.
            expect(spectator.inject(DotEditContentService).getContentById).not.toHaveBeenCalled();
        });

        it('should prioritize inode over contentTypeId when the host resolves both', () => {
            mockHost.resolveIdentity.mockReturnValue({
                inode: 'test-inode-123',
                contentTypeId: 'test-content-type'
            });

            spectator
                .inject(DotEditContentService)
                .getContentById.mockReturnValue(
                    of({ inode: 'test-inode-123' } as DotCMSContentlet)
                );
            spectator
                .inject(DotContentTypeService)
                .getContentTypeWithRender.mockReturnValue(of({} as DotCMSContentType));
            spectator.inject(DotWorkflowsActionsService).getByInode.mockReturnValue(of([]));
            spectator.inject(DotWorkflowsActionsService).getWorkFlowActions.mockReturnValue(of([]));
            spectator
                .inject(DotWorkflowService)
                .getWorkflowStatus.mockReturnValue(of({} as DotCMSWorkflowStatus));

            store.initialize();

            expect(spectator.inject(DotEditContentService).getContentById).toHaveBeenCalled();
        });

        it('should store folderPath resolved by the host', () => {
            mockHost.resolveIdentity.mockReturnValue({
                contentTypeId: 'test-content-type',
                folderPath: 'default/level1/level2/'
            });

            spectator
                .inject(DotContentTypeService)
                .getContentTypeWithRender.mockReturnValue(of({} as DotCMSContentType));
            spectator.inject(DotWorkflowsActionsService).getDefaultActions.mockReturnValue(of([]));

            store.initialize();

            expect(store.folderPath()).toBe('default/level1/level2/');
        });

        it('should keep folderPath null when the host resolves no folderPath', () => {
            mockHost.resolveIdentity.mockReturnValue({ contentTypeId: 'test-content-type' });

            spectator
                .inject(DotContentTypeService)
                .getContentTypeWithRender.mockReturnValue(of({} as DotCMSContentType));
            spectator.inject(DotWorkflowsActionsService).getDefaultActions.mockReturnValue(of([]));

            store.initialize();

            expect(store.folderPath()).toBeNull();
        });
    });

    // The lock notice is in the sidebar, so a sidebar the author keeps closed opens for an item
    // someone else locked, once the content is loaded and the release permission is known. The
    // store does it itself, in its final hook, where the lock and the sidebar are both in
    // scope (#38655).
    describe('opening the sidebar for content another user locked', () => {
        // No identifier: the sidebar sections (reference pages, activities) are not loaded.
        const lockedByJohn = {
            inode: 'inode-1',
            locked: true,
            lockedBy: { userId: '123', firstName: 'John', lastName: 'Doe' }
        } as unknown as DotCMSContentlet;

        // Every contentlet change reloads the workflow actions.
        beforeEach(() => {
            spectator.inject(DotWorkflowsActionsService).getByInode.mockReturnValue(of([]));
        });

        /** Content locked by John, seen by user 456, with the sidebar saved closed. */
        const openLockedContent = (contentStatus: ComponentStatus = ComponentStatus.LOADED) => {
            // Let withStoredState load the saved sidebar first, so it doesn't undo the patch below.
            spectator.flushEffects();
            loggedUser.set({ userId: '456' } as DotCurrentUser);
            patchState(unprotected(store), {
                contentStatus,
                editMode: 'edit',
                contentlet: lockedByJohn,
                isSidebarOpenSaved: false
            });
            spectator.flushEffects();
        };

        it('opens it for this item once the release permission is known, without saving it', () => {
            openLockedContent();

            expect(store.canLock()).toBe(false);
            expect(store.isSidebarOpen()).toBe(true);
            expect(store.sidebarOpenOverride()).toBe(true);
            expect(store.isSidebarOpenSaved()).toBe(false);
        });

        it('waits for the release permission', () => {
            vi.spyOn(spectator.inject(DotContentletService), 'canLock').mockReturnValue(NEVER);
            openLockedContent();

            expect(store.canLock()).toBe(null);
            expect(store.isSidebarOpen()).toBe(false);
        });

        it('waits until the content has loaded', () => {
            openLockedContent(ComponentStatus.LOADING);

            expect(store.isSidebarOpen()).toBe(false);
        });

        it('leaves it closed while copying a locale', () => {
            openLockedContent();
            patchState(unprotected(store), { sidebarOpenOverride: null, editMode: 'translate' });
            spectator.flushEffects();

            expect(store.isSidebarOpen()).toBe(false);
        });

        it('opens it once per item: a sidebar the user closes stays closed', () => {
            openLockedContent();
            store.toggleSidebar();
            spectator.flushEffects();

            // The lock is checked again for the same item.
            patchState(unprotected(store), { contentlet: { ...lockedByJohn } });
            spectator.flushEffects();

            expect(store.isLockedByAnotherUser()).toBe(true);
            expect(store.isSidebarOpen()).toBe(false);
            expect(store.isSidebarOpenSaved()).toBe(false);
        });

        it('does not close it when the lock is released', () => {
            openLockedContent();
            patchState(unprotected(store), { contentlet: { ...lockedByJohn, locked: false } });
            spectator.flushEffects();

            expect(store.isLockedByAnotherUser()).toBe(false);
            expect(store.isSidebarOpen()).toBe(true);
        });
    });
});
