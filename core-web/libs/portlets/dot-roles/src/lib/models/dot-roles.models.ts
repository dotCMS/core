import { TreeNode } from 'primeng/api';

import { DotRole, DotToolGroup } from '@dotcms/dotcms-models';

/**
 * Key of the synthetic "None (Top Level)" entry both parent pickers prepend to
 * their tree, so choosing a root role is an explicit pick rather than only the
 * absence of one.
 *
 * It is deliberately not a UUID: it must never collide with a real role id, and
 * it must never reach the API. {@link toParentRoleId} is what enforces the
 * latter.
 */
export const ROOT_PARENT_OPTION_KEY = '__root__';

/**
 * Translate a parent-picker selection into the `parentRoleId` the API expects.
 *
 * Both an empty picker and the explicit "None (Top Level)" entry mean the same
 * thing — a root role, `parentRoleId: null`. Letting the sentinel through as-is
 * would be sent as a real id and answered with a 404 "parent role not found".
 */
export function toParentRoleId(parent: TreeNode | null | undefined): string | null {
    const key = parent?.key;

    return !key || key === ROOT_PARENT_OPTION_KEY ? null : key;
}

// `DotRoleFormValue` moved to `@dotcms/dotcms-models` when create/update moved
// to the shared service. Re-exported so this portlet's call sites keep a
// single import for role types.
export type { DotRoleFormValue } from '@dotcms/dotcms-models';

/**
 * A node of the roles tree. Alias of the shared {@link DotRole} — the wire
 * shape is identical and there is one role model for the workspace.
 *
 * The names are kept because they carry the tree's intent at each call site
 * (a node in the hierarchy vs. the detail of the selected role) and because
 * the store, tree utils and components read better with them.
 *
 * Reminder for consumers: the backend hydrates only 2 levels per request, so
 * `roleChildren: []` is not evidence of a leaf — the store lazy-loads deeper
 * levels on `onNodeExpand`, and leaf status comes from `childCount`.
 */
export type DotRoleNode = DotRole;

/** Detail of the selected role. Same shape — see {@link DotRoleNode}. */
export type DotRoleDetail = DotRole;

/**
 * User row rendered in the Users tab table.
 *
 * `grantedFromRoleId` / `grantedFromRoleName` identify the ancestor role
 * where the user was directly granted. When it matches the currently-
 * selected role, the row is a direct grant and can be removed from this
 * tab; when it matches an ancestor, the row is inherited and can only
 * be removed by editing the ancestor role. The store walks the ancestor
 * chain via `RoleAPI.findRoleHierarchy` semantics to populate this.
 */
export interface DotRoleMember {
    readonly userId: string;
    readonly firstName: string;
    readonly lastName: string;
    readonly emailAddress: string;
    readonly grantedFromRoleId: string;
    readonly grantedFromRoleName: string;
}

/**
 * A tool group row in the Tools tab: the catalog entry plus whether the
 * selected role has it.
 *
 * `granted` is true if and only if the group is granted directly to the
 * selected role. Unlike `DotRoleMember`, there is no inherited case: the server
 * gives a user only the tool groups of the roles assigned to it directly
 * (`LayoutAPIImpl#loadLayoutsForUser`), so an ancestor's tool groups never
 * reach the role's members.
 */
export interface DotRoleToolGroupRow extends DotToolGroup {
    readonly granted: boolean;
}

export type DotRoleTab = 'users' | 'permissions' | 'tools';

// Re-export the shared component-status union so this portlet's status
// fields stay compatible with the rest of the codebase (CLAUDE.md rule).
export type { ComponentStatus as DotRolesStatus } from '@dotcms/dotcms-models';
