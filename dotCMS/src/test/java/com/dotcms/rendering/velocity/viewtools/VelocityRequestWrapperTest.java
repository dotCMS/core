package com.dotcms.rendering.velocity.viewtools;

import com.dotcms.UnitTestBase;
import com.dotcms.auth.providers.oauth.OAuthConstants;
import com.dotmarketing.business.LoginAsSession;
import com.dotmarketing.util.Config;
import com.liferay.portal.util.CookieKeys;
import com.liferay.portal.util.WebKeys;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnitRunner;

import javax.servlet.http.Cookie;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletRequestWrapper;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.HttpSession;
import org.apache.velocity.VelocityContext;
import org.apache.velocity.context.Context;
import org.apache.velocity.tools.view.context.ChainedContext;
import org.apache.velocity.tools.view.context.ViewContext;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * Unit tests for {@link VelocityRequestWrapper} class.
 * Tests the setAttribute and removeAttribute methods with blacklisted and non-blacklisted attributes.
 */
@RunWith(MockitoJUnitRunner.class)
public class VelocityRequestWrapperTest extends UnitTestBase {

    @Mock
    private HttpServletRequest mockRequest;

    @Mock
    private HttpSession mockSession;

    private static boolean originalConfigValue;

    /**
     * Sets up the config property before class loading to ensure the attribute lists are initialized correctly.
     */
    @BeforeClass
    public static void setUpClass() {
        // Store original config value to restore after all tests
        originalConfigValue = Config.getBooleanProperty("VELOCITY_PREVENT_SETTING_USER_ID", true);
        Config.setProperty("VELOCITY_PREVENT_SETTING_USER_ID", true);
    }

    /**
     * Restores the original config value after all tests complete.
     */
    @AfterClass
    public static void tearDownClass() {
        // Restore original config value
        Config.setProperty("VELOCITY_PREVENT_SETTING_USER_ID", originalConfigValue);
    }

    /**
     * Tests that the VelocityRequestWrapper correctly prevents setting blacklisted attributes.
     * Specifically, it checks that USER_ID attributes is not set.
     */
    @Test
    public void testSetAttribute_withBlacklistedUserIdAttribute_shouldNotSetAttribute() {
        final VelocityRequestWrapper wrapper = VelocityRequestWrapper.wrapVelocityRequest(mockRequest);
        
        // When: setting a blacklisted attribute (USER_ID)
        wrapper.setAttribute(WebKeys.USER_ID, "testUserId");
        
        // Then: setAttribute should not be called on the wrapped request
        verify(mockRequest, never()).setAttribute(WebKeys.USER_ID, "testUserId");
    }

    /**
     * Tests that the VelocityRequestWrapper correctly prevents setting blacklisted attributes.
     * Specifically, it checks that USER attribute is not set.
     */
    @Test
    public void testSetAttribute_withBlacklistedUserAttribute_shouldNotSetAttribute() {
        final VelocityRequestWrapper wrapper = VelocityRequestWrapper.wrapVelocityRequest(mockRequest);
        
        // When: setting a blacklisted attribute (USER)
        wrapper.setAttribute(WebKeys.USER, "testUser");
        
        // Then: setAttribute should not be called on the wrapped request
        verify(mockRequest, never()).setAttribute(WebKeys.USER, "testUser");
    }

    /**
     * Tests that the VelocityRequestWrapper allows setting non-blacklisted attributes.
     * Specifically, it checks that a custom attribute is set correctly.
     */
    @Test
    public void testSetAttribute_withNonBlacklistedAttribute_shouldSetAttribute() {
        final VelocityRequestWrapper wrapper = VelocityRequestWrapper.wrapVelocityRequest(mockRequest);
        final String testKey = "testAttribute";
        final String testValue = "testValue";
        
        // When: setting a non-blacklisted attribute
        wrapper.setAttribute(testKey, testValue);
        
        // Then: setAttribute should be called on the wrapped request
        verify(mockRequest, times(1)).setAttribute(testKey, testValue);
    }

