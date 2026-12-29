# Data Model: Observability Portlet

**Feature**: `specs/38932-observability-portlet/spec.md` | **Date**: 2026-12-09

This document lists the entities from the spec's Key Entities, the stored tables, the in-memory models and the
transfer objects, with their fields, validation rules and state transitions.

Only the logging state is stored. Health results, metrics, log entries and the previous level of each logger live in
memory on each node and are lost on restart, which is what the spec asks for.

## 1. Stored data (PostgreSQL)

One startup task, `com.dotmarketing.startup.runonce.Task2612xxCreateObservabilityLoggingTables` (the date part is set
when the task is written, so that it sorts after the newest task), creates everything below with `IF NOT EXISTS`.
`forceRun()` returns true when `logging_change` does not exist. A fresh install does not run startup tasks and builds
its schema from `dotCMS/src/main/resources/postgres.sql`, so the same sequence, tables and indexes are also added
there, after the `login_lockout` table. There are no foreign keys: a record entry outlives its
change under retention, and node-state rows are removed by the retention sweep.

```sql
CREATE SEQUENCE IF NOT EXISTS logging_change_version_seq;

CREATE TABLE IF NOT EXISTS logging_change (
  id               varchar(36)  NOT NULL PRIMARY KEY,   -- UUID
  kind             varchar(16)  NOT NULL,               -- PROFILE | LEVEL
  profile_id       varchar(64),                         -- set when kind = PROFILE
  logger_names     text         NOT NULL,               -- JSON array of names; "" is the root logger
  level            varchar(10)  NOT NULL,               -- DEBUG for profiles
  status           varchar(20)  NOT NULL,               -- ACTIVE | ENDED_BY_TIME | TURNED_OFF | ENDED_BY_RESTART
  origin           varchar(10)  NOT NULL,               -- PORTLET | API
  created_by       varchar(100) NOT NULL,               -- user id
  created_by_name  varchar(255),                        -- display name at the time, survives user deletion
  created_at       timestamptz  NOT NULL,               -- first turn-on; the 4-hour cap counts from here
  ends_at          timestamptz,                         -- NULL means until restart (less detailed level)
  ended_at         timestamptz,
  ended_by         varchar(100),                        -- user id for TURNED_OFF; NULL otherwise
  ended_by_name    varchar(255),
  sequence         bigint       NOT NULL,               -- precedence, fixed at creation
  version          bigint       NOT NULL,               -- raised on every write to the row
  modified_at      timestamptz  NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_logging_change_status ON logging_change (status, ends_at);
CREATE UNIQUE INDEX IF NOT EXISTS uq_logging_change_active_profile
  ON logging_change (profile_id) WHERE kind = 'PROFILE' AND status = 'ACTIVE';

CREATE TABLE IF NOT EXISTS logging_change_record (
  id             bigserial    PRIMARY KEY,
  change_id      varchar(36)  NOT NULL,
  action         varchar(20)  NOT NULL,   -- TURNED_ON | EXTENDED | TURNED_OFF | ENDED_BY_TIME
                                          -- | LEVEL_SET | LEVEL_REVERTED
  kind           varchar(16)  NOT NULL,
  profile_id     varchar(64),
  logger_names   text         NOT NULL,   -- JSON array, as on the change at the time of the action (FR-017)
  level          varchar(10),
  actor_id       varchar(100),            -- NULL for ENDED_BY_TIME
  actor_name     varchar(255),
  origin         varchar(10)  NOT NULL,   -- PORTLET | API | SYSTEM
  occurred_at    timestamptz  NOT NULL,
  ends_at        timestamptz,             -- the end time in effect after the action; NULL = until restart
  old_ends_at    timestamptz,             -- EXTENDED only
  server_id      varchar(36)              -- node that handled the action
);
CREATE INDEX IF NOT EXISTS idx_logging_change_record_time ON logging_change_record (occurred_at DESC);

CREATE TABLE IF NOT EXISTS logging_node_state (
  server_id        varchar(36)  NOT NULL PRIMARY KEY,
  applied_version  bigint       NOT NULL,   -- highest version seen in the whole table at the last reconcile
  applied_at       timestamptz  NOT NULL,
  last_error       varchar(1000)            -- exception class and message from the engine; never log output
);
```

### 1.1 Logging change (`logging_change`)

The spec's "Logging change": a profile turned on, or a level set on one or more names, shared by every node.

Validation, applied before any write and inside the advisory lock:

