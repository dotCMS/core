import { patchState } from '@ngrx/signals';
import {
    createComponentFactory,
    mockProvider,
    Spectator,
    SpyObject
} from '@openng/spectator/vitest';
import { NEVER, of, Subject, throwError } from 'rxjs';
import { Mock, describe, expect, it, vi } from 'vitest';

import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { ActivatedRoute, Router } from '@angular/router';

import { MenuItem, MenuItemCommandEvent, MessageService } from 'primeng/api';
import { ContextMenu } from 'primeng/contextmenu';
import { DialogService } from 'primeng/dynamicdialog';

import {
    DotContentTypeService,
    DotContentDriveService,
    DotContentletService,
    DotCurrentUserService,
    DotFolderService,
    DotHttpErrorManagerService,
    DotMessageService,
    DotRenderMode,
    DotRouterService,
    DotSiteService,
    DotSystemConfigService,
    DotWizardService,
    DotWorkflowActionsFireService,
    DotWorkflowEventHandlerService,
    DotWorkflowsActionsService,
    AddToBundleService,
    DotAlertConfirmService,
    DotWorkflowService,
    PushPublishService
} from '@dotcms/data-access';
import { DotPushPublishDialogService } from '@dotcms/dotcms-js';
import {
    DotCMSBaseTypesContentTypes,
    DotCMSContentlet,
    DotContentDriveFolder,
    DotContentDriveItem,
    PERMISSIONS_TYPE
} from '@dotcms/dotcms-models';
import { DOT_VELOCITY_LANGUAGE_ID, DotJspIframeDialogComponent } from '@dotcms/ui';
import {
    createFakeContentlet,
    DOT_SYSTEM_CONFIG_SERVICE_MOCK,
    mockWorkflowsActionsWithMove
} from '@dotcms/utils-testing';

import { DotFolderListViewContextMenuComponent } from './dot-folder-list-context-menu.component';

import { DIALOG_TYPE } from '../../shared/constants';
import { DotContentDriveContextMenu, DotContentDriveStatus } from '../../shared/models';
import { DotContentDriveNavigationService } from '../../shared/services';
import { DotContentDriveStore } from '../../store/dot-content-drive.store';

/**
 * Finds a menu entry by label at any depth. Index-free and depth-free, so regrouping the workflow
 * actions cannot silently retarget these assertions.
 */
const find = (items: MenuItem[], label: string): MenuItem | undefined => {
    for (const item of items) {
        if (item.label === label) {
            return item;
        }

        const nested = item.items && find(item.items, label);

        if (nested) {
            return nested;
        }
    }

    return undefined;
};

/**
 * The menu as an ordered list of labels, with separators rendered as `SEPARATOR`.
 *
 * Separators carry grouping meaning here — they are what holds the destructive actions apart from
 * the rest — so they belong in the assertion rather than being filtered out, and a bare
 * `.map(item => item.label)` would render them as an unreadable `undefined`.
 */
const SEPARATOR = '\u2014 separator \u2014';
const labels = (items: MenuItem[]): string[] =>
    items.map((item) => (item.separator ? SEPARATOR : item.label));

/** Invokes a menu entry by label, wherever it lives in the tree. */
const invoke = (items: MenuItem[], label: string) => {
    const item = find(items, label);

    if (!item?.command) {
        throw new Error(`No command found on menu item "${label}"`);
    }

    item.command({} as unknown as MenuItemCommandEvent);
};