    /**
     * Tests that Velocity code cannot set the Login As principal on the session or the request;
     * only the Login As endpoint sets it.
     */
    @Test
    public void testSetAttribute_withLoginAsPrincipal_shouldNotSetAttribute() {
        when(mockRequest.getSession()).thenReturn(mockSession);
        final VelocityRequestWrapper wrapper = VelocityRequestWrapper.wrapVelocityRequest(mockRequest);

        wrapper.getSession().setAttribute(WebKeys.PRINCIPAL_USER_ID, "dotcms.org.1");
        wrapper.setAttribute(WebKeys.PRINCIPAL_USER_ID, "dotcms.org.1");

        verify(mockSession, never()).setAttribute(eq(WebKeys.PRINCIPAL_USER_ID), any());
        verify(mockRequest, never()).setAttribute(eq(WebKeys.PRINCIPAL_USER_ID), any());
    }

    /**
     * Tests that Velocity code cannot remove the Login As record from the session, while ordinary
     * session attributes can still be removed.
     */
    @Test
    public void testSessionRemoveAttribute_withLoginAsSession_shouldNotRemoveAttribute() {
        when(mockRequest.getSession()).thenReturn(mockSession);
        final VelocityRequestWrapper wrapper = VelocityRequestWrapper.wrapVelocityRequest(mockRequest);

        wrapper.getSession().removeAttribute(LoginAsSession.SESSION_KEY);
        wrapper.getSession().removeValue(LoginAsSession.SESSION_KEY);
        wrapper.getSession().removeAttribute("testAttribute");

        verify(mockSession, never()).removeAttribute(LoginAsSession.SESSION_KEY);
        verify(mockSession, times(1)).removeAttribute("testAttribute");
    }

    /**
     * Tests that Velocity code can still remove the session user, so a template can end a
     * visitor's session.
     */
    @Test
    public void testSessionRemoveAttribute_withUserId_shouldRemoveAttribute() {
        when(mockRequest.getSession()).thenReturn(mockSession);
        final VelocityRequestWrapper wrapper = VelocityRequestWrapper.wrapVelocityRequest(mockRequest);

        wrapper.getSession().removeAttribute(WebKeys.USER_ID);

        verify(mockSession, times(1)).removeAttribute(WebKeys.USER_ID);
    }

    /**
     * Tests that Velocity code can neither set nor remove the edit-mode and OAuth native-login
     * attributes, on the request or on the session.
     */
    @Test
    public void testSetAndRemoveAttribute_withEditModeAndNativeLogin_shouldBeIgnored() {
        when(mockRequest.getSession()).thenReturn(mockSession);
        final VelocityRequestWrapper wrapper = VelocityRequestWrapper.wrapVelocityRequest(mockRequest);

        for (final String key : List.of(WebKeys.LOGIN_TO_EDIT_MODE, OAuthConstants.SESSION_NATIVE_LOGIN)) {
            wrapper.setAttribute(key, "true");
            wrapper.removeAttribute(key);
            wrapper.getSession().setAttribute(key, "true");
            wrapper.getSession().removeAttribute(key);

            verify(mockRequest, never()).setAttribute(eq(key), any());
            verify(mockRequest, never()).removeAttribute(key);
            verify(mockSession, never()).setAttribute(eq(key), any());
            verify(mockSession, never()).removeAttribute(key);
        }
    }

    /**
     * Tests that ordinary session attributes set from Velocity still reach the session.
     */
    @Test
    public void testSessionSetAttribute_withNonBlacklistedAttribute_shouldSetAttribute() {
        when(mockRequest.getSession()).thenReturn(mockSession);
        final VelocityRequestWrapper wrapper = VelocityRequestWrapper.wrapVelocityRequest(mockRequest);

        wrapper.getSession().setAttribute("testAttribute", "testValue");

        verify(mockSession, times(1)).setAttribute("testAttribute", "testValue");
    }

    /**
     * Tests that the VelocityRequestWrapper correctly prevents removing blacklisted attributes.
     * Specifically, it checks that USER_ID attribute is not removed.
     */
    @Test
    public void testRemoveAttribute_withBlacklistedUserIdAttribute_shouldNotRemoveAttribute() {
        final VelocityRequestWrapper wrapper = VelocityRequestWrapper.wrapVelocityRequest(mockRequest);
        
        // When: removing a blacklisted attribute (USER_ID)
        wrapper.removeAttribute(WebKeys.USER_ID);
        
        // Then: removeAttribute should not be called on the wrapped request
        verify(mockRequest, never()).removeAttribute(WebKeys.USER_ID);
    }

