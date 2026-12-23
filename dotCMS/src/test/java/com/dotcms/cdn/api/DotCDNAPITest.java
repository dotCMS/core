package com.dotcms.cdn.api;

import com.dotcms.cdn.CDNConstants;
import com.dotcms.http.CircuitBreakerUrl;
import com.dotcms.http.CircuitBreakerUrlBuilder;
import com.dotcms.rest.RestClientBuilder;
import com.dotcms.rest.exception.BadRequestException;
import com.dotcms.security.apps.AppSecrets;
import com.dotcms.security.apps.AppsAPI;
import com.dotcms.security.apps.Secret;
import com.dotcms.security.apps.Type;
import com.dotcms.uuid.shorty.ShortyIdAPI;
import com.dotmarketing.beans.Host;
import com.dotmarketing.beans.Identifier;
import com.dotmarketing.beans.MultiTree;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.IdentifierAPI;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.factories.MultiTreeAPI;
import com.dotmarketing.portlets.contentlet.business.ContentletAPI;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.util.json.JSONObject;
import com.dotmarketing.exception.DotSecurityException;
import org.glassfish.jersey.client.ClientProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockedConstruction;
import org.mockito.MockedStatic;
import org.mockito.MockitoAnnotations;

import javax.ws.rs.client.Client;
import javax.ws.rs.client.Invocation;
import javax.ws.rs.client.WebTarget;
import javax.ws.rs.core.MediaType;
import javax.ws.rs.core.Response;
import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for the DotCDNAPI class. These tests verify the behavior of the API methods
 * related to fetching CDN stats and invalidating URLs using a mock setup.
 */
class DotCDNAPITest {

    private AutoCloseable closeable;

    @BeforeEach
    void setUp() {
        closeable = MockitoAnnotations.openMocks(this);
    }

    @AfterEach
    void tearDown() throws Exception {
        closeable.close();
    }

    @Mock
    private AppsAPI appsAPI;

    @Mock
    private AppSecrets appSecrets;

    @Mock
    private CircuitBreakerUrl circuitBreakerUrl;

    @Mock
    private Host host;

    @Mock
    private Client restClient;

    @Mock
    private WebTarget webTarget;

    @Mock
    private Invocation.Builder invocationBuilder;

    @Mock
    private Response restResponse;

    private static final String TEST_API_KEY = "test-api-key";
    private static final String TEST_CDN_DOMAIN = "demo.dotcms.com";
    private static final String TEST_ZONE_ID = "1234567890";
    private static final String TEST_HOST_IDENTIFIER = "1234567890";

    @Test
    void test_getStats_Should_Return_Stats_For_Valid_Date_Range()
            throws DotDataException, DotSecurityException, IOException {

        try (MockedStatic<APILocator> apiLocator = mockStatic(APILocator.class)) {

            setupAppsAPIMock(apiLocator);
            setupCDNSecrets();
            when(host.getIdentifier()).thenReturn(TEST_HOST_IDENTIFIER);

            try (MockedConstruction<CircuitBreakerUrlBuilder> ignoredUrlBuilder =
                    mockConstruction(CircuitBreakerUrlBuilder.class,
                         (urlBuilder, context) ->
                             setCircuitBreakerUrlBuilderMock(urlBuilder))) {

                final String statsResponse = Files.readString(Paths.get(
                        "src/test/resources/test-stats-response.json"),
                        StandardCharsets.UTF_8);
                final JSONObject statsPayload = new JSONObject(statsResponse);
                statsPayload.put("TotalBandwidthUsed", 1);
                final CircuitBreakerUrl.Response<String> response = okResponse();
                when(response.getResponse()).thenReturn(statsPayload.toString());
                when(circuitBreakerUrl.doResponse()).thenReturn(response);

                final DotCDNAPI dotCDNAPI = DotCDNAPI.api(host);
                final DotCDNStats dotCDNStats = dotCDNAPI.getStats("2023-10-01", "2023-10-02");
                assertNotNull(dotCDNStats);
                assertEquals("1.00 B", dotCDNStats.getBandwidthPretty());

                statsPayload.put("GeoTrafficDistribution", JSONObject.NULL);
                when(response.getResponse()).thenReturn(statsPayload.toString());
                assertTrue(dotCDNAPI.getStats("2023-10-01", "2023-10-02")
                        .getGeographicDistribution().isEmpty());
            }
        }
    }

