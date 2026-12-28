# dotCMS Configuration Patterns

## Property File Hierarchy

### Main Configuration File
- **Primary file**: `dotCMS/src/main/resources/dotmarketing-config.properties`
- **Use for**: General application configuration, new features, most properties

### Specialized Configuration Files  
For properties related to specific domains that already have dedicated files:

- **Cluster config**: `dotCMS/src/main/resources/dotcms-config-cluster.properties`
  - Use for: Clustering, ES endpoints, reindexing, heartbeat settings
  - Example properties: `ES_ENDPOINTS`, `HEARTBEAT_TIMEOUT`, `REINDEX_THREAD_*`

- **SAML config**: `dotCMS/src/main/resources/dotcms-saml-default.properties`  
  - Use for: SAML authentication configuration

- **Database config**: `dotCMS/src/main/resources/db.properties`
  - Use for: Database connection settings

- **Portal config**: `dotCMS/src/main/resources/portal.properties`
  - Use for: Portal/legacy configuration

### Decision Rules
1. **Check existing files first**: If your property relates to functionality already configured in a specialized file, add it there
2. **Use main config for new domains**: For new features or general configuration, use `dotmarketing-config.properties`
3. **Don't create new specialized files**: Avoid creating new `.properties` files unless absolutely necessary

## Property Naming Convention

### In Properties File
Use **lowercase dot-separated** format:
```properties
# Correct format
shutdown.timeout.seconds=30
shutdown.component.timeout.seconds=10
experiments.enabled=true
health.detailed.authentication.required=true
```

### In Java Code
Use the **same lowercase dot-separated** format with `Config` class:
```java
// Correct usage
Config.getIntProperty("shutdown.timeout.seconds", 30)
Config.getBooleanProperty("experiments.enabled", false)
Config.getStringProperty("health.detailed.authentication.required", "true")
```

### Environment Variables (Automatic)
The `Config` class automatically transforms properties:
- `shutdown.timeout.seconds` → `DOT_SHUTDOWN_TIMEOUT_SECONDS`
- `experiments.enabled` → `DOT_EXPERIMENTS_ENABLED`
- `health.detailed.authentication.required` → `DOT_HEALTH_DETAILED_AUTHENTICATION_REQUIRED`

## Feature Flags

A feature flag is a boolean property that switches a whole behavior on or off. It follows the
same `Config` rules as any other property, plus three of its own:

- **The name is a constant in `FeatureFlagName`** (`com.dotcms.featureflag.FeatureFlagName`), never a
  string literal at the call site. The constant and its value are the same upper-case,
  underscore-separated name with the `FEATURE_FLAG_` prefix, e.g.
  `FEATURE_FLAG_DB_UNIQUE_FIELD_VALIDATION`. The `DOT_` environment variable form is automatic:
  `DOT_FEATURE_FLAG_DB_UNIQUE_FIELD_VALIDATION`.
- **The default is stated in the constant's Javadoc**, together with what the flag turns on or off
  and what is left untouched. The default lives at the read site
  (`Config.getBooleanProperty(FeatureFlagName.X, true)`), so the Javadoc is the only place a reader
  can learn it without finding every caller. Say whether it is an opt-in (off by default) or a
  kill switch (on by default).
- **Read it once per request, not per loop iteration.** Cache it in a `Lazy` or a field when the
  same code path reads it repeatedly.

```java
// FeatureFlagName.java
/**
 * Kill switch for X. On by default: ... Off: ... Pages are not affected either way.
 */
String FEATURE_FLAG_X = "FEATURE_FLAG_X";

// Call site
if (Config.getBooleanProperty(FeatureFlagName.FEATURE_FLAG_X, true)) { ... }
```

Only add the property to `dotmarketing-config.properties` when the default must be visible there
(for example when a frontend reader treats an absent property as enabled); otherwise the Javadoc
and the read site are enough.

## Interactive User Resolution — Upgrade Note

