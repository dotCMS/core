# Feature Specification: Opaque Site Auth by Default

- **Feature Branch**: `issue-38973-opaque-site-auth-spec`
- **Created**: 2026-12-10
- **Status**: Draft
- **Issue**: [#38973](https://github.com/dotCMS/core/issues/38973)

## User Scenarios & Testing

### Generate Site Auth without identifying metadata (P1)

As a Content Analytics administrator, I want new Site Auth keys to expose no hostname or site identifier to tracking clients.

1. Given the default configuration, when an administrator generates Site Auth for a regular site or the system site, the response contains only a random key.
2. Given a new key saved for a site, when a tracking client sends it for that site, dotCMS accepts it under the same validation rules as an existing key.

### Keep existing installations working (P1)

1. Given a previously saved key that includes a site ID, when a tracking client sends it after upgrade, dotCMS still accepts it for its configured site.
2. Given an explicit Site Auth format override, newly generated keys continue to use that override.

## Requirements

- **FR-001**: Default generation MUST return an opaque, cryptographically random, URL-safe value. It MUST NOT embed the hostname, host or site ID, tenant ID, or other tracking metadata.
- **FR-002**: dotCMS MUST continue to validate Site Auth against the saved key for the resolved site, without requiring a format or parsing metadata from the key.
- **FR-003**: Upgrades MUST NOT rewrite or rotate existing keys. Explicit `DOT_CONTENT_ANALYTICS_SITE_KEY_FORMAT` overrides remain supported.

## Success Criteria

- **SC-001**: The regular-site, system-site, and read-only-site generation checks verify the opaque default instead of requiring an identifier prefix.
- **SC-002**: An opaque key and a previously issued key each remain usable for the site where they are saved, without any SDK changes.

## Legacy Considerations

Only default generation changes. Custom formats are unchanged; operators who require opaque values must remove any legacy format override. To remove metadata from an existing key, regenerate it and update clients that use it. Event data and CAEM bearer-token provisioning (#38971) are out of scope.
