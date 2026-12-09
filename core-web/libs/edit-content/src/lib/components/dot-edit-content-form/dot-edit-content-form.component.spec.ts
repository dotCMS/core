import { patchState } from '@ngrx/signals';
import { unprotected } from '@ngrx/signals/testing';
import {
    byTestId,
    createComponentFactory,
    mockProvider,
    Spectator,
    SpyObject
} from '@openng/spectator/vitest';
import { of, Subject } from 'rxjs';
import { Mock, MockInstance, expect, vi } from 'vitest';

import { HttpErrorResponse, provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { NgZone, signal } from '@angular/core';
import { fakeAsync, flush, tick } from '@angular/core/testing';
import { FormControl, ValidatorFn, Validators } from '@angular/forms';
import { ActivatedRoute, Router } from '@angular/router';

import { ConfirmationService, MessageService } from 'primeng/api';
import { DialogService } from 'primeng/dynamicdialog';
import { Tab, Tabs } from 'primeng/tabs';

import {
    DotContentletService,
    DotContentTypeService,
    DotCurrentUserService,
    DotFireActionOptions,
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
    ComponentStatus,
    DotCMSBaseTypesContentTypes,
    DotCMSContentlet,
    DotCMSContentType,
    DotCMSContentTypeField,
    DotCMSWorkflowAction,
    DotContentletCanLock,
    DotContentletDepths,
    DotPagination,
    TreeNodeItem
} from '@dotcms/dotcms-models';
import { createFormBridge } from '@dotcms/edit-content-bridge';
import { GlobalStore } from '@dotcms/store';
import { DotBrowsingService, DotContentletStatusBadgeComponent } from '@dotcms/ui';
import {
    DotFormatDateServiceMock,
    MOCK_SINGLE_WORKFLOW_ACTIONS,
    mockMatchMedia
} from '@dotcms/utils-testing';

import { DotEditContentCommandBarActionsComponent } from './components/dot-edit-content-command-bar-actions/dot-edit-content-command-bar-actions.component';
import { DotEditContentFormComponent } from './dot-edit-content-form.component';

import { DotHostFolderFieldComponent } from '../../fields/dot-edit-content-host-folder-field/components/host-folder-field/host-folder-field.component';
import { DotRelationshipFieldComponent } from '../../fields/dot-edit-content-relationship-field/components/dot-relationship-field/dot-relationship-field.component';
import { RelationshipFieldService } from '../../fields/dot-edit-content-relationship-field/store/relationship-field.service';
import { DISABLED_WYSIWYG_FIELD } from '../../models/disabledWYSIWYG.constant';
import {
    FIELD_INTERACTION_EVENT,
    FieldInteractionDetail
} from '../../models/dot-edit-content-form.interface';
import { DotEditContentService } from '../../services/dot-edit-content.service';
import { EDIT_CONTENT_HOST } from '../../services/host/edit-content-host.model';
import { DotEditContentStore } from '../../store/edit-content.store';
import {
    MOCK_CONTENTLET_1_TAB as MOCK_CONTENTLET_1_OR_2_TABS,
    MOCK_CONTENTLET_WITHOUT_DISABLED_WYSIWYG,
    MOCK_CONTENTTYPE_1_TAB,
    MOCK_CONTENTTYPE_2_TABS,
    MOCK_WORKFLOW_ACTIONS_NEW_ITEMNTTYPE_1_TAB,
    MOCK_WORKFLOW_STATUS
} from '../../utils/edit-content.mock';
import { forwardFieldInteractions } from '../../utils/field-interaction.util';
import { generatePageEditUrl, generatePreviewUrl } from '../../utils/functions.util';
import {
    CHECKBOX_FIELD_MOCK,
    HOST_FOLDER_TEXT_MOCK,
    RELATIONSHIP_FIELD_MOCK
} from '../../utils/mocks';
import { DotEditContentFieldComponent } from '../dot-edit-content-field/dot-edit-content-field.component';

describe('DotFormComponent', () => {
    let spectator: Spectator<DotEditContentFormComponent>;
    let component: DotEditContentFormComponent;
    let store: InstanceType<typeof DotEditContentStore>;
    let dotContentTypeService: SpyObject<DotContentTypeService>;
    let workflowActionsService: SpyObject<DotWorkflowsActionsService>;
    let workflowActionsFireService: SpyObject<DotWorkflowActionsFireService>;
    let dotEditContentService: SpyObject<DotEditContentService>;
    let dotWorkflowService: SpyObject<DotWorkflowService>;
    let dotContentletService: SpyObject<DotContentletService>;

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
                    goToRestoredVersion: vi.fn()
                }
            },
            { provide: DotFormatDateService, useClass: DotFormatDateServiceMock },
            // Due using the store directly
            mockProvider(DotWorkflowsActionsService),
            mockProvider(DotWorkflowActionsFireService),
            mockProvider(DotEditContentService),
            mockProvider(DotContentTypeService),
            mockProvider(DotHttpErrorManagerService),
            mockProvider(DotMessageService),
            mockProvider(Router),
            mockProvider(DotWorkflowService),
            mockProvider(DotContentletService),
            mockProvider(MessageService),
            ConfirmationService,
            mockProvider(DialogService),
            mockProvider(DotWorkflowEventHandlerService),
            mockProvider(DotWizardService, {
                open: vi.fn().mockReturnValue(of({}))
            }),
            mockProvider(DotMessageService),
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
                    // Provide an empty snapshot to bypass the Store's onInit,
                    // allowing direct method calls for testing
                    get snapshot() {
                        return { params: { id: undefined, contentType: undefined } };
                    }
                }
            },
            {
                provide: DotCurrentUserService,
                useValue: {
                    getCurrentUser: () =>
                        of({
                            userId: '123',
                            userName: 'John Doe'
                        })
                }
            },
            mockProvider(DotSystemConfigService, {
                getSystemConfig: vi.fn().mockReturnValue(
                    of({
                        logos: { loginScreen: '/assets/logo.png', navBar: 'NA' },
                        colors: { primary: '#000000', secondary: '#FFFFFF', background: '#F5F5F5' },
                        releaseInfo: { buildDate: 'Jan 01, 2025', version: 'test' },
                        systemTimezone: {
                            id: 'UTC',
                            label: 'Coordinated Universal Time',
                            offset: 0
                        },
                        languages: [
                            {
                                country: 'United States',
                                countryCode: 'US',
                                id: 1,
                                isoCode: 'en-us',
                                language: 'English',
                                languageCode: 'en'
                            }
                        ],
                        license: {
                            displayServerId: 'serverId',
                            isCommunity: true,
                            level: 100,
                            levelName: 'COMMUNITY'
                        },
                        cluster: { clusterId: 'cluster-id', companyKeyDigest: 'digest' }
                    })
                )
            }),
            provideHttpClient(),
            provideHttpClientTesting()
        ]
    });

    beforeEach(() => {
        mockMatchMedia();
        spectator = createComponent({ detectChanges: false });
        component = spectator.component;
        store = spectator.inject(DotEditContentStore);

        dotContentTypeService = spectator.inject(DotContentTypeService);
        workflowActionsService = spectator.inject(DotWorkflowsActionsService);
        dotEditContentService = spectator.inject(DotEditContentService);
        workflowActionsFireService = spectator.inject(DotWorkflowActionsFireService);
        dotWorkflowService = spectator.inject(DotWorkflowService);
        dotContentletService = spectator.inject(DotContentletService);

        // `mockProvider` registers its vi.fn()s at factory level, so any test that swaps an
        // implementation keeps it for the rest of the file — `vi.clearAllMocks()` below clears
        // call data but not implementations. Re-establishing the defaults here makes every test
        // start from the same state regardless of declaration order.
        (spectator.inject(DotWizardService).open as Mock).mockReturnValue(of({}));

        const workflowEventHandler = spectator.inject(DotWorkflowEventHandlerService);
        (workflowEventHandler.containsPushPublish as Mock).mockReturnValue(false);
        (workflowEventHandler.checkPublishEnvironments as Mock).mockReturnValue(of(true));
        (workflowEventHandler.processWorkflowPayload as Mock).mockReturnValue(undefined);
    });

    afterEach(() => {
        vi.clearAllMocks();
    });

    describe('Form creation and validation', () => {
        beforeEach(() => {
            dotContentTypeService.getContentTypeWithRender.mockReturnValue(
                of(MOCK_CONTENTTYPE_1_TAB)
            );
            workflowActionsService.getByInode.mockReturnValue(
                of(MOCK_WORKFLOW_ACTIONS_NEW_ITEMNTTYPE_1_TAB)
            );
            dotEditContentService.getContentById.mockReturnValue(of(MOCK_CONTENTLET_1_OR_2_TABS));
            workflowActionsService.getWorkFlowActions.mockReturnValue(
                of(MOCK_SINGLE_WORKFLOW_ACTIONS)
            );
            dotWorkflowService.getWorkflowStatus.mockReturnValue(of(MOCK_WORKFLOW_STATUS));
            dotContentletService.canLock.mockReturnValue(
                of({ canLock: true } as DotContentletCanLock)
            );

            store.initializeExistingContent({
                inode: MOCK_CONTENTLET_1_OR_2_TABS.inode,
                depth: DotContentletDepths.ONE
            }); // called with the inode of the contentlet

            spectator.detectChanges();
        });

        it('should initialize form with existing content values', () => {
            expect(component.form.get('text1').value).toBe('content text 1');
            expect(component.form.get('text2').value).toBe('content text 2');
            expect(component.form.get('text3').value).toBe('default value modified');
        });

        it('should override default values with content values', () => {
            // text3 had a default value, but it should be overridden
            expect(component.form.get('text3').value).toBe('default value modified');
        });

        it('should maintain required validators for existing content', () => {
            expect(component.form.get('text1').hasValidator(Validators.required)).toBe(true);
        });

        it('should not create form controls for non-field properties', () => {
            expect(component.form.get('modUser')).toBeFalsy();
            expect(component.form.get('modUserName')).toBeFalsy();
            expect(component.form.get('publishDate')).toBeFalsy();
        });

        it('should create disabledWYSIWYG form control with existing contentlet values', () => {
            const disabledWYSIWYGControl = component.form.get('disabledWYSIWYG');
            expect(disabledWYSIWYGControl).toBeTruthy();
            expect(disabledWYSIWYGControl?.value).toEqual(['wysiwygField1', 'wysiwygField2']);
        });
    });

    // A Checkbox the user cleared comes back from the API with its key absent. The resolver must
    // hand the control null rather than '', because getFinalCastedValue flattens these types with
    // split(',') — '' would become [''], an array of length one that Validators.required accepts,
    // letting a required field submit with nothing selected.
    // See https://github.com/dotCMS/core/issues/35416
    describe('Cleared selection field on saved content', () => {
        const REQUIRED_CHECKBOX: DotCMSContentTypeField = {
            ...CHECKBOX_FIELD_MOCK,
            variable: 'showOnMenu',
            defaultValue: 'true',
            required: true
        };

        const [firstRow, ...otherRows] = MOCK_CONTENTTYPE_1_TAB.layout;
        const [firstColumn, ...otherColumns] = firstRow.columns ?? [];

        const CONTENT_TYPE_WITH_CHECKBOX: DotCMSContentType = {
            ...MOCK_CONTENTTYPE_1_TAB,
            fields: [...MOCK_CONTENTTYPE_1_TAB.fields, REQUIRED_CHECKBOX],
            layout: [
                {
                    ...firstRow,
                    columns: [
                        { ...firstColumn, fields: [...firstColumn.fields, REQUIRED_CHECKBOX] },
                        ...otherColumns
                    ]
                },
                ...otherRows
            ]
        };

        beforeEach(() => {
            // The saved contentlet deliberately has no showOnMenu key — that is what the API
            // returns once the box has been cleared.
            const savedContentlet = { ...MOCK_CONTENTLET_1_OR_2_TABS };
            delete savedContentlet[REQUIRED_CHECKBOX.variable];

            dotContentTypeService.getContentTypeWithRender.mockReturnValue(
                of(CONTENT_TYPE_WITH_CHECKBOX)
            );
            workflowActionsService.getByInode.mockReturnValue(
                of(MOCK_WORKFLOW_ACTIONS_NEW_ITEMNTTYPE_1_TAB)
            );
            dotEditContentService.getContentById.mockReturnValue(of(savedContentlet));
            workflowActionsService.getWorkFlowActions.mockReturnValue(
                of(MOCK_SINGLE_WORKFLOW_ACTIONS)
            );
            dotWorkflowService.getWorkflowStatus.mockReturnValue(of(MOCK_WORKFLOW_STATUS));
            dotContentletService.canLock.mockReturnValue(
                of({ canLock: true } as DotContentletCanLock)
            );

            store.initializeExistingContent({
                inode: MOCK_CONTENTLET_1_OR_2_TABS.inode,
                depth: DotContentletDepths.ONE
            });

            spectator.detectChanges();
        });

        it('should leave the control empty instead of re-applying the default value', () => {
            const control = component.form.get(REQUIRED_CHECKBOX.variable);

            expect(control).not.toBeNull();
            expect(control?.value).toBeNull();
        });

        it('should keep a required cleared checkbox invalid', () => {
            const control = component.form.get(REQUIRED_CHECKBOX.variable);

            expect(control).not.toBeNull();
            expect(control?.valid).toBe(false);
        });
    });

    describe('New Content', () => {
        beforeEach(() => {
            dotContentTypeService.getContentTypeWithRender.mockReturnValue(
                of(MOCK_CONTENTTYPE_1_TAB)
            );
            workflowActionsService.getDefaultActions.mockReturnValue(
                of(MOCK_SINGLE_WORKFLOW_ACTIONS)
            );
            workflowActionsService.getWorkFlowActions.mockReturnValue(
                of(MOCK_SINGLE_WORKFLOW_ACTIONS)
            );

            dotContentletService.canLock.mockReturnValue(
                of({ canLock: true } as DotContentletCanLock)
            );

            store.initializeNewContent('TestMock');

            spectator.detectChanges();
        });
        it('should initialize text3 with its default value', () => {
            expect(component.form.get('text3').value).toBe('default value');
        });

        it('should initialize the form with empty values', () => {
            expect(component.form.get('text1').value).toBeNull();
            expect(component.form.get('text2').value).toBeNull();
            expect(component.form.get('text3').value).not.toBeNull(); // has default value
            expect(component.form.get('nonexistentField')).toBeFalsy();
        });

        it('should apply validators correctly', () => {
            expect(component.form.get('text1').hasValidator(Validators.required)).toBe(true);
            expect(component.form.get('text2').hasValidator(Validators.required)).toBe(false);
            expect(component.form.get('text3').hasValidator(Validators.required)).toBe(false);
        });

        it('should create disabledWYSIWYG form control with empty array for new content', () => {
            const disabledWYSIWYGControl = component.form.get('disabledWYSIWYG');
            expect(disabledWYSIWYGControl).toBeTruthy();
            expect(disabledWYSIWYGControl?.value).toEqual([]);
        });

        it('should render the correct number of rows, columns and fields', fakeAsync(() => {
            // First, ensure the component is fully initialized
            spectator.detectChanges();

            // Give time for Angular to process any pending tasks
            tick();

            // Find the first tab content
            const form = spectator.query(byTestId('edit-content-form'));
            expect(form).toBeTruthy();

            // If we can directly query the elements even though they are in a tab
            const rows = spectator.queryAll(byTestId('row'));
            const columns = spectator.queryAll(byTestId('column'));
            const fields = spectator.queryAll(byTestId('field'));

            expect(rows.length).toBe(1);
            expect(columns.length).toBe(2);
            expect(fields.length).toBe(3);

            // Clean up any pending async operations
            flush();
        }));
    });

    describe('Field padding and form max-width (issue #36615)', () => {
        // MOCK_CONTENTTYPE_1_TAB has a single row with two columns, i.e. a multi-column tab.
        it('should apply the wider max-width and gap classes for a multi-column layout', () => {
            dotContentTypeService.getContentTypeWithRender.mockReturnValue(
                of(MOCK_CONTENTTYPE_1_TAB)
            );
            workflowActionsService.getDefaultActions.mockReturnValue(
                of(MOCK_SINGLE_WORKFLOW_ACTIONS)
            );
            workflowActionsService.getWorkFlowActions.mockReturnValue(
                of(MOCK_SINGLE_WORKFLOW_ACTIONS)
            );
            dotContentletService.canLock.mockReturnValue(
                of({ canLock: true } as DotContentletCanLock)
            );

            store.initializeNewContent('TestMock');
            spectator.detectChanges();

            const container = spectator.query(byTestId('tab-layout-container'));
            expect(container?.classList.contains('max-w-343')).toBe(true);
            expect(container?.classList.contains('max-w-206')).toBe(false);
            expect(container?.classList.contains('mx-auto')).toBe(true);

            // The vertical rhythm comes from the global `.form .fields` rule (#37460), so the
            // stacking containers carry `fields` rather than a gap of their own. Only the
            // horizontal gap between columns is still written here — `space-y` has no x axis.
            expect(container?.classList.contains('fields')).toBe(true);

            const row = spectator.query(byTestId('row'));
            const column = spectator.query(byTestId('column'));
            expect(row?.classList.contains('gap-5')).toBe(true);
            expect(row?.classList.contains('mb-5')).toBe(false);
            expect(column?.classList.contains('fields')).toBe(true);
        });

        it('should apply the narrower max-width for a single-column layout (every row has exactly one column)', () => {
            const singleColumnRow = MOCK_CONTENTTYPE_1_TAB.layout[0];
            const singleColumnContentType: DotCMSContentType = {
                ...MOCK_CONTENTTYPE_1_TAB,
                layout: [
                    { divider: singleColumnRow.divider, columns: [singleColumnRow.columns[0]] },
                    { divider: singleColumnRow.divider, columns: [singleColumnRow.columns[1]] }
                ]
            };

            dotContentTypeService.getContentTypeWithRender.mockReturnValue(
                of(singleColumnContentType)
            );
            workflowActionsService.getDefaultActions.mockReturnValue(
                of(MOCK_SINGLE_WORKFLOW_ACTIONS)
            );
            workflowActionsService.getWorkFlowActions.mockReturnValue(
                of(MOCK_SINGLE_WORKFLOW_ACTIONS)
            );
            dotContentletService.canLock.mockReturnValue(
                of({ canLock: true } as DotContentletCanLock)
            );

            store.initializeNewContent('TestMock');
            spectator.detectChanges();

            const container = spectator.query(byTestId('tab-layout-container'));
            expect(container?.classList.contains('max-w-206')).toBe(true);
            expect(container?.classList.contains('max-w-286')).toBe(false);
            expect(container?.classList.contains('mx-auto')).toBe(true);

            const rows = spectator.queryAll(byTestId('row'));
            expect(rows.length).toBe(2);
        });
    });

    describe('With multiple tabs and existing content', () => {
        beforeEach(() => {
            dotContentTypeService.getContentTypeWithRender.mockReturnValue(
                of(MOCK_CONTENTTYPE_2_TABS)
            );
            dotEditContentService.getContentById.mockReturnValue(of(MOCK_CONTENTLET_1_OR_2_TABS));
            workflowActionsService.getByInode.mockReturnValue(
                of(MOCK_WORKFLOW_ACTIONS_NEW_ITEMNTTYPE_1_TAB)
            );
            workflowActionsFireService.fireTo.mockReturnValue(of(MOCK_CONTENTLET_1_OR_2_TABS));
            workflowActionsService.getWorkFlowActions.mockReturnValue(
                of(MOCK_SINGLE_WORKFLOW_ACTIONS)
            );
            dotWorkflowService.getWorkflowStatus.mockReturnValue(of(MOCK_WORKFLOW_STATUS));
            dotContentletService.canLock.mockReturnValue(
                of({ canLock: true } as DotContentletCanLock)
            );

            store.initializeExistingContent({
                inode: MOCK_CONTENTLET_1_OR_2_TABS.inode,
                depth: DotContentletDepths.ONE
            }); // called with the inode of the contentlet
            spectator.flushEffects(); // Wait for async store effects to complete
            spectator.detectChanges();
        });

        describe('UI', () => {
            it('should render two tabs', () => {
                const tabView = spectator.query(Tabs);
                expect(tabView).toBeTruthy();

                const tabPanels = spectator.queryAll(Tab);
                expect(tabPanels.length).toBe(2);
                // PrimeNG v21 uses .p-tab for tab headers
                const tabHeaders = spectator.queryAll('.p-tab');
                expect(tabHeaders.length).toBe(2);
                expect(tabHeaders[0]?.textContent?.trim()).toBe('Content');
                expect(tabHeaders[1]?.textContent?.trim()).toBe('New Tab');
            });

            it('should have append area', () => {
                const appendArea = spectator.query(byTestId('tabview-append-content'));
                expect(appendArea).toBeTruthy();
            });

            it('should render the status tag, command bar actions and sidebar toggle in append area', () => {
                const sidebarToggle = spectator.query(byTestId('sidebar-toggle'));
                const sidebarButton =
                    spectator.query(byTestId('sidebar-toggle-button')) ??
                    sidebarToggle?.querySelector('button');
                const statusTag = spectator.query(byTestId('content-status-tag'));
                const commandBar = spectator.query(byTestId('command-bar-actions'));

                expect(statusTag).toBeTruthy();
                expect(commandBar).toBeTruthy();
                expect(sidebarToggle).toBeTruthy();
                expect(sidebarButton).toBeTruthy();
            });

            it('should not render the lock toggle or workflow actions in the append area', () => {
                expect(spectator.query(byTestId('content-lock-controls'))).toBeFalsy();
                expect(spectator.query(byTestId('content-lock-switch'))).toBeFalsy();
                expect(spectator.query(byTestId('workflow-actions'))).toBeFalsy();
            });

            it('should call toggleSidebar when sidebar button is clicked', () => {
                const sidebarToggle = spectator.query(byTestId('sidebar-toggle'));
                const sidebarButton =
                    spectator.query(byTestId('sidebar-toggle-button')) ??
                    sidebarToggle?.querySelector('button');
                expect(sidebarToggle).toBeTruthy();
                expect(sidebarButton).toBeTruthy();

                const toggleSidebarSpy = vi.spyOn(store, 'toggleSidebar');

                spectator.click(sidebarButton);

                expect(toggleSidebarSpy).toHaveBeenCalled();
            });

            it('should render a single dock_to_left sidebar icon', () => {
                const icon = spectator.query(byTestId('sidebar-toggle-icon'));

                expect(icon).toBeTruthy();
                // Material Symbols renders the glyph from the ligature text, so the exact content
                // matters — a typo would silently render as plain words.
                expect(icon?.textContent?.trim()).toBe('dock_to_left');
                expect(icon?.classList.contains('material-symbols-outlined')).toBe(true);
                // Rendered as-is: the flip the previous SVG pair carried pointed it the wrong way.
                expect(icon?.classList.contains('-scale-x-100')).toBe(false);
                // The glyph is decorative; the accessible name lives on the button.
                expect(icon?.getAttribute('aria-hidden')).toBe('true');

                // The previous two-icon (open/close SVG) markup is gone.
                expect(spectator.query(byTestId('sidebar-open-icon'))).toBeFalsy();
                expect(spectator.query(byTestId('sidebar-close-icon'))).toBeFalsy();
            });

            it('should name the native sidebar-toggle button per open/closed state', () => {
                // Assert on the DESCENDANT <button>, not the p-button host: the accessible name must
                // land on the focusable control. `[attr.aria-label]` would sit on the inert host and
                // leave this button unnamed (its only content is the aria-hidden glyph).
                const nativeLabel = (): string | null | undefined =>
                    spectator
                        .query(byTestId('sidebar-toggle-button'))
                        ?.querySelector('button')
                        ?.getAttribute('aria-label');

                // DotMessageService is a bare mockProvider (returns undefined), so echo the key back
                // to make the label observable.
                (spectator.inject(DotMessageService).get as Mock).mockImplementation(
                    (key: string) => key
                );

                // Opening the sidebar wakes the information feature's effect, which fetches the
                // reference-page count. This describe never stubs it, so the bare mockProvider hands
                // back `undefined` and the effect throws on `.pipe` — asynchronously, landing on
                // whichever test runs next.
                dotEditContentService.getReferencePages.mockReturnValue(of(0));

                const expectedLabel = () =>
                    store.isSidebarOpen()
                        ? 'edit.content.sidebar.close'
                        : 'edit.content.sidebar.open';

                // `dm` is a PURE pipe, so it only re-runs when its input key changes — hence both
                // assertions follow a toggle rather than reading the initial render. Derived from
                // the live state instead of a hardcoded order: the initial value depends on how this
                // describe initializes the store, not on the store's own default.
                store.toggleSidebar();
                spectator.detectChanges();
                const afterFirstToggle = nativeLabel();
                expect(afterFirstToggle).toBe(expectedLabel());

                store.toggleSidebar();
                spectator.detectChanges();
                expect(nativeLabel()).toBe(expectedLabel());

                // Both states were actually exercised — otherwise the two assertions above could
                // both pass against a label that never changed.
                expect(nativeLabel()).not.toBe(afterFirstToggle);
            });

            describe('TabView Styling', () => {
                it('should apply single-tab class when only one tab exists', () => {
                    dotContentTypeService.getContentTypeWithRender.mockReturnValue(
                        of(MOCK_CONTENTTYPE_1_TAB)
                    );
                    store.initializeExistingContent({
                        inode: MOCK_CONTENTLET_1_OR_2_TABS.inode,
                        depth: DotContentletDepths.ONE
                    });
                    spectator.flushEffects();
                    spectator.detectChanges();

                    const tabView = spectator.query('.dot-edit-content-tabview');
                    expect(
                        tabView?.classList.contains('dot-edit-content-tabview--single-tab')
                    ).toBe(true);
                });
            });
        });
    });

    describe('Sidebar State', () => {
        beforeEach(() => {
            dotContentTypeService.getContentTypeWithRender.mockReturnValue(
                of(MOCK_CONTENTTYPE_2_TABS)
            );
            dotEditContentService.getContentById.mockReturnValue(of(MOCK_CONTENTLET_1_OR_2_TABS));
            workflowActionsService.getByInode.mockReturnValue(
                of(MOCK_WORKFLOW_ACTIONS_NEW_ITEMNTTYPE_1_TAB)
            );
            workflowActionsService.getWorkFlowActions.mockReturnValue(
                of(MOCK_SINGLE_WORKFLOW_ACTIONS)
            );
            dotWorkflowService.getWorkflowStatus.mockReturnValue(of(MOCK_WORKFLOW_STATUS));
            workflowActionsFireService.fireTo.mockReturnValue(of(MOCK_CONTENTLET_1_OR_2_TABS));
            dotContentletService.canLock.mockReturnValue(
                of({ canLock: true } as DotContentletCanLock)
            );

            store.initializeExistingContent({
                inode: MOCK_CONTENTLET_1_OR_2_TABS.inode,
                depth: DotContentletDepths.ONE
            });
            spectator.detectChanges();
        });

        it('should render edit-content-actions element', () => {
            const editContentActions = spectator.query(byTestId('edit-content-actions'));
            expect(editContentActions).toBeTruthy();
        });

        // The workflow actions UI now lives in the sidebar; the form keeps the public
        // fireWorkflowAction() method (called by the layout). These tests exercise it
        // directly to preserve the parameter, wizard and validation regression coverage.
        describe('fireWorkflowAction (programmatic)', () => {
            const baseParams = {
                inode: 'inode',
                contentType: 'TestMock',
                languageId: '1',
                identifier: 'identifier'
            };

            beforeEach(() => {
                workflowActionsService.getWorkFlowActions.mockReturnValue(
                    of(MOCK_SINGLE_WORKFLOW_ACTIONS)
                );
                // A fresh contentlet object, as a real response is: re-initializing with the same
                // reference doesn't re-run the `_canlock` check, so edit permission would stay
                // pending and the form disabled (`readOnlyReason` 'permissions-pending').
                dotEditContentService.getContentById.mockReturnValue(
                    of({ ...MOCK_CONTENTLET_1_OR_2_TABS })
                );
                store.initializeExistingContent({
                    inode: 'inode',
                    depth: DotContentletDepths.ONE
                });
                spectator.detectChanges();
            });

            it('should fire the action on the store when it has no inputs', () => {
                const spy = vi.spyOn(store, 'fireWorkflowAction');

                component.fireWorkflowAction({
                    workflow: { id: '1' } as DotCMSWorkflowAction,
                    ...baseParams
                });

                expect(spy).toHaveBeenCalledWith({
                    actionId: '1',
                    inode: 'inode',
                    data: {
                        contentlet: {
                            contentType: 'TestMock',
                            text1: 'content text 1',
                            text11: 'Tab 2 input content',
                            text2: 'content text 2',
                            text3: 'default value modified',
                            multiselect: 'A,B,C',
                            languageId: '1',
                            identifier: 'identifier',
                            disabledWYSIWYG: ['wysiwygField1', 'wysiwygField2']
                        }
                    }
                });
            });

            it('should call the wizard service when the workflow action has inputs', () => {
                const wizardService = spectator.inject(DotWizardService);

                component.fireWorkflowAction({
                    workflow: {
                        id: '1',
                        actionInputs: [{ id: 'move', body: {} }]
                    } as DotCMSWorkflowAction,
                    ...baseParams
                });

                expect(wizardService.open).toHaveBeenCalled();
            });

            it('should validate and not fire when the form is invalid (regression)', () => {
                const fireSpy = vi.spyOn(store, 'fireWorkflowAction');
                const markAllAsTouchedSpy = vi.spyOn(component.form, 'markAllAsTouched');

                // Force the form invalid via a required control.
                component.form.get('text1')?.setValidators(Validators.required);
                component.form.get('text1')?.setValue('');
                component.form.get('text1')?.updateValueAndValidity();
                expect(component.form.invalid).toBe(true);

                component.fireWorkflowAction({
                    workflow: { id: '1' } as DotCMSWorkflowAction,
                    ...baseParams
                });

                expect(markAllAsTouchedSpy).toHaveBeenCalled();
                expect(fireSpy).not.toHaveBeenCalled();
            });

            describe('commentable and assignable dialog', () => {
                let wizardService: DotWizardService;

                beforeEach(() => {
                    wizardService = spectator.inject(DotWizardService);
                    (wizardService.open as Mock).mockClear();
                });

                it('should open wizard when action has commentable input', () => {
                    component.fireWorkflowAction({
                        workflow: {
                            id: '1',
                            actionInputs: [{ id: 'commentable', body: {} }]
                        } as DotCMSWorkflowAction,
                        ...baseParams
                    });

                    expect(wizardService.open).toHaveBeenCalled();
                });

                it('should open wizard when action has assignable input', () => {
                    component.fireWorkflowAction({
                        workflow: {
                            id: '1',
                            actionInputs: [{ id: 'assignable', body: {} }]
                        } as DotCMSWorkflowAction,
                        ...baseParams
                    });

                    expect(wizardService.open).toHaveBeenCalled();
                });

                it('should open wizard when action has both commentable and assignable inputs', () => {
                    component.fireWorkflowAction({
                        workflow: {
                            id: '1',
                            actionInputs: [
                                { id: 'commentable', body: {} },
                                { id: 'assignable', body: {} }
                            ]
                        } as DotCMSWorkflowAction,
                        ...baseParams
                    });

                    expect(wizardService.open).toHaveBeenCalled();
                });

                it('should not open wizard when action has no inputs', () => {
                    component.fireWorkflowAction({
                        workflow: { id: '1' } as DotCMSWorkflowAction,
                        ...baseParams
                    });

                    expect(wizardService.open).not.toHaveBeenCalled();
                });
            });

            // AC-002 (#36883): the action must not complete until the author submits the
            // dialog, and cancelling must leave everything untouched. The branch logic above
            // was already covered; what was not is the *gating* — that nothing fires while the
            // dialog is open, and that a cancelled dialog fires nothing at all.
            describe('dialog gating (AC-002, #36883)', () => {
                const commentableWorkflow = {
                    id: '1',
                    actionInputs: [{ id: 'commentable', body: {} }]
                } as DotCMSWorkflowAction;

                // `fireWorkflowAction` is an rxMethod, so its parameter type is a union of
                // (value | Observable | factory). Narrow to the value form for assertions.
                const firedPayload = (spy: MockInstance, call = 0) =>
                    spy.mock.calls[call][0] as DotFireActionOptions<{
                        [key: string]: string | object | string[];
                    }>;

                it('should not fire the action while the dialog is still open', () => {
                    const wizardService = spectator.inject(DotWizardService);
                    // A wizard that never emits models a dialog the author has not answered yet.
                    (wizardService.open as Mock).mockReturnValue(new Subject());
                    const fireSpy = vi.spyOn(store, 'fireWorkflowAction');

                    component.fireWorkflowAction({ workflow: commentableWorkflow, ...baseParams });

                    expect(wizardService.open).toHaveBeenCalled();
                    expect(fireSpy).not.toHaveBeenCalled();
                });

                it('should fire the action only once the author submits, carrying the comment', () => {
                    const wizardService = spectator.inject(DotWizardService);
                    const wizard$ = new Subject<{ [key: string]: string }>();
                    (wizardService.open as Mock).mockReturnValue(wizard$);
                    // The payload the wizard collects reaches the store through
                    // processWorkflowPayload; pass it through so we can assert the comment
                    // actually survives the hop.
                    const eventHandler = spectator.inject(DotWorkflowEventHandlerService);
                    (eventHandler.processWorkflowPayload as Mock).mockImplementation(
                        (data) => data
                    );
                    const fireSpy = vi.spyOn(store, 'fireWorkflowAction');

                    component.fireWorkflowAction({ workflow: commentableWorkflow, ...baseParams });
                    expect(fireSpy).not.toHaveBeenCalled();

                    wizard$.next({ comments: 'looks good' });

                    expect(fireSpy).toHaveBeenCalledTimes(1);
                    expect(firedPayload(fireSpy).data).toEqual(
                        expect.objectContaining({ comments: 'looks good' })
                    );
                });

                it('should fire nothing when the author cancels the dialog', () => {
                    const wizardService = spectator.inject(DotWizardService);
                    const wizard$ = new Subject<{ [key: string]: string }>();
                    (wizardService.open as Mock).mockReturnValue(wizard$);
                    const fireSpy = vi.spyOn(store, 'fireWorkflowAction');

                    component.fireWorkflowAction({ workflow: commentableWorkflow, ...baseParams });
                    // DotWizardService.cancel() completes the stream without emitting.
                    wizard$.complete();

                    expect(fireSpy).not.toHaveBeenCalled();
                });

                it('should keep the typed form values after a cancel, so a second attempt works', () => {
                    const wizardService = spectator.inject(DotWizardService);
                    const firstAttempt$ = new Subject<{ [key: string]: string }>();
                    (wizardService.open as Mock).mockReturnValue(firstAttempt$);
                    const fireSpy = vi.spyOn(store, 'fireWorkflowAction');

                    component.form.get('text1')?.setValue('a value the author typed');

                    component.fireWorkflowAction({ workflow: commentableWorkflow, ...baseParams });
                    firstAttempt$.complete(); // cancel

                    expect(component.form.get('text1')?.value).toBe('a value the author typed');

                    // Second attempt: same action, this time submitted.
                    const secondAttempt$ = new Subject<{ [key: string]: string }>();
                    (wizardService.open as Mock).mockReturnValue(secondAttempt$);
                    component.fireWorkflowAction({ workflow: commentableWorkflow, ...baseParams });
                    secondAttempt$.next({ comments: 'second try' });

                    expect(fireSpy).toHaveBeenCalledTimes(1);
                    expect(firedPayload(fireSpy).data.contentlet).toEqual(
                        expect.objectContaining({ text1: 'a value the author typed' })
                    );
                });
            });

            // #36883: `moveable` is the second behavior change the derivation brings. A Move
            // action with no preset path previously fired directly on unsaved content; it now
            // folds into a `commentAndAssign` step and asks the author for a path — parity with
            // saved content, which already gets `moveable` from getByInode.
            it('should open the wizard for a moveable-only action', () => {
                const wizardService = spectator.inject(DotWizardService);

                component.fireWorkflowAction({
                    workflow: {
                        id: '1',
                        actionInputs: [{ id: 'moveable', body: {} }]
                    } as DotCMSWorkflowAction,
                    ...baseParams
                });

                expect(wizardService.open).toHaveBeenCalled();
            });

            // #36883: the derivation emits `pushPublish` too, so a Push Publish action on content
            // with no inode now routes through the environment check instead of firing directly.
            // That is intended: previously it fired with NO push-publish data at all, so the
            // action's push publish silently did nothing. Blocking with a notification is the
            // correct outcome — you cannot push publish without an environment. Pinned here so the
            // behavior reads as deliberate rather than accidental.
            describe('push publish without environments (#36883)', () => {
                const pushPublishWorkflow = {
                    id: '1',
                    actionInputs: [{ id: 'pushPublish', body: {} }]
                } as DotCMSWorkflowAction;

                it('should not fire the action when no publish environments are configured', () => {
                    const eventHandler = spectator.inject(DotWorkflowEventHandlerService);
                    (eventHandler.containsPushPublish as Mock).mockReturnValue(true);
                    (eventHandler.checkPublishEnvironments as Mock).mockReturnValue(of(false));
                    const wizardService = spectator.inject(DotWizardService);
                    const fireSpy = vi.spyOn(store, 'fireWorkflowAction');

                    component.fireWorkflowAction({
                        workflow: pushPublishWorkflow,
                        ...baseParams
                    });

                    expect(fireSpy).not.toHaveBeenCalled();
                    expect(wizardService.open).not.toHaveBeenCalled();
                });

                it('should open the wizard when environments are configured', () => {
                    const eventHandler = spectator.inject(DotWorkflowEventHandlerService);
                    (eventHandler.containsPushPublish as Mock).mockReturnValue(true);
                    (eventHandler.checkPublishEnvironments as Mock).mockReturnValue(of(true));
                    const wizardService = spectator.inject(DotWizardService);

                    component.fireWorkflowAction({
                        workflow: pushPublishWorkflow,
                        ...baseParams
                    });

                    expect(wizardService.open).toHaveBeenCalled();
                });
            });
        });
    });

    describe('Preview Button', () => {
        let windowOpenSpy: MockInstance;

        afterEach(() => {
            // Restore the original implementation of window.open
            windowOpenSpy.mockRestore();
        });

        describe('With URL Map', () => {
            beforeEach(() => {
                // Mock window.open
                windowOpenSpy = vi.spyOn(window, 'open').mockImplementation(() => null);

                dotContentTypeService.getContentTypeWithRender.mockReturnValue(
                    of(MOCK_CONTENTTYPE_2_TABS)
                );
                dotEditContentService.getContentById.mockReturnValue(
                    of({
                        ...MOCK_CONTENTLET_1_OR_2_TABS,
                        URL_MAP_FOR_CONTENT: '/blog/post/5-snow-sports-to-try-this-winter'
                    })
                );
                workflowActionsService.getByInode.mockReturnValue(
                    of(MOCK_WORKFLOW_ACTIONS_NEW_ITEMNTTYPE_1_TAB)
                );
                workflowActionsService.getWorkFlowActions.mockReturnValue(
                    of(MOCK_SINGLE_WORKFLOW_ACTIONS)
                );
                dotWorkflowService.getWorkflowStatus.mockReturnValue(of(MOCK_WORKFLOW_STATUS));
                dotContentletService.canLock.mockReturnValue(
                    of({ canLock: true } as DotContentletCanLock)
                );

                store.initializeExistingContent({
                    inode: MOCK_CONTENTLET_1_OR_2_TABS.inode,
                    depth: DotContentletDepths.ONE
                });
                spectator.detectChanges();
            });
            it('should render the preview button when $showPreviewLink is true', () => {
                const previewButton = spectator.query(byTestId('preview-button'));
                expect(previewButton).toBeTruthy();
            });

            it('should call showPreview when the preview button is clicked', () => {
                const showPreviewSpy = vi.spyOn(component, 'showPreview');
                const previewButton = spectator.query(byTestId('preview-button'));

                spectator.click(previewButton);

                expect(showPreviewSpy).toHaveBeenCalled();
            });

            it('should call window.open when showPreview is executed', () => {
                const expectedUrl = generatePreviewUrl({
                    ...MOCK_CONTENTLET_1_OR_2_TABS,
                    URL_MAP_FOR_CONTENT: '/blog/post/5-snow-sports-to-try-this-winter'
                });
                component.showPreview();
                expect(windowOpenSpy).toHaveBeenCalledWith(expectedUrl, '_blank');
            });
        });

        describe('Without URL Map', () => {
            beforeEach(() => {
                // Mock window.open
                windowOpenSpy = vi.spyOn(window, 'open').mockImplementation(() => null);

                dotContentTypeService.getContentTypeWithRender.mockReturnValue(
                    of(MOCK_CONTENTTYPE_2_TABS)
                );
                dotEditContentService.getContentById.mockReturnValue(
                    of(MOCK_CONTENTLET_1_OR_2_TABS)
                );
                workflowActionsService.getByInode.mockReturnValue(
                    of(MOCK_WORKFLOW_ACTIONS_NEW_ITEMNTTYPE_1_TAB)
                );
                workflowActionsService.getWorkFlowActions.mockReturnValue(
                    of(MOCK_SINGLE_WORKFLOW_ACTIONS)
                );
                dotWorkflowService.getWorkflowStatus.mockReturnValue(of(MOCK_WORKFLOW_STATUS));
                dotContentletService.canLock.mockReturnValue(
                    of({ canLock: true } as DotContentletCanLock)
                );

                store.initializeExistingContent({
                    inode: MOCK_CONTENTLET_1_OR_2_TABS.inode,
                    depth: DotContentletDepths.ONE
                });
                spectator.detectChanges();
            });

            it('should not render the preview button when $showPreviewLink is false', () => {
                const previewButton = spectator.query(byTestId('preview-button'));
                expect(previewButton).toBeFalsy();
            });

            it('should pass isPage false to the command bar when the content type is not a page', () => {
                const commandBar = spectator.query(DotEditContentCommandBarActionsComponent);
                expect(commandBar?.isPage()).toBe(false);
            });
        });

        describe('HTML Page', () => {
            const pageContentlet = {
                ...MOCK_CONTENTLET_1_OR_2_TABS,
                baseType: DotCMSBaseTypesContentTypes.HTMLPAGE
            } as DotCMSContentlet;

            beforeEach(() => {
                windowOpenSpy = vi.spyOn(window, 'open').mockImplementation(() => null);

                dotContentTypeService.getContentTypeWithRender.mockReturnValue(
                    of({
                        ...MOCK_CONTENTTYPE_2_TABS,
                        baseType: DotCMSBaseTypesContentTypes.HTMLPAGE
                    })
                );
                dotEditContentService.getContentById.mockReturnValue(of(pageContentlet));
                workflowActionsService.getByInode.mockReturnValue(
                    of(MOCK_WORKFLOW_ACTIONS_NEW_ITEMNTTYPE_1_TAB)
                );
                workflowActionsService.getWorkFlowActions.mockReturnValue(
                    of(MOCK_SINGLE_WORKFLOW_ACTIONS)
                );
                dotWorkflowService.getWorkflowStatus.mockReturnValue(of(MOCK_WORKFLOW_STATUS));
                dotContentletService.canLock.mockReturnValue(
                    of({ canLock: true } as DotContentletCanLock)
                );

                store.initializeExistingContent({
                    inode: MOCK_CONTENTLET_1_OR_2_TABS.inode,
                    depth: DotContentletDepths.ONE
                });
                spectator.detectChanges();
            });

            it('should render the preview button for an HTML page', () => {
                const previewButton = spectator.query(byTestId('preview-button'));
                expect(previewButton).toBeTruthy();
            });

            it('should pass isPage true to the command bar for an HTML page content type', () => {
                const commandBar = spectator.query(DotEditContentCommandBarActionsComponent);
                expect(commandBar?.isPage()).toBe(true);
            });

            it('should use generatePageEditUrl when showPreview runs for an HTML page', () => {
                const expectedUrl = generatePageEditUrl(pageContentlet);
                expect(expectedUrl).toBeTruthy();

                component.showPreview();

                expect(windowOpenSpy).toHaveBeenCalledWith(expectedUrl, '_blank');
            });
        });

        describe('New content', () => {
            beforeEach(() => {
                windowOpenSpy = vi.spyOn(window, 'open').mockImplementation(() => null);

                dotContentTypeService.getContentTypeWithRender.mockReturnValue(
                    of(MOCK_CONTENTTYPE_1_TAB)
                );
                workflowActionsService.getDefaultActions.mockReturnValue(
                    of(MOCK_SINGLE_WORKFLOW_ACTIONS)
                );
                workflowActionsService.getWorkFlowActions.mockReturnValue(
                    of(MOCK_SINGLE_WORKFLOW_ACTIONS)
                );
                dotContentletService.canLock.mockReturnValue(
                    of({ canLock: true } as DotContentletCanLock)
                );

                store.initializeNewContent('TestMock');
                spectator.detectChanges();
            });

            it('should not render the preview button for new content', () => {
                const previewButton = spectator.query(byTestId('preview-button'));
                expect(previewButton).toBeFalsy();
            });
        });
    });

    describe('Command Bar', () => {
        beforeEach(() => {
            dotContentTypeService.getContentTypeWithRender.mockReturnValue(
                of(MOCK_CONTENTTYPE_2_TABS)
            );
            dotEditContentService.getContentById.mockReturnValue(of(MOCK_CONTENTLET_1_OR_2_TABS));
            workflowActionsService.getByInode.mockReturnValue(
                of(MOCK_WORKFLOW_ACTIONS_NEW_ITEMNTTYPE_1_TAB)
            );
            workflowActionsService.getDefaultActions.mockReturnValue(
                of(MOCK_SINGLE_WORKFLOW_ACTIONS)
            );
            workflowActionsService.getWorkFlowActions.mockReturnValue(
                of(MOCK_SINGLE_WORKFLOW_ACTIONS)
            );
            dotWorkflowService.getWorkflowStatus.mockReturnValue(of(MOCK_WORKFLOW_STATUS));
            dotContentletService.canLock.mockReturnValue(
                of({ canLock: true } as DotContentletCanLock)
            );
        });

        it('should render the status tag for existing content', () => {
            store.initializeExistingContent({
                inode: MOCK_CONTENTLET_1_OR_2_TABS.inode,
                depth: DotContentletDepths.ONE
            });
            spectator.detectChanges();

            const statusTag = spectator.query(byTestId('content-status-tag'));
            expect(statusTag).toBeTruthy();
        });

        it('should render the command bar actions for existing content', () => {
            store.initializeExistingContent({
                inode: MOCK_CONTENTLET_1_OR_2_TABS.inode,
                depth: DotContentletDepths.ONE
            });
            spectator.detectChanges();

            const commandBar = spectator.query(byTestId('command-bar-actions'));
            expect(commandBar).toBeTruthy();
        });

        it('should not render the command bar actions for new content', () => {
            store.initializeNewContent('TestMock');
            spectator.detectChanges();

            const commandBar = spectator.query(byTestId('command-bar-actions'));
            expect(commandBar).toBeFalsy();
        });

        describe('status badge', () => {
            it('should pass the contentlet as the badge state for existing content', () => {
                store.initializeExistingContent({
                    inode: MOCK_CONTENTLET_1_OR_2_TABS.inode,
                    depth: DotContentletDepths.ONE
                });
                spectator.detectChanges();

                const badge = spectator.query(DotContentletStatusBadgeComponent);
                expect(badge).toBeTruthy();
                expect(badge?.state()).toEqual(store.contentlet());
            });

            it('should pass null as the badge state for new content', () => {
                store.initializeNewContent('TestMock');
                spectator.detectChanges();

                const badge = spectator.query(DotContentletStatusBadgeComponent);
                expect(badge).toBeTruthy();
                expect(badge?.state()).toBeNull();
            });
        });
    });

    describe('Form repopulation after a workflow action (R3, #38724)', () => {
        beforeEach(() => {
            dotContentTypeService.getContentTypeWithRender.mockReturnValue(
                of(MOCK_CONTENTTYPE_1_TAB)
            );
            workflowActionsService.getByInode.mockReturnValue(
                of(MOCK_WORKFLOW_ACTIONS_NEW_ITEMNTTYPE_1_TAB)
            );
            dotEditContentService.getContentById.mockReturnValue(of(MOCK_CONTENTLET_1_OR_2_TABS));
            workflowActionsService.getWorkFlowActions.mockReturnValue(
                of(MOCK_SINGLE_WORKFLOW_ACTIONS)
            );
            dotWorkflowService.getWorkflowStatus.mockReturnValue(of(MOCK_WORKFLOW_STATUS));
            dotContentletService.canLock.mockReturnValue(
                of({ canLock: true } as DotContentletCanLock)
            );

            store.initializeExistingContent({
                inode: MOCK_CONTENTLET_1_OR_2_TABS.inode,
                depth: DotContentletDepths.ONE
            });
            spectator.detectChanges();
        });

        /**
         * Fires an action whose refetched contentlet keeps the SAME inode and modDate but
         * carries different field values — what the Move sub-action does (it only updates
         * the identifier's host/path).
         */
        const fireActionReturning = (refetched: DotCMSContentlet) => {
            workflowActionsFireService.fireTo.mockReturnValue(of(MOCK_CONTENTLET_1_OR_2_TABS));
            dotEditContentService.getContentById.mockReturnValue(of(refetched));

            store.fireWorkflowAction({
                actionId: '1',
                inode: MOCK_CONTENTLET_1_OR_2_TABS.inode,
                data: { contentlet: {} }
            });
            spectator.detectChanges();
        };

        it('should repopulate the form from the refetched contentlet even when inode and modDate are unchanged', () => {
            expect(component.form.get('text1')?.value).toBe('content text 1');

            fireActionReturning({
                ...MOCK_CONTENTLET_1_OR_2_TABS,
                folder: 'moved-folder-id',
                text1: 'moved by the action'
            });

            expect(component.form.get('text1')?.value).toBe('moved by the action');
        });

        // #38858: one FormGroup per editor. Field components and custom-field bridges keep the
        // group they saw first, so a rebuild must patch it in place, never replace it.
        it('should apply a new revision to the same FormGroup and controls, so a bridge made before it stays live (T-D1d)', () => {
            const formBefore = component.form;
            const text1Before = component.form.controls['text1'];
            const bridge = createFormBridge({
                type: 'angular',
                form: component.form,
                zone: spectator.inject(NgZone),
                dialogService: spectator.inject(DialogService)
            });

            fireActionReturning({
                ...MOCK_CONTENTLET_1_OR_2_TABS,
                folder: 'moved-folder-id',
                text1: 'moved by the action'
            });

            expect(component.form).toBe(formBefore);
            expect(component.form.controls['text1']).toBe(text1Before);
            expect(bridge.get('text1')).toBe('moved by the action');
            expect(store.form().values['text1']).toBe('moved by the action');
            expect(store.isFormDirty()).toBe(false);

            // An edit through the old bridge reaches the store.
            (spectator.query('[data-field-variable="text1"]') as HTMLElement).dispatchEvent(
                new Event('input', { bubbles: true })
            );
            bridge.set('text1', 'edited through the bridge');

            expect(store.form().values['text1']).toBe('edited through the bridge');
            expect(store.isFormDirty()).toBe(true);
            bridge.destroy();
        });

        // #38858 review: the JSON field's editor adds its syntax check to the control once, when
        // it mounts. An in-place apply keeps the `[formControl]` binding, so nothing re-adds it.
        it('should keep a validator added outside the form and still update the schema validators on an in-place apply', () => {
            const text1 = component.form.controls['text1'];
            // What a field adds when it mounts, as the Monaco editor's syntax check does.
            const syntaxCheck: ValidatorFn = (control) =>
                control.value === 'malformed' ? { monaco: true } : null;
            text1.addValidators(syntaxCheck);
            expect(text1.hasValidator(Validators.required)).toBe(true);

            // The content type now has text1 optional, with a regex.
            patchState(unprotected(store), {
                contentType: {
                    ...MOCK_CONTENTTYPE_1_TAB,
                    fields: MOCK_CONTENTTYPE_1_TAB.fields.map((field) =>
                        field.variable === 'text1'
                            ? { ...field, required: false, regexCheck: '^[a-z]+$' }
                            : field
                    )
                }
            });
            fireActionReturning({ ...MOCK_CONTENTLET_1_OR_2_TABS, text1: 'malformed' });

            expect(component.form.controls['text1']).toBe(text1);
            expect(text1.hasValidator(syntaxCheck)).toBe(true);
            expect(text1.hasError('monaco')).toBe(true);
            expect(text1.hasValidator(Validators.required)).toBe(false);

            text1.setValue('');
            expect(text1.valid).toBe(true);

            text1.setValue('NOT LOWERCASE');
            expect(text1.hasError('pattern')).toBe(true);
        });

        it('should still not rebuild the form when the refetched values are identical', () => {
            const initFormSpy = vi.spyOn(
                component as DotEditContentFormComponent & { initializeForm(): void },
                'initializeForm'
            );

            // Publish-only / Unarchive: same inode, same modDate, same field values.
            fireActionReturning({ ...MOCK_CONTENTLET_1_OR_2_TABS });

            expect(initFormSpy).not.toHaveBeenCalled();
        });

        it('should not rebuild the form on a Publish-style refetch (#38724 review)', () => {
            const initFormSpy = vi.spyOn(
                component as DotEditContentFormComponent & { initializeForm(): void },
                'initializeForm'
            );

            // Publish / Unpublish change the state, not the content: unsaved edits stay.
            fireActionReturning({
                ...MOCK_CONTENTLET_1_OR_2_TABS,
                live: !MOCK_CONTENTLET_1_OR_2_TABS.live,
                publishDate: '2026-11-26 12:00:00.0',
                statusIcons: '<span class="live"></span>'
            } as DotCMSContentlet);

            expect(initFormSpy).not.toHaveBeenCalled();
        });

        it('should not rebuild the form when only values the form does not use change (#38724 review)', () => {
            const initFormSpy = vi.spyOn(
                component as DotEditContentFormComponent & { initializeForm(): void },
                'initializeForm'
            );

            // Server-computed keys no field reads: a rebuild here would drop unsaved edits.
            fireActionReturning({
                ...MOCK_CONTENTLET_1_OR_2_TABS,
                __icon__: 'a-different-icon',
                titleImageVersion: '/dA/new-version-url'
            } as DotCMSContentlet);

            expect(initFormSpy).not.toHaveBeenCalled();
        });
    });

    describe('Read-only content (R4, #38724)', () => {
        beforeEach(() => {
            dotContentTypeService.getContentTypeWithRender.mockReturnValue(
                of(MOCK_CONTENTTYPE_1_TAB)
            );
            dotEditContentService.getContentById.mockReturnValue(of(MOCK_CONTENTLET_1_OR_2_TABS));
            workflowActionsService.getWorkFlowActions.mockReturnValue(
                of(MOCK_SINGLE_WORKFLOW_ACTIONS)
            );
            dotWorkflowService.getWorkflowStatus.mockReturnValue(of(MOCK_WORKFLOW_STATUS));
        });

        it('should disable every field when the backend denies the lock and offers no actions', () => {
            // READ without EDIT: `_canlock` answers false and the EDITING action list is empty.
            workflowActionsService.getByInode.mockReturnValue(of([]));
            dotContentletService.canLock.mockReturnValue(
                of({ canLock: false } as DotContentletCanLock)
            );

            store.initializeExistingContent({
                inode: MOCK_CONTENTLET_1_OR_2_TABS.inode,
                depth: DotContentletDepths.ONE
            });
            spectator.detectChanges();

            expect(component.form.disabled).toBe(true);
            expect(component.form.get('text1')?.disabled).toBe(true);
        });

        it('should keep the form enabled when the user can lock and has actions', () => {
            workflowActionsService.getByInode.mockReturnValue(
                of(MOCK_WORKFLOW_ACTIONS_NEW_ITEMNTTYPE_1_TAB)
            );
            dotContentletService.canLock.mockReturnValue(
                of({ canLock: true } as DotContentletCanLock)
            );

            store.initializeExistingContent({
                inode: MOCK_CONTENTLET_1_OR_2_TABS.inode,
                depth: DotContentletDepths.ONE
            });
            spectator.detectChanges();

            expect(component.form.enabled).toBe(true);
        });
    });

    describe('Editable state follows isFormEditable (#38858 defects 3, 4)', () => {
        // text3 is read-only on the content type: it must stay disabled whatever the store says.
        const CONTENT_TYPE_WITH_READ_ONLY_FIELD: DotCMSContentType = {
            ...MOCK_CONTENTTYPE_1_TAB,
            fields: MOCK_CONTENTTYPE_1_TAB.fields.map((field) =>
                field.variable === 'text3' ? { ...field, readOnly: true } : field
            )
        };
        const EDITABLE_FIELDS = ['text1', 'text2', DISABLED_WYSIWYG_FIELD];

        /**
         * Leaves the form with every control disabled while the group reports VALID: the stale
         * status that the old effect (`form.disabled` check) never repaired.
         */
        const forceStaleGroupStatus = (): void => {
            component.form.enable({ emitEvent: false });
            Object.values(component.form.controls).forEach((control) =>
                control.disable({ onlySelf: true, emitEvent: false })
            );
        };

        const expectEditableState = (editable: boolean): void => {
            EDITABLE_FIELDS.forEach((variable) =>
                expect({ variable, enabled: component.form.get(variable)?.enabled }).toEqual({
                    variable,
                    enabled: editable
                })
            );
            expect(component.form.get('text3')?.disabled).toBe(true);
        };

        beforeEach(() => {
            dotContentTypeService.getContentTypeWithRender.mockReturnValue(
                of(CONTENT_TYPE_WITH_READ_ONLY_FIELD)
            );
            workflowActionsService.getDefaultActions.mockReturnValue(
                of(MOCK_SINGLE_WORKFLOW_ACTIONS)
            );
            workflowActionsService.getWorkFlowActions.mockReturnValue(
                of(MOCK_SINGLE_WORKFLOW_ACTIONS)
            );
            workflowActionsService.getByInode.mockReturnValue(
                of(MOCK_WORKFLOW_ACTIONS_NEW_ITEMNTTYPE_1_TAB)
            );
            dotEditContentService.getContentById.mockReturnValue(of(MOCK_CONTENTLET_1_OR_2_TABS));
            dotWorkflowService.getWorkflowStatus.mockReturnValue(of(MOCK_WORKFLOW_STATUS));
            dotContentletService.canLock.mockReturnValue(
                of({ canLock: true } as DotContentletCanLock)
            );
        });

        describe.each([
            [
                'existing content',
                () =>
                    store.initializeExistingContent({
                        inode: MOCK_CONTENTLET_1_OR_2_TABS.inode,
                        depth: DotContentletDepths.ONE
                    })
            ],
            ['new content', () => store.initializeNewContent('TestMock')]
        ])('%s', (_label, initialize) => {
            beforeEach(() => {
                initialize();
                spectator.detectChanges();
            });

            it('should keep the read-only field disabled once loaded', () => {
                expect(store.isFormEditable()).toBe(true);
                expectEditableState(true);
            });

            it('should disable every field while saving', () => {
                patchState(unprotected(store), { state: ComponentStatus.SAVING });
                spectator.detectChanges();

                expectEditableState(false);
            });

            it('should re-enable every non-read-only field after LOADED -> SAVING -> LOADED', () => {
                patchState(unprotected(store), { state: ComponentStatus.SAVING });
                spectator.detectChanges();
                patchState(unprotected(store), { state: ComponentStatus.LOADED });
                spectator.detectChanges();

                expectEditableState(true);
            });

            it('should re-enable every non-read-only field even when the group status is stale', () => {
                patchState(unprotected(store), { state: ComponentStatus.SAVING });
                spectator.detectChanges();
                forceStaleGroupStatus();
                expect(component.form.disabled).toBe(false);

                patchState(unprotected(store), { state: ComponentStatus.LOADED });
                spectator.detectChanges();

                expectEditableState(true);
            });

            it('should keep the edits and re-enable the form after a failed save', () => {
                const messageService = spectator.inject(MessageService);
                const response$ = new Subject<DotCMSContentlet>();
                workflowActionsFireService.fireTo.mockReturnValue(response$);
                component.form.get('text1')?.setValue('edited by the author');
                spectator.detectChanges();

                store.fireWorkflowAction({
                    actionId: MOCK_SINGLE_WORKFLOW_ACTIONS[0].action.id,
                    inode: store.contentlet()?.inode ?? '',
                    data: { contentlet: { contentType: 'TestMock' } }
                });
                spectator.detectChanges();
                expectEditableState(false);
                // The start of the action clears the toasts too; only the clear after the
                // failure removes the "processing" spinner.
                (messageService.clear as Mock).mockClear();

                response$.error(new HttpErrorResponse({ status: 500 }));
                spectator.detectChanges();

                expect(store.error()).toBe('Error firing workflow action');
                expect(messageService.clear).toHaveBeenCalled();
                expect(store.isFormEditable()).toBe(true);
                expectEditableState(true);
                expect(component.form.getRawValue().text1).toBe('edited by the author');
            });
        });
    });

    describe('Scroll container (#38724)', () => {
        beforeEach(() => {
            dotContentTypeService.getContentTypeWithRender.mockReturnValue(
                of(MOCK_CONTENTTYPE_2_TABS)
            );
            workflowActionsService.getByInode.mockReturnValue(
                of(MOCK_WORKFLOW_ACTIONS_NEW_ITEMNTTYPE_1_TAB)
            );
            dotEditContentService.getContentById.mockReturnValue(of(MOCK_CONTENTLET_1_OR_2_TABS));
            workflowActionsService.getWorkFlowActions.mockReturnValue(
                of(MOCK_SINGLE_WORKFLOW_ACTIONS)
            );
            dotWorkflowService.getWorkflowStatus.mockReturnValue(of(MOCK_WORKFLOW_STATUS));
            dotContentletService.canLock.mockReturnValue(
                of({ canLock: true } as DotContentletCanLock)
            );

            store.initializeExistingContent({
                inode: MOCK_CONTENTLET_1_OR_2_TABS.inode,
                depth: DotContentletDepths.ONE
            });
            spectator.detectChanges();
        });

        it('should scroll the tab panels to the first invalid field', () => {
            const panels = spectator.query(byTestId('edit-content-form-scroll')) as HTMLElement;
            const scrollTo = vi.fn();
            panels.scrollTo = scrollTo;
            const marker = document.createElement('div');
            marker.className = 'field-error-marker';
            panels.appendChild(marker);

            component.scrollToFirstError();

            expect(scrollTo).toHaveBeenCalledWith(expect.objectContaining({ behavior: 'smooth' }));
        });

        it('should scroll its own panels when another editor is in the page (#38724 review)', () => {
            // The side-panel editor opens over the full-screen one: an error in this form
            // must not scroll the editor behind it, which comes first in the document.
            const background = document.createElement('div');
            background.innerHTML =
                '<div data-testid="edit-content-form-scroll"><div class="field-error-marker"></div></div>';
            document.body.prepend(background);
            const backgroundScroll = vi.fn();
            (background.firstElementChild as HTMLElement).scrollTo = backgroundScroll;

            const panels = spectator.query(byTestId('edit-content-form-scroll')) as HTMLElement;
            const scrollTo = vi.fn();
            panels.scrollTo = scrollTo;
            const marker = document.createElement('div');
            marker.className = 'field-error-marker';
            panels.appendChild(marker);

            component.scrollToFirstError();
            background.remove();

            expect(backgroundScroll).not.toHaveBeenCalled();
            expect(scrollTo).toHaveBeenCalledWith(expect.objectContaining({ behavior: 'smooth' }));
        });
    });

    // A failed save used to show only a generic banner: the editor stayed on the current tab, the
    // tab titles showed nothing, and the scroll aimed at a marker inside a hidden tab (#38655).
    describe('Required errors across tabs (#38655)', () => {
        const baseParams = {
            inode: 'inode',
            contentType: 'TestMock',
            languageId: '1',
            identifier: 'identifier'
        };
        const saveAction = { workflow: { id: '1' } as DotCMSWorkflowAction, ...baseParams };

        // A third tab holding one text field, `text21`.
        const text11 = MOCK_CONTENTTYPE_2_TABS.fields.find((field) => field.variable === 'text11');
        const text21 = {
            ...text11,
            id: 'text21-id',
            name: 'Text 21',
            variable: 'text21'
        } as DotCMSContentTypeField;
        const [, tabDividerRow, secondTabRow] = MOCK_CONTENTTYPE_2_TABS.layout;
        const MOCK_CONTENTTYPE_3_TABS: DotCMSContentType = {
            ...MOCK_CONTENTTYPE_2_TABS,
            fields: [...MOCK_CONTENTTYPE_2_TABS.fields, text21],
            layout: [
                ...MOCK_CONTENTTYPE_2_TABS.layout,
                {
                    ...tabDividerRow,
                    divider: {
                        ...tabDividerRow.divider,
                        id: 'third-tab-id',
                        name: 'Third Tab',
                        variable: 'thirdTab'
                    }
                },
                {
                    ...secondTabRow,
                    divider: { ...secondTabRow.divider, id: 'row-5-id', variable: 'fields5' },
                    columns: (secondTabRow.columns ?? [])
                        .slice(0, 1)
                        .map((column) => ({ ...column, fields: [text21] }))
                }
            ]
        };

        let messageService: SpyObject<MessageService>;

        const tabHeader = (index: number) =>
            spectator.query(byTestId(`edit-content-tab-${index}`)) as HTMLElement;
        /** The error tag inside the header of tab `index`, or null. */
        const errorTag = (index: number) =>
            spectator.query(
                `[data-testid="edit-content-tab-${index}"] [data-testid="edit-content-tab-error-tag"]`
            );
        const hasErrorTag = (index: number) => !!errorTag(index);
        /** Sets validators on a field and a value that breaks them. */
        const breakRules = (variable: string, validators: ValidatorFn[], value: string) => {
            const control = component.form.get(variable);
            control?.setValidators(validators);
            control?.setValue(value);
            control?.updateValueAndValidity();
        };
        const makeRequiredAndEmpty = (variable: string) => {
            const control = component.form.get(variable);
            control?.setValidators(Validators.required);
            control?.setValue('');
            control?.updateValueAndValidity();
        };
        const fillIn = (variable: string) => {
            component.form.get(variable)?.setValue('a value');
            component.form.get(variable)?.updateValueAndValidity();
        };

        const initExisting = (contentType: DotCMSContentType = MOCK_CONTENTTYPE_2_TABS) => {
            dotContentTypeService.getContentTypeWithRender.mockReturnValue(of(contentType));
            dotEditContentService.getContentById.mockReturnValue(of(MOCK_CONTENTLET_1_OR_2_TABS));
            workflowActionsService.getByInode.mockReturnValue(
                of(MOCK_WORKFLOW_ACTIONS_NEW_ITEMNTTYPE_1_TAB)
            );
            workflowActionsService.getWorkFlowActions.mockReturnValue(
                of(MOCK_SINGLE_WORKFLOW_ACTIONS)
            );
            workflowActionsFireService.fireTo.mockReturnValue(of(MOCK_CONTENTLET_1_OR_2_TABS));
            dotWorkflowService.getWorkflowStatus.mockReturnValue(of(MOCK_WORKFLOW_STATUS));
            dotContentletService.canLock.mockReturnValue(
                of({ canLock: true } as DotContentletCanLock)
            );
            store.initializeExistingContent({
                inode: MOCK_CONTENTLET_1_OR_2_TABS.inode,
                depth: DotContentletDepths.ONE
            });
            // The saved UI state may carry a tab from an earlier test.
            store.setActiveTab(0);
            spectator.detectChanges();
        };

        const initNew = () => {
            dotContentTypeService.getContentTypeWithRender.mockReturnValue(
                of(MOCK_CONTENTTYPE_2_TABS)
            );
            workflowActionsService.getDefaultActions.mockReturnValue(
                of(MOCK_SINGLE_WORKFLOW_ACTIONS)
            );
            workflowActionsService.getWorkFlowActions.mockReturnValue(
                of(MOCK_SINGLE_WORKFLOW_ACTIONS)
            );
            dotContentletService.canLock.mockReturnValue(
                of({ canLock: true } as DotContentletCanLock)
            );
            store.initializeNewContent('TestMock');
            spectator.detectChanges();
        };

        beforeEach(() => {
            messageService = spectator.inject(MessageService);
            (spectator.inject(DotMessageService).get as Mock).mockImplementation(
                (key: string) => key
            );
        });

        afterEach(() => {
            localStorage.clear();
        });

        /** Stubs the scroll of the tab panels, which jsdom does not implement. */
        const stubPanelsScroll = () => {
            const panels = spectator.query(byTestId('edit-content-form-scroll')) as HTMLElement;
            const scrollTo = vi.fn();
            panels.scrollTo = scrollTo;

            return scrollTo;
        };

        describe('new content', () => {
            beforeEach(() => initNew());

            // New content moves its tabs through the store too (#38858; once pinned to 0).
            it('should switch to the tab with the error when the active tab has none', () => {
                stubPanelsScroll();
                fillIn('text1');
                makeRequiredAndEmpty('text11');

                component.fireWorkflowAction(saveAction);
                spectator.detectChanges();

                expect(tabHeader(1)).toHaveAttribute('aria-selected', 'true');
                expect(tabHeader(0)).toHaveAttribute('aria-selected', 'false');
                expect(hasErrorTag(1)).toBe(true);
                expect(hasErrorTag(0)).toBe(false);
            });
        });

        describe('existing content', () => {
            beforeEach(() => initExisting());

            it('should switch to the tab with the error and save it as the active tab', () => {
                stubPanelsScroll();
                const setActiveTabSpy = vi.spyOn(store, 'setActiveTab');
                makeRequiredAndEmpty('text11');

                component.fireWorkflowAction(saveAction);
                spectator.detectChanges();

                expect(setActiveTabSpy).toHaveBeenCalledTimes(1);
                expect(setActiveTabSpy).toHaveBeenCalledWith(1);
                expect(tabHeader(1)).toHaveAttribute('aria-selected', 'true');
                expect(hasErrorTag(1)).toBe(true);
            });

            it('should stay on the active tab when it has an error, and mark both tabs', () => {
                stubPanelsScroll();
                const setActiveTabSpy = vi.spyOn(store, 'setActiveTab');
                makeRequiredAndEmpty('text1');
                makeRequiredAndEmpty('text11');

                component.fireWorkflowAction(saveAction);
                spectator.detectChanges();

                expect(setActiveTabSpy).not.toHaveBeenCalled();
                expect(tabHeader(0)).toHaveAttribute('aria-selected', 'true');
                expect(hasErrorTag(0)).toBe(true);
                expect(hasErrorTag(1)).toBe(true);
            });

            // The tag is visual only (WCAG 1.4.1): screen readers get the count as a text.
            it('should give the tag a screen-reader text with the count', () => {
                stubPanelsScroll();
                (spectator.inject(DotMessageService).get as Mock).mockImplementation(
                    (key: string, ...args: string[]) =>
                        key === 'edit.content.tab.errors' ? `Errors: ${args[0]}` : key
                );
                makeRequiredAndEmpty('text11');

                component.fireWorkflowAction(saveAction);
                spectator.detectChanges();

                const label = spectator.query(
                    '[data-testid="edit-content-tab-1"] [data-testid="edit-content-tab-error-label"]'
                );
                expect(label).toHaveClass('sr-only');
                expect(label).toHaveText('Errors: 1');
                expect(errorTag(1)).toHaveAttribute('aria-hidden', 'true');
            });

            // Design (#38655): a small soft-red pill with the count. That is the theme's danger
            // p-tag (STYLING_STANDARDS: p-tag for status, no colour overrides on PrimeNG).
            it('should show a small soft-red tag with the count', () => {
                stubPanelsScroll();
                makeRequiredAndEmpty('text11');

                component.fireWorkflowAction(saveAction);
                spectator.detectChanges();

                const tag = errorTag(1);
                expect(tag?.tagName).toBe('P-TAG');
                expect(tag).toHaveClass(['p-tag', 'p-tag-danger']);
                expect(tag).toHaveText('1', true);
                // Our spacing class must survive the tag's own host class binding.
                expect(tag).toHaveClass('ml-2');
                // The tag is taller than the title's line, so no vertical-align on it centres
                // it; a centred flex row does. Measured in the browser: +0.3px from the title's
                // centre, against +1.8px with the tag inline (#38655).
                expect(tabHeader(1)).toHaveClass(['flex', 'items-center']);
                expect(tag?.className).not.toContain('!');
                expect(spectator.query('p-badge')).not.toExist();
            });

            it('should show the number of errors on each tab', () => {
                stubPanelsScroll();
                makeRequiredAndEmpty('text1');
                makeRequiredAndEmpty('text3');
                makeRequiredAndEmpty('text11');

                component.fireWorkflowAction(saveAction);
                spectator.detectChanges();

                expect(errorTag(0)).toHaveText('2');
                expect(errorTag(1)).toHaveText('1');
            });

            // The developer chose to count failing rules, not fields: one field can add more than 1.
            it('should count every rule a field breaks', () => {
                stubPanelsScroll();
                breakRules('text11', [Validators.minLength(5), Validators.pattern(/^\d+$/)], 'abc');

                component.fireWorkflowAction(saveAction);
                spectator.detectChanges();

                expect(errorTag(1)).toHaveText('2');
            });

            it('should lower the count as the fields are fixed, without a second save', () => {
                stubPanelsScroll();
                makeRequiredAndEmpty('text1');
                makeRequiredAndEmpty('text3');
                component.fireWorkflowAction(saveAction);
                spectator.detectChanges();
                expect(errorTag(0)).toHaveText('2');

                fillIn('text3');
                spectator.detectChanges();

                expect(errorTag(0)).toHaveText('1');
            });

            it('should switch back to the first tab when only it has an error', () => {
                stubPanelsScroll();
                store.setActiveTab(1);
                spectator.detectChanges();
                const setActiveTabSpy = vi.spyOn(store, 'setActiveTab');
                makeRequiredAndEmpty('text1');

                component.fireWorkflowAction(saveAction);
                spectator.detectChanges();

                expect(setActiveTabSpy).toHaveBeenCalledTimes(1);
                expect(setActiveTabSpy).toHaveBeenCalledWith(0);
                expect(tabHeader(0)).toHaveAttribute('aria-selected', 'true');
                expect(hasErrorTag(0)).toBe(true);
                expect(hasErrorTag(1)).toBe(false);
            });

            it('should not show a tag before a save is attempted, even with invalid fields', () => {
                makeRequiredAndEmpty('text1');
                makeRequiredAndEmpty('text11');
                spectator.detectChanges();

                expect(hasErrorTag(0)).toBe(false);
                expect(hasErrorTag(1)).toBe(false);
            });

            it('should clear the tag once the tab is fixed, without a second save', () => {
                stubPanelsScroll();
                makeRequiredAndEmpty('text1');
                makeRequiredAndEmpty('text11');
                component.fireWorkflowAction(saveAction);
                spectator.detectChanges();
                expect(hasErrorTag(1)).toBe(true);

                fillIn('text11');
                spectator.detectChanges();

                expect(hasErrorTag(1)).toBe(false);
                expect(hasErrorTag(0)).toBe(true);
            });

            it('should show an error toast with a summary and the invalid message', () => {
                stubPanelsScroll();
                makeRequiredAndEmpty('text11');

                component.fireWorkflowAction(saveAction);

                expect(messageService.add).toHaveBeenCalledTimes(1);
                expect(messageService.add).toHaveBeenCalledWith({
                    severity: 'error',
                    summary: 'edit.content.form.invalid.title',
                    detail: 'edit.content.form.invalid.message'
                });
                expect(messageService.clear).not.toHaveBeenCalled();
            });

            it('should fire a valid form with no toast and no tab switch', () => {
                const fireSpy = vi.spyOn(store, 'fireWorkflowAction');
                const setActiveTabSpy = vi.spyOn(store, 'setActiveTab');

                component.fireWorkflowAction(saveAction);

                expect(fireSpy).toHaveBeenCalledTimes(1);
                // The store shows its own toast once the action succeeds.
                expect(messageService.add).not.toHaveBeenCalledWith(
                    expect.objectContaining({ severity: 'error' })
                );
                expect(setActiveTabSpy).not.toHaveBeenCalled();
            });

            // Fields hidden by a custom field script keep their validators: the save is still
            // blocked and the toast still explains it, but there is nothing to point at.
            it('should ignore a hidden field for the tag and the switch, but still block the save', () => {
                const scrollTo = stubPanelsScroll();
                const fireSpy = vi.spyOn(store, 'fireWorkflowAction');
                const setActiveTabSpy = vi.spyOn(store, 'setActiveTab');
                store.setFieldVisibility('text11', false);
                makeRequiredAndEmpty('text11');

                component.fireWorkflowAction(saveAction);
                spectator.detectChanges();
                // What the next animation frame runs.
                component.scrollToFirstError();

                expect(fireSpy).not.toHaveBeenCalled();
                expect(messageService.add).toHaveBeenCalledTimes(1);
                expect(setActiveTabSpy).not.toHaveBeenCalled();
                expect(tabHeader(0)).toHaveAttribute('aria-selected', 'true');
                expect(hasErrorTag(1)).toBe(false);
                expect(scrollTo).not.toHaveBeenCalled();
            });

            it('should move focus to the input of the first invalid field', () => {
                stubPanelsScroll();
                makeRequiredAndEmpty('text11');

                component.fireWorkflowAction(saveAction);
                spectator.detectChanges();
                // What the next animation frame runs.
                component.scrollToFirstError();

                const input = spectator.query<HTMLInputElement>('input#text11');
                expect(input).toExist();
                expect(document.activeElement).toBe(input);
            });

            // The smooth scroll already brings the field into view; a plain focus() would jump.
            it('should focus without scrolling', () => {
                stubPanelsScroll();
                makeRequiredAndEmpty('text11');
                component.fireWorkflowAction(saveAction);
                spectator.detectChanges();
                const input = spectator.query<HTMLInputElement>('input#text11') as HTMLInputElement;
                const focusSpy = vi.spyOn(input, 'focus');

                component.scrollToFirstError();

                expect(focusSpy).toHaveBeenCalledTimes(1);
                expect(focusSpy).toHaveBeenCalledWith({ preventScroll: true });
            });

            it('should scroll without failing when the invalid field has nothing focusable', () => {
                const scrollTo = stubPanelsScroll();
                const panels = spectator.queryAll('p-tabpanel');
                const cardField = document.createElement('dot-card-field');
                const marker = document.createElement('div');
                marker.className = 'field-error-marker';
                cardField.appendChild(marker);
                panels[0].prepend(cardField);
                const previousFocus = document.activeElement;

                expect(() => component.scrollToFirstError()).not.toThrow();
                expect(scrollTo).toHaveBeenCalledTimes(1);
                expect(document.activeElement).toBe(previousFocus);
            });

            it('should scroll to the visible marker, skipping hidden tab panels and hidden fields', () => {
                const scrollTo = stubPanelsScroll();
                store.setActiveTab(1);
                spectator.detectChanges();
                const [firstPanel, secondPanel] = spectator.queryAll('p-tabpanel');
                expect(firstPanel).toHaveAttribute('hidden');

                const placeMarker = (parent: Element, top: number) => {
                    const marker = document.createElement('div');
                    marker.className = 'field-error-marker';
                    marker.getBoundingClientRect = () => ({ top }) as DOMRect;
                    parent.prepend(marker);

                    return marker;
                };
                // Prepended in reverse, so the DOM order is: hidden panel, hidden field, visible.
                placeMarker(secondPanel, 500);
                const hiddenField = document.createElement('div');
                hiddenField.className = 'hidden';
                secondPanel.prepend(hiddenField);
                placeMarker(hiddenField, 300);
                placeMarker(firstPanel, 100);

                component.scrollToFirstError();

                // 500 minus the 80px offset; the hidden markers would give 20 or 220.
                expect(scrollTo).toHaveBeenCalledWith({ top: 420, behavior: 'smooth' });
            });
        });

        describe('three tabs', () => {
            beforeEach(() => initExisting(MOCK_CONTENTTYPE_3_TABS));

            it('should switch to the first tab with an error, left to right', () => {
                stubPanelsScroll();
                makeRequiredAndEmpty('text11');
                makeRequiredAndEmpty('text21');

                component.fireWorkflowAction(saveAction);
                spectator.detectChanges();

                expect(tabHeader(1)).toHaveAttribute('aria-selected', 'true');
                expect(hasErrorTag(1)).toBe(true);
                expect(hasErrorTag(2)).toBe(true);
                expect(hasErrorTag(0)).toBe(false);
            });
        });
    });

    // #38858 defect 6: the store's activeTab is the only source of the shown tab, for new
    // content too (it used to be pinned to 0 there, so the form kept a second, local copy).
    describe('Tabs follow the store activeTab (#38858)', () => {
        const tabHeader = (index: number) =>
            spectator.query(byTestId(`edit-content-tab-${index}`)) as HTMLElement;

        describe('new content', () => {
            beforeEach(() => {
                dotContentTypeService.getContentTypeWithRender.mockReturnValue(
                    of(MOCK_CONTENTTYPE_2_TABS)
                );
                workflowActionsService.getDefaultActions.mockReturnValue(
                    of(MOCK_SINGLE_WORKFLOW_ACTIONS)
                );
                store.initializeNewContent('TestMock');
                spectator.detectChanges();
            });

            it('should show the tab the store names', () => {
                expect(tabHeader(0)).toHaveAttribute('aria-selected', 'true');

                store.setActiveTab(1);
                spectator.detectChanges();

                expect(tabHeader(1)).toHaveAttribute('aria-selected', 'true');
                expect(tabHeader(0)).toHaveAttribute('aria-selected', 'false');
            });

            it('should move the store activeTab when the author picks a tab', () => {
                spectator.click(tabHeader(1));
                spectator.detectChanges();

                expect(store.activeTab()).toBe(1);
                expect(tabHeader(1)).toHaveAttribute('aria-selected', 'true');
            });
        });

        describe('existing content', () => {
            beforeEach(() => {
                dotContentTypeService.getContentTypeWithRender.mockReturnValue(
                    of(MOCK_CONTENTTYPE_2_TABS)
                );
                dotEditContentService.getContentById.mockReturnValue(
                    of(MOCK_CONTENTLET_1_OR_2_TABS)
                );
                workflowActionsService.getByInode.mockReturnValue(
                    of(MOCK_WORKFLOW_ACTIONS_NEW_ITEMNTTYPE_1_TAB)
                );
                workflowActionsService.getWorkFlowActions.mockReturnValue(
                    of(MOCK_SINGLE_WORKFLOW_ACTIONS)
                );
                dotWorkflowService.getWorkflowStatus.mockReturnValue(of(MOCK_WORKFLOW_STATUS));
                dotContentletService.canLock.mockReturnValue(
                    of({ canLock: true } as DotContentletCanLock)
                );
                store.initializeExistingContent({
                    inode: MOCK_CONTENTLET_1_OR_2_TABS.inode,
                    depth: DotContentletDepths.ONE
                });
                spectator.detectChanges();
            });

            it('should remember the picked tab for this contentlet', () => {
                spectator.click(tabHeader(1));
                spectator.detectChanges();

                expect(store.activeTab()).toBe(1);
                expect(store.uiState().lastTab).toEqual({
                    identifier: MOCK_CONTENTLET_1_OR_2_TABS.identifier,
                    title: 'New Tab',
                    index: 1
                });
                expect(tabHeader(1)).toHaveAttribute('aria-selected', 'true');
            });
        });
    });

    describe('Lock functionality', () => {
        beforeEach(() => {
            dotContentTypeService.getContentTypeWithRender.mockReturnValue(
                of(MOCK_CONTENTTYPE_1_TAB)
            );
            workflowActionsService.getByInode.mockReturnValue(
                of(MOCK_WORKFLOW_ACTIONS_NEW_ITEMNTTYPE_1_TAB)
            );
            dotEditContentService.getContentById.mockReturnValue(of(MOCK_CONTENTLET_1_OR_2_TABS));
            workflowActionsService.getWorkFlowActions.mockReturnValue(
                of(MOCK_SINGLE_WORKFLOW_ACTIONS)
            );
            dotWorkflowService.getWorkflowStatus.mockReturnValue(of(MOCK_WORKFLOW_STATUS));
        });

        describe('Locked / Unlocked State', () => {
            beforeEach(() => {
                dotContentletService.canLock.mockReturnValue(
                    of({ canLock: true } as DotContentletCanLock)
                );

                dotContentletService.lockContent.mockReturnValue(
                    of({
                        ...MOCK_CONTENTLET_1_OR_2_TABS,
                        locked: true,
                        lockedBy: 'dotcms.org.1',
                        lockedByName: 'Admin User',
                        lockedOn: new Date()
                    } as DotCMSContentlet)
                );

                dotContentletService.unlockContent.mockReturnValue(
                    of({
                        ...MOCK_CONTENTLET_1_OR_2_TABS,
                        locked: false,
                        lockedBy: null,
                        lockedByName: null,
                        lockedOn: null
                    } as DotCMSContentlet)
                );

                store.initializeExistingContent({
                    inode: MOCK_CONTENTLET_1_OR_2_TABS.inode,
                    depth: DotContentletDepths.ONE
                });

                spectator.detectChanges();
            });

            // The lock toggle UI moved out of this component; the form still reacts to
            // lock-state changes coming from the store, so we drive those directly.
            it('should call lockContent on the store when locking', () => {
                store.lockContent();

                expect(dotContentletService.lockContent).toHaveBeenCalled();
            });

            it('should call unlockContent on the store when unlocking', () => {
                store.unlockContent();

                expect(dotContentletService.unlockContent).toHaveBeenCalled();
            });

            it('should not reinitialize the form when only lock state changes', () => {
                const initFormSpy = vi.spyOn(
                    component as DotEditContentFormComponent & { initializeForm(): void },
                    'initializeForm'
                );

                store.lockContent();
                spectator.detectChanges();

                // identifier/inode/modDate did not change — form must not rebuild,
                // otherwise in-flight field state (e.g. category selections) is lost.
                expect(initFormSpy).not.toHaveBeenCalled();
            });
        });

        describe('lock controls UI', () => {
            beforeEach(() => {
                dotContentletService.canLock.mockReturnValue(
                    of({ canLock: true } as DotContentletCanLock)
                );

                store.initializeExistingContent({
                    inode: MOCK_CONTENTLET_1_OR_2_TABS.inode,
                    depth: DotContentletDepths.ONE
                }); // called with the inode of the contentlet

                spectator.detectChanges();
            });

            it('should never render the lock toggle in the command bar', () => {
                expect(spectator.query(byTestId('content-lock-controls'))).toBeFalsy();
                expect(spectator.query(byTestId('content-lock-switch'))).toBeFalsy();
            });
        });

        describe('Form dirty state after lock toggle', () => {
            beforeEach(() => {
                dotContentletService.canLock.mockReturnValue(
                    of({ canLock: true } as DotContentletCanLock)
                );

                dotContentletService.lockContent.mockReturnValue(
                    of({
                        ...MOCK_CONTENTLET_1_OR_2_TABS,
                        locked: true,
                        lockedBy: 'dotcms.org.1',
                        lockedByName: 'Admin User',
                        lockedOn: new Date()
                    } as DotCMSContentlet)
                );

                dotContentletService.unlockContent.mockReturnValue(
                    of({
                        ...MOCK_CONTENTLET_1_OR_2_TABS,
                        locked: false,
                        lockedBy: null,
                        lockedByName: null,
                        lockedOn: null
                    } as DotCMSContentlet)
                );

                // tick(500) triggers downstream effects (history feature loads versions)
                // that hit dotEditContentService — mock these so the fakeAsync flush
                // doesn't crash with "Cannot read properties of undefined".
                // The content opens locked by another user, so the store opens the sidebar for it
                // (#38655), and the sidebar loads its information and activities.
                dotEditContentService.getReferencePages.mockReturnValue(of(0));
                dotEditContentService.getActivities.mockReturnValue(of([]));
                dotEditContentService.getVersions.mockReturnValue(
                    of({
                        entity: [],
                        pagination: null,
                        errors: [],
                        i18nMessagesMap: {},
                        messages: [],
                        permissions: []
                    })
                );
                dotEditContentService.getPushPublishHistory.mockReturnValue(
                    of({
                        entity: [],
                        pagination: null,
                        errors: [],
                        i18nMessagesMap: {},
                        messages: [],
                        permissions: []
                    })
                );
            });

            it('should keep the form pristine when content opens locked (AC1, AC2, AC7)', fakeAsync(() => {
                dotEditContentService.getContentById.mockReturnValue(
                    of({
                        ...MOCK_CONTENTLET_1_OR_2_TABS,
                        locked: true,
                        lockedBy: 'dotcms.org.1',
                        lockedByName: 'Admin User',
                        lockedOn: new Date()
                    } as DotCMSContentlet)
                );

                store.initializeExistingContent({
                    inode: MOCK_CONTENTLET_1_OR_2_TABS.inode,
                    depth: DotContentletDepths.ONE
                });

                spectator.detectChanges();
                tick(0);
                spectator.detectChanges();

                expect(store.isFormDirty()).toBe(false);

                flush();
            }));

            it('should not mark form dirty when the content is locked (AC2 regression guard)', fakeAsync(() => {
                store.initializeExistingContent({
                    inode: MOCK_CONTENTLET_1_OR_2_TABS.inode,
                    depth: DotContentletDepths.ONE
                });

                spectator.detectChanges();

                tick(0);
                spectator.detectChanges();

                store.lockContent();
                spectator.detectChanges();

                // Locking patches the contentlet reference but must not dirty the form.
                expect(dotContentletService.lockContent).toHaveBeenCalled();
                expect(store.isFormDirty()).toBe(false);

                flush();
            }));

            it('should mark form dirty when a real field is edited (AC5, AC8)', fakeAsync(() => {
                store.initializeExistingContent({
                    inode: MOCK_CONTENTLET_1_OR_2_TABS.inode,
                    depth: DotContentletDepths.ONE
                });

                spectator.detectChanges();

                tick(0);
                spectator.detectChanges();

                // Real user edit routed through the rendered field input, so Angular's forms
                // machinery (not a manual markAsDirty) is what dirties the control.
                const input = spectator.query(byTestId('text2')) as HTMLInputElement;
                spectator.typeInElement('edited via DOM', input);
                spectator.detectChanges();
                expect(store.isFormDirty()).toBe(true);

                flush();
            }));

            it('should mark form dirty when locked content is unlocked and then a field is edited (AC6)', fakeAsync(() => {
                const lockedMock = {
                    ...MOCK_CONTENTLET_1_OR_2_TABS,
                    locked: true,
                    lockedBy: 'dotcms.org.1',
                    lockedByName: 'Admin User',
                    lockedOn: new Date()
                } as DotCMSContentlet;
                dotEditContentService.getContentById.mockReturnValue(of(lockedMock));

                store.initializeExistingContent({
                    inode: lockedMock.inode,
                    depth: DotContentletDepths.ONE
                });

                spectator.detectChanges();

                tick(0);
                spectator.detectChanges();
                expect(store.isFormDirty()).toBe(false);

                store.unlockContent();

                expect(dotContentletService.unlockContent).toHaveBeenCalled();

                spectator.detectChanges();

                // Real user edit routed through the rendered field input after unlocking.
                const input = spectator.query(byTestId('text2')) as HTMLInputElement;
                spectator.typeInElement('edited after unlock', input);
                spectator.detectChanges();
                expect(store.isFormDirty()).toBe(true);

                flush();
            }));

            it('should not re-enable the form when toggling lock so field CVAs do not re-emit (#35754, AC2)', fakeAsync(() => {
                store.initializeExistingContent({
                    inode: MOCK_CONTENTLET_1_OR_2_TABS.inode,
                    depth: DotContentletDepths.ONE
                });

                spectator.detectChanges();

                tick(0);
                spectator.detectChanges();

                expect(component.form.enabled).toBe(true);

                const enableSpy = vi.spyOn(component.form, 'enable');

                store.lockContent();
                spectator.detectChanges();

                expect(dotContentletService.lockContent).toHaveBeenCalled();

                // The lock patch replaces the contentlet reference, so the enable/disable
                // effect re-runs — but the form is already enabled, so the idempotent guard
                // must skip enable(). A redundant enable() would make async field CVAs (e.g.
                // the date field) re-emit and wrongly dirty the form.
                expect(enableSpy).not.toHaveBeenCalled();
                expect(store.isFormDirty()).toBe(false);

                flush();
            }));

            it('should preserve a real unsaved edit when toggling lock (#35754, AC6 regression)', fakeAsync(() => {
                store.initializeExistingContent({
                    inode: MOCK_CONTENTLET_1_OR_2_TABS.inode,
                    depth: DotContentletDepths.ONE
                });

                spectator.detectChanges();

                tick(0);
                spectator.detectChanges();

                // Real user edit before locking.
                spectator.typeInElement(
                    'user edit',
                    spectator.query(byTestId('text2')) as HTMLInputElement
                );
                expect(store.isFormDirty()).toBe(true);

                store.lockContent();
                spectator.detectChanges();

                // Locking must not clobber the user's real unsaved changes.
                expect(store.isFormDirty()).toBe(true);

                flush();
            }));

            it('treats a native `drop` as a genuine interaction, even as the very first one (drag-and-drop from the OS has no preceding pointerdown)', fakeAsync(() => {
                store.initializeExistingContent({
                    inode: MOCK_CONTENTLET_1_OR_2_TABS.inode,
                    depth: DotContentletDepths.ONE
                });

                spectator.detectChanges();
                tick(0);
                spectator.detectChanges();

                // Dragging a file in from the OS file manager: the drag starts outside the window,
                // so no `pointerdown` precedes it inside the field — only this native `drop` event.
                const field = spectator.query('[data-field-variable="text1"]') as HTMLElement;
                field.dispatchEvent(new Event('drop', { bubbles: true }));

                // The file field's CVA writes the dropped file's value later (after the upload).
                tick(1);
                component.form.get('text1')?.setValue('dropped-file-inode');
                spectator.detectChanges();

                // The drop latched the field, so the write is an edit, not a load-time write.
                expect(store.isFormDirty()).toBe(true);

                flush();
            }));

            it('keeps a real edit made right after the form renders, however long the editor stays open', fakeAsync(() => {
                store.initializeExistingContent({
                    inode: MOCK_CONTENTLET_1_OR_2_TABS.inode,
                    depth: DotContentletDepths.ONE
                });

                spectator.detectChanges();
                // A microtask flush is needed for the field to actually render.
                tick(0);
                spectator.detectChanges();

                // The author starts typing immediately, before the app settles.
                const input = spectator.query(byTestId('text2')) as HTMLInputElement;
                spectator.typeInElement('edited before settle', input);
                spectator.detectChanges();
                expect(store.isFormDirty()).toBe(true);

                // Nothing time-based clears it (the old 500 ms pristine timer is gone).
                tick(5000);
                spectator.detectChanges();

                expect(store.isFormDirty()).toBe(true);

                flush();
            }));
        });
    });

    // #38858 defect 1: dirty is value-based and lives in the store. A write only counts as an edit
    // when the author interacted with that field (or the write happens inside a user event);
    // every other write is a load-time settle that becomes the baseline, however late it lands.
    describe('Value-based dirty tracking (#38858 defect 1)', () => {
        type Write = (variable: string, value: string) => void;

        /** The real custom-field bridge, without `markDirty: false`, as shipped VTL calls it. */
        const bridgeSet: Write = (variable, value) => {
            const bridge = createFormBridge({
                type: 'angular',
                form: component.form,
                zone: spectator.inject(NgZone),
                dialogService: spectator.inject(DialogService)
            });
            bridge.set(variable, value);
            bridge.destroy();
        };

        /**
         * What a ControlValueAccessor's registered `onChange` does (Angular's view-to-model
         * pipeline): Relationship and Host/Folder call it when their data loads.
         */
        const cvaOnChange: Write = (variable, value) => {
            const control = component.form.get(variable);
            control?.setValue(value, { emitModelToViewChange: false });
            control?.markAsDirty();
        };

        const fieldHost = (variable: string) =>
            spectator.query(`[data-field-variable="${variable}"]`) as HTMLElement;

        const tabHeader = (index: number) =>
            spectator.query(byTestId(`edit-content-tab-${index}`)) as HTMLElement;

        beforeEach(fakeAsync(() => {
            dotContentTypeService.getContentTypeWithRender.mockReturnValue(
                of(MOCK_CONTENTTYPE_2_TABS)
            );
            workflowActionsService.getByInode.mockReturnValue(
                of(MOCK_WORKFLOW_ACTIONS_NEW_ITEMNTTYPE_1_TAB)
            );
            dotEditContentService.getContentById.mockReturnValue(of(MOCK_CONTENTLET_1_OR_2_TABS));
            workflowActionsService.getWorkFlowActions.mockReturnValue(
                of(MOCK_SINGLE_WORKFLOW_ACTIONS)
            );
            dotWorkflowService.getWorkflowStatus.mockReturnValue(of(MOCK_WORKFLOW_STATUS));
            dotContentletService.canLock.mockReturnValue(
                of({ canLock: true } as DotContentletCanLock)
            );
            dotEditContentService.getReferencePages.mockReturnValue(of(0));
            dotEditContentService.getActivities.mockReturnValue(of([]));
            dotEditContentService.getVersions.mockReturnValue(
                of({
                    entity: [],
                    pagination: null,
                    errors: [],
                    i18nMessagesMap: {},
                    messages: [],
                    permissions: []
                })
            );
            dotEditContentService.getPushPublishHistory.mockReturnValue(
                of({
                    entity: [],
                    pagination: null,
                    errors: [],
                    i18nMessagesMap: {},
                    messages: [],
                    permissions: []
                })
            );

            store.initializeExistingContent({
                inode: MOCK_CONTENTLET_1_OR_2_TABS.inode,
                depth: DotContentletDepths.ONE
            });
            spectator.detectChanges();
            tick(0);
            spectator.detectChanges();
        }));

        it('should tag every rendered field with its variable', () => {
            expect(fieldHost('text1')).toBeTruthy();
            expect(fieldHost('text2')).toBeTruthy();
        });

        it('should start clean, with the built values as the baseline', () => {
            expect(store.isFormDirty()).toBe(false);
            expect(store.form().values['text1']).toBe(MOCK_CONTENTLET_1_OR_2_TABS['text1']);
            expect(store.form().baseline).toEqual(store.form().values);
        });

        describe.each<[string, Write]>([
            ['a custom field bridge set', bridgeSet],
            ['a Relationship-style CVA onChange', cvaOnChange],
            ['a Host/Folder-style CVA onChange', cvaOnChange]
        ])('%s', (_kind, write) => {
            it('should not mark the form dirty when it lands before any interaction', () => {
                write('text1', 'loaded value');

                expect(store.form().values['text1']).toBe('loaded value');
                expect(store.isFormDirty()).toBe(false);
            });

            it('should not mark the form dirty when it lands after a click on a tab', fakeAsync(() => {
                tabHeader(1).dispatchEvent(new Event('pointerdown', { bubbles: true }));
                tabHeader(1).dispatchEvent(new Event('click', { bubbles: true }));

                // A later task: the user event is over.
                tick(1);
                write('text1', 'loaded value');

                expect(store.form().values['text1']).toBe('loaded value');
                expect(store.isFormDirty()).toBe(false);
            }));

            it('should not mark the form dirty when it lands in the same task as a click on a tab', () => {
                // A field that initialises when its tab panel shows writes inside the tab click.
                const tab = tabHeader(1);
                tab.addEventListener('click', () => write('text1', 'loaded value'));

                tab.dispatchEvent(new Event('pointerdown', { bubbles: true }));
                tab.dispatchEvent(new Event('click', { bubbles: true }));

                expect(store.form().values['text1']).toBe('loaded value');
                expect(store.isFormDirty()).toBe(false);
            });

            it('should mark the form dirty when the author edited that field', () => {
                fieldHost('text1').dispatchEvent(new Event('input', { bubbles: true }));

                write('text1', 'edited value');

                expect(store.isFormDirty()).toBe(true);
            });
        });

        it('should not mark the form dirty for a load write that lands well after 500 ms', fakeAsync(() => {
            tick(5000);

            bridgeSet('text1', 'slow 3G value');

            expect(store.form().values['text1']).toBe('slow 3G value');
            expect(store.isFormDirty()).toBe(false);
        }));

        it('should not count a focus or a navigation key in a field as an edit', fakeAsync(() => {
            fieldHost('text1').dispatchEvent(new FocusEvent('focusin', { bubbles: true }));
            fieldHost('text1').dispatchEvent(
                new KeyboardEvent('keydown', { key: 'Tab', bubbles: true })
            );

            // A later task: the user event is over.
            tick(1);
            cvaOnChange('text1', 'loaded value');

            expect(store.form().values['text1']).toBe('loaded value');
            expect(store.isFormDirty()).toBe(false);
        }));

        it('should mark the form dirty for a later write to a field the author pressed on (overlay pickers write after the trigger was pressed)', fakeAsync(() => {
            fieldHost('text1').dispatchEvent(new Event('pointerdown', { bubbles: true }));

            // A later task: the user event is over.
            tick(1);
            cvaOnChange('text1', 'picked option');

            expect(store.isFormDirty()).toBe(true);
        }));

        describe('an iframe custom field (T-D1b)', () => {
            /** What the iframe field dispatches on its element for an event inside its iframe. */
            const forwardFromIframe = (variable: string, detail: FieldInteractionDetail) =>
                fieldHost(variable).dispatchEvent(
                    new CustomEvent(FIELD_INTERACTION_EVENT, { bubbles: true, detail })
                );

            it('should mark the form dirty for a bridge set after the author typed inside the iframe', fakeAsync(() => {
                forwardFromIframe('text1', { type: 'input' });

                // The script inside the iframe writes later, through the bridge.
                tick(1);
                bridgeSet('text1', 'typed in the iframe');

                expect(store.isFormDirty()).toBe(true);
            }));

            it('should not count a navigation key inside the iframe as an edit', fakeAsync(() => {
                forwardFromIframe('text1', { type: 'keydown', key: 'Tab' });

                tick(1);
                bridgeSet('text1', 'loaded by the script');

                expect(store.form().values['text1']).toBe('loaded by the script');
                expect(store.isFormDirty()).toBe(false);
            }));
        });

        describe('the WYSIWYG field’s TinyMCE iframe (#38858 review)', () => {
            /**
             * TinyMCE's editing area is its own document, as the WYSIWYG field forwards it: the
             * change reaches the form control from TinyMCE's listener on that document's body.
             * jsdom can't make the trusted event the author's typing is, so the filter accepts it.
             */
            const tinymceIn = (variable: string) => {
                const editorDoc = document.implementation.createHTMLDocument('tinymce');
                editorDoc.body.addEventListener('input', () =>
                    cvaOnChange(variable, 'typed in TinyMCE')
                );
                const stopForwarding = forwardFieldInteractions(
                    editorDoc,
                    fieldHost(variable),
                    () => true
                );

                return { editorDoc, stopForwarding };
            };

            it('should mark the form dirty when the author types in the editor', () => {
                const { editorDoc, stopForwarding } = tinymceIn('text1');

                editorDoc.body.dispatchEvent(new Event('input', { bubbles: true }));
                stopForwarding();

                expect(store.form().values['text1']).toBe('typed in TinyMCE');
                expect(store.isFormDirty()).toBe(true);
            });
        });

        describe('an editor-mode change (#38858 review)', () => {
            /**
             * The mode dropdown's options and the switch-editor confirmation are appended to the
             * body, outside the form's host, so no field interaction precedes the change: the
             * field's `disabledWYSIWYGChange` is the only sign the author picked a mode.
             */
            it('should mark the form dirty when a field reports a new editor mode', () => {
                const field = spectator.query(DotEditContentFieldComponent);
                const newModes = ['text1@ToggleEditor'];

                field?.disabledWYSIWYGChange.emit(newModes);

                expect(store.form().values[DISABLED_WYSIWYG_FIELD]).toEqual(newModes);
                expect(store.form().editedFields[DISABLED_WYSIWYG_FIELD]).toBe(true);
                expect(store.isFormDirty()).toBe(true);
            });
        });

        it('should count a bridge set to another field inside the same user event as an edit', () => {
            const customField = fieldHost('text2');
            customField.addEventListener('click', () => bridgeSet('text1', 'derived by script'));

            customField.dispatchEvent(new Event('click', { bubbles: true }));

            expect(store.form().editedFields['text1']).toBe(true);
            expect(store.isFormDirty()).toBe(true);
        });

        it('should mark the form dirty when the author types in a field', () => {
            spectator.typeInElement(
                'typed',
                spectator.query(byTestId('text2')) as HTMLInputElement
            );
            spectator.detectChanges();

            expect(store.form().values['text2']).toBe('typed');
            expect(store.isFormDirty()).toBe(true);
        });

        it('should not be dirty again once the author restores the original value', () => {
            const input = spectator.query(byTestId('text2')) as HTMLInputElement;
            const original = input.value;

            spectator.typeInElement('typed', input);
            spectator.typeInElement(original, input);

            expect(store.isFormDirty()).toBe(false);
        });

        describe('a field that is still loading (#38884, Slow 3G)', () => {
            beforeEach(() => store.setFieldLoading('text2', true));

            it('should stay pristine when the loading field’s value lands while the author works in another field', () => {
                // The author presses in field A; field B's request answers in the same task.
                const fieldA = fieldHost('text1');
                fieldA.addEventListener('click', () => cvaOnChange('text2', 'loaded value'));

                fieldA.dispatchEvent(new Event('pointerdown', { bubbles: true }));
                fieldA.dispatchEvent(new Event('click', { bubbles: true }));

                expect(store.form().values['text2']).toBe('loaded value');
                expect(store.form().editedFields['text2']).toBeUndefined();
                expect(store.isFormDirty()).toBe(false);
            });

            it('should stay pristine when the author presses on the loading field before its value lands', fakeAsync(() => {
                fieldHost('text2').dispatchEvent(new Event('pointerdown', { bubbles: true }));
                fieldHost('text2').dispatchEvent(new Event('click', { bubbles: true }));

                tick(5000);
                bridgeSet('text2', 'slow 3G value');

                expect(store.form().values['text2']).toBe('slow 3G value');
                expect(store.isFormDirty()).toBe(false);
            }));

            it('should still count the author’s edit in another field', () => {
                fieldHost('text1').dispatchEvent(new Event('input', { bubbles: true }));

                cvaOnChange('text1', 'edited value');
                cvaOnChange('text2', 'loaded value');

                expect(store.form().baseline['text2']).toBe('loaded value');
                expect(store.isFormDirty()).toBe(true);
            });

            it('should count an edit to the field once it is ready', fakeAsync(() => {
                cvaOnChange('text2', 'loaded value');
                store.setFieldLoading('text2', false);

                fieldHost('text2').dispatchEvent(new Event('pointerdown', { bubbles: true }));
                tick(1);
                cvaOnChange('text2', 'picked value');

                expect(store.isFormDirty()).toBe(true);
            }));
        });
    });

    describe('Load writes through the real Relationship and Host/Folder fields (T-D1)', () => {
        type PreparedRelationship = ReturnType<RelationshipFieldService['prepareField']>;
        type SitesPage = ReturnType<DotBrowsingService['getSitesPage']>;

        let relationshipLoad$: Subject<unknown>;
        let sitesPage$: Subject<{ sites: TreeNodeItem[]; pagination: DotPagination }>;

        const site = (hostname: string): TreeNodeItem => ({
            key: hostname,
            label: hostname,
            data: { type: 'site', id: `${hostname}-id`, hostname, path: '' }
        });

        const related = (identifier: string) => ({ identifier }) as DotCMSContentlet;

        const [firstRow] = MOCK_CONTENTTYPE_1_TAB.layout;
        const [firstColumn, ...otherColumns] = firstRow.columns ?? [];

        const contentType: DotCMSContentType = {
            ...MOCK_CONTENTTYPE_1_TAB,
            fields: [
                ...MOCK_CONTENTTYPE_1_TAB.fields,
                RELATIONSHIP_FIELD_MOCK,
                HOST_FOLDER_TEXT_MOCK
            ],
            layout: [
                {
                    ...firstRow,
                    columns: [
                        {
                            ...firstColumn,
                            fields: [
                                ...firstColumn.fields,
                                RELATIONSHIP_FIELD_MOCK,
                                HOST_FOLDER_TEXT_MOCK
                            ]
                        },
                        ...otherColumns
                    ]
                },
                ...MOCK_CONTENTTYPE_1_TAB.layout.slice(1)
            ]
        };

        const relationshipField = () =>
            spectator.query(DotRelationshipFieldComponent) as DotRelationshipFieldComponent;
        const hostFolderField = () =>
            spectator.query(DotHostFolderFieldComponent) as DotHostFolderFieldComponent;

        /** A press inside the field: what a real relate, unrelate or folder pick starts with. */
        const pressOn = (variable: string) =>
            spectator
                .query(`[data-field-variable="${variable}"]`)
                ?.dispatchEvent(new Event('pointerdown', { bubbles: true }));

        /** The Relationship store's own load: `initialize` resolving `prepareField`. */
        const relationshipLoads = (data: DotCMSContentlet[]) => {
            relationshipLoad$.next({
                contentType: null,
                isNewEditorEnabled: false,
                relationships: null,
                selectionMode: 'multiple',
                columns: [],
                data
            });
            spectator.detectChanges();
        };

        /** The Host/Folder store's own load: `loadSites` resolving its first page of sites. */
        const hostFolderLoads = (sites: TreeNodeItem[]) => {
            sitesPage$.next({
                sites,
                pagination: { currentPage: 1, perPage: 40, totalEntries: sites.length }
            });
            spectator.detectChanges();
        };

        beforeEach(fakeAsync(() => {
            relationshipLoad$ = new Subject();
            sitesPage$ = new Subject();
            vi.spyOn(spectator.inject(RelationshipFieldService), 'prepareField').mockReturnValue(
                relationshipLoad$ as unknown as PreparedRelationship
            );
            const browsing = spectator.inject(DotBrowsingService);
            vi.spyOn(browsing, 'getSitesPage').mockReturnValue(sitesPage$ as unknown as SitesPage);
            // The saved value names a host: the load looks it up first, and finds no exact match.
            vi.spyOn(browsing, 'resolveSiteByHostname').mockReturnValue(of(null));

            dotContentTypeService.getContentTypeWithRender.mockReturnValue(of(contentType));
            dotEditContentService.getReferencePages.mockReturnValue(of(0));
            dotEditContentService.getActivities.mockReturnValue(of([]));
            const emptyPage = {
                entity: [],
                pagination: null,
                errors: [],
                i18nMessagesMap: {},
                messages: [],
                permissions: []
            };
            dotEditContentService.getVersions.mockReturnValue(of(emptyPage));
            dotEditContentService.getPushPublishHistory.mockReturnValue(of(emptyPage));
            workflowActionsService.getByInode.mockReturnValue(
                of(MOCK_WORKFLOW_ACTIONS_NEW_ITEMNTTYPE_1_TAB)
            );
            dotEditContentService.getContentById.mockReturnValue(of(MOCK_CONTENTLET_1_OR_2_TABS));
            workflowActionsService.getWorkFlowActions.mockReturnValue(
                of(MOCK_SINGLE_WORKFLOW_ACTIONS)
            );
            dotWorkflowService.getWorkflowStatus.mockReturnValue(of(MOCK_WORKFLOW_STATUS));
            dotContentletService.canLock.mockReturnValue(
                of({ canLock: true } as DotContentletCanLock)
            );

            store.initializeExistingContent({
                inode: MOCK_CONTENTLET_1_OR_2_TABS.inode,
                depth: DotContentletDepths.ONE
            });
            spectator.detectChanges();
            tick(0);
            spectator.detectChanges();
        }));

        it('should render both real fields, waiting on their loads', () => {
            expect(relationshipField()).toBeTruthy();
            expect(hostFolderField()).toBeTruthy();
            expect(store.isFormDirty()).toBe(false);
        });

        it('should not mark the form dirty when the Relationship field loads its items', () => {
            relationshipLoads([related('rel-1'), related('rel-2')]);

            expect(store.form().values['relationshipField']).toBe('rel-1,rel-2');
            expect(store.isFormDirty()).toBe(false);
        });

        it('should not mark the form dirty when the Host/Folder field resolves its site', () => {
            hostFolderLoads([site('demo.dotcms.com')]);

            expect(store.form().values['siteOrFolder']).toBe('demo.dotcms.com:/');
            expect(store.isFormDirty()).toBe(false);
        });

        it('should not mark the form dirty when both load slowly, five seconds after the form is built', fakeAsync(() => {
            tick(5000);
            relationshipLoads([related('rel-1')]);
            hostFolderLoads([site('demo.dotcms.com')]);

            expect(store.form().values['relationshipField']).toBe('rel-1');
            expect(store.form().values['siteOrFolder']).toBe('demo.dotcms.com:/');
            expect(store.isFormDirty()).toBe(false);
        }));

        it('should mark the form dirty when the author relates an item', fakeAsync(() => {
            relationshipLoads([related('rel-1')]);

            pressOn('relationshipField');
            // The pick comes back from a dialog or an overlay outside the field, in a later task.
            tick(1);
            relationshipField().store.setData([related('rel-1'), related('rel-2')]);
            spectator.detectChanges();

            expect(store.form().values['relationshipField']).toBe('rel-1,rel-2');
            expect(store.isFormDirty()).toBe(true);
        }));

        it('should report the Host/Folder field as loading until its site resolves', fakeAsync(() => {
            expect(store.loadingFields()['siteOrFolder']).toBe(1);

            hostFolderLoads([site('demo.dotcms.com')]);
            tick(1);

            expect(store.loadingFields()['siteOrFolder']).toBeUndefined();
        }));

        it('should stay pristine when the author presses on the Host/Folder field while it loads (#38884, Slow 3G)', fakeAsync(() => {
            pressOn('siteOrFolder');
            tick(5000);

            hostFolderLoads([site('demo.dotcms.com')]);
            tick(1);

            expect(store.form().values['siteOrFolder']).toBe('demo.dotcms.com:/');
            expect(store.isFormDirty()).toBe(false);
        }));

        it('should stay pristine when the Host/Folder site resolves during a press in another field (#38884, Slow 3G)', fakeAsync(() => {
            const otherField = spectator.query('[data-field-variable="text1"]') as HTMLElement;
            otherField.addEventListener('pointerdown', () =>
                hostFolderLoads([site('demo.dotcms.com')])
            );

            pressOn('text1');
            tick(1);

            expect(store.form().values['siteOrFolder']).toBe('demo.dotcms.com:/');
            expect(store.isFormDirty()).toBe(false);
        }));

        it('should mark the form dirty when the author picks another site', fakeAsync(() => {
            hostFolderLoads([site('demo.dotcms.com')]);
            // The author's press is a later task than the load: the field is ready by then (#38884).
            tick(1);

            pressOn('siteOrFolder');
            // The pick comes back from a dialog or an overlay outside the field, in a later task.
            tick(1);
            hostFolderField().store.setPendingNode(site('other.dotcms.com'));
            hostFolderField().store.commit();
            spectator.detectChanges();

            expect(store.form().values['siteOrFolder']).toBe('other.dotcms.com:/');
            expect(store.isFormDirty()).toBe(true);
        }));
    });

    describe('disabledWYSIWYG functionality', () => {
        describe('onDisabledWYSIWYGChange', () => {
            beforeEach(() => {
                dotContentTypeService.getContentTypeWithRender.mockReturnValue(
                    of(MOCK_CONTENTTYPE_1_TAB)
                );
                workflowActionsService.getByInode.mockReturnValue(
                    of(MOCK_WORKFLOW_ACTIONS_NEW_ITEMNTTYPE_1_TAB)
                );
                dotEditContentService.getContentById.mockReturnValue(
                    of(MOCK_CONTENTLET_1_OR_2_TABS)
                );
                workflowActionsService.getWorkFlowActions.mockReturnValue(
                    of(MOCK_SINGLE_WORKFLOW_ACTIONS)
                );
                dotWorkflowService.getWorkflowStatus.mockReturnValue(of(MOCK_WORKFLOW_STATUS));
                dotContentletService.canLock.mockReturnValue(
                    of({ canLock: true } as DotContentletCanLock)
                );

                store.initializeExistingContent({
                    inode: MOCK_CONTENTLET_1_OR_2_TABS.inode,
                    depth: DotContentletDepths.ONE
                });

                spectator.detectChanges();
            });

            it('should update disabledWYSIWYG form control when onDisabledWYSIWYGChange is called', () => {
                const newDisabledWYSIWYG = ['newField1', 'newField2'];
                const disabledWYSIWYGControl = component.form.get('disabledWYSIWYG');

                // Verify initial value
                expect(disabledWYSIWYGControl?.value).toEqual(['wysiwygField1', 'wysiwygField2']);

                // Call the method
                component.onDisabledWYSIWYGChange(newDisabledWYSIWYG);

                // Verify the control was updated
                expect(disabledWYSIWYGControl?.value).toEqual(newDisabledWYSIWYG);
            });

            it('should not throw error when onDisabledWYSIWYGChange is called and form does not exist', () => {
                // Set form to null to simulate case where form doesn't exist
                component.form = null;

                expect(() => {
                    component.onDisabledWYSIWYGChange(['test']);
                }).not.toThrow();
            });

            it('should not throw error when onDisabledWYSIWYGChange is called and disabledWYSIWYG control does not exist', () => {
                // Remove the disabledWYSIWYG control
                component.form.removeControl('disabledWYSIWYG');

                expect(() => {
                    component.onDisabledWYSIWYGChange(['test']);
                }).not.toThrow();
            });

            it('should emit event when disabledWYSIWYG form control value changes', () => {
                const disabledWYSIWYGControl = component.form.get('disabledWYSIWYG');
                const spy = vi.spyOn(disabledWYSIWYGControl!, 'setValue');

                component.onDisabledWYSIWYGChange(['newField']);

                expect(spy).toHaveBeenCalledWith(['newField'], { emitEvent: true });
            });
        });

        describe('with different contentlet scenarios', () => {
            it('should handle contentlet without disabledWYSIWYG property', () => {
                dotContentTypeService.getContentTypeWithRender.mockReturnValue(
                    of(MOCK_CONTENTTYPE_1_TAB)
                );
                workflowActionsService.getByInode.mockReturnValue(
                    of(MOCK_WORKFLOW_ACTIONS_NEW_ITEMNTTYPE_1_TAB)
                );
                dotEditContentService.getContentById.mockReturnValue(
                    of(MOCK_CONTENTLET_WITHOUT_DISABLED_WYSIWYG)
                );
                workflowActionsService.getWorkFlowActions.mockReturnValue(
                    of(MOCK_SINGLE_WORKFLOW_ACTIONS)
                );
                dotWorkflowService.getWorkflowStatus.mockReturnValue(of(MOCK_WORKFLOW_STATUS));
                dotContentletService.canLock.mockReturnValue(
                    of({ canLock: true } as DotContentletCanLock)
                );

                store.initializeExistingContent({
                    inode: MOCK_CONTENTLET_WITHOUT_DISABLED_WYSIWYG.inode,
                    depth: DotContentletDepths.ONE
                });

                spectator.detectChanges();

                const disabledWYSIWYGControl = component.form.get('disabledWYSIWYG');
                expect(disabledWYSIWYGControl).toBeTruthy();
                expect(disabledWYSIWYGControl?.value).toEqual([]);
            });

            it('should include disabledWYSIWYG in form values when form is processed', () => {
                dotContentTypeService.getContentTypeWithRender.mockReturnValue(
                    of(MOCK_CONTENTTYPE_1_TAB)
                );
                workflowActionsService.getByInode.mockReturnValue(
                    of(MOCK_WORKFLOW_ACTIONS_NEW_ITEMNTTYPE_1_TAB)
                );
                dotEditContentService.getContentById.mockReturnValue(
                    of(MOCK_CONTENTLET_1_OR_2_TABS)
                );
                workflowActionsService.getWorkFlowActions.mockReturnValue(
                    of(MOCK_SINGLE_WORKFLOW_ACTIONS)
                );
                dotWorkflowService.getWorkflowStatus.mockReturnValue(of(MOCK_WORKFLOW_STATUS));
                dotContentletService.canLock.mockReturnValue(
                    of({ canLock: true } as DotContentletCanLock)
                );

                store.initializeExistingContent({
                    inode: MOCK_CONTENTLET_1_OR_2_TABS.inode,
                    depth: DotContentletDepths.ONE
                });

                spectator.detectChanges();

                const formValues = component.form.value;
                expect(formValues.disabledWYSIWYG).toEqual(['wysiwygField1', 'wysiwygField2']);
            });
        });
    });

    describe('Form value processing', () => {
        beforeEach(() => {
            dotContentTypeService.getContentTypeWithRender.mockReturnValue(
                of(MOCK_CONTENTTYPE_1_TAB)
            );
            workflowActionsService.getDefaultActions.mockReturnValue(
                of(MOCK_SINGLE_WORKFLOW_ACTIONS)
            );
            workflowActionsService.getWorkFlowActions.mockReturnValue(
                of(MOCK_SINGLE_WORKFLOW_ACTIONS)
            );
            dotContentletService.canLock.mockReturnValue(
                of({ canLock: true } as DotContentletCanLock)
            );

            store.initializeNewContent('TestMock');
            spectator.detectChanges();
        });

        it('should send the processed form values to the store when the form changes', () => {
            component.form.get('text1')?.setValue('test string');
            component.form.get('text2')?.setValue('another string');

            expect(store.form().values).toEqual(
                expect.objectContaining({ text1: 'test string', text2: 'another string' })
            );
        });

        describe('category values', () => {
            beforeEach(() => {
                const categoryField = {
                    fieldType: 'Category',
                    variable: 'categories',
                    readOnly: false,
                    required: false
                } as unknown as DotCMSContentTypeField;

                const originalFormFields = component.$formFields();
                vi.spyOn(component, '$formFields').mockReturnValue([
                    ...originalFormFields,
                    categoryField
                ]);
            });

            it('should convert non-array category values to empty array in processed form values', () => {
                // The translation scenario, where categories is an empty string
                component.form.addControl('categories', new FormControl(''));

                expect(store.form().values['categories']).toEqual([]);
            });

            it('should preserve array category values in processed form values', () => {
                component.form.addControl('categories', new FormControl(['inode1', 'inode2']));

                expect(store.form().values['categories']).toEqual(['inode1', 'inode2']);
            });
        });
    });

    describe('Historical Version Functionality', () => {
        let historicalContentlet: DotCMSContentlet;

        beforeEach(() => {
            dotContentTypeService.getContentTypeWithRender.mockReturnValue(
                of(MOCK_CONTENTTYPE_2_TABS)
            );
            dotEditContentService.getContentById.mockReturnValue(of(MOCK_CONTENTLET_1_OR_2_TABS));
            workflowActionsService.getByInode.mockReturnValue(
                of(MOCK_WORKFLOW_ACTIONS_NEW_ITEMNTTYPE_1_TAB)
            );
            workflowActionsService.getWorkFlowActions.mockReturnValue(
                of(MOCK_SINGLE_WORKFLOW_ACTIONS)
            );
            dotWorkflowService.getWorkflowStatus.mockReturnValue(of(MOCK_WORKFLOW_STATUS));
            dotContentletService.canLock.mockReturnValue(
                of({ canLock: true } as DotContentletCanLock)
            );

            // Setup mock for historical content - used across multiple tests.
            // Use a different inode so the form reinitialize effect detects a
            // real identity change (matches real historical-version responses).
            historicalContentlet = {
                ...MOCK_CONTENTLET_1_OR_2_TABS,
                inode: 'historical-inode',
                text1: 'historical content'
            };
            dotContentletService.getContentletByInode.mockReturnValue(of(historicalContentlet));

            store.initializeExistingContent({
                inode: MOCK_CONTENTLET_1_OR_2_TABS.inode,
                depth: DotContentletDepths.ONE
            });
            spectator.detectChanges();
        });

        describe('Form State Management', () => {
            it.skip('should disable / enable form when exiting historical version view', () => {
                // Start by simulating historical version state
                store.loadVersionContent('historical-inode');
                spectator.detectChanges();
                expect(component.form.disabled).toBe(true);

                // Exit historical version using the store's public method
                store.exitHistoricalView();
                spectator.detectChanges();

                // Form should be enabled again
                expect(component.form.enabled).toBe(true);
            });

            it('should reinitialize form when contentlet changes', () => {
                const initFormSpy = vi.spyOn(
                    component as DotEditContentFormComponent & { initializeForm(): void },
                    'initializeForm'
                );
                const initListenerSpy = vi.spyOn(
                    component as DotEditContentFormComponent & { initializeFormListener(): void },
                    'initializeFormListener'
                );

                // Simulate contentlet change by loading a historical version (triggers the effect)
                store.loadVersionContent('new-inode');
                spectator.detectChanges();

                expect(initFormSpy).toHaveBeenCalled();
                expect(initListenerSpy).toHaveBeenCalled();
            });
        });

        describe('Historical Version UI Elements', () => {
            it('should hide the status tag and command bar when viewing historical version', () => {
                // Initially the normal-view command bar should be visible
                expect(spectator.query(byTestId('content-status-tag'))).toBeTruthy();
                expect(spectator.query(byTestId('command-bar-actions'))).toBeTruthy();

                // Simulate loading a historical version using the store's public method
                store.loadVersionContent('historical-inode');
                spectator.detectChanges();

                // The status tag and command bar should be hidden
                expect(spectator.query(byTestId('content-status-tag'))).toBeFalsy();
                expect(spectator.query(byTestId('command-bar-actions'))).toBeFalsy();
            });

            it('should show previewing label when viewing historical version', () => {
                // Initially previewing label should not be visible
                const previewingLabel = spectator.query(byTestId('previewing-label'));
                expect(previewingLabel).toBeFalsy();

                // Simulate loading a historical version using the store's public method
                store.loadVersionContent('historical-inode');
                spectator.detectChanges();

                // Previewing label should be visible (restore/close live in the sidebar banner)
                const previewingLabelAfter = spectator.query(byTestId('previewing-label'));
                expect(previewingLabelAfter).toBeTruthy();
            });
        });

        describe('State Transitions', () => {
            it('should properly transition from normal to historical view', () => {
                // Initial state - normal view
                expect(store.isViewingHistoricalVersion()).toBe(false);
                //TODO: enable this when all fields have disable state expect(component.form.enabled).toBe(true);

                const statusTag = spectator.query(byTestId('content-status-tag'));
                const commandBar = spectator.query(byTestId('command-bar-actions'));
                const previewingLabel = spectator.query(byTestId('previewing-label'));

                expect(statusTag).toBeTruthy();
                expect(commandBar).toBeTruthy();
                expect(previewingLabel).toBeFalsy();

                // Simulate loading a historical version using the store's public method
                store.loadVersionContent('historical-inode');
                spectator.detectChanges();

                // Check historical view state
                //TODO: enable this when all fields have disable state expect(component.form.disabled).toBe(true);

                const statusTagAfter = spectator.query(byTestId('content-status-tag'));
                const commandBarAfter = spectator.query(byTestId('command-bar-actions'));
                const previewingLabelAfter = spectator.query(byTestId('previewing-label'));

                expect(statusTagAfter).toBeFalsy();
                expect(commandBarAfter).toBeFalsy();
                expect(previewingLabelAfter).toBeTruthy();
            });

            it('should properly transition from historical to normal view', () => {
                // Start in historical view using the store's public method
                store.loadVersionContent('historical-inode');
                spectator.detectChanges();

                //TODO: enable this when all fields have disable state expect(component.form.disabled).toBe(true);
                expect(spectator.query(byTestId('previewing-label'))).toBeTruthy();

                // Transition back to normal view using the store's public method
                store.exitHistoricalView();
                spectator.detectChanges();

                // Check normal view state
                expect(component.form.enabled).toBe(true);

                const statusTag = spectator.query(byTestId('content-status-tag'));
                const commandBar = spectator.query(byTestId('command-bar-actions'));
                const previewingLabel = spectator.query(byTestId('previewing-label'));

                expect(statusTag).toBeTruthy();
                expect(commandBar).toBeTruthy();
                expect(previewingLabel).toBeFalsy();
            });
        });
    });

    describe('Manual translation — $shouldRenderFields', () => {
        beforeEach(() => {
            // Prevent form rebuilding from creating a FormGroup and triggering
            // extra change detection cycles that cause NG0101 inside fakeAsync.
            type PrivateFormMethods = {
                initializeForm: () => void;
                initializeFormListener: () => void;
            };
            vi.spyOn(component as unknown as PrivateFormMethods, 'initializeForm').mockReturnValue(
                undefined
            );
            vi.spyOn(
                component as unknown as PrivateFormMethods,
                'initializeFormListener'
            ).mockReturnValue(undefined);
            spectator.detectChanges();
        });

        it('should toggle $shouldRenderFields false then back to true when isManualTranslation is true', fakeAsync(() => {
            patchState(store, { contentletMode: 'copy', isManualTranslation: true });
            spectator.detectChanges();

            expect(component.$shouldRenderFields()).toBe(false);

            tick(); // advance past the setTimeout(0)

            expect(component.$shouldRenderFields()).toBe(true);
        }));

        it('should toggle $shouldRenderFields false then back to true when isManualTranslation is false (populate)', fakeAsync(() => {
            patchState(store, { contentletMode: 'copy', isManualTranslation: false });
            spectator.detectChanges();

            expect(component.$shouldRenderFields()).toBe(false);

            tick();

            expect(component.$shouldRenderFields()).toBe(true);
        }));
    });
});