- `kind` is PROFILE or LEVEL. For PROFILE, `profile_id` names a shipped profile, `level` is DEBUG and `logger_names`
  is copied from the catalog at turn-on, so the record shows what was changed even if a later release changes the
  profile.
- For LEVEL, each name is the root logger (`ROOT` in requests, stored as the empty string) or matches
  `^[A-Za-z_$][\w$]*(\.[A-Za-z_$][\w$]*)*$`, at most 512 characters. A name that is protected, or lies below a
  protected name, refuses the whole request (FR-036). `level` is one of OFF, FATAL, ERROR, WARN, INFO, DEBUG, TRACE,
  ALL.
- Duration: 1 to 240 minutes. Through the portlet endpoint it is required (defaulting to 30) for a profile and for a
  level more detailed than INFO, and refused for INFO or less detailed. Through the legacy API it is optional; without
  it the change is untimed. `ends_at = created_at + duration`.
- At most one ACTIVE change per profile (unique partial index); a second turn-on answers 409 with the active change.
- An extension requires the change to be ACTIVE and timed, and the new end time to be later than now and no later than
  `created_at + 240 minutes` (FR-025).

State transitions:

```text
              create (turn on / set level)
                         │
                         ▼
   extend ┌──────────► ACTIVE ──── turn off / Undo (DELETE) ────► TURNED_OFF
 (version │              │ │
  raised) └──────────────┘ │──── ends_at reached, first node to see it ───► ENDED_BY_TIME
                           │
                           └──── untimed, every node that held it restarted ───► ENDED_BY_RESTART
```

- Create: insert with `status = ACTIVE`, `sequence = version = nextval(...)`, and a TURNED_ON (profile) or LEVEL_SET
  (level) record entry in the same transaction.
- Extend: same row, new `ends_at`, new `version`, EXTENDED record with old and new end times. `sequence` is unchanged.
- Turn off: `status = TURNED_OFF`, `ended_at`, `ended_by`, new `version`, and a TURNED_OFF (profile) or LEVEL_REVERTED
  (level) record.
- End by time: a conditional update (`status = 'ACTIVE' AND ends_at <= now()`) by the first node to see it; that node
  alone writes the ENDED_BY_TIME record. The transaction takes the same advisory lock as every other write before the
  conditional update, so record ids become visible in order. No version change, because every node already ended it
  locally.
- End by restart: when no running node started before `created_at` of an untimed change; no record entry.
- The three end states are final. A write to a final change answers 409 CHANGE_NOT_ACTIVE.

### 1.2 Record of changes entry (`logging_change_record`)

The spec's "Record of changes entry": one row per action on logging, the same on every node, kept for at least 30
days. Retention deletes rows older than `OBSERVABILITY_LOGGING_RECORD_RETENTION_DAYS` (default 30; lower values are
raised to 30), together with ended changes of the same age. Reads are newest first and paged, and are served from
the node-held copy described in section 2.3, not from the table.
User email addresses are never stored or returned.

### 1.3 Node state (`logging_node_state`)

One row per node, upserted after every reconcile. The requesting node compares `applied_version` with the version of a
write to decide who confirmed. Rows for servers no longer registered are deleted by the retention sweep.

## 2. In-memory models (per node)

### 2.1 Previous level (engine baseline)

The spec's "Previous level", owned by `Log4jLogLevelEngine` and never stored, because a restart already returns every
logger to its configured level.

| Field | Type | Meaning |
|---|---|---|
| `hadOwnConfig` | boolean | The name had a `LoggerConfig` of exactly that name before the first change touched it |
| `explicitLevel` | Level or null | That config's own level; null means it inherited |

Per touched name the engine also holds layers: `{changeId, sequence, level}`, sorted by `sequence`; the highest
applies. Transitions per name: untouched, then held (baseline captured, top layer applied), then held with a different
top, then untouched (baseline restored, name forgotten). A configuration reload discards baselines and pins, re-pins
the protected loggers, recaptures baselines and re-applies every layer.

Protected pins: a map from each protected name to the level it had in the configuration as loaded, rebuilt on every
reload.

### 2.2 Log profile

The spec's "Log profile", read from `log-profiles.json` by `LogProfileCatalog`.

| Field | Type | Validation |
|---|---|---|
| `id` | string | Unique; one of the eight shipped ids |
| `nameKey`, `descriptionKey` | string | Each exists and is not empty in `Language.properties` |
| `volume` | LOW, MODERATE, HIGH | Required; `indexing` is HIGH |
| `packages`, `classes` | list of string | Each exists under `src/main/java` or `src/enterprise/java` and contains DEBUG output; none is, contains or lies below a protected logger (FR-018, FR-019) |
| `loggerCount` | int | Derived: `packages.size() + classes.size()` |

