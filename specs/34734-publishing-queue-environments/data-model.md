# Data Model: Publishing Queue v2 with Publishing Environments

Only what this feature adds or changes. Existing tables and beans are named for reference.

## Server

### `publishing_bundle` (table) — one new column

| Column | Type | Null | Notes |
|---|---|---|---|
| `pushed_by` | `varchar(100)` | yes | User id of who last pushed or retried the bundle. Same type as `owner`. No foreign key, no index, no backfill (research R7). |

- Added by an upgrade task (`ALTER TABLE publishing_bundle ADD COLUMN IF NOT EXISTS pushed_by varchar(100)`) and in `postgres.sql`.
- Written on every push and retry (research R7 lists the paths); never written by add-to-bundle, generate, or a received bundle.
- Rollback: an older version inserts without it (null) and its `SELECT *` mapper ignores it.

### `Bundle` (bean, `com.dotcms.publisher.bundle.bean.Bundle`)

- New `pushedBy: String` (nullable), read by `PublisherUtil.getBundleByMap`, written by `BundleFactory` `INSERT_BUNDLE` and `UPDATE_BUNDLE`.

### Bundle origin (derived, not stored) — FR-041 to FR-045

| Field | Source | Null when |
|---|---|---|
| `createdBy` | full name of `publishing_bundle.owner`; for a manual upload, of the user id in the history key | received from another server; unknown or deleted user |
| `pushedBy` | full name of `publishing_bundle.pushed_by` | not recorded (pushed before this feature, or received); unknown or deleted user |
| `direction` | `SENT` when `pushed_by` is recorded; otherwise `SENT` / `RECEIVED` from the history `endpointsMap` shape (research R7) | no pusher recorded and history cannot be read |
| `originHost` | the single history key of a RECEIVED bundle when it is not a user id | SENT, manual upload, unknown |

Added to `AbstractPublishingJobView` and `AbstractPublishingJobDetailView` (Immutables, `@Nullable`, `@Schema`). `getunsendbundles` items gain `createdBy`.

### Environment for management (view, new) — FR-015, FR-037

Returned by `GET /api/v1/environments` (see contracts).

| Field | Type | Notes |
|---|---|---|
| `id` | string | |
| `name` | string | unique server-wide |
| `pushMode` | `PUSH_TO_ONE` \| `PUSH_TO_ALL` | |
| `whoCanSend` | list of `{ id, name, type: USER \| ROLE }` | roles with USE permission on the environment; `id` is the role id the write form expects |
| `endpoints` | list of Endpoint (below) | receiving ("Receive From") endpoints excluded |

### Endpoint for management (view, new)

| Field | Type | Notes |
|---|---|---|
| `id` | string | |
| `name` | string | unique server-wide |
| `protocol` | `http` \| `https` \| `awss3` \| `static` | |
| `address`, `port` | string | for Static types the address is the legacy placeholder |
| `enabled` | boolean | |
| `hasKey` | boolean | a key or key file is stored; the key itself is never returned |
| `properties` | string \| null | only for `awss3` / `static`: the `key=value` configuration with secret values masked |

### Endpoint status (view, new) — FR-035

| Field | Type | Notes |
|---|---|---|
| `endpointId` | string | |
| `status` | `SUCCESS` \| `FAILED` \| `NOT_AVAILABLE` \| `NOT_APPLICABLE` \| `DISABLED` | `NOT_APPLICABLE` for Static types ("—"); `DISABLED` for an endpoint whose Enabled switch is off ("—" Disabled), not checked |
| `reason` | `UNREACHABLE` \| `TOKEN_INVALID` \| `TOKEN_EXPIRED` \| `NO_KEY` \| null | set when `FAILED` |
| `checkedAt` | ISO-8601 | when the cached result was produced |

Cached per endpoint id for `PUSH_PUBLISH_STATUS_CHECK_CACHE_SECONDS` (default 30); invalidated on endpoint save or delete.

## Browser (Publishing Environments dialog store)

### Working copy

- `environments`: the server listing with pending changes applied; each environment and endpoint carries a `pendingState`: `none` \| `created` \| `updated` \| `deleted` and, after a failed Save, `error` (server message) or `waitingOn` (a failed parent change) or `unknown` (outcome not known).
- New items get a temporary id (`tmp-…`) until the server returns the real one.

### Pending change (log entry)

| Field | Notes |
|---|---|
| `kind` | `environment` \| `endpoint` |
| `action` | `create` \| `update` \| `delete` |
| `targetId` | real or temporary id |
| `parentId` | environment id (real or temporary) for endpoints |
| `values` | the form values for create / update |

### Reduction to net effect before Save (FR-027)

| Sequence on one item | Sent |
|---|---|
| create → (edits) → delete | nothing |
| create → edits | one create with final values |
| update → update | one update with final values |
| update → delete | delete |
| Enabled toggled back to saved value (no other edit) | nothing |
| environment delete | the environment delete; its endpoints' entries are dropped |

### Send order (FR-027)

1. endpoint deletes → 2. environment deletes → 3. environment updates → 4. endpoint updates → 5. environment creates → 6. endpoint creates (temp parent ids replaced by real ids; skipped and marked `waitingOn` if the parent failed).

### Outcomes per change (FR-027 to FR-029)

| Response | Result |
|---|---|
| 2xx | removed from the log; working copy keeps the saved values (and the real id) |
| 4xx / 5xx | stays pending, `error` = server message |
| no response (network) | stays pending, `unknown`; after the run, the listing is reloaded in place and the marks shown |

### Integrity state (per endpoint, in memory)

`idle` → `checking` (poll every 5 s) → `inSync` \| `conflicts` (results dialog) \| `couldNotStart` (message). Resumed on open when the status call reports `processing`.

## State transitions

- **Dialog**: `loading` → `ready` \| `error` \| `unlicensed`; `ready` ↔ `saving`; `ready` + close with pending → `confirmDiscard` → `closed` \| `ready`.
- **Endpoint status column**: `checking` → `success` \| `failed(reason)` \| `notAvailable`; `unsaved` whenever the endpoint is new or has a pending address, port or token edit.
