package com.dotcms.saml.utils;

import com.dotcms.saml.IdentityProviderConfiguration;
import com.dotcms.saml.service.impl.EndpointServiceImpl;
import com.dotmarketing.util.Config;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;

import javax.servlet.http.Cookie;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * The request-binding cookie: one per IdP configuration, bounded, expiring, single use.
 */
public class TestAuthnRequestStateCookie {

    private static final String CONFIG_ID = "48190c8c-42c4-46af-8d1a-0cd5db894797";
    private static final String SITE_ID = "8a7d5e23-da1e-420a-b4f0-471e7da8ea2d";
    private static final String SYSTEM_HOST = "SYSTEM_HOST";
    private static final String CONFIG_IDENTIFIER = "f3c2a6de-7b1e-4c55-a0d4-6e2f9b1c8a77";

    private final AtomicLong now = new AtomicLong(1_790_950_000_000L);
    private Cookie browserCookie;

    @Before
    public void setUp() {

        this.browserCookie = null;
    }

    @Test
    public void cookieIsHostPrefixedSecureAndScopedToTheIdpConfiguration() {

        final List<String> headers = new ArrayList<>();
        AuthnRequestStateCookie.remember(request(), response(headers), idp(CONFIG_ID), "_request1", this.now::get);

        final String header = headers.get(0);
        Assert.assertTrue(header, header.startsWith("__Host-dotsaml_req_" + CONFIG_ID + "="));
        for (final String attribute : new String[]{"; Path=/", "; Secure", "; HttpOnly", "; SameSite=None"}) {
            Assert.assertTrue(attribute, header.contains(attribute));
        }
        Assert.assertFalse("__Host- cookies must not have a Domain", header.contains("Domain"));
    }

    @Test
    public void requestStartedInThisBrowserIsAcceptedOnce() {

        remember("_request1");

        Assert.assertTrue(consume("_request1"));
        Assert.assertFalse("a request can only be answered once", consume("_request1"));
    }

    @Test
    public void severalTabsCanHaveOutstandingRequests() {

        remember("_tab1");
        remember("_tab2");

        Assert.assertTrue(consume("_tab1"));
        Assert.assertTrue(consume("_tab2"));
    }

    @Test
    public void onlyTheMostRecentRequestsAreKept() {

        for (int i = 1; i <= AuthnRequestStateCookie.MAX_OUTSTANDING_REQUESTS + 2; i++) {
            remember("_request" + i);
        }

        Assert.assertFalse("the oldest requests are dropped", consume("_request1"));
        Assert.assertFalse(consume("_request2"));
        Assert.assertTrue(consume("_request" + (AuthnRequestStateCookie.MAX_OUTSTANDING_REQUESTS + 2)));
        Assert.assertTrue(this.browserCookie.getValue().split("\\.").length < AuthnRequestStateCookie.MAX_OUTSTANDING_REQUESTS);
    }

    @Test
    public void expiredRequestIsRejected() {

        remember("_request1");
        this.now.addAndGet((AuthnRequestStateCookie.getMaxAgeSeconds(idp(CONFIG_ID)) + 1) * 1000L);

        Assert.assertFalse(consume("_request1"));
    }

    @Test
    public void requestForAnotherIdpConfigurationIsRejected() {

        remember("_request1");

        Assert.assertFalse(AuthnRequestStateCookie.consume(request(), response(new ArrayList<>()),
                idp("8a7d5e23-da1e-420a-b4f0-471e7da8ea2d"), "_request1", this.now::get));
    }

    @Test
    public void malformedCookieValuesAreIgnored() {

        this.browserCookie = new Cookie(AuthnRequestStateCookie.COOKIE_PREFIX + CONFIG_ID,
                "_bad id:1.<script>:2._request1:notanumber");

        Assert.assertFalse(consume("_request1"));
    }

