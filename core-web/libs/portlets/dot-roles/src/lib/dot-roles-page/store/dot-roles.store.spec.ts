import { createServiceFactory, mockProvider, SpectatorService } from '@openng/spectator/vitest';
import { NEVER, Observable, of, throwError } from 'rxjs';
import { Mock, Mocked, vi } from 'vitest';

import {
    DotHttpErrorManagerService,
    DotMessageDisplayService,
    DotMessageService,
    DotRoleUserResult,
    DotRolesService
} from '@dotcms/data-access';
import { DotMessageSeverity } from '@dotcms/dotcms-models';

import { DotRolesStore } from './dot-roles.store';

import { DotRoleDetail, DotRoleFormValue, DotRoleNode } from '../../models/dot-roles.models';

const SELECTED_ROLE = { id: 'r-eco' };

/**
 * Nested shape returned by `GET /v1/roles?loadChildrenRoles=true` — matches
 * the real `RoleView` wire format (openapi.json misses the `roleChildren`
 * field, but the Java class exposes it).
 */
const MOCK_NESTED_ROLES: DotRoleNode[] = [
    {
        id: 'r-categories',
        name: 'Categories',
        roleKey: 'Categories',
        roleChildren: [
            {
                id: 'r-eco',
                name: 'Eco Role',
                parent: 'r-categories',
                roleKey: 'eco',
                roleChildren: []
            },
            {
                id: 'r-snow',
                name: 'Snow Role',
                parent: 'r-categories',
                roleKey: 'snow',
                roleChildren: []
            }
        ]
    },
    { id: 'r-system', name: 'System', system: true, roleKey: 'system', roleChildren: [] }
];

const MOCK_ROLE_DETAIL: DotRoleDetail = {
    id: 'r-eco',
    name: 'Eco Role',
    parent: 'r-categories',
    roleKey: 'eco',
    description: 'Eco team',
    editUsers: true
};

const MOCK_USER_FILTER_RESULTS: DotRoleUserResult[] = [
    {
        userId: 'u-1',
        firstName: 'Alan',
        lastName: 'Cruz',
        emailAddress: 'alan.cruz@dotcms.com'
    },
    {
        userId: 'u-2',
        firstName: 'Elena',
        lastName: 'Petrov',
        emailAddress: 'elena.p@dotcms.com'
    }
];

/** Depth-first lookup over a state tree, for asserting on spliced nodes. */
const findRole = (nodes: DotRoleNode[], id: string): DotRoleNode | undefined => {
    for (const node of nodes) {
        if (node.id === id) {
            return node;
        }
        const found = findRole(node.roleChildren ?? [], id);
        if (found) {
            return found;
        }
    }

    return undefined;
};