    /**
     * Tests that the VelocityRequestWrapper correctly prevents removing blacklisted attributes.
     * Specifically, it checks that USER attribute is not removed.
     */
    @Test
    public void testRemoveAttribute_withBlacklistedUserAttribute_shouldNotRemoveAttribute() {
        final VelocityRequestWrapper wrapper = VelocityRequestWrapper.wrapVelocityRequest(mockRequest);
        
        // When: removing a blacklisted attribute (USER)
        wrapper.removeAttribute(WebKeys.USER);
        
        // Then: removeAttribute should not be called on the wrapped request
        verify(mockRequest, never()).removeAttribute(WebKeys.USER);
    }

    /**
     * Tests that the VelocityRequestWrapper allows removing non-blacklisted attributes.
     * Specifically, it checks that a custom attribute is removed correctly.
     */
    @Test
    public void testRemoveAttribute_withNonBlacklistedAttribute_shouldRemoveAttribute() {
        final VelocityRequestWrapper wrapper = VelocityRequestWrapper.wrapVelocityRequest(mockRequest);
        final String testKey = "testAttribute";
        
        // When: removing a non-blacklisted attribute
        wrapper.removeAttribute(testKey);
        
        // Then: removeAttribute should be called on the wrapped request
        verify(mockRequest, times(1)).removeAttribute(testKey);
    }

    private static Cookie cookie(final String name) {
        return new Cookie(name, name + "-value");
    }

    /**
     * Template code gets no value for the Cookie header, whatever case it asks in.
     */
    @Test
    public void templateRequest_hidesCookieHeader() {
        lenient().when(mockRequest.getHeader(anyString())).thenReturn("JSESSIONID=abc");
        final HttpServletRequest template = VelocityRequestWrapper.forTemplates(mockRequest);

        assertNull(template.getHeader("Cookie"));
        assertNull(template.getHeader("cookie"));
        assertNull(template.getHeader("COOKIE"));
    }

    /**
     * Template code gets no value for the Authorization and Proxy-Authorization headers.
     */
    @Test
    public void templateRequest_hidesAuthHeaders() {
        lenient().when(mockRequest.getHeader(anyString())).thenReturn("Bearer abc");
        final HttpServletRequest template = VelocityRequestWrapper.forTemplates(mockRequest);

        assertNull(template.getHeader("Authorization"));
        assertNull(template.getHeader("authorization"));
        assertNull(template.getHeader("Proxy-Authorization"));
    }

    /**
     * Other headers keep the values the client sent.
     */
    @Test
    public void templateRequest_keepsOtherHeaders() {
        when(mockRequest.getHeader("Referer")).thenReturn("https://example.com/from");
        when(mockRequest.getHeader("User-Agent")).thenReturn("agent/1.0");
        final HttpServletRequest template = VelocityRequestWrapper.forTemplates(mockRequest);

        assertEquals("https://example.com/from", template.getHeader("Referer"));
        assertEquals("agent/1.0", template.getHeader("User-Agent"));
    }

    /**
     * The hidden headers are absent from the header enumerations as well.
     */
    @Test
    public void templateRequest_hidesHeaderFromEnumerations() {
        lenient().when(mockRequest.getHeaders(anyString()))
                .thenAnswer(invocation -> Collections.enumeration(List.of("value")));
        when(mockRequest.getHeaderNames()).thenReturn(Collections.enumeration(
                List.of("Cookie", "Authorization", "proxy-authorization", "Accept", "Referer")));
        final HttpServletRequest template = VelocityRequestWrapper.forTemplates(mockRequest);

        assertFalse(template.getHeaders("Cookie").hasMoreElements());
        assertFalse(template.getHeaders("AUTHORIZATION").hasMoreElements());
        assertEquals(List.of("value"), Collections.list(template.getHeaders("Accept")));
        assertEquals(List.of("Accept", "Referer"), Collections.list(template.getHeaderNames()));
    }

