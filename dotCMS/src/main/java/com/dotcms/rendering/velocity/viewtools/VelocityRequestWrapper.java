package com.dotcms.rendering.velocity.viewtools;

import java.util.Collections;
import java.util.Enumeration;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import javax.servlet.AsyncContext;
import javax.servlet.ServletContext;
import javax.servlet.ServletException;
import javax.servlet.ServletRequest;
import javax.servlet.ServletResponse;
import javax.servlet.http.Cookie;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpSession;
import com.dotcms.auth.providers.oauth.OAuthConstants;
import com.dotmarketing.business.LoginAsSession;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.SecurityLogger;
import com.dotmarketing.util.UtilMethods;
import com.google.common.collect.ImmutableSet;
import com.liferay.portal.util.WebKeys;
import com.liferay.util.Xss;
import io.vavr.Lazy;

/**
 * This class wraps the incoming HttpServletRequest to provide security and to allow uris to be
 * overridden
 * 
 * @author will
 *
 */
public class VelocityRequestWrapper extends javax.servlet.http.HttpServletRequestWrapper {


    private String customUserAgentHeader;
    private String dotCMSUri;

    /** The request the Java side of the render works with, when this one is template code's; else {@code null}. */
    private final VelocityRequestWrapper javaSide;
    private static final boolean PREVENT_SETTING_USER_ID =
                    Config.getBooleanProperty("VELOCITY_PREVENT_SETTING_USER_ID", true);

    /** Attributes that Velocity code may not remove from the session. */
    static final Set<String> NOT_REMOVABLE_SESSION_ATTRIBUTES = PREVENT_SETTING_USER_ID
                    ? ImmutableSet.of(WebKeys.PRINCIPAL_USER_ID, LoginAsSession.SESSION_KEY,
                                    WebKeys.LOGIN_TO_EDIT_MODE, OAuthConstants.SESSION_NATIVE_LOGIN)
                    : ImmutableSet.of();

    /** Attributes that Velocity code may not set on the request or the session, nor remove from the request. */
    static final Set<String> NOT_SETTABLE_ATTRIBUTES = PREVENT_SETTING_USER_ID
                    ? ImmutableSet.<String>builder().add(WebKeys.USER_ID, WebKeys.USER)
                                    .addAll(NOT_REMOVABLE_SESSION_ATTRIBUTES).build()
                    : ImmutableSet.of();

    private static final Set<String> REFUSED_KEYS_LOGGED = ConcurrentHashMap.newKeySet();

    private static final Lazy<Boolean> USE_OWASP_ENCODING_FOR_XSS_PARAMS =
            Lazy.of(() -> Config.getBooleanProperty("USE_OWASP_ENCODING_FOR_XSS_PARAMS", true));

    /**
     * Tells whether Velocity code may set or remove the given request or session attribute. The
     * first refused call for each attribute is logged at WARN. The log is kept to once per
     * attribute, not per user, so the set of logged keys stays bounded by the size of the lists.
     *
     * @param refused The attributes the call may not change: {@link #NOT_SETTABLE_ATTRIBUTES} or
     *                {@link #NOT_REMOVABLE_SESSION_ATTRIBUTES}.
     * @param key     The attribute name.
     * @param session The session the call works on, or {@code null}; used to name the user in the log.
     * @param uri     The URI of the request being rendered, or {@code null}; used in the log.
     * @return {@code false} when the attribute is in {@code refused}.
     */
    static boolean isAllowed(final Set<String> refused, final String key, final Supplier<HttpSession> session,
                    final Supplier<String> uri) {
        if (!refused.contains(key)) {
            return true;
        }
        if (REFUSED_KEYS_LOGGED.add(key)) {
            final HttpSession currentSession = session.get();
            final Object userId = null != currentSession ? currentSession.getAttribute(WebKeys.USER_ID) : null;
            Logger.warn(VelocityRequestWrapper.class, String.format("Velocity code run by user '%s' for request " +
                    "'%s' tried to set or remove the attribute '%s', which only dotCMS sets; the call was ignored. " +
                    "This is logged once per attribute.", userId, uri.get(), key));
        }
        return false;
    }

    private VelocityRequestWrapper(final HttpServletRequest req) {
        super(req);
        this.javaSide = null;
    }

    /**
     * Builds the request handed to template code. It wraps the same container request as the
     * Java side's, so Java code given it still unwraps to that request, and it takes the state
     * the Java side keeps for the render (the URI being rendered, the custom User-Agent) from
     * the Java side's request.
     *
     * @param javaSide the Java side's request
     */
    private VelocityRequestWrapper(final VelocityRequestWrapper javaSide) {
        super((HttpServletRequest) javaSide.getRequest());
        this.javaSide = javaSide;
    }

    /**
     * Tells whether this is the request handed to template code.
     *
     * @return {@code true} for template code's request
     */
    private boolean isForTemplates() {
        return null != this.javaSide;
    }