describe('DotRolesStore', () => {
    let spectator: SpectatorService<InstanceType<typeof DotRolesStore>>;
    let store: InstanceType<typeof DotRolesStore>;
    let service: Mocked<DotRolesService>;

    const createService = createServiceFactory({
        service: DotRolesStore,
        providers: [
            mockProvider(DotRolesService, {
                getRoots: vi.fn().mockReturnValue(of(MOCK_NESTED_ROLES)),
                getById: vi.fn().mockReturnValue(of(MOCK_ROLE_DETAIL)),
                getUsers: vi.fn().mockReturnValue(of(MOCK_USER_FILTER_RESULTS)),
                create: vi.fn().mockReturnValue(of(MOCK_ROLE_DETAIL)),
                update: vi.fn().mockReturnValue(of(MOCK_ROLE_DETAIL)),
                delete: vi
                    .fn()
                    .mockReturnValue(of({ deleted: true, roleId: 'r-eco', usersAffected: 0 })),
                grantUser: vi.fn().mockReturnValue(
                    of({
                        granted: true,
                        roleId: 'r-eco',
                        user: { userId: 'u-1' }
                    })
                ),
                removeUsers: vi.fn().mockReturnValue(of({ removedUserIds: ['u-1'], skipped: [] })),
                searchTree: vi.fn().mockReturnValue(of([])),
                getAllToolGroups: vi.fn().mockReturnValue(of([])),
                getToolGroups: vi.fn().mockReturnValue(of([])),
                saveToolGroups: vi.fn().mockReturnValue(of({}))
            }),
            mockProvider(DotHttpErrorManagerService),
            mockProvider(DotMessageDisplayService, { push: vi.fn() }),
            mockProvider(DotMessageService, { get: vi.fn((key: string) => key) })
        ]
    });

    beforeEach(() => {
        spectator = createService();
        store = spectator.service;
        service = spectator.inject(DotRolesService) as Mocked<DotRolesService>;
        vi.clearAllMocks();
        service.getRoots.mockReturnValue(of(MOCK_NESTED_ROLES));
        service.getById.mockReturnValue(of(MOCK_ROLE_DETAIL));
        service.getUsers.mockReturnValue(of(MOCK_USER_FILTER_RESULTS));
        service.create.mockReturnValue(of(MOCK_ROLE_DETAIL));
        service.update.mockReturnValue(of(MOCK_ROLE_DETAIL));
        service.delete.mockReturnValue(of({ deleted: true, roleId: 'r-eco', usersAffected: 0 }));
        service.grantUser.mockReturnValue(
            of({ granted: true, roleId: 'r-eco', user: { userId: 'u-1' } })
        );
        service.removeUsers.mockReturnValue(of({ removedUserIds: ['u-1'], skipped: [] }));
    });

    describe('initial state', () => {
        it('should start with an empty roles list + init status', () => {
            expect(store.roles()).toEqual([]);
            expect(store.roleTree()).toEqual([]);
            expect(store.status()).toBe('INIT');
            expect(store.selectedRoleId()).toBeNull();
            expect(store.activeTab()).toBe('users');
            expect(store.filter()).toBe('');
        });
    });

    describe('loadRootRoles', () => {
        it('should populate roles and set status to loaded', () => {
            store.loadRootRoles();

            expect(service.getRoots).toHaveBeenCalledWith(true);
            expect(store.roles()).toEqual(MOCK_NESTED_ROLES);
            expect(store.status()).toBe('LOADED');
        });

        it('should expose the nested response verbatim via roleTree', () => {
            store.loadRootRoles();

            const tree = store.roleTree();
            expect(tree.map((n) => n.id)).toEqual(['r-categories', 'r-system']);
            const categories = tree.find((n) => n.id === 'r-categories');
            expect(categories?.roleChildren?.map((c) => c.id)).toEqual(['r-eco', 'r-snow']);
        });

        it('should set status to error and delegate to httpErrorManager on failure', () => {
            const errorManager = spectator.inject(DotHttpErrorManagerService);
            service.getRoots.mockReturnValueOnce(throwError(() => new Error('boom')));

            store.loadRootRoles();

            expect(store.status()).toBe('ERROR');
            expect(errorManager.handle).toHaveBeenCalled();
        });
    });

    describe('loadRoleChildren (lazy-load on expand)', () => {
        beforeEach(() => {
            store.loadRootRoles();
        });

        it('should splice fetched children into the state tree', async () => {
            service.getById.mockReturnValueOnce(
                of({
                    id: 'r-eco',
                    name: 'Eco Role',
                    parent: 'r-categories',
                    roleChildren: [
                        {
                            id: 'r-eco-child',
                            name: 'Eco Child',
                            parent: 'r-eco',
                            roleChildren: []
                        }
                    ]
                })
            );

            await store.loadRoleChildren('r-eco');

            const categories = store.roles().find((n) => n.id === 'r-categories');
            const eco = categories?.roleChildren?.find((n) => n.id === 'r-eco');
            expect(eco?.roleChildren?.map((n) => n.id)).toEqual(['r-eco-child']);
        });
    });

    describe('selectRole', () => {
        it('should set selectedRoleId and load the role detail', () => {
            store.selectRole('r-eco');

            expect(store.selectedRoleId()).toBe('r-eco');
            expect(service.getById).toHaveBeenCalledWith('r-eco', true);
            expect(store.selectedRole()).toEqual(MOCK_ROLE_DETAIL);
        });

        it('should clear selection without loading when passed null', () => {
            store.selectRole('r-eco');
            vi.clearAllMocks();

            store.selectRole(null);

            expect(store.selectedRoleId()).toBeNull();
            expect(service.getById).not.toHaveBeenCalled();
        });

        it('should clear members when switching roles', () => {
            store.loadMembers(SELECTED_ROLE);

            store.selectRole('r-snow');

            expect(store.members()).toEqual([]);
        });
    });

    describe('loadMembers', () => {
        beforeEach(() => {
            // The ancestor chain is read out of the loaded tree, and the store
            // refuses to fan out when it cannot build one — see the empty-chain
            // case below. In the app `loadMembers` is only ever reached after
            // the tree has loaded, so the tests load it too.
            store.loadRootRoles();
            // The store only writes members for the role that is CURRENTLY
            // selected, so a response for a role the admin already left cannot
            // repaint the tab. Selection comes first here for the same reason:
            // in the app `loadMembers` runs off the effect that fires after it.
            store.selectRole(SELECTED_ROLE.id);
        });

        it('refuses to fan out when the role is not in the tree', () => {
            // A role we cannot place has no resolvable ancestors, and asking
            // only the role itself would render direct grants as the complete
            // roster — the reading an admin auditing access would trust.
            store.selectRole('r-nowhere');
            vi.clearAllMocks();

            store.loadMembers({ id: 'r-nowhere' });

            expect(service.getUsers).not.toHaveBeenCalled();
            expect(store.membersStatus()).toBe('ERROR');
        });

        it('should load members by role id, with no roleKey branching (#37070)', () => {
            store.loadMembers(SELECTED_ROLE);

            expect(service.getUsers).toHaveBeenCalledWith('r-eco', '');
            expect(store.members()).toHaveLength(2);
            expect(store.membersStatus()).toBe('LOADED');
        });

        it('should carry the email through, so no member row renders blank', () => {
            store.loadMembers(SELECTED_ROLE);

            expect(store.members().every((m) => m.emailAddress !== '')).toBe(true);
        });

        it('should walk the ancestor chain, tag each user with grantedFrom, and prefer the closest ancestor on duplicates', () => {
            store.loadRootRoles();
            // r-eco lives under r-categories in MOCK_NESTED_ROLES, so the
            // chain expected here is [r-eco, r-categories].
            service.getUsers.mockImplementation((roleId: string) => {
                if (roleId === 'r-eco') {
                    return of([
                        { userId: 'u-1', firstName: 'Alan', lastName: 'Cruz', emailAddress: 'a@x' }
                    ]);
                }
                if (roleId === 'r-categories') {
                    return of([
                        {
                            userId: 'u-2',
                            firstName: 'Chris',
                            lastName: 'Publisher',
                            emailAddress: 'c@x'
                        },
                        // u-1 is granted at BOTH r-eco and r-categories — the
                        // direct grant on r-eco must win over the inherited one.
                        { userId: 'u-1', firstName: 'Alan', lastName: 'Cruz', emailAddress: 'a@x' }
                    ]);
                }

                return of([]);
            });

            store.selectRole('r-eco');
            store.loadMembers({ id: 'r-eco' });

            expect(service.getUsers).toHaveBeenCalledWith('r-eco', '');
            expect(service.getUsers).toHaveBeenCalledWith('r-categories', '');

            const members = store.members();
            expect(members).toHaveLength(2);

            const alan = members.find((m) => m.userId === 'u-1');
            const chris = members.find((m) => m.userId === 'u-2');
            expect(alan?.grantedFromRoleId).toBe('r-eco');
            expect(alan?.grantedFromRoleName).toBe('Eco Role');
            expect(chris?.grantedFromRoleId).toBe('r-categories');
            expect(chris?.grantedFromRoleName).toBe('Categories');
        });

        it('should delegate to httpErrorManager and continue when one ancestor call fails', () => {
            const errorManager = spectator.inject(DotHttpErrorManagerService);
            service.getUsers.mockReturnValueOnce(throwError(() => new Error('boom')));

            store.loadMembers(SELECTED_ROLE);

            // A failed ancestor check leaves the roster unknowable, not empty.
            // Resolving to `loaded` would render a silently short member list
            // that an admin auditing access would read as complete.
            expect(errorManager.handle).toHaveBeenCalled();
            expect(store.membersStatus()).toBe('ERROR');
        });
    });

    describe('edit gates match the backend contract', () => {
        const select = (role: Partial<DotRoleDetail>) => {
            service.getById.mockReturnValue(
                of({ id: 'r-x', name: 'Role X', ...role } as DotRoleDetail)
            );
            store.selectRole('r-x');
        };

        it('allows user + tool edits on a system role — CMS Administrator is one', () => {
            // RoleHelper gates grants on `editUsers` only, and layouts on
            // nothing at all. Blocking system roles here made the portlet stricter
            // than both the backend and the legacy portlet.
            select({ system: true, locked: true, editUsers: true, editLayouts: true });

            expect(store.canEditRoleUsers()).toBe(true);
            expect(store.canEditRoleLayouts()).toBe(true);
        });

        it('still blocks updating or deleting a system role', () => {
            select({ system: true, editUsers: true, editLayouts: true });

            expect(store.canModifyRole()).toBe(false);
        });

        it('honours the per-domain flags when they are false', () => {
            select({ editUsers: false, editLayouts: false });

            expect(store.canEditRoleUsers()).toBe(false);
            expect(store.canEditRoleLayouts()).toBe(false);
        });

        it('treats an absent flag as permissive', () => {
            select({});

            expect(store.canEditRoleUsers()).toBe(true);
            expect(store.canEditRoleLayouts()).toBe(true);
        });
    });

    describe('loadToolGroups', () => {
        // Tool groups are NOT inherited: the server gives a user only the tool
        // groups of the roles assigned to it directly
        // (`LayoutAPIImpl.loadLayoutsForUser`). The fixtures make the parent
        // grant something the child does not, so an ancestor's grant leaking
        // onto the child is observable.
        const SITE = { id: 'tg-site', name: 'Site' };
        const DASHBOARD = { id: 'tg-dashboard', name: 'Dashboard' };
        const MARKETING = { id: 'tg-marketing', name: 'Marketing' };

        beforeEach(() => {
            store.loadRootRoles();
            service.getAllToolGroups.mockReturnValue(of([SITE, DASHBOARD, MARKETING]));
            service.saveToolGroups.mockReturnValue(of({}));
            // r-categories is r-eco's parent.
            service.getToolGroups.mockImplementation((roleId: string) => {
                if (roleId === 'r-categories') {
                    return of([SITE, DASHBOARD]);
                }

                return of(roleId === 'r-eco' ? [MARKETING] : []);
            });
        });

        const grantedIds = () =>
            store
                .toolGroups()
                .filter((group) => group.granted)
                .map((group) => group.id);

        it("asks for the selected role's tool groups only, never its ancestors'", () => {
            store.selectRole('r-eco');

            expect(service.getToolGroups).toHaveBeenCalledTimes(1);
            expect(service.getToolGroups).toHaveBeenCalledWith('r-eco');
        });

        it('marks granted only the groups granted directly to the role', () => {
            store.selectRole('r-eco');

            expect(store.toolGroupsStatus()).toBe('LOADED');
            expect(grantedIds()).toEqual(['tg-marketing']);
            expect(store.toolGroupCount()).toBe(1);
        });

        it('loads the tool groups of a role that is not in the tree', () => {
            // Nothing about a role's own grants depends on finding its
            // ancestors, so a role missing from the tree and the search
            // results still gets its tab.
            service.getToolGroups.mockReturnValue(of([DASHBOARD]));

            store.selectRole('r-nowhere');

            expect(service.getToolGroups).toHaveBeenCalledWith('r-nowhere');
            expect(store.toolGroupsStatus()).toBe('LOADED');
            expect(grantedIds()).toEqual(['tg-dashboard']);
        });

        it('grants the role a group its ancestor has when the admin checks it', async () => {
            store.selectRole('r-eco');
            service.getToolGroups.mockImplementation((roleId: string) =>
                of(roleId === 'r-eco' ? [MARKETING, DASHBOARD] : [SITE, DASHBOARD])
            );

            await store.saveToolGroups(['tg-marketing', 'tg-dashboard']);

            expect(service.saveToolGroups).toHaveBeenCalledWith('r-eco', [
                'tg-marketing',
                'tg-dashboard'
            ]);
            expect(grantedIds()).toEqual(['tg-dashboard', 'tg-marketing']);
        });

        it("lands on the error state when the role's grants cannot be read", () => {
            service.getToolGroups.mockReturnValue(throwError(() => new Error('boom')));

            store.selectRole('r-eco');

            expect(store.toolGroupsStatus()).toBe('ERROR');
        });
    });

    describe('saveToolGroups', () => {
        const TOOL_GROUPS = [
            { id: 'tg-1', name: 'Site' },
            { id: 'tg-2', name: 'Content' }
        ];

        beforeEach(() => {
            store.loadRootRoles();
            service.getToolGroups.mockReturnValue(of([TOOL_GROUPS[0]]));
            service.getAllToolGroups.mockReturnValue(of(TOOL_GROUPS));
            store.selectRole('r-eco');
        });

        it('never flips the table to LOADING while saving — that is the flicker', async () => {
            const seen: string[] = [];
            const stop = setInterval(() => seen.push(store.toolGroupsStatus()), 0);

            await store.saveToolGroups(['tg-1', 'tg-2']);
            clearInterval(stop);

            expect(store.toolGroupsStatus()).toBe('LOADED');
            expect(seen).not.toContain('LOADING');
        });

        it('paints the toggle optimistically, before the request resolves', () => {
            // Never-resolving POST: whatever the grid shows now is the
            // optimistic patch, not a server round-trip.
            service.saveToolGroups.mockReturnValue(NEVER);

            store.saveToolGroups(['tg-1', 'tg-2']);

            const granted = store.toolGroups().filter((group) => group.granted);
            expect(granted.map((group) => group.id)).toEqual(['tg-1', 'tg-2']);
            expect(store.toolGroupsSaving()).toBe(true);
        });

        it('rolls the optimistic patch back when the save fails', async () => {
            const before = store.toolGroups();
            service.saveToolGroups.mockReturnValue(throwError(() => new Error('boom')));

            const ok = await store.saveToolGroups(['tg-1', 'tg-2']);

            expect(ok).toBe(false);
            expect(store.toolGroups()).toEqual(before);
            expect(store.toolGroupsSaving()).toBe(false);
        });
    });

    describe('tree user-count badge', () => {
        beforeEach(() => {
            store.loadRootRoles();
        });

        const countFor = (id: string) => findRole(store.roles(), id)?.userCount;

        it('syncs the badge from the direct-grant count after members load', () => {
            service.getUsers.mockImplementation((roleId: string) =>
                of(roleId === 'r-eco' ? MOCK_USER_FILTER_RESULTS : [])
            );

            store.selectRole('r-eco');
            store.loadMembers({ id: 'r-eco' });

            // Both fixtures are granted directly on r-eco.
            expect(countFor('r-eco')).toBe(2);
        });

        it('counts direct grants only — inherited members do not inflate it', () => {
            service.getUsers.mockImplementation((roleId: string) =>
                of(roleId === 'r-eco' ? [MOCK_USER_FILTER_RESULTS[0]] : MOCK_USER_FILTER_RESULTS)
            );

            store.selectRole('r-eco');
            store.loadMembers({ id: 'r-eco' });

            // The ancestor contributes members too, but the badge reports what
            // the backend puts in `userCount`: this role's own grants.
            expect(countFor('r-eco')).toBe(1);
        });

        it('leaves an already-populated badge alone when a membership check failed', () => {
            // Seed a real count first. Asserting against an unset badge would
            // only prove we do not write `undefined` on a first failed load —
            // the risk this guards is RESETTING a good count with one derived
            // from a partial answer.
            service.getUsers.mockImplementation((roleId: string) =>
                of(roleId === 'r-eco' ? MOCK_USER_FILTER_RESULTS : [])
            );
            store.selectRole('r-eco');
            store.loadMembers({ id: 'r-eco' });
            expect(countFor('r-eco')).toBe(2);

            service.getUsers.mockReturnValue(throwError(() => new Error('boom')));
            store.loadMembers({ id: 'r-eco' });

            expect(countFor('r-eco')).toBe(2);
        });
    });

    describe('cross-role race safety', () => {
        // A response that arrives after the admin moved to another role must
        // not repaint that role's tab. Getting this wrong is not cosmetic:
        // the Tools tab computes its next POST payload from whatever is in
        // `toolGroups`, so one role's grants could be written onto another.
        beforeEach(() => {
            store.loadRootRoles();
        });

        it('drops a members response for a role the admin already left', () => {
            store.selectRole('r-eco');
            service.getUsers.mockReturnValue(of(MOCK_USER_FILTER_RESULTS));

            // Simulate the late reconcile a grant/remove fires with the id it
            // captured before its await.
            store.selectRole('r-categories');
            const membersAfterSwitch = store.members();
            store.loadMembers({ id: 'r-eco' });

            expect(store.members()).toEqual(membersAfterSwitch);
        });

        it('drops a tool-group response for a role the admin already left', () => {
            service.getAllToolGroups.mockReturnValue(of([{ id: 'tg-1', name: 'Site' }]));
            // Per-role grants must DIFFER, otherwise a leaked response would be
            // indistinguishable from the correct one and the test would pass
            // even with the guard removed.
            service.getToolGroups.mockImplementation((roleId: string) =>
                of(roleId === 'r-eco' ? [{ id: 'tg-1', name: 'Site' }] : [])
            );

            store.selectRole('r-eco');
            store.selectRole('r-categories');
            // r-categories grants nothing, so nothing is granted right now.
            expect(store.toolGroups().every((group) => !group.granted)).toBe(true);

            // A late reconcile carrying r-eco's id must not mark tg-1 granted
            // while r-categories is the selected role.
            store.loadToolGroups({ id: 'r-eco' });

            expect(store.toolGroups().every((group) => !group.granted)).toBe(true);
        });

        it('does not prune another role members with a late removal result', async () => {
            service.getUsers.mockReturnValue(of(MOCK_USER_FILTER_RESULTS));
            store.selectRole('r-eco');
            store.loadMembers({ id: 'r-eco' });

            // The DELETE resolves after the admin has moved on. `u-1` is a
            // member of r-categories too, so pruning against the live slice
            // would strip a user that role still grants.
            let resolveRemoval: (value: unknown) => void = () => {
                /* replaced below */
            };
            service.removeUsers.mockReturnValue(
                new Observable((subscriber) => {
                    resolveRemoval = (value) => {
                        subscriber.next(value);
                        subscriber.complete();
                    };
                })
            );

            const removal = store.removeUsersFromRole(['u-1']);
            store.selectRole('r-categories');
            store.loadMembers({ id: 'r-categories' });
            const membersAfterSwitch = store.members();
            expect(membersAfterSwitch.some((m) => m.userId === 'u-1')).toBe(true);

            resolveRemoval({ removedUserIds: ['u-1'], skipped: [] });
            await removal;

            expect(store.members()).toEqual(membersAfterSwitch);
        });

        it('does not write an update response into a role the admin moved on from', async () => {
            store.selectRole('r-eco');

            let resolveUpdate: (value: DotRoleDetail) => void = () => {
                /* replaced below */
            };
            service.update.mockReturnValue(
                new Observable<DotRoleDetail>((subscriber) => {
                    resolveUpdate = (value) => {
                        subscriber.next(value);
                        subscriber.complete();
                    };
                })
            );

            const saving = store.updateRole('r-eco', {} as DotRoleFormValue);
            // ESC closes the dialog while the PUT is in flight; the mask is
            // gone, so the tree is clickable again.
            store.selectRole('r-categories');

            resolveUpdate({ ...MOCK_ROLE_DETAIL, name: 'Renamed Eco' });
            await saving;

            // The tree still takes the patch — it is keyed by id — but the
            // pane must keep describing the role the admin is looking at.
            expect(store.selectedRoleId()).toBe('r-categories');
            expect(store.selectedRole()?.name).not.toBe('Renamed Eco');
            expect(findRole(store.roles(), 'r-eco')?.name).toBe('Renamed Eco');
        });

        it('does not steal the selection when create resolves after a role switch', async () => {
            store.selectRole('r-eco');

            let resolveCreate: (value: DotRoleDetail) => void = () => {
                /* replaced below */
            };
            service.create.mockReturnValue(
                new Observable<DotRoleDetail>((subscriber) => {
                    resolveCreate = (value) => {
                        subscriber.next(value);
                        subscriber.complete();
                    };
                })
            );

            const creating = store.createRole({} as DotRoleFormValue);
            store.selectRole('r-categories');

            resolveCreate({ id: 'r-new', name: 'New Role' });
            await creating;

            expect(store.selectedRoleId()).toBe('r-categories');
        });

        it('clears the previous role slices when create takes the selection', async () => {
            service.getAllToolGroups.mockReturnValue(of([{ id: 'tg-1', name: 'Site' }]));
            service.getToolGroups.mockImplementation((roleId: string) =>
                of(roleId === 'r-eco' ? [{ id: 'tg-1', name: 'Site' }] : [])
            );

            store.selectRole('r-eco');
            expect(store.toolGroups().some((group) => group.granted)).toBe(true);

            // `selectRole` resets these slices; seeding the selection by hand
            // has to as well, or the Tools tab keeps painting r-eco's grants
            // under the new role's name.
            service.create.mockReturnValue(of({ id: 'r-new', name: 'New Role' }));
            await store.createRole({} as DotRoleFormValue);

            expect(store.selectedRoleId()).toBe('r-new');
            expect(store.members()).toEqual([]);
            expect(service.getToolGroups).toHaveBeenCalledWith('r-new');
            expect(store.toolGroups().every((group) => !group.granted)).toBe(true);
        });

        it('clears a previous role in-flight save lock on selection', () => {
            service.saveToolGroups.mockReturnValue(NEVER);
            service.getAllToolGroups.mockReturnValue(of([{ id: 'tg-1', name: 'Site' }]));
            service.getToolGroups.mockReturnValue(of([]));

            store.selectRole('r-eco');
            store.saveToolGroups(['tg-1']);
            expect(store.toolGroupsSaving()).toBe(true);

            // Leaving mid-save must not carry the lock onto the next role —
            // it would disable every checkbox on a role with no save running.
            store.selectRole('r-categories');

            expect(store.toolGroupsSaving()).toBe(false);
        });
    });

    describe('setFilter and filteredRoles', () => {
        beforeEach(() => {
            store.loadRootRoles();
        });

        it('should return the full tree when the filter is empty', () => {
            const filtered = store.filteredRoles();
            expect(filtered.map((n) => n.id)).toEqual(['r-categories', 'r-system']);
            expect(store.isSearching()).toBe(false);
        });

        it('should NOT trigger server search for queries under 3 chars', () => {
            const searchSpy = vi.spyOn(service, 'searchTree');
            store.setFilter('ec');

            expect(searchSpy).not.toHaveBeenCalled();
            expect(store.isSearching()).toBe(false);
            // falls back to the full `roles` cache
            expect(store.filteredRoles().map((n) => n.id)).toEqual(['r-categories', 'r-system']);
        });

        it('should trigger server search and replace filteredRoles for 3+ chars', () => {
            const matchedTree: DotRoleNode[] = [
                {
                    id: 'r-categories',
                    name: 'Categories',
                    roleChildren: [{ id: 'r-eco', name: 'Eco Role', roleChildren: [] }]
                }
            ];
            (service.searchTree as Mock).mockReturnValueOnce(of(matchedTree));

            store.setFilter('eco');

            expect(service.searchTree).toHaveBeenCalledWith('eco');
            expect(store.isSearching()).toBe(true);
            expect(store.filteredRoles()).toEqual(matchedTree);
            expect(store.searchStatus()).toBe('LOADED');
        });

        it('should return an empty result when the search returns nothing', () => {
            (service.searchTree as Mock).mockReturnValueOnce(of([]));

            store.setFilter('nomatch');

            expect(store.filteredRoles()).toEqual([]);
            expect(store.isSearching()).toBe(true);
        });

        it('should reset to the full tree when the filter is cleared', () => {
            (service.searchTree as Mock).mockReturnValueOnce(of([{ id: 'x', name: 'x' }]));
            store.setFilter('anything');
            expect(store.isSearching()).toBe(true);

            store.setFilter('');

            expect(store.isSearching()).toBe(false);
            expect(store.filteredRoles().map((n) => n.id)).toEqual(['r-categories', 'r-system']);
        });
    });

    describe('member count computeds', () => {
        beforeEach(() => {
            store.loadRootRoles();
            store.selectRole('r-eco');
            store.loadMembers(SELECTED_ROLE);
        });

        it('should compute total memberCount', () => {
            expect(store.memberCount()).toBe(2);
        });
    });

    describe('member search', () => {
        const JANE = { userId: 'u-9', firstName: 'Jane', lastName: 'Doe', emailAddress: 'j@x' };

        beforeEach(() => {
            store.loadRootRoles();
            store.selectRole('r-eco');
            store.loadMembers(SELECTED_ROLE);
            vi.clearAllMocks();
        });

        it('should send the trimmed term to every role in the ancestor chain', () => {
            service.getUsers.mockReturnValue(of([JANE]));

            store.setMembersFilter('  jane ');

            expect(store.membersFilter()).toBe('jane');
            expect(service.getUsers).toHaveBeenCalledWith('r-eco', 'jane');
            expect(service.getUsers).toHaveBeenCalledWith('r-categories', 'jane');
            expect(store.members().map((m) => m.userId)).toEqual(['u-9']);
        });

        it('should reload silently, keeping the current rows instead of the skeleton', () => {
            service.getUsers.mockReturnValue(NEVER);

            store.setMembersFilter('jane');

            expect(store.membersStatus()).toBe('LOADED');
            expect(store.members()).toHaveLength(2);
        });

        it('should not reload for a term it already holds', () => {
            store.setMembersFilter('jane');
            vi.clearAllMocks();

            store.setMembersFilter('jane ');

            expect(service.getUsers).not.toHaveBeenCalled();
        });

        it('should keep the full roster ids for the picker while filtered', () => {
            service.getUsers.mockReturnValue(of([JANE]));

            store.setMembersFilter('jane');

            expect(store.members().map((m) => m.userId)).toEqual(['u-9']);
            expect(store.memberIds()).toEqual(['u-1', 'u-2']);
        });

        it('should keep the header count at the full roster while filtered', () => {
            service.getUsers.mockReturnValue(of([JANE]));

            store.setMembersFilter('jane');

            expect(store.members()).toHaveLength(1);
            expect(store.memberCount()).toBe(2);
        });

        it('should not rewrite the tree badge from a filtered roster', () => {
            const badgeBefore = findRole(store.roles(), 'r-eco')?.userCount;
            service.getUsers.mockReturnValue(of([]));

            store.setMembersFilter('nobody');

            expect(findRole(store.roles(), 'r-eco')?.userCount).toBe(badgeBefore);
        });

        it('should bring the full list back when the term is cleared', () => {
            store.setMembersFilter('jane');
            service.getUsers.mockReturnValue(of(MOCK_USER_FILTER_RESULTS));

            store.setMembersFilter('');

            expect(service.getUsers).toHaveBeenLastCalledWith(expect.any(String), '');
            expect(store.members()).toHaveLength(2);
        });

        it('should drop the term when another role is selected', () => {
            store.setMembersFilter('jane');

            store.selectRole('r-snow');

            expect(store.membersFilter()).toBe('');
        });

        it('should refresh the header count after a grant made while filtered', async () => {
            service.getUsers.mockReturnValue(of([JANE]));
            store.setMembersFilter('jane');
            service.getUsers.mockImplementation((_roleId: string, filter?: string) =>
                of(filter ? [JANE] : [...MOCK_USER_FILTER_RESULTS, JANE])
            );

            await store.grantUserToRole('u-9');

            expect(service.getUsers).toHaveBeenCalledWith('r-eco', 'jane');
            expect(service.getUsers).toHaveBeenCalledWith('r-eco', '');
            expect(store.members()).toHaveLength(1);
            expect(store.memberCount()).toBe(3);
        });

        it('should only reload the list after a grant made without a search', async () => {
            await store.grantUserToRole('u-9');

            expect(service.getUsers).toHaveBeenCalledTimes(2);
            expect(service.getUsers).toHaveBeenCalledWith('r-eco', '');
        });
    });

    describe('isSystemRole', () => {
        it('isSystemRole should be true only for system roles', () => {
            service.getById.mockReturnValueOnce(of({ ...MOCK_ROLE_DETAIL, system: true }));

            store.selectRole('r-system');

            expect(store.isSystemRole()).toBe(true);
        });
    });

    describe('canGrantUsers', () => {
        it('should reflect the editUsers flag from the selected role', () => {
            service.getById.mockReturnValueOnce(of({ ...MOCK_ROLE_DETAIL, editUsers: false }));

            store.selectRole('r-system');

            expect(store.canGrantUsers()).toBe(false);
        });

        it('should default to true when no role is selected', () => {
            expect(store.canGrantUsers()).toBe(true);
        });
    });

    describe('setActiveTab', () => {
        it('should update active tab', () => {
            store.setActiveTab('permissions');
            expect(store.activeTab()).toBe('permissions');

            store.setActiveTab('tools');
            expect(store.activeTab()).toBe('tools');
        });
    });

    describe('createRole', () => {
        const FORM: DotRoleFormValue = {
            roleName: 'New Role',
            roleKey: '',
            parentRoleId: null,
            canEditUsers: true,
            canEditPermissions: true,
            canEditLayouts: true,
            description: ''
        };

        it('should POST, append the created role to the roots when parentRoleId is null', async () => {
            store.loadRootRoles();
            vi.clearAllMocks();
            service.create.mockReturnValue(
                of({ id: 'r-new-root', name: 'New Root', roleKey: 'new-root' })
            );

            const created = await store.createRole(FORM);

            expect(service.create).toHaveBeenCalledWith(FORM);
            // Local splice — no full reload.
            expect(service.getRoots).not.toHaveBeenCalled();
            expect(store.roles().map((n) => n.id)).toContain('r-new-root');
            expect(store.selectedRoleId()).toBe('r-new-root');
            expect(created?.id).toBe('r-new-root');
        });

        it('marks a created role as childless so the tree draws it as a leaf', async () => {
            // POST /v1/roles answers with Role.toMap(), which has no
            // childCount — without normalising it the tree cannot tell "no
            // children" from "unknown" and renders a folder.
            service.create.mockReturnValue(of({ id: 'r-new', name: 'New Role' }));

            const created = await store.createRole({
                roleName: 'New Role',
                parentRoleId: null,
                canEditUsers: true,
                canEditPermissions: true,
                canEditLayouts: true
            });

            expect(created?.childCount).toBe(0);
            expect(store.roles().at(-1)?.childCount).toBe(0);
        });

        it('should splice into the parent roleChildren when the parent is loaded', async () => {
            store.loadRootRoles();
            vi.clearAllMocks();
            service.create.mockReturnValue(
                of({
                    id: 'r-eco-child',
                    name: 'Eco Child',
                    parent: 'r-eco',
                    roleKey: 'eco-child'
                })
            );

            await store.createRole({ ...FORM, parentRoleId: 'r-eco' });

            // Full reload not triggered. The POST response is hydrated so
            // the store also skips the follow-up `getById(created.id)`
            // that used to fire — see the "seed selectedRole directly"
            // comment in `create`.
            expect(service.getRoots).not.toHaveBeenCalled();
            expect(service.getById).not.toHaveBeenCalled();
            const categories = store.roles().find((n) => n.id === 'r-categories');
            const eco = categories?.roleChildren?.find((n) => n.id === 'r-eco');
            expect(eco?.roleChildren?.map((n) => n.id)).toContain('r-eco-child');
        });

        it('reloads the roots when the parent is not in the loaded tree', async () => {
            // The scoped patch this used to attempt was a no-op: it rewrote a
            // node it had to find first, and this branch runs precisely when
            // the parent is nowhere in the tree. The role was created but never
            // appeared, which read as "it worked" because the detail pane still
            // selected it. A full reload is heavier but coherent.
            store.loadRootRoles();
            vi.clearAllMocks();
            service.create.mockReturnValue(
                of({ id: 'r-deep', name: 'Deep', parent: 'r-unloaded', roleKey: 'deep' })
            );

            await store.createRole({ ...FORM, parentRoleId: 'r-unloaded' });

            expect(service.getRoots).toHaveBeenCalled();
        });

        it('should delegate to httpErrorManager and return null on failure', async () => {
            const errorManager = spectator.inject(DotHttpErrorManagerService);
            service.create.mockReturnValueOnce(throwError(() => new Error('boom')));

            const result = await store.createRole(FORM);

            expect(errorManager.handle).toHaveBeenCalled();
            expect(result).toBeNull();
        });
    });

    describe('updateRole', () => {
        /**
         * Tree with a lazy-loaded grandchild under `r-eco`, plus a second root
         * to reparent into. Mirrors "expand a branch, then move its owner".
         */
        const seedDeepTree = () => {
            service.getRoots.mockReturnValue(
                of([
                    {
                        id: 'r-categories',
                        name: 'Categories',
                        childCount: 1,
                        roleChildren: [
                            {
                                id: 'r-eco',
                                name: 'Eco Role',
                                parent: 'r-categories',
                                childCount: 1,
                                roleChildren: [
                                    {
                                        id: 'r-child',
                                        name: 'Child',
                                        parent: 'r-eco',
                                        childCount: 1,
                                        roleChildren: [
                                            {
                                                id: 'r-grand',
                                                name: 'Grand',
                                                parent: 'r-child',
                                                childCount: 0,
                                                roleChildren: []
                                            }
                                        ]
                                    }
                                ]
                            }
                        ]
                    },
                    { id: 'r-target', name: 'Target', childCount: 0, roleChildren: [] }
                ])
            );
            store.loadRootRoles();
        };

        it('keeps the moved branch instead of the two levels the response carries', async () => {
            seedDeepTree();
            // `PUT` hydrates the role and its direct children only, so the
            // grandchild is absent from the response. Taking the response's
            // `roleChildren` wholesale drops it from the tree, and the branch
            // renders expanded-but-empty until a reload.
            service.update.mockReturnValueOnce(
                of({
                    id: 'r-eco',
                    name: 'Eco Role',
                    parent: 'r-target',
                    childCount: 1,
                    roleChildren: [
                        { id: 'r-child', name: 'Child', parent: 'r-eco', roleChildren: [] }
                    ]
                })
            );

            await store.updateRole('r-eco', {} as DotRoleFormValue);

            const moved = findRole(store.roles(), 'r-eco');
            expect(findRole(store.roles(), 'r-target')?.roleChildren?.[0]?.id).toBe('r-eco');
            expect(findRole([moved as DotRoleNode], 'r-grand')).toBeDefined();
        });

        it('ignores a childCount the response inflated', async () => {
            seedDeepTree();
            // `PUT /v1/roles/{id}` reports the moved role's children multiplied
            // — one child comes back four times, `childCount` with it. The
            // persisted rows are correct, so the count we already hold wins.
            service.update.mockReturnValueOnce(
                of({
                    id: 'r-eco',
                    name: 'Eco Role',
                    parent: 'r-target',
                    childCount: 4,
                    roleChildren: [
                        { id: 'r-child', name: 'Child', parent: 'r-eco', roleChildren: [] },
                        { id: 'r-child', name: 'Child', parent: 'r-eco', roleChildren: [] },
                        { id: 'r-child', name: 'Child', parent: 'r-eco', roleChildren: [] },
                        { id: 'r-child', name: 'Child', parent: 'r-eco', roleChildren: [] }
                    ]
                })
            );

            await store.updateRole('r-eco', {} as DotRoleFormValue);

            const moved = findRole(store.roles(), 'r-eco');
            expect(moved?.childCount).toBe(1);
            expect(moved?.roleChildren?.map((c) => c.id)).toEqual(['r-child']);
        });

        it('folds out the duplicates when the branch was never expanded', async () => {
            // The regression that reopened this: preferring what we already
            // hold only helps when we hold something. A node whose children
            // were never lazy-loaded has `roleChildren: []`, so the response's
            // copy is all there is — and it has to be deduped, not trusted.
            seedDeepTree();
            const collapsed = findRole(store.roles(), 'r-child');
            expect(collapsed?.roleChildren?.length).toBe(1);
            // Drop the grandchild so `r-child` looks unexpanded.
            store.loadRoleChildren('r-child');
            service.getById.mockReturnValueOnce(
                of({ id: 'r-child', name: 'Child', parent: 'r-eco', roleChildren: [] })
            );

            service.update.mockReturnValueOnce(
                of({
                    id: 'r-child',
                    name: 'Child',
                    parent: 'r-target',
                    childCount: 4,
                    roleChildren: [
                        { id: 'r-grand', name: 'Grand', roleChildren: [] },
                        { id: 'r-grand', name: 'Grand', roleChildren: [] },
                        { id: 'r-grand', name: 'Grand', roleChildren: [] },
                        { id: 'r-grand', name: 'Grand', roleChildren: [] }
                    ]
                })
            );

            await store.updateRole('r-child', {} as DotRoleFormValue);

            const moved = findRole(store.roles(), 'r-child');
            expect(moved?.roleChildren?.map((c) => c.id)).toEqual(['r-grand']);
        });

        it('does not let an inflated childCount through on a plain rename', async () => {
            // No reparent, so `patchNodeInPlace` runs — it preserves
            // `roleChildren` but takes every other field from the replacement,
            // `childCount` included.
            seedDeepTree();
            service.update.mockReturnValueOnce(
                of({
                    id: 'r-eco',
                    name: 'Renamed',
                    parent: 'r-categories',
                    childCount: 4,
                    roleChildren: [
                        { id: 'r-child', name: 'Child', roleChildren: [] },
                        { id: 'r-child', name: 'Child', roleChildren: [] },
                        { id: 'r-child', name: 'Child', roleChildren: [] },
                        { id: 'r-child', name: 'Child', roleChildren: [] }
                    ]
                })
            );

            await store.updateRole('r-eco', {} as DotRoleFormValue);

            const patched = findRole(store.roles(), 'r-eco');
            expect(patched?.name).toBe('Renamed');
            expect(patched?.childCount).toBe(1);
        });

        it('should delegate to httpErrorManager and return null on failure', async () => {
            const errorManager = spectator.inject(DotHttpErrorManagerService);
            service.update.mockReturnValueOnce(throwError(() => new Error('boom')));

            const result = await store.updateRole('r-eco', {
                roleName: 'Eco',
                roleKey: 'eco',
                parentRoleId: null,
                canEditUsers: true,
                canEditPermissions: true,
                canEditLayouts: true,
                description: ''
            });

            expect(errorManager.handle).toHaveBeenCalled();
            expect(result).toBeNull();
        });
    });

    describe('deleteRole', () => {
        beforeEach(() => {
            store.loadRootRoles();
        });

        it('should delegate to httpErrorManager and return null on HTTP failure', async () => {
            const errorManager = spectator.inject(DotHttpErrorManagerService);
            service.delete.mockReturnValueOnce(throwError(() => new Error('boom')));

            const result = await store.deleteRole('r-eco');

            expect(errorManager.handle).toHaveBeenCalled();
            expect(result).toBeNull();
        });

        it('should leave the tree untouched when the response reports deleted:false', async () => {
            service.delete.mockReturnValueOnce(
                of({ deleted: false, roleId: 'r-eco', usersAffected: 0 })
            );

            const result = await store.deleteRole('r-eco');

            const categories = store.roles().find((n) => n.id === 'r-categories');
            expect(categories?.roleChildren?.map((c) => c.id)).toContain('r-eco');
            expect(result?.deleted).toBe(false);
        });

        it('should drop the deleted role from the search results the tree is showing', async () => {
            service.searchTree.mockReturnValueOnce(
                of([
                    {
                        id: 'r-categories',
                        name: 'Categories',
                        roleChildren: [{ id: 'r-eco', name: 'Eco Role' }]
                    }
                ])
            );
            store.setFilter('eco');
            await Promise.resolve();

            await store.deleteRole('r-eco');

            expect(findRole(store.searchResults() ?? [], 'r-eco')).toBeUndefined();
            expect(findRole(store.roles(), 'r-eco')).toBeUndefined();
        });

        it('should warn with a toast when the backend refuses the delete', async () => {
            const messageDisplay = spectator.inject(DotMessageDisplayService);
            service.delete.mockReturnValueOnce(
                of({ deleted: false, roleId: 'r-eco', usersAffected: 0 })
            );

            await store.deleteRole('r-eco');

            expect(messageDisplay.push).toHaveBeenCalledWith(
                expect.objectContaining({
                    severity: DotMessageSeverity.WARNING,
                    message: 'roles.delete.rejected'
                })
            );
        });

        it('should not warn when the role was deleted', async () => {
            const messageDisplay = spectator.inject(DotMessageDisplayService);

            await store.deleteRole('r-eco');

            expect(messageDisplay.push).not.toHaveBeenCalled();
        });
    });

    describe('grantUserToRole', () => {
        beforeEach(() => {
            store.loadRootRoles();
            store.selectRole('r-eco');
        });

        it('should delegate to httpErrorManager and return null on failure', async () => {
            const errorManager = spectator.inject(DotHttpErrorManagerService);
            service.grantUser.mockReturnValueOnce(throwError(() => new Error('boom')));

            const result = await store.grantUserToRole('u-1');

            expect(errorManager.handle).toHaveBeenCalled();
            expect(result).toBeNull();
        });

        it('should return null without hitting the endpoint when no role is selected', async () => {
            store.selectRole(null);

            const result = await store.grantUserToRole('u-1');

            expect(service.grantUser).not.toHaveBeenCalled();
            expect(result).toBeNull();
        });

        it('should refresh members silently so the table does not blink', async () => {
            store.loadMembers(SELECTED_ROLE);
            expect(store.membersStatus()).toBe('LOADED');

            // Hold the refresh in flight so the intermediate status is
            // observable. A non-silent reload would flip to LOADING here,
            // and the users tab renders the skeleton on LOADING — swapping
            // the whole table out and back on every grant.
            service.getUsers.mockReturnValue(NEVER);

            await store.grantUserToRole('u-1');

            expect(store.membersStatus()).toBe('LOADED');
        });
    });

    describe('removeUsersFromRole', () => {
        beforeEach(() => {
            store.loadRootRoles();
            store.selectRole('r-eco');
        });

        it('should delegate to httpErrorManager and return null on failure', async () => {
            const errorManager = spectator.inject(DotHttpErrorManagerService);
            service.removeUsers.mockReturnValueOnce(throwError(() => new Error('boom')));

            const result = await store.removeUsersFromRole(['u-1']);

            expect(errorManager.handle).toHaveBeenCalled();
            expect(result).toBeNull();
        });

        it('should short-circuit and return null when userIds is empty', async () => {
            const result = await store.removeUsersFromRole([]);

            expect(service.removeUsers).not.toHaveBeenCalled();
            expect(result).toBeNull();
        });

        it('should refresh members silently so the table does not blink', async () => {
            store.loadMembers(SELECTED_ROLE);
            expect(store.membersStatus()).toBe('LOADED');

            service.getUsers.mockReturnValue(NEVER);

            await store.removeUsersFromRole(['u-1']);

            expect(store.membersStatus()).toBe('LOADED');
        });
    });
});
