# Contract: `GET /api/v1/index/migration/drift`

Hidden from OpenAPI (`@Hidden`); documented here and in `@Operation` for maintainers.

## Request

| Parameter | In | Required | Rules |
|-----------|----|----------|-------|
| `index` | query | yes | `working` \| `live` |
| `limit` | query | no | 1–1000, default 1000 |
| `cursor` | query | no | value returned by the previous call, ≤ 2 KiB |
| `contentType` | query | no | content type variable, ≤ 255 chars |
| `since` | query | no | ISO-8601 instant |

Authentication: backend user. Authorization: CMS Administrator **and** member of the role named by
`OS_MIGRATION_INDEX_VISIBILITY_ROLE_KEY` (default `os_migration_qa`), via
`MigrationReadinessResource.isMigrationSupportUser`.

Order of checks: authentication → access gate → input validation → node guard → cluster guard →
work.

## 200 response

```json
{
  "slot": "working",
  "engine": "OS",
  "index": "cluster_abc.working_20261127.os",
  "phase": { "current": 1, "name": "PHASE_1_DUAL_WRITE_ES_READS" },
  "notices": [
    "Each page is a point-in-time view of the rows it read, not a snapshot of the whole slot.",
    "Phase 1: journal 'none' is the expected outcome of an OpenSearch write failure (logged only); 'retrying'/'parked' do not say which engine failed."
  ],
  "rows": [
    { "identifier": "SYSTEM_HOST", "languageId": 1, "variantId": "DEFAULT", "documentId": null,
      "inode": "0b2c…", "indexedInode": null, "status": "MISSING", "journal": "none" },
    { "identifier": "9f1e…", "languageId": 1, "variantId": "DEFAULT", "documentId": "9f1e…_1_DEFAULT",
      "inode": null, "indexedInode": "77aa…", "status": "EXTRA", "journal": "parked",
      "journalReason": "…" }
  ],
  "stoppedOnDeadline": false,
  "cursor": "eyJ2IjoxLC…"
}
```

Field rules: see `data-model.md` (IndexDriftPage, IndexDriftRow). `cursor` absent ⇒ walk complete.

## Errors

| Status | When | Body message (no internals, no migration wording on 403) |
|--------|------|-------------------------------------------------------------|
| 400 | invalid `index`/`limit`/`since`/`contentType`, malformed or foreign-slot cursor, a cursor sent with other `contentType`/`since` than the call that issued it, or a `limit` below the block of documents without `identifier_dotraw` (`min(total, 1000)`) | names the bad parameter, or the smallest `limit` that holds the block |
| 401 | no authenticated backend user | standard |
| 403 | not a migration support user | `Access denied` |
| 409 | cursor's index is no longer the slot's active index | restart the report |
| 409 | phase has no OpenSearch target, or the slot's index does not exist | states which |
| 409 | the Elasticsearch and OpenSearch index stores name different indices for the slot (failed switchover copy) | names both; run a full reindex |
| 409 | phases 2-3: the OpenSearch index store, which production reads, names no index for the slot | run a full reindex |
| 429 | another drift call is running on any node | try again later |
| 503 | statement time limit hit; OpenSearch error, `timed_out`, or failed shards; tie group larger than one window | states which, with the tied values in the last case |

## Guarantees (from the spec)

- Read-only: no write to the database, the reindex queue or any index.
- At most one call cluster-wide; per node at most one call holds a database connection.
- Each iteration reads ≤ 1000 database keys and sends ≤ 1000 ids or one `search_after` page.
- A call ends within its deadline (10 s default, ≤ 30 s) plus one statement limit or one OpenSearch
  cancel interval.
