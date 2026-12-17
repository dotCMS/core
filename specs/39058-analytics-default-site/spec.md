# Feature Specification: Default site fallback for Content Analytics

- **Issue**: [#39058](https://github.com/dotCMS/core/issues/39058)
- **Feature Branch**: `issue-39058-analytics-default-site-spec`
- **Created**: 2026-12-17
- **Status**: Draft

A generated hostname can serve the default site without being a registered alias.
The page loads the System Host Tag ID, but the event endpoint rejects the page view
before it checks that ID. Administrators need a way to collect those events without
registering each generated hostname.

## User Scenarios & Testing

### Collect page views on a generated hostname (P1)

Configure Content Analytics on System Host only. Serve the default site at an
unregistered hostname and send a page view with the injected Tag ID.

- With fallback off, the endpoint returns HTTP 400 (`INVALID_SITE_AUTH`).
- With fallback on, the page view appears under the default site's ID, not System Host.
- If the default site later sets its own Tag ID, only that ID works.

### Preserve attribution on a multisite instance (P1)

With fallback on, send a page view from a registered alias of a non-default site
that has its own Tag ID. Its ID works and the event stays with that site. A Tag ID
valid only for the default site must not trigger a second attempt.

### Edge Cases

A missing or malformed source, a lookup failure, or the absence of a default site
must never turn an unresolved request into an accepted event.

## Requirements

- **FR-001**: Keep `CONTENT_ANALYTICS_FALLBACK_TO_DEFAULT_SITE` off by default.
  Document how to opt in with `DOT_CONTENT_ANALYTICS_FALLBACK_TO_DEFAULT_SITE=true`.
  Tag IDs are public. With fallback enabled, unregistered origins can affect
  default-site metrics.
- **FR-002**: For event ingestion, use Origin first and Referer only when Origin is
  absent. Require a valid hostname. Look up the site by name, then alias. Only
  when both lookups succeed without a match and fallback is enabled may the
  instance's default site be used.
- **FR-003**: Validate the Tag ID against the resolved site's effective configuration.
  Honor site overrides and the existing System Host inheritance setting. Never
  retry a missing or invalid Tag ID against another site.
- **FR-004**: Use the same site for validation, analytics settings and recorded
  site ID. Do not change page routing, site aliases or other endpoints.

## Success Criteria

- **SC-001**: In a writable environment, a unique page view from an unmatched host
  is recorded under the default site only when opted in and its Tag ID is valid.
- **SC-002**: Registered sites retain their attribution with either setting. No
  rejected request in the scenarios above produces a stored event.

## Assumptions

The instance's default site owns the events. System Host can supply shared settings
but is not a substitute for a missing default site. No existing data is reassigned.