describe('DotFolderListViewContextMenuComponent', () => {
    let spectator: Spectator<DotFolderListViewContextMenuComponent>;
    let component: DotFolderListViewContextMenuComponent;
    let store: SpyObject<InstanceType<typeof DotContentDriveStore>>;
    /** What the reachable-environments lookup answers; see the `mockProvider` below. */
    let pushPublishEnvironments: { id: string; name: string }[] = [];
    let workflowsActionsService: SpyObject<DotWorkflowsActionsService>;
    let navigationService: SpyObject<DotContentDriveNavigationService>;
    let dotWizardService: SpyObject<DotWizardService>;
    let workflowsActionsFireService: SpyObject<DotWorkflowActionsFireService>;
    let dotContentletService: SpyObject<DotContentletService>;
    let messageService: SpyObject<MessageService>;
    let dotMessageService: SpyObject<DotMessageService>;

    // Content rows carry numeric permissions (1 READ, 2 WRITE, 4 PUBLISH, 8 EDIT_PERMISSIONS,
    // 16 CAN_ADD_CHILDREN). Full permissions here, so the shared fixture is a user who may do
    // everything; the content-permissions block below narrows them (#37903, FR-010, FR-011).
    const mockContentlet = createFakeContentlet({
        permissions: [1, 2, 4, 8, 16] as unknown as DotCMSContentlet['permissions']
    });

    const mockWorkflowActions = mockWorkflowsActionsWithMove; // 3 mocked workflow actions + 1 Move workflow action

    const createMockCanLock = (canLock: boolean, locked: boolean) => ({
        canLock,
        id: mockContentlet.identifier,
        inode: mockContentlet.inode,
        locked,
        lockedBy: locked ? 'admin@dotcms.com' : ''
    });

    const createComponent = createComponentFactory({
        component: DotFolderListViewContextMenuComponent,
        componentProviders: [DotContentDriveStore, DialogService],
        providers: [
            // The store checks the content types an address names (#38089, FR-008c).
            mockProvider(DotContentTypeService, {
                getContentTypeWithPermissions: vi.fn(() => of({ contentType: {}, permissions: [] }))
            }),
            mockProvider(DotWorkflowService, {
                get: vi.fn(() => of([])),
                getSchemesByContentTypes: vi.fn(() => of([]))
            }),
            // The real store reads the hosting portlet once, to key the remembered view (#37930).
            mockProvider(DotRouterService, {
                currentPortlet: { id: 'content-drive', url: '', parentMenuId: '' }
            }),
            mockProvider(DotContentDriveService, {
                search: vi
                    .fn()
                    .mockReturnValue(
                        of({ list: [], contentTotalCount: 0, folderCount: 0, contentCount: 0 })
                    )
            }),
            mockProvider(DotWorkflowsActionsService, {
                getByInode: vi.fn().mockReturnValue(of(mockWorkflowActions))
            }),
            mockProvider(DotContentDriveNavigationService, {
                editContent: vi.fn(),
                editPageProperties: vi.fn()
            }),
            mockProvider(MessageService, {
                add: vi.fn()
            }),
            mockProvider(DotMessageService, {
                get: vi.fn().mockImplementation((key: string) => key)
            }),
            mockProvider(Router, {
                navigate: vi.fn().mockReturnValue(Promise.resolve(true)),
                url: '/test-url',
                events: of()
            }),
            mockProvider(DotWorkflowActionsFireService, {
                fireTo: vi.fn().mockReturnValue(of({}))
            }),
            // Required by the store's `withActionExecution`, which routes fire failures through it.
            mockProvider(DotHttpErrorManagerService),
            // Also required by `withActionExecution`, which fires Add to Bundle from the store.
            mockProvider(AddToBundleService),
            mockProvider(PushPublishService, {
                // Reads the mutable on every call rather than being re-programmed per test:
                // `mockProvider` builds this `vi.fn` once for the whole file, and the `afterEach`
                // `clearAllMocks` drops any `mockReturnValue` set on it.
                getEnvironments: vi.fn(() => of(pushPublishEnvironments))
            }),
            mockProvider(DotPushPublishDialogService, { open: vi.fn() }),
            mockProvider(DotAlertConfirmService, { confirm: vi.fn() }),
            mockProvider(DotWorkflowEventHandlerService, {
                open: vi.fn()
            }),
            mockProvider(ActivatedRoute, {
                snapshot: {
                    queryParams: {}
                }
            }),
            mockProvider(DotSiteService),
            mockProvider(DotSystemConfigService, DOT_SYSTEM_CONFIG_SERVICE_MOCK),
            mockProvider(DotCurrentUserService, {
                getCurrentUser: vi.fn().mockReturnValue(of({ userId: 'user-123', admin: true }))
            }),
            mockProvider(DotWizardService, {
                open: vi.fn().mockReturnValue(of({}))
            }),
            mockProvider(DotFolderService, {
                getFolders: vi.fn().mockReturnValue(of([])),
                // getFolderHierarchyByPath() pipes this per tree level; without it the
                // hierarchy load dereferenced undefined inside a forkJoin.
                searchFolders: vi
                    .fn()
                    .mockReturnValue(of({ folders: [], pagination: { totalEntries: 0 } }))
            }),
            mockProvider(DotContentletService, {
                canLock: vi.fn().mockReturnValue(of(createMockCanLock(true, false))),
                lockContent: vi.fn().mockReturnValue(of(mockContentlet)),
                unlockContent: vi.fn().mockReturnValue(of(mockContentlet))
            }),
            provideHttpClient(),
            provideHttpClientTesting()
        ]
    });

    beforeEach(() => {
        pushPublishEnvironments = [];
        spectator = createComponent();
        component = spectator.component;
        store = spectator.inject(DotContentDriveStore, true);
        workflowsActionsService = spectator.inject(DotWorkflowsActionsService);
        navigationService = spectator.inject(DotContentDriveNavigationService);
        dotWizardService = spectator.inject(DotWizardService);
        workflowsActionsFireService = spectator.inject(DotWorkflowActionsFireService);
        dotContentletService = spectator.inject(DotContentletService);
        messageService = spectator.inject(MessageService);
        dotMessageService = spectator.inject(DotMessageService);
    });

    afterEach(() => {
        vi.clearAllMocks();
    });

    describe('rendering', () => {
        it('should render context menu', () => {
            const contextMenu = spectator.query(ContextMenu);
            expect(contextMenu).toBeTruthy();
        });
    });

    describe('hideContextMenu', () => {
        it('should patch context menu with null triggered event', () => {
            component.hideContextMenu();

            expect(store.contextMenu().triggeredEvent).toBeNull();
        });
    });

    describe('getMenuItems', () => {
        const mockEvent = new MouseEvent('contextmenu');
        const mockContextMenuData: DotContentDriveContextMenu = {
            triggeredEvent: mockEvent,
            contentlet: mockContentlet,
            showAddToBundle: false
        };

        beforeEach(() => {
            component.$memoizedMenuItems.set({});
        });

        it('should return early if no triggered event', async () => {
            await component.getMenuItems({
                triggeredEvent: null,
                contentlet: mockContentlet,
                showAddToBundle: false
            });

            expect(workflowsActionsService.getByInode).not.toHaveBeenCalled();
        });

        it('should return early if no contentlet', async () => {
            await component.getMenuItems({
                triggeredEvent: mockEvent,
                contentlet: null,
                showAddToBundle: false
            });

            expect(workflowsActionsService.getByInode).not.toHaveBeenCalled();
        });

        it('should fetch workflow actions and build menu items', async () => {
            await component.getMenuItems(mockContextMenuData);

            expect(workflowsActionsService.getByInode).toHaveBeenCalledWith(
                mockContentlet.inode,
                DotRenderMode.LISTING
            );
            // Actions caption + Edit + Lock/Unlock + Push Publish + Add to Bundle, then a
            // separator, the Workflows caption and the fixture's 3 non-Move actions beneath it.
            expect(component.$items()).toHaveLength(10);
        });

        it('should fetch canLock data when building menu items', async () => {
            await component.getMenuItems(mockContextMenuData);

            expect(dotContentletService.canLock).toHaveBeenCalledWith(mockContentlet.inode);
        });

        it('should build correct menu items for contentlet', async () => {
            await component.getMenuItems(mockContextMenuData);

            const items = component.$items();
            // Asserted as one ordered list rather than index by index: this test is about the
            // order, so the positions have to stay pinned, but an inserted item then fails once
            // with the whole list in the diff instead of pointing at whichever index shifted.
            //
            // Built-in items first, then the Workflows caption with its actions inline beneath it.
            expect(labels(items)).toEqual([
                'content-drive.context-menu.actions',
                'content-drive.context-menu.edit-content',
                'content-drive.context-menu.lock',
                // Suffixed, because the default fixture has no reachable environment.
                'content-drive.context-menu.push-publish.no-environment',
                'contenttypes.content.add_to_bundle',
                SEPARATOR,
                'content-drive.context-menu.workflows',
                'Assign Workflow',
                'Save',
                'Save / Publish'
            ]);

            const workflows = items.find(
                (item) => item.label === 'content-drive.context-menu.workflows'
            );

            // A caption, not an entry: it names the group, so it must not be invocable and must not
            // open a flyout. `disabled` is what keeps it out of keyboard navigation.
            expect(workflows?.command).toBeUndefined();
            expect(workflows?.items).toBeUndefined();
            expect(workflows?.disabled).toBe(true);
            // PrimeNG's own group-label class, not a local approximation of it. Asserted by name
            // because swapping it for bespoke styling is the regression worth catching here; the
            // utilities alongside it are free to change.
            expect(workflows?.styleClass).toContain('p-menu-submenu-label');
        });

        it('should build correct menu items for Pages contentlet', async () => {
            const pageContentlet = {
                ...mockContentlet,
                baseType: DotCMSBaseTypesContentTypes.HTMLPAGE
            } as DotContentDriveItem;
            const pageContextMenuData = { ...mockContextMenuData, contentlet: pageContentlet };

            await component.getMenuItems(pageContextMenuData);

            const items = component.$items();
            expect(find(items, 'content-drive.context-menu.edit-page')).toBeTruthy();
        });

        it('should call navigation service when edit action is triggered', async () => {
            await component.getMenuItems(mockContextMenuData);

            const items = component.$items();
            invoke(items, 'content-drive.context-menu.edit-content');

            expect(navigationService.editContent).toHaveBeenCalledWith(mockContentlet);
        });

        it('should call setShowAddToBundle when add to bundle is triggered', async () => {
            await component.getMenuItems(mockContextMenuData);

            // By label, not index: the push group grew AND the workflow actions are nested now,
            // so an index here would silently point at Push Publish instead.
            invoke(component.$items(), 'contenttypes.content.add_to_bundle');

            expect(store.contextMenu().showAddToBundle).toBe(true);
        });

        it('should memoize menu items after first load using inode as key for contentlets', async () => {
            await component.getMenuItems(mockContextMenuData);

            expect(workflowsActionsService.getByInode).toHaveBeenCalledTimes(1);
            expect(component.$memoizedMenuItems()[mockContentlet.inode]).toBeDefined();
            expect(component.$memoizedMenuItems()[mockContentlet.identifier]).toBeUndefined();
        });

        it('should use memoized items on second call without fetching', async () => {
            // First call
            // Mock the contextMenu viewChild
            const mockContextMenu = {
                show: vi.fn(),
                hide: vi.fn(),
                visible: vi.fn().mockReturnValue(false)
            } as unknown as ContextMenu;

            vi.spyOn(component, 'contextMenu').mockReturnValue(mockContextMenu);

            await component.getMenuItems(mockContextMenuData);
            const firstCallCount = workflowsActionsService.getByInode.mock.calls.length;

            // Second call
            await component.getMenuItems(mockContextMenuData);

            expect(workflowsActionsService.getByInode).toHaveBeenCalledTimes(firstCallCount);
            // Both captions + Edit + Lock/Unlock + Push Publish + Add to Bundle + separator + 3
            expect(component.$items()).toHaveLength(10);
        });

        it.each([
            ['hasArchiveActionlet' as const, 'Retire this blog'],
            ['hasDeleteActionlet' as const, 'Send to trash'],
            ['hasDestroyActionlet' as const, 'Purge']
        ])('should hold a %s action apart from the Workflows group', async (flag, actionName) => {
            // Named nothing like "Archive" or "Delete" on purpose: the split reads the action's
            // actual sub-actionlets, so a custom scheme's wording must not decide the grouping.
            // `mockReturnValueOnce`, not `mockReturnValue`: the spy is shared, `getByInode` is
            // called once per `getMenuItems`, and a persistent override leaks this fixture into
            // every test that runs after this one.
            workflowsActionsService.getByInode.mockReturnValueOnce(
                of([
                    { ...mockWorkflowActions[0], id: 'keep', name: 'Save' },
                    {
                        ...mockWorkflowActions[0],
                        id: 'destructive',
                        name: actionName,
                        [flag]: true
                    }
                ])
            );

            await component.getMenuItems(mockContextMenuData);

            const items = component.$items();

            expect(labels(items).slice(-5)).toEqual([
                SEPARATOR,
                'content-drive.context-menu.workflows',
                'Save',
                SEPARATOR,
                actionName
            ]);

            // The separator is the whole point: it is what stops the destructive action being
            // clicked by momentum after the one above it.
            expect(items.at(-2)?.separator).toBe(true);
        });

        it('should not open a separator-led menu when every action is destructive', async () => {
            workflowsActionsService.getByInode.mockReturnValueOnce(
                of([{ ...mockWorkflowActions[0], name: 'Purge', hasDestroyActionlet: true }])
            );

            await component.getMenuItems(mockContextMenuData);

            const items = component.$items();

            // With no non-destructive action there is no Workflows caption, so the separator must
            // still land after the built-in items rather than opening the menu.
            expect(find(items, 'content-drive.context-menu.workflows')).toBeUndefined();
            expect(labels(items)[0]).toBe('content-drive.context-menu.actions');
            expect(labels(items).slice(-2)).toEqual([SEPARATOR, 'Purge']);
        });

        it('should not include move to folder workflow action', async () => {
            await component.getMenuItems(mockContextMenuData);

            const items = component.$items();
            expect(items).not.toContain({
                label: 'Move',
                command: expect.any(Function)
            });
        });

        describe('content permissions', () => {
            const openMenuFor = async (overrides: Partial<DotCMSContentlet>) => {
                await component.getMenuItems({
                    triggeredEvent: mockEvent,
                    contentlet: createFakeContentlet(overrides),
                    showAddToBundle: false
                });

                return labels(component.$items());
            };
            const readOnly = [1] as unknown as DotCMSContentlet['permissions'];
            const everything = [1, 2, 4, 8, 16] as unknown as DotCMSContentlet['permissions'];

            it('should offer View instead of Edit when the user cannot edit the content', async () => {
                const items = await openMenuFor({ permissions: readOnly });

                expect(items).toContain('content-drive.context-menu.view-content');
                expect(items).not.toContain('content-drive.context-menu.edit-content');
            });

            it('should offer View Page and View Properties when the user cannot edit the page', async () => {
                const items = await openMenuFor({
                    permissions: readOnly,
                    baseType: DotCMSBaseTypesContentTypes.HTMLPAGE
                });

                expect(items).toContain('content-drive.context-menu.view-page');
                expect(items).toContain('content-drive.context-menu.view-properties');
                expect(items).not.toContain('content-drive.context-menu.edit-page');
                expect(items).not.toContain('content-drive.context-menu.edit-properties');
            });

            it('should offer Edit Page and Edit Properties when the user can edit the page', async () => {
                const items = await openMenuFor({
                    permissions: everything,
                    baseType: DotCMSBaseTypesContentTypes.HTMLPAGE
                });

                expect(items).toContain('content-drive.context-menu.edit-page');
                expect(items).toContain('content-drive.context-menu.edit-properties');
            });

            it("should open the page's properties from Edit Properties", async () => {
                await openMenuFor({
                    permissions: everything,
                    baseType: DotCMSBaseTypesContentTypes.HTMLPAGE
                });

                invoke(component.$items(), 'content-drive.context-menu.edit-properties');

                expect(navigationService.editPageProperties).toHaveBeenCalled();
            });

            it('should not offer properties for content that is not a page', async () => {
                const items = await openMenuFor({ permissions: everything });

                expect(items).not.toContain('content-drive.context-menu.edit-properties');
                expect(items).not.toContain('content-drive.context-menu.view-properties');
            });

            it('should open the item in the editor from View, as Edit does', async () => {
                await openMenuFor({ permissions: readOnly });

                invoke(component.$items(), 'content-drive.context-menu.view-content');

                expect(navigationService.editContent).toHaveBeenCalled();
            });

            it('should not offer Push Publish or Add to Bundle without publish permission', async () => {
                const items = await openMenuFor({ permissions: readOnly });

                expect(items.some((label) => label.includes('push-publish'))).toBe(false);
                expect(items).not.toContain('contenttypes.content.add_to_bundle');
            });

            it('should offer Edit, Push Publish and Add to Bundle with full permissions', async () => {
                const items = await openMenuFor({ permissions: everything });

                expect(items).toContain('content-drive.context-menu.edit-content');
                expect(items.some((label) => label.includes('push-publish'))).toBe(true);
                expect(items).toContain('contenttypes.content.add_to_bundle');
            });

            it('should behave as today when the content carries no permissions', async () => {
                const items = await openMenuFor({ permissions: undefined });

                expect(items).toContain('content-drive.context-menu.edit-content');
                expect(items.some((label) => label.includes('push-publish'))).toBe(true);
                expect(items).toContain('contenttypes.content.add_to_bundle');
            });
        });

        // The side panel edits one item, so opening one while several are selected reads as if all
        // of them would open (#38379).
        describe('with several items selected', () => {
            const page = createFakeContentlet({
                inode: 'page-inode',
                identifier: 'page-id',
                baseType: DotCMSBaseTypesContentTypes.HTMLPAGE,
                permissions: [1, 2, 4, 8, 16] as unknown as DotCMSContentlet['permissions']
            });
            const other = createFakeContentlet({ inode: 'other-inode', identifier: 'other-id' });

            const openMenuFor = async (contentlet: DotCMSContentlet) => {
                await component.getMenuItems({
                    triggeredEvent: mockEvent,
                    contentlet,
                    showAddToBundle: false
                });

                return labels(component.$items());
            };

            it('should not offer Edit Content or View Content for the clicked row', async () => {
                store.setSelectedItems([mockContentlet, other]);

                const items = await openMenuFor(mockContentlet);

                expect(items).not.toContain('content-drive.context-menu.edit-content');
                expect(items).not.toContain('content-drive.context-menu.view-content');
            });

            it('should not offer Edit Page for a clicked page', async () => {
                store.setSelectedItems([page, other]);

                const items = await openMenuFor(page);

                expect(items).not.toContain('content-drive.context-menu.edit-page');
                expect(items).not.toContain('content-drive.context-menu.view-page');
            });

            it('should offer Edit Content again once only the clicked row is selected', async () => {
                store.setSelectedItems([mockContentlet, other]);
                await openMenuFor(mockContentlet);

                store.setSelectedItems([mockContentlet]);
                const items = await openMenuFor(mockContentlet);

                expect(items).toContain('content-drive.context-menu.edit-content');
            });

            it("should not offer a page's Edit or View Properties", async () => {
                store.setSelectedItems([page, other]);

                const items = await openMenuFor(page);

                expect(items).not.toContain('content-drive.context-menu.edit-properties');
                expect(items).not.toContain('content-drive.context-menu.view-properties');
            });

            it("should not offer a file's Edit Code", async () => {
                const file = createFakeContentlet({
                    inode: 'file-inode',
                    baseType: DotCMSBaseTypesContentTypes.FILEASSET,
                    extension: 'vtl',
                    fileName: 'header.vtl',
                    permissions: [1, 2, 4, 8, 16] as unknown as DotCMSContentlet['permissions']
                });
                store.setSelectedItems([file, other]);

                const items = await openMenuFor(file);

                expect(items).not.toContain('content-drive.context-menu.edit-code');
            });

            // The menu waits on two requests; a row selected meanwhile counts, so an answer that
            // arrives after it does not bring the editor entries back.
            it('should go by the selection as it is once the menu requests answer', async () => {
                store.setSelectedItems([mockContentlet]);
                workflowsActionsService.getByInode.mockImplementationOnce(() => {
                    store.setSelectedItems([mockContentlet, other]);

                    return of(mockWorkflowActions);
                });

                const items = await openMenuFor(mockContentlet);

                expect(items).not.toContain('content-drive.context-menu.edit-content');
            });

            // A second right-click while the first one's requests are pending wins: the first
            // answer arrives late and must not replace the newer menu with another row's.
            it('should keep the newer menu when an earlier right-click answers late', async () => {
                const pending = new Subject<typeof mockWorkflowActions>();
                workflowsActionsService.getByInode.mockReturnValueOnce(pending);

                const first = component.getMenuItems({
                    triggeredEvent: new MouseEvent('contextmenu'),
                    contentlet: mockContentlet,
                    showAddToBundle: false
                });
                await component.getMenuItems({
                    triggeredEvent: new MouseEvent('contextmenu'),
                    contentlet: other,
                    showAddToBundle: false
                });
                const newer = component.$items();

                pending.next(mockWorkflowActions);
                pending.complete();
                await first;

                expect(component.$items()).toBe(newer);
            });

            // Every entry of a row's menu acts on that row alone, so a row outside the selection
            // keeps its editor entries (#38379).
            it('should still offer Edit Content for a row outside the selection', async () => {
                store.setSelectedItems([page, other]);

                const items = await openMenuFor(mockContentlet);

                expect(items).toContain('content-drive.context-menu.edit-content');
            });

            // With the editor entries left out, a read-only row that cannot be locked has nothing
            // in the built-in group: the menu opens on the workflow actions, not on a separator.
            it('should not open on a separator when the built-in group is empty', async () => {
                const readOnly = createFakeContentlet({
                    inode: 'read-only-inode',
                    permissions: [1] as unknown as DotCMSContentlet['permissions']
                });
                dotContentletService.canLock.mockReturnValueOnce(
                    of(createMockCanLock(false, false))
                );
                store.setSelectedItems([readOnly, other]);

                const items = await openMenuFor(readOnly);

                expect(items[0]).toBe('content-drive.context-menu.workflows');
            });
        });

        describe('edit code', () => {
            const everything = [1, 2, 4, 8, 16] as unknown as DotCMSContentlet['permissions'];
            const velocityFile = (overrides: Partial<DotCMSContentlet> = {}) =>
                createFakeContentlet({
                    baseType: DotCMSBaseTypesContentTypes.FILEASSET,
                    extension: 'vtl',
                    fileName: 'header.vtl',
                    permissions: everything,
                    ...overrides
                });
            const openMenuFor = async (contentlet: DotCMSContentlet) => {
                await component.getMenuItems({
                    triggeredEvent: mockEvent,
                    contentlet,
                    showAddToBundle: false
                });

                return labels(component.$items());
            };

            it('should offer Edit Code right after Edit Content on a Velocity file', async () => {
                const items = await openMenuFor(velocityFile());

                expect(items.slice(1, 3)).toEqual([
                    'content-drive.context-menu.edit-content',
                    'content-drive.context-menu.edit-code'
                ]);
            });

            it('should open the file in the source editor', async () => {
                const file = velocityFile();
                await openMenuFor(file);

                invoke(component.$items(), 'content-drive.context-menu.edit-code');

                expect(store.sourceEditor()).toEqual({
                    inode: file.inode,
                    title: 'header.vtl',
                    language: DOT_VELOCITY_LANGUAGE_ID
                });
            });

            it('should not offer Edit Code on a file type it does not edit yet', async () => {
                const items = await openMenuFor(velocityFile({ extension: 'png' }));

                expect(items).not.toContain('content-drive.context-menu.edit-code');
            });

            it('should not offer Edit Code on content that is not a file', async () => {
                const items = await openMenuFor(createFakeContentlet({ permissions: everything }));

                expect(items).not.toContain('content-drive.context-menu.edit-code');
            });

            // Edit permission is the server's half of `canLock`, so the menu reads it from there,
            // the same answer the page editor gets.
            it('should not offer Edit Code when the user cannot edit the file', async () => {
                dotContentletService.canLock.mockReturnValueOnce(
                    of(createMockCanLock(false, false))
                );

                const items = await openMenuFor(velocityFile());

                expect(items).not.toContain('content-drive.context-menu.edit-code');
            });

            it('should not offer Edit Code on a file another user has locked', async () => {
                dotContentletService.canLock.mockReturnValueOnce(
                    of(createMockCanLock(false, true))
                );

                const items = await openMenuFor(velocityFile());

                expect(items).not.toContain('content-drive.context-menu.edit-code');
            });
        });

        describe('folder handling', () => {
            const mockFolder: DotContentDriveFolder = {
                __icon__: 'folderIcon',
                defaultFileType: 'FileAsset',
                description: 'Test folder',
                extension: 'folder',
                filesMasks: '*',
                hasTitleImage: false,
                hostId: 'host-123',
                iDate: Date.now(),
                identifier: 'folder-123',
                inode: 'folder-inode-123',
                mimeType: 'folder',
                modDate: Date.now(),
                name: 'Test Folder',
                owner: 'admin',
                parent: '/',
                path: '/documents/',
                permissions: [PERMISSIONS_TYPE.EDIT],
                showOnMenu: true,
                sortOrder: 0,
                title: 'Test Folder',
                type: 'folder'
            };

            const mockFolderContextMenuData: DotContentDriveContextMenu = {
                triggeredEvent: mockEvent,
                contentlet: mockFolder,
                showAddToBundle: false
            };

            it('should build only Folder Settings for a folder with just EDIT', async () => {
                await component.getMenuItems(mockFolderContextMenuData);

                // Delete needs EDIT_PERMISSIONS too, matching `FolderAPIImpl.delete`.
                expect(labels(component.$items())).toEqual([
                    'content-drive.context-menu.actions',
                    'content-drive.context-menu.edit-folder'
                ]);
            });

            it('should not call workflowsActionsService for folders', async () => {
                await component.getMenuItems(mockFolderContextMenuData);

                expect(workflowsActionsService.getByInode).not.toHaveBeenCalled();
            });

            it('should not call dotContentletService.canLock for folders', async () => {
                await component.getMenuItems(mockFolderContextMenuData);

                expect(dotContentletService.canLock).not.toHaveBeenCalled();
            });

            it('should open folder dialog when edit folder action is triggered', async () => {
                vi.spyOn(store, 'setDialog');
                await component.getMenuItems(mockFolderContextMenuData);

                const items = component.$items();
                invoke(items, 'content-drive.context-menu.edit-folder');

                expect(store.setDialog).toHaveBeenCalledWith({
                    type: DIALOG_TYPE.FOLDER,
                    header: 'content-drive.dialog.folder.header.edit',
                    payload: mockFolder
                });
            });

            // The menu measures itself when it opens, to decide whether it fits below the click or
            // must open upward. Opened before its items render, it measures an empty list, opens
            // downward and then grows past the bottom of the page, which overflows the document.
            it('should open only once its items are rendered, so it measures its real height', async () => {
                const menu = spectator.query(ContextMenu) as ContextMenu;
                const itemsWhenShown: number[] = [];
                vi.spyOn(menu, 'show').mockImplementation(() => {
                    itemsWhenShown.push(menu.model?.length ?? 0);
                });

                await component.getMenuItems(mockFolderContextMenuData);
                spectator.detectChanges();
                await spectator.fixture.whenStable();

                expect(itemsWhenShown).toHaveLength(1);
                expect(itemsWhenShown[0]).toBeGreaterThan(0);
            });

            // The menu takes its first measure as its panel is created, before the items inside it
            // are drawn, so it is placed again once it has rendered.
            it('should place the menu again once it has rendered', async () => {
                const menu = spectator.query(ContextMenu) as ContextMenu;
                const calls: string[] = [];
                vi.spyOn(menu, 'show').mockImplementation(() => calls.push('show'));
                vi.spyOn(menu, 'position').mockImplementation(() => calls.push('position'));

                await component.getMenuItems(mockFolderContextMenuData);
                spectator.detectChanges();
                await spectator.fixture.whenStable();
                spectator.detectChanges();
                await spectator.fixture.whenStable();

                expect(calls).toEqual(['show', 'position']);
            });

            it('should show context menu for folders', async () => {
                const mockContextMenu = {
                    show: vi.fn(),
                    hide: vi.fn(),
                    visible: vi.fn().mockReturnValue(false)
                } as unknown as ContextMenu;

                vi.spyOn(component, 'contextMenu').mockReturnValue(mockContextMenu);

                await component.getMenuItems(mockFolderContextMenuData);
                // The menu opens after its items render
                spectator.detectChanges();
                await spectator.fixture.whenStable();

                expect(mockContextMenu.show).toHaveBeenCalledWith(mockEvent);
            });

            it('should memoize folder menu items using identifier as key', async () => {
                await component.getMenuItems(mockFolderContextMenuData);

                expect(component.$memoizedMenuItems()[mockFolder.identifier]).toBeDefined();
                // The Actions caption plus the one permitted entry.
                expect(component.$memoizedMenuItems()[mockFolder.identifier]).toHaveLength(2);
            });

            it('should use memoized folder menu items on second call', async () => {
                const mockContextMenu = {
                    show: vi.fn(),
                    hide: vi.fn(),
                    visible: vi.fn().mockReturnValue(false)
                } as unknown as ContextMenu;

                vi.spyOn(component, 'contextMenu').mockReturnValue(mockContextMenu);

                // First call
                await component.getMenuItems(mockFolderContextMenuData);
                const firstCallCount = workflowsActionsService.getByInode.mock.calls.length;

                // Second call
                await component.getMenuItems(mockFolderContextMenuData);

                expect(workflowsActionsService.getByInode).toHaveBeenCalledTimes(firstCallCount);
                // The Actions caption plus the one permitted entry.
                expect(component.$items()).toHaveLength(2);
            });

            it('should build empty menu when folder has no permissions', async () => {
                const folderNoPermissions: DotContentDriveFolder = {
                    ...mockFolder,
                    permissions: []
                };
                await component.getMenuItems({
                    triggeredEvent: mockEvent,
                    contentlet: folderNoPermissions,
                    showAddToBundle: false
                });

                expect(component.$items()).toHaveLength(0);
            });

            it('should not show context menu when folder has no applicable permissions', async () => {
                const mockContextMenu = {
                    show: vi.fn(),
                    hide: vi.fn(),
                    visible: vi.fn().mockReturnValue(false)
                } as unknown as ContextMenu;

                vi.spyOn(component, 'contextMenu').mockReturnValue(mockContextMenu);

                const folderNoPermissions: DotContentDriveFolder = {
                    ...mockFolder,
                    permissions: []
                };

                await component.getMenuItems({
                    triggeredEvent: mockEvent,
                    contentlet: folderNoPermissions,
                    showAddToBundle: false
                });

                expect(mockContextMenu.show).not.toHaveBeenCalled();
            });

            it('should use identifier as memoization key for folders, not inode', async () => {
                await component.getMenuItems(mockFolderContextMenuData);

                expect(component.$memoizedMenuItems()[mockFolder.identifier]).toBeDefined();
                expect(component.$memoizedMenuItems()[mockFolder.inode]).toBeUndefined();
            });

            describe('permissions dialog', () => {
                const folderWithEditPermissions: DotContentDriveFolder = {
                    ...mockFolder,
                    permissions: [PERMISSIONS_TYPE.EDIT, PERMISSIONS_TYPE.EDIT_PERMISSIONS]
                };

                const folderContextMenuWithEditPermissions: DotContentDriveContextMenu = {
                    triggeredEvent: mockEvent,
                    contentlet: folderWithEditPermissions,
                    showAddToBundle: false
                };

                let dialogService: SpyObject<DialogService>;

                beforeEach(() => {
                    dialogService = spectator.inject(DialogService, true);
                    vi.spyOn(dialogService, 'open').mockReturnValue(null as never);
                    component.$memoizedMenuItems.set({});
                });

                it('should show Edit-Permissions item when folder has EDIT_PERMISSIONS permission', async () => {
                    await component.getMenuItems(folderContextMenuWithEditPermissions);

                    expect(
                        component.$items().find((item) => item.label === 'Edit-Permissions')
                    ).toBeDefined();
                });

                it('should not show Edit-Permissions item when folder lacks EDIT_PERMISSIONS permission', async () => {
                    await component.getMenuItems(mockFolderContextMenuData);

                    expect(
                        component.$items().find((item) => item.label === 'Edit-Permissions')
                    ).toBeUndefined();
                });

                // Edit Permissions opens through the store now, like the other folder dialogs, so
                // the URL can name it while it is open; the shell opens the JSP dialog itself
                // (#37759, FR-030).
                it('should ask the store to open Edit Permissions for the folder', async () => {
                    vi.spyOn(store, 'setDialog');
                    await component.getMenuItems(folderContextMenuWithEditPermissions);

                    component
                        .$items()
                        .find((item) => item.label === 'Edit-Permissions')
                        ?.command?.({} as unknown as MenuItemCommandEvent);

                    expect(store.setDialog).toHaveBeenCalledWith({
                        type: 'FOLDER_PERMISSIONS',
                        header: 'Edit-Permissions',
                        payload: { identifier: folderWithEditPermissions.identifier }
                    });
                    expect(dialogService.open).not.toHaveBeenCalledWith(
                        DotJspIframeDialogComponent,
                        expect.objectContaining({
                            data: expect.objectContaining({ titleKey: 'Permissions' })
                        })
                    );
                });
            });

            describe('push history dialog', () => {
                const folderWithEditPermissions: DotContentDriveFolder = {
                    ...mockFolder,
                    permissions: [PERMISSIONS_TYPE.EDIT, PERMISSIONS_TYPE.EDIT_PERMISSIONS]
                };

                const folderContextMenuWithEditPermissions: DotContentDriveContextMenu = {
                    triggeredEvent: mockEvent,
                    contentlet: folderWithEditPermissions,
                    showAddToBundle: false
                };

                let dialogService: SpyObject<DialogService>;

                beforeEach(() => {
                    dialogService = spectator.inject(DialogService, true);
                    vi.spyOn(dialogService, 'open').mockReturnValue(null as never);
                    component.$memoizedMenuItems.set({});
                });

                it('should show Push History item when folder has EDIT_PERMISSIONS permission', async () => {
                    await component.getMenuItems(folderContextMenuWithEditPermissions);

                    expect(
                        component
                            .$items()
                            .find(
                                (item) => item.label === 'content-drive.context-menu.push-history'
                            )
                    ).toBeDefined();
                });

                it('should not show Push History item when folder lacks EDIT_PERMISSIONS permission', async () => {
                    await component.getMenuItems(mockFolderContextMenuData);

                    expect(
                        component
                            .$items()
                            .find(
                                (item) => item.label === 'content-drive.context-menu.push-history'
                            )
                    ).toBeUndefined();
                });

                it('should open the push history JSP with correct config when triggered', async () => {
                    await component.getMenuItems(folderContextMenuWithEditPermissions);

                    component
                        .$items()
                        .find((item) => item.label === 'content-drive.context-menu.push-history')
                        ?.command?.({} as unknown as MenuItemCommandEvent);

                    expect(dialogService.open).toHaveBeenCalledWith(
                        DotJspIframeDialogComponent,
                        expect.objectContaining({
                            width: 'min(92vw, 75rem)',
                            closable: true,
                            closeOnEscape: true,
                            data: {
                                url: `/html/portlet/ext/folders/push_history.jsp?folderIdentifier=${folderWithEditPermissions.identifier}&popup=true`,
                                titleKey: 'publisher_push_history',
                                emptyKey: 'dot.push-history.iframe.dialog.no-asset',
                                testIdPrefix: 'push-history'
                            }
                        })
                    );
                });
            });

            // `getMenuItems` clears `$items` before it works out what to show, so bailing out for
            // an item with no actions left an already-open menu on screen with nothing in it. Only
            // reachable by opening one menu and then right-clicking something with no actions.
            it('should close an open menu when the next item has no actions', async () => {
                const menu = {
                    show: vi.fn(),
                    hide: vi.fn(),
                    visible: vi.fn().mockReturnValue(true)
                } as unknown as ContextMenu;
                vi.spyOn(component, 'contextMenu').mockReturnValue(menu);

                // A contentlet first, which does have actions. The menu opens after they render.
                await component.getMenuItems(mockContextMenuData);
                spectator.detectChanges();
                await spectator.fixture.whenStable();
                expect(menu.show).toHaveBeenCalled();

                // Then a folder with nothing on offer.
                await component.getMenuItems({
                    triggeredEvent: mockEvent,
                    contentlet: { ...mockFolder, permissions: [] },
                    showAddToBundle: false
                });

                expect(component.$items()).toEqual([]);
                expect(menu.hide).toHaveBeenCalled();
            });

            describe('push publish', () => {
                const ENVIRONMENT = { id: 'env-1', name: 'Production' };

                const folderWithPublish: DotContentDriveFolder = {
                    ...mockFolder,
                    permissions: [PERMISSIONS_TYPE.EDIT, PERMISSIONS_TYPE.PUBLISH]
                };

                const folderContextMenuWithPublish: DotContentDriveContextMenu = {
                    triggeredEvent: mockEvent,
                    contentlet: folderWithPublish,
                    showAddToBundle: false
                };

                let pushPublishDialogService: SpyObject<DotPushPublishDialogService>;

                /** Re-runs the real store lookup so the gate settles on "reachable". */
                const withEnvironments = (): void => {
                    pushPublishEnvironments = [ENVIRONMENT];
                    store.loadPushPublishEnvironments();
                };

                const pushPublishItem = () =>
                    component
                        .$items()
                        .find(
                            (item) =>
                                item.label?.includes('push_publish') ||
                                item.label?.includes('push-publish')
                        );

                beforeEach(() => {
                    pushPublishDialogService = spectator.inject(DotPushPublishDialogService);
                    component.$memoizedMenuItems.set({});
                });

                it('should show Push Publish when the folder has PUBLISH permission', async () => {
                    withEnvironments();

                    await component.getMenuItems(folderContextMenuWithPublish);

                    expect(pushPublishItem()).toBeDefined();
                });

                it('should not show Push Publish when the folder lacks PUBLISH permission', async () => {
                    withEnvironments();

                    await component.getMenuItems(mockFolderContextMenuData);

                    expect(pushPublishItem()).toBeUndefined();
                });

                it('should open the push publish dialog with the folder identifier', async () => {
                    withEnvironments();

                    await component.getMenuItems(folderContextMenuWithPublish);
                    pushPublishItem()?.command?.({} as unknown as MenuItemCommandEvent);

                    expect(pushPublishDialogService.open).toHaveBeenCalledWith(
                        expect.objectContaining({
                            assetIdentifier: folderWithPublish.identifier,
                            title: 'contenttypes.content.push_publish'
                        })
                    );
                });

                it('should enable the item, plainly labelled, once an environment is reachable', async () => {
                    withEnvironments();

                    await component.getMenuItems(folderContextMenuWithPublish);

                    expect(pushPublishItem()?.disabled).toBe(false);
                    expect(pushPublishItem()?.label).toBe('contenttypes.content.push_publish');
                });

                // Offered but disabled rather than hidden: nothing is missing from dotCMS, something
                // is missing from the configuration, and the fix is an administrator's. The tooltip
                // is what says so.
                // `tooltipOptions`, not `tooltip`: PrimeNG's ContextMenu template binds `pTooltip`
                // with only `[tooltipOptions]`, so a plain `tooltip` on the item is silently ignored
                // and the row explains nothing.
                // Measured in the browser: a disabled context menu item computes
                // `pointer-events: none`, so no hover reaches it and no tooltip can ever fire,
                // whichever of PrimeNG's tooltip inputs it carries. The reason has to sit in the
                // label, which needs neither hover nor click.
                it('should say why in the label when no environment is reachable', async () => {
                    await component.getMenuItems(folderContextMenuWithPublish);

                    expect(pushPublishItem()?.disabled).toBe(true);
                    expect(pushPublishItem()?.label).toBe(
                        'content-drive.context-menu.push-publish.no-environment'
                    );
                });

                // The item's disabled state is computed when the menu is built, and the menu is
                // memoized per folder. If the one-shot lookup lands after a menu was cached, that
                // folder would keep saying "(no environment)" while the Action Center, which reads
                // the signal reactively, already shows it enabled.
                it('should drop the memo when the environments lookup settles', async () => {
                    await component.getMenuItems(folderContextMenuWithPublish);
                    expect(pushPublishItem()?.disabled).toBe(true);

                    withEnvironments();
                    spectator.detectChanges();

                    await component.getMenuItems(folderContextMenuWithPublish);

                    expect(pushPublishItem()?.disabled).toBe(false);
                });

                it('should not open the dialog while the item is disabled', async () => {
                    await component.getMenuItems(folderContextMenuWithPublish);
                    pushPublishItem()?.command?.({} as unknown as MenuItemCommandEvent);

                    expect(pushPublishDialogService.open).not.toHaveBeenCalled();
                });
            });

            describe('add to bundle', () => {
                const folderWithPublish: DotContentDriveFolder = {
                    ...mockFolder,
                    permissions: [PERMISSIONS_TYPE.EDIT, PERMISSIONS_TYPE.PUBLISH]
                };

                const folderContextMenuWithPublish: DotContentDriveContextMenu = {
                    triggeredEvent: mockEvent,
                    contentlet: folderWithPublish,
                    showAddToBundle: false
                };

                const addToBundleItem = () =>
                    component
                        .$items()
                        .find((item) => item.label === 'contenttypes.content.add_to_bundle');

                beforeEach(() => {
                    component.$memoizedMenuItems.set({});
                });

                it('should show Add to Bundle when the folder has PUBLISH permission', async () => {
                    await component.getMenuItems(folderContextMenuWithPublish);

                    expect(addToBundleItem()).toBeDefined();
                });

                it('should not show Add to Bundle when the folder lacks PUBLISH permission', async () => {
                    await component.getMenuItems(mockFolderContextMenuData);

                    expect(addToBundleItem()).toBeUndefined();
                });

                // The shell renders the bundle dialog off the context menu's own target, keyed on
                // identifier, which is the one id a folder from the sidebar tree always carries.
                it('should flag the shell to show the bundle dialog', async () => {
                    vi.spyOn(store, 'setShowAddToBundle');

                    await component.getMenuItems(folderContextMenuWithPublish);
                    addToBundleItem()?.command?.({} as unknown as MenuItemCommandEvent);

                    expect(store.setShowAddToBundle).toHaveBeenCalledWith(true);
                });
            });

            describe('delete', () => {
                const folderWithEdit: DotContentDriveFolder = {
                    ...mockFolder,
                    permissions: [PERMISSIONS_TYPE.EDIT, PERMISSIONS_TYPE.EDIT_PERMISSIONS]
                };

                const folderContextMenuWithEdit: DotContentDriveContextMenu = {
                    triggeredEvent: mockEvent,
                    contentlet: folderWithEdit,
                    showAddToBundle: false
                };

                let alertConfirmService: SpyObject<DotAlertConfirmService>;
                let folderService: SpyObject<DotFolderService>;

                const deleteItem = () =>
                    component
                        .$items()
                        .find((item) => item.label === 'content-drive.context-menu.delete-folder');

                beforeEach(() => {
                    alertConfirmService = spectator.inject(DotAlertConfirmService);
                    folderService = spectator.inject(DotFolderService);
                    folderService.deleteFolder = vi.fn().mockReturnValue(of(true));
                    // The delete path is built from the browsed site, so it has to be a real one
                    // rather than the store's SYSTEM_HOST default.
                    store.initContentDrive({
                        currentSite: { hostname: 'demo.dotcms.com' } as never,
                        path: '/',
                        filters: {},
                        isTreeExpanded: true
                    });
                    component.$memoizedMenuItems.set({});
                });

                // `FolderAPIImpl.delete` enforces **both**: EDIT at `:438` and EDIT_PERMISSIONS at
                // `:456`. Gating on EDIT alone offered Delete to a contributor who would confirm the
                // destructive dialog and then be refused with a 403.
                it('should show Delete when the folder has EDIT and EDIT_PERMISSIONS', async () => {
                    await component.getMenuItems(folderContextMenuWithEdit);

                    expect(deleteItem()).toBeDefined();
                });

                it('should not show Delete when the folder lacks EDIT permission', async () => {
                    await component.getMenuItems({
                        triggeredEvent: mockEvent,
                        contentlet: { ...mockFolder, permissions: [PERMISSIONS_TYPE.READ] },
                        showAddToBundle: false
                    });

                    expect(deleteItem()).toBeUndefined();
                });

                it('should not show Delete with EDIT but no EDIT_PERMISSIONS', async () => {
                    await component.getMenuItems({
                        triggeredEvent: mockEvent,
                        contentlet: { ...mockFolder, permissions: [PERMISSIONS_TYPE.EDIT] },
                        showAddToBundle: false
                    });

                    expect(deleteItem()).toBeUndefined();
                });

                // "Accept" is the service default and says nothing about what is about to happen.
                it('should label the confirm button Delete rather than Accept', async () => {
                    await component.getMenuItems(folderContextMenuWithEdit);
                    deleteItem()?.command?.({} as unknown as MenuItemCommandEvent);

                    expect(alertConfirmService.confirm).toHaveBeenCalledWith(
                        expect.objectContaining({
                            footerLabel: expect.objectContaining({ accept: 'Delete' })
                        })
                    );
                });

                // Recursive and irreversible on the server, so it must never fire straight from a click.
                it('should ask for confirmation rather than deleting immediately', async () => {
                    await component.getMenuItems(folderContextMenuWithEdit);
                    deleteItem()?.command?.({} as unknown as MenuItemCommandEvent);

                    expect(alertConfirmService.confirm).toHaveBeenCalled();
                    expect(folderService.deleteFolder).not.toHaveBeenCalled();
                });

                // The sidebar tree listed the folder too, and `reloadContentDrive` only reloads the
                // grid, so the tree keeps showing a folder that no longer exists without this.
                it('should refetch the folder tree once the delete succeeds', async () => {
                    vi.spyOn(store, 'loadFolders');

                    await component.getMenuItems(folderContextMenuWithEdit);
                    deleteItem()?.command?.({} as unknown as MenuItemCommandEvent);
                    (alertConfirmService.confirm as Mock).mock.lastCall[0].accept();

                    expect(store.loadFolders).toHaveBeenCalled();
                });

                // A confirmed destructive action that does nothing at all, with no message, is worse
                // than an error. Narrow (there is normally a browsed site) but it must not be silent.
                it('should report rather than silently skip when no site is resolved', async () => {
                    patchState(store, { currentSite: undefined } as never);
                    vi.spyOn(messageService, 'add');

                    await component.getMenuItems(folderContextMenuWithEdit);
                    deleteItem()?.command?.({} as unknown as MenuItemCommandEvent);
                    (alertConfirmService.confirm as Mock).mock.lastCall[0].accept();

                    expect(folderService.deleteFolder).not.toHaveBeenCalled();
                    expect(messageService.add).toHaveBeenCalledWith(
                        expect.objectContaining({ severity: 'error' })
                    );
                });

                it('should not refetch the folder tree when the delete fails', async () => {
                    folderService.deleteFolder = vi
                        .fn()
                        .mockReturnValue(throwError(() => new Error('nope')));
                    vi.spyOn(store, 'loadFolders');

                    await component.getMenuItems(folderContextMenuWithEdit);
                    deleteItem()?.command?.({} as unknown as MenuItemCommandEvent);
                    (alertConfirmService.confirm as Mock).mock.lastCall[0].accept();

                    expect(store.loadFolders).not.toHaveBeenCalled();
                });

                it('should delete by path once confirmed, and reload the drive', async () => {
                    vi.spyOn(store, 'reloadContentDrive');
                    await component.getMenuItems(folderContextMenuWithEdit);
                    deleteItem()?.command?.({} as unknown as MenuItemCommandEvent);

                    // Run whatever the confirm was armed with, as accepting the dialog would.
                    const confirmArgs = (alertConfirmService.confirm as Mock).mock.lastCall[0];
                    confirmArgs.accept();

                    expect(folderService.deleteFolder).toHaveBeenCalledWith(
                        `//demo.dotcms.com${folderWithEdit.path}`
                    );
                    expect(store.reloadContentDrive).toHaveBeenCalled();
                });

                it('should clear the indicator when the delete succeeds', async () => {
                    const endExternalRun = vi.spyOn(store, 'endExternalRun');

                    await component.getMenuItems(folderContextMenuWithEdit);
                    deleteItem()?.command?.({} as unknown as MenuItemCommandEvent);
                    (alertConfirmService.confirm as Mock).mock.lastCall[0].accept();

                    expect(endExternalRun).toHaveBeenCalled();
                });

                it('should clear the indicator when the delete fails', async () => {
                    // A failed delete that left the indicator up would report work that stopped.
                    folderService.deleteFolder = vi
                        .fn()
                        .mockReturnValue(throwError(() => new Error('nope')));
                    const endExternalRun = vi.spyOn(store, 'endExternalRun');

                    await component.getMenuItems(folderContextMenuWithEdit);
                    deleteItem()?.command?.({} as unknown as MenuItemCommandEvent);
                    (alertConfirmService.confirm as Mock).mock.lastCall[0].accept();

                    expect(endExternalRun).toHaveBeenCalled();
                });

                it('should not reload the drive when the delete fails', async () => {
                    folderService.deleteFolder = vi
                        .fn()
                        .mockReturnValue(throwError(() => new Error('nope')));
                    vi.spyOn(store, 'reloadContentDrive');

                    await component.getMenuItems(folderContextMenuWithEdit);
                    deleteItem()?.command?.({} as unknown as MenuItemCommandEvent);
                    (alertConfirmService.confirm as Mock).mock.lastCall[0].accept();

                    expect(store.reloadContentDrive).not.toHaveBeenCalled();
                });

                // The sidebar tree serves this menu too, so a user can right-click an *ancestor* of
                // the folder they are browsing. Reloading the current path would then reload a path
                // that no longer exists, leaving the grid empty and the breadcrumb pointing into a
                // deleted folder.
                describe('when the deleted folder contains the one being browsed', () => {
                    it('should move to the site root', async () => {
                        store.setPath(`${folderWithEdit.path}nested/`);
                        vi.spyOn(store, 'setPath');

                        await component.getMenuItems(folderContextMenuWithEdit);
                        deleteItem()?.command?.({} as unknown as MenuItemCommandEvent);
                        (alertConfirmService.confirm as Mock).mock.lastCall[0].accept();

                        expect(store.setPath).toHaveBeenCalledWith('/');
                    });

                    it('should move to the site root when browsing the deleted folder itself', async () => {
                        store.setPath(folderWithEdit.path);
                        vi.spyOn(store, 'setPath');

                        await component.getMenuItems(folderContextMenuWithEdit);
                        deleteItem()?.command?.({} as unknown as MenuItemCommandEvent);
                        (alertConfirmService.confirm as Mock).mock.lastCall[0].accept();

                        expect(store.setPath).toHaveBeenCalledWith('/');
                    });

                    // A sibling or a child of the browsed folder leaves the current path valid, so
                    // moving would throw the user out of where they were working for no reason.
                    it('should stay put when the deleted folder is elsewhere', async () => {
                        store.setPath('/somewhere-else/');
                        vi.spyOn(store, 'setPath');

                        await component.getMenuItems(folderContextMenuWithEdit);
                        deleteItem()?.command?.({} as unknown as MenuItemCommandEvent);
                        (alertConfirmService.confirm as Mock).mock.lastCall[0].accept();

                        expect(store.setPath).not.toHaveBeenCalled();
                    });
                });

                // The two cases above assert only what does *not* happen, so dropping the
                // `handle(error)` call entirely would keep them green while the delete failed in
                // total silence. This is the AC clause that says a failure reaches the user.
                it('should surface a failed delete through the HTTP error handler', async () => {
                    folderService.deleteFolder = vi
                        .fn()
                        .mockReturnValue(throwError(() => new Error('nope')));

                    await component.getMenuItems(folderContextMenuWithEdit);
                    deleteItem()?.command?.({} as unknown as MenuItemCommandEvent);
                    (alertConfirmService.confirm as Mock).mock.lastCall[0].accept();

                    expect(
                        spectator.inject(DotHttpErrorManagerService, true).handle
                    ).toHaveBeenCalled();
                });
            });

            /**
             * Duplicate for one folder (#37062 US3). The same run as the Action Center's, submitted
             * as a batch of one, so its outcome is reported the same way.
             */
            describe('duplicate', () => {
                const DUPLICATE = 'content-drive.action-center.duplicate';

                const readable: DotContentDriveFolder = {
                    ...mockFolder,
                    permissions: [PERMISSIONS_TYPE.READ]
                };

                const rightClick = (folder: DotContentDriveFolder) =>
                    component.getMenuItems({
                        triggeredEvent: mockEvent,
                        contentlet: folder,
                        showAddToBundle: false
                    });

                const duplicateItem = () =>
                    component.$items().find((item) => item.label === DUPLICATE);

                beforeEach(() => {
                    // Paths are site-qualified, so the browsed site has to be a real one.
                    store.initContentDrive({
                        currentSite: { hostname: 'demo.dotcms.com' } as never,
                        path: '/',
                        filters: {},
                        isTreeExpanded: true
                    });
                    component.$memoizedMenuItems.set({});
                });

                it('should show Duplicate when the folder can be read and the author can add here', async () => {
                    await rightClick(readable);

                    expect(duplicateItem()).toBeDefined();
                });

                it('should not show Duplicate when the folder cannot be read', async () => {
                    await rightClick({ ...mockFolder, permissions: [PERMISSIONS_TYPE.EDIT] });

                    expect(duplicateItem()).toBeUndefined();
                });

                it('should not show Duplicate when the author cannot add folders where they are browsing', async () => {
                    // Every duplicate lands in that folder, so every one would be refused (FR-005).
                    patchState(store as never, { siteCanAddChildren: false } as never);

                    await rightClick(readable);

                    expect(duplicateItem()).toBeUndefined();
                });

                it('should drop Duplicate from a cached menu once the browsed folder refuses new children', async () => {
                    // Decided when the menu is built, and the menu is cached per folder, so a menu
                    // cached before the answer changed would go on offering a duplicate the server
                    // then refuses.
                    await rightClick(readable);
                    expect(duplicateItem()).toBeDefined();

                    // Through a node the tree really holds: the store keeps the selection in step
                    // with the tree, and replaces a node the tree does not own with the one it does.
                    const browsed = {
                        key: 'site-root',
                        label: '',
                        data: { path: '', type: 'folder', permissions: [PERMISSIONS_TYPE.READ] }
                    };
                    patchState(
                        store as never,
                        { folders: [browsed], selectedNode: browsed } as never
                    );
                    spectator.flushEffects();

                    await rightClick(readable);

                    expect(duplicateItem()).toBeUndefined();
                });

                it('should refuse with an error instead of submitting when no site is resolved', async () => {
                    vi.spyOn(store, 'executeDuplicate');

                    await rightClick(readable);
                    patchState(store as never, { currentSite: undefined } as never);
                    duplicateItem()?.command?.({} as unknown as MenuItemCommandEvent);

                    expect(store.executeDuplicate).not.toHaveBeenCalled();
                    expect(messageService.add).toHaveBeenCalledWith(
                        expect.objectContaining({
                            severity: 'error',
                            detail: 'content-drive.dialog.duplicate-folder.no-site'
                        })
                    );
                });

                it('should show Duplicate in All site content, even when the site root refuses new children', async () => {
                    // The listing spans every folder, so each duplicate lands in its own parent
                    // rather than the site root, and there is no single folder to gate against
                    // (US6 acceptance scenario 4). The server refuses per folder.
                    store.initContentDrive({
                        currentSite: { hostname: 'demo.dotcms.com' } as never,
                        path: undefined,
                        filters: {},
                        isTreeExpanded: true
                    });
                    patchState(store as never, { siteCanAddChildren: false } as never);
                    component.$memoizedMenuItems.set({});

                    await rightClick(readable);

                    expect(duplicateItem()).toBeDefined();
                });

                it('should not show Duplicate when the folder carries no permissions at all', async () => {
                    await rightClick({ ...mockFolder, permissions: undefined } as never);

                    expect(duplicateItem()).toBeUndefined();
                });

                it("should submit that one folder's site-qualified path", async () => {
                    vi.spyOn(store, 'executeDuplicate');

                    await rightClick(readable);
                    duplicateItem()?.command?.({} as unknown as MenuItemCommandEvent);

                    expect(store.executeDuplicate).toHaveBeenCalledWith(expect.any(String), [
                        '//demo.dotcms.com/documents/'
                    ]);
                });

                it('should run straight away, without asking for confirmation', async () => {
                    // Nothing is overwritten or removed: the duplicate lands beside the original.
                    const alertConfirmService = spectator.inject(DotAlertConfirmService);
                    vi.spyOn(store, 'executeDuplicate');

                    await rightClick(readable);
                    duplicateItem()?.command?.({} as unknown as MenuItemCommandEvent);

                    // The command ran: a missing item would make the assertion below pass on its own.
                    expect(store.executeDuplicate).toHaveBeenCalled();
                    expect(alertConfirmService.confirm).not.toHaveBeenCalled();
                });

                it('should not announce a start the server can still refuse, as the bulk action does not', async () => {
                    // The status indicator reports the run until it ends, and a refusal ends it.
                    vi.spyOn(store, 'executeDuplicate');

                    await rightClick(readable);
                    duplicateItem()?.command?.({} as unknown as MenuItemCommandEvent);

                    // The command ran: a missing item would make the assertion below pass on its own.
                    expect(store.executeDuplicate).toHaveBeenCalled();
                    expect(messageService.add).not.toHaveBeenCalled();
                });

                it('should sit right after Folder Settings', async () => {
                    await rightClick({
                        ...mockFolder,
                        permissions: [PERMISSIONS_TYPE.READ, PERMISSIONS_TYPE.EDIT]
                    });

                    expect(labels(component.$items())).toEqual([
                        'content-drive.context-menu.actions',
                        'content-drive.context-menu.edit-folder',
                        DUPLICATE
                    ]);
                });
            });

            describe('item order', () => {
                it('should order settings, permissions, then the push group', async () => {
                    pushPublishEnvironments = [{ id: 'env-1', name: 'Production' }];
                    store.loadPushPublishEnvironments();
                    component.$memoizedMenuItems.set({});

                    await component.getMenuItems({
                        triggeredEvent: mockEvent,
                        contentlet: {
                            ...mockFolder,
                            permissions: [
                                PERMISSIONS_TYPE.EDIT,
                                PERMISSIONS_TYPE.EDIT_PERMISSIONS,
                                PERMISSIONS_TYPE.PUBLISH
                            ]
                        },
                        showAddToBundle: false
                    });

                    expect(labels(component.$items())).toEqual([
                        'content-drive.context-menu.actions',
                        'content-drive.context-menu.edit-folder',
                        'Edit-Permissions',
                        'contenttypes.content.push_publish',
                        'contenttypes.content.add_to_bundle',
                        'content-drive.context-menu.push-history',
                        // Delete is held apart, the same way the destructive workflow actions are.
                        SEPARATOR,
                        'content-drive.context-menu.delete-folder'
                    ]);
                });
            });
        });

        describe('lock/unlock functionality', () => {
            const mockEvent = new MouseEvent('contextmenu');

            it('should show lock action when content is unlocked and can be locked', async () => {
                dotContentletService.canLock.mockReturnValue(of(createMockCanLock(true, false)));

                await component.getMenuItems({
                    triggeredEvent: mockEvent,
                    contentlet: mockContentlet,
                    showAddToBundle: false
                });

                const items = component.$items();
                const lockItem = items.find(
                    (item) => item.label === 'content-drive.context-menu.lock'
                );

                expect(lockItem).toBeDefined();
            });

            it('should show unlock action when content is locked and can be unlocked', async () => {
                dotContentletService.canLock.mockReturnValue(of(createMockCanLock(true, true)));

                await component.getMenuItems({
                    triggeredEvent: mockEvent,
                    contentlet: mockContentlet,
                    showAddToBundle: false
                });

                const items = component.$items();
                const unlockItem = items.find(
                    (item) => item.label === 'content-drive.context-menu.unlock'
                );

                expect(unlockItem).toBeDefined();
            });

            it('should not show lock/unlock action when content cannot be locked', async () => {
                dotContentletService.canLock.mockReturnValue(of(createMockCanLock(false, false)));

                await component.getMenuItems({
                    triggeredEvent: mockEvent,
                    contentlet: mockContentlet,
                    showAddToBundle: false
                });

                const items = component.$items();
                const lockItem = items.find(
                    (item) =>
                        item.label === 'content-drive.context-menu.lock' ||
                        item.label === 'content-drive.context-menu.unlock'
                );

                expect(lockItem).toBeUndefined();
                // Both captions + Edit + Push Publish + Add to Bundle + separator + 3, no lock
                expect(items).toHaveLength(9);
            });

            it('should call lockContent when lock action is triggered on unlocked content', async () => {
                dotContentletService.canLock.mockReturnValue(of(createMockCanLock(true, false)));
                dotContentletService.lockContent.mockReturnValue(of(mockContentlet));

                await component.getMenuItems({
                    triggeredEvent: mockEvent,
                    contentlet: mockContentlet,
                    showAddToBundle: false
                });

                const items = component.$items();
                const lockItem = items.find(
                    (item) => item.label === 'content-drive.context-menu.lock'
                );

                lockItem?.command?.({} as unknown as MenuItemCommandEvent);

                expect(dotContentletService.lockContent).toHaveBeenCalledWith(mockContentlet.inode);
            });

            it('should call unlockContent when unlock action is triggered on locked content', async () => {
                dotContentletService.canLock.mockReturnValue(of(createMockCanLock(true, true)));
                dotContentletService.unlockContent.mockReturnValue(of(mockContentlet));

                await component.getMenuItems({
                    triggeredEvent: mockEvent,
                    contentlet: mockContentlet,
                    showAddToBundle: false
                });

                const items = component.$items();
                const unlockItem = items.find(
                    (item) => item.label === 'content-drive.context-menu.unlock'
                );

                unlockItem?.command?.({} as unknown as MenuItemCommandEvent);

                expect(dotContentletService.unlockContent).toHaveBeenCalledWith(
                    mockContentlet.inode
                );
            });

            it('should not announce a lock the listing already shows', async () => {
                vi.useFakeTimers();
                dotContentletService.canLock.mockReturnValue(of(createMockCanLock(true, false)));
                dotContentletService.lockContent.mockReturnValue(of(mockContentlet));

                await component.getMenuItems({
                    triggeredEvent: mockEvent,
                    contentlet: mockContentlet,
                    showAddToBundle: false
                });

                const items = component.$items();
                const lockItem = items.find(
                    (item) => item.label === 'content-drive.context-menu.lock'
                );

                lockItem?.command?.({} as unknown as MenuItemCommandEvent);

                vi.advanceTimersByTime(0);

                expect(messageService.add).not.toHaveBeenCalledWith(
                    expect.objectContaining({ severity: 'success' })
                );

                vi.useRealTimers();
            });

            it('should not announce an unlock the listing already shows', async () => {
                vi.useFakeTimers();
                dotContentletService.canLock.mockReturnValue(of(createMockCanLock(true, true)));
                dotContentletService.unlockContent.mockReturnValue(of(mockContentlet));

                await component.getMenuItems({
                    triggeredEvent: mockEvent,
                    contentlet: mockContentlet,
                    showAddToBundle: false
                });

                const items = component.$items();
                const unlockItem = items.find(
                    (item) => item.label === 'content-drive.context-menu.unlock'
                );

                unlockItem?.command?.({} as unknown as MenuItemCommandEvent);

                vi.advanceTimersByTime(0);

                expect(messageService.add).not.toHaveBeenCalledWith(
                    expect.objectContaining({ severity: 'success' })
                );

                vi.useRealTimers();
            });
        });

        describe('push publish for contentlets', () => {
            let pushPublishDialogService: SpyObject<DotPushPublishDialogService>;

            const pushPublishItem = () =>
                component
                    .$items()
                    .find(
                        (item) =>
                            item.label?.includes('push_publish') ||
                            item.label?.includes('push-publish')
                    );

            beforeEach(() => {
                pushPublishDialogService = spectator.inject(DotPushPublishDialogService);
                component.$memoizedMenuItems.set({});
            });

            it('should offer Push Publish for a contentlet', async () => {
                await component.getMenuItems(mockContextMenuData);

                expect(pushPublishItem()).toBeDefined();
            });

            it('should open the push publish dialog with the contentlet identifier', async () => {
                pushPublishEnvironments = [{ id: 'env-1', name: 'Production' }];
                store.loadPushPublishEnvironments();

                await component.getMenuItems(mockContextMenuData);
                pushPublishItem()?.command?.({} as unknown as MenuItemCommandEvent);

                expect(pushPublishDialogService.open).toHaveBeenCalledWith(
                    expect.objectContaining({
                        assetIdentifier: mockContentlet.identifier,
                        title: 'contenttypes.content.push_publish'
                    })
                );
            });

            it('should disable the item with a tooltip when no environment is reachable', async () => {
                await component.getMenuItems(mockContextMenuData);

                expect(pushPublishItem()?.disabled).toBe(true);
                expect(pushPublishItem()?.label).toBe(
                    'content-drive.context-menu.push-publish.no-environment'
                );
            });
        });
    });

    describe('menu cache invalidation', () => {
        it('should drop the memo when reloaded rows arrive, even with no LOADING in between', () => {
            // Regression: the memo was only cleared by a LOADING status. A reload that settles an
            // action is now quiet — it never sets LOADING — so the cache survived it and the menu
            // kept offering the workflow actions for the step the item was on *before* the action.
            //
            // Keying by inode does not save it: publishing does not change the working inode, so
            // the same key comes back pointing at a stale menu.
            spectator.detectChanges();
            component.$memoizedMenuItems.set({ 'test-inode': [] });

            // A quiet reload delivers rows with no status change at all.
            patchState(store, { items: [mockContentlet as DotContentDriveItem] });
            spectator.detectChanges();

            expect(component.$memoizedMenuItems()).toEqual({});
        });
    });

    describe('statusEffect', () => {
        it('should not clear memoized items when status is not loading', () => {
            const memoizedItems = { 'test-inode': [] };
            component.$memoizedMenuItems.set(memoizedItems);
            // store.status.set(DotContentDriveStatus.LOADED);
            store.setStatus(DotContentDriveStatus.LOADED);

            spectator.detectComponentChanges();

            expect(component.$memoizedMenuItems()).toEqual(memoizedItems);
        });

        it('should clear memoized items when status is loading', async () => {
            component.$memoizedMenuItems.set({ 'test-inode': [] });
            store.setStatus(DotContentDriveStatus.LOADED);

            spectator.detectChanges();

            store.setStatus(DotContentDriveStatus.LOADING);

            spectator.detectChanges();

            expect(component.$memoizedMenuItems()).toEqual({});
        });
    });

    describe('rightClickEffect', () => {
        // The menu reads the selection while it is built; only a new right-click may rebuild it,
        // or a selection change restarts the pending one under the same trigger.
        it('should not rebuild the menu when the selection changes', () => {
            const pending = new Subject<typeof mockWorkflowActions>();
            workflowsActionsService.getByInode.mockReturnValueOnce(pending);
            dotContentletService.canLock.mockReturnValueOnce(of(createMockCanLock(true, false)));
            const getMenuItems = vi.spyOn(component, 'getMenuItems');

            store.patchContextMenu({
                contentlet: mockContentlet,
                triggeredEvent: new MouseEvent('contextmenu'),
                showAddToBundle: false
            });
            spectator.detectChanges();

            store.setSelectedItems([mockContentlet]);
            spectator.detectChanges();

            expect(getMenuItems).toHaveBeenCalledTimes(1);
        });
    });

    describe('closeOnContextMenuReset', () => {
        it('should hide context menu when contentlet is null and menu is visible', () => {
            const mockContextMenu = {
                hide: vi.fn(),
                visible: vi.fn().mockReturnValue(true)
            } as unknown as ContextMenu;

            vi.spyOn(component, 'contextMenu').mockReturnValue(mockContextMenu);

            store.patchContextMenu({
                contentlet: null,
                triggeredEvent: null,
                showAddToBundle: false
            });

            spectator.detectChanges();

            expect(mockContextMenu.hide).toHaveBeenCalled();
        });

        // Scrolling or dragging resets the listing's menu while a right-click is still being
        // answered; the late answer must not reopen what was dismissed.
        it('should drop a pending answer once the listing dismisses the menu', async () => {
            const mockContextMenu = {
                show: vi.fn(),
                hide: vi.fn(),
                visible: vi.fn().mockReturnValue(false)
            } as unknown as ContextMenu;
            vi.spyOn(component, 'contextMenu').mockReturnValue(mockContextMenu);
            dotContentletService.canLock.mockReturnValueOnce(of(createMockCanLock(true, false)));
            const pending = new Subject<typeof mockWorkflowActions>();
            workflowsActionsService.getByInode.mockReturnValueOnce(pending);

            const answer = component.getMenuItems({
                triggeredEvent: new MouseEvent('contextmenu'),
                contentlet: mockContentlet,
                showAddToBundle: false
            });
            store.patchContextMenu({
                contentlet: null,
                triggeredEvent: null,
                showAddToBundle: false
            });
            spectator.detectChanges();
            // Let the menu reach its second request before answering it.
            await new Promise((resolve) => setTimeout(resolve));

            pending.next(mockWorkflowActions);
            pending.complete();
            await answer;

            expect(mockContextMenu.show).not.toHaveBeenCalled();
        });

        it('should not hide context menu when contentlet is null and menu is not visible', () => {
            const mockContextMenu = {
                hide: vi.fn(),
                visible: vi.fn().mockReturnValue(false)
            } as unknown as ContextMenu;

            vi.spyOn(component, 'contextMenu').mockReturnValue(mockContextMenu);

            store.patchContextMenu({
                contentlet: null,
                triggeredEvent: null,
                showAddToBundle: false
            });

            spectator.detectChanges();

            expect(mockContextMenu.hide).not.toHaveBeenCalled();
        });

        it('should not hide context menu when contentlet exists', () => {
            const mockContextMenu = {
                hide: vi.fn(),
                visible: vi.fn().mockReturnValue(true)
            } as unknown as ContextMenu;

            vi.spyOn(component, 'contextMenu').mockReturnValue(mockContextMenu);

            store.patchContextMenu({
                contentlet: mockContentlet,
                triggeredEvent: null,
                showAddToBundle: false
            });

            spectator.detectChanges();

            expect(mockContextMenu.hide).not.toHaveBeenCalled();
        });
    });

    describe('wizard', () => {
        const mockEvent = new MouseEvent('contextmenu');
        it('should open the wizard', async () => {
            await component.getMenuItems({
                triggeredEvent: mockEvent,
                contentlet: mockContentlet,
                showAddToBundle: false
            });

            const items = component.$items();

            // Assign Workflow (now at index 2 because of lock/unlock at index 1)
            invoke(items, 'Assign Workflow');

            expect(dotWizardService.open).toHaveBeenCalled();
        });

        it('should fire the workflow action after the wizard is closed', async () => {
            await component.getMenuItems({
                triggeredEvent: mockEvent,
                contentlet: mockContentlet,
                showAddToBundle: false
            });

            const items = component.$items();

            // Assign Workflow (now at index 2 because of lock/unlock at index 1)
            invoke(items, 'Assign Workflow');

            dotWizardService.open.mockReturnValue(of({}));

            expect(workflowsActionsFireService.fireTo).toHaveBeenCalled();
        });
    });

    describe('workflow actions', () => {
        const mockEvent = new MouseEvent('contextmenu');

        it('should execute workflow action without wizard when action has no inputs', async () => {
            const mockWorkflowWithoutInputs = [
                {
                    ...mockWorkflowActions[1], // "Save" action
                    actionInputs: []
                }
            ];

            workflowsActionsService.getByInode.mockReturnValue(of(mockWorkflowWithoutInputs));

            await component.getMenuItems({
                triggeredEvent: mockEvent,
                contentlet: mockContentlet,
                showAddToBundle: false
            });

            const items = component.$items();
            invoke(items, 'Save');

            expect(dotWizardService.open).not.toHaveBeenCalled();
            expect(workflowsActionsFireService.fireTo).toHaveBeenCalledWith({
                actionId: mockWorkflowWithoutInputs[0].id,
                inode: mockContentlet.inode,
                data: undefined
            });
        });

        it('should not announce a workflow action the listing already shows', async () => {
            vi.useFakeTimers();
            const mockWorkflowWithoutInputs = [
                {
                    ...mockWorkflowActions[1],
                    actionInputs: []
                }
            ];

            workflowsActionsService.getByInode.mockReturnValue(of(mockWorkflowWithoutInputs));
            workflowsActionsFireService.fireTo.mockReturnValue(of(mockContentlet));

            await component.getMenuItems({
                triggeredEvent: mockEvent,
                contentlet: mockContentlet,
                showAddToBundle: false
            });

            const items = component.$items();
            invoke(items, 'Save');

            vi.advanceTimersByTime(0);

            expect(messageService.add).not.toHaveBeenCalledWith(
                expect.objectContaining({ severity: 'success' })
            );

            vi.useRealTimers();
        });

        it('should show error message when workflow action fails', async () => {
            vi.useFakeTimers();
            const mockWorkflowWithoutInputs = [
                {
                    ...mockWorkflowActions[1],
                    actionInputs: []
                }
            ];
            const mockError = new Error('Workflow action failed');

            workflowsActionsService.getByInode.mockReturnValue(of(mockWorkflowWithoutInputs));
            workflowsActionsFireService.fireTo.mockReturnValue(throwError(() => mockError));

            await component.getMenuItems({
                triggeredEvent: mockEvent,
                contentlet: mockContentlet,
                showAddToBundle: false
            });

            const items = component.$items();
            invoke(items, 'Save');

            vi.advanceTimersByTime(0);

            expect(messageService.add).toHaveBeenCalledWith({
                severity: 'error',
                summary: 'content-drive.toast.workflow-error',
                detail: 'content-drive.toast.workflow-error-detail',
                life: 4500
            });
            expect(dotMessageService.get).toHaveBeenCalledWith(
                'content-drive.toast.workflow-error-detail',
                'Save',
                mockContentlet.title
            );

            vi.useRealTimers();
        });

        it('should leave the listing status untouched when a workflow action fails', async () => {
            vi.useFakeTimers();
            const statusBefore = store.status();
            const mockWorkflowWithoutInputs = [
                {
                    ...mockWorkflowActions[1],
                    actionInputs: []
                }
            ];
            const mockError = new Error('Workflow action failed');

            workflowsActionsService.getByInode.mockReturnValue(of(mockWorkflowWithoutInputs));
            workflowsActionsFireService.fireTo.mockReturnValue(throwError(() => mockError));

            await component.getMenuItems({
                triggeredEvent: mockEvent,
                contentlet: mockContentlet,
                showAddToBundle: false
            });

            const items = component.$items();
            invoke(items, 'Save');

            vi.advanceTimersByTime(0);

            // It used to set LOADED here only to undo the LOADING it had set itself. Now that the run
            // reports on the toolbar indicator, the listing's status is not this component's
            // business at all, and writing either value would be reaching into an unrelated concern.
            expect(store.status()).toBe(statusBefore);

            vi.useRealTimers();
        });

        it('should reload content drive when workflow action succeeds', async () => {
            vi.useFakeTimers();
            const mockWorkflowWithoutInputs = [
                {
                    ...mockWorkflowActions[1],
                    actionInputs: []
                }
            ];
            const reloadSpy = vi.spyOn(store, 'reloadContentDrive');

            workflowsActionsService.getByInode.mockReturnValue(of(mockWorkflowWithoutInputs));
            workflowsActionsFireService.fireTo.mockReturnValue(of(mockContentlet));

            await component.getMenuItems({
                triggeredEvent: mockEvent,
                contentlet: mockContentlet,
                showAddToBundle: false
            });

            const items = component.$items();
            invoke(items, 'Save');

            vi.advanceTimersByTime(0);

            expect(reloadSpy).toHaveBeenCalled();

            vi.useRealTimers();
        });

        it('should set status to LOADING when workflow action is triggered', async () => {
            const mockWorkflowWithoutInputs = [
                {
                    ...mockWorkflowActions[1],
                    actionInputs: []
                }
            ];

            workflowsActionsService.getByInode.mockReturnValue(of(mockWorkflowWithoutInputs));
            workflowsActionsFireService.fireTo.mockReturnValue(of(mockContentlet));

            await component.getMenuItems({
                triggeredEvent: mockEvent,
                contentlet: mockContentlet,
                showAddToBundle: false
            });

            const items = component.$items();
            invoke(items, 'Save');

            expect(store.status()).toBe(DotContentDriveStatus.LOADING);
        });
    });

    describe('in-flight reporting (FR-007, FR-009)', () => {
        const mockEvent = new MouseEvent('contextmenu');

        const fireSaveAction = async () => {
            workflowsActionsService.getByInode.mockReturnValue(
                of([{ ...mockWorkflowActions[1], actionInputs: [] }])
            );

            await component.getMenuItems({
                triggeredEvent: mockEvent,
                contentlet: mockContentlet,
                showAddToBundle: false
            });

            invoke(component.$items(), 'Save');
            vi.advanceTimersByTime(0);
        };

        it('should not blank the listing while a workflow action runs', async () => {
            vi.useFakeTimers();
            const setStatus = vi.spyOn(store, 'setStatus');

            await fireSaveAction();

            // The listing's loading state means "the listing is being fetched" and nothing else
            // (FR-009). Using it to report a one-row action hid the very row the author acted on,
            // and was indistinguishable from an ordinary page load.
            expect(setStatus).not.toHaveBeenCalledWith(DotContentDriveStatus.LOADING);

            vi.useRealTimers();
        });

        it('should clear the indicator once the run settles', async () => {
            vi.useFakeTimers();
            const endExternalRun = vi.spyOn(store, 'endExternalRun');

            await fireSaveAction();

            expect(endExternalRun).toHaveBeenCalled();

            vi.useRealTimers();
        });

        it('should clear the indicator when the run fails', async () => {
            vi.useFakeTimers();
            workflowsActionsFireService.fireTo.mockReturnValue(throwError(() => new Error('boom')));
            const endExternalRun = vi.spyOn(store, 'endExternalRun');

            await fireSaveAction();

            // A failed run that left the indicator up would report work that is not happening.
            expect(endExternalRun).toHaveBeenCalled();

            vi.useRealTimers();
        });
    });

    describe('lock/unlock in-flight reporting', () => {
        const mockEvent = new MouseEvent('contextmenu');

        const fireLock = async (locked: boolean) => {
            dotContentletService.canLock.mockReturnValue(of(createMockCanLock(true, locked)));

            await component.getMenuItems({
                triggeredEvent: mockEvent,
                contentlet: mockContentlet,
                showAddToBundle: false
            });

            const label = locked
                ? 'content-drive.context-menu.unlock'
                : 'content-drive.context-menu.lock';

            component
                .$items()
                .find((item) => item.label === label)
                ?.command?.({} as unknown as MenuItemCommandEvent);

            vi.advanceTimersByTime(0);
        };

        it('should report an unlock the same way', async () => {
            vi.useFakeTimers();
            dotContentletService.unlockContent.mockReturnValue(NEVER);
            const startExternalRun = vi.spyOn(store, 'startExternalRun');

            await fireLock(true);

            expect(startExternalRun).toHaveBeenCalled();

            vi.useRealTimers();
        });

        it('should clear the indicator when a lock settles', async () => {
            vi.useFakeTimers();
            dotContentletService.lockContent.mockReturnValue(of(mockContentlet));
            const endExternalRun = vi.spyOn(store, 'endExternalRun');

            await fireLock(false);

            expect(endExternalRun).toHaveBeenCalled();

            vi.useRealTimers();
        });

        it('should reload quietly, since the row was already marked', async () => {
            // Reported from the running instance: the table blinked. The row marks appear, the lock
            // settles, and a loud reload then blanks the whole grid — a second load right after the
            // first. Nothing caught it because no test asserted *how* the reload was performed.
            vi.useFakeTimers();
            dotContentletService.lockContent.mockReturnValue(of(mockContentlet));
            const reload = vi.spyOn(store, 'reloadContentDrive');

            await fireLock(false);

            expect(reload).toHaveBeenCalledWith({ quiet: true });

            vi.useRealTimers();
        });

        it('should clear the indicator when a lock fails', async () => {
            vi.useFakeTimers();
            dotContentletService.lockContent.mockReturnValue(throwError(() => new Error('nope')));
            const endExternalRun = vi.spyOn(store, 'endExternalRun');

            await fireLock(false);

            expect(endExternalRun).toHaveBeenCalled();

            vi.useRealTimers();
        });
    });

    describe('lock/unlock error handling', () => {
        const mockEvent = new MouseEvent('contextmenu');

        it('should show error message when lock action fails', async () => {
            vi.useFakeTimers();
            const mockError = new Error('Lock failed');

            dotContentletService.canLock.mockReturnValue(of(createMockCanLock(true, false)));
            dotContentletService.lockContent.mockReturnValue(throwError(() => mockError));

            await component.getMenuItems({
                triggeredEvent: mockEvent,
                contentlet: mockContentlet,
                showAddToBundle: false
            });

            const items = component.$items();
            const lockItem = items.find((item) => item.label === 'content-drive.context-menu.lock');

            lockItem?.command?.({} as unknown as MenuItemCommandEvent);

            vi.advanceTimersByTime(0);

            expect(messageService.add).toHaveBeenCalledWith({
                severity: 'error',
                summary: 'content-drive.toast.lock-error',
                detail: 'content-drive.toast.lock-error-detail',
                life: 4500
            });
            // Asymmetry this closes: `lock-success` is "Locked {0}" while the failure said only
            // "The contentlet wasn't locked", leaving the author to work out which one.
            expect(dotMessageService.get).toHaveBeenCalledWith(
                'content-drive.toast.lock-error-detail',
                mockContentlet.title
            );

            vi.useRealTimers();
        });

        it('should show error message when unlock action fails', async () => {
            vi.useFakeTimers();
            const mockError = new Error('Unlock failed');

            dotContentletService.canLock.mockReturnValue(of(createMockCanLock(true, true)));
            dotContentletService.unlockContent.mockReturnValue(throwError(() => mockError));

            await component.getMenuItems({
                triggeredEvent: mockEvent,
                contentlet: mockContentlet,
                showAddToBundle: false
            });

            const items = component.$items();
            const unlockItem = items.find(
                (item) => item.label === 'content-drive.context-menu.unlock'
            );

            unlockItem?.command?.({} as unknown as MenuItemCommandEvent);

            vi.advanceTimersByTime(0);

            expect(messageService.add).toHaveBeenCalledWith({
                severity: 'error',
                summary: 'content-drive.toast.unlock-error',
                detail: 'content-drive.toast.unlock-error-detail',
                life: 4500
            });
            expect(dotMessageService.get).toHaveBeenCalledWith(
                'content-drive.toast.unlock-error-detail',
                mockContentlet.title
            );

            vi.useRealTimers();
        });

        it('should reload content drive when lock succeeds', async () => {
            vi.useFakeTimers();
            const reloadSpy = vi.spyOn(store, 'reloadContentDrive');

            dotContentletService.canLock.mockReturnValue(of(createMockCanLock(true, false)));
            dotContentletService.lockContent.mockReturnValue(of(mockContentlet));

            await component.getMenuItems({
                triggeredEvent: mockEvent,
                contentlet: mockContentlet,
                showAddToBundle: false
            });

            const items = component.$items();
            const lockItem = items.find((item) => item.label === 'content-drive.context-menu.lock');

            lockItem?.command?.({} as unknown as MenuItemCommandEvent);

            vi.advanceTimersByTime(0);

            expect(reloadSpy).toHaveBeenCalled();

            vi.useRealTimers();
        });

        it('should reload content drive when unlock succeeds', async () => {
            vi.useFakeTimers();
            const reloadSpy = vi.spyOn(store, 'reloadContentDrive');

            dotContentletService.canLock.mockReturnValue(of(createMockCanLock(true, true)));
            dotContentletService.unlockContent.mockReturnValue(of(mockContentlet));

            await component.getMenuItems({
                triggeredEvent: mockEvent,
                contentlet: mockContentlet,
                showAddToBundle: false
            });

            const items = component.$items();
            const unlockItem = items.find(
                (item) => item.label === 'content-drive.context-menu.unlock'
            );

            unlockItem?.command?.({} as unknown as MenuItemCommandEvent);

            vi.advanceTimersByTime(0);

            expect(reloadSpy).toHaveBeenCalled();

            vi.useRealTimers();
        });
    });
});