    @Test
    void test_statsRejectsHttpError()
            throws DotDataException, DotSecurityException, IOException {

        try (MockedStatic<APILocator> apiLocator = mockStatic(APILocator.class)) {

            setupAppsAPIMock(apiLocator);
            setupCDNSecrets();
            when(host.getIdentifier()).thenReturn(TEST_HOST_IDENTIFIER);

            try (MockedConstruction<CircuitBreakerUrlBuilder> ignoredUrlBuilder =
                    mockConstruction(CircuitBreakerUrlBuilder.class,
                        (urlBuilder, context) ->
                            setCircuitBreakerUrlBuilderMock(urlBuilder))) {

                final CircuitBreakerUrl.Response<String> response = okResponse();
                when(response.getStatusCode()).thenReturn(Response.Status.FORBIDDEN.getStatusCode());
                when(response.getResponse()).thenReturn("{\"Message\":\"Forbidden\"}");
                when(circuitBreakerUrl.doResponse()).thenReturn(response);
                final DotCDNAPI dotCDNAPI = DotCDNAPI.api(host);

                assertThrows(BadRequestException.class, () ->
                        dotCDNAPI.getStats("2023-10-01", "2023-10-02")
                );
            }
        }
    }

    @Test
    void test_statsRejectsNoResponse()
            throws DotDataException, DotSecurityException, IOException {

        try (MockedStatic<APILocator> apiLocator = mockStatic(APILocator.class)) {

            setupAppsAPIMock(apiLocator);
            setupCDNSecrets();
            when(host.getIdentifier()).thenReturn(TEST_HOST_IDENTIFIER);

            try (MockedConstruction<CircuitBreakerUrlBuilder> ignoredUrlBuilder =
                         mockConstruction(CircuitBreakerUrlBuilder.class,
                                 (urlBuilder, context) ->
                                         setCircuitBreakerUrlBuilderMock(urlBuilder))) {

                when(circuitBreakerUrl.doResponse()).thenReturn(null);
                final DotCDNAPI dotCDNAPI = DotCDNAPI.api(host);

                assertThrows(BadRequestException.class, () ->
                        dotCDNAPI.getStats("2023-10-01", "2023-10-02")
                );
            }
        }
    }

    @Test
    void test_invalidate_Should_Return_True_For_Valid_Urls()
            throws DotDataException, DotSecurityException, IOException {
        try (MockedStatic<APILocator> apiLocator = mockStatic(APILocator.class)) {

            setupAppsAPIMock(apiLocator);
            setupCDNSecrets();
            when(host.getIdentifier()).thenReturn(TEST_HOST_IDENTIFIER);

            @SuppressWarnings("unchecked")
            final CircuitBreakerUrl.Response<String> mockResponse =
                    org.mockito.Mockito.mock(CircuitBreakerUrl.Response.class);
            when(mockResponse.getStatusCode()).thenReturn(200);
            when(mockResponse.getResponse()).thenReturn("");

            try (MockedConstruction<CircuitBreakerUrlBuilder> ignoredUrlBuilder =
                mockConstruction(CircuitBreakerUrlBuilder.class,
                    (urlBuilder, context) ->
                        setCircuitBreakerUrlBuilderMock(urlBuilder))) {

                when(circuitBreakerUrl.doResponse()).thenReturn(mockResponse);

                final DotCDNAPI dotCDNAPI = DotCDNAPI.api(host);
                final boolean result = dotCDNAPI.invalidate(List.of(
                        "demo.dotcms.com/page1", "demo.dotcms.com/page2"));

                assertTrue(result);
            }
        }
    }

