# Feature Specification: Generate a Read Token

- **Feature Branch**: `issue-38971-analytics-token-request-key-spec`
- **Created**: 2026-12-10
- **Status**: Draft
- **Issue**: [#38971](https://github.com/dotCMS/core/issues/38971)
- **Amended**: 2026-12-16 for [#39010](https://github.com/dotCMS/core/issues/39010): opt-in HTTP for local Docker (FR-005, FR-007, SC-004, Rollout)

## User Scenarios & Testing

1. An administrator opens the Content Analytics app. The browser tracking value is labeled **Tag ID** and uses its existing generator. The app offers **Generate Read Token** without prompting for CAEM admin credentials.
2. When no Read Token is saved and the request key is configured, clicking the button obtains and stores the initial token. Ordinary saves do not request a token.
3. When analytics already has a token for the site, clicking the button preserves it and makes no request to CAEM. When no token is available and the request key is missing, the button reports the missing setting without contacting CAEM.

## Requirements

- **FR-001**: Rename the Site Auth and analytics bearer token UI labels to **Tag ID** and **Read Token**. Do not change their stored property names, existing values, or permissions. Do not expose legacy admin credential fields in the app UI.
- **FR-002**: Only **Generate Read Token** submits `generateReadToken=true` through the existing administrator-only app save. Consume the signal from that save event and clear it after use. Later ordinary saves do not cancel the requested action or trigger another exchange. Ignore system-originated saves. Do not use a `GENERATED_STRING` endpoint for the Read Token.
- **FR-003**: Before requesting or storing a token, check the same sources as analytics: the site's token, the inherited System Host token, and `DOT_ANALYTICS_BEARER_TOKEN`. If any source already supplies the effective token, keep it. Do not copy inherited settings into site storage.
- **FR-004**: When no token is available and `DOT_ANALYTICS_TOKEN_REQUEST_KEY` is unset, report that setting by name. Missing tenant or CAEM URL also fails before sending credentials. The action MUST NOT fall back to Basic auth.
- **FR-005**: To mint a token, send a server-side `POST {DOT_ANALYTICS_BASE_URL}/v1/token?clientId=<URL-encoded DOT_ANALYTICS_TENANT>` with `X-API-Key` and no body. Disable redirects for this request regardless of global settings. By default the base URL MUST use HTTPS; plain HTTP is accepted only for the loopback hosts `localhost`, `127.0.0.1` and `[::1]`, unless FR-007 applies. A base URL with user info, a query string or a fragment is always rejected. When the base URL is rejected, fail before sending the key with the message "Set `DOT_ANALYTICS_TENANT` and a valid `DOT_ANALYTICS_BASE_URL` before requesting a Read Token." The message does not name a scheme or mention FR-007's property.
- **FR-006**: On HTTP 200, verify the expected `tenant` and a nonblank `token`. Store the token as the existing hidden, encrypted app secret. Do not send it unmasked to the browser. Failure MUST NOT replace an existing token. The request key MUST NOT appear in app secrets, browser responses, URLs, logs, or errors. Do not log CAEM response bodies, even on failure.
- **FR-007**: `DOT_ANALYTICS_TOKEN_REQUEST_ALLOW_HTTP` (boolean, default `false`) lets the token request also accept an `http://` base URL with any host, such as a Docker service name, so the flow works in local Docker setups. It is read only from server configuration (`Config`: properties or environment), never from app secrets, so an Apps administrator cannot weaken the rule for a site. It is a local-testing setting, not a feature flag. Every token request sent over plain HTTP to a non-loopback host logs a warning that names the host; the warning never includes the request key or the token.

## Success Criteria

- **SC-001**: Clicking **Generate Read Token** with no stored token and a valid configured key stores a token that authenticates analytics requests without exposing the token or request key to the browser.
- **SC-002**: A site with a saved, inherited, or fallback token is left unchanged. Neither an existing token nor a missing request key results in a CAEM call. With a missing key and no token, the error identifies `DOT_ANALYTICS_TOKEN_REQUEST_KEY`.
- **SC-003**: Rejected keys, redirects, invalid CAEM responses, and unavailable CAEM do not create or replace a stored token and do not trigger Basic auth.
- **SC-004**: With the default configuration, an `http://` base URL with a non-loopback host is rejected before any CAEM call. With `DOT_ANALYTICS_TOKEN_REQUEST_ALLOW_HTTP=true`, **Generate Read Token** succeeds against such a URL and logs the warning from FR-007. Base URLs with user info, a query string or a fragment are rejected in both cases.

## Rollout and Legacy

Deploy CAEM support for `/v1/token` and configure a matching tenant key before using the button. CAEM continues to support Basic token minting for older Core versions during migration. Existing tokens and Tag IDs need no migration. Refreshing or rotating an existing token is out of scope.

The provisioning key is a shared secret between Core and CAEM. Generate it with, for example, `openssl rand -hex 32`, set it in Core as `DOT_ANALYTICS_TOKEN_REQUEST_KEY`, and register it on CAEM as a `tenant=key` entry in `ANALYTICS_PROVISIONING_KEYS`. The Apps configuration docs describe these steps.

For local development, the CAEM example compose file (`docker/analytics-infra-example/docker-compose.yml` in `dotCMS/dot-ca-event-manager`) enables `DOT_ANALYTICS_TOKEN_REQUEST_ALLOW_HTTP` and sets `DOT_ANALYTICS_TOKEN_REQUEST_KEY` on the `dotcms` service, and registers the matching `ANALYTICS_PROVISIONING_KEYS` entry for the `dotcms` tenant on the `ca-event-manager` service. **Generate Read Token** then works locally with no manual steps. That change ships as a separate PR in `dotCMS/dot-ca-event-manager`, tracked under #39010.

Known limitation, out of scope: the HTTPS rule protects only the key exchange. The analytics event proxy does not check the base URL scheme, so with an `http://` base URL the Read Token already travels in cleartext on every proxied request, with or without FR-007.
