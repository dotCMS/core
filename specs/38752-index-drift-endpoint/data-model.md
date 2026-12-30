# Data model: Index drift report (#38752)

No table, column or index mapping is added or changed. These are the in-memory and wire types.

## Sources read (unchanged)

| Source | Columns / fields used | Access path |
|--------|-----------------------|-------------|
| `contentlet_version_info` | `identifier`, `lang`, `variant_id` (PK), `working_inode`, `live_inode`, `version_ts` | PK keyset; PK `IN` tuples |
| `identifier` | `id` (PK), `asset_subtype` | PK join per window row |
| `dist_reindex_journal` | `ident_to_index`, `priority`, `index_val` | `dist_reindex_index4 (ident_to_index, serverid)` |
| OpenSearch content index of the slot | `_id`, `identifier_dotraw`, `languageid`, `variant`, `inode_dotraw`, `contenttype` | `ids` query; `search_after` on the four sort fields |

## IndexDriftRow (wire, one per drifting document)

| Field | Type | Rules |
|-------|------|-------|
| `identifier` | string | database identifier; for `EXTRA`, parsed from `_id` (original case); null when the document has no `identifier_dotraw` |
| `languageId` | long | null in the same case |
| `variantId` | string | original case; null in the same case |
| `documentId` | string | the OpenSearch `_id`; always set for `EXTRA`, null otherwise |
| `inode` | string | database inode of the slot; null for `EXTRA` |
| `indexedInode` | string | indexed inode; null for `MISSING` |
| `status` | enum | `MISSING` \| `EXTRA` \| `STALE` |
| `journal` | enum | `queued` \| `retrying` \| `parked` \| `none` |
| `journalReason` | string | `index_val` of the winning queue row, as stored; only for `retrying` / `parked`; never logged |

No content field value is carried (FR-002), with the stated `journalReason` exception.

## IndexDriftPage (wire, the response body)

| Field | Type | Rules |
|-------|------|-------|
| `slot` | enum | `working` \| `live` |
| `engine` | string | always `OS` |
| `index` | string | physical OpenSearch index walked |
| `phase` | object | `{ current: int, name: string }` |
| `notices` | string[] | fixed caveats: point-in-time page; full reindex in progress (when it is); `EXTRA` filtered by the document's `contenttype` (when `contentType` is set); `EXTRA` not reported (when `since` is set); what `journal` can and cannot tell in this phase (FR-010 table) |
| `orphansWithoutIdentifier` | long | total of documents without `identifier_dotraw`; present only when > 1000 |
| `rows` | IndexDriftRow[] | ≤ `limit` |
| `stoppedOnDeadline` | boolean | true when the call returned because its deadline was reached |
| `cursor` | string | next cursor; absent when the walk is complete |

## DriftCursor (opaque, base64url JSON)

| Field | Rules |
|-------|-------|
| `v` | `1` |
| `slot` | must equal the request's `index` |
| `index` | physical index walked; ≠ current active index → 409 |
| `step` | `PAGE` \| `REVERSE` |
| `db` | `[identifier, lang, variantId]` — last key scanned or returned (FR-007); null before the first window |
| `os` | the four sort values of the last document returned or scanned; null before the first reverse page |
| `orphansDone` | whether documents without `identifier_dotraw` were already reported |
| `contentType`, `since` | the filters the walk was issued for, absent when unset; a call resuming the walk must send the same ones (content type compared ignoring case) or gets 400 |

Encoded size ≤ 2 KiB. Strings bounded to their column lengths. Any violation → 400.

## Walk states

```
PAGE (db = null) ──window──▶ PAGE (db = last key) ──…──▶ PAGE exhausted
      ──▶ REVERSE (orphansDone = false) ──orphans──▶ REVERSE (orphansDone = true, os = null)
      ──page──▶ REVERSE (os = last values) ──…──▶ REVERSE exhausted ──▶ no cursor (done)
```

With `since` set, `REVERSE` is skipped (FR-008). A call moves through as many states as fit in
`limit` rows and the deadline (FR-014); the cursor records where it stopped.

## Journal classification

| Queue rows for the identifier | `journal` | `journalReason` |
|-------------------------------|-----------|-----------------|
| any row with `isParkedPriority(priority)` | `parked` | that row's `index_val` |
| else any row matching `FAILED_PREDICATE` | `retrying` | that row's `index_val` |
| else any row | `queued` | — |
| none | `none` | — |
