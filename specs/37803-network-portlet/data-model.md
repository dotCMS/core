# Data Model: Network (Beta) Portlet

Client-side entities, their fields, and the display rule the spec attaches to each. Updated 2026-12-03 to match `GET /api/v1/cluster/nodes` (#38032) and the approved spec (no section health, no count, no license state, no "never checked in" case); only fields the UI shows are listed. The wire format is in [contracts/cluster-nodes.md](./contracts/cluster-nodes.md); the TypeScript types are in `core-web/libs/dotcms-models/src/lib/dot-cluster-node.model.ts`. Nothing is stored; every load replaces the previous data.

## Entities

### `DotClusterNodes` — one cluster status snapshot

| Field | Type | Display rule |
|---|---|---|
| `currentServerId` | string | The node that gets the "This node" marker, is listed first and is selected first (FR-012, FR-013) |
| `nodes` | `DotClusterNode[]` | Empty → "No nodes found" (FR-043) |

### `DotClusterNode`

| Field | Type | Display rule |
|---|---|---|
| `serverId` | string | Identity and selection key; not displayed |
| `displayServerId` | string | Short server ID on the list entry, header and summary (FR-009, FR-015, FR-016) |
| `name` | string \| null | Host name on the list entry and header, full value in a tooltip (FR-009, FR-015, FR-050) |
| `clusterName` | string \| null | The "Cluster" tile, from the server's own record, so it shows even when the node did not answer (FR-016) |
| `ipAddress` | string \| null | Summary (FR-016) |
| `version` | string \| null | Summary (FR-016) |
| `lastContactSeconds` | number | "Contacted N … ago"; never `null`, the backend only lists servers with a recent heartbeat (FR-010) |
| `responded` | boolean | `false` → not-answering notice; placeholders in every section (FR-035) |
| `status` | `UP` \| `LAGGING` \| `DOWN` | Tag on the entry and header; shown as-is (FR-011) |
| `cache` | `DotClusterCacheInfo` \| null | Cache Transport section; `null` when the node did not answer |
| `search` | `DotClusterSearchInfo` \| null | Search Cluster section; same rule |
| `assets` | `DotClusterAssetsInfo` \| null | Assets section; same rule |

### `DotClusterCacheInfo`

| Field | Row (FR-020 order) | Display rule |
|---|---|---|
| `clusterName` | Cluster Name; also the section subtitle | FR-023 |
| `transport` | Cache Transport | |
| `numberOfNodes` | Number of Nodes | |
| `open` | Channel Open | true / false (FR-022) |
| `address` | Cluster Address | `null` → "N/A" if the node answered, else placeholder (FR-024) |
| `receivedBytes`, `sentBytes` | Received/Sent | `received / sent` (FR-021) |
| `port` | Cache Port | Same rule as `address` (FR-024) |

### `DotClusterSearchInfo`

| Field | Row (FR-026 order) | Display rule |
|---|---|---|
| `engine` | header subtitle | "Elasticsearch" / "OpenSearch"; `null` → omitted (FR-025) |
| `clusterName` | Cluster Name | |
| `timedOut` | Timed Out | true / false — its own value (FR-027) |
| `numberOfNodes` | Number of Nodes | |
| `numberOfDataNodes` | Number of Data Nodes | its own value (FR-027) |
| `activePrimaryShards` … `numberOfInFlightFetch` | the eight shard and task rows | whole numbers |
| `taskMaxWaitingInQueueMillis` | Maximum task queue wait | `N ms` (FR-028) |
| `activeShardsPercent` | Active shards percent | at most one decimal, unit from `network.value.percent` (FR-029, FR-049) |

### `DotClusterAssetsInfo`

| Field | Row (FR-030 order) | Display rule |
|---|---|---|
| `path` | Shared path | FR-031 |
| `canRead` | Read | true / false (FR-032) |
| `canWrite` | Write | true / false (FR-032) |

**Every section**: a `null` value renders as the "no value" placeholder `—`, never as `null`, `undefined`, `-1` or blank (FR-052).

## Client state (`DotNetworkStore`)

| Field | Meaning |
|---|---|
| `nodes` | Last successfully loaded nodes; kept when a refresh fails (FR-041) |
| `currentServerId` | From the last successful load |
| `selectedServerId` | The selected node; kept across refreshes while still reported, else the current node, else the first (FR-013, FR-037) |
| `status` | `ComponentStatus`: `INIT` → `LOADING` → `LOADED` / `ERROR` |

**Derived**: `sortedNodes` (current node first, then backend order), `selectedNode`, `showSkeleton` (no data yet and loading), `isRefreshing` (data shown and loading), `showError` (failed with no data), `showEmpty`, `showHeartbeatNotice` (data shown and `appconfiguration` → `config.cluster.heartbeatEnabled` is `false`, read from the GlobalStore `systemCluster`; absent on older instances counts as on, FR-047).

Any failed request, including a 401 or 403, goes to the shared error handler (FR-044); there is no license state.

## State transitions

```text
INIT ──load──▶ LOADING ──ok──▶ LOADED ──refresh──▶ LOADING ──ok──▶ LOADED
                  │                                   │
                  └─fail─▶ ERROR (no data: error state)└─fail─▶ ERROR (data kept, toast)
LOADING ──load──▶ (ignored; one request in flight — FR-039)
```

Exactly one of these renders (FR-048): skeleton (`INIT`/`LOADING`, no data) · error (no data) · empty · list + detail (with the heartbeat notice above it when applicable).
