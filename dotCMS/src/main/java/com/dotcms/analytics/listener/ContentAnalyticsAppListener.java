package com.dotcms.analytics.listener;

import com.dotcms.api.system.event.message.MessageSeverity;
import com.dotcms.api.system.event.message.SystemMessageEventUtil;
import com.dotcms.api.system.event.message.builder.SystemMessageBuilder;
import com.dotcms.http.CircuitBreakerUrl;
import com.dotcms.security.apps.AppSecretSavedEvent;
import com.dotcms.security.apps.AppSecrets;
import com.dotcms.security.apps.AppsAPI;
import com.dotcms.security.apps.Secret;
import com.dotcms.security.apps.Type;
import com.dotcms.system.event.local.model.EventSubscriber;
import com.dotcms.system.event.local.model.KeyFilterable;
import com.dotmarketing.beans.Host;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.portlets.contentlet.business.HostAPI;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.DateUtil;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.json.JSONObject;
import com.liferay.portal.model.User;
import io.vavr.Tuple;
import org.apache.commons.lang3.StringUtils;

import javax.ws.rs.core.HttpHeaders;
import javax.ws.rs.core.MediaType;
import javax.ws.rs.core.Response;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.dotcms.rest.api.v1.analytics.content.util.ContentAnalyticsUtil.BEARER_TOKEN_KEY;
import static com.dotcms.rest.api.v1.analytics.content.util.ContentAnalyticsUtil.CONTENT_ANALYTICS_APP_KEY;
import static com.dotcms.rest.api.v1.analytics.event.EventAnalyticsProxyHelper.DOT_ANALYTICS_BASE_URL;
import static com.dotcms.rest.api.v1.analytics.event.EventAnalyticsProxyHelper.DOT_ANALYTICS_BEARER_TOKEN;
import static com.dotcms.rest.api.v1.analytics.event.EventAnalyticsProxyHelper.DOT_ANALYTICS_TENANT;

