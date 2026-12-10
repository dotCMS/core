package com.dotcms.analytics.listener;

import com.dotcms.api.system.event.message.SystemMessageEventUtil;
import com.dotcms.rest.api.v1.analytics.content.util.ContentAnalyticsUtil;
import com.dotcms.security.apps.AppSecretSavedEvent;
import com.dotcms.security.apps.AppSecrets;
import com.dotcms.security.apps.AppsAPI;
import com.dotcms.security.apps.Secret;
import com.dotcms.security.apps.Type;
import com.dotcms.util.network.IPUtils;
import com.dotmarketing.beans.Host;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.portlets.contentlet.business.HostAPI;
import com.dotmarketing.util.Config;
import com.liferay.portal.model.User;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockedStatic;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import static com.dotcms.rest.api.v1.analytics.content.util.ContentAnalyticsUtil.BEARER_TOKEN_KEY;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ContentAnalyticsTokenExchangeTest {

    private static final String SITE = "site-123";
    private static final String TENANT = "tenant_a";
    private static final String ADMIN_ID = "analytics-admin";
    private static final String SYSTEM_ID = "system";
    private static final String KEY_ENV = "DOT_ANALYTICS_TOKEN_REQUEST_KEY";
    private static final String REQUEST_KEY = "provisioning-test-key-00000000000000";
    private static final String REFRESH = "refreshBearerToken";
    private static final String SAVED_TOKEN = "existing-token";
    private static final String ISSUED_TOKEN = "issued-token";
    private static final String KEY_ROUTE = "/v1/token";
    private static final String BASIC_ROUTE = "/v1/admin/token";
    private static final String REDIRECT_ROUTE = "/redirected";
    private static final int TEMPORARY_REDIRECT = 307;

    private static final String LEGACY_USER = "fixture-user";

    // Generate credentials per test for the loopback CAEM stub only.
    private final String legacyPassword = UUID.randomUUID().toString();
    private final List<Request> requests = new CopyOnWriteArrayList<>();
    private final SystemMessageEventUtil notifications = mock(SystemMessageEventUtil.class);
    private HttpServer caem;
    private MockedStatic<Config> config;
    private MockedStatic<APILocator> locator;
    private MockedStatic<SystemMessageEventUtil> messages;
    private ContentAnalyticsAppListener listener;
    private AppSecrets saved;
    private volatile int keyStatus = 200;

    @BeforeEach
    void startFixture() throws Exception {
        caem = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        caem.createContext("/", this::respond);
        caem.start();
        IPUtils.disabledIpPrivateSubnet(true);

        config = mockStatic(Config.class, CALLS_REAL_METHODS);
        config.when(() -> Config.getStringProperty(KEY_ENV, "")).thenReturn(REQUEST_KEY);
        config.when(() -> Config.getStringProperty("DOT_ANALYTICS_TENANT", "")).thenReturn(TENANT);
        config.when(() -> Config.getStringProperty("DOT_ANALYTICS_BASE_URL", ""))
                .thenReturn("http://127.0.0.1:" + caem.getAddress().getPort());
        config.when(() -> Config.getBooleanProperty("REMOTE_CALL_ALLOW_REDIRECTS", false)).thenReturn(true);

        final HostAPI hosts = mock(HostAPI.class);
        final AppsAPI apps = mock(AppsAPI.class);
        final Host host = mock(Host.class);
        final User system = mock(User.class);
        when(system.getUserId()).thenReturn(SYSTEM_ID);
        when(hosts.find(SITE, system, false)).thenReturn(host);
        when(apps.getSecrets(eq(ContentAnalyticsUtil.CONTENT_ANALYTICS_APP_KEY), anyBoolean(),
                eq(host), eq(system))).thenAnswer(call -> Optional.ofNullable(saved));
        doAnswer(call -> {
            saved = call.getArgument(0);
            return null;
        }).when(apps).saveSecrets(any(AppSecrets.class), eq(host), eq(system));

        locator = mockStatic(APILocator.class);
        locator.when(APILocator::systemUser).thenReturn(system);
        locator.when(APILocator::getAppsAPI).thenReturn(apps);
        messages = mockStatic(SystemMessageEventUtil.class);
        messages.when(SystemMessageEventUtil::getInstance).thenReturn(notifications);
        listener = new ContentAnalyticsAppListener(hosts);
    }

    @AfterEach
    void stopFixture() {
        if (messages != null) {
            messages.close();
        }
        if (locator != null) {
            locator.close();
        }
        if (config != null) {
            config.close();
        }
        IPUtils.disabledIpPrivateSubnet(false);
        if (caem != null) {
            caem.stop(0);
        }
    }

    @Test
    void initialSaveMintsWithKeyOnly() {
        saveAsAdmin(Map.of());

        assertEquals(List.of(keyRequest()), requests);
        assertEquals(ISSUED_TOKEN, saved.getSecrets().get(BEARER_TOKEN_KEY).getString());
        assertTrue(saved.getSecrets().get(BEARER_TOKEN_KEY).isHidden());
        assertTrue(saved.getSecrets().values().stream()
                .noneMatch(secret -> REQUEST_KEY.equals(secret.getString())));
    }

    @Test
    void refreshDoesNotRepeatOnWriteBackOrOrdinarySave() {
        notifySave(appSecrets(Map.of()), SYSTEM_ID);
        saveAsAdmin(Map.of(BEARER_TOKEN_KEY, secret(SAVED_TOKEN, Type.STRING)));
        assertTrue(requests.isEmpty());

        saveAsAdmin(Map.of(BEARER_TOKEN_KEY, secret(SAVED_TOKEN, Type.STRING),
                REFRESH, secret("true", Type.BOOL)));
        assertEquals(ISSUED_TOKEN, saved.getSecrets().get(BEARER_TOKEN_KEY).getString());
        assertRefreshOff();
        notifySave(saved, SYSTEM_ID);
        notifySave(saved, ADMIN_ID);

        assertEquals(List.of(keyRequest()), requests);
    }

    @ParameterizedTest
    @ValueSource(ints = {401, TEMPORARY_REDIRECT})
    void failedRefreshKeepsTokenWithoutFallback(final int status) {
        keyStatus = status;
        saveAsAdmin(Map.of(BEARER_TOKEN_KEY, secret(SAVED_TOKEN, Type.STRING),
                REFRESH, secret("true", Type.BOOL),
                "adminUser", secret(LEGACY_USER, Type.STRING),
                "adminPassword", secret(legacyPassword, Type.STRING)));

        assertEquals(List.of(keyRequest()), requests);
        assertEquals(SAVED_TOKEN, saved.getSecrets().get(BEARER_TOKEN_KEY).getString());
        assertRefreshOff();
        verify(notifications).pushMessage(any(), anyList());
    }

    @Test
    void unsetKeyKeepsLegacyExchange() {
        config.when(() -> Config.getStringProperty(KEY_ENV, "")).thenReturn("");
        saveAsAdmin(Map.of("adminUser", secret(LEGACY_USER, Type.STRING),
                "adminPassword", secret(legacyPassword, Type.STRING)));

        final String expectedAuth = "Basic " + Base64.getEncoder().encodeToString(
                (LEGACY_USER + ":" + legacyPassword).getBytes(StandardCharsets.UTF_8));
        assertEquals(List.of(new Request("POST", URI.create(BASIC_ROUTE + "?clientId=" + TENANT),
                null, expectedAuth)), requests);
        assertEquals(ISSUED_TOKEN, saved.getSecrets().get(BEARER_TOKEN_KEY).getString());
    }

    private void saveAsAdmin(final Map<String, Secret> values) {
        saved = appSecrets(values);
        notifySave(saved, ADMIN_ID);
    }

    private void notifySave(final AppSecrets secrets, final String userId) {
        final AppSecretSavedEvent event = mock(AppSecretSavedEvent.class);
        when(event.getHostIdentifier()).thenReturn(SITE);
        when(event.getUserId()).thenReturn(userId);
        when(event.getAppSecrets()).thenReturn(secrets);
        listener.notify(event);
    }

    private void assertRefreshOff() {
        final Secret refresh = saved.getSecrets().get(REFRESH);
        assertFalse(refresh != null && refresh.getBoolean());
    }

    private static AppSecrets appSecrets(final Map<String, Secret> values) {
        final AppSecrets.Builder builder = new AppSecrets.Builder()
                .withKey(ContentAnalyticsUtil.CONTENT_ANALYTICS_APP_KEY);
        values.forEach(builder::withSecret);
        return builder.build();
    }

    private static Secret secret(final String value, final Type type) {
        return Secret.builder().withType(type).withValue(value).withHidden(true).build();
    }

    private static Request keyRequest() {
        return new Request("POST", URI.create(KEY_ROUTE + "?clientId=" + TENANT), REQUEST_KEY, null);
    }

    private void respond(final HttpExchange exchange) throws IOException {
        try (exchange) {
            final URI uri = exchange.getRequestURI();
            requests.add(new Request(exchange.getRequestMethod(), uri,
                    exchange.getRequestHeaders().getFirst("X-API-Key"),
                    exchange.getRequestHeaders().getFirst("Authorization")));
            final int status = KEY_ROUTE.equals(uri.getPath()) ? keyStatus : 200;
            if (status == TEMPORARY_REDIRECT) {
                exchange.getResponseHeaders().set("Location", REDIRECT_ROUTE);
                exchange.sendResponseHeaders(status, -1);
                return;
            }

            final byte[] body = (status == 200
                    ? "{\"tenant\":\"" + TENANT + "\",\"token\":\"" + ISSUED_TOKEN + "\"}"
                    : "{}").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
        }
    }

    private record Request(String method, URI uri, String apiKey, String authorization) {}
}
