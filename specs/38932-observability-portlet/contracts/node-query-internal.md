# Contract: internal every-node query (not a public API)

**Resource**: `com.dotcms.rest.api.v1.observability.NodeQueryResource`, `@Path("/v1/observability/_node")`, hidden
from OpenAPI with `@Hidden`. **Client**: `com.dotcms.observability.cluster.NodeQueryClient`. Used by
`GET /nodes/{serverId}/health` and `GET /nodes/{serverId}/metrics` (User Story 7) and by `GET /logs/cluster` and
`GET /logs/download?nodes=all` (User Story 9). Node-to-node HTTP is
used rather than the cluster's pub/sub channel because a page of log entries is far larger than one database
notification can carry, and one mechanism serves both stories.

## Flow

1. An administrator's request reaches node A, which checks the CMS Administrator role as for any observability
   endpoint.
2. Node A takes the running nodes from the list it holds in memory: servers the cluster registry reports alive whose
   heartbeat is within the stale threshold (`com.dotcms.cluster.business.ServerHeartbeats`). The list is refreshed by
   the 30-second logging reconcile, so this step makes no database call (FR-014).
3. For each node it asks (one for health or metrics, every other node for logs), A builds the address from the server row's `ipAddress` and `OBSERVABILITY_NODE_URL_TEMPLATE`
   (default `http://{ipAddress}:8080`), issues a node-call token, and calls
   `GET <address>/api/v1/observability/_node/<query>` with the query's parameters, all in parallel on virtual threads. No proxy is used and redirects are not followed.
4. Each call has a 5-second deadline, its answer's body included; the calls run together, so 5 seconds bound the
   whole collection. A deadline passed or a refused connection is `NOT_ANSWERING`; any other failure is `FAILED`,
   including a reply over three times A's log buffer limit (never less than 128 MiB), which A logs at WARN.
5. A answers for itself in-process, merges the replies when there are several, and returns the public view. A builds
   one all-nodes log download at a time.

No node needs its management port, and nothing needs to be reachable from outside the cluster (FR-014).

## Request

```http
GET /api/v1/observability/_node/logs?level=WARN&names=com.dotcms.auth&after=81000&limit=2000
X-DotCMS-Node-Call: <node-call token>
```

The token travels in its own header, never in `Authorization`, so the existing API-token handling never reads it.
For the all-nodes view, `limit` is at most 2,000 per node; the all-nodes download sends `limit=all` to ask each node
for every matching entry.

## Node-call token

- Claims: the requesting administrator's user id, the target server id as audience, the query name, issued-at, an
  expiry 30 seconds later, and a unique id.
- Signed so that only nodes of this installation can issue it; it is never accepted as an API token or session.
- Accepted only by this endpoint. The general authentication chain does not recognise it.
- The receiving node checks the signature, the expiry, that the audience is its own server id, that the query matches
  the path, and that the unique id has not been used; it remembers accepted ids until they expire. It then loads the
  user and checks that the user is active and holds the CMS Administrator role. A receiving node's clock may be up to
  15 seconds behind the issuing node's.
- Any failed check answers 403 with no body detail. An unknown query name answers 404.

## Queries

| Query | Parameters | Reply body |
|---|---|---|
| `health` | none | The `ObservabilityHealthView` of that node |
| `metrics` | none | The `MetricsView` of that node |
| `logs` | the Log viewer filter parameters, `after`, `limit` | The `LogEntriesView` of that node |

`NodeQueryResource` holds the queries by name. Replies are JSON; the connector's compression applies.

## Tests

`NodeCallTokensTest` (wrong audience, wrong query, expired, reused id and clock difference),
`NodeQueryResourceTest` (refusals, including a user who is not an active CMS Administrator),
`NodeQueryClientTest` (local stub servers: deadline kept, slow node not answering), `ObservabilityNodesResourceTest`,
`ObservabilityLogResourceClusterTest` and `ClusterLogMergerTest`, and a manual three-node QA case. A security review of
the token design is a task before User Story 7 or 9 ships.