A client request or session that resolves to the built-in `system` account is treated as having no
authenticated user. Server-side flows (page rendering, jobs, workflow scripts, static publishing) are
unchanged: they act as that account through `SystemUserScope`. API tokens already issued for the
account stop authenticating. Other users are unaffected.

`USER_RESOLUTION_EXCLUDE_SYSTEM_USER` (default `true`) is a rollback aid only. Set it to `false`
(or `DOT_USER_RESOLUTION_EXCLUDE_SYSTEM_USER=false` in the environment) to restore the previous
behavior; it is read on every call, so no restart is needed, and one warning is logged per JVM
while it is off. Turning it off disables the refusal in every place that applies it: the shared
resolver, the request/session wrapper, `WebResource.authenticate` and the credential processors.

## Config Class Resolution Order
1. **Environment variables** (with `DOT_` prefix)
2. **System table** (database)
3. **Properties files** (all files are loaded)

**Provisioning keys skip the System table.** The keys in `SystemTableConfigSource.PROVISIONING_KEYS`
(the remote-call address policy: `REMOTE_CALL_SUBNET_BLACKLIST`, `REMOTE_CALL_SUBNET_ALLOWLIST`,
`REMOTE_CALL_ALLOW_IPV6`, `REMOTE_CALL_ALLOW_REDIRECTS`, `ALLOW_ACCESS_TO_PRIVATE_SUBNETS`, and the
download-by-URL settings `TEMP_RESOURCE_BY_URL_ADMIN_ONLY` and `TEMP_RESOURCE_BY_URL_ALLOWED_EXTENSIONS`, and the
Content Analytics Read Token settings `ANALYTICS_TOKEN_REQUEST_KEY` and `ANALYTICS_TOKEN_REQUEST_ALLOW_HTTP`)
are read from the environment and the properties files only. A System table row for one of them has
no effect, `/api/v1/system-table` refuses to store the key (it can still be read and deleted, so a
stale row can be cleaned up), and `PUT /api/v1/configuration` refuses to set it at runtime. Add a key
to that set when a setting must not be changeable from inside the running application;
`SystemTableConfigSource.isProvisioningKey(key)` is the single check every path uses.

## Anonymous Content API Access — Upgrade Note

`CONTENT_APIS_ALLOW_ANONYMOUS` defaults to `NONE` in both the bundled configuration and
when the property is absent. Anonymous requests to APIs governed by this setting require
authentication; authenticated requests remain subject to their existing permissions.
This includes content REST APIs, GraphQL, and custom `/api/vtl/*` endpoints that use the
same access checks. Unrelated public/bootstrap endpoints are unchanged.

**Breaking default change:** installations relying on the previous implicit `READ` default
must authenticate their API clients or explicitly opt in before upgrading. To retain public
API reads, set `CONTENT_APIS_ALLOW_ANONYMOUS=READ` in your configuration override, or
`DOT_CONTENT_APIS_ALLOW_ANONYMOUS=READ` in the deployment environment. Anonymous content
submission requires an explicit `WRITE` opt-in. Existing explicit `NONE`, `READ`, and `WRITE`
overrides are preserved, and enabling anonymous access does not bypass content permissions.
Values are case-insensitive (`none`, `read`, and `write` are accepted); use the documented
uppercase property/environment variable names. Review headless clients and custom VTL
endpoints when preparing an upgrade. Servers providing public content feeds, including an
announcements feed, must explicitly opt into `READ`; instances merely consuming a remote
public feed do not need to enable anonymous access themselves.

**Rollback note:** these are compiled-in defaults, not stored settings, so rolling the binary
back to a previous release silently restores the older, more permissive behavior (implicit
anonymous `READ` on content APIs, and re-enabled Basic/DOTAUTH **password** credentials) without
any operator action. An installation that must keep the hardened posture across a rollback
should pin `DOT_CONTENT_APIS_ALLOW_ANONYMOUS=NONE` in the deployment environment instead of
relying on the in-binary default. A previous binary without the `ALLOW_BASIC_AUTH` policy
ignores `DOT_ALLOW_BASIC_AUTH`, so that override cannot preserve either `NONE` or `JWT_TOKEN`
across rollback. Block password-based Basic/DOTAUTH and legacy credential access at an upstream
gateway, or use a binary that supports the policy. Call the default-change and this rollback
limitation out in the release notes.

