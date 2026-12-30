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
     * Role IDs assigned to the user directly — sourced from the parent
     * dialog's `getForUser(userId, false)` fetch. `granted` is seeded from this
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

    /** Children of every role, keyed by parent ID (`__root__` for roots). */
    readonly #$childrenByParent = computed(() => {
        const map = new Map<string, RoleOption[]>();
        for (const role of this.#$allRoles()) {
            const key = role.parent ?? '__root__';
            const bucket = map.get(key) ?? [];
            bucket.push(role);
            map.set(key, bucket);
        }

        return map;
    });

    /**
     * Every role below each role, at any depth — what a user holding
     * that role inherits (inheritance only flows parent → child).
     */
    readonly #$descendantsByRole = computed(() => {
        const childrenByParent = this.#$childrenByParent();
        const cache = new Map<string, string[]>();
        const collect = (roleId: string): string[] => {
            const cached = cache.get(roleId);
            if (cached) {
                return cached;
            }

            const collected: string[] = [];
            for (const child of childrenByParent.get(roleId) ?? []) {
                collected.push(child.id, ...collect(child.id));
            }
            cache.set(roleId, collected);

            return collected;
        };

        for (const role of this.#$allRoles()) {
            collect(role.id);
        }

        return cache;
    });

    /**
     * Whether the role itself can be granted: its backend `editUsers`
     * flag isn't `false` and its key isn't in `excludedRoleKeys`.
     * Parents count — a user holding a child role does not inherit the
     * parent, so a parent has to be granted as itself. `editUsers=false`
     * roles are refused because `addRoleToUser` throws on them and rolls
     * the whole transactional PUT back.
     *
     * Only the excluded role itself is refused, not its ancestors:
     * granting an ancestor of `CMS Administrator` or the back-end /
     * front-end user roles would hand them over through inheritance and
     * get around the Access toggles. That can't happen today only
     * because they sit under `System`, which is created with
     * `edit_users=false` (`Task00003CreateSystemRoles`).
     */
    private isGrantable(role: RoleOption): boolean {
        if (this.#$excludedRoleIds().has(role.id)) {
            return false;
        }

        return role.editUsers !== false;
    }

    /** Every role the given roles bring with them through inheritance. */
    private inheritedFrom(roleIds: Iterable<string>): Set<string> {
        const descendantsByRole = this.#$descendantsByRole();
        const inherited = new Set<string>();
        for (const id of roleIds) {
            for (const descendant of descendantsByRole.get(id) ?? []) {
                inherited.add(descendant);
            }
        }

        return inherited;
    }

    /**
     * For every role in the tree, the IDs of the grantable roles in its
     * subtree: itself when grantable, plus every grantable descendant.
     * Used to prune the Available panel: a branch with no grantable role
     * anywhere maps to an empty list.
     */
    readonly #$grantableByRole = computed(() => {
        const descendantsByRole = this.#$descendantsByRole();
        const rolesById = this.#$rolesById();
        const map = new Map<string, string[]>();
        for (const role of this.#$allRoles()) {
            map.set(
                role.id,
                [role.id, ...(descendantsByRole.get(role.id) ?? [])].filter((id) => {
                    const candidate = rolesById.get(id);

                    return !!candidate && this.isGrantable(candidate);
                })
            );
        }

        return map;
    });

    protected readonly $granted = signal<string[]>([]);
    protected readonly $selectedAvailable = signal<string[]>([]);
    protected readonly $selectedGranted = signal<string[]>([]);
    protected readonly $availableFilter = signal('');
    protected readonly $grantedFilter = signal('');
    protected readonly $collapsed = signal<Record<string, boolean>>({});
    protected readonly $isLoading = signal(false);

    /**
     * Roles the user holds through a granted ancestor, listed under it in
     * Granted. `$granted` holds the direct grants only (the shell loads
     * them with `includeImplicitRoles=false`), so a role in both sets is
     * also assigned on its own: it stays in the save, since the PUT
     * removes every direct grant it isn't sent, and it keeps its own row
     * once the ancestor is revoked.
     */
    readonly #$inheritedIds = computed(() => this.inheritedFrom(this.$granted()));

    /**
     * The roles shown as grants of their own: `$granted` minus the
     * inherited ones. IDs the tree doesn't know (e.g. the user's
     * personal role) are kept as they are.
     */
    protected readonly $directGranted = computed(() => {
        const inherited = this.#$inheritedIds();

        return this.$granted().filter((id) => !inherited.has(id));
    });

    /**
     * Roles under a ticked row in the Available panel. Ticking a parent
     * selects only the parent; its descendants render checked and
     * disabled because granting the parent hands them over anyway.
     */
    readonly #$impliedBySelection = computed(() => this.inheritedFrom(this.$selectedAvailable()));

    /**
     * A row gets a checkbox when the role itself can be granted and no
     * ticked ancestor already covers it. Checkboxes are independent:
     * there is no "select every child" on a parent row.
     */
    protected canSelectRole(role: RoleOption): boolean {
        return this.isGrantable(role) && !this.#$impliedBySelection().has(role.id);
    }

    /**
     * Flat forest of root role trees. There's no artificial "System"
     * vs "Custom" grouping — the backend's root roles already act as
     * the top-level buckets (e.g. `System`, `Categories`, `Intranet`,
     * `Publisher / Legal`) and their `roleChildren` come nested from
     * the load-children endpoint the service consumes.
     */
    protected readonly $availableTree = computed<RoleTreeNode[]>(() => {
        const query = this.$availableFilter().toLowerCase().trim();
        // A granted role and everything it brings with it leave the
        // panel together; revoking the role brings the branch back.
        const covered = new Set([...this.$granted(), ...this.#$inheritedIds()]);
        const grantableByRole = this.#$grantableByRole();
        const excludedIds = this.#$excludedRoleIds();

        // A role that isn't covered stays in the tree if either:
        //   - nothing in its subtree is grantable (workflow-only
        //     branches, `editUsers=false` leaves — nothing to move,
        //     so nothing to drop), or
        //   - it, or a grantable role under it, can still be granted.
        const hasRemainingGrantable = (roleId: string): boolean => {
            const grantable = grantableByRole.get(roleId) ?? [];
            if (grantable.length === 0) {
                return true;
            }

            return grantable.some((id) => !covered.has(id));
        };

        // Excluded (shell-managed) roles never appear in the shuttle.
        const pool = this.#$allRoles().filter(
            (role) =>
                !excludedIds.has(role.id) && !covered.has(role.id) && hasRemainingGrantable(role.id)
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
     * pruned tree or the selection changes so `<p-tree>` stays
     * declarative. Rows `canSelectRole` refuses get `selectable=false`,
     * which renders their checkbox disabled.
     *
     * The expanded flag is seeded from `$collapsed` so a filter that
     * hides + restores a branch preserves the user's open/closed
     * choice across renders.
     */
    protected readonly $availableTreeNodes = computed<TreeNode[]>(() =>
        this.buildTreeNodes(this.$availableTree())
    );

    /**
     * Selection binding for the Available `<p-tree>`: the ticked rows
     * plus the rows they imply, so a ticked parent shows its branch
     * checked. PrimeNG matches selected nodes by key, so rebuilding the
     * nodes between renders keeps the checkmarks in place.
     */
    protected readonly $availableSelection = computed<TreeNode[]>(() => {
        const keys = new Set([...this.$selectedAvailable(), ...this.#$impliedBySelection()]);

        return flattenTreeNodes(this.$availableTreeNodes()).filter((node) =>
            keys.has(node.key ?? '')
        );
    });

    /**
     * Direct grants the tree knows, narrowed by the Granted filter. A grant
     * stays when its own name or the name of any role nested under it
     * matches, so searching for an inherited role finds its granted
     * ancestor; the whole branch is shown, as in Available.
     */
    protected readonly $grantedList = computed<RoleOption[]>(() => {
        const query = this.$grantedFilter().toLowerCase().trim();
        const map = this.#$rolesById();
        const descendantsByRole = this.#$descendantsByRole();
        const matches = (id: string): boolean => !!map.get(id)?.name.toLowerCase().includes(query);
        const list: RoleOption[] = [];
        for (const id of this.$directGranted()) {
            const role = map.get(id);
            if (
                role &&
                (!query ||
                    matches(id) ||
                    (descendantsByRole.get(id) ?? []).some((descendant) => matches(descendant)))
            ) {
                list.push(role);
            }
        }

        return list;
    });

    /**
     * For each top-level row in Granted, the names of its ancestors from
     * the root down, joined for display. A child granted without its
     * parent shows where it sits in the tree, and two roles with the same
     * name in different branches can be told apart. Root roles map to an
     * empty string.
     */
    protected readonly $grantedPaths = computed(() => {
        const rolesById = this.#$rolesById();
        const paths = new Map<string, string>();
        for (const role of this.$grantedList()) {
            const ancestors: string[] = [];
            let parent = role.parent ? rolesById.get(role.parent) : undefined;
            while (parent) {
                ancestors.unshift(parent.name);
                parent = parent.parent ? rolesById.get(parent.parent) : undefined;
            }
            paths.set(role.id, ancestors.join(' › '));
        }

        return paths;
    });

    /**
     * Granted roles for `<p-tree>`: one row per direct grant, with the
     * roles it brings through inheritance nested under it. A nested role
     * that is also assigned on its own keeps an enabled checkbox, so it
     * reads as a grant and can be revoked without touching its ancestor;
     * the rest are disabled rows.
     */
    protected readonly $grantedTreeNodes = computed<TreeNode[]>(() => {
        const childrenByParent = this.#$childrenByParent();
        const granted = new Set(this.$granted());
        const inheritedNodes = (roleId: string): TreeNode[] =>
            (childrenByParent.get(roleId) ?? []).map((child) => ({
                key: child.id,
                label: child.name,
                data: child,
                selectable: granted.has(child.id),
                expanded: true,
                children: inheritedNodes(child.id)
            }));

        return this.$grantedList().map((role) => ({
            key: role.id,
            label: role.name,
            data: role,
            selectable: true,
            expanded: true,
            children: inheritedNodes(role.id)
        }));
    });

    /**
     * PrimeNG selection binding for the granted tree. Reconstructed
     * from `$selectedGranted` (id source of truth) whenever either the
     * selection or the visible node set changes — this lets `revoke()`
     * clear the visible checkboxes just by clearing the id set. Walks the
     * nested rows too, where a direct grant under a granted ancestor sits.
     */
    protected readonly $selectedGrantedTreeNodes = computed<TreeNode[]>(() => {
        const selected = new Set(this.$selectedGranted());

        return flattenTreeNodes(this.$grantedTreeNodes()).filter((node) =>
            selected.has(node.key ?? '')
        );
    });

    /**
     * Every direct grant the tree knows, including one nested under a
     * granted ancestor, regardless of the Granted filter, so the count
     * matches what is saved, doesn't move while typing and leaves out the
     * personal role.
     */
    protected readonly $grantedCount = computed(() => {
        const rolesById = this.#$rolesById();

        return this.$granted().filter((id) => rolesById.has(id)).length;
    });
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
     * Only direct grants are selectable, top-level or nested, so only they
     * reach `$selectedGranted`; the filter is defensive.
     *
     * The emitted array only holds rows the Granted filter shows, so
     * ticked grants the filter hides are carried over.
     */
    protected onGrantedTreeSelectionChange(selection: TreeNode | TreeNode[] | null): void {
        const nodes = Array.isArray(selection) ? selection : selection ? [selection] : [];
        const granted = new Set(this.$granted());
        const visible = new Set(
            flattenTreeNodes(this.$grantedTreeNodes()).map((node) => node.key ?? '')
        );
        const hidden = this.$selectedGranted().filter((id) => !visible.has(id));
        this.$selectedGranted.set([
            ...hidden,
            ...nodes.map((node) => node.key ?? '').filter((key) => !!key && granted.has(key))
        ]);
    }

    /**
     * PrimeNG `(selectionChange)` handler for the Available tree.
     * Selection doesn't propagate either way (see the template), so the
     * array is the bound selection plus or minus the clicked row. The
     * bound selection includes the rows implied by a ticked parent; they
     * are dropped here, so unticking the parent clears its branch too.
     * Roles `isGrantable` refuses, and roles a ticked ancestor already
     * covers, never reach `$selectedAvailable`.
     *
     * The emitted array only holds rows the Available filter shows, so
     * ticked roles under a root the filter hides are carried over.
     */
    protected onTreeSelectionChange(selection: TreeNode | TreeNode[] | null): void {
        const nodes = Array.isArray(selection) ? selection : selection ? [selection] : [];
        const previouslyImplied = this.#$impliedBySelection();
        const visible = new Set(
            flattenTreeNodes(this.$availableTreeNodes()).map((node) => node.key ?? '')
        );
        const hidden = this.$selectedAvailable().filter((id) => !visible.has(id));
        const roleIds = [
            ...hidden,
            ...nodes
                .filter(
                    (node) =>
                        !!node.data &&
                        this.isGrantable(node.data as RoleOption) &&
                        !previouslyImplied.has((node.data as RoleOption).id)
                )
                .map((node) => (node.data as RoleOption).id)
        ];
        const implied = this.inheritedFrom(roleIds);
        this.$selectedAvailable.set(roleIds.filter((id) => !implied.has(id)));
    }

    /**
     * Grants the ticked roles and emits `$granted` through
     * `grantedChange`. A role the user already held that the newly
     * granted ones cover is listed under them from now on, but stays in
     * the save so a direct assignment isn't removed.
     */
    protected grant(): void {
        const selectedIds = new Set(this.$selectedAvailable());
        if (selectedIds.size === 0) {
            return;
        }
        // `selectedAvailable` only ever holds grantable ids (see
        // onTreeSelectionChange); the isGrantable check is kept as
        // defence-in-depth in case anything slipped in between
        // renders (e.g. tree refetch demoted a role).
        const idsToAdd = this.#$allRoles()
            .filter((role) => selectedIds.has(role.id) && this.isGrantable(role))
            .map((role) => role.id);
        this.$granted.update((current) => Array.from(new Set([...current, ...idsToAdd])));
        this.$selectedAvailable.set([]);
        this.grantedChange.emit(this.$granted());
    }

    /**
     * Revokes the ticked direct grants and emits the rest of `$granted`
     * through `grantedChange`. The roles the user only held through them
     * go back to Available; one that is also assigned on its own stays
     * granted and gets its own row. Revoking a nested direct grant leaves
     * it under its ancestor as an inherited row.
     */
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

function flattenTreeNodes(nodes: TreeNode[]): TreeNode[] {
    return nodes.flatMap((node) => [node, ...flattenTreeNodes(node.children ?? [])]);
}
