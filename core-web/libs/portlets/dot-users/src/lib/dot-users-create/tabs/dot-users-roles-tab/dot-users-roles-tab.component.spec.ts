import { createComponentFactory, mockProvider, Spectator } from '@openng/spectator/vitest';
import { of, throwError } from 'rxjs';
import { Mock, vi } from 'vitest';

import { TreeNode } from 'primeng/api';
import { Tree } from 'primeng/tree';

import { DotHttpErrorManagerService, DotRolesService } from '@dotcms/data-access';
import { DotRole } from '@dotcms/dotcms-models';

import { DotUsersRolesTabComponent } from './dot-users-roles-tab.component';

/**
 * Baseline role shape. `DotRoleView` was collapsed into the shared `DotRole`
 * when the roles read surface moved to `DotRolesService`.
 */
function fakeRole(overrides: Partial<DotRole> = {}): DotRole {
    return {
        id: 'role-x',
        name: 'Role X',
        roleKey: 'ROLE_X',
        editUsers: true,
        childCount: 0,
        ...overrides
    };
}

/**
 * Tree fixture the spec uses across tree-walk tests:
 *
 *   Root A (id=1)                — grantable subtree
 *     ├── Sub A1 (id=2)
 *     │     ├── Leaf A1a (id=3, editUsers=true)
 *     │     └── Leaf A1b (id=4, editUsers=true)
 *     └── Leaf A2 (id=5, editUsers=true)
 *   Root B (id=6)                — bare grantable leaf (no children)
 *   Root C (id=7)                — mixed, one leaf editUsers=false
 *     ├── Leaf C1 (id=8, editUsers=false)  ← must not surface a checkbox
 *     └── Leaf C2 (id=9, editUsers=true)
 *   Root D (id=10, editUsers=false)  — parent the backend won't link users to
 *     └── Leaf D1 (id=11, editUsers=true)
 *   Root E (id=12, editUsers=true)   — grantable parent, only child is not
 *     └── Leaf E1 (id=13, editUsers=false)
 *
 * Parents are roles in their own right: a user holding a child does not
 * inherit the parent (inheritance only flows parent → child), so a parent
 * with `editUsers` on has to be grantable itself.
 *
 * Shaped the way `getRoots(true)` actually returns it: roots nested with
 * their first level only. Sub A1's own children are one level too deep, so
 * they arrive through the walk's follow-up fetch (see GET_BY_ID below) —
 * which is exactly the two-level hydration limit the backend imposes.
 */
const ROLE_ROOTS: DotRole[] = [
    fakeRole({
        id: '1',
        name: 'Root A',
        roleKey: 'ROOT_A',
        childCount: 2,
        roleChildren: [
            fakeRole({ id: '2', name: 'Sub A1', roleKey: 'SUB_A1', childCount: 2 }),
            fakeRole({ id: '5', name: 'Leaf A2', roleKey: 'A2' })
        ]
    }),
    fakeRole({ id: '6', name: 'Root B', roleKey: 'ROOT_B' }),
    fakeRole({
        id: '7',
        name: 'Root C',
        roleKey: 'ROOT_C',
        childCount: 2,
        roleChildren: [
            fakeRole({ id: '8', name: 'Leaf C1', roleKey: 'C1', editUsers: false }),
            fakeRole({ id: '9', name: 'Leaf C2', roleKey: 'C2' })
        ]
    }),
    fakeRole({
        id: '10',
        name: 'Root D',
        roleKey: 'ROOT_D',
        editUsers: false,
        childCount: 1,
        roleChildren: [fakeRole({ id: '11', name: 'Leaf D1', roleKey: 'D1' })]
    }),
    fakeRole({
        id: '12',
        name: 'Root E',
        roleKey: 'ROOT_E',
        childCount: 1,
        roleChildren: [fakeRole({ id: '13', name: 'Leaf E1', roleKey: 'E1', editUsers: false })]
    })
];

/**
 * Structural shape returned by `$availableTree()`. Kept in the spec so
 * tests can walk the tree without reaching into the component's
 * native-private (`#`) fields — those aren't accessible via bracket
 * notation like `private` members are.
 */
