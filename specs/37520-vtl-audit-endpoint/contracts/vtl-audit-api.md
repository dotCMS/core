# Contract: `/api/v1/index/migration/velocity`

Resource: `com.dotcms.rest.api.v1.index.VtlAuditResource`, `@Path("/v1/index/migration/velocity")`.
The report is a list of *findings*; each write the operator makes is a *rewrite* with its own id and
manifest, so publishing and reverting address that rewrite by id in the path.
It lives next to `MigrationReadinessResource` and follows the same conventions:
- `@Hidden` and `@Operation(tags = {"Internal APIs"})`;
- responses are typed records serialized by Jackson, with no `ResponseEntityView` envelope (the
  same choice as readiness, `MigrationReadinessResource.java:107-109`);
- every method has `@Operation`/`@Parameter` descriptions, and `openapi.yaml` is regenerated.

**Every operation:**
- 401 when unauthenticated;
- 403 unless the caller is a CMS administrator **and** holds the migration role (FR-025);
- one security log entry (FR-026).

**Writing operations** (`POST /rewrites` with `dryRun=false`, `_publish`, `_revert`) return 409 while
another one runs (FR-014a). The body is `{ "error": "WRITE_IN_PROGRESS", "runId": "<id>" }`.

## Ships first (no schema change)

### `GET /velocity/findings`
Query: `store` (repeatable, optional), `lockedOnly` (bool, FR-004a), `includeInformational` (bool,
default false).

200:
```json
{
  "generatedAt": "2026-12-02T18:00:00Z",
  "totals": { "findings": 12, "autoRewritable": 7, "manual": 4, "informational": 1,
              "convertedPublishPending": 1, "lockedObjects": 1, "unresolvableIncludes": 0 },
  "noEquivalentUsage": [ { "type": "SearchHits", "member": "maxScore", "findings": 2,
                           "trackedIn": "#38766" } ],
  "findings": [ {
    "store": "DB_TEMPLATE", "objectType": "template", "objectId": "…", "name": "Home",
    "part": "header", "line": 14, "column": 9, "rule": "ES_RAW_CALL",
    "classification": "AUTO_REWRITABLE", "severity": "NORMAL", "affects": "BOTH",
    "status": "OPEN", "reason": null,
    "lock": { "lockedBy": "…", "lockedOn": "…" },
    "includedBy": [], "goesLiveOnApply": null
  } ]
}
```

`classification` is one of `AUTO_REWRITABLE`, `MANUAL`, `INFORMATIONAL` (only with
`includeInformational=true`) or `UNRESOLVED_INCLUDE` (an include whose path is computed at render
time; always returned, counted in `totals.unresolvableIncludes` and in no other total).
`status` is `OPEN` or `CONVERTED_PUBLISH_PENDING` (FR-003a). Code is never included in the audit
report, only locations.

`noEquivalentUsage.member` is the name a template writes: the property form of a getter
(`maxScore`, `timedOut`), never the Java getter (`getMaxScore`). Suggestions and `toString` are not
listed there: their uses are reported and counted under their fixed rules, `SUGGESTIONS` and
`TO_STRING_AS_JSON`.

## Ships after #38766

### `POST /velocity/rewrites`
Body:
```json
{ "dryRun": true, "targets": ["<field inode>", "<workflow action class id>"],
  "unlock": ["<identifier>"] }
```
- `targets` opts unversioned objects in (FR-013).
- `unlock` names locked objects to unlock (FR-029).

`dryRun:true` returns 200: per object, its identity, the `changes` (`line`, `before`, `after`),
`goesLiveOnApply`, and a `wouldSkip` list with reasons. Nothing is written and no run is
recorded (FR-010).

`dryRun:false` returns 200, or 200 with an empty body when nothing was written (FR-014):
```json
{ "runId": "…", "state": "APPLIED", "manifest": { …see GET /velocity/rewrites/{runId}… },
  "skipped": [ { "objectId": "…", "reason": "LOCKED", "lockedBy": "…", "lockedOn": "…" } ],
  "goesLive": [ { "objectId": "…", "via": "#dotParse('/application/vtl/x.vtl') in template Home" } ] }
```

### `POST /velocity/rewrites/{runId}/_publish`
No body.
- 200: `published`, `publishManually` (each with a reason: `MODIFIED_AFTER_APPLY`,
  `AUTHOR_CANNOT_PUBLISH`, `WOULD_PUBLISH_UNCHECKED_CONTAINERS` with the container list). The
  last reason covers containers outside the run and containers in the run that did not pass
  their own checks (FR-019b).
- 404: unknown run.
- 409: the run is reverted (FR-020).

### `POST /velocity/rewrites/{runId}/_revert`
No body.
- 200: `restored`, `revertManually` (`MODIFIED_AFTER_APPLY`), `missing`, `rebuiltFromManifest`.
- An already reverted run returns 200 with `"alreadyReverted": true` and no change (FR-022).
- 404: unknown run.

### `GET /velocity/rewrites`
Query: `page`, `perPage` (default 50). Returns 200 with `runId`, `createdAt`, `operator`,
`objectsTouched` and `state`, newest first (FR-023).

### `GET /velocity/rewrites/{runId}`
- 200: the run plus every manifest entry. The previous code is included, because this is the
  backup an operator may need to restore by hand (FR-024, SC-008).
- 404: unknown run.
