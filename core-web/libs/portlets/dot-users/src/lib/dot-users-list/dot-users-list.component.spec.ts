import {
    byTestId,
    createComponentFactory,
    mockProvider,
    Spectator
} from '@openng/spectator/vitest';
import { of } from 'rxjs';
import { Mock, vi } from 'vitest';

import { formatDate } from '@angular/common';
import { signal } from '@angular/core';
import { ActivatedRoute } from '@angular/router';

import { DialogService } from 'primeng/dynamicdialog';

import { DotMessageService } from '@dotcms/data-access';
import { DotPushPublishDialogService } from '@dotcms/dotcms-js';
import { ComponentStatus } from '@dotcms/dotcms-models';
import { GlobalStore } from '@dotcms/store';
import { DIALOG_SIZE_TRANSITION } from '@dotcms/ui';
import { MockDotMessageService } from '@dotcms/utils-testing';

import {
    DotUsersDialogMaximizeIconComponent,
    DotUsersDialogMinimizeIconComponent
} from './components/dot-users-dialog-fullscreen-icon/dot-users-dialog-fullscreen-icon.component';
import { DotUsersListComponent } from './dot-users-list.component';
import { DotUsersListStore } from './store/dot-users-list.store';

import { DotUsersService } from '../services/dot-users.service';
import { createFakeUser } from '../testing/dot-user.mock';

const MOCK_USERS = [
    createFakeUser({
        userId: 'dotcms.org.1',
        id: 'dotcms.org.1',
        firstName: 'Admin',
        lastName: 'User',
        fullName: 'Admin User',
        name: 'Admin User',
        emailAddress: 'admin@dotcms.com',
        gravitar: 'abc',
        admin: true,
        frontendUser: true,
        lastLoginDate: 1717977600000,
        lastLoginIP: '10.0.0.1'
    }),
    createFakeUser({
        userId: 'dotcms.org.9',
        id: 'dotcms.org.9',
        firstName: 'Snow',
        lastName: 'User',
        fullName: 'Snow User',
        name: 'Snow User',
        emailAddress: 'snow@dotcms.com',
        gravitar: 'def',
        active: false,
        backendUser: false,
        frontendUser: true,
        hasConsoleAccess: false
    })
];

const MESSAGES = {
    'users.new': 'New',
    'users.delete': 'Delete',
    'users.cancel': 'Cancel',
    'users.close': 'Close',
    'users.inactive': 'Inactive',
    'users.search.placeholder': 'Search users',
    'users.access.backend': 'Back-end',
    'users.access.frontend': 'Front-end',
    'users.access.cms-admin': 'CMS Administrator',
    'users.table.header.user': 'User',
    'users.table.header.email': 'Email',
    'users.table.header.roles': 'Roles',
    'users.table.header.access': 'Access',
    'users.table.header.last-login': 'Last login',
    'users.empty.state.title': 'No users yet',
    'users.empty.state.description': 'Create a user to get started.',
    'users.create.header': 'Create User',
    'users.edit.header': 'Edit User',
    'users.confirm.delete.header': 'Delete users',
    'users.confirm.delete.message': 'Delete {0} users?',
    'users.selected.count': '{0} selected',
    'users.filter.role': 'Role',
    'users.filter.all-access': 'All access',
    'users.actions.more.aria': 'More actions',
    'users.actions.edit': 'Edit',
    'users.actions.push-publish': 'Push Publish',
    'users.actions.add-to-bundle': 'Add to Bundle',
    'contenttypes.content.push_publish': 'Remote Publish'
};

/**
 * Feeds the resolver-shaped `route.snapshot.data` the component reads on
 * construction. Tests that need to flip enterprise/env state override
 * `useValue` in their own `createComponent(...)` overrides block.
 */