    @Test
    void test_invalidate_Should_Return_False_For_Bad_Request_Response()
            throws DotDataException, DotSecurityException, IOException {
        try (MockedStatic<APILocator> apiLocator = mockStatic(APILocator.class)) {

            setupAppsAPIMock(apiLocator);
            setupCDNSecrets();
            when(host.getIdentifier()).thenReturn(TEST_HOST_IDENTIFIER);

            @SuppressWarnings("unchecked")
            final CircuitBreakerUrl.Response<String> mockResponse =
                    org.mockito.Mockito.mock(CircuitBreakerUrl.Response.class);
            when(mockResponse.getStatusCode()).thenReturn(400);
            when(mockResponse.getResponse()).thenReturn("Bad Request");

            try (MockedConstruction<CircuitBreakerUrlBuilder> ignoredUrlBuilder =
                    mockConstruction(CircuitBreakerUrlBuilder.class,
                        (urlBuilder, context) ->
                            setCircuitBreakerUrlBuilderMock(urlBuilder))) {

                when(circuitBreakerUrl.doResponse()).thenReturn(mockResponse);

                final DotCDNAPI dotCDNAPI = DotCDNAPI.api(host);
                final boolean result = dotCDNAPI.invalidate(List.of(
                        "demo.dotcms.com/invalid-url-1"
                ));

                assertFalse(result);
            }
        }
    }

    /**
     * A URL that only starts with the CDN domain as a string, like demo.dotcms.com.example.net, is
     * a different host. It must never be sent upstream as if it were on the CDN. With a scheme it
     * is skipped and counted as a failure. Without one it is indistinguishable from a relative
     * path, so it is purged as a path under the CDN domain, never as a URL on the other host.
     */
    @Test
    void test_invalidate_Should_Not_Purge_Urls_On_Another_Host_That_Start_With_The_Cdn_Domain()
            throws DotDataException, DotSecurityException, IOException {
        try (MockedStatic<APILocator> apiLocator = mockStatic(APILocator.class)) {

            setupAppsAPIMock(apiLocator);
            setupCDNSecrets();
            when(host.getIdentifier()).thenReturn(TEST_HOST_IDENTIFIER);

            final List<String> sentUrls = new ArrayList<>();
            try (MockedConstruction<CircuitBreakerUrlBuilder> ignoredUrlBuilder =
                    mockConstruction(CircuitBreakerUrlBuilder.class,
                        (urlBuilder, context) ->
                            setCircuitBreakerUrlBuilderMock(urlBuilder, sentUrls))) {

                final CircuitBreakerUrl.Response<String> okResponse = okResponse();
                when(circuitBreakerUrl.doResponse()).thenReturn(okResponse);

                final boolean schemeResult = DotCDNAPI.api(host).invalidate(List.of(
                        "https://demo.dotcms.com.example.net/x"));

                assertFalse(schemeResult, "a URL on another host counts as a failed purge");
                assertTrue(sentUrls.isEmpty(),
                        "nothing should have reached the CDN API, but sent: " + sentUrls);

                DotCDNAPI.api(host).invalidate(List.of("demo.dotcms.com.example.net/x"));

                assertEquals(List.of("https://demo.dotcms.com/demo.dotcms.com.example.net/x"),
                        purgedUrls(sentUrls));
            }
        }
    }

    /**
     * Every way of naming a file on the CDN domain, as a path, a bare path, the domain with or
     * without a scheme, ends up as a purge of that file on the configured domain.
     */
    @Test
    void test_invalidate_Should_Purge_Every_Form_Of_A_Url_On_The_Cdn_Domain()
            throws DotDataException, DotSecurityException, IOException {
        try (MockedStatic<APILocator> apiLocator = mockStatic(APILocator.class)) {

            setupAppsAPIMock(apiLocator);
            setupCDNSecrets();
            when(host.getIdentifier()).thenReturn(TEST_HOST_IDENTIFIER);

            final List<String> sentUrls = new ArrayList<>();
            try (MockedConstruction<CircuitBreakerUrlBuilder> ignoredUrlBuilder =
                    mockConstruction(CircuitBreakerUrlBuilder.class,
                        (urlBuilder, context) ->
                            setCircuitBreakerUrlBuilderMock(urlBuilder, sentUrls))) {

                final CircuitBreakerUrl.Response<String> okResponse = okResponse();
                when(circuitBreakerUrl.doResponse()).thenReturn(okResponse);

                final boolean result = DotCDNAPI.api(host).invalidate(List.of(
                        "/page1",
                        "demo.dotcms.com/page2",
                        "https://demo.dotcms.com/page3?x=1",
                        "page4"));

                assertTrue(result);
                assertEquals(List.of(
                        "https://demo.dotcms.com/page1",
                        "https://demo.dotcms.com/page2",
                        "https://demo.dotcms.com/page3?x=1",
                        "https://demo.dotcms.com/page4"), purgedUrls(sentUrls));
            }
        }
    }

