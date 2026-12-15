import { createServiceFactory, mockProvider, SpectatorService } from '@openng/spectator/vitest';
import { NEVER, of, throwError } from 'rxjs';
import { Mocked, vi } from 'vitest';

import { HttpErrorResponse } from '@angular/common/http';

import { MessageService } from 'primeng/api';

import { DotHttpErrorManagerService, DotMessageService } from '@dotcms/data-access';
import { ComponentStatus } from '@dotcms/dotcms-models';
import { MockDotMessageService } from '@dotcms/utils-testing';

import { DotUsersListStore } from './dot-users-list.store';

import { DotUsersService } from '../../services/dot-users.service';
import { createFakeUser } from '../../testing/dot-user.mock';

const MESSAGES = {
    'users.delete.success.one': 'User deleted',
    'users.delete.success.one.detail': 'The user was removed and their content reassigned.',
    'users.delete.success.many': 'Users deleted',
    'users.delete.success.many.detail': '{0} users were removed and their content reassigned.',
    'users.delete.partial-success': "Some users weren't deleted",
    'users.delete.partial-success.detail': 'Deleted {0} of {1} users. {2} failed.',
    'users.create.success': 'User created',
    'users.create.success.detail': 'The user was added to the list.',
    'users.update.success': 'User updated',
    'users.update.success.detail': 'Your changes were saved.'
};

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
        lastLoginDate: 1717977600000,
        lastLoginIP: '10.0.0.1'
    }),
    createFakeUser({
        userId: 'dotcms.org.2',
        id: 'dotcms.org.2',
        firstName: 'Dave',
        lastName: 'Smith',
        fullName: 'Dave Smith',
        name: 'Dave Smith',
        emailAddress: 'dave@dotcms.com',
        gravitar: 'def',
        frontendUser: true,
        lastLoginDate: 1717891200000,
        lastLoginIP: '10.0.0.2'
    })
];

const MOCK_RESPONSE = {
    entity: MOCK_USERS,
    errors: [],
    messages: [],
    permissions: [],
    i18nMessagesMap: {},
    pagination: { currentPage: 1, perPage: 20, totalEntries: 2 }
};