function fakeRoute(
    isEnterprise = true,
    pushPublishEnvironments: Array<{ id: string; name: string }> = [
        { id: 'env-1', name: 'Production' }
    ]
): Partial<ActivatedRoute> {
    // Two-step cast: `ActivatedRouteSnapshot` has 15+ required fields
    // (url, params, queryParams, fragment, …) the component never reads
    // here, and strict-gate's TS check refuses the direct `as` cast
    // since 4.x. Going through `unknown` is the standard escape hatch
    // for "I really do only need `data` on this mock, trust me."
    return {
        snapshot: {
            data: { isEnterprise, pushPublishEnvironments }
        } as unknown as ActivatedRoute['snapshot']
    };
}

describe('DotUsersListComponent', () => {
    let spectator: Spectator<DotUsersListComponent>;

    // Mock window.matchMedia for PrimeNG components that query it
    beforeAll(() => {
        Object.defineProperty(window, 'matchMedia', {
            writable: true,
            value: vi.fn().mockImplementation((query) => ({
                matches: false,
                media: query,
                onchange: null,
                addListener: vi.fn(),
                removeListener: vi.fn(),
                addEventListener: vi.fn(),
                removeEventListener: vi.fn(),
                dispatchEvent: vi.fn()
            }))
        });
    });

    const createComponent = createComponentFactory({
        component: DotUsersListComponent,
        detectChanges: false,
        componentProviders: [
            mockProvider(DotUsersListStore, {
                users: vi.fn().mockReturnValue(MOCK_USERS),
                userRoles: vi.fn().mockReturnValue({}),
                selectedUsers: vi.fn().mockReturnValue([]),
                filter: vi.fn().mockReturnValue(''),
                roleFilter: vi.fn().mockReturnValue(''),
                statusFilter: vi.fn().mockReturnValue(''),
                setStatusFilter: vi.fn(),
                canFilterByRole: vi.fn().mockReturnValue(true),
                page: vi.fn().mockReturnValue(1),
                rows: vi.fn().mockReturnValue(20),
                totalRecords: vi.fn().mockReturnValue(2),
                sortField: vi.fn().mockReturnValue('lastLoginDate'),
                sortOrder: vi.fn().mockReturnValue('DESC'),
                status: vi.fn().mockReturnValue(ComponentStatus.LOADED),
                setFilter: vi.fn(),
                setRoleFilter: vi.fn(),
                applyLazyLoad: vi.fn(),
                setSelectedUsers: vi.fn(),
                deleteSelectedUsers: vi.fn(),
                loadUsers: vi.fn()
            }),
            mockProvider(DialogService, {
                open: vi.fn().mockReturnValue({ onClose: { pipe: () => ({ subscribe: vi.fn() }) } })
            })
        ],
        providers: [
            // The Status chip reads the logged user; null keeps it hidden
            mockProvider(GlobalStore, { loggedUser: signal(null) }),
            {
                provide: DotMessageService,
                useValue: new MockDotMessageService(MESSAGES)
            },
            {
                provide: ActivatedRoute,
                useValue: fakeRoute()
            },
            mockProvider(DotPushPublishDialogService, {
                open: vi.fn()
            }),
            mockProvider(DotUsersService, {
                getUsersPaginated: vi.fn().mockReturnValue(
                    of({
                        entity: [],
                        errors: [],
                        messages: [],
                        permissions: [],
                        i18nMessagesMap: {},
                        pagination: { currentPage: 1, perPage: 10, totalEntries: 0 }
                    })
                )
            })
        ]
    });

    beforeEach(() => {
        spectator = createComponent();
        spectator.detectChanges();
    });

    it('should render the search input', () => {
        expect(spectator.query(byTestId('users-search-input'))).toBeTruthy();
    });

    it('should show the New button expanded and the selection actions collapsed when nothing is selected', () => {
        const newWrapper = spectator.query(byTestId('users-new-btn-wrapper'));
        const selectionWrapper = spectator.query(byTestId('users-selection-toolbar'));

        expect(newWrapper?.className).toContain('opacity-100');
        expect(newWrapper?.className).toContain('max-w-40');
        expect(newWrapper?.className).toContain('max-h-12');

        // Selection actions stay in the DOM for the exit animation but
        // both `max-w` AND `max-h` collapse to zero so the invisible
        // buttons don't inflate the row height like they did before.
        expect(selectionWrapper?.className).toContain('opacity-0');
        expect(selectionWrapper?.className).toContain('max-w-0');
        expect(selectionWrapper?.className).toContain('max-h-0');
        expect(selectionWrapper?.className).toContain('pointer-events-none');
    });

    it('should flip the visible/hidden pair when a selection is active', () => {
        const store = spectator.inject(DotUsersListStore, true);
        (store.selectedUsers as Mock).mockReturnValue([MOCK_USERS[0]]);
        spectator.detectChanges();

        const newWrapper = spectator.query(byTestId('users-new-btn-wrapper'));
        const selectionWrapper = spectator.query(byTestId('users-selection-toolbar'));

        expect(selectionWrapper?.className).toContain('opacity-100');
        expect(selectionWrapper?.className).toContain('max-h-12');
        expect(newWrapper?.className).toContain('opacity-0');
        expect(newWrapper?.className).toContain('max-h-0');
        expect(newWrapper?.className).toContain('pointer-events-none');

        // Mocks live at the factory level, so mutations persist across sibling
        // tests. Reset before yielding so the next "no selection" test starts
        // fresh instead of inheriting our non-empty selection.
        (store.selectedUsers as Mock).mockReturnValue([]);
    });

    it('should reveal the selection actions and count when there is a selection', () => {
        const store = spectator.inject(DotUsersListStore, true);
        (store.selectedUsers as Mock).mockReturnValue([MOCK_USERS[0], MOCK_USERS[1]]);
        spectator.detectChanges();

        const countLabel = spectator.query(byTestId('users-selected-count'));

        expect(countLabel?.textContent?.trim()).toBe('2 selected');
        expect(spectator.query(byTestId('users-delete-btn'))).toBeTruthy();
    });

    it('should render an Inactive chip only for inactive users', () => {
        const chips = spectator.queryAll(byTestId('users-inactive-chip'));

        expect(chips.length).toBe(1);
    });

    it('should render Back-end chip when user is a backend user', () => {
        expect(spectator.queryAll(byTestId('users-access-backend-chip')).length).toBe(1);
    });

    it('should render Front-end chip when user is a frontend user', () => {
        expect(spectator.queryAll(byTestId('users-access-frontend-chip')).length).toBe(2);
    });

    it('should render CMS Administrator chip only for CMS Administrators', () => {
        const chips = spectator.queryAll(byTestId('users-access-cms-admin-chip'));

        expect(chips.length).toBe(1);
        expect(chips[0].textContent).toContain('CMS Administrator');
    });

    it('should render a trailing more button on every visible row when enterprise', () => {
        const buttons = spectator.queryAll(byTestId('users-row-more-btn'));

        expect(buttons.length).toBe(MOCK_USERS.length);
    });

    it('should render the more button hover-hidden by default', () => {
        const btn = spectator.query(byTestId('users-row-more-btn'));

        // Row-level `group` + `group-hover:opacity-100` reveal the button on
        // hover (and focus-within for keyboard). At rest it stays opacity-0.
        expect(btn?.className).toContain('opacity-0');
        expect(btn?.className).toContain('group-hover:opacity-100');
    });

    it('should show the date and time of the last login', () => {
        const cell = spectator.query(byTestId('users-cell-last-login'));

        // Expected value goes through the same formatter the template's
        // `date` pipe uses, so the assertion holds in any CI timezone.
        expect(cell?.textContent?.trim()).toBe(
            formatDate(1717977600000, 'MM/dd/yyyy, h:mm a', 'en-US')
        );
        expect(cell?.className).toContain('whitespace-nowrap');
    });

    it('should open the user dialog maximizable and closable', () => {
        const dialogService = spectator.inject(DialogService, true);
        spectator.component.openCreateDialog();

        expect(dialogService.open).toHaveBeenCalledWith(
            expect.anything(),
            expect.objectContaining({
                width: 'min(95vw, 90rem)',
                height: 'min(92vh, 70rem)',
                maximizable: true,
                templates: {
                    maximizeicon: DotUsersDialogMaximizeIconComponent,
                    minimizeicon: DotUsersDialogMinimizeIconComponent
                },
                closable: true,
                closeOnEscape: true
            })
        );
    });

    it('should animate the dialog size when toggling full screen', () => {
        const dialogService = spectator.inject(DialogService, true);
        spectator.component.openCreateDialog();

        expect(dialogService.open).toHaveBeenCalledWith(
            expect.anything(),
            expect.objectContaining({ style: { transition: DIALOG_SIZE_TRANSITION } })
        );
    });

    it('should not animate the dialog size when the user prefers reduced motion', () => {
        const dialogService = spectator.inject(DialogService, true);
        vi.mocked(window.matchMedia).mockImplementationOnce(
            (query: string) =>
                ({
                    matches: query === '(prefers-reduced-motion: reduce)',
                    media: query
                }) as MediaQueryList
        );

        spectator.component.openCreateDialog();

        expect(dialogService.open).toHaveBeenCalledWith(
            expect.anything(),
            expect.objectContaining({ style: {} })
        );
    });

    it('should open the create dialog when openCreateDialog is called', () => {
        const dialogService = spectator.inject(DialogService, true);
        spectator.component.openCreateDialog();

        expect(dialogService.open).toHaveBeenCalled();
    });

    it('should open the edit dialog when a row is opened via openEditDialog', () => {
        const dialogService = spectator.inject(DialogService, true);
        spectator.component.openEditDialog(MOCK_USERS[0]);

        expect(dialogService.open).toHaveBeenCalledWith(
            expect.anything(),
            expect.objectContaining({ data: { user: MOCK_USERS[0] } })
        );
    });

    describe('row kebab menu', () => {
        it('should expose only Push Publish and Add to Bundle when enterprise', () => {
            const items = spectator.component['menuItemsFor'](MOCK_USERS[0]);
            const labels = items.filter((i) => i.label).map((i) => i.label);

            expect(labels).toEqual(['Push Publish', 'Add to Bundle']);
        });

        it('should not carry icons on the menu items', () => {
            const items = spectator.component['menuItemsFor'](MOCK_USERS[0]);

            expect(items.every((i) => i.icon === undefined)).toBe(true);
        });

        it('should hand PrimeNG the same MenuItem[] reference for the same user across CD ticks', () => {
            // Per Adrian's review on #37457: `[model]` reads on every
            // change-detection cycle, so returning a fresh array each
            // call allocates one per row per tick. The component now
            // caches per userId and invalidates only when the underlying
            // list refreshes.
            const first = spectator.component['menuItemsFor'](MOCK_USERS[0]);
            const second = spectator.component['menuItemsFor'](MOCK_USERS[0]);

            expect(second).toBe(first);
        });

        it('openRowPushPublish should send the user_<id> asset identifier', () => {
            const svc = spectator.inject(DotPushPublishDialogService, true);
            spectator.component.openRowPushPublish(MOCK_USERS[0]);

            expect(svc.open).toHaveBeenCalledWith(
                expect.objectContaining({
                    assetIdentifier: 'user_dotcms.org.1',
                    title: 'Remote Publish'
                })
            );
        });

        it('openRowAddToBundle should stage the user_<id> asset identifier', () => {
            spectator.component.openRowAddToBundle(MOCK_USERS[0]);

            expect(spectator.component['$addToBundleAssetId']()).toBe('user_dotcms.org.1');
        });
    });

    describe('bulk push publish + bundle', () => {
        beforeEach(() => {
            const store = spectator.inject(DotUsersListStore, true);
            (store.selectedUsers as Mock).mockReturnValue([MOCK_USERS[0], MOCK_USERS[1]]);
            spectator.detectChanges();
        });

        it('openBulkPushPublish should send a comma-joined user_<id> list', () => {
            const svc = spectator.inject(DotPushPublishDialogService, true);
            spectator.component.openBulkPushPublish();

            expect(svc.open).toHaveBeenCalledWith(
                expect.objectContaining({
                    assetIdentifier: 'user_dotcms.org.1,user_dotcms.org.9'
                })
            );
        });

        it('openBulkAddToBundle should stage the comma-joined selection', () => {
            spectator.component.openBulkAddToBundle();

            expect(spectator.component['$addToBundleAssetId']()).toBe(
                'user_dotcms.org.1,user_dotcms.org.9'
            );
        });

        it('should render both bulk action buttons in the selection toolbar', () => {
            expect(spectator.query(byTestId('users-bulk-push-publish-btn'))).toBeTruthy();
            expect(spectator.query(byTestId('users-bulk-add-to-bundle-btn'))).toBeTruthy();
        });
    });

    describe('bulk delete', () => {
        const REPLACEMENT = createFakeUser({
            ...MOCK_USERS[0],
            userId: 'dotcms.org.42',
            id: 'dotcms.org.42',
            emailAddress: 'ops@dotcms.com'
        });

        it('confirmDelete should open the bulk delete dialog and reset the replacement', () => {
            spectator.component['$bulkReplacementUser'].set(REPLACEMENT);

            spectator.component.confirmDelete();

            expect(spectator.component['$bulkDeleteVisible']()).toBe(true);
            expect(spectator.component['$bulkReplacementUser']()).toBeNull();
        });

        it('canConfirmBulkDelete should require a replacement not in the selection', () => {
            const store = spectator.inject(DotUsersListStore, true);
            (store.selectedUsers as Mock).mockReturnValue([MOCK_USERS[0]]);
            spectator.detectChanges();

            expect(spectator.component['$canConfirmBulkDelete']()).toBe(false);

            spectator.component.onBulkReplacementSelect(MOCK_USERS[0]);
            expect(spectator.component['$canConfirmBulkDelete']()).toBe(false);

            spectator.component.onBulkReplacementSelect(REPLACEMENT);
            expect(spectator.component['$canConfirmBulkDelete']()).toBe(true);
        });

        it('confirmBulkDelete should forward the replacement id to the store and close', () => {
            const store = spectator.inject(DotUsersListStore, true);
            (store.selectedUsers as Mock).mockReturnValue([MOCK_USERS[0]]);
            spectator.detectChanges();

            spectator.component.onBulkReplacementSelect(REPLACEMENT);
            spectator.component.confirmBulkDelete();

            expect(store.deleteSelectedUsers).toHaveBeenCalledWith('dotcms.org.42');
            expect(spectator.component['$bulkDeleteVisible']()).toBe(false);
        });

        it('confirmBulkDelete should no-op when no replacement was picked', () => {
            const store = spectator.inject(DotUsersListStore, true);
            (store.deleteSelectedUsers as Mock).mockClear();

            spectator.component.confirmBulkDelete();

            expect(store.deleteSelectedUsers).not.toHaveBeenCalled();
        });

        it('should surface the footer warning after an invalid confirmBulkDelete click', () => {
            const store = spectator.inject(DotUsersListStore, true);
            (store.selectedUsers as Mock).mockReturnValue([MOCK_USERS[0]]);
            spectator.component['$bulkDeleteVisible'].set(true);
            spectator.detectChanges();

            // No replacement chosen — first Delete click reveals the warning
            // banner instead of dispatching to the store.
            spectator.component.confirmBulkDelete();
            spectator.detectChanges();

            expect(spectator.query(byTestId('users-bulk-delete-warning'))).toBeTruthy();
            expect(spectator.component['$bulkDeleteWarning']()).toBe(
                'users.dialog.warning.form-errors'
            );
        });

        it('should hide the footer warning once a valid replacement is picked', () => {
            const store = spectator.inject(DotUsersListStore, true);
            (store.selectedUsers as Mock).mockReturnValue([MOCK_USERS[0]]);

            spectator.component.confirmBulkDelete();
            expect(spectator.component['$bulkDeleteWarning']()).toBe(
                'users.dialog.warning.form-errors'
            );

            spectator.component.onBulkReplacementSelect(REPLACEMENT);

            expect(spectator.component['$bulkDeleteWarning']()).toBeNull();
        });
    });
});