    /**
     * The CDN domain can be configured with or without a scheme and with a trailing slash, and a
     * path can come with or without its leading slash. Every combination must give one well-formed
     * URL: a scheme, then exactly one slash between the domain and the path.
     */
    @Test
    void test_invalidate_Should_Build_One_Well_Formed_Url_For_Every_Domain_And_Path_Form()
            throws DotDataException, DotSecurityException {
        final String prefix = "https://demo.dotcms.com/assets";
        assertEquals(List.of(prefix), purgedUrlsFor(prefix, prefix));
        assertEquals(List.of(prefix + "?v=1"), purgedUrlsFor(prefix, prefix + "?v=1"));
        assertEquals(List.of(prefix + "/"), purgedUrlsFor(prefix, prefix + "/"));

        for (final String domain : List.of("demo.dotcms.com", "demo.dotcms.com/",
                "https://demo.dotcms.com", "https://demo.dotcms.com/", "http://demo.dotcms.com//")) {
            for (final String path : List.of("/page", "page")) {
                final String expected = (domain.startsWith("http://") ? "http" : "https")
                        + "://demo.dotcms.com/page";
                assertEquals(List.of(expected), purgedUrlsFor(domain, path),
                        "domain '" + domain + "', path '" + path + "'");
            }
        }
    }

    @Test
    void test_baseUrl_Should_Add_A_Scheme_And_Drop_Trailing_Slashes() {
        assertEquals("https://cdn.example.com", DotCDNAPI.baseUrl("cdn.example.com"));
        assertEquals("https://cdn.example.com", DotCDNAPI.baseUrl("cdn.example.com/"));
        assertEquals("https://cdn.example.com", DotCDNAPI.baseUrl(" https://cdn.example.com// "));
        assertEquals("http://cdn.example.com", DotCDNAPI.baseUrl("http://cdn.example.com"));
        assertEquals("https://cdn.example.com/prefix", DotCDNAPI.baseUrl("cdn.example.com/prefix/"));
    }

    /**
     * When the lookup of the pages that show a contentlet fails, those pages stay cached. The
     * contentlet's own URLs are still purged, but the result must say the purge was incomplete
     * instead of reporting success.
     */
    @Test
    void test_invalidateContentlet_Should_Return_False_When_The_Related_Pages_Lookup_Fails()
            throws DotDataException, DotSecurityException {
        try (MockedStatic<APILocator> apiLocator = mockStatic(APILocator.class)) {

            setupAppsAPIMock(apiLocator);
            setupCDNSecrets();
            when(host.getIdentifier()).thenReturn(TEST_HOST_IDENTIFIER);
            final MultiTreeAPI multiTreeAPI = org.mockito.Mockito.mock(MultiTreeAPI.class);
            apiLocator.when(APILocator::getMultiTreeAPI).thenReturn(multiTreeAPI);
            when(multiTreeAPI.getMultiTreesByChild(anyString()))
                    .thenThrow(new DotDataException("database unavailable"));
            final Contentlet contentlet = org.mockito.Mockito.mock(Contentlet.class);
            when(contentlet.getIdentifier()).thenReturn("content-id");
            when(contentlet.isHTMLPage()).thenReturn(false);

            try (MockedConstruction<CircuitBreakerUrlBuilder> ignoredUrlBuilder =
                    mockConstruction(CircuitBreakerUrlBuilder.class,
                        (urlBuilder, context) -> setCircuitBreakerUrlBuilderMock(urlBuilder))) {
                final CircuitBreakerUrl.Response<String> okResponse = okResponse();
                when(circuitBreakerUrl.doResponse()).thenReturn(okResponse);
                final DotCDNAPI dotCDNAPI = DotCDNAPI.api(host);

                assertFalse(dotCDNAPI.invalidateContentlet(contentlet));
                assertFalse(dotCDNAPI.invalidateRelatedPages(contentlet, List.of()));
            }
        }
    }

