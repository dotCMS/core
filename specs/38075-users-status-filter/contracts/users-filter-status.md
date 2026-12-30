# Contract: `GET /api/v1/users/filter` — `status` parameter

**Feature**: [spec.md](../spec.md) · **Date**: 2026-12-01

Additive, backward-compatible change. Every request that does not send `status` behaves exactly as
before (same rows, same total, same `Link` header).

## New query parameter

| Name | In | Required | Type | Allowed values | Default |
|------|----|----------|------|----------------|---------|
| `status` | query | no | string | `active`, `inactive` (case-insensitive) | absent = no status filter |

OpenAPI `@Parameter` description (to add on `UserResource.filter`):

> Restrict results to users with this account status: `active` (can sign in) or `inactive`
> (deactivated). Omit to include both. Requires CMS Administrator or access to the Users
> portlet (403 otherwise); any other value returns 400.

## Responses

| Case | Status | Body |
|------|--------|------|
| No `status` | 200 | Unchanged |
| `status=active`, CMS Admin or Users portlet | 200 | Only users with `active: true`; `pagination.totalEntries` counts only them |
| `status=inactive`, CMS Admin or Users portlet | 200 | Only users with `active: false`; `pagination.totalEntries` counts only them |
| `status=…`, back-end user without the Users portlet and not CMS Admin | 403 | Standard forbidden error, whatever the value |
| `status=foo`, CMS Admin or Users portlet | 400 | Standard bad-request error naming the allowed values |
| Status combined with `query`, `roleKey`/`roleId`, `orderby`, `direction`, `page`, `per_page` | 200 | Intersection of all criteria, in the requested order |

The `@Operation` 403 response description gains "or a status filter requested without CMS
Administrator or Users portlet access". `openapi.yaml` is regenerated and committed with the Java change.

## Example

```http
GET /api/v1/users/filter?status=inactive&roleKey=DOTCMS_BACK_END_USER&orderby=lastLoginDate&direction=DESC&page=0&per_page=20
```

## UI contract (Users portlet)

- Chip `dot-users-filter-status` is rendered for everyone who can open the Users portlet.
- Options, in order, from `Language.properties`: `users.filter.status.all`, `users.filter.status.active`,
  `users.filter.status.inactive`; title `users.filter.status`.
- "All" sends no `status`; "Active"/"Inactive" send `status=active` / `status=inactive`.