    /**
     * The session cookie and the token cookies are left out; other cookies stay, in order.
     */
    @Test
    public void templateRequest_dropsSessionAndTokenCookies() {
        when(mockRequest.getCookies()).thenReturn(new Cookie[] {
                cookie("JSESSIONID"), cookie("theme"), cookie(CookieKeys.JWT_ACCESS_TOKEN),
                cookie(OAuthConstants.COOKIE_ACCESS_TOKEN), cookie(CookieKeys.ID),
                cookie(CookieKeys.LOGIN), cookie(CookieKeys.PASSWORD), cookie("consent")});
        final HttpServletRequest template = VelocityRequestWrapper.forTemplates(mockRequest);

        final Cookie[] cookies = template.getCookies();
        assertEquals(2, cookies.length);
        assertEquals("theme", cookies[0].getName());
        assertEquals("consent", cookies[1].getName());
    }

    /**
     * A request with no cookies still answers null.
     */
    @Test
    public void templateRequest_noCookies_staysNull() {
        when(mockRequest.getCookies()).thenReturn(null);

        assertNull(VelocityRequestWrapper.forTemplates(mockRequest).getCookies());
    }

    /**
     * The requested session id is not given out, and the session id cannot be changed from
     * template code.
     */
    @Test
    public void templateRequest_hidesSessionIds() {
        lenient().when(mockRequest.getRequestedSessionId()).thenReturn("abc");
        lenient().when(mockRequest.changeSessionId()).thenReturn("def");
        final HttpServletRequest template = VelocityRequestWrapper.forTemplates(mockRequest);

        assertNull(template.getRequestedSessionId());
        assertNull(template.changeSessionId());
        verify(mockRequest, never()).changeSessionId();
    }

    /**
     * Java code given the request template code holds still unwraps it to the container's
     * request (template code is refused the unwrap by the Velocity introspector).
     */
    @Test
    public void javaCode_unwrapsTemplateRequestToContainerRequest() {
        final HttpServletRequestWrapper template =
                (HttpServletRequestWrapper) VelocityRequestWrapper.forTemplates(mockRequest);

        assertSame(mockRequest, template.getRequest());
        assertTrue(template.isWrapperFor(mockRequest));
    }

    /**
     * The request template code holds reports the URI being rendered and the custom User-Agent
     * that the Java side set.
     */
    @Test
    public void templateRequest_reportsJavaSideUriAndUserAgent() {
        final VelocityRequestWrapper javaSide = VelocityRequestWrapper.wrapVelocityRequest(mockRequest);
        javaSide.setRequestUri("/rendered-page");
        javaSide.setCustomUserAgentHeader("custom-agent");
        final HttpServletRequest template = VelocityRequestWrapper.forTemplates(javaSide);

        assertEquals("/rendered-page", template.getRequestURI());
        assertEquals("custom-agent", template.getHeader("User-Agent"));
        assertSame(javaSide, VelocityCredentials.javaSide(template));
    }

    /**
     * The hidden headers give no value through the typed header methods either.
     */
    @Test
    public void templateRequest_typedHeadersHideTokenHeaders() {
        lenient().when(mockRequest.getIntHeader(anyString())).thenReturn(42);
        lenient().when(mockRequest.getDateHeader(anyString())).thenReturn(1000L);
        final HttpServletRequest template = VelocityRequestWrapper.forTemplates(mockRequest);

        assertEquals(-1, template.getIntHeader("Authorization"));
        assertEquals(-1L, template.getDateHeader("cookie"));
        assertEquals(42, template.getIntHeader("Max-Forwards"));
        assertEquals(1000L, template.getDateHeader("If-Modified-Since"));
    }

    /**
     * The session template code gets does not give out the sign-in token attributes, and keeps
     * the others.
     */
    @Test
    public void templateSession_hidesSignInTokenAttributes() {
        when(mockRequest.getSession()).thenReturn(mockSession);
        lenient().when(mockSession.getAttribute(anyString())).thenReturn("token-value");
        lenient().when(mockSession.getValue(anyString())).thenReturn("token-value");
        final HttpSession session = VelocityRequestWrapper.forTemplates(mockRequest).getSession();

        for (final String name : List.of(OAuthConstants.SESSION_ACCESS_TOKEN, OAuthConstants.SESSION_ID_TOKEN,
                OAuthConstants.SESSION_STATE, OAuthConstants.SESSION_NONCE, OAuthConstants.SESSION_CODE_VERIFIER)) {
            assertNull(name, session.getAttribute(name));
            assertNull(name, session.getValue(name));
        }
        assertFalse(VelocityCredentials.isHiddenSessionAttribute(null));
        assertEquals("token-value", session.getAttribute("lang"));
    }