    /** The same for a page whose content lookup fails: the page's content stays cached. */
    @Test
    void test_invalidateContentlet_Should_Return_False_When_The_Page_Content_Lookup_Fails()
            throws DotDataException, DotSecurityException {
        try (MockedStatic<APILocator> apiLocator = mockStatic(APILocator.class)) {

            setupAppsAPIMock(apiLocator);
            setupCDNSecrets();
            when(host.getIdentifier()).thenReturn(TEST_HOST_IDENTIFIER);
            final MultiTreeAPI multiTreeAPI = org.mockito.Mockito.mock(MultiTreeAPI.class);
            apiLocator.when(APILocator::getMultiTreeAPI).thenReturn(multiTreeAPI);
            when(multiTreeAPI.getMultiTreesByPage(anyString()))
                    .thenThrow(new DotDataException("database unavailable"));
            final Contentlet page = org.mockito.Mockito.mock(Contentlet.class);
            when(page.getIdentifier()).thenReturn("page-id");
            when(page.isHTMLPage()).thenReturn(true);

            try (MockedConstruction<CircuitBreakerUrlBuilder> ignoredUrlBuilder =
                    mockConstruction(CircuitBreakerUrlBuilder.class,
                        (urlBuilder, context) -> setCircuitBreakerUrlBuilderMock(urlBuilder))) {
                final CircuitBreakerUrl.Response<String> okResponse = okResponse();
                when(circuitBreakerUrl.doResponse()).thenReturn(okResponse);

                assertFalse(DotCDNAPI.api(host).invalidateContentlet(page));
            }
        }
    }

    /** A failed lookup must not discard earlier targets or skip later ones. */
    @Test
    void keepsResolvedPages() throws Exception {
        try (var locator = mockStatic(APILocator.class);
                var requests = mockConstruction(CircuitBreakerUrlBuilder.class,
                        (builder, context) -> setCircuitBreakerUrlBuilderMock(builder))) {
            setupAppsAPIMock(locator);
            setupCDNSecrets();
            when(host.getIdentifier()).thenReturn(TEST_HOST_IDENTIFIER);
            final var trees = org.mockito.Mockito.mock(MultiTreeAPI.class);
            final var content = org.mockito.Mockito.mock(ContentletAPI.class);
            final var identifiers = org.mockito.Mockito.mock(IdentifierAPI.class);
            final var shorties = org.mockito.Mockito.mock(ShortyIdAPI.class);
            locator.when(APILocator::getIdentifierAPI).thenReturn(identifiers);
            locator.when(APILocator::getShortyAPI).thenReturn(shorties);
            when(shorties.shortify(anyString())).thenReturn("short-id");
            locator.when(APILocator::getMultiTreeAPI).thenReturn(trees);
            locator.when(APILocator::getContentletAPI).thenReturn(content);
            final var item = org.mockito.Mockito.mock(Contentlet.class);
            when(item.getIdentifier()).thenReturn("item");
            when(trees.getMultiTreesByChild("item")).thenReturn(List.of(
                    new MultiTree("first", "container", "item"),
                    new MultiTree("missing", "container", "item"),
                    new MultiTree("last", "container", "item")));
            when(content.findContentletByIdentifierAnyLanguage("missing"))
                    .thenThrow(new DotDataException("lookup failed"));
            for (final String id : List.of("first", "last")) {
                final var page = org.mockito.Mockito.mock(Contentlet.class);
                when(page.getIdentifier()).thenReturn(id);
                when(page.getInode()).thenReturn(id + "-inode");
                when(content.findContentletByIdentifierAnyLanguage(id)).thenReturn(page);
                final Identifier identifier = new Identifier();
                identifier.setId(id);
                identifier.setParentPath("/");
                identifier.setAssetName(id);
                when(identifiers.find(id)).thenReturn(identifier);
            }
            final var response = okResponse();
            when(circuitBreakerUrl.doResponse()).thenReturn(response);

            assertFalse(DotCDNAPI.api(host).invalidateRelatedPages(item, List.of()));
            verify(requests.constructed().get(0)).setRawData("{\"CacheTag\":\"first\"}");
            verify(requests.constructed().get(1)).setRawData("{\"CacheTag\":\"last\"}");
        }
    }

