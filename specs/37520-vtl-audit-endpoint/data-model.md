# Data Model: Velocity search-call audit and assisted rewrite (#37520)

**Date**: 2026-12-02 | **Spec**: [spec.md](spec.md) | **Research**: [research.md](research.md)

In-memory entities are Java records (Immutables are not needed for these flat carriers). Records
that reach Velocity are not involved: everything here is serialized as JSON by Jackson, never
exposed to templates.

## In-memory entities (audit, ships first)

### CodePiece
One unit of Velocity code that is analysed and rewritten independently. "Provably local" is
judged per piece (spec Assumptions).

| Field | Type | Notes |
|---|---|---|
| `store` | enum `Store` | `DB_TEMPLATE`, `DB_CONTAINER`, `FILE_ASSET`, `DOT_ASSET`, `CONTENT_TYPE_FIELD`, `WORKFLOW_STEP` |
| `objectType` | String | e.g. `template`, `container`, `fileAsset`, `dotAsset`, `widgetCode`, `customField`, `VelocityScriptActionlet` |
| `objectId` | String | identifier; field inode; workflow action class id |
| `language` | Long, nullable | contentlets only |
| `name` | String | title, or `//site/path` for files, never a disk path (FR-004) |
| `part` | String | `body`/`header`/`footer`/`head_code`; `code`/`pre_loop`/`post_loop`/`structure:<ctVar>`; binary field var; field var; parameter key |
| `version` | enum `WORKING`/`LIVE`/`NONE` | `NONE` for unversioned stores |
| `inode` | String, nullable | the version read |
| `author` | String | `mod_user` of that version; null for unversioned stores |
| `fingerprint` | String | SHA-256 of `code` (research R6) |
| `code` | String | never logged |
| `lock` | `LockInfo`, nullable | `lockedBy`, `lockedOn` (FR-004) |
| `unreadable` | String, nullable | why a version's file was not read (over 2 MB, or storage failed); such a piece has no code and yields one `NOT_READABLE` finding |

### Finding
| Field | Type | Notes |
|---|---|---|
| `piece` | ref to `CodePiece` (identity fields only, no code) | |
| `line`, `column` | int | from token positions (research R9) |
| `rule` | String | id of the `EquivalenceEntry` or of a fixed manual rule (`TO_STRING_AS_JSON`, `SUGGESTIONS`, `ESCAPES_FILE`, `REASSIGNED_VARIABLE`, `NOT_PARSEABLE`, `IN_COMMENT`, `VALUE_USED_WHOLE`, `UNKNOWN_MEMBER`, `NOT_READABLE`) or `INCLUDE_NOT_RESOLVABLE` |
| `classification` | enum | `AUTO_REWRITABLE`, `MANUAL`, `INFORMATIONAL`, `UNRESOLVED_INCLUDE` (an include whose path is computed at render time: always reported, counted only in the unresolvable-includes total, never as manual work) |
| `reason` | String, nullable | for manual: the member and why it has no equivalent |
| `severity` | enum | `HIGHEST` for `toString()` as JSON (FR-007), else `NORMAL` |
| `affects` | enum | `WORKING`, `LIVE`, `BOTH`; `CONVERTED_PUBLISH_PENDING` derived when only `LIVE` (FR-003a) |
| `includedBy` | list of `ObjectRef` | every object that includes this file (FR-003) |
| `goesLiveOnApply` | `ObjectRef` of the include, nullable | FR-011a |

### EquivalenceEntry (shared rule source, FR-009)
Package `com.dotcms.content.index.migration.equivalence`; plain data, no Velocity dependency.

| Field | Type | Notes |
|---|---|---|
| `oldType` | String | fully qualified old type |
| `member` | String | Java member name |
| `velocityForms` | list | property and getter forms (`took`, `getTook()`) |
| `outcome` | sealed `Equivalent(replacement, newType)` / `NoEquivalent(reason)` | |
| `trackedIn` | String, nullable | `#38766` for gaps |

Item rule: one structural entry for `Contentlet` items, `$item.<x>` → `$item.contentObject.<x>`
(research R4).

### AuditReport
Findings plus totals: per store, per classification, per member with no equivalent and its use
count (FR-007a), locked objects (FR-004a filter), and unresolvable includes.

## Persistent entities (rewrite modes, ship after #38766)

Defined in `postgres.sql` and a run-once task (research R11). PostgreSQL only.

### `vtl_audit_run`
| Column | Type | Notes |
|---|---|---|
| `run_id` | `varchar(36)` PK | UUID |
| `created_at` | `timestamptz` not null | |
| `operator_id` | `varchar(255)` not null | user id of the operator |
| `state` | `varchar(32)` not null | see transitions |
| `objects_touched` | `int` not null default 0 | |
| `heartbeat_at` | `timestamptz` | while `RUNNING`; stale → shown as `ABANDONED` (research R7) |
| `request` | `text` | the apply request (targets, unlock list), JSON, no code |

Index: `(created_at DESC)` for the listing (FR-023).

### `vtl_audit_run_entry`
| Column | Type | Notes |
|---|---|---|
| `run_id` | `varchar(36)` FK → run, not null | |
| `seq` | `int` | PK `(run_id, seq)` |
| `store`, `object_type`, `object_id`, `language`, `name`, `part` | as `CodePiece` | identity |
| `rules` | `text` | JSON array of rule ids |
| `prev_working_inode`, `prev_working_author` | `varchar(255)` | null for unversioned stores |
| `prev_live_inode`, `prev_live_author` | `varchar(255)` nullable | null = explicitly no live version (FR-016) |
| `written_inode` | `varchar(255)` nullable | null for unversioned stores |
| `written_fingerprint` | `char(64)` not null | SHA-256 of what was written |
| `saved_as_user` | `varchar(255)` | FR-012a |
| `lock_removed_from` | `varchar(255)` nullable | FR-029 |
| `goes_live_via` | `text` nullable | FR-011a |
| `prev_working_code` | `text` not null | full previous code (FR-016) |
| `prev_live_code` | `text` nullable | only when different from working |
| `status` | `varchar(32)` | `WRITTEN`, `SKIPPED_LOCKED`, `SKIPPED_AUTHOR`, `CONFLICT`, `FAILED`, `PUBLISHED`, `PUBLISH_MANUAL`, `REVERTED`, `REVERT_MANUAL`, `MISSING` |
| `status_detail` | `text` nullable | reason, lock owner/date |

The operator is the run's `operator_id`. A run only ever has one, so it is not repeated per entry.
The per-object security log line carries both (FR-012a).

### Run state transitions (FR-018, FR-020, FR-022)

```text
RUNNING ──all written──────────▶ APPLIED ──publish──▶ PUBLISHED ──revert──▶ REVERTED
   │                                │                                        ▲
   ├──a write failed / crash───▶ PARTIALLY_APPLIED ──publish──▶ PUBLISHED ───┤
   │                                └────────────revert──────────────────────┘
   └──stale heartbeat─────────▶ (shown as ABANDONED; revertable like PARTIALLY_APPLIED)
APPLIED ──revert──▶ REVERTED
REVERTED ──publish──▶ refused (409, no change)     REVERTED ──revert──▶ no change, "already reverted"
```

A run whose apply wrote nothing is not recorded (FR-014, SC-005).

## Validation rules
- `targets` (FR-013) and `unlock` (FR-029) are lists of object ids. Each must match a finding, or
  it is ignored and reported. They are never used in SQL except as bound parameters.
- `runId` must be a UUID; otherwise 400.
- Only one `RUNNING` row may exist (enforced by the cluster lock, research R7, and checked again
  inside the transaction).
