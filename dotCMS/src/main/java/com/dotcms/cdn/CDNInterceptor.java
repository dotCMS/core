package com.dotcms.cdn;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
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
     * property is on and the query string carries a {@code recordDotHeaders} parameter, regardless
     * of its value. This helps check what a CDN forwards to dotCMS. It never stops or alters the
     * request.
     *
     * <p>The property is checked first because this interceptor sees every request. Only the raw
     * query string is read: servlet parameter access can consume form-encoded request bodies even
     * when the flag is absent.
     *
     * @param request the incoming {@link HttpServletRequest}
     * @param response the {@link HttpServletResponse}, not used
     * @return always {@link Result#NEXT}
     */
    @Override
    public Result intercept(final HttpServletRequest request, final HttpServletResponse response) {

        final boolean recordDotHeaders = Config.getBooleanProperty("DOT_CDN_DEBUG_HEADERS", false)
                && hasRecordDotHeaders(request.getQueryString());
        if (recordDotHeaders) {
            final List<String> headers = Collections.list(request.getHeaderNames());
            for (final String header : headers) {
                Logger.info(this.getClass().getName(),
                        "  CDN : " + header + " : " + headerValue(request, header));
            }
        }

        return Result.NEXT;
    }

    private boolean hasRecordDotHeaders(final String query) {
        if (query == null) {
            return false;
        }

        for (final String parameter : query.split("&")) {
            final int separator = parameter.indexOf("=");
            final String name = separator < 0 ? parameter : parameter.substring(0, separator);
            try {
                if ("recordDotHeaders".equals(URLDecoder.decode(name, StandardCharsets.UTF_8))) {
                    return true;
                }
            } catch (IllegalArgumentException e) {
                // Ignore malformed query names so header debugging cannot disrupt the request.
            }
        }

        return false;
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
