package com.dotcms.rendering.velocity.viewtools;

import com.dotcms.auth.providers.oauth.OAuthConstants;
import com.liferay.portal.util.CookieKeys;
import io.vavr.Lazy;
import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.servlet.http.Cookie;
import javax.servlet.http.HttpServletRequest;

/**
 * Names of the request headers and cookies that carry a user's session or token, which the
 * request, session and response handed to template code leave out, and the way back from that
 * request to the one the Java side of the render works with.
 * <p>
 * Template code never holds an instance of this class, so its static methods are for Java code
 * only.
 */
public final class VelocityCredentials {

    /** Request headers that carry a session or a token, in lower case. */
    private static final Set<String> HIDDEN_HEADERS = Set.of("cookie", "authorization", "proxy-authorization");

    /** Cookies that carry a session or a token, in lower case; read once, after the config. */
    private static final Lazy<Set<String>> HIDDEN_COOKIES = Lazy.of(() -> Stream.of(
                    CookieKeys.JSESSIONID, CookieKeys.JWT_ACCESS_TOKEN, OAuthConstants.COOKIE_ACCESS_TOKEN,
                    CookieKeys.ID, CookieKeys.LOGIN, CookieKeys.PASSWORD)
            .map(name -> name.toLowerCase(Locale.ROOT))
            .collect(Collectors.toSet()));

    /** Response header that sets a session or token cookie, in lower case. */
    static final String SET_COOKIE = "set-cookie";

    private VelocityCredentials() {
    }

    /**
     * Tells whether a request header carries a session or a token.
     *
     * @param name the header name, in any case; {@code null} is never hidden
     * @return {@code true} for Cookie, Authorization and Proxy-Authorization
     */
    static boolean isHiddenHeader(final String name) {
        return name != null && HIDDEN_HEADERS.contains(name.toLowerCase(Locale.ROOT));
    }

    /**
     * Tells whether a cookie carries a session or a token: the session cookie, the remember-me
     * token cookie, the OAuth access token cookie and the legacy login cookies.
     *
     * @param name the cookie name; {@code null} is never hidden
     * @return {@code true} when the cookie is one of those
     */
    static boolean isHiddenCookie(final String name) {
        return name != null && HIDDEN_COOKIES.get().contains(name.toLowerCase(Locale.ROOT));
    }

    /**
     * Returns the cookies without the ones that carry a session or a token.
     *
     * @param cookies the request's cookies, possibly {@code null}
     * @return the remaining cookies in their order, or {@code null} when {@code cookies} is
     *         {@code null}
     */
    public static Cookie[] withoutHiddenCookies(final Cookie[] cookies) {
        if (cookies == null) {
            return null;
        }
        return Arrays.stream(cookies)
                .filter(cookie -> cookie != null && !isHiddenCookie(cookie.getName()))
                .toArray(Cookie[]::new);
    }

    /**
     * Returns the request the Java side of the render works with. Java code that is handed the
     * request template code holds (for example as an argument of a view tool method) uses this
     * to find the full request behind it, such as the user's bearer token.
     *
     * @param request a request, possibly the one template code holds
     * @return the request behind the template code's request, or {@code request} itself
     */
    public static HttpServletRequest javaSide(final HttpServletRequest request) {
        if (request instanceof VelocityRequestWrapper) {
            return ((VelocityRequestWrapper) request).javaSideRequest();
        }
        return request;
    }
}
