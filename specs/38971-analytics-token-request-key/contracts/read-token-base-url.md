# Contract: Read Token base URL handling (#39010)

This change has no REST or GraphQL surface. Its observable contract is the configuration key, the
admin-facing message, the server log, and the example compose file in CAEM.

## 1. Configuration key

- `DOT_ANALYTICS_TOKEN_REQUEST_ALLOW_HTTP`, boolean, default `false`. It is set as an environment
  variable or in `dotmarketing-config.properties`. Values follow `Config.getBooleanProperty`:
  `true`, case-insensitive, enables it.
- It is not exposed in the Content Analytics app, and no app secret can override it.

## 2. Rejection message (system message to the admin who clicked)

Old:

    Set DOT_ANALYTICS_TENANT and a valid HTTPS DOT_ANALYTICS_BASE_URL before requesting a Read Token.

New, exactly:

    Set DOT_ANALYTICS_TENANT and a valid DOT_ANALYTICS_BASE_URL before requesting a Read Token.

The message names no scheme and never names `DOT_ANALYTICS_TOKEN_REQUEST_ALLOW_HTTP`. It is sent
for a blank tenant or a rejected base URL, before any request.

## 3. Server log

- Level: `WARN`, logger `ContentAnalyticsAppListener`.
- Emitted once per token request when the scheme is `http` and the host is not loopback, before
  the request is sent.
- The message names the host only, and says plain HTTP is for local development. Suggested text:
  `Requesting a Read Token over plain HTTP from host '<host>'. Use HTTP only for local development.`
- MUST NOT contain the request key, the token, the full URL or a response body.

## 4. CAEM example compose (`dotCMS/dot-ca-event-manager`, `docker/analytics-infra-example/docker-compose.yml`)

- On the `dotcms` service:
  - `DOT_ANALYTICS_TOKEN_REQUEST_ALLOW_HTTP: 'true'`
  - `DOT_ANALYTICS_TOKEN_REQUEST_KEY: ${ANALYTICS_LOCAL_PROVISIONING_KEY:-<64-hex dev key>}`
- On the `ca-event-manager` service:
  - `ANALYTICS_PROVISIONING_KEYS=${ANALYTICS_PROVISIONING_KEYS:-dotcms=${ANALYTICS_LOCAL_PROVISIONING_KEY:-<same key>}}`
- Both are marked "For local testing ONLY". The existing `DOT_ANALYTICS_BASE_URL`,
  `DOT_ANALYTICS_TENANT: 'dotcms'` and `DOT_ALLOW_ACCESS_TO_PRIVATE_SUBNETS: 'true'` stay as they are.
