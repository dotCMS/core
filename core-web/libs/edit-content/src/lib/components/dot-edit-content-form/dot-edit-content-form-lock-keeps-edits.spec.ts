import {
    createComponentFactory,
    mockProvider,
    Spectator,
    SpyObject
} from '@openng/spectator/vitest';
import { of } from 'rxjs';
import { expect, vi } from 'vitest';

import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { signal } from '@angular/core';
import { ActivatedRoute, Router } from '@angular/router';

import { ConfirmationService, MessageService } from 'primeng/api';
import { DialogService } from 'primeng/dynamicdialog';

import {
    DotContentletService,
    DotContentTypeService,
    DotCurrentUserService,
    DotFormatDateService,
    DotHttpErrorManagerService,
    DotMessageService,
    DotSystemConfigService,
    DotVersionableService,
    DotWizardService,
    DotWorkflowActionsFireService,
    DotWorkflowEventHandlerService,
    DotWorkflowsActionsService,
    DotWorkflowService
} from '@dotcms/data-access';
import {
    DotCurrentUser,
    DotCMSContentlet,
    DotCMSContentType,
    DotCMSWorkflowAction,
    DotContentletCanLock,
    DotContentletDepths
} from '@dotcms/dotcms-models';
import { GlobalStore } from '@dotcms/store';
import {
    DotFormatDateServiceMock,
    MOCK_SINGLE_WORKFLOW_ACTIONS,
    mockMatchMedia
} from '@dotcms/utils-testing';

import { DotEditContentFormComponent } from './dot-edit-content-form.component';

import { DotEditContentService } from '../../services/dot-edit-content.service';
import { EDIT_CONTENT_HOST } from '../../services/host/edit-content-host.model';
import { DotEditContentStore } from '../../store/edit-content.store';
import {
    MOCK_CONTENTLET_1_TAB,
    MOCK_CONTENTTYPE_1_TAB,
    MOCK_WORKFLOW_ACTIONS_NEW_ITEMNTTYPE_1_TAB,
    MOCK_WORKFLOW_STATUS
} from '../../utils/edit-content.mock';
import {
    MULTI_SELECT_FIELD_MOCK,
    RELATIONSHIP_FIELD_MOCK,
    SELECT_FIELD_TEXT_MOCK,
    TAG_FIELD_MOCK
} from '../../utils/mocks';

/**
 * #38858 defect 5: pending edits survive Lock and Unlock and reach the next Save.
 *
 * Lock and unlock don't reload the content: they merge the lock fields into a new contentlet
 * object (`lock.feature.ts`). These tests pin that the form keeps its controls (no rebuild from
 * the server copy) and that the Save after the toggle sends the author's values.
 */
