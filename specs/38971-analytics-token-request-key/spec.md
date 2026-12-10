# Feature Specification: Analytics Token Request Key

- **Feature Branch**: `issue-38971-analytics-token-request-key-spec`
- **Created**: 2026-12-10
- **Status**: Draft
- **Issue**: [#38971](https://github.com/dotCMS/core/issues/38971)

## User Scenarios & Testing

### Provision Content Analytics without database credentials (P1)

An operator configures the tenant's `DOT_ANALYTICS_TOKEN_REQUEST_KEY` in dotCMS and the matching key in CAEM. Saving a Content Analytics app with no bearer token provisions one without admin credentials. If a token is already saved, only an explicit refresh request replaces it; ordinary edits leave it in place.

### Fail safely when the exchange fails (P1)

If CAEM rejects the key, returns an invalid response, or is unavailable, dotCMS reports a redacted error and keeps any previously saved bearer token. It does not retry with Basic auth.

### Keep existing installations working (P1)

If the request key is unset, existing installations can still mint tokens through the legacy Basic exchange where CAEM permits it. Existing bearer tokens need no migration.

## Requirements

- **FR-001**: With a configured request key, dotCMS MUST exchange it on a user-initiated app save with no existing bearer token, or on an administrator save with **Refresh analytics token** (`refreshBearerToken=true`). The control defaults to off. Consume and reset it before attempting the exchange, so even a failed refresh requires a new explicit request. If the reset fails, leave the token intact and report the failure without sending the key. Neither trigger requires an admin username or password. Ordinary saves with an existing token and system-originated saves, including the reset and token write-back, MUST NOT exchange the key.
- **FR-002**: The exchange MUST send a server-side `POST {DOT_ANALYTICS_BASE_URL}/v1/token?clientId=<URL-encoded DOT_ANALYTICS_TENANT>` with `X-API-Key: <request key>` and no body. Use HTTPS in deployed environments. Missing tenant or CAEM URL MUST fail without sending credentials. On HTTP 200, verify the expected `tenant` and a nonblank `token` before saving it as the existing hidden, encrypted bearer token.
- **FR-003**: If a configured key cannot be exchanged, dotCMS MUST preserve any existing bearer token, report an actionable error without credentials, and MUST NOT fall back to Basic auth. Legacy Basic auth is available only when the request key is unset.
- **FR-004**: The request key MUST NOT appear in browser responses, app secrets, URLs, logs, or error messages. The exchange MUST disable redirects regardless of the global HTTP redirect setting and treat any redirect as a failed exchange.
- **FR-005**: Operator docs MUST explain the environment settings, key provisioning, and when CAEM legacy Basic token minting can be disabled.

## Success Criteria

- **SC-001**: Initial setup and a save with **Refresh analytics token** checked each make one exchange without admin credentials. The issued token authenticates analytics requests. The control returns to off even when the exchange fails, and its reset, token write-back, and unrelated saves with an existing token make no exchange.
- **SC-002**: Rejected keys, redirects, mismatched tenant responses, and unavailable CAEM leave the saved bearer token unchanged and send no Basic request. Redirect destinations receive no request.
- **SC-003**: With no request key and legacy minting enabled on CAEM, the existing exchange still works. Disabling legacy minting after migration does not invalidate existing bearer tokens.

## Legacy Considerations

Deploy CAEM support for `/v1/token` and configure the tenant's matching key before enabling `DOT_ANALYTICS_TOKEN_REQUEST_KEY` in Core. Keep the legacy path during migration. Removing legacy app fields, changing Site Auth, and changing the issued bearer token format are out of scope.
