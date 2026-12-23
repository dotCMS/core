import { createServiceFactory, mockProvider, SpectatorService } from '@openng/spectator/vitest';
import { NEVER, of, throwError } from 'rxjs';
import { vi } from 'vitest';

import { HttpErrorResponse, provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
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
    DotCMSContentlet,
    DotCMSContentType,
    DotCMSWorkflowStatus,
    DotContentletCanLock,
    DotContentletDepths,
    DotCurrentUser,
    DotLanguage
} from '@dotcms/dotcms-models';
import {
    createFakeContentlet,
    DOT_SYSTEM_CONFIG_SERVICE_MOCK,
    MOCK_SINGLE_WORKFLOW_ACTIONS
} from '@dotcms/utils-testing';

import { DotEditContentStore } from './edit-content.store';

import { DotEditContentService } from '../services/dot-edit-content.service';
import { EDIT_CONTENT_HOST } from '../services/host/edit-content-host.model';
import { CONTENT_TYPE_MOCK } from '../utils/mocks';

/**
 * Sites (the `Host` content type) take no part in workflows, so the backend never returns an
 * action for them. The editor offers its own Save and Save / Activate instead (#39145).
 */
describe('DotEditContentStore for sites (#39145)', () => {
    let spectator: SpectatorService<InstanceType<typeof DotEditContentStore>>;
    let store: InstanceType<typeof DotEditContentStore>;

    const SITE = createFakeContentlet({
        inode: 'site-inode',
        identifier: 'site-id',
        contentType: 'Host',
        hostName: 'demo.dotcms.com',
        archived: false,
        live: true,
        working: true,
        languageId: 1
    });
    const SCHEME = MOCK_SINGLE_WORKFLOW_ACTIONS[0].scheme;

    const siteType = (workflows: DotCMSContentType['workflows']): DotCMSContentType => ({
        ...CONTENT_TYPE_MOCK,
        id: 'host-type-id',
        name: 'Host',
        variable: 'Host',
        workflows
    });

    const mockHost = {
        resolveIdentity: vi.fn().mockReturnValue({}),
        setContentTitle: vi.fn(),
        addBreadcrumb: vi.fn(),
        goToSavedContent: vi.fn()
    };

    const createService = createServiceFactory({
        service: DotEditContentStore,
        providers: [
            mockProvider(DotHttpErrorManagerService),
            mockProvider(DotEditContentService),
            mockProvider(DotContentTypeService),
            mockProvider(DotWorkflowsActionsService),
            mockProvider(DotWorkflowService),
            mockProvider(DotWorkflowActionsFireService),
            mockProvider(MessageService),
            mockProvider(DotMessageService, { get: vi.fn((key: string) => key) }),
            mockProvider(DotContentletService),
            mockProvider(DotLanguagesService),
            // Asked for as the store starts, before a test can set an answer.
            mockProvider(DotCurrentUserService, {
                getCurrentUser: vi.fn(() => of({ userId: 'me' } as DotCurrentUser))
            }),
            mockProvider(DialogService),
            mockProvider(DotVersionableService),
            mockProvider(ConfirmationService),
            mockProvider(Router),
            mockProvider(DotSiteService),
            mockProvider(DotSystemConfigService, DOT_SYSTEM_CONFIG_SERVICE_MOCK),
            { provide: EDIT_CONTENT_HOST, useValue: mockHost },
            provideHttpClient(),
            provideHttpClientTesting()
        ]
    });

    const answerCanLock = (answer: Partial<DotContentletCanLock> & { canPublish?: boolean }) =>
        spectator
            .inject(DotContentletService)
            .canLock.mockReturnValue(of(answer as DotContentletCanLock));

    const openSite = (type: DotCMSContentType, site: DotCMSContentlet = SITE) => {
        spectator.inject(DotContentTypeService).getContentTypeWithRender.mockReturnValue(of(type));
        spectator.inject(DotEditContentService).getContentById.mockReturnValue(of(site));
        store.initializeExistingContent({ inode: site.inode, depth: DotContentletDepths.TWO });
        spectator.flushEffects();
    };

    const openNewSite = (type: DotCMSContentType) => {
        spectator.inject(DotContentTypeService).getContentTypeWithRender.mockReturnValue(of(type));
        store.initializeNewContent('Host');
        spectator.flushEffects();
    };

    const answerTypePermissions = (permissions: string[]) =>
        spectator
            .inject(DotContentTypeService)
            .getContentTypeWithPermissions.mockReturnValue(
                of({ contentType: siteType([]), permissions })
            );

    const actionIds = () => store.getActions().map(({ id }) => id);

    beforeEach(() => {
        sessionStorage.clear();
        localStorage.clear();
        Object.values(mockHost).forEach((fn) => fn.mockClear());
        spectator = createService();
        store = spectator.service;

        const editContentService = spectator.inject(DotEditContentService);
        editContentService.getReferencePages.mockReturnValue(of(0));
        editContentService.getActivities.mockReturnValue(of([]));
        const emptyPage = {
            entity: [],
            pagination: null,
            errors: [],
            i18nMessagesMap: {},
            messages: [],
            permissions: []
        };
        editContentService.getVersions.mockReturnValue(of(emptyPage));
        editContentService.getPushPublishHistory.mockReturnValue(of(emptyPage));

        const workflowsActionsService = spectator.inject(DotWorkflowsActionsService);
        workflowsActionsService.getByInode.mockReturnValue(of([]));
        workflowsActionsService.getWorkFlowActions.mockReturnValue(of([]));
        workflowsActionsService.getDefaultActions.mockReturnValue(of([]));

        const workflowService = spectator.inject(DotWorkflowService);
        workflowService.getWorkflowStatus.mockReturnValue(
            of({ scheme: null, step: null, task: null } as unknown as DotCMSWorkflowStatus)
        );
        workflowService.getSchemaContentType.mockReturnValue(
            of({ contentTypeSchemes: [], schemes: [] })
        );

        const language = { id: 1, language: 'English', defaultLanguage: true } as DotLanguage;
        spectator.inject(DotContentletService).getLanguages.mockReturnValue(of([language]));
        spectator.inject(DotLanguagesService).get.mockReturnValue(of([language]));
        spectator.inject(DotLanguagesService).getDefault.mockReturnValue(of(language));

        const currentUserService = spectator.inject(DotCurrentUserService);
        currentUserService.hasAccessToPortlet.mockReturnValue(of(true));
        currentUserService.getUserPermissions.mockReturnValue(of({}));

        answerCanLock({ canLock: true, canPublish: true });
        answerTypePermissions(['READ', 'WRITE', 'PUBLISH']);
    });

    describe.each([
        { name: 'with no workflow assigned', workflows: [] },
        { name: 'with a workflow assigned', workflows: [SCHEME] }
    ])('$name', ({ workflows }) => {
        beforeEach(() => {
            if (workflows.length) {
                const service = spectator.inject(DotWorkflowsActionsService);
                service.getWorkFlowActions.mockReturnValue(of(MOCK_SINGLE_WORKFLOW_ACTIONS));
                service.getDefaultActions.mockReturnValue(of(MOCK_SINGLE_WORKFLOW_ACTIONS));
            }
        });

        it('should offer Save and Save / Activate on an existing site', () => {
            openSite(siteType(workflows));

            expect(store.getActions().map(({ id, name }) => ({ id, name }))).toEqual([
                { id: 'EDIT', name: 'Save' },
                { id: 'PUBLISH', name: 'Save-Activate' }
            ]);
            expect(store.showWorkflowActions()).toBe(true);
            expect(store.workflowSelectionState()).toBe('ok');
        });

        it('should offer only Save and Save / Activate on a new site', () => {
            openNewSite(siteType(workflows));

            expect(actionIds()).toEqual(['EDIT', 'PUBLISH']);
            expect(store.workflowSelectionState()).toBe('ok');
            expect(store.canSwitchWorkflow()).toBe(false);
        });

        it('should never ask to assign a workflow when no action is available', () => {
            answerCanLock({ canLock: true, canPublish: false });
            openSite(siteType(workflows));

            expect(store.workflowSelectionState()).toBe('none');
            expect(
                spectator.inject(DotCurrentUserService).getUserPermissions
            ).not.toHaveBeenCalled();
            expect(
                spectator.inject(DotWorkflowService).getSchemaContentType
            ).not.toHaveBeenCalled();
        });
    });

    describe('when the actions are offered', () => {
        it('should offer the same actions on an inactive site', () => {
            openSite(siteType([]), { ...SITE, live: false });

            expect(actionIds()).toEqual(['EDIT', 'PUBLISH']);
        });

        it('should offer none on an archived site', () => {
            openSite(siteType([]), { ...SITE, archived: true });

            expect(actionIds()).toEqual([]);
        });

        it('should offer none to a user who may not publish the site', () => {
            answerCanLock({ canLock: true, canPublish: false });
            openSite(siteType([]));

            expect(actionIds()).toEqual([]);
        });

        it('should be read-only, with no action, for a user who may not edit the site', () => {
            answerCanLock({ canLock: false, canPublish: true });
            openSite(siteType([]));

            expect(actionIds()).toEqual([]);
            expect(store.isReadOnly()).toBe(true);
        });
    });

    // A new site has no permissions of its own yet, so the ones on the content type decide.
    describe('publish permission on a new site', () => {
        it('should offer none to a user who may not publish sites', () => {
            answerTypePermissions(['READ', 'WRITE']);
            openNewSite(siteType([]));

            expect(
                spectator.inject(DotContentTypeService).getContentTypeWithPermissions
            ).toHaveBeenCalledWith('Host');
            expect(actionIds()).toEqual([]);
            expect(store.workflowSelectionState()).toBe('none');
        });

        it('should offer none until the permission is known', () => {
            spectator
                .inject(DotContentTypeService)
                .getContentTypeWithPermissions.mockReturnValue(NEVER);
            openNewSite(siteType([]));

            expect(actionIds()).toEqual([]);
        });

        it('should leave it to the save when the check fails', () => {
            const warn = vi.spyOn(console, 'warn').mockImplementation(() => undefined);
            spectator
                .inject(DotContentTypeService)
                .getContentTypeWithPermissions.mockReturnValue(
                    throwError(() => new HttpErrorResponse({ status: 500 }))
                );
            openNewSite(siteType([]));

            expect(actionIds()).toEqual(['EDIT', 'PUBLISH']);
            expect(warn).toHaveBeenCalled();
            warn.mockRestore();
        });

        it('should not ask for it on a saved site, which has its own', () => {
            answerTypePermissions(['READ']);
            openSite(siteType([]));

            expect(
                spectator.inject(DotContentTypeService).getContentTypeWithPermissions
            ).not.toHaveBeenCalled();
            expect(actionIds()).toEqual(['EDIT', 'PUBLISH']);
        });

        it('should not ask for it on new content of another type', () => {
            openNewSite({ ...CONTENT_TYPE_MOCK, workflows: [SCHEME] });

            expect(
                spectator.inject(DotContentTypeService).getContentTypeWithPermissions
            ).not.toHaveBeenCalled();
        });
    });

    describe('saving', () => {
        const SAVED = { ...SITE, inode: 'new-inode' };
        const options = (actionId: string) => ({
            actionId,
            inode: SITE.inode,
            data: { contentlet: { contentType: 'Host', hostName: 'demo.dotcms.com' } }
        });

        it.each(['EDIT', 'PUBLISH'])('should fire %s as a system action', (actionId) => {
            const fireService = spectator.inject(DotWorkflowActionsFireService);
            fireService.fireSystemAction.mockReturnValue(of(SAVED));
            openSite(siteType([]));
            spectator.inject(DotEditContentService).getContentById.mockReturnValue(of(SAVED));

            store.fireWorkflowAction(options(actionId));

            expect(fireService.fireSystemAction).toHaveBeenCalledWith(options(actionId));
            expect(fireService.fireTo).not.toHaveBeenCalled();
            expect(store.contentlet()?.inode).toBe('new-inode');
            expect(store.state()).toBe(ComponentStatus.LOADED);
        });

        it('should show the server error and keep the site editable', () => {
            const error = new HttpErrorResponse({ status: 400 });
            spectator
                .inject(DotWorkflowActionsFireService)
                .fireSystemAction.mockReturnValue(throwError(() => error));
            openSite(siteType([]));

            store.fireWorkflowAction(options('EDIT'));

            expect(spectator.inject(DotHttpErrorManagerService).handle).toHaveBeenCalledWith(error);
            expect(store.contentlet()?.inode).toBe(SITE.inode);
            expect(store.isFormEditable()).toBe(true);
        });
    });

    describe('sections that do not apply', () => {
        it('should not request references or comments, nor wait for them', () => {
            openSite(siteType([]));

            const service = spectator.inject(DotEditContentService);
            expect(service.getReferencePages).not.toHaveBeenCalled();
            expect(service.getActivities).not.toHaveBeenCalled();
            expect(store.isFullyLoaded()).toBe(true);
        });

        it('should open Actions when the remembered sidebar tab is Comments', () => {
            store.setActiveSidebarTab(2);
            openSite(siteType([]));

            expect(store.activeSidebarTab()).toBe(0);
            // The preference stays, for other content.
            expect(store.uiState().activeSidebarTab).toBe(2);
        });

        it('should keep the language the save sends', () => {
            openSite(siteType([]));

            expect(store.currentLocale()?.id).toBe(1);
            expect(store.currentIdentifier()).toBe('site-id');
        });
    });

    describe('rules', () => {
        it('should offer rules to a user with access to the Rules portlet', () => {
            openSite(siteType([]));

            expect(store.canSeeRules()).toBe(true);
        });

        it('should not offer rules when the access check fails', () => {
            const warn = vi.spyOn(console, 'warn').mockImplementation(() => undefined);
            spectator
                .inject(DotCurrentUserService)
                .hasAccessToPortlet.mockReturnValue(
                    throwError(() => new HttpErrorResponse({ status: 500 }))
                );
            openSite(siteType([]));

            expect(store.canSeeRules()).toBe(false);
            expect(warn).toHaveBeenCalled();
            warn.mockRestore();
        });

        it('should not offer rules without that access', () => {
            spectator.inject(DotCurrentUserService).hasAccessToPortlet.mockReturnValue(of(false));
            openSite(siteType([]));

            expect(store.canSeeRules()).toBe(false);
        });
    });

    it('should leave other content types unchanged', () => {
        const type = { ...CONTENT_TYPE_MOCK, workflows: [SCHEME] };
        const action = MOCK_SINGLE_WORKFLOW_ACTIONS[0].action;
        const service = spectator.inject(DotWorkflowsActionsService);
        service.getWorkFlowActions.mockReturnValue(of(MOCK_SINGLE_WORKFLOW_ACTIONS));
        service.getByInode.mockReturnValue(of([{ ...action, schemeId: SCHEME.id }]));
        answerCanLock({ canLock: true, canPublish: false });

        openSite(type, { ...SITE, contentType: type.variable });

        expect(actionIds()).toEqual([action.id]);
        expect(store.hiddenSections()).toEqual([]);
        expect(spectator.inject(DotEditContentService).getReferencePages).toHaveBeenCalled();
        expect(spectator.inject(DotEditContentService).getActivities).toHaveBeenCalled();
    });
});