    /**
     * Returns the request the Java side of the render works with: the one behind template
     * code's request, or this one. Package-private so that template code cannot call it; Java
     * code goes through {@link VelocityCredentials#javaSide(HttpServletRequest)}.
     *
     * @return the Java side's request
     */
    VelocityRequestWrapper javaSideRequest() {
        return isForTemplates() ? this.javaSide : this;
    }

    public String getActualParameter(final String param) {
        return super.getParameter(param);
    }

    @Override
    public String getContextPath() {
        return null;
    }

    /**
     * Returns a request header. Template code gets {@code null} for the headers that carry a
     * session or a token (see {@link VelocityCredentials}).
     *
     * @param header the header name
     * @return the header value, or {@code null}
     */
    @Override
    public String getHeader(final String header) {

        if (isForTemplates() && VelocityCredentials.isHiddenHeader(header)) {
            return null;
        }
        if ("user-agent".equalsIgnoreCase(header) && this.getCustomUserAgentHeader() != null) {
            return this.getCustomUserAgentHeader();
        }
        return super.getHeader(header);
    }


    /**
     * Returns the values of a request header; none, for template code, when the header carries a
     * session or a token.
     *
     * @param name the header name
     * @return the header values
     */
    @Override
    public Enumeration<String> getHeaders(final String name) {
        if (isForTemplates() && VelocityCredentials.isHiddenHeader(name)) {
            return Collections.emptyEnumeration();
        }
        return super.getHeaders(name);
    }

    /**
     * Returns the request header names; for template code, without the headers that carry a
     * session or a token.
     *
     * @return the header names
     */
    @Override
    public Enumeration<String> getHeaderNames() {
        final Enumeration<String> names = super.getHeaderNames();
        if (!isForTemplates() || names == null) {
            return names;
        }
        return Collections.enumeration(Collections.list(names).stream()
                .filter(name -> !VelocityCredentials.isHiddenHeader(name))
                .collect(Collectors.toList()));
    }

    /**
     * Returns the request cookies; for template code, without the cookies that carry a session
     * or a token.
     *
     * @return the cookies, or {@code null} when the request has none
     */
    @Override
    public Cookie[] getCookies() {
        final Cookie[] cookies = super.getCookies();
        return isForTemplates() ? VelocityCredentials.withoutHiddenCookies(cookies) : cookies;
    }

    /**
     * Returns the session id the client sent; template code gets {@code null}.
     *
     * @return the requested session id, or {@code null}
     */
    @Override
    public String getRequestedSessionId() {
        return isForTemplates() ? null : super.getRequestedSessionId();
    }

    /**
     * Changes the session id. Template code cannot: the session is left as it is and no id is
     * returned.
     *
     * @return the new session id, or {@code null} for template code
     */
    @Override
    public String changeSessionId() {
        return isForTemplates() ? null : super.changeSessionId();
    }

    /**
     * Returns a request header as an int; for template code, {@code -1} for the headers that
     * carry a session or a token, as for a header the request does not have.
     *
     * @param name the header name
     * @return the header value, or {@code -1}
     */
    @Override
    public int getIntHeader(final String name) {
        return isForTemplates() && VelocityCredentials.isHiddenHeader(name) ? -1 : super.getIntHeader(name);
    }

    /**
     * Returns a request header as a date; for template code, {@code -1} for the headers that
     * carry a session or a token, as for a header the request does not have.
     *
     * @param name the header name
     * @return the header value, or {@code -1}
     */
    @Override
    public long getDateHeader(final String name) {
        return isForTemplates() && VelocityCredentials.isHiddenHeader(name) ? -1L : super.getDateHeader(name);
    }

    /**
     * Starts asynchronous processing; refused for template code.
     *
     * @return the async context
     */
    @Override
    public AsyncContext startAsync() {
        refuseAsyncForTemplates();
        return super.startAsync();
    }

    /**
     * Starts asynchronous processing; refused for template code.
     *
     * @param servletRequest  the request to use
     * @param servletResponse the response to use
     * @return the async context
     */
    @Override
    public AsyncContext startAsync(final ServletRequest servletRequest, final ServletResponse servletResponse) {
        refuseAsyncForTemplates();
        return super.startAsync(servletRequest, servletResponse);
    }

    /**
     * Returns the async context; refused for template code.
     *
     * @return the async context
     */
    @Override
    public AsyncContext getAsyncContext() {
        refuseAsyncForTemplates();
        return super.getAsyncContext();
    }

    private void refuseAsyncForTemplates() {
        if (isForTemplates()) {
            throw new IllegalStateException("Asynchronous processing is not available here");
        }
    }

    /**
     * Returns the URI being rendered; for template code, without a session id carried as a path
     * parameter.
     *
     * @return the URI
     */
    @Override
    public String getRequestURI() {
        if (isForTemplates()) {
            return VelocityCredentials.withoutSessionIdParameter(this.javaSide.getRequestURI());
        }
        return this.dotCMSUri != null ? this.dotCMSUri : super.getRequestURI();
    }

