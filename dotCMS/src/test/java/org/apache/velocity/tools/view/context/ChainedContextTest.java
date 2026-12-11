package org.apache.velocity.tools.view.context;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.dotcms.UnitTestBase;
import com.dotcms.auth.providers.oauth.OAuthConstants;
import com.dotcms.rendering.velocity.viewtools.VelocityRequestWrapper;
import com.dotcms.rendering.velocity.viewtools.VelocitySessionWrapper;
import javax.servlet.ServletContext;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.HttpSession;
import org.apache.velocity.VelocityContext;
import org.apache.velocity.context.Context;
import org.junit.Test;

/**
 * Unit tests for the request, response and session that {@link ChainedContext} exposes to
 * templates.
 */
public class ChainedContextTest extends UnitTestBase {

    private ChainedContext newContext(final HttpServletRequest request, final HttpServletResponse response) {
        return new ChainedContext(new VelocityContext(), null, request, response);
    }

    /**
     * The session exposed as {@code $session} is the template-safe wrapper, so it does not
     * return the servlet context, while still delegating attribute access.
     */
    @Test
    public void session_is_exposed_through_the_wrapper() {
        final HttpServletRequest request = mock(HttpServletRequest.class);
        final HttpSession session = mock(HttpSession.class);
        when(request.getSession(false)).thenReturn(session);
        when(request.getSession()).thenReturn(session);
        when(session.getServletContext()).thenReturn(mock(ServletContext.class));
        when(session.getAttribute("visitor")).thenReturn("value");

        final ChainedContext context = newContext(request, mock(HttpServletResponse.class));
        final Object exposed = context.internalGet(ViewContext.SESSION);

        assertTrue(exposed instanceof VelocitySessionWrapper);
        assertNull(((HttpSession) exposed).getServletContext());
        assertEquals("value", ((HttpSession) exposed).getAttribute("visitor"));
        assertEquals("value", context.getAttribute("visitor"));
    }

    /**
     * With no session on the request, none is exposed and none is created.
     */
    @Test
    public void no_session_is_exposed_when_the_request_has_none() {
        final HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getSession(false)).thenReturn(null);

        final ChainedContext context = newContext(request, mock(HttpServletResponse.class));

