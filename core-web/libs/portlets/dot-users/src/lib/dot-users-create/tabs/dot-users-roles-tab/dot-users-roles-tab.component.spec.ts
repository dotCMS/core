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

    function availableNode(id: string): TreeNode {
        const node = flattenTreeNodes(spectator.component['$availableTreeNodes']()).find(
            (candidate) => candidate.key === id
        );
        if (!node) {
            throw new Error(`role ${id} is not in the Available panel`);
        }

        return node;
    }

    /**
     * Clicks a row's checkbox the way PrimeNG does with propagation off:
     * the emitted selection is the bound one plus or minus that row.
     */
    function toggle(id: string): void {
        const bound = spectator.component['$availableSelection']();
        const isSelected = bound.some((node) => node.key === id);
        spectator.component['onTreeSelectionChange'](
            isSelected ? bound.filter((node) => node.key !== id) : [...bound, availableNode(id)]
        );
    }

    function boundSelectionKeys(): string[] {
        return spectator.component['$availableSelection']()
            .map((node) => node.key ?? '')
            .sort();
    }

    describe('checkboxes (canSelectRole)', () => {
        it('grantable roles get a checkbox, parents included', () => {
            for (const id of ['1', '2', '6', '7', '11', '12']) {
                expect(spectator.component['canSelectRole'](findAvailable(id)!)).toBe(true);
            }
        });

        it('editUsers=false roles get none, whether leaf or parent', () => {
            for (const id of ['8', '10', '13']) {
                expect(spectator.component['canSelectRole'](findAvailable(id)!)).toBe(false);
            }
        });

        it('$availableTreeNodes marks the rows without a checkbox selectable=false', () => {
            expect(availableNode('7').selectable).toBe(true);
            expect(availableNode('8').selectable).toBe(false);
            expect(availableNode('9').selectable).toBe(true);
        });
    });

    describe('ticking in Available', () => {
        it('ticking a parent selects only the parent and shows its branch checked and disabled', () => {
            toggle('1');

            expect(spectator.component['$selectedAvailable']()).toEqual(['1']);
            expect(boundSelectionKeys()).toEqual(['1', '2', '3', '4', '5']);
            for (const id of ['2', '3', '4', '5']) {
                expect(availableNode(id).selectable).toBe(false);
            }
        });

        it('ticking every child never selects the parent', () => {
            toggle('3');
            toggle('4');

            expect(spectator.component['$selectedAvailable']()).toEqual(['3', '4']);
            expect(boundSelectionKeys()).toEqual(['3', '4']);
        });

        it('unticking a ticked parent clears its whole branch', () => {
            toggle('1');
            toggle('1');

            expect(spectator.component['$selectedAvailable']()).toEqual([]);
            expect(boundSelectionKeys()).toEqual([]);
        });

        it('ticking a parent replaces a child ticked before it', () => {
            toggle('3');
            toggle('2');

            expect(spectator.component['$selectedAvailable']()).toEqual(['2']);
        });

        it('turns propagation off in both directions on the Available tree', () => {
            const tree = spectator.query(Tree);

            expect(tree?.propagateSelectionUp).toBe(false);
            expect(tree?.propagateSelectionDown).toBe(false);
        });

        it('keeps a ticked role whose root the Available filter hides', () => {
            toggle('6'); // Root B
            spectator.component['onAvailableFilter']('Root C');
            toggle('7');

            expect([...spectator.component['$selectedAvailable']()].sort()).toEqual(['6', '7']);

            spectator.component['grant']();

            expect([...spectator.component['$granted']()].sort()).toEqual(['6', '7']);
        });

        it('onTreeSelectionChange accepts a single TreeNode object (single-mode fallback)', () => {
            spectator.component['onTreeSelectionChange'](availableNode('6'));

            expect(spectator.component['$selectedAvailable']()).toEqual(['6']);
        });
    });

    describe('availableTree pruning', () => {
        it('lists every root initially', () => {
            const rootIds = (spectator.component['$availableTree']() as AvailableNode[]).map(
                (node) => node.role.id
            );
            expect(rootIds).toEqual(['1', '6', '7', '10', '12']);
        });

        it('drops a granted leaf', () => {
            spectator.component['$granted'].set(['6']); // Root B is a bare grantable leaf
            const rootIds = (spectator.component['$availableTree']() as AvailableNode[]).map(
                (node) => node.role.id
            );
            expect(rootIds).not.toContain('6');
        });

        it('a granted parent leaves together with the branch it brings', () => {
            spectator.component['$granted'].set(['1']);
            const flat = flatten(spectator.component['$availableTree']() as AvailableNode[]).map(
                (node) => node.role.id
            );
            for (const id of ['1', '2', '3', '4', '5']) {
                expect(flat).not.toContain(id);
            }
        });

        it('keeps an ungranted parent when only its children are granted', () => {
            spectator.component['$granted'].set(['3', '4', '5']); // A1a, A1b, A2
            const flat = flatten(spectator.component['$availableTree']() as AvailableNode[]).map(
                (node) => node.role.id
            );
            expect(flat).toContain('1');
            expect(flat).toContain('2');
        });

        it('excludedRoleKeys drops matching leaves from the tree entirely', () => {
            // Simulates the shell handing the shuttle the three
            // Access-toggle keys (`CMS Administrator`, back-end,
            // front-end). In the fixture Root B's key is `ROOT_B`, so
            // excluding it here mirrors the same shape.
            //
            // Capture the internal RoleOption BEFORE the exclusion —
            // once the tree drops the leaf, `findAvailable('6')` would
            // return null and there'd be nothing to hand
            // `canSelectRole`.
            const rootB = findAvailable('6');
            expect(rootB).not.toBeNull();

            spectator.setInput('excludedRoleKeys', ['ROOT_B']);
            const flat = flatten(spectator.component['$availableTree']() as AvailableNode[]).map(
                (node) => node.role.id
            );

            expect(flat).not.toContain('6');
            // isGrantable also honors the exclusion.
            expect(spectator.component['canSelectRole'](rootB!)).toBe(false);
        });
    });

    describe('grant / revoke', () => {
        it('grant() moves the selected roles to the granted list and clears selection', () => {
            let emitted: string[] | undefined;
            spectator.component.grantedChange.subscribe((ids) => (emitted = ids));

            toggle('3'); // Leaf A1a
            spectator.component['grant']();

            expect(spectator.component['$granted']()).toEqual(['3']);
            expect(spectator.component['$selectedAvailable']()).toEqual([]);
            // The tree selection resets in lockstep — otherwise the next
            // paint would still show the granted rows as checked.
            expect(spectator.component['$availableSelection']()).toEqual([]);
            expect(emitted).toEqual(['3']);
        });

        it('granting a parent grants only the parent, with its branch nested under it as inherited', () => {
            let emitted: string[] | undefined;
            spectator.component.grantedChange.subscribe((ids) => (emitted = ids));

            toggle('1');
            spectator.component['grant']();

            expect(spectator.component['$granted']()).toEqual(['1']);
            expect(emitted).toEqual(['1']);

            const [rootA] = spectator.component['$grantedTreeNodes']();
            const nested = flattenTreeNodes(rootA.children ?? []);
            expect(rootA.key).toBe('1');
            expect(rootA.selectable).toBe(true);
            expect(nested.map((node) => node.key).sort()).toEqual(['2', '3', '4', '5']);
            expect(nested.every((node) => node.selectable === false)).toBe(true);
        });

        it('granting a parent lists a child held before under it, and keeps the child in the save', () => {
            let emitted: string[] | undefined;
            spectator.component.grantedChange.subscribe((ids) => (emitted = ids));
            spectator.component['$granted'].set(['3']);

            toggle('2');
            spectator.component['grant']();

            expect(spectator.component['$directGranted']()).toEqual(['2']);
            // The child may be assigned directly; the PUT would remove it if left out.
            expect(emitted).toEqual(['3', '2']);
        });

        it('lists inherited roles from the initial grants under their ancestor, not as grants', () => {
            // Children assigned on their own as well as through a granted
            // parent, plus an id the tree doesn't know (the personal role).
            spectator.setInput('initialGrantedIds', ['2', '3', '4', 'personal-role']);

            expect(spectator.component['$directGranted']()).toEqual(['2', 'personal-role']);
            expect(spectator.component['$grantedList']().map((role) => role.id)).toEqual(['2']);
            // Sub A1 plus the two leaves assigned on their own; not the personal role.
            expect(spectator.component['$grantedCount']()).toBe(3);
        });

        it('a direct grant nested under a granted ancestor keeps an enabled checkbox', () => {
            spectator.setInput('initialGrantedIds', ['1', '3']);

            const nested = flattenTreeNodes(
                spectator.component['$grantedTreeNodes']()[0].children ?? []
            );
            const selectable = nested.filter((node) => node.selectable).map((node) => node.key);
            expect(selectable).toEqual(['3']);
        });

        it('revoking a nested direct grant keeps the ancestor and lists the role as inherited', () => {
            let emitted: string[] | undefined;
            spectator.component.grantedChange.subscribe((ids) => (emitted = ids));
            spectator.setInput('initialGrantedIds', ['1', '3']);
            const leafA1a = flattenTreeNodes(spectator.component['$grantedTreeNodes']()).find(
                (node) => node.key === '3'
            );

            spectator.component['onGrantedTreeSelectionChange']([leafA1a!]);
            expect(
                spectator.component['$selectedGrantedTreeNodes']().map((node) => node.key)
            ).toEqual(['3']);
            spectator.component['revoke']();

            expect(emitted).toEqual(['1']);
            const nested = flattenTreeNodes(
                spectator.component['$grantedTreeNodes']()[0].children ?? []
            );
            expect(nested.find((node) => node.key === '3')?.selectable).toBe(false);
        });

        it('ticking a grant never selects a direct grant nested under it', () => {
            spectator.setInput('initialGrantedIds', ['1', '3']);
            spectator.detectChanges();
            const rootA = spectator.query(
                '[data-testid="users-roles-granted-body"] .p-tree-node-content'
            ) as HTMLElement;

            spectator.click(rootA);

            expect(spectator.component['$selectedGranted']()).toEqual(['1']);
        });

        it('shows the ancestor path of a grant that sits under ungranted roles', () => {
            spectator.setInput('initialGrantedIds', ['3', '6']); // Leaf A1a without its parents
            spectator.detectChanges();

            const paths = spectator.component['$grantedPaths']();
            expect(paths.get('3')).toBe('Root A › Sub A1');
            expect(paths.get('6')).toBe('');
            expect(spectator.queryAll('[data-testid="users-roles-granted-path"]')).toHaveLength(1);
        });

        it('an unrelated grant still sends the roles held under a granted ancestor', () => {
            let emitted: string[] | undefined;
            spectator.component.grantedChange.subscribe((ids) => (emitted = ids));
            spectator.setInput('initialGrantedIds', ['1', '2', 'personal-role']);

            toggle('6');
            spectator.component['grant']();

            expect(emitted).toEqual(['1', '2', 'personal-role', '6']);
        });

        it('the Granted filter finds a role nested under a granted ancestor', () => {
            spectator.setInput('initialGrantedIds', ['1', '6']);

            spectator.component['onGrantedFilter']('Leaf A1b');
            expect(spectator.component['$grantedList']().map((role) => role.id)).toEqual(['1']);
            expect(
                flattenTreeNodes(spectator.component['$grantedTreeNodes']()).map((node) => node.key)
            ).toContain('4');

            spectator.component['onGrantedFilter']('no such role');
            expect(spectator.component['$grantedList']()).toEqual([]);
        });

        it('the granted count ignores the Granted filter', () => {
            spectator.setInput('initialGrantedIds', ['2', '3', '6', 'personal-role']);
            spectator.component['onGrantedFilter']('Root B');

            expect(spectator.component['$grantedList']().map((role) => role.id)).toEqual(['6']);
            expect(spectator.component['$grantedCount']()).toBe(3);
        });

        it('keeps a ticked grant the Granted filter hides', () => {
            let emitted: string[] | undefined;
            spectator.component.grantedChange.subscribe((ids) => (emitted = ids));
            spectator.setInput('initialGrantedIds', ['1', '6', '11']);
            const grantedNode = (id: string) =>
                spectator.component['$grantedTreeNodes']().find((node) => node.key === id)!;

            spectator.component['onGrantedTreeSelectionChange']([grantedNode('6')]);
            spectator.component['onGrantedFilter']('Root A');
            spectator.component['onGrantedTreeSelectionChange']([grantedNode('1')]);

            expect([...spectator.component['$selectedGranted']()].sort()).toEqual(['1', '6']);

            spectator.component['revoke']();

            expect(emitted).toEqual(['11']);
        });

        it('revoking a parent brings back the branch the user only held through it', () => {
            let emitted: string[] | undefined;
            spectator.component.grantedChange.subscribe((ids) => (emitted = ids));
            spectator.setInput('initialGrantedIds', ['1', 'personal-role']);

            spectator.component['onGrantedTreeSelectionChange']([
                spectator.component['$grantedTreeNodes']()[0]
            ]);
            spectator.component['revoke']();

            expect(spectator.component['$granted']()).toEqual(['personal-role']);
            expect(emitted).toEqual(['personal-role']);
            expect(findAvailable('1')).toBeDefined();
            expect(findAvailable('3')).toBeDefined();
        });

        it('revoking a parent keeps a child that is also assigned on its own', () => {
            let emitted: string[] | undefined;
            spectator.component.grantedChange.subscribe((ids) => (emitted = ids));
            spectator.setInput('initialGrantedIds', ['1', '2', 'personal-role']);

            spectator.component['onGrantedTreeSelectionChange']([
                spectator.component['$grantedTreeNodes']()[0]
            ]);
            spectator.component['revoke']();

            expect(emitted).toEqual(['2', 'personal-role']);
            expect(spectator.component['$grantedList']().map((role) => role.id)).toEqual(['2']);
            // Sub A1's own branch stays granted; the rest of Root A comes back.
            expect(findAvailable('1')).toBeDefined();
            expect(findAvailable('5')).toBeDefined();
            expect(findAvailable('3')).toBeUndefined();
        });

        it('only direct grants can be selected for revoking', () => {
            spectator.component['$granted'].set(['1']);
            const [rootA] = spectator.component['$grantedTreeNodes']();

            spectator.component['onGrantedTreeSelectionChange']([rootA, ...(rootA.children ?? [])]);

            expect(spectator.component['$selectedGranted']()).toEqual(['1']);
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
