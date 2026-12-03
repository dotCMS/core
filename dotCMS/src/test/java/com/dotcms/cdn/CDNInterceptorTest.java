package com.dotcms.cdn;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.dotcms.filters.interceptor.Result;
import com.dotmarketing.util.Config;
import java.util.Collections;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link CDNInterceptor}. The interceptor is registered for every request, so the
 * main thing worth proving is that it stays out of the request when its debug switch is off.
 */
class CDNInterceptorTest {

    private static final String DEBUG_HEADERS = "DOT_CDN_DEBUG_HEADERS";
    private static final String DEBUG_QUERY = "recordDotHeaders=true";

    private final CDNInterceptor interceptor = new CDNInterceptor();
    private final HttpServletRequest request = mock(HttpServletRequest.class);
    private final HttpServletResponse response = mock(HttpServletResponse.class);

    @AfterEach
    void restoreConfig() {
        Config.setProperty(DEBUG_HEADERS, false);
    }

    /**
     * Reading a request parameter on a form-encoded POST makes the container consume the body, so
     * downstream code that reads the stream would get nothing. With the debug switch off (the
     * default) the interceptor must therefore not touch the parameters at all.
     */
    @Test
    void intercept_debugSwitchOff_doesNotReadRequestParameters() {
        Config.setProperty(DEBUG_HEADERS, false);

        final Result result = interceptor.intercept(request, response);

        assertEquals(Result.NEXT, result);
        verify(request, never()).getParameter(anyString());
        verify(request, never()).getHeaderNames();
    }

    @Test
    void intercept_debugSwitchOnWithoutTheParameter_doesNotRecordHeaders() {
        Config.setProperty(DEBUG_HEADERS, true);
        when(request.getQueryString()).thenReturn("other=value");

        final Result result = interceptor.intercept(request, response);

        assertEquals(Result.NEXT, result);
        verify(request, never()).getParameter(anyString());
        verify(request, never()).getHeaderNames();
    }

    @Test
    void intercept_debugSwitchOnWithTheParameter_recordsHeadersAndRedactsSensitiveOnes() {
        Config.setProperty(DEBUG_HEADERS, true);
        when(request.getQueryString()).thenReturn(DEBUG_QUERY);
        when(request.getHeaderNames())
                .thenReturn(Collections.enumeration(java.util.List.of("Authorization", "Accept")));
        when(request.getHeader("Accept")).thenReturn("text/html");

        final Result result = interceptor.intercept(request, response);

        assertEquals(Result.NEXT, result);
        verify(request, never()).getParameter(anyString());
        verify(request).getHeader("Accept");
        verify(request, never()).getHeader("Authorization");
    }

    /**
     * The DOTAUTH header carries credentials that REST resources accept, so it must be redacted
     * like Authorization, whatever case the client sends it in.
     */
    @Test
    void intercept_debugSwitchOnWithTheParameter_redactsDotAuthHeader() {
        Config.setProperty(DEBUG_HEADERS, true);
        when(request.getQueryString()).thenReturn(DEBUG_QUERY);
        when(request.getHeaderNames())
                .thenReturn(Collections.enumeration(java.util.List.of("DOTAUTH", "dotauth")));

        interceptor.intercept(request, response);

        verify(request, never()).getHeader(anyString());
    }

    /**
     * Only headers on the list of ones known to be safe have their value read and logged. Any
     * other header, such as a custom token header nobody thought to list, is never read, so its
     * value cannot reach the log.
     */
    @Test
    void intercept_debugSwitchOnWithTheParameter_readsOnlyHeadersKnownToBeSafe() {
        Config.setProperty(DEBUG_HEADERS, true);
        when(request.getQueryString()).thenReturn(DEBUG_QUERY);
        when(request.getHeaderNames()).thenReturn(Collections.enumeration(
                java.util.List.of("X-Forwarded-For", "X-Api-Token", "Referer")));
        when(request.getHeader("X-Forwarded-For")).thenReturn("203.0.113.7");

        interceptor.intercept(request, response);

        verify(request).getHeader("X-Forwarded-For");
        verify(request, never()).getHeader("X-Api-Token");
        verify(request, never()).getHeader("Referer");
    }
}
