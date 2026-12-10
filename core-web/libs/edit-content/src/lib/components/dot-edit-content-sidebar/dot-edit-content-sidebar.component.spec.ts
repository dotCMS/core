import { patchState, WritableStateSource } from '@ngrx/signals';
import {
    byTestId,
    createComponentFactory,
    mockProvider,
    Spectator,
    SpyObject
} from '@openng/spectator/vitest';
import { MockComponent } from 'ng-mocks';
import { NEVER, of, Subject } from 'rxjs';
import { vi } from 'vitest';

import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { fakeAsync, tick } from '@angular/core/testing';
import { By } from '@angular/platform-browser';
import { ActivatedRoute, Router } from '@angular/router';

import { ConfirmationService, MessageService } from 'primeng/api';
import { Button } from 'primeng/button';
import { DialogService } from 'primeng/dynamicdialog';
import { Tabs, TabsModule } from 'primeng/tabs';
import { Tooltip } from 'primeng/tooltip';

import {
    DOT_STORAGE,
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
    DotWorkflowService,
    dotStorage
} from '@dotcms/data-access';
import {
    DotCurrentUser,
    ComponentStatus,
    DotCMSContentlet,
    DotCMSWorkflowAction,
    DotContentletCanLock,
    DotContentletDepths
} from '@dotcms/dotcms-models';
import { GlobalStore } from '@dotcms/store';
import { DotWorkflowActionsComponent } from '@dotcms/ui';
import {
    createFakeContentlet,
    createFakeLanguage,
    DOT_SYSTEM_CONFIG_SERVICE_MOCK,
    MOCK_SINGLE_WORKFLOW_ACTIONS,
    mockWorkflowsActions
} from '@dotcms/utils-testing';

import { DotEditContentSidebarActivitiesComponent } from './components/dot-edit-content-sidebar-activities/dot-edit-content-sidebar-activities.component';
import { DotEditContentSidebarHistoryComponent } from './components/dot-edit-content-sidebar-history/dot-edit-content-sidebar-history.component';
import { DotEditContentSidebarInformationComponent } from './components/dot-edit-content-sidebar-information/dot-edit-content-sidebar-information.component';
import { DotEditContentSidebarLocalesSelectorComponent } from './components/dot-edit-content-sidebar-locales/dot-edit-content-sidebar-locales-selector/dot-edit-content-sidebar-locales-selector.component';
import { DotEditContentSidebarSectionComponent } from './components/dot-edit-content-sidebar-section/dot-edit-content-sidebar-section.component';
import { DotEditContentSidebarWorkflowComponent } from './components/dot-edit-content-sidebar-workflow/dot-edit-content-sidebar-workflow.component';
import { DotEditContentSidebarWorkflowSelectorComponent } from './components/dot-edit-content-sidebar-workflow-selector/dot-edit-content-sidebar-workflow-selector.component';
import { DotEditContentSidebarComponent } from './dot-edit-content-sidebar.component';

import { Activity, EditMode } from '../../models/dot-edit-content.model';
import { DotEditContentService } from '../../services/dot-edit-content.service';
import { EDIT_CONTENT_HOST } from '../../services/host/edit-content-host.model';
import { DotEditContentStore } from '../../store/edit-content.store';
import { HISTORY_SIDEBAR_TAB_INDEX } from '../../store/features/history/history.feature';
import { MOCK_WORKFLOW_STATUS } from '../../utils/edit-content.mock';
import { CONTENT_TYPE_MOCK, WORKFLOW_MOCKS } from '../../utils/mocks';
import { SchemesById } from '../../utils/workflows.utils';