/** Handles explicit requests to create the site's analytics token. */
public final class ContentAnalyticsAppListener
        implements EventSubscriber<AppSecretSavedEvent>, KeyFilterable {

    private static final String GENERATE_READ_TOKEN = "generateReadToken";
    private static final String TOKEN_REQUEST_KEY = "DOT_ANALYTICS_TOKEN_REQUEST_KEY";
    /**
     * Server-only setting, default {@code false}, that lets the Read Token request use plain HTTP to any
     * host. Meant for local Docker stacks that reach CAEM by service name; never read from app secrets.
     */
    private static final String TOKEN_REQUEST_ALLOW_HTTP = "DOT_ANALYTICS_TOKEN_REQUEST_ALLOW_HTTP";
    private static final int EXCHANGE_TIMEOUT_MS = 10_000;
    private static final int TOKEN_RESPONSE_MAX_BYTES = 4_096;

    private final HostAPI hostAPI;

    // Package-private for tests; production uses Instance.get().
    ContentAnalyticsAppListener(final HostAPI hostAPI) {
        this.hostAPI = hostAPI;
    }

    private ContentAnalyticsAppListener() {
        this(APILocator.getHostAPI());
    }

    @Override
    public Comparable<String> getKey() {
        return CONTENT_ANALYTICS_APP_KEY;
    }

    /** Consumes the user action without treating write-back as another request. */
    @Override
    public void notify(final AppSecretSavedEvent event) {
        if (event == null || StringUtils.isAnyBlank(event.getHostIdentifier(), event.getUserId())
                || !generationRequested(event.getAppSecrets().getSecrets())) {
            return;
        }

        final String userId = event.getUserId();
        final User system = APILocator.systemUser();
        if (userId.equals(system.getUserId())) {
            return;
        }

        try {
            if (!APILocator.getUserAPI().loadUserById(userId, system, false).isAdmin()) {
                notifyError(userId, "Only an administrator can generate a Read Token.");
                return;
            }

            final Host host = hostAPI.find(event.getHostIdentifier(), system, false);
            final AppsAPI apps = APILocator.getAppsAPI();
            final AppSecrets saved = apps.getSecrets(CONTENT_ANALYTICS_APP_KEY, false, host, system)
                    .orElse(null);
            if (saved == null) {
                return;
            }

            // Read intent from the event: a later ordinary save can omit the action field.
            if (generationRequested(saved.getSecrets())) {
                apps.deleteSecret(CONTENT_ANALYTICS_APP_KEY, Set.of(GENERATE_READ_TOKEN), host, system);
            }
            if (hasToken(apps, host, system)) {
                return;
            }

            final String requestKey = Config.getStringProperty(TOKEN_REQUEST_KEY, "");
            if (StringUtils.isBlank(requestKey)) {
                notifyError(userId, "Cannot generate a Read Token: " + TOKEN_REQUEST_KEY
                        + " is not configured. Ask your system administrator to set it.");
                return;
            }

            final String tenant = Config.getStringProperty(DOT_ANALYTICS_TENANT, "");
            final String baseUrl = Config.getStringProperty(DOT_ANALYTICS_BASE_URL, "");
            final boolean allowHttp = Config.getBooleanProperty(TOKEN_REQUEST_ALLOW_HTTP, false);
            if (StringUtils.isBlank(tenant) || !validKeyUrl(baseUrl, allowHttp)) {
                notifyError(userId, "Set " + DOT_ANALYTICS_TENANT + " and a valid "
                        + DOT_ANALYTICS_BASE_URL + " before requesting a Read Token.");
                return;
            }

            warnIfPlainHttpToRemoteHost(baseUrl);
            final String token = exchangeToken(baseUrl, tenant, requestKey);
            if (token == null) {
                notifyError(userId, "Read Token request failed. Verify the tenant, CAEM URL, and "
                        + TOKEN_REQUEST_KEY + ", then try again.");
                return;
            }

            // Another request may have configured a token while CAEM was responding.
            if (!hasToken(apps, host, system)) {
                final Secret bearer = Secret.builder().withType(Type.STRING).withValue(token)
                        .withHidden(true).build();
                apps.saveSecret(CONTENT_ANALYTICS_APP_KEY, Tuple.of(BEARER_TOKEN_KEY, bearer), host, system);
            }
        } catch (final Exception e) {
            Logger.warn(this, "Could not generate a Read Token: " + e.getClass().getSimpleName());
            notifyError(userId, "Could not save the Read Token. Check the app configuration and retry.");
        }
    }

    /** Reads the one-time action from a save rather than treating it as a setting. */
    private static boolean generationRequested(final Map<String, Secret> secrets) {
        final Secret action = secrets.get(GENERATE_READ_TOKEN);
        return action != null && action.getBoolean();
    }

    /** Match analytics token precedence without copying inherited settings into site storage. */
    private static boolean hasToken(final AppsAPI apps, final Host host, final User system)
            throws DotDataException, DotSecurityException {
        return apps.getSecrets(CONTENT_ANALYTICS_APP_KEY, true, host, system)
                .map(AppSecrets::getSecrets)
                .map(secrets -> secrets.get(BEARER_TOKEN_KEY))
                .map(Secret::getString)
                .filter(StringUtils::isNotBlank)
                .isPresent() || StringUtils.isNotBlank(Config.getStringProperty(DOT_ANALYTICS_BEARER_TOKEN, ""));
    }

    /**
     * Checks that the CAEM base URL is safe to send the request key to. HTTPS is always accepted. Plain
     * HTTP is accepted for loopback hosts, and for any host when {@code allowHttp} is on. URLs carrying
     * user info, a query string or a fragment are always rejected.
     *
     * @param baseUrl   the configured {@code DOT_ANALYTICS_BASE_URL}
     * @param allowHttp whether {@code DOT_ANALYTICS_TOKEN_REQUEST_ALLOW_HTTP} is enabled
     * @return {@code true} if the token request may be sent to this URL
     */
    private static boolean validKeyUrl(final String baseUrl, final boolean allowHttp) {
        try {
            final URI uri = URI.create(baseUrl);
            final String host = uri.getHost();
            if (host == null || uri.getRawUserInfo() != null || uri.getRawQuery() != null
                    || uri.getRawFragment() != null) {
                return false;
            }
            return "https".equalsIgnoreCase(uri.getScheme())
                    || ("http".equalsIgnoreCase(uri.getScheme()) && (allowHttp || isLoopback(host)));
        } catch (final IllegalArgumentException e) {
            return false;
        }
    }

    /**
     * Tells whether a URL host is one of the loopback names that may always use plain HTTP.
     *
     * @param host the host part of the base URL, as {@link URI#getHost()} returns it
     * @return {@code true} for {@code localhost}, {@code 127.0.0.1} and {@code [::1]}
     */
    private static boolean isLoopback(final String host) {
        return "localhost".equalsIgnoreCase(host) || "127.0.0.1".equals(host) || "[::1]".equals(host);
    }

    /**
     * Logs a warning when the request key is about to travel in cleartext to a host other than loopback,
     * which only happens with {@code DOT_ANALYTICS_TOKEN_REQUEST_ALLOW_HTTP} on. Names the host only:
     * never the full URL, the request key or the token.
     *
     * @param baseUrl the already-validated {@code DOT_ANALYTICS_BASE_URL}
     */
    private void warnIfPlainHttpToRemoteHost(final String baseUrl) {
        final URI uri = URI.create(baseUrl);
        if ("http".equalsIgnoreCase(uri.getScheme()) && !isLoopback(uri.getHost())) {
            Logger.warn(this, "Requesting a Read Token over plain HTTP from host '" + uri.getHost()
                    + "'. Use plain HTTP only for local development.");
        }
    }

    /** Exchanges the key without following redirects or logging response bodies. */
    private String exchangeToken(final String baseUrl, final String tenant, final String requestKey) {
        final String cleanBase = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        final String tokenUrl = cleanBase + "/v1/token?clientId="
                + URLEncoder.encode(tenant, StandardCharsets.UTF_8);

        try (final ByteArrayOutputStream body = new ByteArrayOutputStream()) {
            final CircuitBreakerUrl request = CircuitBreakerUrl.builder()
                    .setUrl(tokenUrl)
                    .setMethod(CircuitBreakerUrl.Method.POST)
                    .setHeaders(Map.of("X-API-Key", requestKey, HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON))
                    .setTimeout(EXCHANGE_TIMEOUT_MS)
                    .setMaxResponseBytes(TOKEN_RESPONSE_MAX_BYTES)
                    .setAllowRedirects(false)
                    .setThrowWhenError(false)
                    .build();
            // doResponse() logs error bodies, which can contain echoed credentials.
            request.doOut(body);
            if (request.response() != Response.Status.OK.getStatusCode()) {
                Logger.warn(this, "Read Token request failed: HTTP " + request.response());
                return null;
            }

            final JSONObject response = new JSONObject(body.toString(StandardCharsets.UTF_8));
            if (!tenant.equals(response.opt("tenant"))
                    || !(response.opt("token") instanceof String token) || StringUtils.isBlank(token)) {
                Logger.warn(this, "Read Token response did not contain a token for the expected tenant");
                return null;
            }
            return token;
        } catch (final Exception e) {
            Logger.warn(this, "Read Token request failed: " + e.getClass().getSimpleName());
            return null;
        }
    }

    /** Reports a redacted error to the user who requested the token. */
    private void notifyError(final String userId, final String message) {
        SystemMessageEventUtil.getInstance().pushMessage(new SystemMessageBuilder()
                .setMessage(message)
                .setSeverity(MessageSeverity.ERROR)
                .setLife(DateUtil.TEN_SECOND_MILLIS)
                .create(), List.of(userId));
    }

    public enum Instance {
        SINGLETON;
        private final ContentAnalyticsAppListener provider = new ContentAnalyticsAppListener();

        public static ContentAnalyticsAppListener get() {
            return Instance.SINGLETON.provider;
        }
    }
}
