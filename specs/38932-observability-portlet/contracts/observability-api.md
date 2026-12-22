# Contract: node health, metrics, audit stream and every node

**Resource**: `com.dotcms.rest.api.v1.observability.ObservabilityResource`, `@Path("/v1/observability")`, tag
"Observability". **Plus**: one addition to `com.dotcms.rest.api.v1.health.HealthResource`.

## Common rules

- Every method initialises `WebResource.InitBuilder` with `requiredBackendUser(true)`, `requiredFrontendUser(false)`,
  `rejectWhenNoUser(true)` and `requiredRoles(Role.CMS_ADMINISTRATOR_ROLE)`. An anonymous caller and a signed-in user
  without the CMS Administrator role, including one whose layout holds the portlet, get 401 and no node data (FR-001,
  SC-008). The property `health.detailed.authentication.required` is never read.
- Every method is `@NoCache` and returns `ResponseEntityView`-wrapped JSON whose `@Schema` class matches the return
  type. `openapi.yaml` is regenerated and committed.
- Every view that shows node data carries `node {serverId, name}` (the node that answered) and `generatedAt` (ISO-8601
  server time when the answer was built) (FR-004).
- Reads only use values the node already holds. None re-runs a health check or adds work to the database, the search
  cluster or shared storage (FR-014, FR-015). Reads log at DEBUG; the re-run logs one INFO line naming the user id.
- Errors other than authentication use the shared error shape in `contracts/logging-api.md` (section "Error shape").

## Endpoints

| # | Method and path | Request | 200 entity | Requirements |
|---|---|---|---|---|
| 1 | `GET /api/v1/observability/health` | none | `ObservabilityHealthView` | FR-004, FR-005, FR-007, FR-008, FR-010, FR-014 |
| 2 | `POST /api/v1/observability/health/rerun` | none | `ObservabilityHealthView` with `rerun` | FR-009 |
| 3 | `GET /api/v1/observability/metrics` | none | `MetricsView` | FR-011, FR-012, FR-013, FR-014 |
| 4 | `GET /api/v1/observability/audit` | none | `AuditStreamView` | FR-037 |
| 5 | `GET /api/v1/observability/nodes` | none | `NodesView` | FR-038 (P3) |
| 6 | `GET /api/v1/health/settings` | none | `List<HealthCheckSettingsView>` | Legacy Considerations, FR-007 |

### 1. GET /health

```json
{ "entity": {
  "node": { "serverId": "a1b2c3d4", "name": "dotcms-node-1" },
  "generatedAt": "2026-12-09T14:00:00.120Z",
  "overall": { "status": "DEGRADED", "switchedOnCount": 12, "attentionCount": 1, "switchedOffCount": 1 },
  "checks": [
    { "name": "elasticsearch", "status": "DEGRADED", "hasRun": true,
      "message": "Search cluster did not answer within 750 ms", "error": "connect timed out",
      "lastChecked": "2026-12-09T13:59:41Z", "durationMs": 752,
      "liveness": false, "readiness": true, "failuresReportedAsDegraded": true,
      "toleranceEnabled": true, "toleranceSeconds": 30, "maxConsecutiveFailures": 3 },
    { "name": "threads", "status": "SWITCHED_OFF", "hasRun": false,
      "message": null, "error": null, "lastChecked": null, "durationMs": null,
      "liveness": true, "readiness": false, "failuresReportedAsDegraded": false,
      "toleranceEnabled": true, "toleranceSeconds": 120, "maxConsecutiveFailures": 3 }
  ] } }
```

- `status` per check: `UP`, `DEGRADED`, `DOWN`, `UNKNOWN` (switched on but not run yet) or `SWITCHED_OFF`.
- `overall.status`: the most serious among switched-on checks in the order DOWN, DEGRADED, UNKNOWN, UP; UNKNOWN when
  none is switched on. Switched-off checks never count (FR-005).
- Checks are sorted DOWN, DEGRADED, UNKNOWN, UP, SWITCHED_OFF, then by name (FR-008). Filtering by name and "needs
  attention only" happens in the browser.