describe('DotEditContentSidebarComponent', () => {
    let spectator: Spectator<DotEditContentSidebarComponent>;
    let dotEditContentService: SpyObject<DotEditContentService>;
    let dotWorkflowService: SpyObject<DotWorkflowService>;
    let dotContentletService: SpyObject<DotContentletService>;
    let store: SpyObject<InstanceType<typeof DotEditContentStore>>;

    /** The sidebar tab shown now. */
    const shownTab = () => spectator.component['$activeSidebarTab']();
    /** The sidebar tab saved in sessionStorage. */
    const savedTab = () => dotStorage.get(DOT_STORAGE.editContent.sidebarTab);

    const createComponent = createComponentFactory({
        component: DotEditContentSidebarComponent,
        declarations: [
            MockComponent(DotEditContentSidebarInformationComponent),
            MockComponent(DotEditContentSidebarWorkflowComponent)
        ],
        imports: [
            TabsModule,
            DotEditContentSidebarActivitiesComponent,
            DotEditContentSidebarHistoryComponent
        ], // I need the real components to be rendered in the p-template="content"
        providers: [
            DotEditContentStore,
            mockProvider(DotWorkflowsActionsService),
            mockProvider(DotWorkflowActionsFireService),
            mockProvider(DotEditContentService),
            mockProvider(DotContentTypeService),
            mockProvider(DotHttpErrorManagerService),
            mockProvider(DotMessageService),
            mockProvider(Router, {
                navigate: vi.fn().mockReturnValue(Promise.resolve(true)),
                url: '/test-url',
                events: of()
            }),
            mockProvider(DotWorkflowService),
            mockProvider(MessageService),
            mockProvider(ConfirmationService),
            mockProvider(DotContentletService),
            mockProvider(DotLanguagesService),
            mockProvider(DotVersionableService),
            mockProvider(DotSiteService),
            mockProvider(DotSystemConfigService, DOT_SYSTEM_CONFIG_SERVICE_MOCK),
            {
                provide: DialogService,
                useValue: {
                    open: vi.fn().mockReturnValue({
                        onClose: new Subject<void>(),
                        close: vi.fn()
                    })
                }
            },
            provideHttpClient(),
            provideHttpClientTesting(),
            {
                provide: DotCurrentUserService,
                useValue: {
                    getCurrentUser: () =>
                        of({
                            userId: '123',
                            userName: 'John Doe'
                        }),
                    isPortletInMenu: vi.fn().mockReturnValue(of(false)),
                    hasAccessToPortlet: vi.fn().mockReturnValue(of(false))
                }
            },
            {
                provide: ActivatedRoute,
                useValue: {
                    get snapshot() {
                        return { params: { id: undefined, contentType: undefined } };
                    }
                }
            },
            {
                provide: EDIT_CONTENT_HOST,
                useValue: {
                    setContentTitle: vi.fn(),
                    addBreadcrumb: vi.fn(),
                    goToSavedContent: vi.fn(),
                    leaveDeletedContent: vi.fn(),
                    goToRestoredVersion: vi.fn()
                }
            }
        ]
    });

    beforeEach(() => {
        spectator = createComponent({ detectChanges: false });

        store = spectator.inject(DotEditContentStore, true);
        // The editor reads the logged user from the app's GlobalStore.
        patchState(spectator.inject(GlobalStore) as unknown as WritableStateSource<object>, {
            loggedUser: { userId: '123' } as DotCurrentUser
        });
        dotEditContentService = spectator.inject(DotEditContentService);
        dotWorkflowService = spectator.inject(DotWorkflowService);
        dotContentletService = spectator.inject(DotContentletService);
        dotEditContentService.getReferencePages.mockReturnValue(of(1));
        dotEditContentService.getActivities.mockReturnValue(of([]));

        dotEditContentService.createActivity.mockReturnValue(
            of({
                commentDescription: '',
                createdDate: 0,
                email: '',
                postedBy: '',
                roleId: '',
                taskId: '',
                type: 'comment'
            } satisfies Activity)
        );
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
        dotEditContentService.deletePushPublishHistory.mockReturnValue(of({}));
        dotWorkflowService.getWorkflowStatus.mockReturnValue(of(MOCK_WORKFLOW_STATUS));
        dotContentletService.canLock.mockReturnValue(of({ canLock: true } as DotContentletCanLock));

        spectator.detectChanges();
    });

    describe('Read-only content (R4, #38724)', () => {
        beforeEach(fakeAsync(() => {
            const dotContentTypeService = spectator.inject(DotContentTypeService);
            const workflowActionsService = spectator.inject(DotWorkflowsActionsService);
            const dotWorkflowService = spectator.inject(DotWorkflowService);
            const dotEditContentService = spectator.inject(DotEditContentService);

            dotEditContentService.getContentById.mockReturnValue(
                of(createFakeContentlet({ inode: '123', identifier: '123-456' }))
            );
            dotContentTypeService.getContentTypeWithRender.mockReturnValue(of(CONTENT_TYPE_MOCK));
            // READ without EDIT: `_canlock` answers false and the EDITING action list is empty.
            workflowActionsService.getByInode.mockReturnValue(of([]));
            workflowActionsService.getWorkFlowActions.mockReturnValue(
                of(MOCK_SINGLE_WORKFLOW_ACTIONS)
            );
            dotWorkflowService.getWorkflowStatus.mockReturnValue(of(MOCK_WORKFLOW_STATUS));
            dotContentletService.canLock.mockReturnValue(
                of({ locked: false, canLock: false } as DotContentletCanLock)
            );

            store.initializeExistingContent({ inode: '123', depth: DotContentletDepths.TWO });
            tick();
            spectator.detectChanges();
        }));

        it('should hide the lock button and the workflow actions', () => {
            expect(store.isReadOnly()).toBe(true);
            expect(spectator.query(byTestId('sidebar-lock-section'))).toBeNull();
            expect(spectator.query(byTestId('sidebar-workflow-actions'))).toBeNull();
        });

        // Read-only content shows no workflow message at all (#38648, decision 6).
        it('should show no workflow selector or placeholder', () => {
            expect(store.workflowAreaStatus()).toBe('none');
            expect(spectator.query(byTestId('sidebar-workflow-selector'))).toBeNull();
            expect(spectator.query(byTestId('sidebar-workflow-loading'))).toBeNull();
        });
    });

    describe('Initial Render', () => {
        it('should create the component', () => {
            expect(spectator.component).toBeTruthy();
        });

        it('should render PrimeNG Tabs', () => {
            const tabs = spectator.query(Tabs);
            expect(tabs).toBeTruthy();
        });

        describe('Components', () => {
            it('should render DotEditContentSidebarInformationComponent', () => {
                const informationComponent = spectator.query(
                    DotEditContentSidebarInformationComponent
                );
                expect(informationComponent).toBeTruthy();
            });

            // The card only renders once a scheme is current (AC-012, developer review 2026-12-01).
            it('should render DotEditContentSidebarWorkflowComponent', () => {
                patchState(store as unknown as WritableStateSource<object>, {
                    schemeId: MOCK_WORKFLOW_STATUS.scheme.id
                });
                spectator.detectChanges();
                const workflowComponent = spectator.query(DotEditContentSidebarWorkflowComponent);
                expect(workflowComponent).toBeTruthy();
            });

            it('should render DotEditContentSidebarLocalesSelectorComponent when locale data is available', () => {
                const mockLocale = createFakeLanguage();
                patchState(store as unknown as WritableStateSource<object>, {
                    locales: [mockLocale],
                    systemDefaultLocale: mockLocale,
                    currentLocale: mockLocale
                });
                spectator.detectChanges();
                const localesComponent = spectator.query(
                    DotEditContentSidebarLocalesSelectorComponent
                );
                expect(localesComponent).toBeTruthy();
            });

            it('should render DotEditContentSidebarHistoryComponent when history tab is active', fakeAsync(() => {
                spectator.detectChanges();
                tick();

                const tabView = spectator.query(byTestId('sidebar-tabs'));
                expect(tabView).toBeTruthy();

                const tabs = tabView.querySelectorAll('[role="tab"]');
                expect(tabs.length).toBeGreaterThan(1);

                const historyTabLink = tabs[1]; // History is the second tab
                expect(historyTabLink).toBeTruthy();

                // Click the history tab to activate it
                spectator.click(historyTabLink);
                tick();
                spectator.detectChanges();

                // Now the history component should be rendered
                const historyElement = spectator.query('[data-testId="history"]');
                expect(historyElement).toBeTruthy();

                const historyComponent = spectator.query(DotEditContentSidebarHistoryComponent);
                expect(historyComponent).toBeTruthy();
            }));
        });
    });

    describe('Elements by data-testId', () => {
        it('should have sidebar-tabs element', () => {
            expect(spectator.query(byTestId('sidebar-tabs'))).toBeTruthy();
        });

        it('should render information section with data-testId when on info tab', () => {
            expect(shownTab()).toBe(0);
            const informationElement = spectator.query(byTestId('information'));
            expect(informationElement).toBeTruthy();
        });

        it('should render workflow section with data-testId when on info tab', () => {
            patchState(store as unknown as WritableStateSource<object>, {
                schemeId: MOCK_WORKFLOW_STATUS.scheme.id
            });
            spectator.detectChanges();
            const workflowElement = spectator.query(byTestId('workflow'));
            expect(workflowElement).toBeTruthy();
        });

        it('should render locales section with data-testId when on info tab and locale data is available', () => {
            const mockLocale = createFakeLanguage();
            patchState(store as unknown as WritableStateSource<object>, {
                locales: [mockLocale],
                systemDefaultLocale: mockLocale,
                currentLocale: mockLocale
            });
            spectator.detectChanges();
            const localesElement = spectator.query(byTestId('locales-selector'));
            expect(localesElement).toBeTruthy();
        });
    });

    describe('Tabs', () => {
        it('should render the first tab as the Actions tab with the bolt icon', () => {
            const messageService = spectator.inject(DotMessageService);
            const getSpy = vi.spyOn(messageService, 'get');

            const tabView = spectator.query(byTestId('sidebar-tabs'));
            const tabs = tabView.querySelectorAll('[role="tab"]');

            // Only the three remaining tabs (actions, history, comments)
            expect(tabs.length).toBe(3);

            // The first tab swapped the old info-circle icon for the new bolt icon
            expect(tabs[0].querySelector('i.pi.pi-bolt')).toBeTruthy();
            expect(tabs[0].querySelector('i.pi.pi-info-circle')).toBeFalsy();

            // The old "information" tooltip key is no longer requested
            expect(getSpy).not.toHaveBeenCalledWith('edit.content.sidebar.tab.information');
        });

        it('should NOT render a Settings tab', () => {
            const tabView = spectator.query(byTestId('sidebar-tabs'));
            const tabs = tabView.querySelectorAll('[role="tab"]');
            expect(tabs.length).toBe(3);
            expect(tabs[0].querySelector('i.pi.pi-cog')).toBeFalsy();
        });

        it('should NOT render the permissions or rules components', () => {
            expect(spectator.query(byTestId('permissions'))).toBeFalsy();
            expect(spectator.query(byTestId('rules'))).toBeFalsy();
        });
    });

    describe('Actions tab content', () => {
        beforeEach(fakeAsync(() => {
            const dotContentTypeService = spectator.inject(DotContentTypeService);
            const workflowActionsService = spectator.inject(DotWorkflowsActionsService);
            const dotWorkflowService = spectator.inject(DotWorkflowService);
            const dotEditContentService = spectator.inject(DotEditContentService);

            const mockContentlet = createFakeContentlet({
                inode: '123',
                contentType: 'testContentType',
                identifier: '123-456',
                title: 'Test Content'
            });

            dotEditContentService.getContentById.mockReturnValue(of(mockContentlet));
            dotContentTypeService.getContentTypeWithRender.mockReturnValue(of(CONTENT_TYPE_MOCK));
            // Flat actions for this inode keyed under the single scheme so that
            // schemeActions resolves to a non-empty list.
            workflowActionsService.getByInode.mockReturnValue(of(mockWorkflowsActions));
            workflowActionsService.getWorkFlowActions.mockReturnValue(
                of(MOCK_SINGLE_WORKFLOW_ACTIONS)
            );
            dotWorkflowService.getWorkflowStatus.mockReturnValue(of(MOCK_WORKFLOW_STATUS));
            dotContentletService.canLock.mockReturnValue(
                of({ locked: false, canLock: true } as DotContentletCanLock)
            );

            store.initializeExistingContent({
                inode: '123',
                depth: DotContentletDepths.TWO
            });
            tick();
            spectator.detectChanges();
        }));

        describe('lock button', () => {
            it('should render the lock button when the content can be locked', () => {
                expect(store.canLock()).toBe(true);
                expect(spectator.query(byTestId('sidebar-lock-button'))).toBeTruthy();
            });

            it('should call store.lockContent when clicking the button on unlocked content', () => {
                const lockSpy = vi
                    .spyOn(store, 'lockContent')
                    .mockImplementation(() => undefined as never);
                vi.spyOn(store, 'isContentLocked').mockReturnValue(false);
                spectator.detectChanges();

                spectator.click(byTestId('sidebar-lock-button'));

                expect(lockSpy).toHaveBeenCalled();
            });

            it('should call store.unlockContent when clicking the button on locked content', () => {
                const unlockSpy = vi
                    .spyOn(store, 'unlockContent')
                    .mockImplementation(() => undefined as never);
                vi.spyOn(store, 'isContentLocked').mockReturnValue(true);
                spectator.detectChanges();

                spectator.click(byTestId('sidebar-lock-button'));

                expect(unlockSpy).toHaveBeenCalled();
            });

            it('should put the store in a loading state when the lock button is clicked', () => {
                // Use a request that never resolves so the store stays in the loading
                // state after the click; let the real lockContent method run (no spy).
                vi.spyOn(store, 'isContentLocked').mockReturnValue(false);
                dotContentletService.lockContent.mockReturnValue(NEVER);
                spectator.detectChanges();

                expect(store.isLocking()).toBe(false);

                spectator.click(byTestId('sidebar-lock-button'));

                expect(store.isLocking()).toBe(true);
            });

            it('should confirm before releasing a lock held by another user', () => {
                const confirmationService = spectator.inject(ConfirmationService, true);
                const confirmSpy = vi.spyOn(confirmationService, 'confirm');
                const unlockSpy = vi
                    .spyOn(store, 'unlockContent')
                    .mockImplementation(() => undefined as never);
                vi.spyOn(store, 'isLockedByAnotherUser').mockReturnValue(true);
                vi.spyOn(store, 'lockedByName').mockReturnValue('Anna García');
                spectator.detectChanges();

                spectator.click(byTestId('sidebar-lock-button'));

                // A confirmation is requested and the lock is NOT released yet.
                expect(confirmSpy).toHaveBeenCalled();
                expect(unlockSpy).not.toHaveBeenCalled();

                // Accepting the confirmation releases (steals) the lock.
                confirmSpy.mock.calls[0][0].accept?.();
                expect(unlockSpy).toHaveBeenCalled();
            });
        });

        // The lock notice lives above the lock button, in the Actions tab, instead of a banner
        // in the editor's top bar (#38655). Driven through the real store: the lock section
        // renders inside the tab panel's OnPush view, which only signals refresh.
        describe('lock notice', () => {
            const ANN = { userId: 'ann', firstName: 'Ann', lastName: 'Lee' };

            /**
             * Puts the loaded content in a lock state. `canLock` is what `_canlock` answers when
             * the store re-checks it for the swapped contentlet (`null`: no answer yet).
             */
            const lockState = ({
                lockedBy,
                canLock,
                editMode = 'edit'
            }: {
                lockedBy?: { userId: string; firstName: string; lastName: string };
                canLock: boolean | null;
                editMode?: EditMode;
            }) => {
                dotContentletService.canLock.mockReturnValue(
                    canLock === null
                        ? NEVER
                        : of({ canLock, locked: !!lockedBy } as DotContentletCanLock)
                );
                patchState(store as unknown as WritableStateSource<object>, {
                    contentlet: {
                        ...store.contentlet(),
                        locked: !!lockedBy,
                        lockedBy
                    },
                    editMode,
                    // The re-check runs only when the inode changes; set its answer directly.
                    canLock
                });
                spectator.detectChanges();
                spectator.detectChanges();
            };

            const lockButton = () =>
                spectator.query<HTMLButtonElement>(byTestId('sidebar-lock-button'));

            /** The tooltip on the wrapper that explains a disabled button. */
            const lockButtonTooltip = () =>
                spectator.query('[data-testId="sidebar-lock-button-wrapper"]', { read: Tooltip });

            beforeEach(() => {
                spectator
                    .inject(DotMessageService)
                    .get.mockImplementation((key: string, ...args: string[]) =>
                        key === 'edit.content.locked.by.user'
                            ? `Content locked by <b>${args[0]}.</b>`
                            : key
                    );
            });

            it('shows the notice above an enabled Release Lock button when the user can release it', () => {
                const confirmSpy = vi
                    .spyOn(spectator.inject(ConfirmationService, true), 'confirm')
                    .mockImplementation(() => undefined as never);
                lockState({ lockedBy: ANN, canLock: true });

                const notice = spectator.query(byTestId('sidebar-lock-notice'));
                expect(notice).toExist();
                // The icon is a Material Symbol (its name is the icon's text), so read the
                // notice's text from its content, not the whole notice.
                expect(
                    spectator.query(
                        '[data-testid="sidebar-lock-notice"] [data-testid="sidebar-notice-content"]'
                    )
                ).toHaveText('Content locked by Ann Lee.', true);
                expect(
                    spectator
                        .query(
                            '[data-testid="sidebar-lock-notice"] [data-testid="sidebar-notice-icon"]'
                        )
                        ?.textContent?.trim()
                ).toBe('lock');
                expect(
                    notice!.compareDocumentPosition(lockButton()!) &
                        Node.DOCUMENT_POSITION_FOLLOWING
                ).toBeTruthy();
                expect(lockButton()?.disabled).toBe(false);
                expect(lockButtonTooltip()?.disabled).toBe(true);
                // The label keys are not asserted: in this test bed the `dm` pipe does not reach
                // the mocked DotMessageService. The Release-Lock path is the confirmation below.
                spectator.click(lockButton()!);
                expect(confirmSpy).toHaveBeenCalledTimes(1);
            });

            it('shows the notice above a disabled Release Lock button with a tooltip when the user cannot release it', () => {
                const unlockSpy = vi
                    .spyOn(store, 'unlockContent')
                    .mockImplementation(() => undefined as never);
                const confirmSpy = vi.spyOn(spectator.inject(ConfirmationService, true), 'confirm');
                lockState({ lockedBy: ANN, canLock: false });

                expect(spectator.query(byTestId('sidebar-lock-notice'))).toExist();
                expect(lockButton()?.disabled).toBe(true);
                expect(lockButtonTooltip()?.disabled).toBe(false);
                expect(spectator.query(byTestId('sidebar-lock-button-wrapper'))).toHaveAttribute(
                    'tabindex',
                    '0'
                );

                // A disabled button sends no click; the handler refuses as well.
                spectator.component.onLockAction();
                expect(confirmSpy).not.toHaveBeenCalled();
                expect(unlockSpy).not.toHaveBeenCalled();
            });

            it('says "Content locked" when the locker has no display name', () => {
                lockState({
                    lockedBy: { userId: 'ann', firstName: '', lastName: '' },
                    canLock: true
                });

                expect(
                    spectator.query(
                        '[data-testid="sidebar-lock-notice"] [data-testid="sidebar-notice-content"]'
                    )
                ).toHaveText('message.content.locked', true);
            });

            it('escapes the locker name before rendering it as HTML', () => {
                lockState({
                    lockedBy: { userId: 'ann', firstName: '<i>Ann</i>', lastName: 'Lee' },
                    canLock: true
                });

                const content = spectator.query(
                    '[data-testid="sidebar-lock-notice"] [data-testid="sidebar-notice-content"]'
                );
                expect(content?.querySelector('i')).toBeNull();
                expect(content).toHaveText('Content locked by <i>Ann</i> Lee.', true);
            });

            it('renders no lock section until the release permission is known', () => {
                lockState({ lockedBy: ANN, canLock: null });

                expect(store.canLock()).toBe(null);
                expect(spectator.query(byTestId('sidebar-lock-section'))).toBeNull();
            });

            it('shows no notice and an Unlock button when the user holds the lock', () => {
                // The logged user is '123' (set on GlobalStore in beforeEach).
                lockState({
                    lockedBy: { userId: '123', firstName: 'John', lastName: 'Doe' },
                    canLock: true
                });

                expect(spectator.query(byTestId('sidebar-lock-notice'))).toBeNull();
                expect(lockButton()?.disabled).toBe(false);
                expect(lockButtonTooltip()?.disabled).toBe(true);
            });

            it('shows no notice and a Make Editable button when nobody holds the lock', () => {
                lockState({ canLock: true });

                expect(spectator.query(byTestId('sidebar-lock-notice'))).toBeNull();
                expect(lockButton()).toExist();
                expect(lockButton()?.disabled).toBe(false);
            });

            it('shows no notice while translating content locked by another user', () => {
                lockState({ lockedBy: ANN, canLock: true, editMode: 'translate' });

                expect(spectator.query(byTestId('sidebar-lock-notice'))).toBeNull();
            });

            it('renders no lock section for new content or a historical version', () => {
                lockState({ lockedBy: ANN, canLock: true, editMode: 'create' });
                expect(spectator.query(byTestId('sidebar-lock-section'))).toBeNull();

                lockState({ lockedBy: ANN, canLock: true });
                patchState(store as unknown as WritableStateSource<object>, {
                    isViewingHistoricalVersion: true
                });
                spectator.detectChanges();
                expect(spectator.query(byTestId('sidebar-lock-section'))).toBeNull();
            });
        });

        describe('workflow actions', () => {
            it('should render the dot-workflow-actions component when there are actions', () => {
                expect(store.schemeActions().length).toBeGreaterThan(0);
                expect(spectator.query(byTestId('sidebar-workflow-actions'))).toExist();
            });

            it('should emit workflowActionFired when the actions component fires an action', () => {
                const emitSpy = vi.spyOn(spectator.component.workflowActionFired, 'emit');
                const actionsComponent = spectator.query(DotWorkflowActionsComponent);
                const action = { id: 'action-1' } as DotCMSWorkflowAction;

                actionsComponent.actionFired.emit(action);

                expect(emitSpy).toHaveBeenCalledWith(action);
            });
        });

        // The workflow area under the lock section follows the store's workflowAreaStatus
        // (#38648): the action buttons, a placeholder, nothing, or the selector.
        describe('workflow selection', () => {
            const writable = () => store as unknown as WritableStateSource<object>;
            const selector = () => spectator.query(DotEditContentSidebarWorkflowSelectorComponent);
            const UNASSIGNED_TYPE = { ...CONTENT_TYPE_MOCK, workflows: [] };
            const { scheme, step } = WORKFLOW_MOCKS.EXISTING;
            const SYSTEM = { ...scheme, id: 'system-id', name: 'System Workflow' };
            const BLOGS = { ...scheme, id: 'blogs-id', name: 'Blogs' };
            /** Two usable schemes, as parsed from the actions (only id and name matter here). */
            const TWO_SCHEMES: SchemesById = {
                [SYSTEM.id]: { scheme: SYSTEM, actions: [], firstStep: step },
                [BLOGS.id]: { scheme: BLOGS, actions: [], firstStep: step }
            };

            beforeEach(() => {
                dotWorkflowService.getSchemaContentType.mockReturnValue(
                    of({ contentTypeSchemes: [], schemes: [] })
                );
                // The selector composes the no-actions message from its text.
                spectator.inject(DotMessageService).get.mockImplementation((key: string) => key);
            });

            // Developer review 2026-12-01 (AC-010): switching, as the old pencil allowed.
            describe('switching scheme', () => {
                const SYSTEM_ACTION = {
                    ...mockWorkflowsActions[0],
                    schemeId: SYSTEM.id,
                    hasResetActionlet: false
                };
                const onOneOfTwo = () => {
                    patchState(writable(), {
                        contentType: { ...CONTENT_TYPE_MOCK, workflows: [SYSTEM, BLOGS] },
                        editMode: 'edit',
                        hasWorkflowStep: false,
                        schemesById: TWO_SCHEMES,
                        schemeId: SYSTEM.id,
                        actionsByScheme: { [SYSTEM.id]: [SYSTEM_ACTION] }
                    });
                    spectator.detectChanges();
                };

                it('should keep the select, with the current scheme, above the actions', () => {
                    onOneOfTwo();

                    expect(store.canSwitchScheme()).toBe(true);
                    expect(spectator.query(byTestId('sidebar-workflow-actions'))).toExist();
                    expect(selector()?.$status()).toBe('select');
                    expect(selector()?.$schemeId()).toBe(SYSTEM.id);
                    expect(selector()?.$schemeOptions()).toEqual([
                        { value: BLOGS.id, label: BLOGS.name },
                        { value: SYSTEM.id, label: SYSTEM.name }
                    ]);
                });

                it('should switch the scheme the select emits', () => {
                    onOneOfTwo();
                    const selectSpy = vi
                        .spyOn(store, 'selectScheme')
                        .mockImplementation(() => undefined as never);

                    selector()?.schemeSelected.emit(BLOGS.id);

                    expect(selectSpy).toHaveBeenCalledWith(BLOGS.id);
                });

                // dotreviewer, round 2: a switch mid-save kept the new scheme after the
                // response, while the content had moved into the fired action's scheme.
                it.each([
                    ['saving', { contentStatus: ComponentStatus.SAVING }],
                    ['locking', { lockStatus: ComponentStatus.LOADING }],
                    ['loading the actions', { actionsStatus: ComponentStatus.LOADING }]
                ])('should disable the select while %s, like the action buttons', (_, patch) => {
                    onOneOfTwo();
                    expect(selector()?.$disabled()).toBe(false);

                    patchState(writable(), patch);
                    spectator.detectChanges();

                    expect(selector()?.$disabled()).toBe(true);
                });

                it('should not show the select on content already in a workflow step', () => {
                    onOneOfTwo();
                    patchState(writable(), { editMode: 'edit', hasWorkflowStep: true });
                    spectator.detectChanges();

                    expect(store.canSwitchScheme()).toBe(false);
                    expect(spectator.query(byTestId('sidebar-workflow-actions'))).toExist();
                    expect(selector()).toBeNull();
                });
            });

            // Developer review 2026-12-01 (AC-012): no "Workflow -" while no scheme is current.
            describe('the Workflow section', () => {
                it('should be hidden while no scheme is current', () => {
                    patchState(writable(), {
                        contentType: UNASSIGNED_TYPE,
                        schemeId: null,
                        actionsByScheme: {}
                    });
                    spectator.detectChanges();

                    expect(spectator.query(byTestId('workflow'))).toBeNull();
                });

                it('should show once a scheme is current', () => {
                    expect(store.schemeId()).not.toBeNull();
                    expect(spectator.query(byTestId('workflow'))).toExist();
                });
            });

            it('should show the action buttons and no selector in the ok state', () => {
                expect(store.workflowAreaStatus()).toBe('ok');
                expect(spectator.query(byTestId('sidebar-workflow-actions'))).toExist();
                expect(selector()).toBeNull();
            });

            it('should show the selector with the no-scheme message when the type has none', () => {
                patchState(writable(), {
                    contentType: UNASSIGNED_TYPE,
                    schemeId: null,
                    actionsByScheme: {}
                });
                spectator.detectChanges();

                expect(store.workflowAreaStatus()).toBe('no-scheme');
                expect(spectator.query(byTestId('sidebar-workflow-selector'))).toExist();
                expect(selector()?.$status()).toBe('no-scheme');
                expect(spectator.query(byTestId('sidebar-workflow-actions'))).toBeNull();
            });

            it('should show a placeholder while the lock permission is unknown', () => {
                patchState(writable(), { canLock: null, actionsByScheme: {} });
                spectator.detectChanges();

                expect(store.workflowAreaStatus()).toBe('loading');
                expect(spectator.query(byTestId('sidebar-workflow-loading'))).toExist();
                expect(selector()).toBeNull();
                expect(spectator.query(byTestId('sidebar-workflow-actions'))).toBeNull();
            });

            it('should pass the schemes to pick from in the select state', () => {
                patchState(writable(), {
                    contentType: CONTENT_TYPE_MOCK,
                    schemesById: TWO_SCHEMES,
                    schemeId: null,
                    actionsByScheme: {}
                });
                spectator.detectChanges();

                expect(selector()?.$status()).toBe('select');
                expect(selector()?.$schemeOptions()).toEqual([
                    { value: BLOGS.id, label: BLOGS.name },
                    { value: SYSTEM.id, label: SYSTEM.name }
                ]);
            });

            it('should select the scheme the selector emits for this content', () => {
                const selectSpy = vi
                    .spyOn(store, 'selectScheme')
                    .mockImplementation(() => undefined as never);
                patchState(writable(), {
                    contentType: CONTENT_TYPE_MOCK,
                    schemesById: TWO_SCHEMES,
                    schemeId: null,
                    actionsByScheme: {}
                });
                spectator.detectChanges();

                selector()?.schemeSelected.emit(BLOGS.id);

                expect(selectSpy).toHaveBeenCalledTimes(1);
                expect(selectSpy).toHaveBeenCalledWith(BLOGS.id);
            });

            it('should show the selector in the no-actions state', () => {
                patchState(writable(), {
                    contentType: CONTENT_TYPE_MOCK,
                    actionsByScheme: {}
                });
                spectator.detectChanges();

                expect(selector()?.$status()).toBe('no-actions');
            });
        });

        describe('sections', () => {
            it('should carry the expected persistence keys on the three sections, in display order', () => {
                const sections = spectator.queryAll(DotEditContentSidebarSectionComponent);
                // The History tab also renders sidebar-sections (history.*); scope to the Actions ones.
                const keys = sections
                    .map((section) => section.key())
                    .filter((key) => key.startsWith('actions.'));

                // queryAll returns DOM order, so this also pins the section order in the tab.
                expect(keys).toEqual(['actions.details', 'actions.locales', 'actions.workflow']);
            });
        });
    });

    describe('Tabs Behavior', () => {
        beforeEach(fakeAsync(() => {
            const dotContentTypeService = spectator.inject(DotContentTypeService);
            const workflowActionsService = spectator.inject(DotWorkflowsActionsService);
            const dotWorkflowService = spectator.inject(DotWorkflowService);
            const dotEditContentService = spectator.inject(DotEditContentService);

            const mockContentlet = createFakeContentlet({
                inode: '123',
                contentType: 'testContentType',
                identifier: '123-456',
                title: 'Test Content'
            });

            dotEditContentService.getContentById.mockReturnValue(of(mockContentlet));
            dotContentTypeService.getContentTypeWithRender.mockReturnValue(of(CONTENT_TYPE_MOCK));
            workflowActionsService.getByInode.mockReturnValue(of([]));
            workflowActionsService.getWorkFlowActions.mockReturnValue(
                of(MOCK_SINGLE_WORKFLOW_ACTIONS)
            );
            dotWorkflowService.getWorkflowStatus.mockReturnValue(of(MOCK_WORKFLOW_STATUS));
            dotContentletService.canLock.mockReturnValue(
                of({ locked: false, canLock: true } as DotContentletCanLock)
            );

            store.initializeExistingContent({
                inode: '123',
                depth: DotContentletDepths.TWO
            });
            tick();
            spectator.detectChanges();
        }));

        describe('Initial State', () => {
            it('should initialize with correct UI state', fakeAsync(() => {
                expect(store.isSidebarOpen()).toBe(true);
                expect(shownTab()).toBe(0);
            }));
        });

        describe('Tab Navigation', () => {
            it('should update active tab when changed programmatically', fakeAsync(() => {
                spectator.component.onActiveIndexChange(1);
                tick();
                expect(shownTab()).toBe(1);
            }));

            it('should update store and render content when clicking activities tab', fakeAsync(() => {
                spectator.detectChanges();
                tick();

                // Find and click the activities tab
                const tabView = spectator.query(byTestId('sidebar-tabs'));
                expect(tabView).toBeTruthy();

                const tabs = tabView.querySelectorAll('[role="tab"]');
                expect(tabs.length).toBeGreaterThan(2);

                const activitiesTabLink = tabs[2]; // Activities is now the third tab (0: info, 1: history, 2: activities)
                expect(activitiesTabLink).toBeTruthy();
                spectator.click(activitiesTabLink);
                tick();

                expect(savedTab()).toBe(2);
                expect(shownTab()).toBe(2);

                // Verify content rendering
                const activitiesComponent = spectator.query(
                    DotEditContentSidebarActivitiesComponent
                );
                expect(activitiesComponent).toBeTruthy();
            }));

            it('should update store and render content when clicking history tab', fakeAsync(() => {
                spectator.detectChanges();
                tick();

                // Find and click the history tab
                const tabView = spectator.query(byTestId('sidebar-tabs'));
                expect(tabView).toBeTruthy();

                const tabs = tabView.querySelectorAll('[role="tab"]');
                expect(tabs.length).toBeGreaterThan(1);

                const historyTabLink = tabs[1]; // History is the second tab
                expect(historyTabLink).toBeTruthy();
                spectator.click(historyTabLink);
                tick();

                expect(savedTab()).toBe(1);
                expect(shownTab()).toBe(1);

                // Verify content rendering
                const historyComponent = spectator.query(DotEditContentSidebarHistoryComponent);
                expect(historyComponent).toBeTruthy();
            }));
        });

        describe('Version History Integration', () => {
            it('should call onVersionsPageChange when history component emits pageChange', fakeAsync(() => {
                // Switch to history tab first
                spectator.component.onActiveIndexChange(1);
                tick();
                spectator.detectChanges();

                const storeSpy = vi.spyOn(store, 'loadVersions');
                const component = spectator.component;

                // Mock the identifier signal to return a test value
                Object.defineProperty(component, '$identifier', {
                    value: vi.fn().mockReturnValue('test-identifier'),
                    writable: true
                });

                // Call the method directly
                component.onVersionsPageChange(2);

                expect(storeSpy).toHaveBeenCalledWith({ identifier: 'test-identifier', page: 2 });
            }));
        });

        describe('Push Publish History Integration', () => {
            it('should call onPushPublishPageChange when history component emits pushPublishPageChange', fakeAsync(() => {
                // Switch to history tab first
                spectator.component.onActiveIndexChange(1);
                tick();
                spectator.detectChanges();

                const storeSpy = vi.spyOn(store, 'loadPushPublishHistory');
                const component = spectator.component;

                // Mock the identifier signal to return a test value
                Object.defineProperty(component, '$identifier', {
                    value: vi.fn().mockReturnValue('test-identifier'),
                    writable: true
                });

                // Call the method directly
                component.onPushPublishPageChange(3);

                expect(storeSpy).toHaveBeenCalledWith({ identifier: 'test-identifier', page: 3 });
            }));

            it('should call onDeletePushPublishHistory when history component emits deletePushPublishHistory', fakeAsync(() => {
                // Switch to history tab first
                spectator.component.onActiveIndexChange(1);
                tick();
                spectator.detectChanges();

                const storeSpy = vi.spyOn(store, 'deletePushPublishHistory');
                const component = spectator.component;

                // Mock the identifier signal to return a test value
                Object.defineProperty(component, '$identifier', {
                    value: vi.fn().mockReturnValue('test-identifier'),
                    writable: true
                });

                // Call the method directly
                component.onDeletePushPublishHistory();

                expect(storeSpy).toHaveBeenCalledWith('test-identifier');
            }));
        });

        describe('Sidebar Visibility', () => {
            it('should toggle sidebar visibility', fakeAsync(() => {
                const initialState = store.isSidebarOpen();
                store.toggleSidebar();
                tick();
                expect(store.isSidebarOpen()).toBe(!initialState);
            }));
        });

        describe('onActiveIndexChange', () => {
            it('should show and save the first tab when it is selected', fakeAsync(() => {
                spectator.component.onActiveIndexChange(1);
                tick();
                spectator.component.onActiveIndexChange(0);
                expect(shownTab()).toBe(0);
                expect(savedTab()).toBe(0);
            }));

            it('should show and save the history tab when it is selected', fakeAsync(() => {
                spectator.component.onActiveIndexChange(1);
                expect(shownTab()).toBe(1);
                expect(savedTab()).toBe(1);
            }));

            it('should save the exact index from the event, given as text', fakeAsync(() => {
                spectator.component.onActiveIndexChange('2');
                expect(savedTab()).toBe(2);
            }));

            it('should ignore a value that is not an index', fakeAsync(() => {
                spectator.component.onActiveIndexChange(1);
                spectator.component.onActiveIndexChange('not-a-tab');
                expect(savedTab()).toBe(1);
            }));

            // A compare session belongs to the History tab: leaving the tab ends it.
            it('should exit compare view when leaving the History tab', fakeAsync(() => {
                spectator.component.onActiveIndexChange(HISTORY_SIDEBAR_TAB_INDEX);
                patchState(store as unknown as WritableStateSource<object>, {
                    compareContentlet: { inode: 'compare-inode' } as DotCMSContentlet,
                    historicalVersionInode: 'compare-inode',
                    view: 'compare'
                });

                spectator.component.onActiveIndexChange(0);

                expect(store.view()).toBe('form');
                expect(store.compareContentlet()).toBeNull();
                expect(store.historicalVersionInode()).toBeNull();
            }));

            it('should keep compare view while the History tab is picked again', fakeAsync(() => {
                const compareContentlet = { inode: 'compare-inode' } as DotCMSContentlet;
                patchState(store as unknown as WritableStateSource<object>, {
                    compareContentlet,
                    view: 'compare'
                });

                spectator.component.onActiveIndexChange(HISTORY_SIDEBAR_TAB_INDEX);

                expect(store.view()).toBe('compare');
                expect(store.compareContentlet()).toEqual(compareContentlet);
            }));
        });

        describe('saved tabs', () => {
            it('should open on the saved sidebar tab', fakeAsync(() => {
                dotStorage.set(DOT_STORAGE.editContent.sidebarTab, 2);
                tick();
                expect(shownTab()).toBe(2);
            }));

            it('should show the first sidebar tab for new content, keeping the saved one', fakeAsync(() => {
                spectator.component.onActiveIndexChange(2);
                patchState(store as unknown as WritableStateSource<object>, {
                    editMode: 'create'
                });

                expect(shownTab()).toBe(0);
                expect(savedTab()).toBe(2);
            }));

            it('should save the locale selector tab and pass it back to the selector', fakeAsync(() => {
                const locale = createFakeLanguage();
                patchState(store as unknown as WritableStateSource<object>, {
                    locales: [locale],
                    systemDefaultLocale: locale,
                    currentLocale: locale
                });
                spectator.detectChanges();

                spectator.triggerEventHandler(
                    DotEditContentSidebarLocalesSelectorComponent,
                    'tabChange',
                    'pending'
                );
                spectator.detectChanges();

                expect(dotStorage.get(DOT_STORAGE.editContent.localeSelectorTab)).toBe('pending');
                expect(
                    spectator.query(DotEditContentSidebarLocalesSelectorComponent).$activeTab()
                ).toBe('pending');
            }));
        });

        describe('Event Handlers - Success', () => {
            it('should call store.addComment when onCommentSubmitted is called with a comment', fakeAsync(() => {
                const storeSpy = vi.spyOn(store, 'addComment');
                const component = spectator.component;
                Object.defineProperty(component, '$identifier', {
                    value: vi.fn().mockReturnValue('test-identifier'),
                    writable: true
                });
                component.onCommentSubmitted('My comment');
                expect(storeSpy).toHaveBeenCalledWith({
                    comment: 'My comment',
                    identifier: 'test-identifier'
                });
            }));

            it('should call store.fireWorkflowAction when fireResetWorkflowAction (reset path) is invoked', fakeAsync(() => {
                const storeSpy = vi
                    .spyOn(store, 'fireWorkflowAction')
                    .mockImplementation(() => undefined as never);

                spectator.component.fireResetWorkflowAction('reset-action-id');

                expect(storeSpy).toHaveBeenCalledWith(
                    expect.objectContaining({ actionId: 'reset-action-id' })
                );
            }));
        });

        describe('Event Handlers - Failure and Edge Cases', () => {
            it('should NOT call loadVersions when onVersionsPageChange is called and identifier is undefined', fakeAsync(() => {
                const storeSpy = vi.spyOn(store, 'loadVersions');
                const component = spectator.component;
                Object.defineProperty(component, '$identifier', {
                    value: vi.fn().mockReturnValue(undefined),
                    writable: true
                });
                component.onVersionsPageChange(1);
                expect(storeSpy).not.toHaveBeenCalled();
            }));

            it('should NOT call loadVersions when onVersionsPageChange is called and identifier is empty string', fakeAsync(() => {
                const storeSpy = vi.spyOn(store, 'loadVersions');
                const component = spectator.component;
                Object.defineProperty(component, '$identifier', {
                    value: vi.fn().mockReturnValue(''),
                    writable: true
                });
                component.onVersionsPageChange(1);
                expect(storeSpy).not.toHaveBeenCalled();
            }));

            it('should NOT call loadPushPublishHistory when onPushPublishPageChange is called and identifier is undefined', fakeAsync(() => {
                const storeSpy = vi.spyOn(store, 'loadPushPublishHistory');
                const component = spectator.component;
                Object.defineProperty(component, '$identifier', {
                    value: vi.fn().mockReturnValue(undefined),
                    writable: true
                });
                component.onPushPublishPageChange(2);
                expect(storeSpy).not.toHaveBeenCalled();
            }));

            it('should NOT call deletePushPublishHistory when onDeletePushPublishHistory is called and identifier is undefined', fakeAsync(() => {
                const storeSpy = vi.spyOn(store, 'deletePushPublishHistory');
                const component = spectator.component;
                Object.defineProperty(component, '$identifier', {
                    value: vi.fn().mockReturnValue(undefined),
                    writable: true
                });
                component.onDeletePushPublishHistory();
                expect(storeSpy).not.toHaveBeenCalled();
            }));

            it('should NOT call deletePushPublishHistory when onDeletePushPublishHistory is called and identifier is null', fakeAsync(() => {
                const storeSpy = vi.spyOn(store, 'deletePushPublishHistory');
                const component = spectator.component;
                Object.defineProperty(component, '$identifier', {
                    value: vi.fn().mockReturnValue(null),
                    writable: true
                });
                component.onDeletePushPublishHistory();
                expect(storeSpy).not.toHaveBeenCalled();
            }));

            it('should still call addComment when onCommentSubmitted is called even if identifier is undefined', fakeAsync(() => {
                const storeSpy = vi.spyOn(store, 'addComment');
                const component = spectator.component;
                Object.defineProperty(component, '$identifier', {
                    value: vi.fn().mockReturnValue(undefined),
                    writable: true
                });
                component.onCommentSubmitted('Comment with no identifier');
                expect(storeSpy).toHaveBeenCalledWith({
                    comment: 'Comment with no identifier',
                    identifier: undefined
                });
            }));
        });

        describe('Edge Cases - Tab Content Visibility', () => {
            it('should show information section when on info tab (tab 0)', fakeAsync(() => {
                expect(shownTab()).toBe(0);
                spectator.detectChanges();
                tick();
                const informationElement = spectator.query(byTestId('information'));
                expect(informationElement).toBeTruthy();
            }));

            it('should render history section with data-testId when history tab is active', fakeAsync(() => {
                spectator.component.onActiveIndexChange(1);
                tick();
                spectator.detectChanges();
                const historyElement = spectator.query(byTestId('history'));
                expect(historyElement).toBeTruthy();
            }));

            it('should render activities section with data-testId when activities tab is active', fakeAsync(() => {
                spectator.component.onActiveIndexChange(2);
                tick();
                spectator.detectChanges();
                const activitiesElement = spectator.query(byTestId('activities'));
                expect(activitiesElement).toBeTruthy();
            }));
        });

        describe('Historical Version Banner', () => {
            const mockHistoricalContentlet = createFakeContentlet({
                inode: 'historical-inode',
                contentType: 'testContentType',
                identifier: '123-456',
                title: 'Historical Version'
            });

            it('should not show the banner when not viewing a historical version', fakeAsync(() => {
                spectator.detectChanges();
                expect(spectator.query(byTestId('historical-version-banner'))).toBeFalsy();
            }));

            it('should show the banner when viewing a historical version', fakeAsync(() => {
                dotContentletService.getContentletByInode.mockReturnValue(
                    of(mockHistoricalContentlet)
                );
                store.loadVersionContent('historical-inode');
                tick();
                spectator.detectChanges();

                expect(spectator.query(byTestId('historical-version-banner'))).toBeTruthy();
            }));

            it('should call exitHistoricalView when the Close button is clicked', fakeAsync(() => {
                dotContentletService.getContentletByInode.mockReturnValue(
                    of(mockHistoricalContentlet)
                );
                const exitSpy = vi.spyOn(store, 'exitHistoricalView');

                store.loadVersionContent('historical-inode');
                tick();
                spectator.detectChanges();

                spectator.click(byTestId('close-historical-version-button'));
                expect(exitSpy).toHaveBeenCalled();
            }));

            it('should call restoreCurrentHistoricalVersion when the Restore button is clicked', fakeAsync(() => {
                dotContentletService.getContentletByInode.mockReturnValue(
                    of(mockHistoricalContentlet)
                );
                const restoreSpy = vi.spyOn(store, 'restoreCurrentHistoricalVersion');

                store.loadVersionContent('historical-inode');
                tick();
                spectator.detectChanges();

                spectator.click(byTestId('restore-historical-version-button'));
                expect(restoreSpy).toHaveBeenCalled();
            }));

            it('should draw the Close and Restore buttons with the default corners, not as pills', fakeAsync(() => {
                dotContentletService.getContentletByInode.mockReturnValue(
                    of(mockHistoricalContentlet)
                );
                store.loadVersionContent('historical-inode');
                tick();
                spectator.detectChanges();

                ['close-historical-version-button', 'restore-historical-version-button'].forEach(
                    (testId) => {
                        const button: Button = spectator.debugElement.query(
                            By.css(`[data-testid="${testId}"]`)
                        ).componentInstance;
                        expect(button).toBeInstanceOf(Button);
                        expect(button.rounded).toBeFalsy();
                    }
                );
            }));

            it('should hide the banner after exitHistoricalView is called', fakeAsync(() => {
                dotContentletService.getContentletByInode.mockReturnValue(
                    of(mockHistoricalContentlet)
                );
                store.loadVersionContent('historical-inode');
                tick();
                spectator.detectChanges();

                expect(spectator.query(byTestId('historical-version-banner'))).toBeTruthy();

                store.exitHistoricalView();
                tick();
                spectator.detectChanges();

                expect(spectator.query(byTestId('historical-version-banner'))).toBeFalsy();
            }));
        });

        describe('Compare Version Banner', () => {
            const mockCompareContentlet = createFakeContentlet({
                inode: 'compare-inode',
                contentType: 'testContentType',
                identifier: '123-456',
                title: 'Compare Version'
            });

            it('should not show the banner when not comparing a version', fakeAsync(() => {
                spectator.detectChanges();
                expect(spectator.query(byTestId('compare-version-banner'))).toBeFalsy();
            }));

            it('should show the banner when comparing a version', fakeAsync(() => {
                patchState(store as unknown as WritableStateSource<object>, {
                    compareContentlet: mockCompareContentlet
                });
                tick();
                spectator.detectChanges();

                expect(spectator.query(byTestId('compare-version-banner'))).toBeTruthy();
            }));

            it('should call exitCompareView when the Close button is clicked', fakeAsync(() => {
                patchState(store as unknown as WritableStateSource<object>, {
                    compareContentlet: mockCompareContentlet
                });
                tick();
                spectator.detectChanges();

                const exitSpy = vi.spyOn(store, 'exitCompareView');
                spectator.click(byTestId('close-compare-button'));
                expect(exitSpy).toHaveBeenCalled();
            }));

            it('should call restoreCurrentHistoricalVersion when the Restore button is clicked', fakeAsync(() => {
                patchState(store as unknown as WritableStateSource<object>, {
                    compareContentlet: mockCompareContentlet
                });
                tick();
                spectator.detectChanges();

                const restoreSpy = vi.spyOn(store, 'restoreCurrentHistoricalVersion');
                spectator.click(byTestId('restore-compare-version-button'));
                expect(restoreSpy).toHaveBeenCalled();
            }));

            it('should draw the Close and Restore buttons with the default corners, not as pills', fakeAsync(() => {
                patchState(store as unknown as WritableStateSource<object>, {
                    compareContentlet: mockCompareContentlet
                });
                tick();
                spectator.detectChanges();

                ['close-compare-button', 'restore-compare-version-button'].forEach((testId) => {
                    const button: Button = spectator.debugElement.query(
                        By.css(`[data-testid="${testId}"]`)
                    ).componentInstance;
                    expect(button).toBeInstanceOf(Button);
                    expect(button.rounded).toBeFalsy();
                });
            }));

            it('should hide the banner after exitCompareView is called', fakeAsync(() => {
                patchState(store as unknown as WritableStateSource<object>, {
                    compareContentlet: mockCompareContentlet
                });
                tick();
                spectator.detectChanges();

                expect(spectator.query(byTestId('compare-version-banner'))).toBeTruthy();

                store.exitCompareView();
                tick();
                spectator.detectChanges();

                expect(spectator.query(byTestId('compare-version-banner'))).toBeFalsy();
            }));
        });
    });
});