    /**
     * Returns a request attribute; for template code, a request, response, session or Velocity
     * context stored there comes back in the form template code gets (see
     * {@link VelocityCredentials#forTemplates(Object)}), and the URIs the container keeps for a
     * forward, an include or an error page come without a session id path parameter.
     *
     * @param name the attribute name
     * @return the attribute value, or {@code null}
     */
    @Override
    public Object getAttribute(final String name) {
        final Object value = super.getAttribute(name);
        if (!isForTemplates()) {
            return value;
        }
        if (value instanceof String && VelocityCredentials.isContainerUriAttribute(name)) {
            return VelocityCredentials.withoutSessionIdParameter((String) value);
        }
        return VelocityCredentials.forTemplates(value);
    }

    @Override
    public StringBuffer getRequestURL() {
        return new StringBuffer(super.getScheme() + "://" + super.getServerName() + ":"
                        + super.getServerPort() + getRequestURI() + "?"
                        + UtilMethods.webifyString(super.getQueryString()));
    }

    /**
     * Returns the session, wrapped so that Velocity code cannot change the attributes dotCMS
     * keeps there; for template code, the session id is not given out either.
     *
     * @return the wrapped session
     */
    @Override
    public HttpSession getSession() {
        return new VelocitySessionWrapper(super.getSession(), this, isForTemplates());
    }

    @Override
    public HttpSession getSession(final boolean forceCreation) {
        HttpSession session = super.getSession(forceCreation);
        return session != null ? this.getSession() : null;
    }

    @Override
    public String getParameter(final String param) {
        String ret = super.getParameter(param);
        if (UtilMethods.isSet(ret) && Xss.urlHasXSS(ret)) {
            ret = USE_OWASP_ENCODING_FOR_XSS_PARAMS.get()
                    ? Xss.encodeForHTML(ret)
                    : UtilMethods.htmlifyString(ret);
        }
        return ret;
    }

    @Override
    public String getRealPath(final String path) {
        return path;
    }

    /**
     * Removes the request attribute unless it is one that Velocity code may not set. Unlike the
     * session, the request also refuses removal of {@code USER_ID} and {@code USER}, as it did before.
     *
     * @param key The attribute name.
     */
    @Override
    public void removeAttribute(String key) {
        if (!isAllowed(NOT_SETTABLE_ATTRIBUTES, key, () -> super.getSession(false), this::getRequestURI)) {
            return;
        }
        super.removeAttribute(key);
    }

    /**
     * Sets the request attribute unless it is one that Velocity code may not set.
     *
     * @param key   The attribute name.
     * @param value The attribute value.
     */
    @Override
    public void setAttribute(final String key, final Object value) {
        if (!isAllowed(NOT_SETTABLE_ATTRIBUTES, key, () -> super.getSession(false), this::getRequestURI)) {
            return;
        }
        
        super.setAttribute(key, value);
        
    }

    @Override
    public ServletContext getServletContext() {
        SecurityLogger.logInfo(this.getClass(), "User trying to access ServletContext from Velocity");
        return null;
    }

    @Override
    public void login(String arg0, String arg1) throws ServletException {
        // do nothing
    }

    @Override
    public void logout() throws ServletException {
        // do nothing
    }

    /**
     * Returns the User-Agent this render reports in place of the client's, or {@code null}.
     * Template code's request reports the Java side's.
     *
     * @return the custom User-Agent, or {@code null}
     */
    public String getCustomUserAgentHeader() {
        return isForTemplates() ? this.javaSide.getCustomUserAgentHeader() : customUserAgentHeader;
    }

    /**
     * Sets the User-Agent this render reports in place of the client's; on template code's
     * request, it is set on the Java side's, as before.
     *
     * @param customUserAgentHeader the User-Agent to report
     */
    public void setCustomUserAgentHeader(String customUserAgentHeader) {
        if (isForTemplates()) {
            this.javaSide.setCustomUserAgentHeader(customUserAgentHeader);
            return;
        }
        this.customUserAgentHeader = customUserAgentHeader;
    }

    /**
     * Sets the URI this render reports; on template code's request, it is set on the Java
     * side's, as before.
     *
     * @param uri the URI to report
     */
    public void setRequestUri(String uri) {
        if (isForTemplates()) {
            this.javaSide.setRequestUri(uri);
            return;
        }
        this.dotCMSUri = uri;


    }

    /**
     * Returns the request handed to template code: the same request, except that it does not
     * give out the session id, the headers and cookies that carry a session or a token (see
     * {@link VelocityCredentials}). Java code keeps the full request from
     * {@link #wrapVelocityRequest(HttpServletRequest)}, and Java code given this one still unwraps
     * it to the container's request; template code is refused that unwrap by the Velocity
     * introspector.
     *
     * @param request the request being rendered
     * @return template code's request
     */
    public static VelocityRequestWrapper forTemplates(final HttpServletRequest request) {
        final VelocityRequestWrapper wrapper = wrapVelocityRequest(request);
        return wrapper.isForTemplates() ? wrapper : new VelocityRequestWrapper(wrapper);
    }

    public static VelocityRequestWrapper wrapVelocityRequest(final HttpServletRequest request) {
        if (request instanceof VelocityRequestWrapper) {
            return (VelocityRequestWrapper) request;
        }
        return new VelocityRequestWrapper(request);
    }


}