interface AvailableNode {
    role: {
        id: string;
        roleKey: string;
        name: string;
        description: string;
        parent?: string;
        editUsers: boolean;
    };
    children: AvailableNode[];
}

function flatten(nodes: AvailableNode[]): AvailableNode[] {
    return nodes.flatMap((node) => [node, ...flatten(node.children)]);
}

function flattenTreeNodes(nodes: TreeNode[]): TreeNode[] {
    return nodes.flatMap((node) => [node, ...flattenTreeNodes(node.children ?? [])]);
}

describe('DotUsersRolesTabComponent', () => {
    let spectator: Spectator<DotUsersRolesTabComponent>;

    const createComponent = createComponentFactory({
        component: DotUsersRolesTabComponent,
        detectChanges: false,
        providers: [
            // The tab composes getRoots + flattenRoleHierarchy. Only Sub A1
            // reports childCount > 0 below the first level, so the walk
            // fetches it and nothing else — every other node is a known leaf
            // and gets pruned.
            mockProvider(DotRolesService, {
                getRoots: vi.fn().mockReturnValue(of(ROLE_ROOTS)),
                getById: vi.fn().mockImplementation((id: string) =>
                    of(
                        id === '2'
                            ? fakeRole({
                                  id: '2',
                                  name: 'Sub A1',
                                  roleKey: 'SUB_A1',
                                  childCount: 2,
                                  roleChildren: [
                                      fakeRole({ id: '3', name: 'Leaf A1a', roleKey: 'A1A' }),
                                      fakeRole({ id: '4', name: 'Leaf A1b', roleKey: 'A1B' })
                                  ]
                              })
                            : fakeRole({ id, roleChildren: [] })
                    )
                )
            }),
            mockProvider(DotHttpErrorManagerService, { handle: vi.fn() })
        ]
    });

    beforeEach(() => {
        spectator = createComponent();
        spectator.detectChanges();
    });

    /**
     * Look up a RoleOption from the current available tree. Only
     * returns roles still shown in the Available panel — for hidden
     * roles (already granted) tests can push straight to the granted
     * signal and inspect that instead.
     */
    function findAvailable(id: string): AvailableNode['role'] | undefined {
        const tree = spectator.component['$availableTree']() as AvailableNode[];

        return flatten(tree).find((n) => n.role.id === id)?.role;
    }

    describe('grantableByRole (via canSelectRole)', () => {
        it('roots with at least one grantable leaf surface a checkbox', () => {
            const rootA = findAvailable('1');
            const rootB = findAvailable('6');
            expect(spectator.component['canSelectRole'](rootA!)).toBe(true);
            expect(spectator.component['canSelectRole'](rootB!)).toBe(true);
        });

        it('editUsers=false leaves do NOT surface a checkbox', () => {
            const c1 = findAvailable('8');
            expect(spectator.component['canSelectRole'](c1!)).toBe(false);
        });

        it('parents still surface a checkbox when some descendants are non-grantable — as long as at least one is', () => {
            const rootC = findAvailable('7');
            expect(spectator.component['canSelectRole'](rootC!)).toBe(true);
        });

        it('a grantable parent surfaces a checkbox even when none of its children are grantable', () => {
            const rootE = findAvailable('12');
            expect(spectator.component['canSelectRole'](rootE!)).toBe(true);
        });

        it('an editUsers=false parent keeps a checkbox to bulk-select its grantable children', () => {
            const rootD = findAvailable('10');
            expect(spectator.component['canSelectRole'](rootD!)).toBe(true);
        });
    });

    describe('availableTree pruning', () => {
        it('lists every root initially', () => {
            const rootIds = (spectator.component['$availableTree']() as AvailableNode[]).map(
                (node) => node.role.id
            );
            expect(rootIds).toEqual(['1', '6', '7', '10', '12']);
        });

        it('drops Root B once granted', () => {
            spectator.component['$granted'].set(['6']); // Root B is a bare grantable leaf
            const rootIds = (spectator.component['$availableTree']() as AvailableNode[]).map(
                (node) => node.role.id
            );
            expect(rootIds).not.toContain('6');
        });

        it('drops Root A once it and every grantable role under it are granted', () => {
            spectator.component['$granted'].set(['1', '2', '3', '4', '5']);
            const rootIds = (spectator.component['$availableTree']() as AvailableNode[]).map(
                (node) => node.role.id
            );
            expect(rootIds).not.toContain('1');
        });

        it('keeps Root A and Sub A1 when only the leaves are granted — the parents are still grantable', () => {
            spectator.component['$granted'].set(['3', '4', '5']); // A1a, A1b, A2
            const flat = flatten(spectator.component['$availableTree']() as AvailableNode[]).map(
                (node) => node.role.id
            );
            expect(flat).toContain('1');
            expect(flat).toContain('2');
        });

        it('keeps Root A while at least one grantable leaf is still ungranted', () => {
            spectator.component['$granted'].set(['1', '2', '3', '4']); // A2 (id=5) still ungranted
            const rootIds = (spectator.component['$availableTree']() as AvailableNode[]).map(
                (node) => node.role.id
            );
            expect(rootIds).toContain('1');
        });

        it('excludedRoleKeys drops matching leaves from the tree entirely', () => {
            // Simulates the shell handing the shuttle the three
            // Access-toggle keys (`CMS Administrator`, back-end,
            // front-end). In the fixture Root B's key is `ROOT_B`, so
            // excluding it here mirrors the same shape: the leaf drops
            // out of Available and its checkbox drops out of the pool.
            //
            // Capture the internal RoleOption BEFORE the exclusion —
            // once the tree drops the leaf, `findAvailable('6')` would
            // return null and there'd be nothing to hand
            // `canSelectRole`. The RoleOption we capture is unchanged;
            // only the surrounding pool shrinks.
            const rootB = findAvailable('6');
            expect(rootB).not.toBeNull();

            spectator.setInput('excludedRoleKeys', ['ROOT_B']);
            const flat = flatten(spectator.component['$availableTree']() as AvailableNode[]).map(
                (node) => node.role.id
            );

            expect(flat).not.toContain('6');
            // isGrantable also honors the exclusion — the row can't
            // be checked from a parent's bulk-select either.
            expect(spectator.component['canSelectRole'](rootB!)).toBe(false);
        });
    });

    describe('p-tree selection sync', () => {
        it('$availableTreeNodes mirrors the pruned tree with selectable=false on non-grantable rows', () => {
            const nodes = spectator.component['$availableTreeNodes']();
            const rootC = nodes.find((node) => node.key === '7');
            const c1 = rootC?.children?.find((child) => child.key === '8');
            const c2 = rootC?.children?.find((child) => child.key === '9');

            // Root C has one grantable and one non-grantable leaf — the
            // container is still selectable (bulk-picks the grantable
            // one), but the editUsers=false leaf itself gets locked.
            expect(rootC?.selectable).toBe(true);
            expect(c1?.selectable).toBe(false);
            expect(c2?.selectable).toBe(true);
        });

        it('onTreeSelectionChange keeps a ticked parent and its grantable children, dropping editUsers=false ones', () => {
            const nodes = spectator.component['$availableTreeNodes']();
            const rootC = nodes.find((node) => node.key === '7');
            const c1 = rootC?.children?.find((child) => child.key === '8');
            const c2 = rootC?.children?.find((child) => child.key === '9');

            // Ticking a parent propagates down, so PrimeNG emits the
            // parent and every descendant — non-selectable ones included.
            // The parent is a role in its own right and must survive.
            spectator.component['onTreeSelectionChange']([rootC!, c1!, c2!]);

            expect(spectator.component['$selectedAvailable']()).toEqual(['7', '9']);
        });

        it('onTreeSelectionChange keeps every level of a ticked multi-level parent', () => {
            const nodes = spectator.component['$availableTreeNodes']();
            const rootA = nodes.find((node) => node.key === '1');
            const subtree = [rootA!, ...flattenTreeNodes(rootA!.children ?? [])];

            spectator.component['onTreeSelectionChange'](subtree);

            expect([...spectator.component['$selectedAvailable']()].sort()).toEqual([
                '1',
                '2',
                '3',
                '4',
                '5'
            ]);
        });

        it('onTreeSelectionChange drops an editUsers=false parent but keeps its grantable child', () => {
            const nodes = spectator.component['$availableTreeNodes']();
            const rootD = nodes.find((node) => node.key === '10');
            const d1 = rootD?.children?.find((child) => child.key === '11');

            spectator.component['onTreeSelectionChange']([rootD!, d1!]);

            expect(spectator.component['$selectedAvailable']()).toEqual(['11']);
        });

        it('does not propagate selection up, so ticking every child never selects the parent', () => {
            const tree = spectator.query(Tree);

            // Granting a parent hands the user more than its children do;
            // that has to be an explicit tick on the parent row.
            expect(tree?.propagateSelectionUp).toBe(false);
            expect(tree?.propagateSelectionDown).toBe(true);
        });

        it('onTreeSelectionChange accepts a single TreeNode object (single-mode fallback)', () => {
            const nodes = spectator.component['$availableTreeNodes']();
            const rootB = nodes.find((node) => node.key === '6');

            spectator.component['onTreeSelectionChange'](rootB!);

            expect(spectator.component['$selectedAvailable']()).toEqual(['6']);
        });
    });

    describe('grant / revoke', () => {
        it('grant() moves the selected leaves to the granted list and clears selection', () => {
            let emitted: string[] | undefined;
            spectator.component.grantedChange.subscribe((ids) => (emitted = ids));

            spectator.component['$selectedAvailable'].set(['3']); // Leaf A1a
            spectator.component['grant']();

            // Since #37218 the shuttle emits role IDs unconditionally
            // — no more roleKey fallback for keyless roles.
            expect(spectator.component['$granted']()).toContain('3');
            expect(spectator.component['$selectedAvailable']()).toEqual([]);
            // Tree selection has to reset in lockstep — otherwise the
            // next paint would still show the granted rows as checked.
            expect(spectator.component['$selectedTreeNodes']()).toEqual([]);
            expect(emitted).toContain('3');
        });

        it('grant() grants a selected parent and intermediate role, not only the leaves', () => {
            let emitted: string[] | undefined;
            spectator.component.grantedChange.subscribe((ids) => (emitted = ids));

            spectator.component['$selectedAvailable'].set(['1', '2', '3', '4', '5']);
            spectator.component['grant']();

            expect([...spectator.component['$granted']()].sort()).toEqual([
                '1',
                '2',
                '3',
                '4',
                '5'
            ]);
            expect(emitted).toContain('1');
            expect(emitted).toContain('2');
        });

        it('shows a parent role the user already holds in the granted list', () => {
            spectator.setInput('initialGrantedIds', ['2']); // Sub A1

            const granted = spectator.component['$grantedList']().map((role) => role.id);
            expect(granted).toEqual(['2']);
        });

        it('grant() never grants an editUsers=false role, parent or leaf', () => {
            spectator.component['$selectedAvailable'].set(['10', '11', '8']);
            spectator.component['grant']();

            expect(spectator.component['$granted']()).toEqual(['11']);
        });

        it('revoke() removes the selected granted ids and re-emits', () => {
            let emitted: string[] | undefined;
            spectator.component.grantedChange.subscribe((ids) => (emitted = ids));

            spectator.component['$granted'].set(['3', '4']); // A1a, A1b
            spectator.component['$selectedGranted'].set(['4']);
            spectator.component['revoke']();

            expect(spectator.component['$granted']()).toEqual(['3']);
            expect(emitted).toEqual(['3']);
        });
    });

    describe('service error path', () => {
        it('surfaces the error via httpErrorManager and leaves the panel empty', () => {
            const service = spectator.inject(DotRolesService, true);
            (service.getRoots as Mock).mockReturnValueOnce(throwError(() => new Error('boom')));

            const spec2 = createComponent();
            spec2.detectChanges();

            const errorManager = spec2.inject(DotHttpErrorManagerService, true);
            expect(errorManager.handle).toHaveBeenCalled();
            expect(spec2.component['$availableTree']()).toEqual([]);
            expect(spec2.component['$isLoading']()).toBe(false);
        });
    });
});
