package com.dotcms.analytics.listener;

import com.dotcms.http.CircuitBreakerUrl;
import com.dotcms.rest.api.v1.analytics.content.util.ContentAnalyticsUtil;
import static com.dotcms.rest.api.v1.analytics.event.EventAnalyticsProxyHelper.DOT_ANALYTICS_BASE_URL;
import static com.dotcms.rest.api.v1.analytics.event.EventAnalyticsProxyHelper.DOT_ANALYTICS_TENANT;
import com.dotcms.security.apps.AppSecretSavedEvent;
import com.dotcms.security.apps.AppSecrets;
import com.dotcms.security.apps.AppsAPI;
import com.dotcms.security.apps.Secret;
import com.dotcms.security.apps.Type;
import com.dotcms.system.event.local.model.EventSubscriber;
import com.dotcms.system.event.local.model.KeyFilterable;
import com.dotmarketing.beans.Host;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.portlets.contentlet.business.HostAPI;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.UtilMethods;
import com.dotmarketing.util.json.JSONObject;
import com.dotcms.api.system.event.message.MessageSeverity;
import com.dotcms.api.system.event.message.SystemMessageEventUtil;
import com.dotcms.api.system.event.message.builder.SystemMessage;
import com.dotcms.api.system.event.message.builder.SystemMessageBuilder;
import com.dotmarketing.util.DateUtil;
import com.liferay.portal.model.User;
import io.vavr.control.Try;
import org.apache.commons.lang3.StringUtils;

import javax.ws.rs.core.HttpHeaders;
import javax.ws.rs.core.MediaType;
import javax.ws.rs.core.Response;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Collections;
import java.util.Map;
import java.util.Objects;