### 2.3 Logging change (Java)

`LoggingChange` (Immutables, in `com.dotcms.observability.logging`) is the row as the engine and the services see it:
`id`, `sequence`, `version`, `kind`, `profileId` (optional), `names`, `level`, `origin`, `createdBy`, `createdByName`,
`createdAt`, `endsAt` (optional; empty is until restart), `status`. The engine uses `id`, `sequence`, `names`,
`level`, `createdAt` and `endsAt`; the rest is for views and the record.

The reconciler's snapshot is the list of ACTIVE changes plus the table-wide highest `version` and the highest
`logging_change_record.id`, read together every 30 seconds, on every event and after the node's own writes. The node
keeps in memory:

- the ACTIVE changes, which answer `GET /logging/changes/active`;
- a copy of the record entries within the retention window, reloaded only when the highest `version` or the highest
  record id differs from the last reconcile (an ENDED_BY_TIME entry raises no version, so the record id is read
  too), which answers `GET /logging/history`;
- the running nodes: servers the cluster registry reports alive whose last heartbeat is within the stale threshold
  (`com.dotcms.cluster.business.ServerHeartbeats`, default 180 seconds), which the confirmations and the every-node
  views use.

Opening or refreshing the portlet therefore makes no database call for these.

### 2.4 Logger state

`LoggerState`, returned by `LogLevelEngine.currentState` and `find`, without creating a Log4j logger:

| Field | Type | Meaning |
|---|---|---|
| `name` | string | Logger, package or class name; empty string is the root |
| `effectiveLevel` | string | Level the name logs at now |
| `ownLevel` | string, optional | Explicit level of a `LoggerConfig` of exactly this name |
| `source` | CONFIGURATION, PROFILE, PERSON, INHERITED | Where the level comes from (FR-028) |
| `inheritedFrom` | string, optional | Nearest ancestor config when INHERITED |
| `holdingChangeIds` | list of string | Active changes holding the name, highest sequence first |
| `protected` | boolean | The name writes the security, admin or activity lines |

`LevelCheck`, returned by `LogLevelEngine.check(name, level)` with no side effects: `refusal` (PROTECTED,
INVALID_LEVEL, INVALID_NAME, optional), `warnings` (ROOT_LOGGER, VERY_DETAILED_LEVEL), `requiresDuration` (level more
detailed than INFO), `untilRestart` (INFO or less detailed).

### 2.5 Health check result

The spec's "Health check result", built by `ObservabilityHealthService` from `HealthStateManager.snapshot()`
and `HealthCheckSettings`.

| Field | Type | Notes |
|---|---|---|
| `name` | string | Technical name; the readable name comes from `observability.health.check.<name>`, falling back to the technical name |
| `status` | UP, DEGRADED, DOWN, UNKNOWN, SWITCHED_OFF | SWITCHED_OFF when the check's mode is disabled; UNKNOWN when it has not run |
| `hasRun` | boolean | |
| `message`, `error` | string, optional | |
| `lastChecked` | instant, optional | |
| `durationMs` | long, optional | |
| `liveness`, `readiness` | boolean | Membership of the lists the probes use |
| `failuresReportedAsDegraded` | boolean | Monitor mode |
| `toleranceEnabled` | boolean | |
| `toleranceSeconds` | int | The liveness tolerance for a liveness check when separate tolerances are on, otherwise readiness |
| `maxConsecutiveFailures` | int | |

Overall status (FR-005): the most serious status among switched-on checks in the order DOWN, DEGRADED, UNKNOWN, UP;
UNKNOWN when no check is switched on. Counts: `switchedOnCount`, `attentionCount` (switched-on checks not UP),
`switchedOffCount`. Sort order (FR-008): DOWN, DEGRADED, UNKNOWN, UP, SWITCHED_OFF, then by name.

The re-run single flight is an `AtomicReference<CompletableFuture<Void>>`: empty, then in flight when the first caller
sets it, then empty again when the run completes. The future is `CompletableFuture.allOf` over one future per check,
each chained from the check's own run and its timeout, so it completes only when every check's result or timeout has
been recorded; a check skipped at shutdown or answered from an event-driven result contributes an already-completed
future.

### 2.6 Metric

