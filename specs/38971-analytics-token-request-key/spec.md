# Feature Specification: Analytics Token Request Key

- **Feature Branch**: `issue-38971-analytics-token-request-key-spec`
- **Created**: 2026-12-10
- **Status**: Draft
- **Issue**: [#38971](https://github.com/dotCMS/core/issues/38971)

## User Scenarios & Testing

### Provision Content Analytics without database credentials (P1)

An operator configures the tenant's `DOT_ANALYTICS_TOKEN_REQUEST_KEY` in dotCMS and the matching key in CAEM. On a user-initiated Content Analytics app save, dotCMS requests and stores a bearer token without an admin username or password. The token works for existing analytics requests.

### Fail safely when the exchange fails (P1)

If CAEM rejects the key, returns an invalid response, or is unavailable, dotCMS reports a redacted error and keeps any previously saved bearer token. It does not retry with Basic auth.

### Keep existing installations working (P1)

If the request key is unset, existing installations can still mint tokens through the legacy Basic exchange where CAEM permits it. Existing bearer tokens need no migration.

## Requirements

- **FR-001**: With a configured request key, a user-initiated app save MUST send a server-side `POST {DOT_ANALYTICS_BASE_URL}/v1/token?clientId=<URL-encoded DOT_ANALYTICS_TENANT>` with `X-API-Key: <request key>` and no body. Use HTTPS in deployed environments. Missing tenant or CAEM URL MUST fail without sending credentials.
- **FR-002**: On HTTP 200, dotCMS MUST verify that `tenant` matches the configured tenant and that `token` is nonblank before saving it as the existing hidden, encrypted bearer token. The save that persists the bearer token MUST NOT trigger another exchange.
- **FR-003**: If a configured key cannot be exchanged, dotCMS MUST preserve any existing bearer token, report an actionable error without credentials, and MUST NOT fall back to Basic auth. Legacy Basic auth is available only when the request key is unset.
- **FR-004**: The request key MUST NOT appear in browser responses, app secrets, URLs, logs, or error messages. It MUST NOT be forwarded on redirects. ClickHouse credentials are not required for the API-key path.
- **FR-005**: Operator docs MUST explain the environment settings, key provisioning, and when CAEM legacy Basic token minting can be disabled.

## Success Criteria

- **SC-001**: Saving the app with a valid tenant key and no admin credentials returns a token that authenticates an analytics request. A single save does not loop.
- **SC-002**: Rejected keys, mismatched tenant responses, and unavailable CAEM leave the saved bearer token unchanged and send no Basic request.
- **SC-003**: With no request key and legacy minting enabled on CAEM, the existing exchange still works. Disabling legacy minting after migration does not invalidate existing bearer tokens.

## Legacy Considerations

Deploy CAEM support for `/v1/token` and configure the tenant's matching key before enabling `DOT_ANALYTICS_TOKEN_REQUEST_KEY` in Core. Keep the legacy path during migration. Removing legacy app fields, changing Site Auth, and changing the issued bearer token format are out of scope.
