# Apps Configuration Permission Model

Apps configuration (the per-site values stored for each app, such as provider keys, endpoints and
login settings) is an administrator setting, like Maintenance and other instance-level settings.

## Who can do what

| Operation | `AppsAPI` methods | Allowed for |
|-----------|-------------------|-------------|
| Change configuration | `saveSecrets`, `saveSecret`, `deleteSecrets`, `deleteSecret` | CMS administrators and the system user |
| Read configuration values | `getSecrets` | CMS administrators and the system user |
| Upload an app descriptor or remove an app | `createAppDescriptor`, `removeApp` | CMS administrators and the system user |
| List apps, descriptors and which sites are configured | `listAppKeys`, `getAppDescriptors`, `getAppDescriptor`, `filterSitesForAppKey`, `computeWarningsBySite` | CMS administrators and users with the Apps portlet |

Other callers get a `DotSecurityException`, which REST resources return as 403. Users with the Apps
portlet can still open the portlet and see which apps are configured on which sites; opening a
configuration, saving it, deleting it, uploading a descriptor or removing an app needs an
administrator. The rule lives in
`AppsAPIImpl.userCannotManageAppConfiguration`, so every caller of these methods (the Apps REST
resource, the dotAuth resource, plugins) follows it.

Code that reads an app's configuration at runtime on behalf of the platform (AI, analytics, SAML,
translation, Velocity secrets) passes `APILocator.systemUser()` and is not affected. Pass the
requesting user only from endpoints that are themselves limited to administrators.

## Content Analytics token provisioning

Set `DOT_ANALYTICS_BASE_URL` to the CAEM HTTPS URL, `DOT_ANALYTICS_TENANT` to the tenant ID,
and `DOT_ANALYTICS_TOKEN_REQUEST_KEY` to the matching tenant provisioning key. Inject the key
server-side from your secret store. CAEM must support `/v1/token`.

The provisioning key is a secret shared by dotCMS and CAEM. To create one:

1. Generate a random key of 32–128 URL-safe characters (`A-Z`, `a-z`, `0-9`, `_`, `-`), for
   example `openssl rand -hex 32`.
2. Set it in dotCMS as `DOT_ANALYTICS_TOKEN_REQUEST_KEY`.
3. Register it on CAEM as a `tenant=key` entry in `ANALYTICS_PROVISIONING_KEYS`, for example
   `ANALYTICS_PROVISIONING_KEYS=my-tenant=<key>`. Separate several tenants with commas. Each key
   must be unique.

The token request requires HTTPS. Plain HTTP is accepted on loopback (`localhost`, `127.0.0.1`,
`[::1]`) for local development. A base URL with user info, a query string or a fragment is always
rejected.

For a local Docker stack that reaches CAEM by service name (for example
`http://ca-event-manager:8082/`), set `DOT_ANALYTICS_TOKEN_REQUEST_ALLOW_HTTP=true`. Never enable
it in a deployed environment: the request key then travels in cleartext. Each token request
sent over plain HTTP to a host other than loopback logs a warning naming the host. The setting
is read only from the environment or the properties file: neither the Content Analytics app,
the System table nor `PUT /api/v1/configuration` can change it, and the same holds for
`DOT_ANALYTICS_TOKEN_REQUEST_KEY`. CAEM on a private network also needs
`DOT_ALLOW_ACCESS_TO_PRIVATE_SUBNETS=true`. The example stack in `dotCMS/dot-ca-event-manager`
(`docker/analytics-infra-example/docker-compose.yml`) is being updated to set all of this
(#39010).

This rule protects only the key exchange. With an `http://` base URL, analytics requests that
dotCMS forwards to CAEM also carry the Read Token in cleartext.

In the Content Analytics app, set the **Tag ID**, then click **Generate Read Token**. The button
saves the app and requests a token only if the site has no saved, inherited, or fallback token.
The administrator then sees a message: the token was saved, a token was already configured, or
why the request failed. The token value never appears in it. Ordinary saves do not request a
token and show no message. dotCMS stores the token encrypted; the request key stays
in the server environment. Tag ID is the existing Site Auth value used by the tracking SDK.

CAEM can still mint tokens with Basic auth for older dotCMS versions. Once those callers migrate,
set `ANALYTICS_LEGACY_TOKEN_BASIC_AUTH_ENABLED=false` on CAEM. Existing bearer tokens remain valid.

## Legacy delegation switch

The feature flag `FEATURE_FLAG_APPS_ALLOW_PORTLET_CONFIGURATION` (declared in `FeatureFlagName`,
default `false`, environment variable `DOT_FEATURE_FLAG_APPS_ALLOW_PORTLET_CONFIGURATION`) lets
users with the Apps portlet change and read Apps configuration, upload descriptors and remove apps
as before. It is retained for one release for installations that delegated Apps
configuration and will then be removed.

## Log lines

When a user who is not an administrator is turned away (switch off), one WARN line per request:

```
Apps configuration for app '<appKey>' can only be changed by an administrator (user <userId>)
```

(`read` instead of `changed` for a read of values.) Configuration values are never logged.

When the switch allows a non-administrator, one WARN line per calling class:

```
Apps configuration change by a non-administrator allowed by FEATURE_FLAG_APPS_ALLOW_PORTLET_CONFIGURATION; this setting is deprecated and will be removed (caller <class>)
```
