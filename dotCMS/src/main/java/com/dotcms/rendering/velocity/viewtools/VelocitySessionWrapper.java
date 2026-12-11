package com.dotcms.rendering.velocity.viewtools;

import java.util.Enumeration;
import java.util.Set;

import javax.servlet.ServletContext;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpSession;
import javax.servlet.http.HttpSessionContext;


public class VelocitySessionWrapper implements HttpSession {


    final private HttpSession session;
    final private HttpServletRequest request;
    /** Whether the session id is kept from template code. */
    final private boolean hideId;

    /**
     * Wraps a session for use from Velocity code, with no request to name in the log.
     *
     * @param session The session to wrap.
     */
    public VelocitySessionWrapper(HttpSession session) {
        this(session, null);
    }

    /**
     * Wraps a session for use from Velocity code.
     *
     * @param session The session to wrap.
     * @param request The request being rendered, or {@code null}; its URI is named when a call is refused.
     */
    public VelocitySessionWrapper(final HttpSession session, final HttpServletRequest request) {
        this(session, request, false);
    }

    /**
     * Wraps a session for use from Velocity code, optionally keeping its id from template code.
     *
     * @param session The session to wrap.
     * @param request The request the session belongs to, used to name the URI in the log; may be {@code null}.
     * @param hideId  {@code true} for the session handed to template code, whose id is not given out.
     */
    public VelocitySessionWrapper(final HttpSession session, final HttpServletRequest request,
                    final boolean hideId) {
        this.session = session;
        this.request = request;
        this.hideId = hideId;
    }

    /**
     * Tells whether Velocity code may set the given session attribute.
     *
     * @param key The attribute name.
     * @return {@code true} when the attribute is not in
     *         {@link VelocityRequestWrapper#NOT_SETTABLE_ATTRIBUTES}.
     */
    private boolean isSettable(final String key) {
        return VelocityRequestWrapper.isAllowed(VelocityRequestWrapper.NOT_SETTABLE_ATTRIBUTES, key,
                () -> session, this::requestUri);
    }

    /**
     * Tells whether Velocity code may remove the given session attribute. {@code USER_ID} and
     * {@code USER} can be removed, so a template can still end a visitor's session.
     *
     * @param key The attribute name.
     * @return {@code true} when the attribute is not in
     *         {@link VelocityRequestWrapper#NOT_REMOVABLE_SESSION_ATTRIBUTES}.
     */
    private boolean isRemovable(final String key) {
        return VelocityRequestWrapper.isAllowed(VelocityRequestWrapper.NOT_REMOVABLE_SESSION_ATTRIBUTES, key,
                () -> session, this::requestUri);
    }

    /**
     * Returns the URI of the request being rendered, for the log.
     *
     * @return The URI, or {@code null} when the wrapper has no request.
     */
    private String requestUri() {
        return null != request ? request.getRequestURI() : null;
    }

    /**
     * Tells whether this is the session handed to template code, whose id is not given out.
     *
     * @return {@code true} for template code's session
     */
    boolean hidesId() {
        return hideId;
    }

    /**
     * Returns a session attribute; for template code, the sign-in token attributes are not given
     * out (see {@link VelocityCredentials#isHiddenSessionAttribute(String)}), and a request,
     * response, session or Velocity context stored there comes back in the form template code
     * gets.
     *
     * @param arg0 the attribute name
     * @return the attribute value, or {@code null}
     */
    @Override
    public Object getAttribute(final String arg0) {
        if (hideId) {
            return VelocityCredentials.isHiddenSessionAttribute(arg0) ? null
                    : VelocityCredentials.forTemplates(session.getAttribute(arg0));
        }
        return session.getAttribute(arg0);
    }

    @Override
    public Enumeration<String> getAttributeNames() {
        return session.getAttributeNames();
    }

    @Override
    public long getCreationTime() {
        return session.getCreationTime();
    }

    /**
     * Returns the session id; template code gets an empty string, since the id is what the
     * session cookie carries.
     *
     * @return the session id, or an empty string for template code
     */
    @Override
    public String getId() {
        return hideId ? "" : session.getId();
    }

    @Override
    public long getLastAccessedTime() {
        return session.getLastAccessedTime();
    }

    @Override
    public int getMaxInactiveInterval() {
        return session.getMaxInactiveInterval();
    }

    @Override
    public ServletContext getServletContext() {
        return null;
    }

    @Override
    public HttpSessionContext getSessionContext() {
        return null;
    }

    /**
     * Returns a session value; see {@link #getAttribute(String)}.
     *
     * @param arg0 the value name
     * @return the value, or {@code null}
     */
    @Override
    public Object getValue(final String arg0) {
        return hideId ? getAttribute(arg0) : session.getValue(arg0);
    }

    @Override
    public String[] getValueNames() {
        return session.getValueNames();
    }

    @Override
    public void invalidate() {
        session.invalidate();

    }

    @Override
    public boolean isNew() {
        return session.isNew();
    }

    @Override
    public void putValue(final String arg0, final Object arg1) {
        this.setAttribute(arg0, arg1);

    }

    /**
     * Removes the attribute from the session unless it is one that Velocity code may not remove.
     * {@code USER_ID} and {@code USER} can be removed from the session, though not from the request.
     *
     * @param arg0 The attribute name.
     */
    @Override
    public void removeAttribute(final String arg0) {
        if (isRemovable(arg0)) {
            session.removeAttribute(arg0);
        }
    }

    @Override
    public void removeValue(final String arg0) {

        this.removeAttribute(arg0);

    }

    /**
     * Sets the attribute on the session unless it is one that Velocity code may not set.
     *
     * @param arg0 The attribute name.
     * @param arg1 The attribute value.
     */
    @Override
    public void setAttribute(final String arg0, final Object arg1) {
        if (isSettable(arg0)) {
            session.setAttribute(arg0, arg1);
        }

    }

    @Override
    public void setMaxInactiveInterval(int arg0) {
        session.setMaxInactiveInterval(arg0);

    }

    @Override
    public int hashCode() {
        final int prime = 31;
        int result = 1;
        result = prime * result + ((session == null) ? 0 : session.hashCode());
        return result;
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj)
            return true;
        if (obj == null)
            return false;
        if (getClass() != obj.getClass())
            return false;
        VelocitySessionWrapper other = (VelocitySessionWrapper) obj;
        if (session == null) {
            if (other.session != null)
                return false;
        } else if (!session.equals(other.session))
            return false;
        return true;
    }

    /**
     * Describes this wrapper; for template code, without the wrapped session, whose text may
     * hold its id.
     *
     * @return the description
     */
    @Override
    public String toString() {
        return hideId ? "VelocitySessionWrapper" : "VelocitySessionWrapper [session=" + session + "]";
    }


}
