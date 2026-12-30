package com.dotcms.filters;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import javax.servlet.FilterChain;
import javax.servlet.ServletException;
import javax.servlet.ServletRequest;
import javax.servlet.ServletResponse;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import com.dotcms.mock.response.MockHttpStatusAndHeadersResponse;
import org.junit.Assert;
import org.junit.BeforeClass;
import org.junit.Test;
import com.dotcms.datagen.SiteDataGen;
import com.dotcms.mock.request.MockHttpRequestIntegrationTest;
import com.dotcms.mock.response.MockHeaderResponse;
import com.dotcms.mock.response.MockHttpCaptureResponse;
import com.dotcms.mock.response.MockHttpResponse;
import com.dotcms.mock.response.MockHttpStatusResponse;
import com.dotcms.util.FiltersUtil;
import com.dotcms.util.IntegrationTestInitService;
import com.dotcms.vanityurl.business.VanityUrlAPI;
import com.dotcms.vanityurl.cache.VanityUrlCache;
import com.dotcms.vanityurl.filters.VanityURLFilter;
import com.dotcms.vanityurl.model.CachedVanityUrl;
import com.dotmarketing.beans.Host;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.CacheLocator;
import com.dotmarketing.filters.Constants;
import com.dotmarketing.portlets.contentlet.business.ContentletAPI;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.portlets.languagesmanager.model.Language;
import com.dotcms.util.network.IPUtils;
import com.dotmarketing.util.UUIDGenerator;
import com.liferay.portal.model.User;
import com.sun.net.httpserver.HttpServer;
import com.liferay.util.FileUtil;
import org.mockito.Mockito;

public class VanityUrlFilterTest {


    private static ContentletAPI contentletAPI;
    private static VanityUrlAPI vanityUrlAPI;
    private static Host defaultHost;
    private static User user;
    private static Language defaultLanguage;
    private static VanityUrlCache cache;
    private static FiltersUtil filtersUtil;

    @BeforeClass
    public static void prepare() throws Exception {

        //Setting web app environment
        IntegrationTestInitService.getInstance().init();

        /* Default user */
        user = APILocator.systemUser();

        contentletAPI = APILocator.getContentletAPI();
        vanityUrlAPI = APILocator.getVanityUrlAPI();
        filtersUtil = FiltersUtil.getInstance();

        cache=CacheLocator.getVanityURLCache();

        /* Default variables */
        defaultHost =  new SiteDataGen().nextPersisted();
        defaultLanguage = APILocator.getLanguageAPI().getDefaultLanguage();
    }

    /**
     * Method to test: {@link VanityURLFilter#doFilter(ServletRequest, ServletResponse, FilterChain)}
     * Given Scenario: try a success 301 to the same url with / at the end
     * ExpectedResult: response code = 301 and location is the forward to
     *
     */
    @Test
    public void test_vanity_trailing_slash_301_success() throws Exception {


        String title = "VanityURL"  + System.currentTimeMillis();
        String site = defaultHost.getIdentifier();
        String uri = "/redirect-me/";
        String forwardTo = "/redirect-me";
        int action = 301;
        int order = 1;

        Contentlet contentlet1 = filtersUtil.createVanityUrl(title, defaultHost, uri,
                forwardTo, action, order, defaultLanguage.getId());
        filtersUtil.publishVanityUrl(contentlet1);

        final HttpServletRequest request = new MockHttpRequestIntegrationTest(defaultHost.getHostname(), uri).request();

        final HttpServletResponse response = new MockHttpStatusAndHeadersResponse(
                new MockHttpResponse().response()).response();

        final VanityURLFilter filter = new VanityURLFilter();

        filter.doFilter(request, response, null);

        Assert.assertEquals(301,  response.getStatus());
        Assert.assertEquals(forwardTo,  response.getHeader("Location"));
        Assert.assertNotNull(response.getHeader("X-DOT-VanityUrl"));
    }

