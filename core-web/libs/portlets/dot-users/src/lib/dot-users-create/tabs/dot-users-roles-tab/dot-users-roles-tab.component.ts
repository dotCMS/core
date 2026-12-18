import {
    ChangeDetectionStrategy,
    Component,
    DestroyRef,
    computed,
    effect,
    inject,
    input,
    output,
    signal
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';

import { TreeNode } from 'primeng/api';
import { ButtonModule } from 'primeng/button';
import { InputTextModule } from 'primeng/inputtext';
import { TreeModule } from 'primeng/tree';

import { switchMap, take } from 'rxjs/operators';

import {
    DotHttpErrorManagerService,
    DotMessageService,
    DotRolesService
} from '@dotcms/data-access';
import { DotRole } from '@dotcms/dotcms-models';
import { DotEmptyContainerComponent, DotMessagePipe, PrincipalConfiguration } from '@dotcms/ui';

import { flattenRoleHierarchy } from '../../../utils/dot-roles-hierarchy.utils';

/**
 * Internal shape the shuttle renders. Keeps the visual code decoupled
 * from `DotRole` so the tree walker/filter logic never has to
 * worry about optional API fields.
 */
interface RoleOption {
    id: string;
    roleKey: string;
    name: string;
    description: string;
    parent?: string;
    /**
     * Mirrors `Role.editUsers`. `false` means the backend refuses to
     * link users to this role — `RoleAPIImpl.addRoleToUser` throws
     * `Cannot alter users on this role`, which rolls back the whole
     * transactional PUT (including any profile edits). Treated as
     * "not grantable" in the shuttle so no checkbox is ever shown.
     */
    editUsers: boolean;
}

interface RoleTreeNode {
    role: RoleOption;
    level: number;
    children: RoleTreeNode[];
    hasVisibleDescendant: boolean;
}

/**
 * Roles tab (shuttle variant). Two-column picker with an "Available"
 * tree on the left and a "Granted" list on the right, arrows in the
 * middle to move selection across.
 *
 * The shell owns the source-of-truth `roles` list on the outbound
 * save payload — this component takes the initial granted role IDs
 * as an input and emits every change (also as IDs) through
 * `grantedChange`. Since #37218 the backend accepts both `roleKey`
 * and `id` on the users endpoint, so we send IDs unconditionally —
 * keyless custom roles that used to be dropped now round-trip
 * cleanly.
 */
@Component({
    selector: 'dot-users-roles-tab',
    imports: [
        FormsModule,
        ButtonModule,
        InputTextModule,
        TreeModule,
        DotEmptyContainerComponent,
        DotMessagePipe
    ],
    templateUrl: './dot-users-roles-tab.component.html',
    styleUrl: './dot-users-roles-tab.component.scss',
    changeDetection: ChangeDetectionStrategy.OnPush,
    host: { class: 'flex flex-col gap-4' }
})
export class DotUsersRolesTabComponent {
    readonly #rolesService = inject(DotRolesService);
    readonly #messageService = inject(DotMessageService);
    readonly #httpErrorManager = inject(DotHttpErrorManagerService);
    readonly #destroyRef = inject(DestroyRef);

    /**
     * Empty-state config for the granted panel. Uses the shared
     * `<dot-empty-container>` so the panel matches the app-wide empty
     * pattern (icon + title, centred) instead of a lone paragraph.
     * `security` material symbol reads as "roles/permissions" and
     * matches the tab's domain. Contact-us link stays off — this
     * empty state is a hint for the admin on the current dialog, not
     * a marketing surface.
     */
    protected readonly grantedEmptyConfig: PrincipalConfiguration = {
        title: this.#messageService.get('users.dialog.roles.granted.empty'),
        icon: 'shield_person',
        iconStyle: 'material-symbols-rounded'
    };

    /**
     * Role IDs the user currently holds — sourced from the parent
     * dialog's `getUserRoles` fetch. `granted` is seeded from this
     * value on the first non-empty change; subsequent parent
     * mutations don't clobber in-flight user edits.
     */
    readonly initialGrantedIds = input<string[]>([]);

    /**
     * Role keys the shell manages through a dedicated UI (typically
     * the Access-toggles on the profile tab). Roles matching these
     * keys are excluded from the shuttle entirely — from Available
     * and, defensively, from any granted seed too — so the shuttle
     * and the toggles never disagree on the same role. Per Adrian's
     * review on #37457: without this, granting `CMS Administrator`
     * from the shuttle for a user who wasn't previously an admin
     * would slip the id past the shell's initial-fetch-based strip
     * and land in the save payload while the toggle still reads OFF.
     */
    readonly excludedRoleKeys = input<readonly string[]>([]);

    /**
     * Emits the full set of currently granted role IDs every time
     * the user grants or revokes anything. The shell listens and
     * plugs the value into the save payload.
     */
    readonly grantedChange = output<string[]>();

    readonly #$allRoles = signal<RoleOption[]>([]);

    readonly #$excludedRoleIds = computed(() => {
        const keys = new Set(this.excludedRoleKeys());
        if (keys.size === 0) {
            return new Set<string>();
        }

        return new Set(
            this.#$allRoles()
                .filter((role) => keys.has(role.roleKey))
                .map((role) => role.id)
        );
    });
    readonly #$rolesById = computed(() => {
        const map = new Map<string, RoleOption>();
        for (const role of this.#$allRoles()) {
            map.set(role.id, role);
        }

        return map;
    });

    /**
     * Whether the role itself can be granted: its backend `editUsers`
     * flag isn't `false` and its key isn't in `excludedRoleKeys`.
     * Parents count — a user holding a child role does not inherit the
     * parent (inheritance only flows parent → child), so a ticked parent
     * has to be granted as itself. `editUsers=false` roles are refused
     * because `addRoleToUser` throws on them and rolls the whole
     * transactional PUT back. Shell-managed roles are refused so a
     * parent's bulk-select can't grant them either.
     */
    private isGrantable(role: RoleOption): boolean {
        if (this.#$excludedRoleIds().has(role.id)) {
            return false;
        }

        return role.editUsers !== false;
    }

    /**
     * For every role in the tree, the IDs of the grantable roles in its
     * subtree: itself when grantable, plus every grantable descendant.
     * Precomputed once per `allRoles` change so checkbox state and the
     * pruning of the Available panel are O(1) per row.
     *
     * A branch with no grantable role anywhere (every role
     * `editUsers=false`) maps to an empty list, so no checkbox anywhere.
     */
    readonly #$grantableByRole = computed(() => {
        const roles = this.#$allRoles();
        const childrenByParent = new Map<string, RoleOption[]>();
        for (const role of roles) {
            const key = role.parent ?? '__root__';
            const bucket = childrenByParent.get(key) ?? [];
            bucket.push(role);
            childrenByParent.set(key, bucket);
        }

        const cache = new Map<string, string[]>();
        const collect = (role: RoleOption): string[] => {
            const cached = cache.get(role.id);
            if (cached) {
                return cached;
            }

            const collected: string[] = this.isGrantable(role) ? [role.id] : [];
            for (const child of childrenByParent.get(role.id) ?? []) {
                collected.push(...collect(child));
            }
            cache.set(role.id, collected);

            return collected;
        };

        for (const role of roles) {
            collect(role);
        }

        return cache;
    });

    /**
     * A row shows a checkbox iff its subtree contains at least one
     * grantable role, itself included. A grantable parent grants itself
     * plus its grantable descendants; an `editUsers=false` parent still
     * bulk-selects its grantable descendants; branches where nothing is
     * grantable get no checkbox anywhere.
     */
    protected canSelectRole(role: RoleOption): boolean {
        return (this.#$grantableByRole().get(role.id) ?? []).length > 0;
    }

    protected readonly $granted = signal<string[]>([]);
    protected readonly $selectedAvailable = signal<string[]>([]);
    protected readonly $selectedGranted = signal<string[]>([]);
    protected readonly $availableFilter = signal('');
    protected readonly $grantedFilter = signal('');
    protected readonly $collapsed = signal<Record<string, boolean>>({});
    protected readonly $isLoading = signal(false);

    /**
     * Flat forest of root role trees. There's no artificial "System"
     * vs "Custom" grouping — the backend's root roles already act as
     * the top-level buckets (e.g. `System`, `Categories`, `Intranet`,
     * `Publisher / Legal`) and their `roleChildren` come nested from
     * the load-children endpoint the service consumes.
     */
    protected readonly $availableTree = computed<RoleTreeNode[]>(() => {
        const query = this.$availableFilter().toLowerCase().trim();
        const grantedIds = new Set(this.$granted());
        const grantableByRole = this.#$grantableByRole();
        const excludedIds = this.#$excludedRoleIds();

        // A role stays in the tree if either:
        //   - nothing in its subtree is grantable (workflow-only
        //     branches, `editUsers=false` leaves — nothing to move,
        //     so nothing to drop), or
        //   - it, or a grantable role under it, hasn't been granted
        //     yet.
        // So a granted leaf moves to the right, and a granted parent
        // lingers on the left only while it still holds something to
        // grant.
        const hasRemainingGrantable = (roleId: string): boolean => {
            const grantable = grantableByRole.get(roleId) ?? [];
            if (grantable.length === 0) {
                return true;
            }

            return grantable.some((id) => !grantedIds.has(id));
        };

        // Excluded (shell-managed) roles never appear in the shuttle.
        const pool = this.#$allRoles().filter(
            (role) => !excludedIds.has(role.id) && hasRemainingGrantable(role.id)
        );
        const byParent = new Map<string, RoleOption[]>();
        for (const role of pool) {
            const key = role.parent ?? '__root__';
            const bucket = byParent.get(key) ?? [];
            bucket.push(role);
            byParent.set(key, bucket);
        }

        const buildTree = (role: RoleOption, level: number): RoleTreeNode => {
            const rawChildren = byParent.get(role.id) ?? [];
            const childNodes = rawChildren.map((child) => buildTree(child, level + 1));
            const matchesSelf = !query || role.name.toLowerCase().includes(query);
            const hasVisibleDescendant = childNodes.some(
                (node) => node.hasVisibleDescendant || node.role.name.toLowerCase().includes(query)
            );

            return {
                role,
                level,
                children: childNodes,
                hasVisibleDescendant: matchesSelf || hasVisibleDescendant
            };
        };

        return (byParent.get('__root__') ?? [])
            .map((role) => buildTree(role, 0))
            .filter(
                (node) =>
                    !query ||
                    node.role.name.toLowerCase().includes(query) ||
                    node.hasVisibleDescendant
            );
    });

    /**
     * PrimeNG-shaped mirror of `$availableTree`. Rebuilt whenever the
     * pruned tree changes (filter typed, roles granted / revoked) so
     * `<p-tree>` stays declarative. Non-grantable rows (workflow-only
     * branches or `editUsers=false` leaves) get `selectable=false` so
     * the checkbox column stays blank on them — same rule the
     * hand-rolled tree enforced via `canSelectRole`.
     *
     * The expanded flag is seeded from `$collapsed` so a filter that
     * hides + restores a branch preserves the user's open/closed
     * choice across renders.
     */
    protected readonly $availableTreeNodes = computed<TreeNode[]>(() =>
        this.buildTreeNodes(this.$availableTree())
    );

    /**
     * PrimeNG selection is stored as a TreeNode array. We keep it as
     * the UI source of truth for the `<p-tree>` binding and derive
     * `$selectedAvailable` (the role-id source used by `grant()`) on
     * every change.
     */
    protected readonly $selectedTreeNodes = signal<TreeNode[]>([]);

    protected readonly $grantedList = computed<RoleOption[]>(() => {
        const query = this.$grantedFilter().toLowerCase().trim();
        const map = this.#$rolesById();
        const list: RoleOption[] = [];
        for (const id of this.$granted()) {
            const role = map.get(id);
            if (role && (!query || role.name.toLowerCase().includes(query))) {
                list.push(role);
            }
        }

        return list;
    });

    /**
     * Flat forest of granted roles for `<p-tree>`. Same shape as the
     * available side (no children) so both panels render with identical
     * PrimeNG chrome — matching checkboxes, row padding, hover and
     * selection colours — instead of a hand-rolled row list that never
     * quite catches up with the theme.
     */
    protected readonly $grantedTreeNodes = computed<TreeNode[]>(() =>
        this.$grantedList().map((role) => ({
            key: role.id,
            label: role.name,
            data: role,
            selectable: true
        }))
    );

    /**
     * PrimeNG selection binding for the granted tree. Reconstructed
     * from `$selectedGranted` (id source of truth) whenever either the
     * selection or the visible node set changes — this lets `revoke()`
     * clear the visible checkboxes just by clearing the id set.
     */
    protected readonly $selectedGrantedTreeNodes = computed<TreeNode[]>(() => {
        const selected = new Set(this.$selectedGranted());

        return this.$grantedTreeNodes().filter((node) => selected.has(node.key ?? ''));
    });

    protected readonly $grantedCount = computed(() => this.$granted().length);
    protected readonly $canGrant = computed(() => this.$selectedAvailable().length > 0);
    protected readonly $canRevoke = computed(() => this.$selectedGranted().length > 0);

    constructor() {
        this.loadRoles();

        // Seed the local `granted` signal from the parent's
        // `initialGrantedIds` exactly once, the first time it delivers
        // a non-empty value. Later parent mutations don't clobber
        // in-flight user edits.
        let seeded = false;
        effect(() => {
            const ids = this.initialGrantedIds();
            if (seeded) {
                return;
            }
            if (ids.length > 0) {
                this.$granted.set([...ids]);
                seeded = true;
            }
        });
    }

    protected onAvailableFilter(value: string): void {
        this.$availableFilter.set(value);
    }

    protected onGrantedFilter(value: string): void {
        this.$grantedFilter.set(value);
    }

    /**
     * Records a node's expand/collapse state from `<p-tree>` events so
     * a filter that hides + restores a branch preserves what the user
     * had open. p-tree emits both `onNodeExpand` and `onNodeCollapse`.
     */
    protected onNodeExpand(event: { node: TreeNode }): void {
        const key = event.node.key;
        if (key) {
            this.$collapsed.update((state) => ({ ...state, [key]: false }));
        }
    }

    protected onNodeCollapse(event: { node: TreeNode }): void {
        const key = event.node.key;
        if (key) {
            this.$collapsed.update((state) => ({ ...state, [key]: true }));
        }
    }

    /**
     * PrimeNG `(selectionChange)` handler for the granted-side tree.
     * The granted forest is flat (no parents) so every emitted node is
     * a leaf — dropping any node with a nullish key is defensive; in
     * practice `$grantedTreeNodes` always sets one.
     */
    protected onGrantedTreeSelectionChange(selection: TreeNode | TreeNode[] | null): void {
        const nodes = Array.isArray(selection) ? selection : selection ? [selection] : [];
        this.$selectedGranted.set(nodes.map((node) => node.key ?? '').filter((key) => !!key));
    }

    /**
     * PrimeNG `(selectionChange)` handler. Stores the raw TreeNode
     * array for the `<p-tree>` binding and derives the role-id list
     * for `grant()`. Ticking a parent propagates down, so the array
     * holds the parent and every descendant — including the ones
     * `isGrantable` refuses (`editUsers=false`), which are dropped
     * here. Selection does not propagate up (see the template), so a
     * parent is only in the array when its own row was ticked.
     */
    protected onTreeSelectionChange(selection: TreeNode | TreeNode[] | null): void {
        const nodes = Array.isArray(selection) ? selection : selection ? [selection] : [];
        this.$selectedTreeNodes.set(nodes);
        const roleIds = nodes
            .filter((node) => !!node.data && this.isGrantable(node.data as RoleOption))
            .map((node) => (node.data as RoleOption).id);
        this.$selectedAvailable.set(roleIds);
    }

    /**
     * Moves the selected roles to the granted list and emits the new
     * set through `grantedChange`.
     */
    protected grant(): void {
        const selectedIds = new Set(this.$selectedAvailable());
        if (selectedIds.size === 0) {
            return;
        }
        const roles = this.#$allRoles();
        // `selectedAvailable` only ever holds grantable ids (see
        // onTreeSelectionChange); the isGrantable check is kept as
        // defence-in-depth in case anything slipped in between
        // renders (e.g. tree refetch demoted a role).
        const idsToAdd = roles
            .filter((role) => selectedIds.has(role.id) && this.isGrantable(role))
            .map((role) => role.id);
        this.$granted.update((current) => Array.from(new Set([...current, ...idsToAdd])));
        this.$selectedAvailable.set([]);
        this.$selectedTreeNodes.set([]);
        this.grantedChange.emit(this.$granted());
    }

    protected revoke(): void {
        const toRemove = new Set(this.$selectedGranted());
        if (toRemove.size === 0) {
            return;
        }
        this.$granted.update((current) => current.filter((id) => !toRemove.has(id)));
        this.$selectedGranted.set([]);
        this.grantedChange.emit(this.$granted());
    }

    /**
     * Walks the pruned `$availableTree` and produces the TreeNode
     * array `<p-tree>` consumes. Deliberately no icon on any node —
     * icons were dropped per the design pass.
     */
    private buildTreeNodes(nodes: RoleTreeNode[]): TreeNode[] {
        return nodes.map((node) => ({
            key: node.role.id,
            label: node.role.name,
            data: node.role,
            selectable: this.canSelectRole(node.role),
            expanded: !this.$collapsed()[node.role.id],
            children: this.buildTreeNodes(node.children)
        }));
    }

    private loadRoles(): void {
        this.$isLoading.set(true);
        this.#rolesService
            .getRoots(true)
            .pipe(
                switchMap((roots) =>
                    flattenRoleHierarchy(roots, (id) => this.#rolesService.getById(id, true))
                ),
                take(1),
                takeUntilDestroyed(this.#destroyRef)
            )
            .subscribe({
                next: (roles) => {
                    // Keep every role in the display tree — some
                    // organizational parents (e.g. `Categories`,
                    // `Publisher / Legal`) don't have a roleKey but
                    // still need to render so their children have a
                    // parent node. Roles without a key are just not
                    // grantable when the backend refuses via
                    // `editUsers=false` (see the `grant()` filter).
                    this.#$allRoles.set(roles.map((role) => toRoleOption(role)));
                    this.$isLoading.set(false);
                },
                error: (error) => {
                    this.#httpErrorManager.handle(error);
                    this.$isLoading.set(false);
                }
            });
    }
}

function toRoleOption(role: DotRole): RoleOption {
    return {
        id: role.id,
        roleKey: (role.roleKey ?? '').trim(),
        name: role.name ?? '(unnamed role)',
        description: role.description ?? '',
        parent: role.parent && role.parent.length > 0 ? role.parent : undefined,
        // Backend returns `editUsers` on every role; treat missing as
        // permissive (true) so we don't accidentally hide grantable
        // roles when the API shape shifts.
        editUsers: role.editUsers !== false
    };
}