## URL Credential Login — Upgrade Note

`ALLOW_USERNAME_PASSWORD_AS_URL_PARAMS` defaults to `false`, including when the setting is
absent. Username/password authentication through legacy URL path or query parameters is ignored;
this also applies to API JWTs passed as the password. The opt-in uses
`Config.getStrictBooleanProperty`: only an unambiguous `true` enables it. An invalid, empty or
multi-valued setting at the winning environment, system-table or property-file source stays
disabled rather than falling back to a lower-priority `true`. Other configuration getters retain
their existing behavior. Without another valid authentication source,
protected endpoints return their existing unauthorized response. Public endpoints retain their
existing anonymous-access rules. Authorization headers, DOTAUTH headers, existing sessions and
designated JSON/body login endpoints are unchanged. Legacy configuration forms and the example
POST form authenticate their explicitly body-bound credentials separately from URL parameters,
while retaining the existing Basic policy, SSL, lockout and portlet permission checks.

The bundled property is commented out intentionally: the Java getter supplies the false default.
This lets a single `true` in `dotcms-config-cluster.properties` opt in without merging with a shipped
false into the ambiguous value `false,true`. Multiple explicit values still fail closed.

Migrate clients to an `Authorization: Bearer` header or the designated login endpoint. For temporary
legacy compatibility, set `ALLOW_USERNAME_PASSWORD_AS_URL_PARAMS=true` (environment variable:
`DOT_ALLOW_USERNAME_PASSWORD_AS_URL_PARAMS=true`). This opt-in remains subordinate to
`ALLOW_BASIC_AUTH`: `NONE` still rejects credentials, `JWT_TOKEN` permits API JWTs only, and `ALL`
also permits passwords. The opt-in applies to REST, not Ajax. Ajax actions accept only an existing
session or an authentication header, even when both settings permit REST URL credentials.

**Secrets in URLs remain unsafe:** accepting or rejecting a request does not redact the incoming
URL from Tomcat, reverse-proxy or other access logs. Stop sending secrets in URLs; rotate exposed
credentials and handle affected logs according to your security procedures. This setting does not
add URL logging or change access-log configuration.

**Rollback:** an older binary without this setting ignores even an explicit `false` override and
restores its previous URL-login behavior. Keep clients migrated and block legacy URL credentials
at an upstream gateway if the hardened posture must survive a binary rollback.

## Admin-Site Login and Role Checks

Production deployments should set `DOT_ADMIN_SITE_URL` in the environment. It is authoritative:
resolving it does not load the company, and branding edits never write it. The editable branding
`portalURL` and company JSON exports retain the stored legacy value. Without an explicit admin
URL, local/upgrade installs use that stored value, or the built-in default for an unset or
`localhost` placeholder. A failed company lookup is not cached as a default.

`ADMIN_SITE_ALLOW_BACKEND_LOGINS_ANY_SITE` defaults to `true`: backend logins and role checks
remain independent of the request's host, including synthetic requests created by background
jobs without the originating site's host. Normal authentication and role checks still apply.

With `ADMIN_SITE_ENABLED=true`, set `DOT_ADMIN_SITE_ALLOW_BACKEND_LOGINS_ANY_SITE=false` to
explicitly require an admin host for backend logins and request-scoped backend role checks.
Ensure synthetic requests carry the correct host before enabling this stricter policy.
Admin-console URI filtering remains active on non-admin hosts regardless of this setting.
With `ADMIN_SITE_ENABLED=false`, neither setting imposes admin-site host restrictions.
The strict policy also covers users holding both frontend and backend roles and REST backend
role checks. The same login policy covers password, cookie/remember-me and browser SSO flows,
including administrator-only accounts and an SSO identity different from the existing session.
Email logins resolve the user ID within the authenticating company.

