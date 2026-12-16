# Data Model: Opt-in HTTP for the Read Token request (#39010)

This change adds no persisted data: no DB schema, index mapping or app secret. What it does have is
one new configuration input and a validation rule over an existing one.

## Configuration inputs (server-side, `Config`)

| Key | Type | Default | Source | New? |
|-----|------|---------|--------|------|
| `DOT_ANALYTICS_BASE_URL` | URL string | `""` | properties / env | existing |
| `DOT_ANALYTICS_TENANT` | string | `""` | properties / env | existing |
| `DOT_ANALYTICS_TOKEN_REQUEST_KEY` | secret string | `""` | properties / env | existing |
| `DOT_ANALYTICS_TOKEN_REQUEST_ALLOW_HTTP` | boolean | `false` | properties / env only, never app secrets | **new** |

## Base URL validation rule (FR-005 + FR-007)

The input is `baseUrl` (`DOT_ANALYTICS_BASE_URL`) and `allowHttp`
(`DOT_ANALYTICS_TOKEN_REQUEST_ALLOW_HTTP`). The result is accepted or rejected, plus, when
accepted, whether the warning is logged.

Rejected regardless of `allowHttp`:
- the URL doesn't parse, or has no host;
- it has user info (`http://u:p@host`), a query string (`?x=1`) or a fragment (`#f`);
- the scheme is anything other than `http` or `https`.

The remaining cases:

| Scheme | Host | `allowHttp=false` | `allowHttp=true` |
|--------|------|-------------------|------------------|
| `https` | any | accept | accept |
| `http` | loopback (`localhost`, `127.0.0.1`, `[::1]`) | accept | accept |
| `http` | anything else (for example `ca-event-manager`) | **reject** | accept + **WARN** |

The warning applies only to the last row. Loopback HTTP stays silent, as it does today.

## State transitions

None new. On rejection, the flow notifies the user and returns before any request is sent, as it
does today. Only the message text changes (see `contracts/`).
