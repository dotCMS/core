# Contract: Log viewer

**Resource**: `com.dotcms.rest.api.v1.observability.ObservabilityLogResource`, `@Path("/v1/observability/logs")`, tag
"Observability".

## Common rules

- Access, caching, schema and OpenAPI rules are those in `contracts/observability-api.md`: every method requires the
  CMS Administrator role through `requiredRoles` (FR-001, SC-008).
- Every answer is built from the node's in-memory buffer (`LogCapture`). Nothing is read from log files and nothing is
  stored. Each poll logs at DEBUG only; nothing is logged from inside the capture appender.
- Times in JSON are epoch milliseconds (the browser formats them in the administrator's time zone with milliseconds,
  FR-047). Entry text is returned exactly as captured; the UI shows it literally.

## Filter parameters (shared by every endpoint)

| Parameter | Meaning | Validation |
|---|---|---|
| `level` | Minimum level; matches entries at that level or more serious | TRACE, DEBUG, INFO, WARN, ERROR or FATAL, in any letter case |
| `logger` | One or more parts of a name, comma-separated; a logger matches when its name contains any of them | At most 50 terms, each at most 300 characters |
| `names` | One or more scoped names, comma-separated; a logger matches when it is the name or lies below it after `.` or `$` | At most 200 names, each at most 300 characters of `[A-Za-z0-9_.$]` |
| `text` | Literal text matched without regard to case in the message or the stack trace | At most 500 characters |
| `from`, `to` | Time range, ISO-8601 instants, inclusive | `from` no later than `to` |

A logger matches the name filter when it matches any `logger` term or any `names` entry. All set filters combine
(FR-048). Invalid input answers 400 with the error shape in `contracts/logging-api.md`.

Invalid input answers 400 with one of these error codes, naming the parameter in `fieldName`:

| Error code | Parameter | When |
|---|---|---|
| `INVALID_LOG_LEVEL` | `level` | Not one of the six levels (OFF, ALL and empty included) |
| `INVALID_LOGGER_FILTER` | `logger` | More than 50 terms, or a term longer than 300 characters |
| `INVALID_NAMES_FILTER` | `names` | More than 200 names, a name longer than 300 characters, or a character outside `[A-Za-z0-9_.$]` |
| `INVALID_TEXT_FILTER` | `text` | Longer than 500 characters |
| `INVALID_RANGE` | `from` or `to` | Not an ISO-8601 instant, or `from` later than `to` |
| `INVALID_LOG_PAGING` | `after`, `before` or `limit` | Not a whole number, `limit` below 1 or above the buffer size |
| `INVALID_TIME_ZONE` | `tz` | Not a known IANA zone id |
| `INVALID_NODES` | `nodes` | Not `this` or `all` |

## Endpoints

| # | Method and path | Extra parameters | Answer | Requirements |
|---|---|---|---|---|
| 1 | `GET /api/v1/observability/logs` | `after` (default -1), `before` (optional), `limit` (default 2,000, at most the buffer size) | `LogEntriesView` | FR-046 to FR-049 |
| 2 | `GET /api/v1/observability/logs/cluster` | `after` as `serverId:seq,...` | `ClusterLogEntriesView` | FR-053 (P3) |
| 3 | `GET /api/v1/observability/logs/download` | `nodes` (`this` or `all`), `tz` (IANA zone id, default `UTC`) | `text/plain; charset=utf-8` file | FR-051 |

### 1. GET /logs

```json
{ "entity": {
  "node": { "serverId": "a1b2c3d4", "name": "dotcms-node-1" }, "generatedAt": "2026-12-09T14:00:02.004Z",
  "entries": [
    { "seq": 81234, "timestamp": 1796824801512, "level": "ERROR", "logger": "com.example.Auth",
      "thread": "http-nio-8080-exec-7", "message": "Assertion rejected\nsecond line",
      "thrown": "java.lang.IllegalStateException: ...",
      "messageTruncated": false, "thrownTruncated": false }
  ],
  "matched": 412, "skipped": 0, "missed": 0, "cursor": 81240, "reset": false,
  "earliestTimestamp": 1796821200034, "heldEntries": 25000, "capturingSince": 1796820000000,
  "maxEntries": 25000, "maxBytes": 50331648,
  "notHeld": { "count": 0, "first": null, "last": null },
  "levelNotes": [ { "name": "com.dotcms.auth", "effectiveLevel": "INFO" } ] } }
```

- `entries` are the matches with `seq` greater than `after` (and less than `before` when given), oldest first, at
  most `limit` of the newest. `before` loads the next older page when the administrator scrolls past the oldest
  loaded entry.
- `matched` counts every held entry matching the filters (FR-048). `skipped` counts matches newer than `after` that
  were not returned because of `limit` (FR-049). `missed` counts entries evicted after `after` before they could be
  read; their match status is unknown.
- `cursor` is the newest sequence published to readers, which the client sends back as `after`; it advances even
  when nothing matched. An entry whose writer has taken a sequence number but not yet stored the entry holds the
  cursor back until it lands, so following does not pass an entry that lands a moment late. A number left unfilled
  for a second, as when an Error strikes the writer, is passed so following cannot stop. An entry stored more than a
  second after its number was first seen unfilled is therefore not delivered to a follower and is not counted in
  `missed`, though a fresh read (`after=-1`, or with `before`) shows it.