    /**
     * Method to test: {@link VanityURLFilter#doFilter(ServletRequest, ServletResponse, FilterChain)}
     * Given Scenario: the url is the same of the forward to, so even if match the vanity does not need the redirect
     * ExpectedResult: response code = 200, the 301 is not needed
     *
     */
    @Test
    public void test_vanity_trailing_slash_200_success() throws Exception {


        String title = "VanityURL"  + System.currentTimeMillis();
        String site = defaultHost.getIdentifier();
        String uri = "/redirect-me/";
        String forwardTo = "/redirect-me";
        int action = 301;
        int order = 1;

        Contentlet contentlet1 = filtersUtil.createVanityUrl(title, defaultHost, uri,
                forwardTo, action, order, defaultLanguage.getId());
        filtersUtil.publishVanityUrl(contentlet1);

        final HttpServletRequest request = new MockHttpRequestIntegrationTest(defaultHost.getHostname(), forwardTo).request();

        final HttpServletResponse response = new MockHttpStatusAndHeadersResponse(
                new MockHttpResponse().response()).response();

        final FilterChain filterChain = Mockito.mock(FilterChain.class);

        final VanityURLFilter filter = new VanityURLFilter();

        filter.doFilter(request, response, filterChain);

        Assert.assertEquals(200,  response.getStatus());
    }

    /**
     * Method to test: {@link VanityURLFilter#doFilter(ServletRequest, ServletResponse, FilterChain)}
     * Given Scenario: a vanity URL with action 200 forwards to a full URL on another host. The
     * other host is an HTTP server this test starts on the loopback address, serving a known page,
     * so the test does not depend on any site outside this machine.
     * ExpectedResult: the filter fetches the forward URL and writes that page into the response,
     * and the local server sees exactly one request, for the forward path.
     */
    @Test
    public void test_that_vanity_url_filter_handles_proxy_requests() throws Exception {

        final String forwardPath = "/proxied-page";
        final String marker = "vanity-proxy-body-" + UUIDGenerator.generateUuid();
        final byte[] page = ("<html><body>" + marker + "</body></html>").getBytes(StandardCharsets.UTF_8);
        final List<String> receivedPaths = new CopyOnWriteArrayList<>();

        // Bound to the same literal address the vanity URL forwards to: the loopback address can resolve to IPv6
        final HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
        server.createContext("/", exchange -> {
            receivedPaths.add(exchange.getRequestURI().getPath());
            exchange.getResponseHeaders().add("Content-Type", "text/html; charset=UTF-8");
            exchange.sendResponseHeaders(200, page.length);
            try (OutputStream body = exchange.getResponseBody()) {
                body.write(page);
            }
        });
        server.start();
        // The proxy refuses loopback and private addresses by default; lift that only for this test
        IPUtils.disabledIpPrivateSubnet(true);
        try {
            final String forwardTo = "http://127.0.0.1:" + server.getAddress().getPort() + forwardPath;
            final String uri = "/testing_forward" + System.currentTimeMillis();
            final Contentlet contentlet1 = filtersUtil.createVanityUrl("VanityURL" + System.currentTimeMillis(),
                    defaultHost, uri, forwardTo, 200, 1, defaultLanguage.getId());
            filtersUtil.publishVanityUrl(contentlet1);

            final HttpServletRequest request = new MockHttpRequestIntegrationTest(defaultHost.getHostname(), uri).request();

            final File tmp = File.createTempFile("testingVanity", "test");
            tmp.deleteOnExit();

            try (OutputStream outputStream = new FileOutputStream(tmp)) {
                final HttpServletResponse response = new MockHttpCaptureResponse(
                        new MockHttpResponse().response(), outputStream).response();

                new VanityURLFilter().doFilter(request, response, null);
            }

            final String content = FileUtil.read(tmp);
            Assert.assertEquals("The local server should get exactly one request, for the forward path "
                    + forwardTo, List.of(forwardPath), receivedPaths);
            Assert.assertTrue("The response should carry the page served at " + forwardTo
                    + ", but it was: [" + content + "]", content.contains(marker));
        } finally {
            IPUtils.disabledIpPrivateSubnet(false);
            server.stop(0);
        }
    }

