# Contract: changes to the existing logger-level API

**Resource**: `com.dotcms.rest.api.v1.system.logger.LoggerResource`, `@Path("/v1/logger")` (existing). This is a REST
contract change in rollback category M-3 (`docs/core/ROLLBACK_UNSAFE_CATEGORIES.md`), as the spec's Legacy
Considerations state.

## PUT /api/v1/logger

### Request

Unchanged, with one optional field added:

```json
{ "name": "com.dotmarketing.common.db.DotConnect,com.dotcms.listeners.SessionMonitor", "level": "DEBUG",
  "durationMinutes": 15 }
```

- `name`: one or more comma-separated logger, package or class names, as today. Each part is now trimmed and empty
  parts are dropped, so `a, b` names `a` and `b`. `ROOT` now names the root logger (see Behaviour changes).
- `level`: as today.
- `durationMinutes` (new, optional): 1 to 240. Without it the change is untimed, as today: it lasts until it is
  changed back or the node restarts, and nodes that start later do not apply it. With it, the change ends by itself
  and is applied by nodes that start or join before it ends, like a change made in the portlet. A value out of range
  answers 400.

### Response

Existing fields unchanged; one top-level field added through `ResponseEntityLoggerChangeView`, a subclass of
`ResponseEntityView<List<LoggerView>>`.

Before:

```json
{ "entity": [ { "name": "com.dotmarketing.common.db.DotConnect", "level": "DEBUG" },
              { "name": "com.dotcms.listeners.SessionMonitor", "level": "DEBUG" } ],
  "errors": [], "messages": [], "i18nMessagesMap": {}, "permissions": [], "pagination": null }
```

After:

```json
{ "entity": [ { "name": "com.dotmarketing.common.db.DotConnect", "level": "DEBUG" },
              { "name": "com.dotcms.listeners.SessionMonitor", "level": "DEBUG" } ],
  "errors": [], "messages": [], "i18nMessagesMap": {}, "permissions": [], "pagination": null,
  "confirmation": { "changeId": "c-80aa", "version": 57, "requested": 2, "confirmed": 2, "complete": true,
                    "waitedMillis": 4870, "nodes": [ { "serverId": "a1b2c3d4", "name": "dotcms-node-1", "self": true,
                    "state": "CONFIRMED", "confirmedAt": "2026-12-09T14:10:00.101Z", "message": null } ] } }
```

`confirmation` has the shape described in `contracts/logging-api.md`. Clients must treat it as optional, because an
older release does not send it.

### Behaviour changes

- **Package names reach their classes (FR-029).** A level set on a package now applies to every class in it and below
  it, including classes that start logging later, because the change is made on a `LoggerConfig` of that name rather
  than on one logger instance. A name that is a single class changes the same logger as before. The entity item shows
  the name given and its new level, the same shape as before.
- **Protected loggers are refused (FR-036).** If any name is a logger of the security, admin or activity lines, or
  lies below one, the whole request answers 400 with `errorCode` `PROTECTED_LOGGER`, naming the logger, and nothing is
  applied. A change to a parent package or to the root logger is applied and leaves those loggers at their own level;
  `messages` says so.
- **Changes are recorded (FR-034).** Each call creates a logging change with origin API and a LEVEL_SET record entry,
  and appears in the portlet's notice and record of changes.
- **Nodes confirm (FR-031).** The call applies the change through `LoggingChangeService` and waits up to
  `OBSERVABILITY_LOGGING_CONFIRM_WAIT_SECONDS` (10) for every running node to confirm, and the answer reports which
  did. Today it publishes the change and answers at once, so on a cluster the answer can now take up to that long.
- **`ROOT` means the root logger.** Today `name=ROOT` sets a logger literally named `ROOT`, which no class logs
  through. It now changes the root logger, as in the portlet API, with the same rules (FR-030).
- **Names are checked.** Each trimmed name must match `^[A-Za-z_$][\w$]*(\.[A-Za-z_$][\w$]*)*$` and be at most 512
  characters. A name that does not answers 400 with `errorCode` `INVALID_LOGGER_NAME` and nothing is applied. Today
  such a name is accepted and sets a logger of that literal name.
- The call no longer publishes `ChangeLoggerLevelEvent`. Newer nodes still apply that event when an older node sends
  it during a rolling upgrade.

### Unchanged

- An invalid level answers 400. A signed-in non-administrator gets 403, through the existing `isAdmin()` check and
  `DotSecurityException`. An anonymous caller gets 401. A request with no names answers 404 as today.
- A well-formed name that matches no existing logger is still accepted and sets that name.

## GET /api/v1/logger and GET /api/v1/logger/{name}

Request and response unchanged. Internally they read state through `LogLevelEngine.find` and `currentState`, which do
not create a Log4j logger for the name asked about. The levels reported are the effective levels, which now reflect
package changes. Both gain `@Operation` and `@ApiResponses` annotations, which only add to `openapi.yaml`.

## Release notes

State the package cascade, the refusal of changes to the security, admin and activity loggers, the recording of
changes, the added wait on a cluster, the optional duration, the new optional `confirmation` field, that `ROOT` now
means the root logger, and that names are trimmed and a malformed name now answers 400.

## Rollback

After a rollback the older release answers without `confirmation`, a package name again changes only the logger of
that name, and the stored changes are ignored. Loggers changed while the newer release ran stay at their levels on
each node until that node restarts, as the spec states.
