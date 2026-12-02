package com.dotcms.cdn;

import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import com.dotcms.filters.interceptor.Result;
import com.dotcms.filters.interceptor.WebInterceptor;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.Logger;

public class CDNInterceptor implements WebInterceptor {

    private static final long serialVersionUID = 1L;
    /**
     * The headers whose values may be logged: the ones that show how a CDN forwarded the request.
     * Any other header, credentials and referrers with their query strings included, is logged by
     * name only.
     */
    private static final Set<String> SAFE_HEADERS = Set.of(
            "accept", "accept-encoding", "accept-language", "cache-control", "cdn-loop",
            "content-length", "content-type", "forwarded", "host", "pragma", "user-agent", "via",
            "x-forwarded-for", "x-forwarded-host", "x-forwarded-port", "x-forwarded-proto",
            "x-real-ip");

    @Override
    public String[] getFilters() {
        return new String[] {"/*"};
    }

    /**
     * Logs the request headers, with the value only of those known to be safe to log, when the {@code DOT_CDN_DEBUG_HEADERS}
     * property is on and the request carries a {@code recordDotHeaders} parameter. This helps check
     * what a CDN forwards to dotCMS. It never stops or alters the request.
     *
     * <p>The property is checked first on purpose. This interceptor sees every request, and reading
     * a parameter on a form-encoded POST makes the container consume the request body, so the
     * parameter must not be touched unless the debug switch is on.
     *
     * @param request the incoming {@link HttpServletRequest}
     * @param response the {@link HttpServletResponse}, not used
     * @return always {@link Result#NEXT}
     */
    @Override
    public Result intercept(final HttpServletRequest request, final HttpServletResponse response) {

        final boolean recordDotHeaders = Config.getBooleanProperty("DOT_CDN_DEBUG_HEADERS", false)
                && request.getParameter("recordDotHeaders") != null;
        if (recordDotHeaders) {
            final List<String> headers = Collections.list(request.getHeaderNames());
            for (final String header : headers) {
                Logger.info(this.getClass().getName(),
                        "  CDN : " + header + " : " + headerValue(request, header));
            }
        }

        return Result.NEXT;
    }

    /**
     * Returns the value to log for a header: its value when it is on {@link #SAFE_HEADERS}, and a
     * placeholder otherwise, so an unlisted header's value is never read.
     *
     * @param request the request carrying the header
     * @param header the header's name
     * @return the value to log
     */
    private String headerValue(final HttpServletRequest request, final String header) {
        return SAFE_HEADERS.contains(header.toLowerCase(Locale.ROOT))
                ? request.getHeader(header) : "[not logged]";
    }
}
