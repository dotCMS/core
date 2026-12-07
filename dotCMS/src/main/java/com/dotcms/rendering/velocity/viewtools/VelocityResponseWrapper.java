package com.dotcms.rendering.velocity.viewtools;

import java.util.Collection;
import java.util.Collections;
import java.util.Locale;
import java.util.stream.Collectors;
import javax.servlet.ServletResponse;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.HttpServletResponseWrapper;

/**
 * The response handed to template code: the same response, except that it does not give out the
 * {@code Set-Cookie} header, does not add the session id to URLs and does not give out the
 * response behind it. Java code keeps the full response.
 */
public class VelocityResponseWrapper extends HttpServletResponseWrapper {

    private VelocityResponseWrapper(final HttpServletResponse response) {
        super(response);
    }

    /**
     * Returns the response handed to template code.
     *
     * @param response the response being rendered into; {@code null} stays {@code null}
     * @return template code's response
     */
    public static HttpServletResponse forTemplates(final HttpServletResponse response) {
        if (response == null || response instanceof VelocityResponseWrapper) {
            return response;
        }
        return new VelocityResponseWrapper(response);
    }

    private static boolean isHidden(final String name) {
        return name != null && VelocityCredentials.SET_COOKIE.equals(name.toLowerCase(Locale.ROOT));
    }

    /**
     * Returns a response header; {@code null} for {@code Set-Cookie}.
     *
     * @param name the header name
     * @return the header value, or {@code null}
     */
    @Override
    public String getHeader(final String name) {
        return isHidden(name) ? null : super.getHeader(name);
    }

    /**
     * Returns the values of a response header; none for {@code Set-Cookie}.
     *
     * @param name the header name
     * @return the header values
     */
    @Override
    public Collection<String> getHeaders(final String name) {
        return isHidden(name) ? Collections.emptyList() : super.getHeaders(name);
    }

    /**
     * Returns the response header names, without {@code Set-Cookie}.
     *
     * @return the header names
     */
    @Override
    public Collection<String> getHeaderNames() {
        final Collection<String> names = super.getHeaderNames();
        return names == null ? null : names.stream().filter(name -> !isHidden(name)).collect(Collectors.toList());
    }

    /**
     * Returns the URL as given: no session id is added to it.
     *
     * @param url the URL
     * @return the same URL
     */
    @Override
    public String encodeURL(final String url) {
        return url;
    }

    /**
     * Returns the URL as given: no session id is added to it.
     *
     * @param url the URL
     * @return the same URL
     */
    @Override
    public String encodeRedirectURL(final String url) {
        return url;
    }

    /**
     * Returns the URL as given: no session id is added to it.
     *
     * @param url the URL
     * @return the same URL
     */
    @Override
    @Deprecated
    public String encodeUrl(final String url) {
        return url;
    }

    /**
     * Returns the URL as given: no session id is added to it.
     *
     * @param url the URL
     * @return the same URL
     */
    @Override
    @Deprecated
    public String encodeRedirectUrl(final String url) {
        return url;
    }

    /**
     * Refused: template code cannot reach the response behind this one.
     *
     * @return never
     * @throws IllegalStateException always
     */
    @Override
    public ServletResponse getResponse() {
        throw new IllegalStateException("The wrapped response is not available here");
    }
}
