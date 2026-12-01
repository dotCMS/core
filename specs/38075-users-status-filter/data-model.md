# Data Model: Status filter on the Users list

**Feature**: [spec.md](./spec.md) · **Date**: 2026-12-01

No schema change. The feature reads an existing column and adds one optional criterion to the list
query, carried through existing objects.

## Existing data used

| Where | Field | Type | Meaning |
|-------|-------|------|---------|
| table `user_` | `active_` | boolean | `true`: the account can sign in. `false`: deactivated. Set by the edit dialog and the bulk activate/deactivate actions. |
| REST row (`/api/v1/users/filter` item) | `active` | boolean | Same value; already rendered as the "Inactive" badge. Only sent to full-profile callers (`UserPaginator.canReadFullProfile`). |
| `DotCurrentUser` (frontend, `GlobalStore.loggedUser()`) | `admin` | boolean | The signed-in user is a CMS Administrator. Decides whether the chip is shown. |

## Users list query (criteria)

| Criterion | Layer: REST param → `extraParams` key → `FilteringParams` | Values | Default | Notes |
|-----------|-------------------------------------------------------------|--------|---------|-------|
| search | `query` → (filter arg) | text | none | unchanged |
| access / roles | `roleKey`, `roleId` → `roles` | role keys / ids | none | unchanged; Roles admin gate |
| sort | `orderby`, `direction` → `orderby`, `orderdirection` | whitelisted fields | full name ASC | unchanged |
| **status (new)** | `status` → `status` (normalized `active`/`inactive`) → `FilteringParams.active()` | `active` → `true`, `inactive` → `false` | absent → `null` (no condition) | CMS Admin only; invalid value → 400; kept under the query name so the `Link` header's page URLs keep it |

### Validation rules

- `status` absent or blank → no condition, response identical to today (FR-009).
- `status` present and caller not CMS Administrator → 403, checked before the value (FR-008).
- `status` present, caller admin, value not `active`/`inactive` (case-insensitive) → 400 (FR-010).
- The status condition is ANDed with search, roles and the existing exclusions (system user,
  `delete_in_progress`, anonymous/default include flags).

## Frontend state (`DotUsersListStore`)

| Field | Type | Default | Changed by | Effect |
|-------|------|---------|------------|--------|
| `statusFilter` (new) | `'' \| 'active' \| 'inactive'` | `''` | `setStatusFilter(value)` | `page` → 1, reload; `''` sends no `status` param |

State transitions of the chip: `All ('')` ⇄ `Active` ⇄ `Inactive`; the remove button and choosing
"All" both go to `''`. Not persisted across visits (FR-013).