The spec's "Metric": a named figure for one node with its unit and the period it covers, or a marker that it is not
reported.

| Field | Type | Notes |
|---|---|---|
| `key` | string | One of the keys below |
| `value` | number or null | Null whenever `state` is not OK; never 0 in place of a missing value (FR-013) |
| `text` | string or null | Used only for unit STATE, for example `GREEN` |
| `unit` | COUNT, PER_MINUTE, PERCENT, MILLISECONDS, BYTES, STATE | |
| `period` | CURRENT, LAST_INTERVAL, SINCE_START, AS_OF_CHECK | |
| `intervalSeconds` | int, optional | The real interval for LAST_INTERVAL (60 to 65 normally, shorter on a just-started node) |
| `asOf` | instant, optional | For AS_OF_CHECK, the check's last run |
| `state` | OK, NOT_REPORTED, NOT_ENOUGH_DATA, NO_TRAFFIC, NOT_APPLICABLE | |
| `headline` | boolean | Shown on the Overview and in the every-node view |

Keys and sources (FR-011; headline keys marked H):

| Key | Source | Period |
|---|---|---|
| `db.connections.active` (H), `db.connections.max`, `db.connections.waiting` | The Hikari active, maximum-pool-size and awaiting-threads gauges of the application's main pool, the one `DbConnectionFactory.getDataSource()` returns; other pools, such as a disk cache's, are left out, and the figures are not reported when the main pool is not known | CURRENT |
| `http.requests.perMinute` (H) | Change in requests started, scaled to one minute | LAST_INTERVAL |
| `http.errors.serverShare` (H), `http.errors.clientShare` | Change in 5xx (or 4xx) responses over change in completed responses | LAST_INTERVAL; NO_TRAFFIC when no responses completed |
| `http.requests.inProgress` | Active requests gauge | CURRENT |
| `http.responseTime.averageMs` (H) | Change in total tracked duration over change in completed responses | LAST_INTERVAL |
| `sessions.active` | Sum over hosts and contexts of active Tomcat sessions | CURRENT |
| `memory.heap.usedBytes` (H), `memory.heap.availableBytes` | Heap used; available is the JVM-wide heap maximum minus used, not reported when the JVM defines no maximum | CURRENT |
| `gc.timePercent` | Change in total GC pause over the interval, times 100 | LAST_INTERVAL |
| `search.reachable`, `search.clusterState` (H) | The search health check's last result | AS_OF_CHECK |
| `cache.hitRatePercent` | Change in in-memory cache hits over change in lookups (hits plus misses), both counted in `CaffineCache.get` since start, so a miss that a later cache tier answers still counts as a miss | LAST_INTERVAL |
| `cache.invalidations.dropped`, `cache.invalidations.failed` | The cache transport check's data; NOT_APPLICABLE with no transport | SINCE_START |

A counter that went down between samples gives NOT_REPORTED for that interval. When metrics collection is off, the
section reports `collection = SWITCHED_OFF` and lists only the figures that come from health checks, which stay
available: `search.reachable`, `search.clusterState`, `cache.invalidations.dropped` and
`cache.invalidations.failed`.

Sampler state: a ring of 13 samples taken every 5 seconds, each `{nanos, at, values}` where `values` maps each counter
(requests started; responses 2xx, 3xx, 4xx, 5xx and other; total duration; total GC pause; cache lookup hits; cache lookup misses) to
a reading or empty. Every counter is an in-memory value: the cache counters come from the providers' lookup counts,
never from their region statistics, which count disk cache rows and scan Redis keys (FR-014). Lost on restart, so a just-started node shows "not enough data yet" until its second reading.

### 2.7 Audit stream counts

