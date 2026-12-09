# Contract: what each portlet section calls

The portlet (`core-web/libs/portlets/dot-observability`, id `observability-beta`) calls only the endpoints below,
through `DotObservabilityService` and `DotObservabilityLogsService`. All are admin-only. The shell requests nothing
until it knows the signed-in user is an administrator (FR-002).

| Section (route) | On open | Timed refresh (30 s, tab visible) | Actions |
|---|---|---|---|
| Shell (every section) | `GET /logging/changes/active` for the notice | same | Turn off from the notice: `DELETE /logging/changes/{id}` |
| Overview (`overview`) | `GET /health`, `GET /metrics`, `GET /logging/changes/active`, `GET /audit`, in parallel; P3: `GET /nodes` | same | "Turn on a log profile": `GET /logging/profiles`, then `POST /logging/changes` |
| Health (`health`) | `GET /health` | same | Re-run checks: `POST /health/rerun` |
| Metrics (`metrics`) | `GET /metrics` | same | Refresh |
| Logging (`logging`) | `GET /logging/profiles`, `GET /logging/history` | none (only the notice's poll) | `POST /logging/changes`, `PATCH /logging/changes/{id}`, `DELETE /logging/changes/{id}`, `GET /logging/loggers?filter=` (300 ms debounce), `GET /logging/changes/{id}` to recheck confirmations |
| Log viewer (`logs`) | `GET /logs` with the filters from the address and the default `limit` (2,000, the newest page); older pages with `before` while scrolling; resume with `limit` = buffer size | `GET /logs?after=<cursor>` every 2 s while following and visible | Download: `GET /logs/download?tz=<browser zone>`; all nodes (P3): `GET /logs/cluster`, `GET /logs/download?nodes=all` |
| Audit stream (`audit`) | `GET /audit` | same | Refresh |

Paths are relative to `/api/v1/observability`.

## Address parameters of the Log viewer

`level`, `logger` (comma-separated parts of names), `names` (comma-separated scoped names, set by links), `text`,
`from`, `to` (ISO-8601), `nodes=all` and `follow=false`. Filter changes use `router.navigate` with `replaceUrl: true`,
so they add neither history entries nor breadcrumbs (FR-003, FR-048, FR-053). The helper `logViewerLink(filter)`
builds the one-click links from an active profile (its package and class names), a level change (its names) and a
record entry (its names, with `from` at the time of the change and `to` at its end once ended) (FR-050).

The Log viewer always shows the number of entries the node holds and the time of the earliest (`heldEntries` and
`earliestTimestamp`, per node in the all-nodes view), so a lower count caused by large entries is visible (FR-046).

## Shared handling

- A failed read keeps the data on screen and shows how old it is, with no dialog (FR-016). Only a 401 for a known
  administrator goes to the shared HTTP error handler, which sends the user to sign in.
- A 401 or 403 for a user not known to be an administrator shows the access message (FR-002).
- Refusals are shown inline from `errors[].errorCode`, mapped to translated text; server text is not shown verbatim.
- Countdowns use `endsAt` and the clock offset from `generatedAt`.