    /**
     * Template code cannot start asynchronous processing on the request.
     */
    @Test
    public void templateRequest_refusesAsync() {
        final HttpServletRequest template = VelocityRequestWrapper.forTemplates(mockRequest);

        assertThrows(IllegalStateException.class, template::startAsync);
        assertThrows(IllegalStateException.class, template::getAsyncContext);
        verify(mockRequest, never()).startAsync();
    }

    /**
     * The session template code gets has an empty id and no id in its text, and keeps its
     * attributes.
     */
    @Test
    public void templateSession_hidesIdKeepsAttributes() {
        lenient().when(mockRequest.getSession()).thenReturn(mockSession);
        lenient().when(mockRequest.getSession(anyBoolean())).thenReturn(mockSession);
        lenient().when(mockSession.getId()).thenReturn("ABC123SESSION");
        lenient().when(mockSession.toString()).thenReturn("Session[ABC123SESSION]");
        when(mockSession.getAttribute("lang")).thenReturn("en");
        final HttpServletRequest template = VelocityRequestWrapper.forTemplates(mockRequest);

        final HttpSession session = template.getSession();
        assertEquals("", session.getId());
        assertFalse(session.toString().contains("ABC123SESSION"));
        assertEquals("en", session.getAttribute("lang"));
        assertEquals("", template.getSession(false).getId());
    }

    /**
     * The request the Java side of the render works with keeps its headers, cookies and session
     * id.
     */
    @Test
    public void javaSideRequest_keepsHeadersAndSessionId() {
        when(mockRequest.getHeader("Cookie")).thenReturn("JSESSIONID=abc");
        when(mockRequest.getHeader("Authorization")).thenReturn("Bearer abc");
        when(mockRequest.getCookies()).thenReturn(new Cookie[] {cookie("JSESSIONID")});
        when(mockRequest.getSession()).thenReturn(mockSession);
        when(mockSession.getId()).thenReturn("ABC123SESSION");
        final VelocityRequestWrapper wrapper = VelocityRequestWrapper.wrapVelocityRequest(mockRequest);

        assertEquals("JSESSIONID=abc", wrapper.getHeader("Cookie"));
        assertEquals("Bearer abc", wrapper.getHeader("Authorization"));
        assertEquals(1, wrapper.getCookies().length);
        assertEquals("ABC123SESSION", wrapper.getSession().getId());
    }

    /**
     * The attributes template code may not set stay refused on the request it gets.
     */
    @Test
    public void templateRequest_stillRefusesUserAttributes() {
        final HttpServletRequest template = VelocityRequestWrapper.forTemplates(mockRequest);

        template.setAttribute(WebKeys.USER_ID, "someone");

        verify(mockRequest, never()).setAttribute(eq(WebKeys.USER_ID), any());
    }

    /**
     * Java code given the request template code holds finds the full request behind it; any
     * other request is answered as is.
     */
    @Test
    public void javaSide_returnsRequestBehindTemplateMode() {
        when(mockRequest.getHeader("Authorization")).thenReturn("Bearer abc");
        final HttpServletRequest template = VelocityRequestWrapper.forTemplates(mockRequest);

        assertEquals("Bearer abc", VelocityCredentials.javaSide(template).getHeader("Authorization"));
        assertSame(mockRequest, VelocityCredentials.javaSide(mockRequest));
    }

    /**
     * A request, session or Velocity context that Java code stored as a request attribute comes
     * back to template code in the form template code gets.
     */
    @Test
    public void templateRequest_attributesHoldNoFullRequestOrContext() {
        final HttpServletRequest stored = mock(HttpServletRequest.class);
        lenient().when(stored.getHeader("Cookie")).thenReturn("JSESSIONID=abc");
        final ChainedContext storedContext = new ChainedContext(new VelocityContext(), null, stored,
                mock(HttpServletResponse.class));
        when(mockRequest.getAttribute("velocityContext")).thenReturn(storedContext);
        when(mockRequest.getAttribute("storedRequest")).thenReturn(stored);
        when(mockRequest.getAttribute("plain")).thenReturn("value");
        final HttpServletRequest template = VelocityRequestWrapper.forTemplates(mockRequest);

        final Object context = template.getAttribute("velocityContext");
        assertFalse(context instanceof ViewContext);
        assertNull(((HttpServletRequest) ((Context) context).get(ViewContext.REQUEST)).getHeader("Cookie"));
        assertNull(((HttpServletRequest) template.getAttribute("storedRequest")).getHeader("Cookie"));
        assertEquals("value", template.getAttribute("plain"));
        assertSame(storedContext, VelocityRequestWrapper.wrapVelocityRequest(mockRequest).getAttribute("velocityContext"));
    }