- `name` is the technical name. The readable name comes from the key `observability.health.check.<name>` (FR-045).
- The check's free-form `data` map is not passed through.
- Built from `HealthStateManager.snapshot()`, which never re-evaluates tolerance and never starts a check.

### 2. POST /health/rerun

Runs every check once through `HealthStateManager.rerunAll()`. If a run is already in flight on the node, the call
joins it instead of starting another. The call waits up to the longest check timeout plus 5 seconds, then answers with
the same shape as endpoint 1 plus:

```json
"rerun": { "requestedAt": "2026-12-09T14:00:03Z", "completed": true }
```

`completed` is false when the wait ran out; the checks are still listed with whatever results they have. The node's
scheduled checks are unaffected (FR-009). The portlet's timed and chosen refreshes never call this endpoint (FR-015).

### 3. GET /metrics

```json
{ "entity": {
  "node": { "serverId": "a1b2c3d4", "name": "dotcms-node-1" },
  "generatedAt": "2026-12-09T14:00:00Z",
  "collection": "ENABLED", "configurationManaged": false,
  "metrics": [
    { "key": "db.connections.active", "headline": true, "state": "OK", "value": 12, "text": null,
      "unit": "COUNT", "period": "CURRENT", "intervalSeconds": null, "asOf": null },
    { "key": "http.requests.perMinute", "headline": true, "state": "OK", "value": 604.2, "text": null,
      "unit": "PER_MINUTE", "period": "LAST_INTERVAL", "intervalSeconds": 62, "asOf": null },
    { "key": "http.errors.serverShare", "headline": true, "state": "NOT_ENOUGH_DATA", "value": null, "text": null,
      "unit": "PERCENT", "period": "LAST_INTERVAL", "intervalSeconds": null, "asOf": null },
    { "key": "search.clusterState", "headline": true, "state": "OK", "value": null, "text": "GREEN",
      "unit": "STATE", "period": "AS_OF_CHECK", "intervalSeconds": null, "asOf": "2026-12-09T13:59:41Z" },
    { "key": "cache.invalidations.dropped", "headline": false, "state": "NOT_APPLICABLE", "value": null, "text": null,
      "unit": "COUNT", "period": "SINCE_START", "intervalSeconds": null, "asOf": null }
  ] } }
```

- The full key list, units, periods and sources are in `data-model.md` section 2.6.
- `state`: `OK`, `NOT_REPORTED` (absent, unreadable, NaN or infinite), `NOT_ENOUGH_DATA` (fewer than two readings),
  `NO_TRAFFIC` (a share or average with no completed requests in the interval) or `NOT_APPLICABLE` (for example, no
  cache transport). When `state` is not OK, `value` and `text` are null, never 0 (FR-013).