describe('DotEditContentFormComponent: edits survive Lock / Unlock (#38858)', () => {
    let spectator: Spectator<DotEditContentFormComponent>;
    let store: InstanceType<typeof DotEditContentStore>;
    let dotContentletService: SpyObject<DotContentletService>;
    let workflowActionsFireService: SpyObject<DotWorkflowActionsFireService>;

    // The added fields sit only in `fields`, not in the layout: the form builds their controls
    // without rendering the field components (their own lock behaviour is covered in their
    // specs, e.g. the relationship field's R5 cases).
    const CONTENT_TYPE: DotCMSContentType = {
        ...MOCK_CONTENTTYPE_1_TAB,
        fields: [
            ...MOCK_CONTENTTYPE_1_TAB.fields,
            RELATIONSHIP_FIELD_MOCK,
            SELECT_FIELD_TEXT_MOCK,
            MULTI_SELECT_FIELD_MOCK,
            TAG_FIELD_MOCK
        ]
    };

    const SAVED_CONTENTLET: DotCMSContentlet = {
        ...MOCK_CONTENTLET_1_TAB,
        [RELATIONSHIP_FIELD_MOCK.variable]: 'saved-1',
        [SELECT_FIELD_TEXT_MOCK.variable]: 'saved-option',
        [MULTI_SELECT_FIELD_MOCK.variable]: 'saved-a',
        [TAG_FIELD_MOCK.variable]: 'saved-tag'
    };

    const EDITS = {
        [RELATIONSHIP_FIELD_MOCK.variable]: 'saved-1,added-2',
        [SELECT_FIELD_TEXT_MOCK.variable]: 'edited-option',
        [MULTI_SELECT_FIELD_MOCK.variable]: ['saved-a', 'added-b'],
        [TAG_FIELD_MOCK.variable]: ['saved-tag', 'added-tag']
    };

    // What the Save sends for EDITS (multi-select and tags are flattened to CSV).
    const EXPECTED_PAYLOAD = {
        [RELATIONSHIP_FIELD_MOCK.variable]: 'saved-1,added-2',
        [SELECT_FIELD_TEXT_MOCK.variable]: 'edited-option',
        [MULTI_SELECT_FIELD_MOCK.variable]: 'saved-a,added-b',
        [TAG_FIELD_MOCK.variable]: 'saved-tag,added-tag'
    };

    const EMPTY_PAGE = {
        entity: [],
        pagination: null,
        errors: [],
        i18nMessagesMap: {},
        messages: [],
        permissions: []
    };

    const createComponent = createComponentFactory({
        component: DotEditContentFormComponent,
        providers: [
            DotEditContentStore,
            {
                provide: EDIT_CONTENT_HOST,
                useValue: {
                    setContentTitle: vi.fn(),
                    addBreadcrumb: vi.fn(),
                    goToSavedContent: vi.fn(),
                    leaveDeletedContent: vi.fn(),
                    goToRestoredVersion: vi.fn(),
                    reportLockChanged: vi.fn()
                }
            },
            { provide: DotFormatDateService, useClass: DotFormatDateServiceMock },
            mockProvider(DotWorkflowsActionsService, {
                getByInode: vi.fn().mockReturnValue(of(MOCK_WORKFLOW_ACTIONS_NEW_ITEMNTTYPE_1_TAB)),
                getWorkFlowActions: vi.fn().mockReturnValue(of(MOCK_SINGLE_WORKFLOW_ACTIONS))
            }),
            mockProvider(DotWorkflowActionsFireService),
            mockProvider(DotEditContentService, {
                getContentById: vi.fn().mockReturnValue(of(SAVED_CONTENTLET)),
                getReferencePages: vi.fn().mockReturnValue(of(0)),
                getActivities: vi.fn().mockReturnValue(of([])),
                // The sidebar's history panel loads on content load.
                getVersions: vi.fn().mockReturnValue(of(EMPTY_PAGE)),
                getPushPublishHistory: vi.fn().mockReturnValue(of(EMPTY_PAGE))
            }),
            mockProvider(DotContentTypeService, {
                getContentTypeWithRender: vi.fn().mockReturnValue(of(CONTENT_TYPE))
            }),
            mockProvider(DotHttpErrorManagerService),
            mockProvider(DotMessageService),
            mockProvider(Router),
            mockProvider(DotWorkflowService, {
                getWorkflowStatus: vi.fn().mockReturnValue(of(MOCK_WORKFLOW_STATUS))
            }),
            mockProvider(DotContentletService),
            mockProvider(MessageService),
            ConfirmationService,
            mockProvider(DialogService),
            mockProvider(DotWorkflowEventHandlerService, {
                containsPushPublish: vi.fn().mockReturnValue(false)
            }),
            mockProvider(DotWizardService),
            mockProvider(DotVersionableService),
            mockProvider(GlobalStore, {
                // The editor reads the logged user from here (lock owner, workflow permissions).
                loggedUser: signal({ userId: '123' } as DotCurrentUser),
                loadCurrentSite: vi.fn(),
                siteDetails: vi.fn().mockReturnValue(null),
                addNewBreadcrumb: vi.fn()
            }),
            {
                provide: ActivatedRoute,
                useValue: {
                    get snapshot() {
                        return { params: { id: undefined, contentType: undefined } };
                    }
                }
            },
            {
                provide: DotCurrentUserService,
                useValue: {
                    getCurrentUser: () => of({ userId: '123', userName: 'John Doe' })
                }
            },
            mockProvider(DotSystemConfigService, {
                getSystemConfig: vi.fn().mockReturnValue(of({}))
            }),
            provideHttpClient(),
            provideHttpClientTesting()
        ]
    });

    /** Fires Save the way the layout does, through the form's public method. */
    const save = (): void => {
        spectator.component.fireWorkflowAction({
            workflow: { id: 'save-action' } as DotCMSWorkflowAction,
            inode: SAVED_CONTENTLET.inode,
            contentType: SAVED_CONTENTLET.contentType,
            languageId: String(SAVED_CONTENTLET.languageId),
            identifier: SAVED_CONTENTLET.identifier
        });
    };

    const lastSavedContentlet = (): Record<string, unknown> => {
        const [options] = workflowActionsFireService.fireTo.mock.lastCall ?? [];

        return (options?.data as { contentlet: Record<string, unknown> }).contentlet;
    };

    beforeEach(() => {
        mockMatchMedia();
        spectator = createComponent({ detectChanges: false });
        store = spectator.inject(DotEditContentStore);
        dotContentletService = spectator.inject(DotContentletService);
        workflowActionsFireService = spectator.inject(DotWorkflowActionsFireService);

        dotContentletService.canLock.mockReturnValue(of({ canLock: true } as DotContentletCanLock));
        // As the API answers: the same content plus the lock fields, always a new object.
        dotContentletService.lockContent.mockImplementation(() =>
            of({
                ...SAVED_CONTENTLET,
                locked: true,
                lockedBy: '123',
                lockedByName: 'John Doe'
            } as DotCMSContentlet)
        );
        dotContentletService.unlockContent.mockImplementation(() =>
            of({
                ...SAVED_CONTENTLET,
                locked: false,
                lockedBy: undefined,
                lockedByName: undefined
            } as DotCMSContentlet)
        );
        workflowActionsFireService.fireTo.mockReturnValue(of(SAVED_CONTENTLET));

        store.initializeExistingContent({
            inode: SAVED_CONTENTLET.inode,
            depth: DotContentletDepths.ONE
        });
        spectator.detectChanges();

        spectator.component.form.patchValue(EDITS);
        spectator.detectChanges();
    });

    afterEach(() => {
        vi.clearAllMocks();
    });

    it.each([
        ['Lock', () => store.lockContent()],
        ['Unlock', () => store.unlockContent()],
        [
            'Lock then Unlock',
            () => {
                store.lockContent();
                spectator.detectChanges();
                store.unlockContent();
            }
        ]
    ])('should keep every pending edit in the form after %s', (_label, toggle) => {
        const form = spectator.component.form;

        toggle();
        spectator.detectChanges();

        // Same FormGroup (no rebuild from the server copy), same values.
        expect(spectator.component.form).toBe(form);
        expect(form.getRawValue()).toEqual(expect.objectContaining(EDITS));
    });

    it.each([
        ['Lock', () => store.lockContent()],
        ['Unlock', () => store.unlockContent()]
    ])('should send the pending edits with the Save after %s', (_label, toggle) => {
        toggle();
        spectator.detectChanges();

        save();

        expect(workflowActionsFireService.fireTo).toHaveBeenCalledTimes(1);
        expect(lastSavedContentlet()).toEqual(expect.objectContaining(EXPECTED_PAYLOAD));
    });
});