    /**
     * The URI template code gets carries no session id path parameter; the Java side keeps it.
     */
    @Test
    public void templateRequest_uriHasNoSessionIdParameter() {
        when(mockRequest.getRequestURI()).thenReturn("/about-us;jsessionid=ABC123/index");

        when(mockRequest.getAttribute("javax.servlet.forward.request_uri")).thenReturn("/about-us;jsessionid=ABC123");
        when(mockRequest.getAttribute("javax.servlet.include.request_uri")).thenReturn("/inc;JSESSIONID=ABC123");
        when(mockRequest.getAttribute("other.uri")).thenReturn("/x;jsessionid=kept");

        final HttpServletRequest template = VelocityRequestWrapper.forTemplates(mockRequest);
        assertEquals("/about-us/index", template.getRequestURI());
        assertEquals("/about-us", template.getAttribute("javax.servlet.forward.request_uri"));
        assertEquals("/inc", template.getAttribute("javax.servlet.include.request_uri"));
        assertEquals("/x;jsessionid=kept", template.getAttribute("other.uri"));
        assertEquals("/about-us;jsessionid=ABC123/index",
                VelocityRequestWrapper.wrapVelocityRequest(mockRequest).getRequestURI());
    }

    /**
     * A response or session stored as an attribute comes back to template code in the form
     * template code gets; a session already in that form comes back as it is, and other values
     * are left alone.
     */
    @Test
    public void forTemplates_givesResponsesAndSessionsInTemplateForm() {
        final HttpServletResponse response = mock(HttpServletResponse.class);
        lenient().when(response.getHeader("Set-Cookie")).thenReturn("JSESSIONID=abc");
        final HttpSession rawSession = mock(HttpSession.class);
        lenient().when(rawSession.getId()).thenReturn("ABC123SESSION");
        final HttpSession templateSession = new VelocitySessionWrapper(rawSession, null, true);

        assertNull(((HttpServletResponse) VelocityCredentials.forTemplates(response)).getHeader("Set-Cookie"));
        assertEquals("", ((HttpSession) VelocityCredentials.forTemplates(rawSession)).getId());
        assertSame(templateSession, VelocityCredentials.forTemplates(templateSession));
        assertEquals("", ((HttpSession) VelocityCredentials.forTemplates(
                new VelocitySessionWrapper(rawSession, null))).getId());
        assertEquals("value", VelocityCredentials.forTemplates("value"));
        assertNull(VelocityCredentials.forTemplates(null));
    }

    /**
     * A request stored as a session attribute comes back to template code in the form template
     * code gets.
     */
    @Test
    public void templateSession_attributesHoldNoFullRequest() {
        final HttpServletRequest stored = mock(HttpServletRequest.class);
        lenient().when(stored.getHeader("Authorization")).thenReturn("Bearer abc");
        when(mockRequest.getSession()).thenReturn(mockSession);
        when(mockSession.getAttribute("storedRequest")).thenReturn(stored);

        final HttpSession session = VelocityRequestWrapper.forTemplates(mockRequest).getSession();

        assertNull(((HttpServletRequest) session.getAttribute("storedRequest")).getHeader("Authorization"));
    }

    /**
     * The URI and the custom User-Agent set through the request template code holds are set on
     * the Java side's request, as they were when both were one object.
     */
    @Test
    public void templateRequest_settersReachJavaSide() {
        final VelocityRequestWrapper javaSide = VelocityRequestWrapper.wrapVelocityRequest(mockRequest);
        final VelocityRequestWrapper template = VelocityRequestWrapper.forTemplates(javaSide);

        template.setRequestUri("/from-template");
        template.setCustomUserAgentHeader("template-agent");

        assertEquals("/from-template", javaSide.getRequestURI());
        assertEquals("template-agent", javaSide.getCustomUserAgentHeader());
        assertEquals("/from-template", template.getRequestURI());
        assertEquals("template-agent", template.getHeader("User-Agent"));
    }
}