- `reset` is true when `after` is above `cursor`, as when the node restarted and numbered its entries from 1 again.
  The answer is then read as if `after` were -1: `entries` is the newest page, which replaces what the client holds,
  and `missed` is 0, since the entries lost with the restart cannot be counted. A node that restarted and has
  already numbered past the client's cursor cannot be told apart by `after`, so the client also compares
  `capturingSince` with the previous answer and, when it changed, loads the newest page again with `after=-1`.
- `earliestTimestamp` is the time of the earliest entry held, and `heldEntries` how many are held. Both are in every
  answer and the section always shows them (FR-046). The buffer holds at least the last 20,000 entries of typical size
  (message and stack trace together averaging up to 1,000 characters) with the default 48 MiB limit; larger entries
  lower `heldEntries`, and the memory used stays within `maxBytes`.
- `notHeld` reports entries the node failed to hold, with how many and the first and last time (FR-046). Eviction of
  the oldest entries by the caps is not counted here.
- `levelNotes` lists, when `level` is more detailed than INFO, each filtered name (or the root logger when no name
  filter is set) whose effective level is less detailed than `level`, so the UI can say such entries are not written
  until a profile or a level turns them on.
- A message with line breaks is one entry; the UI marks it as continuing (FR-047). `messageTruncated` and
  `thrownTruncated` mark text cut at 10,000 characters when the entry was held, which also ends with a visible
  marker; the full text is never stored (FR-046).

Following: the client polls with the last `cursor` every 2 seconds while following and while the tab is visible, at most
one request in flight; an answer with `reset` replaces the entries shown. Opening the section and changing a filter ask
with `after=-1` and the default `limit` (2,000), so only the newest page is loaded; `matched` gives the exact total and
older pages load on demand with `before`. Resuming after a pause asks from the saved cursor with `limit` equal to
`maxEntries`, so every matching entry still held comes back (FR-049).

### 2. GET /logs/cluster (P3)

Takes the same filters. The serving node answers for itself and asks every other running node through the every-node
mechanism (`contracts/node-query-internal.md`, query `logs`), 5 seconds per node; the nodes are asked together, so that bounds the whole request. Each node returns
at most 2,000 entries per request, including when resuming; matches beyond that are counted in `skipped`, as FR-049
allows when entries arrive faster than they can be shown. Each node's `heldEntries` and `earliestTimestamp` are
listed with it.

```json
{ "entity": {
  "generatedAt": "2026-12-09T14:00:04.950Z",
  "entries": [ { "seq": 81234, "timestamp": 1796824801512, "level": "ERROR", "logger": "...", "thread": "...",
                 "message": "...", "thrown": null, "messageTruncated": false, "thrownTruncated": false,
                 "serverId": "a1b2c3d4", "nodeName": "dotcms-node-1" } ],
  "matched": 1290, "skipped": 0,
  "cursors": { "a1b2c3d4": 81240, "e5f6a7b8": 40122 },
  "nodes": [
    { "serverId": "a1b2c3d4", "name": "dotcms-node-1", "self": true, "answer": "ANSWERED",
      "earliestTimestamp": 1796821200034, "heldEntries": 25000, "matched": 412,
      "capturingSince": 1796820000000, "maxEntries": 25000 },
    { "serverId": "c9d0e1f2", "name": "dotcms-node-3", "self": false, "answer": "NOT_ANSWERING",
      "earliestTimestamp": null, "heldEntries": null, "matched": null, "capturingSince": null,
      "maxEntries": null } ] } }
```

Entries from every answering node are ordered by time, then node name, then sequence, each labelled with its node
(SC-014). A node that does not answer within 5 seconds is listed as not answering, and the other nodes' entries are
still shown (FR-053).

Each item of `nodes` carries that node's `capturingSince`, null when it did not answer or is not capturing. The client
starts over, with no cursors, when a node's value changes, as that node restarted. A node missing from `cursors` did
not answer: the client keeps the cursor it had for that node.

Each item of `nodes` also carries `maxEntries`, the most entries that node's own buffer holds, null when it did not
answer. The top-level `maxEntries` is the sum over the answering nodes. The client keeps each node's value by server
id, so a node that is silent for a poll keeps its share, and a node no longer listed in `nodes` drops out; the list is
bounded by the sum of those values.

### 3. GET /logs/download

Returns every held entry that matches the filters, not only those loaded in the browser (FR-051), as a streamed text
file named `dotcms-log-<node or "all-nodes">-<yyyyMMdd-HHmmss>.txt`. Each entry is written as:

```text
2026-12-09T15:00:01.512+01:00 ERROR [http-nio-8080-exec-7] dotcms-node-1 com.example.Auth - Assertion rejected
  second line
java.lang.IllegalStateException: ...
```

- The time carries its offset from UTC in the zone given by `tz` (the browser sends its own zone); an invalid zone id
  answers 400.
- Control characters other than tab and newline are replaced with `?`. Continuation lines of a message are indented by
  two spaces so each entry stays recognisable.
- With `nodes=all`, the file holds the matching entries of every answering node, merged by time, and ends with a line
  per node that did not answer. A node builds one all-nodes download at a time: another waits 10 seconds for it and is
  then refused with 429 `LOG_DOWNLOAD_BUSY`.

## Rollback

All endpoints are new and additive (M-3). Nothing is stored; rolling back removes the buffer at the next start.
