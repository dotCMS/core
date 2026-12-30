# Contract: log profiles, logger levels, logging changes and the record of changes

**Resource**: `com.dotcms.rest.api.v1.observability.ObservabilityLoggingResource`,
`@Path("/v1/observability/logging")`, tag "Observability".

## Common rules

- Access, caching, schema and OpenAPI rules are those in `contracts/observability-api.md`: every method requires the
  CMS Administrator role through `requiredRoles`, and a non-administrator gets 401 with no data (FR-001, SC-008).
- Every write (POST, PATCH, DELETE) runs through `LoggingChangeService`: it validates, takes the advisory lock, writes
  the change and its record entry in one transaction, publishes `LoggingStateChangedEvent`, applies the change on this
  node, then waits up to `OBSERVABILITY_LOGGING_CONFIRM_WAIT_SECONDS` (10) for the other running nodes to confirm. It
  returns as soon as every running node confirmed, or when the wait ends (FR-022, FR-031). On a single node it returns
  at once.
- A write logs one INFO line naming the change, the user id and the result; reads log at DEBUG.
- Text in responses (profile names, descriptions, error messages) is resolved in the user's locale (FR-040).

## Endpoints

| # | Method and path | Body | Success entity | Errors | Requirements |
|---|---|---|---|---|---|
| 1 | `GET /logging/profiles` | none | `List<LogProfileView>` | none | FR-017, FR-021 |
| 2 | `GET /logging/loggers?filter=&page=1&per_page=50` | none | `List<LoggerStateView>` with `pagination` | 400 INVALID_PAGING | FR-028 |
| 3 | `POST /logging/changes` | `LoggingChangeForm` | 201 `LoggingChangeView` | 400 DURATION_OUT_OF_RANGE, DURATION_NOT_ALLOWED, INVALID_LEVEL, INVALID_LOGGER_NAME, PROTECTED_LOGGER, INVALID_CHANGE_TYPE; 404 UNKNOWN_PROFILE; 409 PROFILE_ALREADY_ACTIVE | FR-020 to FR-024, FR-028 to FR-032, FR-036 |
| 4 | `GET /logging/changes/active` | none | `List<LoggingChangeView>` with `generatedAt` | none | FR-033 |
| 5 | `GET /logging/changes/{changeId}` | none | `LoggingChangeView` | 404 CHANGE_NOT_FOUND | FR-022, FR-031 |
| 6 | `PATCH /logging/changes/{changeId}` | `ExtendChangeForm` | `LoggingChangeView` | 400 DURATION_OUT_OF_RANGE, END_TIME_BEYOND_MAXIMUM, NOT_EXTENDABLE; 404; 409 CHANGE_NOT_ACTIVE | FR-025 |
| 7 | `DELETE /logging/changes/{changeId}` | none | `LoggingChangeView` | 404; 409 CHANGE_NOT_ACTIVE | FR-023, FR-026, FR-031 |
| 8 | `GET /logging/history?from=&to=&page=1&per_page=50` | none | `List<ChangeRecordEntryView>` with `pagination` | 400 INVALID_PAGING, INVALID_RANGE | FR-017, FR-034 |

All paths are under `/api/v1/observability`. Paging uses `page` (from 1) and `per_page` (1 to 100, default 50) with
the standard `pagination {currentPage, perPage, totalEntries}`.

### 1. GET /logging/profiles

```json
{ "entity": [ {
  "id": "sign-in",
  "nameKey": "observability.profile.sign-in.name", "descriptionKey": "observability.profile.sign-in.description",
  "name": "Sign-in and authentication",
  "description": "Signing in, single sign-on, API tokens, account lockout and WebDAV sign-in.",
  "volume": "MODERATE", "loggerCount": 12,
  "packages": [ "com.dotcms.auth", "com.dotcms.cms.login" ],
  "classes": [ "com.dotcms.rest.WebResource" ],
  "activeChangeId": null } ] }
```

The lists above are shortened; the real lists come from `log-profiles.json`. `volume` is LOW, MODERATE or HIGH; HIGH
drives the warning before turning on (FR-021). `activeChangeId` is the id of the profile's ACTIVE change, if any.

### 2. GET /logging/loggers