`AuditStreamCounts {enabled, written, dropped, failed, since}` from an `AuditStreamCountsSource` CDI bean, whose one
method `counts()` the audit events feature (dotCMS/core#38764) implements and which never throws, also when the stream
is off. `enabled` says whether the stream is switched on; the counts are since the node started.

Availability (FR-037):

- `AVAILABLE`: a bean is present and reports `enabled` true.
- `SWITCHED_OFF`: a bean is present and reports `enabled` false, so a stream turned off is not shown as zero events
  with nothing wrong. The counts are passed on as the bean reports them.
- `NOT_IN_THIS_VERSION`: no bean implements the interface. The portlet ships no default bean, because a second bean of
  the same type would make the lookup ambiguous once the audit feature adds its own.
- `NOT_REPORTED`: the lookup failed, the bean threw, or it answered with no counts.

For every availability other than `AVAILABLE` and `SWITCHED_OFF`, the counts and `since` are null, never 0.

### 2.8 Log entry

The spec's "Log entry": held in memory on the node that wrote it, never stored.

| Field | Type | Validation and notes |
|---|---|---|
| `seq` | long | Strictly increasing per node from start; the polling cursor |
| `timeMillis` | long | From the event |
| `level` | TRACE, DEBUG, INFO, WARN, ERROR, FATAL | |
| `logger` | string | |
| `thread` | string | |
| `message` | string | Formatted message; cut at 10,000 characters with a marker when the entry is held, so the full text is never stored |
| `thrown` | string or null | Rendered stack trace including causes; cut at 10,000 characters with a marker when the entry is held |
| `messageTruncated`, `thrownTruncated` | boolean | |
| `estimatedBytes` | int | 96 plus 2 per character of message, logger, thread and stack trace |

The node is added only in views that combine nodes (`serverId`, `nodeName`). An entry is held, then evicted by the
entry cap or the byte cap, oldest first. A restart empties the buffer.

Buffer state: `maxEntries` (default 25,000, at least 20,000), `maxBytes` (default 48 MiB), the sequence counter, the
byte estimate, `capturingSince`, and the not-held counter with the first and last time an entry could not be held
(FR-046).

Capacity: the buffer holds at least the last 20,000 entries of typical size, meaning entries averaging up to 1,000
characters of message and stack trace together; logger name and thread are not counted in that average, but the
memory sizing still allows for them. Allowing a further 100 characters of logger name and 40 of thread
name, such an entry is estimated at 96 + 2 x 1,140 = 2,376 bytes, so 20,000 of them need 47,520,000 bytes (45.3 MiB).
The default `maxBytes` of 48 MiB (50,331,648 bytes) holds 21,183 of them. Larger entries lower the number held, and
the byte estimate never exceeds `maxBytes` once eviction has run. A writer never waits for eviction, so while another thread is evicting, the entries added meanwhile can take the estimate briefly over `maxBytes`; the entry cap still bounds the count, and the next eviction brings the estimate back within `maxBytes`. Every answer states the number of entries held and the time of the
earliest, so a lower count is always visible.

### 2.9 Log filter

`LogFilter`, parsed and validated from query parameters:

| Field | Parameter | Validation |
|---|---|---|
| `minLevel` | `level` | One of TRACE, DEBUG, INFO, WARN, ERROR, FATAL; matches entries at that level or more serious |
| `loggerParts` | `logger` | Comma-separated, at most 50 terms of at most 300 characters; a term matches a logger whose name contains it |
| `scopedNames` | `names` | Comma-separated, at most 200 names, each at most 300 characters of `[A-Za-z0-9_.$]`; matches that logger and every logger below it after `.` or `$` |
| `text` | `text` | At most 500 characters; literal, case-insensitive, against message and stack trace |
| `from`, `to` | `from`, `to` | ISO-8601 instants; `from` no later than `to` |

A logger matches the name filter when it matches any part term or any scoped name. Invalid input answers 400.

### 2.10 Every-node models

`NodeReply {serverId, nodeName, answer, body, tookMillis, error}`, where `answer` is `ANSWERED`, `NOT_ANSWERING`
(deadline passed or connection refused) or `FAILED` (any other error), and `body` is the handler's JSON, present only
when answered. The running nodes come from the in-memory list described in section 2.3; addresses are built from each
server row's `ipAddress` and `OBSERVABILITY_NODE_URL_TEMPLATE`.

Node-call token claims: requesting user id, target server id (audience), query name, issued-at, expiry (30 seconds)
and a unique id. The token travels in its own request header, `X-DotCMS-Node-Call`, never in `Authorization`. The
receiving node keeps the ids it has accepted until they expire, so a token is accepted once. The open requests of a
collector live only for the duration of the call.

## 3. Transfer objects (REST views)

The full shapes and examples are in `contracts/`. Every view that shows node data carries `node {serverId, name}` and
`generatedAt` (server time when the answer was built; the UI derives its clock offset from it).

| View | Endpoint | Contract |
|---|---|---|
| `ObservabilityHealthView`, `HealthCheckView`, `OverallHealthView` | `GET /api/v1/observability/health`, `POST .../health/rerun` | `contracts/observability-api.md` |
| `HealthCheckSettingsView` | `GET /api/v1/health/settings` | `contracts/observability-api.md` |
| `MetricsView`, `MetricView` | `GET /api/v1/observability/metrics` | `contracts/observability-api.md` |
| `AuditStreamView` | `GET /api/v1/observability/audit` | `contracts/observability-api.md` |
| `NodesView`, `NodeSummaryView` | `GET /api/v1/observability/nodes` | `contracts/observability-api.md` |
| `LogProfileView` | `GET /api/v1/observability/logging/profiles` | `contracts/logging-api.md` |
| `LoggerStateView` | `GET /api/v1/observability/logging/loggers` | `contracts/logging-api.md` |
| `LoggingChangeView`, `ConfirmationView`, `NodeConfirmationView`, `UserRefView` | `/api/v1/observability/logging/changes` | `contracts/logging-api.md` |
| `ChangeRecordEntryView` | `GET /api/v1/observability/logging/history` | `contracts/logging-api.md` |
| `ResponseEntityLoggerChangeView` (adds `confirmation`) | `PUT /api/v1/logger` | `contracts/logger-api-changes.md` |
| `LogEntriesView`, `LogEntryView`, `LevelNoteView` | `GET /api/v1/observability/logs` | `contracts/log-viewer-api.md` |
| `ClusterLogEntriesView`, `NodeAnswerView` | `GET /api/v1/observability/logs/cluster` | `contracts/log-viewer-api.md` |
| Text file | `GET /api/v1/observability/logs/download` | `contracts/log-viewer-api.md` |
| Internal node replies | `GET /api/v1/observability/_node/{query}` | `contracts/node-query-internal.md` |

Field names in the views differ from the stored and in-memory names in a few places. The view names are the public
contract; the table below is the complete mapping.

| Model (table column or Java field) | View field | Where |
|---|---|---|
| `kind` | `type` | `LoggingChangeView`, `ChangeRecordEntryView` |
| `status` | `state` | `LoggingChangeView` |
| `id` (`logging_change`) | `changeId` | `LoggingChangeView` |
| `logger_names` / `names` | `names` | `LoggingChangeView`, `ChangeRecordEntryView` |
| `created_by`, `created_by_name` | `createdBy {userId, name}` | `LoggingChangeView` |
| `ended_by`, `ended_by_name` | `endedBy {userId, name}` | `LoggingChangeView` |
| `actor_id`, `actor_name` | `by {userId, name}` | `ChangeRecordEntryView` |
| `occurred_at` | `at` | `ChangeRecordEntryView` |
| `old_ends_at` | `previousEndsAt` | `ChangeRecordEntryView` |
| `effectiveLevel` (`LoggerState`) | `level` | `LoggerStateView`, `levelNotes` items use `effectiveLevel` |
| `holdingChangeIds` (`LoggerState`) | `changeId` and `profileId` of the first (highest sequence) holding change | `LoggerStateView` |
| `timeMillis` (`LogEntry`) | `timestamp` | `LogEntryView` |

Confirmation states per node: CONFIRMED, NOT_CONFIRMED (no confirmation within the wait), FAILED (the node reported an
error applying the snapshot) HEARTBEAT_STALE (alive but stale, not expected to confirm and not counted in
`requested`) and RESTARTED (the node started after a change that lasts until restart was made, so the change ended
there by design; not expected to confirm and not counted in `requested`).

## 4. Configuration properties

| Key | Default | Meaning |
|---|---|---|
| `OBSERVABILITY_LOGGING_CONFIRM_WAIT_SECONDS` | 10 | How long a write waits for node confirmations |
| `OBSERVABILITY_LOGGING_RECONCILE_SECONDS` | 30 | Interval of the reconcile on every node; values above 30 are lowered to 30 so FR-024's 60 seconds holds |
| `OBSERVABILITY_LOGGING_RECORD_RETENTION_DAYS` | 30 | Retention of the record of changes; minimum 30 |
| `OBSERVABILITY_LOG_BUFFER_MAX_ENTRIES` | 25000 | Entry cap of the Log viewer buffer; minimum 20,000 |
| `OBSERVABILITY_LOG_BUFFER_MAX_MB` | 48 | Byte cap of the Log viewer buffer; holds 20,000 entries of typical size (message and stack trace averaging up to 1,000 characters) |
| `OBSERVABILITY_NODE_URL_TEMPLATE` | `http://{ipAddress}:8080` | Address of a node for every-node calls |
| `OBSERVABILITY_CONFIGURATION_MANAGED` | false | When true, the Metrics section says to contact dotCMS support instead of how to switch collection on |