    /** A valid identifier permits purging; an empty lookup must report incomplete invalidation. */
    @Test
    void test_requiresValidIdentifier()
            throws DotDataException, DotSecurityException {
        try (MockedStatic<APILocator> apiLocator = mockStatic(APILocator.class)) {

            setupAppsAPIMock(apiLocator);
            setupCDNSecrets();
            when(host.getIdentifier()).thenReturn(TEST_HOST_IDENTIFIER);
            final MultiTreeAPI multiTreeAPI = org.mockito.Mockito.mock(MultiTreeAPI.class);
            apiLocator.when(APILocator::getMultiTreeAPI).thenReturn(multiTreeAPI);
            when(multiTreeAPI.getMultiTreesByChild(anyString())).thenReturn(List.of());
            final Contentlet contentlet = org.mockito.Mockito.mock(Contentlet.class);
            when(contentlet.getIdentifier()).thenReturn("content-id");
            final IdentifierAPI identifierAPI = org.mockito.Mockito.mock(IdentifierAPI.class);
            final ContentletAPI contentletAPI = org.mockito.Mockito.mock(ContentletAPI.class);
            apiLocator.when(APILocator::getIdentifierAPI).thenReturn(identifierAPI);
            apiLocator.when(APILocator::getContentletAPI).thenReturn(contentletAPI);
            final Identifier identifier = new Identifier();
            identifier.setId("content-id");
            identifier.setParentPath("/");
            identifier.setAssetName("content");
            when(identifierAPI.find("content-id")).thenReturn(identifier);
            when(contentlet.getInode()).thenReturn("content-inode");
            final ShortyIdAPI shortyAPI = org.mockito.Mockito.mock(ShortyIdAPI.class);
            apiLocator.when(APILocator::getShortyAPI).thenReturn(shortyAPI);
            when(shortyAPI.shortify(anyString())).thenReturn("short-id");

            try (MockedConstruction<CircuitBreakerUrlBuilder> ignoredUrlBuilder =
                    mockConstruction(CircuitBreakerUrlBuilder.class,
                        (urlBuilder, context) -> setCircuitBreakerUrlBuilderMock(urlBuilder))) {
                final CircuitBreakerUrl.Response<String> okResponse = okResponse();
                when(circuitBreakerUrl.doResponse()).thenReturn(okResponse);

                final DotCDNAPI cdnApi = DotCDNAPI.api(host);
                assertTrue(cdnApi.invalidateContentlet(contentlet));
                verify(contentletAPI).getUrlMapForContentlet(eq(contentlet), any(), eq(true));

                when(identifierAPI.find("content-id")).thenReturn(new Identifier());
                assertFalse(cdnApi.invalidateContentlet(contentlet));
            }
        }
    }

    @Test
    void test_toCdnPath_Should_Reduce_Urls_On_A_Domain_Configured_Without_A_Scheme()
            throws DotDataException, DotSecurityException {
        try (MockedStatic<APILocator> apiLocator = mockStatic(APILocator.class)) {

            setupAppsAPIMock(apiLocator);
            setupCDNSecrets(" demo.dotcms.com/ ");
            when(host.getIdentifier()).thenReturn(TEST_HOST_IDENTIFIER);
            final DotCDNAPI dotCDNAPI = DotCDNAPI.api(host);

            assertEquals(Optional.of("/a/b"), dotCDNAPI.toCdnPath("/a/b"));
            assertEquals(Optional.of("a/b"), dotCDNAPI.toCdnPath("a/b"));
            assertEquals(Optional.of("/images/*"),
                    dotCDNAPI.toCdnPath("https://demo.dotcms.com/images/*"));
            assertEquals(Optional.of("/a?b=1"),
                    dotCDNAPI.toCdnPath("HTTP://DEMO.dotcms.com/a?b=1#fragment"));
            assertEquals(Optional.of("/"), dotCDNAPI.toCdnPath("https://demo.dotcms.com"));
            assertEquals(Optional.of("/a"), dotCDNAPI.toCdnPath("demo.dotcms.com/a"));
            assertEquals(Optional.of("/dA/x?next=http://y"),
                    dotCDNAPI.toCdnPath("/dA/x?next=http://y"));
        }
    }