/**
 * Separate top-level describe so the ActivatedRoute mock is swapped
 * before TestBed instantiates — Spectator's per-test provider override
 * throws once the module is initialized by the enterprise describe's
 * beforeEach. Everything else stays identical.
 */
describe('DotUsersListComponent — non-enterprise instance', () => {
    let spectator: Spectator<DotUsersListComponent>;

    const createComponent = createComponentFactory({
        component: DotUsersListComponent,
        detectChanges: false,
        componentProviders: [
            mockProvider(DotUsersListStore, {
                users: vi.fn().mockReturnValue(MOCK_USERS),
                userRoles: vi.fn().mockReturnValue({}),
                selectedUsers: vi.fn().mockReturnValue([]),
                filter: vi.fn().mockReturnValue(''),
                roleFilter: vi.fn().mockReturnValue(''),
                statusFilter: vi.fn().mockReturnValue(''),
                setStatusFilter: vi.fn(),
                canFilterByRole: vi.fn().mockReturnValue(true),
                page: vi.fn().mockReturnValue(1),
                rows: vi.fn().mockReturnValue(20),
                totalRecords: vi.fn().mockReturnValue(2),
                sortField: vi.fn().mockReturnValue('lastLoginDate'),
                sortOrder: vi.fn().mockReturnValue('DESC'),
                status: vi.fn().mockReturnValue(ComponentStatus.LOADED),
                setFilter: vi.fn(),
                setRoleFilter: vi.fn(),
                applyLazyLoad: vi.fn(),
                setSelectedUsers: vi.fn(),
                deleteSelectedUsers: vi.fn(),
                loadUsers: vi.fn()
            }),
            mockProvider(DialogService, {
                open: vi.fn().mockReturnValue({ onClose: { pipe: () => ({ subscribe: vi.fn() }) } })
            })
        ],
        providers: [
            // The Status chip reads the logged user; null keeps it hidden
            mockProvider(GlobalStore, { loggedUser: signal(null) }),
            {
                provide: DotMessageService,
                useValue: new MockDotMessageService(MESSAGES)
            },
            {
                provide: ActivatedRoute,
                useValue: fakeRoute(false, [])
            },
            mockProvider(DotPushPublishDialogService, { open: vi.fn() }),
            mockProvider(DotUsersService, {
                getUsersPaginated: vi.fn().mockReturnValue(
                    of({
                        entity: [],
                        errors: [],
                        messages: [],
                        permissions: [],
                        i18nMessagesMap: {},
                        pagination: { currentPage: 1, perPage: 10, totalEntries: 0 }
                    })
                )
            })
        ]
    });

    beforeEach(() => {
        spectator = createComponent();
        spectator.detectChanges();
    });

    it('should still render the row kebab (Add to Bundle works without EE)', () => {
        // Non-EE rows keep the kebab because Add to Bundle is not
        // license-gated; only the Push Publish entry drops off inside
        // the menu. Same rule the bulk toolbar has followed since PR #37457.
        const items = spectator.component['menuItemsFor'](MOCK_USERS[0]);
        const labels = items.map((i) => i.label);

        expect(labels).toEqual(['Add to Bundle']);
        expect(spectator.query(byTestId('users-row-more-btn'))).not.toBeNull();
    });

    it('should hide the Push Publish bulk action but keep Add to Bundle promoted', () => {
        const store = spectator.inject(DotUsersListStore, true);
        (store.selectedUsers as Mock).mockReturnValue([MOCK_USERS[0]]);
        spectator.detectChanges();

        expect(spectator.query(byTestId('users-bulk-push-publish-btn'))).toBeNull();
        expect(spectator.query(byTestId('users-bulk-add-to-bundle-btn'))).toBeTruthy();
    });
});