```json
{ "entity": [
  { "name": "com.dotcms.content.business", "level": "DEBUG", "ownLevel": "DEBUG", "source": "PROFILE",
    "profileId": "saving-content", "changeId": "c-7f3e", "inheritedFrom": null, "protected": false },
  { "name": "com.dotcms.content.business.ContentletJsonHelper", "level": "DEBUG", "ownLevel": null,
    "source": "INHERITED", "profileId": null, "changeId": null, "inheritedFrom": "com.dotcms.content.business",
    "protected": false } ],
  "pagination": { "currentPage": 1, "perPage": 50, "totalEntries": 2 } }
```

`filter` is a part of a name (at most 300 characters). Results include registered loggers, configured `LoggerConfig`s
and names held by a change. The search never creates a Log4j logger. `source` is CONFIGURATION, PROFILE, PERSON or
INHERITED (FR-028); `protected` marks the loggers of the security, admin and activity lines.

### 3. POST /logging/changes

Requests:

```json
{ "type": "PROFILE", "profileId": "sign-in", "durationMinutes": 30 }
{ "type": "LEVEL", "name": "com.dotcms.content", "level": "DEBUG", "durationMinutes": 15 }
{ "type": "LEVEL", "name": "com.dotcms.rendering", "level": "WARN" }
{ "type": "LEVEL", "name": "ROOT", "level": "DEBUG", "durationMinutes": 10 }
```

Validation:

- `type` is PROFILE or LEVEL. `profileId` must name a shipped profile (404 UNKNOWN_PROFILE otherwise).
- `name` is `ROOT` for the root logger, or matches `^[A-Za-z_$][\w$]*(\.[A-Za-z_$][\w$]*)*$` and is at most 512
  characters. A class that has not logged yet is accepted (FR-028). A protected name, or a name below one, answers 400
  PROTECTED_LOGGER and nothing is applied (FR-036).
- `level` is one of OFF, FATAL, ERROR, WARN, INFO, DEBUG, TRACE, ALL.
- `durationMinutes` is 1 to 240 (400 DURATION_OUT_OF_RANGE otherwise). It defaults to 30 for a profile and for a level
  more detailed than INFO. For INFO or less detailed it is refused with 400 DURATION_NOT_ALLOWED: such a change lasts
  until it is changed back or the node restarts (FR-030).
- The confirmations for the root logger, TRACE and ALL are asked in the UI; the server does not require them.

201 response:

```json
{ "entity": {
  "changeId": "c-7f3e", "type": "PROFILE", "profileId": "sign-in",
  "names": [ "com.dotcms.auth", "com.dotcms.cms.login", "com.dotcms.rest.WebResource" ],
  "level": "DEBUG", "state": "ACTIVE", "origin": "PORTLET",
  "createdBy": { "userId": "dotcms.org.1", "name": "Admin User" }, "createdAt": "2026-12-09T14:00:00Z",
  "endsAt": "2026-12-09T14:30:00Z", "latestAllowedEndsAt": "2026-12-09T18:00:00Z",
  "endedBy": null, "endedAt": null,
  "confirmation": {
    "changeId": "c-7f3e", "version": 42, "requested": 2, "confirmed": 2, "complete": true, "waitedMillis": 5310,
    "nodes": [
      { "serverId": "a1b2c3d4", "name": "dotcms-node-1", "self": true,  "state": "CONFIRMED",
        "confirmedAt": "2026-12-09T14:00:00.412Z", "message": null },
      { "serverId": "e5f6a7b8", "name": "dotcms-node-2", "self": false, "state": "CONFIRMED",
        "confirmedAt": "2026-12-09T14:00:05.301Z", "message": null } ] } },
  "messages": [] }
```

- `endsAt` is null for an untimed change, which the UI shows as "until restart".
- `messages` may hold: "The security, admin and activity loggers were left unchanged." (a parent or root change); "A
  profile is holding this logger; your change takes precedence, and the profile will not change it back." (FR-032);
  "This change lasts until it is changed back or the node restarts. A lasting change belongs in the logging
  configuration." (FR-030).
- 409 PROFILE_ALREADY_ACTIVE carries the active change as `entity`, so the UI can offer to extend it.

### 4. GET /logging/changes/active