    @Test
    void test_toCdnPath_Should_Reject_Urls_On_Another_Host()
            throws DotDataException, DotSecurityException {
        try (MockedStatic<APILocator> apiLocator = mockStatic(APILocator.class)) {

            setupAppsAPIMock(apiLocator);
            setupCDNSecrets("https://cdn.client.com");
            when(host.getIdentifier()).thenReturn(TEST_HOST_IDENTIFIER);
            final DotCDNAPI dotCDNAPI = DotCDNAPI.api(host);

            assertEquals(Optional.of("/x"), dotCDNAPI.toCdnPath("https://cdn.client.com/x"));
            // the CDN domain is only a text prefix of these hosts
            assertEquals(Optional.empty(), dotCDNAPI.toCdnPath("https://cdn.client.com.example.net/x"));
            assertEquals(Optional.empty(), dotCDNAPI.toCdnPath("https://cdn.client.com@evil.example/x"));
            assertEquals(Optional.empty(), dotCDNAPI.toCdnPath("https://other.example/x"));
            // not a web URL, and not a parseable one
            assertEquals(Optional.empty(), dotCDNAPI.toCdnPath("ftp://cdn.client.com/x"));
            assertEquals(Optional.empty(), dotCDNAPI.toCdnPath("https://cdn.client.com/a b"));
        }
    }

    @Test
    void test_invalidateAll_Should_Return_True_For_Success()
            throws DotDataException, DotSecurityException {
        try (MockedStatic<APILocator> apiLocator = mockStatic(APILocator.class)) {

            setupAppsAPIMock(apiLocator);
            setupCDNSecrets();
            when(host.getIdentifier()).thenReturn(TEST_HOST_IDENTIFIER);

            try (MockedStatic<RestClientBuilder> restClientBuilder = mockStatic(RestClientBuilder.class)) {

                setupRestClientMock(restClientBuilder);
                when(restResponse.getStatus()).thenReturn(Response.Status.NO_CONTENT.getStatusCode());

                final DotCDNAPI dotCDNAPI = DotCDNAPI.api(host);
                final boolean result = dotCDNAPI.invalidateAll();

                assertTrue(result);
                verify(webTarget).property(ClientProperties.CONNECT_TIMEOUT, 10_000);
                verify(webTarget).property(ClientProperties.READ_TIMEOUT, 10_000);
                verify(restClient).close();
            }
        }
    }

    @Test
    void test_invalidateAll_Should_Throw_Bad_Request_For_Invalid_Request()
            throws DotDataException, DotSecurityException {
        try (MockedStatic<APILocator> apiLocator = mockStatic(APILocator.class)) {

            setupAppsAPIMock(apiLocator);
            setupCDNSecrets();
            when(host.getIdentifier()).thenReturn(TEST_HOST_IDENTIFIER);

            try (MockedStatic<RestClientBuilder> restClientBuilder = mockStatic(RestClientBuilder.class)) {

                setupRestClientMock(restClientBuilder);
                when(restResponse.getStatus()).thenReturn(Response.Status.BAD_REQUEST.getStatusCode());

                final DotCDNAPI dotCDNAPI = DotCDNAPI.api(host);

                assertThrows(BadRequestException.class, dotCDNAPI::invalidateAll);
                verify(restClient).close();
            }
        }
    }

    private void setCircuitBreakerUrlBuilderMock(CircuitBreakerUrlBuilder urlBuilder) {
        setCircuitBreakerUrlBuilderMock(urlBuilder, new ArrayList<>());
    }

    /**
     * Same as the single-argument version, and also records every URL the code under test asks the
     * builder to call, so a test can assert on what would have gone upstream.
     */
    private void setCircuitBreakerUrlBuilderMock(CircuitBreakerUrlBuilder urlBuilder,
            List<String> sentUrls) {
        when(urlBuilder.setHeaders(anyMap())).thenReturn(urlBuilder);
        when(urlBuilder.setTimeout(anyLong())).thenReturn(urlBuilder);
        when(urlBuilder.setUrl(anyString())).thenAnswer(invocation -> {
            sentUrls.add(invocation.getArgument(0));
            return urlBuilder;
        });
        when(urlBuilder.setMethod(any())).thenReturn(urlBuilder);
        when(urlBuilder.setThrowWhenError(anyBoolean())).thenReturn(urlBuilder);
        when(urlBuilder.setRawData(anyString())).thenReturn(urlBuilder);
        when(urlBuilder.build()).thenReturn(circuitBreakerUrl);
    }