/**
 * Loading states, with the store's `users` and `status` as real signals so a
 * test can move the table between "first load" and "reload" without
 * recreating the component.
 */
describe('DotUsersListComponent — loading states', () => {
    let spectator: Spectator<DotUsersListComponent>;
    const users = signal<typeof MOCK_USERS>([]);
    const status = signal(ComponentStatus.LOADING);
    // Sort lives in signals and `applyLazyLoad` writes it, like the real store,
    // so a table wired to read it back would see the change.
    const sortField = signal('lastLoginDate');
    const sortOrder = signal<'ASC' | 'DESC'>('DESC');

    const createComponent = createComponentFactory({
        component: DotUsersListComponent,
        detectChanges: false,
        componentProviders: [
            mockProvider(DotUsersListStore, {
                users,
                status,
                userRoles: vi.fn().mockReturnValue({}),
                selectedUsers: vi.fn().mockReturnValue([]),
                filter: vi.fn().mockReturnValue(''),
                roleFilter: vi.fn().mockReturnValue(''),
                statusFilter: vi.fn().mockReturnValue(''),
                setStatusFilter: vi.fn(),
                canFilterByRole: vi.fn().mockReturnValue(true),
                page: vi.fn().mockReturnValue(1),
                rows: vi.fn().mockReturnValue(20),
                totalRecords: vi.fn().mockReturnValue(2),
                sortField,
                sortOrder,
                setFilter: vi.fn(),
                setRoleFilter: vi.fn(),
                applyLazyLoad: vi.fn((params: { sortField: string; sortOrder: 'ASC' | 'DESC' }) => {
                    sortField.set(params.sortField);
                    sortOrder.set(params.sortOrder);
                }),
                setSelectedUsers: vi.fn(),
                deleteSelectedUsers: vi.fn(),
                loadUsers: vi.fn()
            }),
            mockProvider(DialogService, { open: vi.fn() })
        ],
        providers: [
            // The Status chip reads the logged user; null keeps it hidden
            mockProvider(GlobalStore, { loggedUser: signal(null) }),
            { provide: DotMessageService, useValue: new MockDotMessageService(MESSAGES) },
            { provide: ActivatedRoute, useValue: fakeRoute() },
            mockProvider(DotPushPublishDialogService, { open: vi.fn() })
        ]
    });

    it('should show the skeleton instead of the empty state on the first load', () => {
        users.set([]);
        status.set(ComponentStatus.LOADING);
        spectator = createComponent();
        spectator.detectChanges();

        expect(spectator.query(byTestId('users-loading-row'))).toBeTruthy();
        expect(spectator.query(byTestId('users-empty-state'))).toBeNull();
    });

    it('should keep the current rows on screen while a filter reloads them', () => {
        users.set(MOCK_USERS);
        status.set(ComponentStatus.LOADING);
        spectator = createComponent();
        spectator.detectChanges();

        expect(spectator.queryAll(byTestId('users-row'))).toHaveLength(MOCK_USERS.length);
        expect(spectator.query(byTestId('users-loading-row'))).toBeNull();
        expect(spectator.query(byTestId('users-table'))?.getAttribute('aria-busy')).toBe('true');
    });

    it('should load once per sort click', () => {
        // The store saving the new sort must not echo back into the table:
        // PrimeNG re-emits onLazyLoad when [sortField]/[sortOrder] change.
        users.set(MOCK_USERS);
        status.set(ComponentStatus.LOADED);
        sortField.set('lastLoginDate');
        sortOrder.set('DESC');
        spectator = createComponent();
        spectator.detectChanges();
        const store = spectator.inject(DotUsersListStore, true);
        vi.mocked(store.applyLazyLoad).mockClear();

        const emailHeader = spectator
            .queryAll('th')
            .find((th) => th.textContent?.trim() === MESSAGES['users.table.header.email']);
        spectator.click(emailHeader as HTMLElement);
        spectator.detectChanges();

        expect(store.applyLazyLoad).toHaveBeenCalledTimes(1);
        expect(store.applyLazyLoad).toHaveBeenCalledWith(
            expect.objectContaining({ sortField: 'emailAddress', sortOrder: 'ASC' })
        );
    });

    it('should show the empty state once a load finishes with no users', () => {
        users.set([]);
        status.set(ComponentStatus.LOADED);
        spectator = createComponent();
        spectator.detectChanges();

        expect(spectator.query(byTestId('users-empty-state'))).toBeTruthy();
        expect(spectator.query(byTestId('users-loading-row'))).toBeNull();
    });
});