- `period`: `CURRENT`, `LAST_INTERVAL` (with the real `intervalSeconds`, normally 60 to 65), `SINCE_START`, or
  `AS_OF_CHECK` (with `asOf`, the check's last run) (FR-012).
- `collection` is `SWITCHED_OFF` when metrics collection is off on the node; then only the four figures that come from
  health checks are listed: `search.reachable`, `search.clusterState`, `cache.invalidations.dropped` and
  `cache.invalidations.failed`.
  `configurationManaged` is the value of `OBSERVABILITY_CONFIGURATION_MANAGED` and tells the UI to say "contact dotCMS
  support" instead of how to switch collection on (US3 scenario 3).

### 4. GET /audit

Before the audit events stream is part of the release:

```json
{ "entity": { "node": { "serverId": "a1b2c3d4", "name": "dotcms-node-1" }, "generatedAt": "2026-12-09T14:00:00Z",
  "availability": "NOT_IN_THIS_VERSION", "written": null, "dropped": null, "failed": null, "since": null } }
```

Once it is: `"availability": "AVAILABLE", "written": 18342, "dropped": 0, "failed": 3, "since":
"2026-12-09T08:00:00Z"`. The counts come from an `AuditStreamCountsSource` CDI bean, so they do not depend on metrics
collection being on.

| `availability` | When | Counts and `since` |
|---|---|---|
| `AVAILABLE` | A counts source is present and reports the stream switched on (`enabled` true) | As the source reports them |
| `SWITCHED_OFF` | A counts source is present and reports the stream switched off (`enabled` false) | As the source reports them (zeros when the stream was off since start) |
| `NOT_IN_THIS_VERSION` | No bean implements `AuditStreamCountsSource` | null |
| `NOT_REPORTED` | Looking the source up failed, the source threw, or it answered with no counts | null |

`SWITCHED_OFF` exists so that a stream turned off is not shown as zero events with nothing wrong. The UI says the
stream is switched off; it draws attention to a non-zero `dropped` or `failed` count whatever the availability.

What the implementing bean must guarantee: it is `@ApplicationScoped` (the portlet looks it up on every read, and a
`@Dependent` bean would be created each time and never destroyed); `counts()` returns at once from counters held in
memory, without blocking or I/O, because it runs on request threads about every 30 seconds for each open portlet
tab; `since` is never null; and no count is negative. The UI ends a read that has not answered within 10 seconds as
a failure, shows a null count as "not reported" rather than 0, and treats an `availability` value it does not know
like `NOT_REPORTED`. A failure to find or call the source, including a class that cannot be loaded, is
`NOT_REPORTED`.

### 5. GET /nodes (P3)

```json
{ "entity": { "generatedAt": "2026-12-09T14:00:04.900Z", "perNodeTimeoutSeconds": 5, "waitedMs": 5004, "nodes": [
  { "serverId": "a1b2c3d4", "name": "dotcms-node-1", "self": true, "answer": "ANSWERED",
    "overall": { "status": "UP", "switchedOnCount": 12, "attentionCount": 0, "switchedOffCount": 1 },
    "attentionCheckNames": [], "takenAt": "2026-12-09T14:00:00Z",
    "headline": [ { "key": "http.requests.perMinute", "headline": true, "state": "OK", "value": 310.0, "text": null,
                    "unit": "PER_MINUTE", "period": "LAST_INTERVAL", "intervalSeconds": 61, "asOf": null } ] },
  { "serverId": "e5f6a7b8", "name": "dotcms-node-2", "self": false, "answer": "NOT_ANSWERING",
    "overall": null, "attentionCheckNames": null, "takenAt": null, "headline": [] }
] } }
```

- Each running node (alive, heartbeat within the stale threshold, from the list the node holds in memory, so no
  database call is made) is asked in parallel through the every-node mechanism (`contracts/node-query-internal.md`,
  query `node-status`); the local node answers in-process.
- `answer`: `ANSWERED`, `NOT_ANSWERING` (no answer within 5 seconds, or connection refused) or `FAILED` (any other
  error). A node that does not answer is shown as not answering, never as down (FR-038).
- The whole call returns within 10 seconds however many nodes there are.
- Each node's part is built from its health snapshot and metrics sampler only; check messages and error text are not
  included.

### 6. GET /api/v1/health/settings

Added to the existing health resource; always requires the CMS Administrator role, whatever
`health.detailed.authentication.required` says. The existing `/api/v1/health` endpoints, their fields and the probes
are unchanged.

```json
{ "entity": [
  { "name": "elasticsearch", "switchedOff": false, "liveness": false, "readiness": true,
    "failuresReportedAsDegraded": true, "toleranceEnabled": true, "toleranceSeconds": 30,
    "maxConsecutiveFailures": 3 },
  { "name": "threads", "switchedOff": true, "liveness": true, "readiness": false,
    "failuresReportedAsDegraded": false, "toleranceEnabled": true, "toleranceSeconds": 120,
    "maxConsecutiveFailures": 3 }
] }
```

## Additive changes outside REST

- The search health check's `data` gains `clusterStatus`, `engine` and `timedOut`.
- The metric binders report NaN instead of 0 for a value that cannot be read, and three gauges are added
  (`dotcms.http.requests.duration.total_ms_tracked`, `dotcms.cache.lookups.hits`, `dotcms.cache.lookups.misses`). `/dotmgt/metrics` shows these
  changes; the release notes say so, because an alert written as "equals 0" on those gauges behaves differently.

## Rollback

All endpoints are new and additive (M-3). After a rollback, an open browser tab gets 404 from these paths; the portlet
is an opt-in Beta that the older release does not list in any menu.