    /** A successful response from the CDN's purge endpoint. */
    private CircuitBreakerUrl.Response<String> okResponse() {
        @SuppressWarnings("unchecked")
        final CircuitBreakerUrl.Response<String> response =
                org.mockito.Mockito.mock(CircuitBreakerUrl.Response.class);
        when(response.getStatusCode()).thenReturn(200);
        when(response.getResponse()).thenReturn("");
        return response;
    }

    /** Purges one path on a CDN configured with the given domain and returns the URL sent. */
    private List<String> purgedUrlsFor(final String domain, final String path)
            throws DotDataException, DotSecurityException {
        try (MockedStatic<APILocator> apiLocator = mockStatic(APILocator.class)) {

            setupAppsAPIMock(apiLocator);
            setupCDNSecrets(domain);
            when(host.getIdentifier()).thenReturn(TEST_HOST_IDENTIFIER);

            final List<String> sentUrls = new ArrayList<>();
            try (MockedConstruction<CircuitBreakerUrlBuilder> ignoredUrlBuilder =
                    mockConstruction(CircuitBreakerUrlBuilder.class,
                        (urlBuilder, context) ->
                            setCircuitBreakerUrlBuilderMock(urlBuilder, sentUrls))) {

                final CircuitBreakerUrl.Response<String> okResponse = okResponse();
                when(circuitBreakerUrl.doResponse()).thenReturn(okResponse);

                DotCDNAPI.api(host).invalidate(List.of(path));
                return purgedUrls(sentUrls);
            }
        }
    }

    /** The URLs the CDN was asked to purge, decoded from the purge endpoint's query string. */
    private List<String> purgedUrls(final List<String> sentUrls) {
        return sentUrls.stream()
                .map(sent -> URLDecoder.decode(
                        sent.substring(sent.indexOf("url=") + "url=".length()),
                        StandardCharsets.UTF_8))
                .collect(Collectors.toList());
    }

    private void setupAppsAPIMock(final MockedStatic<APILocator> apiLocator)
            throws DotDataException, DotSecurityException {
        apiLocator.when(APILocator::getAppsAPI).thenReturn(appsAPI);
        final Optional<AppSecrets> appSecretsResult = Optional.of(appSecrets);
        when(appsAPI.getSecrets(eq(CDNConstants.DOT_CDN_APP_KEY),
                anyBoolean(), any(), any())).thenReturn(appSecretsResult);
    }

    private void setupCDNSecrets() {
        setupCDNSecrets(TEST_CDN_DOMAIN);
    }

    private void setupCDNSecrets(final String cdnDomain) {
        final Secret apiKeySecret = createSecret(TEST_API_KEY);
        final Secret cdnDomainSecret = createSecret(cdnDomain);
        final Secret zoneIdSecret = createSecret(TEST_ZONE_ID);

        when(appSecrets.getSecrets()).thenReturn(Map.of(
                CDNConstants.DOT_CDN_API_KEY, apiKeySecret,
                CDNConstants.DOT_CDN_DOMAIN, cdnDomainSecret,
                CDNConstants.DOT_CDN_ZONEID, zoneIdSecret
        ));
    }

    private Secret createSecret(String value) {
        return Secret.builder()
                .withValue(value)
                .withHidden(false)
                .withType(Type.STRING)
                .build();
    }

    private void setupRestClientMock(MockedStatic<RestClientBuilder> restClientBuilder) {
        restClientBuilder.when(RestClientBuilder::newClient).thenReturn(restClient);
        when(restClient.target(anyString())).thenReturn(webTarget);
        when(webTarget.property(anyString(), any())).thenReturn(webTarget);
        when(webTarget.request(any(MediaType.class))).thenReturn(invocationBuilder);
        when(invocationBuilder.header(anyString(), anyString())).thenReturn(invocationBuilder);
        when(invocationBuilder.post(any())).thenReturn(restResponse);
    }
}