Every ACTIVE change, from the portlet and from the legacy API (marked `origin: "API"`), served from the node's
in-memory snapshot without a database read (FR-014, FR-033). Each item is a `LoggingChangeView` without
`confirmation`. Polled every 30 seconds by the notice above the sections.

The answer also carries `generatedAt`, the server time when it was built, as ISO-8601 text beside `entity`, as the
health and metrics answers do. The notice counts down from each change's `endsAt` with the clock offset taken from it
(R-46), not from the browser's clock or the HTTP `Date` header, which a proxy may rewrite or drop.

```json
{ "entity": [ { "changeId": "c-7f3e", "type": "PROFILE", "endsAt": "2026-12-09T14:30:00Z", "...": "..." } ],
  "generatedAt": "2026-12-09T14:00:00.120Z",
  "errors": [], "messages": [], "i18nMessagesMap": {}, "permissions": [], "pagination": null }
```

### 5. GET /logging/changes/{changeId}

The change in any state, with `confirmation` recomputed from the node-state table, so the UI can show confirmations
that arrived after the write returned. It is called only by the explicit "recheck confirmations" action after a write,
never when a section opens or refreshes.

### 6. PATCH /logging/changes/{changeId}

Request `{ "extendByMinutes": 60 }` (1 to 240). The minutes are added to the current end time. The new end time must
not be later than `latestAllowedEndsAt`, the first turn-on plus 240 minutes; otherwise 400 END_TIME_BEYOND_MAXIMUM
with a message naming the latest allowed time. An untimed change answers 400 NOT_EXTENDABLE. The response is the
change with the new `endsAt` and a fresh `confirmation`. The record gets an EXTENDED entry with the old and new end
times (FR-025).

### 7. DELETE /logging/changes/{changeId}

Turns the change off. This is also the Undo action for a level change (FR-031). Any administrator may call it
(FR-026); the confirmation that names who turned a profile on is asked in the UI from `createdBy` and `createdAt`. The
response has `state: "TURNED_OFF"`, `endedBy`, `endedAt` and a fresh `confirmation`. The record gets TURNED_OFF for a
profile and LEVEL_REVERTED for a level change.

### 8. GET /logging/history

```json
{ "entity": [ {
  "id": 91, "changeId": "c-7f3e", "action": "EXTENDED", "type": "PROFILE", "profileId": "sign-in",
  "names": [ "com.dotcms.auth", "com.dotcms.cms.login", "com.dotcms.rest.WebResource" ], "level": "DEBUG",
  "origin": "PORTLET", "by": { "userId": "dotcms.org.2", "name": "Second Admin" }, "at": "2026-12-09T14:20:00Z",
  "endsAt": "2026-12-09T15:30:00Z", "previousEndsAt": "2026-12-09T14:30:00Z" } ],
  "pagination": { "currentPage": 1, "perPage": 50, "totalEntries": 37 } }
```

- `action`: TURNED_ON, EXTENDED, TURNED_OFF, ENDED_BY_TIME, LEVEL_SET, LEVEL_REVERTED.
- For ENDED_BY_TIME, `by` is null and `origin` is SYSTEM.
- Newest first. `from` defaults to 30 days ago and `to` to now; `from` later than `to` answers 400 INVALID_RANGE.
- Served from the node's in-memory copy of the record, which the 30-second reconcile reloads only when a change was
  written or ended, so opening the Logging section makes no database call (FR-014). Called when the section opens and
  after a change, never on a timer.
- User email addresses are never returned.

## Error shape

Every 4xx other than authentication:

```json
{ "entity": null,
  "errors": [ { "errorCode": "DURATION_OUT_OF_RANGE", "message": "Duration must be between 1 and 240 minutes.",
                "fieldName": "durationMinutes" } ],
  "messages": [], "i18nMessagesMap": {}, "permissions": [], "pagination": null }
```

400 goes through `BadRequestException` with an entity; 404 and 409 are built in the resource. A 409 carries the
current change in `entity`. Each code has the message key `observability.error.<CODE>`. Authentication failures keep
the shape `WebResource` produces: 401 with `{"message": ...}`.

## Rollback

All endpoints are new and additive (M-3). The stored data behind them is new tables that older releases ignore (see
`data-model.md`). After a rollback, loggers changed while the newer release ran stay at their levels on each node
until that node restarts.
