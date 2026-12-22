package com.dotcms.analytics.listener;

import com.dotcms.api.system.event.message.SystemMessageEventUtil;
import com.dotcms.api.system.event.message.MessageSeverity;
import com.dotcms.api.system.event.message.builder.SystemMessage;
import com.dotcms.http.CircuitBreakerUrl;
import com.dotcms.rest.api.v1.analytics.content.util.ContentAnalyticsUtil;
import com.dotcms.security.apps.AppSecretSavedEvent;
import com.dotcms.security.apps.AppSecrets;
import com.dotcms.security.apps.AppsAPI;
import com.dotcms.security.apps.Secret;
import com.dotcms.security.apps.Type;
import com.dotcms.util.network.IPUtils;
import com.dotmarketing.beans.Host;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.UserAPI;
import com.dotmarketing.portlets.contentlet.business.HostAPI;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.Logger;
import com.liferay.portal.language.LanguageUtil;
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
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import io.vavr.Tuple2;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import static com.dotcms.rest.api.v1.analytics.content.util.ContentAnalyticsUtil.BEARER_TOKEN_KEY;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ContentAnalyticsTokenExchangeTest {

    private static final String SITE = "site-123";
    private static final String TENANT = "tenant_a";
    private static final String ADMIN_ID = "analytics-admin";
    private static final String SYSTEM_ID = "system";
    private static final String KEY_ENV = "DOT_ANALYTICS_TOKEN_REQUEST_KEY";
    private static final String ALLOW_HTTP_ENV = "DOT_ANALYTICS_TOKEN_REQUEST_ALLOW_HTTP";
    private static final String REQUEST_KEY = "provisioning-test-key-00000000000000";
    private static final String GENERATE = "generateReadToken";
    private static final String SAVED_TOKEN = "existing-token";
    private static final String ISSUED_TOKEN = "issued-token";
    private static final String KEY_ROUTE = "/v1/token";
    private static final String APP_KEY = ContentAnalyticsUtil.CONTENT_ANALYTICS_APP_KEY;
    private static final int UNAUTHORIZED = 401;
    private static final String INVALID_URL_MESSAGE =
            "Set DOT_ANALYTICS_TENANT and a valid DOT_ANALYTICS_BASE_URL before requesting a Read Token.";
    private static final String NON_LOOPBACK_HOST = "[::ffff:127.0.0.1]";
    private static final String SAVED_KEY = "analytics.app.read-token.saved";
    private static final String EXISTS_KEY = "analytics.app.read-token.already-configured";
    private static final Path LANGUAGE_FILE = Path.of("src/main/webapp/WEB-INF/messages/Language.properties");

    private final List<Request> requests = new CopyOnWriteArrayList<>();
    private final SystemMessageEventUtil notifications = mock(SystemMessageEventUtil.class);
    private HttpServer caem;
    private MockedStatic<Config> config;
    private MockedStatic<APILocator> locator;
    private MockedStatic<SystemMessageEventUtil> messages;
    private MockedStatic<LanguageUtil> language;
    private ContentAnalyticsAppListener listener;
    private AppSecrets saved;
    private AppSecrets inherited;
    private volatile int keyStatus = 200;

    /**
     * Starts a local stand-in for CAEM and mocks the dotCMS services the listener uses, so each
     * test drives one app save as an administrator and inspects the saved secrets, the requests
     * sent to CAEM and the messages shown to the administrator. Message texts are replaced by
     * their language key, so a test can tell which message was shown.
     */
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
        when(apps.getSecrets(APP_KEY, false, host, system)).thenAnswer(call -> Optional.ofNullable(saved));
        when(apps.getSecrets(APP_KEY, true, host, system)).thenAnswer(call -> Optional.ofNullable(
                saved != null && saved.getSecrets().containsKey(BEARER_TOKEN_KEY) ? saved :
                        inherited == null ? saved : inherited));
        doAnswer(call -> {
            final Tuple2<String, Secret> entry = call.getArgument(1);
            final Map<String, Secret> updated = new HashMap<>(saved.getSecrets());
            updated.put(entry._1, entry._2);
            saved = appSecrets(updated);
            return null;
        }).when(apps).saveSecret(eq(APP_KEY), any(), eq(host), eq(system));
        doAnswer(call -> {
            final Set<String> removed = call.getArgument(1);
            final Map<String, Secret> updated = new HashMap<>(saved.getSecrets());
            removed.forEach(updated::remove);
            saved = appSecrets(updated);
            return null;
        }).when(apps).deleteSecret(eq(APP_KEY), any(), eq(host), eq(system));

        final UserAPI users = mock(UserAPI.class);
        final User admin = mock(User.class);
        when(admin.isAdmin()).thenReturn(true);
        when(users.loadUserById(ADMIN_ID, system, false)).thenReturn(admin);
        locator = mockStatic(APILocator.class);
        locator.when(APILocator::systemUser).thenReturn(system);
        locator.when(APILocator::getAppsAPI).thenReturn(apps);
        locator.when(APILocator::getUserAPI).thenReturn(users);
        messages = mockStatic(SystemMessageEventUtil.class);
        messages.when(SystemMessageEventUtil::getInstance).thenReturn(notifications);
        language = mockStatic(LanguageUtil.class);
        language.when(() -> LanguageUtil.get(any(User.class), anyString()))
                .thenAnswer(call -> localized(call.getArgument(1)));
        listener = new ContentAnalyticsAppListener(hosts);
    }

    /**
     * Releases the static mocks and stops the CAEM stand-in, so no test leaks into the next one.
     */
    @AfterEach
    void stopFixture() {
        if (language != null) {
            language.close();
        }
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
    void onlyExplicitGenerateCreatesToken() {
        saveAsAdmin(Map.of());
        notifySave(appSecrets(Map.of(GENERATE, secret("true", Type.BOOL))), SYSTEM_ID);
        assertTrue(requests.isEmpty());

        generate(Map.of());

        assertEquals(List.of(keyRequest()), requests);
        assertEquals(ISSUED_TOKEN, saved.getSecrets().get(BEARER_TOKEN_KEY).getString());
        assertTrue(saved.getSecrets().get(BEARER_TOKEN_KEY).isHidden());
        assertTrue(saved.getSecrets().values().stream()
                .noneMatch(secret -> REQUEST_KEY.equals(secret.getString())));
    }

    @Test
    void effectiveTokenPreventsNewExchange() {
        final Map<String, Secret> existing = Map.of(BEARER_TOKEN_KEY, secret(SAVED_TOKEN, Type.STRING));
        generate(existing);
        assertEquals(SAVED_TOKEN, saved.getSecrets().get(BEARER_TOKEN_KEY).getString());
        assertTrue(requests.isEmpty());

        inherited = appSecrets(existing);
        generate(Map.of());
        assertFalse(saved.getSecrets().containsKey(BEARER_TOKEN_KEY));
        assertTrue(requests.isEmpty());

        inherited = null;
        config.when(() -> Config.getStringProperty("DOT_ANALYTICS_BEARER_TOKEN", ""))
                .thenReturn(SAVED_TOKEN);
        generate(Map.of());
        assertFalse(saved.getSecrets().containsKey(BEARER_TOKEN_KEY));
        assertTrue(requests.isEmpty());
    }

    /**
     * When CAEM issues a token and it is saved, the administrator who asked for it gets exactly
     * one success message, taken from the language file, and the token is not in it.
     */
    @Test
    void testNotify_WhenTokenIsSaved_ShouldConfirmSuccessToTheAdmin() {
        generate(Map.of());

        assertEquals(ISSUED_TOKEN, saved.getSecrets().get(BEARER_TOKEN_KEY).getString());
        verify(notifications).pushMessage(argThat((SystemMessage message) ->
                message.getSeverity() == MessageSeverity.SUCCESS
                        && localized(SAVED_KEY).equals(message.getMessage())), eq(List.of(ADMIN_ID)));
        verify(notifications, times(1)).pushMessage(any(), anyList());
    }

    /**
     * When a token is already configured, whether saved on the site, inherited from System Host
     * or set through DOT_ANALYTICS_BEARER_TOKEN, nothing is requested from CAEM and the
     * administrator gets the same informational message each time, without the token.
     */
    @Test
    void testNotify_WhenTokenAlreadyConfigured_ShouldReportItWithoutRequestingOne() {
        final Map<String, Secret> existing = Map.of(BEARER_TOKEN_KEY, secret(SAVED_TOKEN, Type.STRING));
        generate(existing);

        inherited = appSecrets(existing);
        generate(Map.of());

        inherited = null;
        config.when(() -> Config.getStringProperty("DOT_ANALYTICS_BEARER_TOKEN", ""))
                .thenReturn(SAVED_TOKEN);
        generate(Map.of());

        assertTrue(requests.isEmpty());
        verify(notifications, times(3)).pushMessage(argThat((SystemMessage message) ->
                message.getSeverity() == MessageSeverity.INFO
                        && localized(EXISTS_KEY).equals(message.getMessage())), eq(List.of(ADMIN_ID)));
        verify(notifications, times(3)).pushMessage(any(), anyList());
    }

    /**
     * The success and already-configured messages exist in Language.properties with their
     * English text, so the administrator never sees a bare key.
     */
    @Test
    void testLanguageFile_WhenLoaded_ShouldContainTheOutcomeMessages() throws IOException {
        final Properties messages = new Properties();
        try (final InputStream in = Files.newInputStream(LANGUAGE_FILE)) {
            messages.load(in);
        }

        assertEquals("Read Token generated and saved.", messages.getProperty(SAVED_KEY));
        assertEquals("A Read Token is already configured; no new token was requested.",
                messages.getProperty(EXISTS_KEY));
    }

    /**
     * Saving the app without clicking Generate Read Token neither requests a token nor shows a
     * message, whether or not a token is already saved.
     */
    @Test
    void testNotify_WhenOrdinarySave_ShouldShowNoMessage() {
        saveAsAdmin(Map.of(BEARER_TOKEN_KEY, secret(SAVED_TOKEN, Type.STRING)));
        saveAsAdmin(Map.of());

        assertTrue(requests.isEmpty());
        verify(notifications, never()).pushMessage(any(), anyList());
    }

    @Test
    void missingKeyIsReportedWithoutACall() {
        config.when(() -> Config.getStringProperty(KEY_ENV, "")).thenReturn("");
        generate(Map.of());

        assertTrue(requests.isEmpty());
        verify(notifications).pushMessage(argThat((SystemMessage message) ->
                message.getMessage().toString().contains(KEY_ENV)), anyList());
    }

    /**
     * When CAEM rejects the request, no token is saved, the administrator gets a single error
     * message, and the response body, which may echo the request key, is not logged.
     */
    @Test
    void failedExchangeDoesNotLogTheBody() {
        keyStatus = UNAUTHORIZED;
        try (final MockedStatic<Logger> logs = mockStatic(Logger.class, CALLS_REAL_METHODS)) {
            generate(Map.of());
            assertEquals(List.of(keyRequest()), requests);
            assertFalse(saved.getSecrets().containsKey(BEARER_TOKEN_KEY));
            verify(notifications).pushMessage(argThat((SystemMessage message) ->
                    message.getSeverity() == MessageSeverity.ERROR), eq(List.of(ADMIN_ID)));
            verify(notifications, times(1)).pushMessage(any(), anyList());
            logs.verify(() -> Logger.warn(any(CircuitBreakerUrl.class), contains(REQUEST_KEY)), never());
        }
    }

    @Test
    void plainHttpToNonLoopbackHostIsRejectedByDefault() {
        allowHttp(false);
        useBaseUrl("http://ca-event-manager:" + caem.getAddress().getPort());

        generate(Map.of());

        assertTrue(requests.isEmpty());
        assertFalse(saved.getSecrets().containsKey(BEARER_TOKEN_KEY));
        verify(notifications).pushMessage(argThat((SystemMessage message) ->
                INVALID_URL_MESSAGE.equals(message.getMessage().toString())), anyList());
    }

    @Test
    void optInAcceptsPlainHttpToNonLoopbackHost() {
        allowHttp(true);
        useBaseUrl(nonLoopbackHttpUrl());

        generate(Map.of());

        assertEquals(List.of(keyRequest()), requests);
        assertEquals(ISSUED_TOKEN, saved.getSecrets().get(BEARER_TOKEN_KEY).getString());
    }

    @Test
    void plainHttpToNonLoopbackHostIsLoggedWithoutSecrets() {
        allowHttp(true);
        useBaseUrl(nonLoopbackHttpUrl());
        try (final MockedStatic<Logger> logs = mockStatic(Logger.class, CALLS_REAL_METHODS)) {
            generate(Map.of());

            logs.verify(() -> Logger.warn(any(ContentAnalyticsAppListener.class),
                    argThat((String line) -> line.contains("plain HTTP") && line.contains(NON_LOOPBACK_HOST))));
            for (final String secret : List.of(REQUEST_KEY, ISSUED_TOKEN)) {
                logs.verify(() -> Logger.warn(any(Object.class), contains(secret)), never());
                logs.verify(() -> Logger.warn(any(Class.class), contains(secret)), never());
            }
        }
    }

    @Test
    void plainHttpToLoopbackIsNotLogged() {
        allowHttp(true);
        try (final MockedStatic<Logger> logs = mockStatic(Logger.class, CALLS_REAL_METHODS)) {
            generate(Map.of());

            assertEquals(ISSUED_TOKEN, saved.getSecrets().get(BEARER_TOKEN_KEY).getString());
            logs.verify(() -> Logger.warn(any(Object.class), contains("plain HTTP")), never());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "http://user@ca-event-manager:8082",
            "http://ca-event-manager:8082/?x=1",
            "http://ca-event-manager:8082/#f",
            "ftp://ca-event-manager:8082",
            "http:///v1",
            "not a url"})
    void unsafeUrlShapesAreRejectedEvenWithOptIn(final String baseUrl) {
        allowHttp(true);
        useBaseUrl(baseUrl);

        generate(Map.of());

        assertTrue(requests.isEmpty());
        assertFalse(saved.getSecrets().containsKey(BEARER_TOKEN_KEY));
        verify(notifications).pushMessage(argThat((SystemMessage message) ->
                INVALID_URL_MESSAGE.equals(message.getMessage().toString())), anyList());
    }

    @Test
    void optInStoredAsAppSecretIsIgnored() {
        useBaseUrl(nonLoopbackHttpUrl());

        allowHttp(false);
        generate(Map.of(ALLOW_HTTP_ENV, secret("true", Type.BOOL)));

        assertTrue(requests.isEmpty());
        assertFalse(saved.getSecrets().containsKey(BEARER_TOKEN_KEY));
    }

    /**
     * A plain HTTP URL whose host is outside the loopback list ({@code localhost}, {@code 127.0.0.1},
     * {@code [::1]}) yet still reaches the fake CAEM: Java turns the IPv4-mapped literal into the IPv4
     * address 127.0.0.1 without any DNS lookup, so this works the same on every machine.
     */
    private String nonLoopbackHttpUrl() {
        return "http://" + NON_LOOPBACK_HOST + ":" + caem.getAddress().getPort();
    }

    /** Sets {@code DOT_ANALYTICS_TOKEN_REQUEST_ALLOW_HTTP} as the server configuration would. */
    private void allowHttp(final boolean allowed) {
        config.when(() -> Config.getBooleanProperty(ALLOW_HTTP_ENV, false))
                .thenReturn(allowed);
    }

    /** Points {@code DOT_ANALYTICS_BASE_URL} at the given URL. */
    private void useBaseUrl(final String baseUrl) {
        config.when(() -> Config.getStringProperty("DOT_ANALYTICS_BASE_URL", "")).thenReturn(baseUrl);
    }

    /** Stands in for a translated text, so a test can tell which key a message came from. */
    private static String localized(final String key) {
        return "translated:" + key;
    }

    private void generate(final Map<String, Secret> values) {
        final Map<String, Secret> action = new HashMap<>(values);
        action.put(GENERATE, secret("true", Type.BOOL));
        saveAsAdmin(action);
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
            final byte[] body = (status == 200
                    ? "{\"tenant\":\"" + TENANT + "\",\"token\":\"" + ISSUED_TOKEN + "\"}"
                    : REQUEST_KEY).getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
        }
    }

    private record Request(String method, URI uri, String apiKey, String authorization) {}
}
