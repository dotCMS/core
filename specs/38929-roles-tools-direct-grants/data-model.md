# Data Model: Roles Tools tab shows only the role's own tool groups

No server-side or persisted model changes. Only the Tools tab's view model changes.

## DotRoleToolGroupRow (`core-web/libs/portlets/dot-roles/src/lib/models/dot-roles.models.ts`)

A row in the Tools tab: a catalog tool group plus whether the selected role has it.

| Field | Type | Before | After |
|-------|------|--------|-------|
| *(all `DotToolGroup` fields)* | — | from the catalog | unchanged |
| `granted` | `boolean` | granted to the role **or any ancestor** | granted **directly** to the selected role |
| `grantedFromRoleId` | `string \| null` | role (or closest ancestor) that grants it | **removed** |
| `grantedFromRoleName` | `string \| null` | name of that role | **removed** |

**Rules**

- `granted` is true if and only if the group's id is in `GET /api/v1/roles/{selectedRoleId}/layouts`.
- A row is locked only when the role does not allow layout edits (`canEditRoleLayouts()` false) or a
  save is in flight (`toolGroupsSaving()`).
- The POST payload (`POST /api/v1/roles/layouts`, `{ roleId, layoutIds }`) is the full set of ids
  with `granted: true` after the toggle (full replace, unchanged).

## Store state (`dot-roles.store.ts`)

Unchanged slice shape: `toolGroups: DotRoleToolGroupRow[]`, `toolGroupsStatus`,
`toolGroupsSaving`. `toolGroupCount` still counts `granted` rows, which now are the direct grants.

**`toolGroupsStatus` transitions**

| From | Event | To |
|------|-------|----|
| INIT / LOADED | load (not silent) | LOADING |
| LOADING / LOADED | catalog and role grants both returned, role still selected | LOADED |
| any | catalog or role grants failed | ERROR |

Removed transitions: "role not found in tree/search → ERROR" and "an ancestor's grants failed →
ERROR".