`ADMIN_SITE_REQUESTS_FORCE_SECURE=true` rejects insecure backend logins before establishing
an authenticated session. It also rejects insecure authenticated backend/admin REST requests,
including cached sessions and API JWTs, outside the admin URI list. Skipping the global REST SSL
check does not bypass this admin-site transport policy. Frontend-only users are unaffected.

Company updates publish cluster-wide invalidation with their transaction. Calculated admin-site
values also expire after five minutes to bound staleness if a notification is missed. Management
probes run before admin-site filtering, so the filter does not introduce a company lookup on
that path. The ingress must validate Host headers and prevent untrusted direct-origin access.

## Configuration Documentation Pattern
When adding new properties, include:
```properties
# Purpose description (default: value)
# Environment variable: DOT_PROPERTY_NAME
property.name=default_value
```

## Examples from Codebase

### Health Check Configuration (Main Config)
```properties
# In dotmarketing-config.properties
health.detailed.authentication.required=true

# In Java code
Config.getBooleanProperty("health.detailed.authentication.required", true)

# Environment variable override
DOT_HEALTH_DETAILED_AUTHENTICATION_REQUIRED=false
```

### Cluster Configuration (Specialized File)
```properties
# In dotcms-config-cluster.properties
ES_ENDPOINTS=http://localhost:9200
HEARTBEAT_TIMEOUT=600

# In Java code
Config.getStringProperty("ES_ENDPOINTS", "http://localhost:9200")
Config.getIntProperty("HEARTBEAT_TIMEOUT", 600)
```

### Shutdown Configuration (Main Config)
```properties
# In dotmarketing-config.properties  
shutdown.timeout.seconds=30
shutdown.graceful.logging=true

# In Java code - ShutdownCoordinator
Config.getIntProperty("shutdown.timeout.seconds", 30)
Config.getBooleanProperty("shutdown.graceful.logging", true)

# Environment variable override
DOT_SHUTDOWN_TIMEOUT_SECONDS=45
DOT_SHUTDOWN_GRACEFUL_LOGGING=false
```

## Anti-Patterns to Avoid

### ❌ Wrong Property Naming
```properties
# In dotmarketing-config.properties: don't use uppercase — this file follows
# the hierarchical dot-notation convention shown above
SHUTDOWN_TIMEOUT_SECONDS=30

# Don't use dotcms prefix in properties file
dotcms.shutdown.timeout=30
```

> **Exception:** specialized config files that predate this convention — `dotcms-config-cluster.properties`
> (see above), and the OpenSearch-related config in `docs/backend/OPENSEARCH_CLIENT_CONFIGURATION.md` /
> `OPENSEARCH_MIGRATION.md` — correctly use uppercase property names. The anti-pattern above applies to
> `dotmarketing-config.properties`, not to those files.

### ❌ Wrong Config Usage
```java
// Don't use uppercase in code
Config.getIntProperty("SHUTDOWN_TIMEOUT_SECONDS", 30)

// Don't use System.getProperty directly
System.getProperty("shutdown.timeout.seconds")
```

### ❌ Wrong File Usage
```properties
# Don't put cluster config in main file if it belongs in cluster file
# In dotmarketing-config.properties (WRONG)
es.endpoints=http://localhost:9200

# Should be in dotcms-config-cluster.properties (CORRECT)
ES_ENDPOINTS=http://localhost:9200
```

### ❌ Creating Unnecessary Files
```
# Don't create new specialized files unnecessarily
dotCMS/src/main/resources/shutdown.properties  # Bad
dotCMS/src/main/resources/my-feature.properties  # Bad
```

## Key Points
- Check specialized files first for domain-specific properties
- Use `Config.getProperty()` for all configuration access
- Properties use lowercase dot-separated naming in code
- Environment variables automatically get `DOT_` prefix and uppercase conversion
- Add general properties to `dotmarketing-config.properties`
- Add domain-specific properties to existing specialized files
- Document environment variable names in comments