        assertNull(context.internalGet(ViewContext.SESSION));
    }

    /**
     * The request is exposed through the template-safe wrapper; the servlet context is never
     * exposed.
     */
    @Test
    public void request_is_wrapped_and_servlet_context_is_not_exposed() {
        final HttpServletRequest request = mock(HttpServletRequest.class);
        final HttpServletResponse response = mock(HttpServletResponse.class);
        when(request.getParameter("q")).thenReturn("term");

        final ChainedContext context = newContext(request, response);
        final Object exposedRequest = context.internalGet(ViewContext.REQUEST);

        assertTrue(exposedRequest instanceof VelocityRequestWrapper);
        assertEquals("term", ((HttpServletRequest) exposedRequest).getParameter("q"));
        assertNull(((HttpServletRequest) exposedRequest).getServletContext());
        assertNull(context.getServletContext());
    }

    /**
     * The request, session and response that template code gets hide the session id, the
     * credential headers and the Set-Cookie header, while keeping everything else.
     */
    @Test
    public void templateKeys_giveTemplateModeObjects() {
        final HttpServletRequest request = mock(HttpServletRequest.class);
        final HttpServletResponse response = mock(HttpServletResponse.class);
        final HttpSession session = mock(HttpSession.class);
        when(request.getSession(false)).thenReturn(session);
        when(request.getSession()).thenReturn(session);
        when(request.getHeader("Cookie")).thenReturn("JSESSIONID=abc");
        when(request.getHeader("Accept")).thenReturn("text/html");
        when(session.getId()).thenReturn("ABC123SESSION");
        when(response.getHeader("Set-Cookie")).thenReturn("JSESSIONID=abc");
        when(response.getHeader("Content-Type")).thenReturn("text/html");

        final ChainedContext context = newContext(request, response);
        final HttpServletRequest templateRequest = (HttpServletRequest) context.internalGet(ViewContext.REQUEST);
        final HttpSession templateSession = (HttpSession) context.internalGet(ViewContext.SESSION);
        final HttpServletResponse templateResponse = (HttpServletResponse) context.internalGet(ViewContext.RESPONSE);

        assertNull(templateRequest.getHeader("Cookie"));
        assertEquals("text/html", templateRequest.getHeader("Accept"));
        assertEquals("", templateSession.getId());
        assertEquals("", templateRequest.getSession().getId());
        assertNull(templateResponse.getHeader("Set-Cookie"));
        assertEquals("text/html", templateResponse.getHeader("Content-Type"));
    }

    /**
     * View tools and Java code keep the full request and response from the context.
     */
    @Test
    public void javaAccessors_keepFullRequest() {
        final HttpServletRequest request = mock(HttpServletRequest.class);
        final HttpServletResponse response = mock(HttpServletResponse.class);
        when(request.getHeader("Authorization")).thenReturn("Bearer abc");
        when(response.getHeader("Set-Cookie")).thenReturn("JSESSIONID=abc");

        final ChainedContext context = newContext(request, response);

        assertEquals("Bearer abc", context.getRequest().getHeader("Authorization"));
        assertSame(response, context.getResponse());
        assertEquals("JSESSIONID=abc", context.getResponse().getHeader("Set-Cookie"));
    }

    /**
     * The context template code gets as {@code $context} offers only the Context methods,
     * which work on this context and resolve {@code request} to the template-mode request.
     */
    @Test
    public void templateContext_exposesOnlyContextMethods() {
        final HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getHeader("Cookie")).thenReturn("JSESSIONID=abc");
        final ChainedContext context = newContext(request, mock(HttpServletResponse.class));

        final Context templateContext = context.templateContext();
        templateContext.put("greeting", "hello");

        assertFalse(templateContext instanceof ViewContext);
        assertFalse(templateContext instanceof ChainedContext);
        assertEquals("hello", context.get("greeting"));
        assertEquals("hello", templateContext.get("greeting"));
        assertTrue(templateContext.containsKey("greeting"));
        assertNull(((HttpServletRequest) templateContext.get(ViewContext.REQUEST)).getHeader("Cookie"));
        assertEquals("hello", templateContext.remove("greeting"));
        assertFalse(context.containsKey("greeting"));
    }

    /**
     * A name template code resolves through the request attributes gives a stored context in the
     * form template code gets, never the full one.
     */
    @Test
    public void attributeLookup_givesStoredContextInTemplateForm() {
        final HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getHeader("Cookie")).thenReturn("JSESSIONID=abc");
        final ChainedContext stored = newContext(request, mock(HttpServletResponse.class));
        when(request.getAttribute("storedContext")).thenReturn(stored);
        final ChainedContext context = newContext(request, mock(HttpServletResponse.class));

        final Object found = context.internalGet("storedContext");

        assertFalse(found instanceof ViewContext);
        assertNull(((HttpServletRequest) ((Context) found).get(ViewContext.REQUEST)).getHeader("Cookie"));
    }

    /**
     * A sign-in token attribute of the session is not given out when template code resolves its
     * name.
     */
    @Test
    public void attributeLookup_hidesSignInTokenAttributes() {
        final HttpServletRequest request = mock(HttpServletRequest.class);
        final HttpSession session = mock(HttpSession.class);
        when(request.getSession(false)).thenReturn(session);
        when(request.getSession()).thenReturn(session);
        when(session.getAttribute(OAuthConstants.SESSION_ACCESS_TOKEN)).thenReturn("token-value");
        when(session.getAttribute("visitorLanguage")).thenReturn("en");
        final ChainedContext context = newContext(request, mock(HttpServletResponse.class));

        assertNull(context.internalGet(OAuthConstants.SESSION_ACCESS_TOKEN));
        assertEquals("en", context.internalGet("visitorLanguage"));
    }
}