    /** C1: started on a site, answered on /dotsaml/login/{idp.config.identifier}, whose config is another host's. */
    @Test
    public void loginStartedOnASiteIsAcceptedWhenTheReturnUrlCarriesTheConfigIdentifier() {

        AuthnRequestStateCookie.remember(request(), response(new ArrayList<>()),
                idp(SITE_ID, CONFIG_IDENTIFIER), "_request1", this.now::get, () -> true);

        Assert.assertTrue(AuthnRequestStateCookie.consume(request(), response(new ArrayList<>()),
                idp(SYSTEM_HOST, CONFIG_IDENTIFIER), "_request1", this.now::get, () -> true));
    }

    /** C2: the cookie is named after the same id the assertion consumer URL ends with. */
    @Test
    public void cookieIsNamedAfterTheConfigIdentifierWhenTheReturnUrlUsesIt() {

        final List<String> headers = new ArrayList<>();
        AuthnRequestStateCookie.remember(request(), response(headers),
                idp(SITE_ID, CONFIG_IDENTIFIER), "_request1", this.now::get, () -> true);

        Assert.assertTrue(headers.get(0), headers.get(0).startsWith("__Host-dotsaml_req_" + CONFIG_IDENTIFIER + "="));
    }

    /** C3: the binding is still enforced on the config identifier path. */
    @Test
    public void responseNotStartedFromThisBrowserIsStillRejectedOnTheConfigIdentifierPath() {

        AuthnRequestStateCookie.remember(request(), response(new ArrayList<>()),
                idp(SITE_ID, CONFIG_IDENTIFIER), "_request1", this.now::get, () -> true);

        Assert.assertFalse(AuthnRequestStateCookie.consume(request(), response(new ArrayList<>()),
                idp(SYSTEM_HOST, CONFIG_IDENTIFIER), "_forged", this.now::get, () -> true));
    }

    /** C4: a request remembered for one config identifier does not answer for another. */
    @Test
    public void requestForAnotherConfigIdentifierIsRejected() {

        AuthnRequestStateCookie.remember(request(), response(new ArrayList<>()),
                idp(SITE_ID, CONFIG_IDENTIFIER), "_request1", this.now::get, () -> true);

        Assert.assertFalse(AuthnRequestStateCookie.consume(request(), response(new ArrayList<>()),
                idp(SYSTEM_HOST, "0b6b7c1e-5d0a-4a43-9f43-2c7a4f0b9d11"), "_request1", this.now::get, () -> true));
    }

    /** C5: without dotcms.saml.use.idp.config.id the name does not change, even if the property is set. */
    @Test
    public void cookieNameIsUnchangedWhenTheConfigIdentifierIsNotUsed() {

        final List<String> headers = new ArrayList<>();
        AuthnRequestStateCookie.remember(request(), response(headers),
                idp(SITE_ID, CONFIG_IDENTIFIER), "_request1", this.now::get, () -> false);

        Assert.assertTrue(headers.get(0), headers.get(0).startsWith("__Host-dotsaml_req_" + SITE_ID + "="));
    }

    /** C6: the flag alone, with no identifier configured, keeps the host id, as the assertion consumer URL does. */
    @Test
    public void cookieIsNamedAfterTheHostWhenNoConfigIdentifierIsSet() {

        final List<String> headers = new ArrayList<>();
        AuthnRequestStateCookie.remember(request(), response(headers),
                idp(SITE_ID), "_request1", this.now::get, () -> true);

        Assert.assertTrue(headers.get(0), headers.get(0).startsWith("__Host-dotsaml_req_" + SITE_ID + "="));
    }

    /** C7: a free-text identifier still gives a valid cookie name and a working login. */
    @Test
    public void configIdentifierThatIsNotACookieTokenStillWorks() {

        final String identifier = "idp.example/prod 1";
        final List<String> headers = new ArrayList<>();
        AuthnRequestStateCookie.remember(request(), response(headers),
                idp(SITE_ID, identifier), "_request1", this.now::get, () -> true);

        final String name = headers.get(0).substring(0, headers.get(0).indexOf('='));
        Assert.assertTrue(name, name.matches("__Host-dotsaml_req_[A-Za-z0-9_-]{1,128}"));
        Assert.assertTrue(AuthnRequestStateCookie.consume(request(), response(new ArrayList<>()),
                idp(SYSTEM_HOST, identifier), "_request1", this.now::get, () -> true));
    }