describe('DotUsersListStore', () => {
    let spectator: SpectatorService<InstanceType<typeof DotUsersListStore>>;
    let store: InstanceType<typeof DotUsersListStore>;
    let usersService: Mocked<DotUsersService>;

    const createService = createServiceFactory({
        service: DotUsersListStore,
        providers: [
            mockProvider(DotUsersService, {
                getUsersPaginated: vi.fn().mockReturnValue(of(MOCK_RESPONSE)),
                deleteUser: vi.fn().mockReturnValue(of({})),
                createUser: vi.fn().mockReturnValue(of(MOCK_USERS[0])),
                updateUser: vi.fn().mockReturnValue(of(MOCK_USERS[0]))
            }),
            mockProvider(DotHttpErrorManagerService),
            mockProvider(MessageService, { add: vi.fn() }),
            { provide: DotMessageService, useValue: new MockDotMessageService(MESSAGES) }
        ]
    });

    beforeEach(() => {
        spectator = createService();
        store = spectator.service;
        usersService = spectator.inject(DotUsersService) as Mocked<DotUsersService>;
        // Clear call history from other tests (mockProvider's vi.fn() is shared).
        // Implementations set via mockReturnValue are preserved.
        vi.clearAllMocks();
        usersService.getUsersPaginated.mockReturnValue(of(MOCK_RESPONSE));
        usersService.deleteUser.mockReturnValue(of({}));
        usersService.createUser.mockReturnValue(of(MOCK_USERS[0]));
        usersService.updateUser.mockReturnValue(of(MOCK_USERS[0]));
    });

    it('loadUsers passes the current state as query params (opts into includeRoles)', () => {
        store.loadUsers();

        expect(usersService.getUsersPaginated).toHaveBeenCalledWith({
            filter: undefined,
            roleKey: undefined,
            page: 1,
            perPage: 20,
            orderBy: 'lastLoginDate',
            direction: 'DESC',
            // #37236: the list opts into inline roles on every load;
            // the store's 403 handler downgrades to `false` when the
            // viewer lacks the required portlet gate.
            includeRoles: true
        });
        expect(store.users()).toEqual(MOCK_USERS);
        expect(store.totalRecords()).toBe(2);
        expect(store.status()).toBe(ComponentStatus.LOADED);
    });

    describe('includeRoles fast path (#37236)', () => {
        it('reads role names from the inline `roles` field on every row', () => {
            usersService.getUsersPaginated.mockReturnValueOnce(
                of({
                    ...MOCK_RESPONSE,
                    entity: [
                        {
                            ...MOCK_USERS[0],
                            roles: [
                                {
                                    id: 'r-1',
                                    name: 'CMS Administrator',
                                    roleKey: 'CMS Administrator'
                                },
                                {
                                    id: 'r-2',
                                    name: 'Back-end User',
                                    roleKey: 'DOTCMS_BACK_END_USER'
                                }
                            ]
                        },
                        {
                            ...MOCK_USERS[1],
                            roles: []
                        }
                    ]
                })
            );

            store.loadUsers();

            expect(store.userRoles()).toEqual({
                'dotcms.org.1': ['CMS Administrator', 'Back-end User'],
                'dotcms.org.2': []
            });
        });

        it('leaves the Roles column empty when a row omits `roles` (no per-user fetch)', () => {
            // Envelope without the `roles` field — happens when the
            // viewer's 403 fallback stripped `includeRoles=true`. We no
            // longer fan out N per-user requests; the cell just stays
            // empty for that viewer.
            const strippedRow = { ...MOCK_USERS[0] };
            delete (strippedRow as Partial<(typeof MOCK_USERS)[0]>).roles;
            usersService.getUsersPaginated.mockReturnValueOnce(
                of({ ...MOCK_RESPONSE, entity: [strippedRow] })
            );

            store.loadUsers();

            expect(usersService.getUsersPaginated).toHaveBeenCalledTimes(1);
            expect(store.userRoles()).toEqual({ 'dotcms.org.1': [] });
        });

        it('retries without includeRoles when the backend gates the flag with 403', () => {
            // Settle the flag to `true` first, so the assertion below proves the change
            store.loadUsers();
            expect(store.canFilterByRole()).toBe(true);
            usersService.getUsersPaginated.mockClear();

            usersService.getUsersPaginated
                .mockReturnValueOnce(
                    throwError(
                        () =>
                            new HttpErrorResponse({
                                status: 403,
                                statusText: 'Forbidden',
                                url: '/api/v1/users/filter?includeRoles=true'
                            })
                    )
                )
                .mockReturnValueOnce(of({ ...MOCK_RESPONSE, entity: [MOCK_USERS[0]] }));

            store.loadUsers();

            expect(usersService.getUsersPaginated).toHaveBeenCalledTimes(2);
            expect(usersService.getUsersPaginated).toHaveBeenNthCalledWith(
                1,
                expect.objectContaining({ includeRoles: true })
            );
            expect(usersService.getUsersPaginated).toHaveBeenNthCalledWith(
                2,
                expect.objectContaining({ includeRoles: false })
            );
            // No inline roles in the downgraded response — column stays empty.
            expect(store.userRoles()).toEqual({ 'dotcms.org.1': [] });
            // Same backend gate as role-membership filters, so the UI stops offering them.
            expect(store.canFilterByRole()).toBe(false);
        });

        it('does NOT retry on non-403 errors — they bubble up to the error state', () => {
            // Settle the flag to `true` first, so the assertion below proves it is left alone
            store.loadUsers();
            expect(store.canFilterByRole()).toBe(true);
            usersService.getUsersPaginated.mockClear();

            usersService.getUsersPaginated.mockReturnValueOnce(
                throwError(
                    () =>
                        new HttpErrorResponse({
                            status: 500,
                            statusText: 'Server Error',
                            url: '/api/v1/users/filter?includeRoles=true'
                        })
                )
            );

            store.loadUsers();

            expect(usersService.getUsersPaginated).toHaveBeenCalledTimes(1);
            expect(store.status()).toBe(ComponentStatus.ERROR);
            // A non-403 error says nothing about the gate: the flag keeps its previous value.
            expect(store.canFilterByRole()).toBe(true);
        });

        it('offers role filters only once a load has succeeded with includeRoles', () => {
            expect(store.canFilterByRole()).toBe(false);

            store.loadUsers();

            expect(store.canFilterByRole()).toBe(true);
        });

        it('keeps serving loads after a failed one', () => {
            usersService.getUsersPaginated
                .mockReturnValueOnce(
                    throwError(
                        () => new HttpErrorResponse({ status: 500, statusText: 'Server Error' })
                    )
                )
                .mockReturnValueOnce(of(MOCK_RESPONSE));

            store.loadUsers();
            expect(store.status()).toBe(ComponentStatus.ERROR);

            store.loadUsers();

            expect(usersService.getUsersPaginated).toHaveBeenCalledTimes(2);
            expect(store.status()).toBe(ComponentStatus.LOADED);
            expect(store.users()).toEqual(MOCK_USERS);
        });

        it('drops a gated role filter together with includeRoles when the backend answers 403', () => {
            // Settle the flag to `true` first, so the assertion below proves the change
            store.loadUsers();
            expect(store.canFilterByRole()).toBe(true);
            usersService.getUsersPaginated.mockClear();

            usersService.getUsersPaginated
                .mockReturnValueOnce(
                    throwError(
                        () =>
                            new HttpErrorResponse({
                                status: 403,
                                statusText: 'Forbidden',
                                url: '/api/v1/users/filter?roleKey=CMS%20Administrator&includeRoles=true'
                            })
                    )
                )
                .mockReturnValueOnce(of(MOCK_RESPONSE));

            store.setRoleFilter('CMS Administrator');

            expect(usersService.getUsersPaginated).toHaveBeenCalledTimes(2);
            expect(usersService.getUsersPaginated).toHaveBeenNthCalledWith(
                1,
                expect.objectContaining({ roleKey: 'CMS Administrator', includeRoles: true })
            );
            expect(usersService.getUsersPaginated).toHaveBeenNthCalledWith(
                2,
                expect.objectContaining({ roleKey: undefined, includeRoles: false, page: 1 })
            );
            expect(store.roleFilter()).toBe('');
            expect(store.canFilterByRole()).toBe(false);
            expect(store.status()).toBe(ComponentStatus.LOADED);
        });

        it('drops an access-role filter too on the 403 retry', () => {
            // Settle the flag to `true` first, so the assertion below proves the change
            store.loadUsers();
            expect(store.canFilterByRole()).toBe(true);
            usersService.getUsersPaginated.mockClear();

            usersService.getUsersPaginated
                .mockReturnValueOnce(
                    throwError(
                        () => new HttpErrorResponse({ status: 403, statusText: 'Forbidden' })
                    )
                )
                .mockReturnValueOnce(of(MOCK_RESPONSE));

            store.setRoleFilter('DOTCMS_BACK_END_USER');

            // The access roles are gated like every other role filter
            expect(usersService.getUsersPaginated).toHaveBeenNthCalledWith(
                2,
                expect.objectContaining({ roleKey: undefined, includeRoles: false, page: 1 })
            );
            expect(store.roleFilter()).toBe('');
            expect(store.canFilterByRole()).toBe(false);
        });

        it('stops asking for includeRoles once the backend has answered 403', () => {
            usersService.getUsersPaginated
                .mockReturnValueOnce(
                    throwError(
                        () => new HttpErrorResponse({ status: 403, statusText: 'Forbidden' })
                    )
                )
                .mockReturnValueOnce(of(MOCK_RESPONSE));

            store.loadUsers();
            usersService.getUsersPaginated.mockClear();

            store.applyLazyLoad({
                page: 2,
                rows: 20,
                sortField: 'lastLoginDate',
                sortOrder: 'DESC'
            });

            // One request without the flag: no 403 and no retry
            expect(usersService.getUsersPaginated).toHaveBeenCalledTimes(1);
            expect(usersService.getUsersPaginated).toHaveBeenCalledWith(
                expect.objectContaining({ page: 2, includeRoles: false })
            );
            // A success without the flag says nothing about the gate
            expect(store.canFilterByRole()).toBe(false);
            expect(store.status()).toBe(ComponentStatus.LOADED);
        });

        it('keeps the current page on the 403 retry when no role filter is set', () => {
            usersService.getUsersPaginated
                .mockReturnValueOnce(
                    throwError(
                        () => new HttpErrorResponse({ status: 403, statusText: 'Forbidden' })
                    )
                )
                .mockReturnValueOnce(of(MOCK_RESPONSE));

            store.applyLazyLoad({
                page: 3,
                rows: 20,
                sortField: 'lastLoginDate',
                sortOrder: 'DESC'
            });

            expect(usersService.getUsersPaginated).toHaveBeenCalledTimes(2);
            expect(usersService.getUsersPaginated).toHaveBeenNthCalledWith(
                1,
                expect.objectContaining({ page: 3, includeRoles: true })
            );
            expect(usersService.getUsersPaginated).toHaveBeenNthCalledWith(
                2,
                expect.objectContaining({ page: 3, includeRoles: false })
            );
            expect(store.page()).toBe(3);
        });
    });

    it('setRoleFilter should reset page and trigger a reload with roleKey', () => {
        usersService.getUsersPaginated.mockClear();

        store.setRoleFilter('DOTCMS_BACK_END_USER');
        spectator.flushEffects();

        expect(store.roleFilter()).toBe('DOTCMS_BACK_END_USER');
        expect(store.page()).toBe(1);
        expect(usersService.getUsersPaginated).toHaveBeenCalledWith(
            expect.objectContaining({ roleKey: 'DOTCMS_BACK_END_USER', page: 1 })
        );
    });

    it('setStatusFilter should reset page to 1 and reload with status', () => {
        store.applyLazyLoad({ page: 3, rows: 20, sortField: 'lastLoginDate', sortOrder: 'DESC' });
        spectator.flushEffects();
        usersService.getUsersPaginated.mockClear();

        store.setStatusFilter('inactive');
        spectator.flushEffects();

        expect(store.statusFilter()).toBe('inactive');
        expect(store.page()).toBe(1);
        expect(usersService.getUsersPaginated).toHaveBeenCalledTimes(1);
        expect(usersService.getUsersPaginated).toHaveBeenCalledWith(
            expect.objectContaining({ status: 'inactive', page: 1 })
        );
    });

    it('setStatusFilter with empty string should send status undefined', () => {
        store.setStatusFilter('inactive');
        spectator.flushEffects();
        usersService.getUsersPaginated.mockClear();

        store.setStatusFilter('');
        spectator.flushEffects();

        expect(store.statusFilter()).toBe('');
        expect(usersService.getUsersPaginated).toHaveBeenCalledWith(
            expect.objectContaining({ status: undefined })
        );
    });

    it('setStatusFilter should keep search, role filter and sort, and go back to page 1', () => {
        store.setFilter('smith');
        store.setRoleFilter('DOTCMS_BACK_END_USER');
        store.applyLazyLoad({ page: 3, rows: 20, sortField: 'firstName', sortOrder: 'ASC' });
        spectator.flushEffects();
        usersService.getUsersPaginated.mockClear();

        store.setStatusFilter('inactive');
        spectator.flushEffects();

        expect(store.page()).toBe(1);
        expect(usersService.getUsersPaginated).toHaveBeenCalledWith(
            expect.objectContaining({
                filter: 'smith',
                roleKey: 'DOTCMS_BACK_END_USER',
                orderBy: 'firstName',
                direction: 'ASC',
                status: 'inactive',
                page: 1
            })
        );
    });

    it('setFilter and setRoleFilter should keep the status filter', () => {
        store.setStatusFilter('inactive');
        spectator.flushEffects();
        usersService.getUsersPaginated.mockClear();

        store.setFilter('smith');
        store.setRoleFilter('DOTCMS_FRONT_END_USER');
        spectator.flushEffects();

        expect(store.statusFilter()).toBe('inactive');
        expect(usersService.getUsersPaginated).toHaveBeenLastCalledWith(
            expect.objectContaining({
                filter: 'smith',
                roleKey: 'DOTCMS_FRONT_END_USER',
                status: 'inactive'
            })
        );
    });

    it('setRoleFilter with empty string should send roleKey undefined', () => {
        store.setRoleFilter('DOTCMS_FRONT_END_USER');
        spectator.flushEffects();
        usersService.getUsersPaginated.mockClear();

        store.setRoleFilter('');
        spectator.flushEffects();

        expect(usersService.getUsersPaginated).toHaveBeenCalledWith(
            expect.objectContaining({ roleKey: undefined })
        );
    });

    it('setFilter should reset page and trigger a reload', () => {
        usersService.getUsersPaginated.mockClear();

        store.setFilter('jane');
        spectator.flushEffects();

        expect(store.filter()).toBe('jane');
        expect(store.page()).toBe(1);
        expect(usersService.getUsersPaginated).toHaveBeenCalledWith(
            expect.objectContaining({ filter: 'jane', page: 1 })
        );
    });

    it('applyLazyLoad should batch page + sort into a single reload', () => {
        usersService.getUsersPaginated.mockClear();

        store.applyLazyLoad({
            page: 3,
            rows: 40,
            sortField: 'emailAddress',
            sortOrder: 'ASC'
        });

        expect(store.page()).toBe(3);
        expect(store.rows()).toBe(40);
        expect(store.sortField()).toBe('emailAddress');
        expect(store.sortOrder()).toBe('ASC');
        expect(usersService.getUsersPaginated).toHaveBeenCalledTimes(1);
        expect(usersService.getUsersPaginated).toHaveBeenCalledWith(
            expect.objectContaining({
                page: 3,
                perPage: 40,
                orderBy: 'emailAddress',
                direction: 'ASC'
            })
        );
    });

    it('setSelectedUsers should update selection', () => {
        store.setSelectedUsers([MOCK_USERS[0]]);

        expect(store.selectedUsers()).toEqual([MOCK_USERS[0]]);
    });

    it('deleteSelectedUsers should delete each selected user, reload, and push a success toast', () => {
        const toast = spectator.inject(MessageService);
        store.setSelectedUsers([MOCK_USERS[0], MOCK_USERS[1]]);
        usersService.getUsersPaginated.mockClear();

        store.deleteSelectedUsers();

        expect(usersService.deleteUser).toHaveBeenCalledWith('dotcms.org.1', undefined);
        expect(usersService.deleteUser).toHaveBeenCalledWith('dotcms.org.2', undefined);
        expect(store.selectedUsers()).toEqual([]);
        expect(usersService.getUsersPaginated).toHaveBeenCalled();
        expect(toast.add).toHaveBeenCalledWith(
            expect.objectContaining({
                severity: 'success',
                summary: 'Users deleted',
                detail: '2 users were removed and their content reassigned.'
            })
        );
    });

    it('deleteSelectedUsers should push the singular success toast when only one is deleted', () => {
        const toast = spectator.inject(MessageService);
        store.setSelectedUsers([MOCK_USERS[0]]);

        store.deleteSelectedUsers();

        expect(toast.add).toHaveBeenCalledWith(
            expect.objectContaining({
                severity: 'success',
                summary: 'User deleted',
                detail: 'The user was removed and their content reassigned.'
            })
        );
    });

    it('deleteSelectedUsers should push a WARNING partial-success toast when some deletes fail', () => {
        const toast = spectator.inject(MessageService);
        const errorManager = spectator.inject(DotHttpErrorManagerService);
        usersService.deleteUser
            .mockReturnValueOnce(of({}))
            .mockReturnValueOnce(throwError(() => new Error('boom')));
        store.setSelectedUsers([MOCK_USERS[0], MOCK_USERS[1]]);

        store.deleteSelectedUsers();

        expect(errorManager.handle).toHaveBeenCalled();
        expect(toast.add).toHaveBeenCalledWith(
            expect.objectContaining({
                severity: 'warn',
                summary: "Some users weren't deleted",
                detail: 'Deleted 1 of 2 users. 1 failed.'
            })
        );
        expect(store.selectedUsers()).toEqual([]);
    });

    it('deleteSelectedUsers should not push a toast when every delete fails', () => {
        const toast = spectator.inject(MessageService);
        usersService.deleteUser.mockReturnValue(throwError(() => new Error('boom')));
        store.setSelectedUsers([MOCK_USERS[0], MOCK_USERS[1]]);

        store.deleteSelectedUsers();

        expect(toast.add).not.toHaveBeenCalled();
    });

    it('deleteSelectedUsers should no-op when nothing selected', () => {
        usersService.deleteUser.mockClear();

        store.deleteSelectedUsers();

        expect(usersService.deleteUser).not.toHaveBeenCalled();
    });

    it('deleteSelectedUsers should no-op on double-click while a delete is in flight', () => {
        // NEVER keeps the first request in flight so the status stays 'loading'.
        usersService.deleteUser.mockReturnValueOnce(NEVER);
        store.setSelectedUsers([MOCK_USERS[0]]);

        store.deleteSelectedUsers(); // first click — starts the delete, status becomes 'loading'
        usersService.deleteUser.mockClear();

        store.deleteSelectedUsers(); // second click — should be ignored

        expect(usersService.deleteUser).not.toHaveBeenCalled();
    });

    it('should set status to error and delegate to httpErrorManager when load fails', () => {
        const errorManager = spectator.inject(DotHttpErrorManagerService);
        usersService.getUsersPaginated.mockReturnValueOnce(throwError(() => new Error('boom')));

        store.setFilter('will-error');
        spectator.flushEffects();

        expect(store.status()).toBe(ComponentStatus.ERROR);
        expect(errorManager.handle).toHaveBeenCalled();
    });

    it('createUser should call the service, push a success toast, and reload the list', () => {
        const toast = spectator.inject(MessageService);
        usersService.getUsersPaginated.mockClear();

        store.createUser({
            payload: {
                firstName: 'Ada',
                lastName: 'Lovelace',
                email: 'ada@dotcms.com',
                active: true,
                password: 'Xy7#abcdef'
            }
        });

        expect(usersService.createUser).toHaveBeenCalledWith(
            expect.objectContaining({ firstName: 'Ada', email: 'ada@dotcms.com' })
        );
        expect(toast.add).toHaveBeenCalledWith(
            expect.objectContaining({
                severity: 'success',
                summary: 'User created',
                detail: 'The user was added to the list.'
            })
        );
        expect(usersService.getUsersPaginated).toHaveBeenCalled();
    });

    it('createUser should surface HTTP errors and keep the list in `loaded`', () => {
        const errorManager = spectator.inject(DotHttpErrorManagerService);
        usersService.createUser.mockReturnValueOnce(throwError(() => new Error('boom')));

        store.createUser({
            payload: {
                firstName: 'Ada',
                lastName: 'Lovelace',
                email: 'ada@dotcms.com',
                active: true
            }
        });

        expect(errorManager.handle).toHaveBeenCalled();
        expect(store.status()).toBe(ComponentStatus.LOADED);
    });

    it('updateUser should call the service, push a success toast, and reload the list', () => {
        const toast = spectator.inject(MessageService);
        usersService.getUsersPaginated.mockClear();

        store.updateUser({
            payload: {
                userId: 'dotcms.org.1',
                firstName: 'Admin',
                lastName: 'User',
                email: 'admin@dotcms.com',
                active: true
            }
        });

        expect(usersService.updateUser).toHaveBeenCalledWith(
            expect.objectContaining({ userId: 'dotcms.org.1' })
        );
        expect(toast.add).toHaveBeenCalledWith(
            expect.objectContaining({
                severity: 'success',
                summary: 'User updated',
                detail: 'Your changes were saved.'
            })
        );
        expect(usersService.getUsersPaginated).toHaveBeenCalled();
    });

    it('deleteSingleUser should forward the replacementUserId when provided', () => {
        const toast = spectator.inject(MessageService);
        usersService.getUsersPaginated.mockClear();

        store.deleteSingleUser({
            userId: 'dotcms.org.1',
            replacementUserId: 'dotcms.org.42'
        });

        expect(usersService.deleteUser).toHaveBeenCalledWith('dotcms.org.1', 'dotcms.org.42');
        expect(toast.add).toHaveBeenCalled();
        expect(usersService.getUsersPaginated).toHaveBeenCalled();
    });

    it('deleteSelectedUsers should forward the replacementUserId to every delete call', () => {
        store.setSelectedUsers([MOCK_USERS[0], MOCK_USERS[1]]);
        usersService.deleteUser.mockClear();

        store.deleteSelectedUsers('dotcms.org.42');

        expect(usersService.deleteUser).toHaveBeenCalledWith('dotcms.org.1', 'dotcms.org.42');
        expect(usersService.deleteUser).toHaveBeenCalledWith('dotcms.org.2', 'dotcms.org.42');
    });
});