/** Exchanges an operator-supplied credential for the site's hidden analytics bearer token. */
public final class ContentAnalyticsAppListener
        implements EventSubscriber<AppSecretSavedEvent>, KeyFilterable {

    private static final String ADMIN_USER_KEY = "adminUser";
    private static final String ADMIN_PASSWORD_KEY = "adminPassword";
    private static final String BEARER_TOKEN_KEY = ContentAnalyticsUtil.BEARER_TOKEN_KEY;
    private static final String TOKEN_REQUEST_KEY = "DOT_ANALYTICS_TOKEN_REQUEST_KEY";
    private static final String REFRESH_TOKEN = "refreshBearerToken";
    private static final int EXCHANGE_TIMEOUT_MS = 10_000;

    private enum Exchange {
        KEY("/v1/token", "X-API-Key"),
        BASIC("/v1/admin/token", HttpHeaders.AUTHORIZATION);

        private final String path;
        private final String header;

        Exchange(final String path, final String header) {
            this.path = path;
            this.header = header;
        }
    }

    private final HostAPI hostAPI;

    // Package-private for unit testing — production callers go through Instance.get().
    ContentAnalyticsAppListener(final HostAPI hostAPI) {
        this.hostAPI = hostAPI;
    }

    private ContentAnalyticsAppListener() {
        this(APILocator.getHostAPI());
    }

    @Override
    public Comparable<String> getKey() {
        return ContentAnalyticsUtil.CONTENT_ANALYTICS_APP_KEY;
    }

    /** Selects the configured exchange method without falling back on key failure. */
    @Override
    public void notify(final AppSecretSavedEvent event) {
        if (Objects.isNull(event)) {
            Logger.debug(this, "Missing event, aborting");
            return;
        }
        if (StringUtils.isBlank(event.getHostIdentifier())) {
            Logger.debug(this, "Missing event host id, aborting");
            return;
        }

        final String requestKey = Config.getStringProperty(TOKEN_REQUEST_KEY, "");
        if (StringUtils.isNotBlank(requestKey)) {
            mintWithKey(event, requestKey);
            return;
        }

        final Map<String, Secret> secrets = event.getAppSecrets().getSecrets();
        final String password = secretString(secrets, ADMIN_PASSWORD_KEY);

        if (!UtilMethods.isSet(password)) {
            Logger.debug(this, "Admin password not set, skipping token exchange");
            return;
        }

        final String adminUser = secretString(secrets, ADMIN_USER_KEY);
        if (!UtilMethods.isSet(adminUser)) {
            Logger.warn(this, "Admin username not set, cannot exchange credentials for bearer token");
            clearAdminCredentials(event.getHostIdentifier(), event.getUserId(), secrets);
            notifyError(event.getUserId(),
                    "Cannot exchange credentials: enter both the admin username and password,"
                            + " then save again.");
            return;
        }

        final String tenant = Config.getStringProperty(DOT_ANALYTICS_TENANT, "");
        if (!UtilMethods.isSet(tenant)) {
            Logger.warn(this, DOT_ANALYTICS_TENANT + " is not configured, cannot exchange credentials for bearer token");
            clearAdminCredentials(event.getHostIdentifier(), event.getUserId(), secrets);
            notifyError(event.getUserId(),
                    "Cannot exchange credentials: " + DOT_ANALYTICS_TENANT + " is not configured on this server.");
            return;
        }

        final String baseUrl = Config.getStringProperty(DOT_ANALYTICS_BASE_URL, "");
        if (!UtilMethods.isSet(baseUrl)) {
            Logger.warn(this, DOT_ANALYTICS_BASE_URL + " is not configured, cannot exchange credentials for bearer token");
            clearAdminCredentials(event.getHostIdentifier(), event.getUserId(), secrets);
            notifyError(event.getUserId(),
                    "Cannot exchange credentials: " + DOT_ANALYTICS_BASE_URL + " is not configured on this server.");
            return;
        }

        final String basicAuth = "Basic " + Base64.getEncoder().encodeToString(
                (adminUser + ":" + password).getBytes(StandardCharsets.UTF_8));
        final String token = exchangeToken(baseUrl, tenant, Exchange.BASIC, basicAuth);
        if (token != null) {
            persistTokenAndClearCredentials(event.getHostIdentifier(), event.getUserId(), secrets, token);
        } else {
            clearAdminCredentials(event.getHostIdentifier(), event.getUserId(), secrets);
            notifyError(event.getUserId(),
                    "Failed to exchange admin credentials for a bearer token. "
                            + "Verify the admin username, password, and event manager URL are correct, "
                            + "then re-enter both credentials and save again.");
        }
    }

    /** Mints on first setup or consumes a one-time refresh before contacting CAEM. */
    private void mintWithKey(final AppSecretSavedEvent event, final String requestKey) {
        final String userId = event.getUserId();
        final User system = APILocator.systemUser();
        if (StringUtils.isBlank(userId) || userId.equals(system.getUserId())) {
            return;
        }

        try {
            final Host host = hostAPI.find(event.getHostIdentifier(), system, false);
            final AppsAPI apps = APILocator.getAppsAPI();
            final String appKey = ContentAnalyticsUtil.CONTENT_ANALYTICS_APP_KEY;
            final AppSecrets current = apps.getSecrets(appKey, false, host, system).orElse(null);
            if (current == null) {
                return;
            }

            final Map<String, Secret> secrets = current.getSecrets();
            final boolean refresh = refreshRequested(secrets);
            if (refresh != refreshRequested(event.getAppSecrets().getSecrets())) {
                // A newer save or an earlier delivery already changed the request.
                return;
            }

            if (refresh || StringUtils.isNotBlank(secretString(secrets, ADMIN_USER_KEY))
                    || StringUtils.isNotBlank(secretString(secrets, ADMIN_PASSWORD_KEY))) {
                final Map<String, Secret> reset = refresh ? Map.of(REFRESH_TOKEN, Secret.builder()
                        .withType(Type.BOOL).withValue("false").build()) : Map.of();
                apps.saveSecrets(withKeyUpdates(secrets, reset), host, system);
            }
            if (!refresh && StringUtils.isNotBlank(secretString(secrets, BEARER_TOKEN_KEY))) {
                return;
            }

            final String tenant = Config.getStringProperty(DOT_ANALYTICS_TENANT, "");
            final String baseUrl = Config.getStringProperty(DOT_ANALYTICS_BASE_URL, "");
            if (StringUtils.isBlank(tenant) || !validKeyUrl(baseUrl)) {
                notifyError(userId, "Set " + DOT_ANALYTICS_TENANT + " and a valid HTTPS "
                        + DOT_ANALYTICS_BASE_URL + " before requesting an analytics token.");
                return;
            }

            final String token = exchangeToken(baseUrl, tenant, Exchange.KEY, requestKey);
            if (token == null) {
                notifyError(userId, "Analytics token request failed. Verify the tenant, CAEM URL, and "
                        + TOKEN_REQUEST_KEY + ", then try again.");
                return;
            }

            // Re-read after the HTTP call so unrelated edits during exchange are not lost.
            final AppSecrets latest = apps.getSecrets(appKey, false, host, system).orElse(null);
            if (latest != null) {
                final Secret bearer = Secret.builder().withType(Type.STRING).withValue(token)
                        .withHidden(true).build();
                apps.saveSecrets(withKeyUpdates(latest.getSecrets(), Map.of(BEARER_TOKEN_KEY, bearer)),
                        host, system);
            }
        } catch (final Exception e) {
            Logger.warn(this, "Could not save analytics token settings: " + e.getClass().getSimpleName());
            notifyError(userId, "Could not save analytics token settings. Check the app configuration and retry.");
        }
    }

    /** Reads the one-time action from the app save. */
    private static boolean refreshRequested(final Map<String, Secret> secrets) {
        final Secret refresh = secrets.get(REFRESH_TOKEN);
        return refresh != null && refresh.getBoolean();
    }

    /** Updates stored fields without copying environment values or legacy credentials. */
    private static AppSecrets withKeyUpdates(final Map<String, Secret> current,
            final Map<String, Secret> updates) {
        final AppSecrets.Builder builder = new AppSecrets.Builder()
                .withKey(ContentAnalyticsUtil.CONTENT_ANALYTICS_APP_KEY);
        current.forEach((name, value) -> {
            if (!value.isFromEnv() && !ADMIN_USER_KEY.equals(name) && !ADMIN_PASSWORD_KEY.equals(name)
                    && !updates.containsKey(name)) {
                builder.withSecret(name, value);
            }
        });
        updates.forEach(builder::withSecret);
        return builder.build();
    }

    /** Allows cleartext only for loopback development. */
    private static boolean validKeyUrl(final String baseUrl) {
        try {
            final URI uri = URI.create(baseUrl);
            final String host = uri.getHost();
            if (host == null || uri.getRawUserInfo() != null || uri.getRawQuery() != null
                    || uri.getRawFragment() != null) {
                return false;
            }
            return "https".equalsIgnoreCase(uri.getScheme()) || ("http".equalsIgnoreCase(uri.getScheme())
                    && ("localhost".equalsIgnoreCase(host) || "127.0.0.1".equals(host) || "[::1]".equals(host)));
        } catch (final IllegalArgumentException e) {
            return false;
        }
    }

    /** Posts to CAEM and returns a usable token without exposing credentials in errors. */
    private String exchangeToken(final String baseUrl, final String tenant, final Exchange method,
            final String credential) {
        final String cleanBase = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        final String tokenUrl = cleanBase + method.path + "?clientId="
                + URLEncoder.encode(tenant, StandardCharsets.UTF_8);

        try {
            final var request = CircuitBreakerUrl.builder()
                    .setUrl(tokenUrl)
                    .setMethod(CircuitBreakerUrl.Method.POST)
                    .setHeaders(Map.of(method.header, credential, HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON))
                    .setTimeout(EXCHANGE_TIMEOUT_MS)
                    .setThrowWhenError(false);
            if (method == Exchange.KEY) {
                request.setAllowRedirects(false);
            }
            final CircuitBreakerUrl.Response<String> response = request.build().doResponse();

            if (response == null
                    || response.getStatusCode() != Response.Status.OK.getStatusCode()
                    || !UtilMethods.isSet(response.getResponse())) {
                Logger.warn(this, "Token exchange failed — "
                        + (response == null ? "no response" : "HTTP " + response.getStatusCode()));
                return null;
            }

            final JSONObject json = new JSONObject(response.getResponse());
            if (method == Exchange.KEY && !tenant.equals(json.opt("tenant"))) {
                Logger.warn(this, "Token exchange response tenant did not match the request");
                return null;
            }
            if (!(json.opt("token") instanceof String token) || StringUtils.isBlank(token)) {
                Logger.warn(this, "Token exchange response missing a valid token");
                return null;
            }

            Logger.info(this, "Bearer token obtained for tenant '" + tenant + "'");
            return token;
        } catch (final Exception e) {
            Logger.warn(this, "Token exchange request failed: " + e.getClass().getSimpleName());
            return null;
        }
    }

    /**
     * Persists the exchanged bearer token and clears the admin credentials
     * ({@code adminUser} + {@code adminPassword}) in a single atomic save. Neither
     * user-entered credential is retained in the app configuration — only the resulting
     * {@code bearerToken} is stored. This produces one {@link AppSecretSavedEvent} which
     * re-enters this listener and exits early via the "admin password not set" guard.
     */
    // Package-private for unit testing — direct callers in this class only.
    void persistTokenAndClearCredentials(final String hostIdentifier,
            final String userId,
            final Map<String, Secret> currentSecrets, final String token) {
        Try.run(() -> {
            final Host host = hostAPI.find(hostIdentifier, APILocator.systemUser(), false);
            final Secret bearerSecret = Secret.builder()
                    .withValue(token)
                    .withHidden(true)
                    .withType(Type.STRING)
                    .build();

            final AppSecrets.Builder builder = new AppSecrets.Builder()
                    .withKey(ContentAnalyticsUtil.CONTENT_ANALYTICS_APP_KEY);
            for (final Map.Entry<String, Secret> entry : currentSecrets.entrySet()) {
                if (ADMIN_USER_KEY.equals(entry.getKey())
                        || ADMIN_PASSWORD_KEY.equals(entry.getKey())
                        || BEARER_TOKEN_KEY.equals(entry.getKey())) {
                    continue;
                }
                builder.withSecret(entry.getKey(), entry.getValue());
            }
            builder.withSecret(BEARER_TOKEN_KEY, bearerSecret);

            final AppsAPI appsAPI = APILocator.getAppsAPI();
            appsAPI.saveSecrets(builder.build(), host, APILocator.systemUser());
            Logger.info(this,
                    "Bearer token persisted and admin credentials cleared for host " + hostIdentifier);
        }).onFailure(e -> {
            Logger.error(this,
                    "Failed to persist bearer token / clear credentials for host "
                            + hostIdentifier + ": " + e.getMessage(), e);
            // Best-effort credential cleanup. The user's original save wrote adminUser and
            // adminPassword to encrypted storage; without this fallback, a failure mid-
            // token-persist would leave them sitting there indefinitely — a re-save with
            // an empty adminPassword would short-circuit on the "password not set" guard
            // above. clearAdminCredentials wraps its own Try.run and notifies on its own
            // failure, so a secondary failure is surfaced separately.
            clearAdminCredentials(hostIdentifier, userId, currentSecrets);
            notifyError(userId,
                    "Could not write the new auth token to the app config. Re-enter"
                            + " the admin username and password and save again to retry.");
        });
    }

    /**
     * Clears the {@code adminUser} and {@code adminPassword} secrets on the app config,
     * preserving every other field including any previously-stored bearer token. Used on
     * failure paths so neither credential is retained — the user re-enters both on the
     * next attempt.
     */
    private void clearAdminCredentials(final String hostIdentifier, final String userId,
            final Map<String, Secret> currentSecrets) {
        Try.run(() -> {
            final Host host = hostAPI.find(hostIdentifier, APILocator.systemUser(), false);
            final AppSecrets.Builder builder = new AppSecrets.Builder()
                    .withKey(ContentAnalyticsUtil.CONTENT_ANALYTICS_APP_KEY);
            for (final Map.Entry<String, Secret> entry : currentSecrets.entrySet()) {
                if (ADMIN_USER_KEY.equals(entry.getKey())
                        || ADMIN_PASSWORD_KEY.equals(entry.getKey())) {
                    continue;
                }
                builder.withSecret(entry.getKey(), entry.getValue());
            }
            APILocator.getAppsAPI().saveSecrets(builder.build(), host, APILocator.systemUser());
            Logger.info(this, "Admin credentials cleared after failed exchange for host " + hostIdentifier);
        }).onFailure(e -> {
            Logger.error(this,
                    "Failed to clear admin credentials for host " + hostIdentifier + ": " + e.getMessage(), e);
            notifyError(userId,
                    "The credential exchange failed AND dotCMS could not clear the admin credentials"
                            + " from the app config — they may still be persisted. Open the"
                            + " Content Analytics App and clear the fields manually, then re-save.");
        });
    }

    private void notifyError(final String userId, final String message) {
        if (StringUtils.isBlank(userId)) {
            // No user context (system init, automated task) — log instead of pushing a
            // null-userId notification that would NPE in the subscriber chain.
            Logger.warn(this, "Content Analytics save error (no user context): " + message);
            return;
        }
        final SystemMessage systemMessage = new SystemMessageBuilder()
                .setMessage(message)
                .setSeverity(MessageSeverity.ERROR)
                .setLife(DateUtil.TEN_SECOND_MILLIS)
                .create();
        SystemMessageEventUtil.getInstance()
                .pushMessage(systemMessage, Collections.singletonList(userId));
    }

    private static String secretString(final Map<String, Secret> secrets, final String key) {
        final Secret secret = secrets.get(key);
        return secret != null ? secret.getString() : "";
    }

    public enum Instance {
        SINGLETON;
        private final ContentAnalyticsAppListener provider = new ContentAnalyticsAppListener();

        public static ContentAnalyticsAppListener get() {
            return Instance.SINGLETON.provider;
        }
    }
}