    /**
     * C2, end to end: through the public methods production uses (both read {@code dotcms.saml.use.idp.config.id}
     * from {@code Config}), the cookie is named with exactly the id the assertion consumer URL ends with, with the
     * flag on and off. Fails if the URL and the cookie ever compute the id separately again.
     */
    @Test
    public void cookieIsNamedWithTheIdTheAssertionConsumerUrlEndsWith() {

        final boolean previous = Config.getBooleanProperty(IdpConfigIdentifier.USE_IDP_CONFIG_ID, false);
        try {
            for (final boolean useIdpConfigId : new boolean[]{true, false}) {

                Config.setProperty(IdpConfigIdentifier.USE_IDP_CONFIG_ID, useIdpConfigId);
                final IdentityProviderConfiguration config = idp(SITE_ID, CONFIG_IDENTIFIER);
                final String acsUrl = new EndpointServiceImpl(null).getAssertionConsumerEndpoint(config);
                final String acsId = acsUrl.substring(acsUrl.lastIndexOf('/') + 1);
                Assert.assertEquals(useIdpConfigId ? CONFIG_IDENTIFIER : SITE_ID, acsId);

                final List<String> headers = new ArrayList<>();
                AuthnRequestStateCookie.remember(request(), response(headers), config, "_request1");
                Assert.assertTrue(headers.get(0), headers.get(0).startsWith(AuthnRequestStateCookie.COOKIE_PREFIX + acsId + "="));
            }
        } finally {
            Config.setProperty(IdpConfigIdentifier.USE_IDP_CONFIG_ID, previous);
        }
    }

    // ---------------------------------------------------------------------------------------------------------

    private void remember(final String requestId) {

        AuthnRequestStateCookie.remember(request(), response(new ArrayList<>()), idp(CONFIG_ID), requestId, this.now::get);
    }

    private boolean consume(final String requestId) {

        return AuthnRequestStateCookie.consume(request(), response(new ArrayList<>()), idp(CONFIG_ID), requestId, this.now::get);
    }

    /** The browser: sends back the last cookie the server set. */
    private HttpServletRequest request() {

        return (HttpServletRequest) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{HttpServletRequest.class},
                (proxy, method, args) -> "getCookies".equals(method.getName())
                        ? (null == this.browserCookie ? null : new Cookie[]{this.browserCookie}) : null);
    }

    private HttpServletResponse response(final List<String> headers) {

        return (HttpServletResponse) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{HttpServletResponse.class},
                (proxy, method, args) -> {
                    if ("addHeader".equals(method.getName()) && "Set-Cookie".equals(args[0])) {
                        final String header = (String) args[1];
                        headers.add(header);
                        final String nameValue = header.substring(0, header.indexOf(';'));
                        final String name  = nameValue.substring(0, nameValue.indexOf('='));
                        final String value = nameValue.substring(nameValue.indexOf('=') + 1);
                        this.browserCookie = header.contains("Max-Age=0") ? null : new Cookie(name, value);
                    }
                    return null;
                });
    }

    private static IdentityProviderConfiguration idp(final String id) {

        return idp(id, null);
    }

    /** A configuration built for the host {@code id}, with an optional {@code idp.config.identifier}. */
    private static IdentityProviderConfiguration idp(final String id, final String configIdentifier) {

        return (IdentityProviderConfiguration) Proxy.newProxyInstance(TestAuthnRequestStateCookie.class.getClassLoader(),
                new Class<?>[]{IdentityProviderConfiguration.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "getId":                    return id;
                        case "getIdpName":               return "Test IdP";
                        case "getSpEndpointHostname":    return "sp.example.com";
                        case "containsOptionalProperty":
                            return null != configIdentifier && "idp.config.identifier".equals(args[0]);
                        case "getOptionalProperty":
                            return "idp.config.identifier".equals(args[0]) ? configIdentifier : null;
                        default:                         return null;
                    }
                });
    }
}
