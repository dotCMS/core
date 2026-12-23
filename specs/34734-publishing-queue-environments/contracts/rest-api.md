# REST contracts

New and changed server operations. Everything not listed is reused unchanged (research R3, R5, R6).
All responses use the standard `ResponseEntityView` envelope (`{ entity, errors, messages, ... }`)
unless noted. `openapi.yaml` is regenerated with the Java changes.

## New

### `GET /api/v1/environments` — list every environment for management (FR-015, FR-037)

- **Access**: backend user; CMS Admin or Configuration portlet, else 403.
- **License**: Professional or above, else 403 with the license message (the dialog shows its unlicensed state from the license level first).
- **200**:

```json
{
  "entity": {
    "canRequestToken": true,
    "environments": [
      {
        "id": "e1", "name": "Production", "pushMode": "PUSH_TO_ONE",
        "whoCanSend": [ { "id": "r1", "name": "Publishers", "type": "ROLE" },
                        { "id": "r9", "name": "Jane Doe", "type": "USER" } ],
        "endpoints": [
          { "id": "p1", "name": "prod-1", "protocol": "https", "address": "prod.example.com",
            "port": "443", "enabled": true, "hasKey": true, "properties": null }
        ]
      }
    ]
  }
}
```

- Ordered by environment name; endpoints in the order the legacy tab shows them (Check Integrity's "first endpoint" rule depends on it). Receiving endpoints are excluded.

### `GET /api/v1/environments/{environmentId}/endpoints/_status` — endpoint status (FR-035, FR-035a, FR-035b, #38027)

- **Access**: as above. 404 if the environment does not exist.
- **Query**: `refresh=true` bypasses the cache (not used by the dialog by default).
- **Behaviour**: for each Dynamic endpoint, a cached result younger than `PUSH_PUBLISH_STATUS_CHECK_CACHE_SECONDS`, or a probe of `GET {endpoint}/api/auditPublishing/get/{random-uuid}` bounded by `PUSH_PUBLISH_STATUS_CHECK_TIMEOUT_MS`, run concurrently; Static types return `NOT_APPLICABLE` and disabled endpoints `DISABLED`, both without a call. The stored key never appears in the response or the logs.
- **200**:

```json
{
  "entity": [
    { "endpointId": "p1", "status": "SUCCESS", "reason": null, "checkedAt": "2026-12-08T15:04:05Z" },
    { "endpointId": "p2", "status": "FAILED", "reason": "TOKEN_EXPIRED", "checkedAt": "2026-12-08T15:04:05Z" },
    { "endpointId": "p3", "status": "NOT_APPLICABLE", "reason": null, "checkedAt": null }
  ]
}
```

- Probe mapping: receiver `404` without `WWW-Authenticate` → `SUCCESS`; `401` `__expired_token__` → `FAILED/TOKEN_EXPIRED`; `401` `__invalid_token__` → `FAILED/TOKEN_INVALID`; timeout or refused → `FAILED/UNREACHABLE`; no stored key → `FAILED/NO_KEY` (no call); anything else → `NOT_AVAILABLE`.

## Changed

### `PUT /api/v1/environments/endpoints/{id}` — keep stored secrets (FR-022)

- `authorizationToken` null or blank → the stored key is kept (today it is overwritten).
- For `awss3` / `static`: a secret property whose value equals the mask returned by the listing is restored from the stored properties.
- Saving or deleting an endpoint invalidates its cached status.

### `GET /api/v1/publishing` and `GET /api/v1/publishing/{bundleId}` — bundle origin (FR-044)

New nullable fields on each item / the detail entity:

| Field | Type |
|---|---|
| `pushedBy` | string (full name) |
| `createdBy` | string (full name) |
| `direction` | `SENT` \| `RECEIVED` |
| `originHost` | string |

Access unchanged: `requiredPortlet(publishing-queue, publishing-queue-beta)` (FR-046).

### `GET /api/bundle/getunsendbundles/{params}` — creator and admin search (FR-006, FR-044)

- Each item gains `createdBy` (full name), left out when the owner no longer exists.
- With `name`, a CMS Admin's search matches every user's unsent bundles (today: only their own).

### Push and retry paths — record the pusher (FR-041)

No contract change; each path stores the acting user's id in `publishing_bundle.pushed_by`:
`POST /api/v1/publishing/push/{bundleId}`, the v1 retry, the legacy push dialog, the legacy push of an existing bundle, the legacy retry, and the Push / Push Now workflow actions.

## Reused unchanged (for the dialog)

| Operation | Endpoint |
|---|---|
| Create / edit / delete environment | `POST /api/environment`, `PUT /api/environment/{id}`, `DELETE /api/environment/{id}` |
| Create / delete endpoint | `POST /api/v1/environments/endpoints`, `DELETE /api/v1/environments/endpoints/{id}` |
| Get Token | `PUT /api/v1/apitoken/remote` |
| Integrity | `GET /api/integrity/checkintegrity/endpoint/{id}`, `.../checkIntegrityProcessStatus/endPoint/{id}`, `.../getIntegrityResult/endPoint/{id}`, `.../fixconflicts/endPoint/{id}/type/{type}/whereToFix/{local\|remote}`, `.../discardconflicts/endPoint/{id}/type/{type}` |
| Delete push history | `GET /api/bundle/deleteenvironmentpushhistory/environmentid/{id}` |
| Who-can-send search | `GET /api/v1/roles/_search?searchName=&start=&count=&includeUserRoles=true` |
| License level | `GET /api/v1/appconfiguration` → `config.license.level` |