    /**
     * this tests that a vanity url that has been run gets added to the request attributes
     * @throws Exception
     */
    @Test
    public void test_that_vanity_url_filter_adds_vanity_as_request_attribute() throws Exception {


        String title = "VanityURL"  + System.currentTimeMillis();
        String site = defaultHost.getIdentifier();
        String uri = "/testing_request_attribute" + System.currentTimeMillis();
        String forwardTo = "https://google.com";
        int action = 200;
        int order = 1;

        Contentlet contentlet1 = filtersUtil.createVanityUrl(title, defaultHost, uri,
                forwardTo, action, order, defaultLanguage.getId());
        filtersUtil.publishVanityUrl(contentlet1);

        final HttpServletRequest request = new MockHttpRequestIntegrationTest(defaultHost.getHostname(), uri).request();

        final HttpServletResponse response = new MockHttpResponse().response();

        final VanityURLFilter filter = new VanityURLFilter();
        
        filter.doFilter(request, response, null);
        
        final CachedVanityUrl resolvedVanity = (CachedVanityUrl) request.getAttribute(Constants.VANITY_URL_OBJECT);
        assert(resolvedVanity!=null);
        
        
        assert(resolvedVanity.vanityUrlId .equals(contentlet1.getIdentifier() ));



    }
    
    
    /**
     * this tests that vanity url redirects work as expected
     * @throws Exception
     */
    @Test
    public void test_that_vanity_url_filter_handles_redirects() throws Exception {


        String title = "VanityURL"  + System.currentTimeMillis();
        String baseURI = "/testing_301" + System.currentTimeMillis();
        String vanityURIPattern = baseURI + "/(.*)";
        String forwardBaseURI = "https://dotcms.com/redirected_301";
        String forwardTo = forwardBaseURI + "/$1";
        int action = 301;
        int order = 1;

        Contentlet contentlet1 = filtersUtil.createVanityUrl(title, defaultHost, vanityURIPattern,
                forwardTo, action, order, defaultLanguage.getId());
        filtersUtil.publishVanityUrl(contentlet1);

        final String resource = "/test redirect 301".replaceAll(" ", "%20");
        final String queryWithFragment = "?param1=value 1&param2=value 2#test/fragment"
                .replaceAll(" ", "+");
        final String testURI = baseURI + resource + queryWithFragment;
        final HttpServletRequest request = new MockHttpRequestIntegrationTest(defaultHost.getHostname(), testURI).request();
        final HttpServletResponse response = new MockHttpStatusResponse(new MockHeaderResponse(new MockHttpResponse().response()).response()).response();

        VanityURLFilter filter = new VanityURLFilter();
        
        filter.doFilter(request, response, null);

        final String expectedLocation = forwardBaseURI + resource + queryWithFragment;
        Assert.assertEquals(expectedLocation, response.getHeader("Location"));
        Assert.assertEquals(301,response.getStatus());
        Assert.assertNotNull(response.getHeader("X-DOT-VanityUrl"));

    }

    /**
     * this tests that vanity urls still work after clearing the vanity url cache
     * @throws Exception
     */
    @Test
    public void test_cache_flush_does_not_break_vanities() throws Exception {


        String title = "VanityURL"  + System.currentTimeMillis();
        String site = defaultHost.getIdentifier();
        String uri = "/testing_302again" + System.currentTimeMillis();
        String forwardTo = "https://dotcms.com";
        int action = 302;
        int order = 1;

        Contentlet contentlet1 = filtersUtil.createVanityUrl(title, defaultHost, uri,
                forwardTo, action, order, defaultLanguage.getId());
        filtersUtil.publishVanityUrl(contentlet1);

        HttpServletRequest request = new MockHttpRequestIntegrationTest(defaultHost.getHostname(), uri).request();
        HttpServletResponse response = new MockHttpStatusResponse(new MockHttpResponse().response()).response();

        VanityURLFilter filter = new VanityURLFilter();
        
        filter.doFilter(request, response, null);

        assert(response.getStatus()==302);
        
        // clear cache
        CacheLocator.getVanityURLCache().clearCache();
        
        // try again
        request = new MockHttpRequestIntegrationTest(defaultHost.getHostname(), uri).request();
        response = new MockHttpStatusResponse(new MockHttpResponse().response()).response();


        filter.doFilter(request, response, null);
        assert(response.getStatus()==302);
        
        
        
        

    }

}
