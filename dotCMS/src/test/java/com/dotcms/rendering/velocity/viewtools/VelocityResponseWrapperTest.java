package com.dotcms.rendering.velocity.viewtools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Collections;
import java.util.List;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.HttpServletResponseWrapper;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for the response object that template code receives.
 */
class VelocityResponseWrapperTest {

    /**
     * Set-Cookie is absent from every header method; other headers keep their values; Java code
     * still unwraps the response to the one behind it.
     */
    @Test
    void templateResponse_hidesSetCookie() {
        final HttpServletResponse response = mock(HttpServletResponse.class);
        lenient().when(response.getHeader("Set-Cookie")).thenReturn("JSESSIONID=abc");
        lenient().when(response.getHeader("set-cookie")).thenReturn("JSESSIONID=abc");
        when(response.getHeader("Content-Type")).thenReturn("text/html");
        lenient().when(response.getHeaders(anyString())).thenReturn(List.of("value"));
        when(response.getHeaderNames()).thenReturn(List.of("Set-Cookie", "Content-Type", "set-cookie"));

        final HttpServletResponse template = VelocityResponseWrapper.forTemplates(response);

        assertNull(template.getHeader("Set-Cookie"));
        assertNull(template.getHeader("set-cookie"));
        assertEquals("text/html", template.getHeader("Content-Type"));
        assertEquals(Collections.emptyList(), List.copyOf(template.getHeaders("Set-Cookie")));
        assertEquals(List.of("value"), List.copyOf(template.getHeaders("Content-Type")));
        assertEquals(List.of("Content-Type"), List.copyOf(template.getHeaderNames()));
        assertSame(response, ((HttpServletResponseWrapper) template).getResponse());
    }

    /**
     * URLs come back as given: no session id is added to them.
     */
    @Test
    @SuppressWarnings("deprecation")
    void templateResponse_doesNotRewriteUrls() {
        final HttpServletResponse response = mock(HttpServletResponse.class);
        lenient().when(response.encodeURL(anyString())).thenReturn("/page;jsessionid=abc");
        lenient().when(response.encodeRedirectURL(anyString())).thenReturn("/page;jsessionid=abc");
        lenient().when(response.encodeUrl(anyString())).thenReturn("/page;jsessionid=abc");
        lenient().when(response.encodeRedirectUrl(anyString())).thenReturn("/page;jsessionid=abc");

        final HttpServletResponse template = VelocityResponseWrapper.forTemplates(response);

        assertEquals("/page", template.encodeURL("/page"));
        assertEquals("/page", template.encodeRedirectURL("/page"));
        assertEquals("/page", template.encodeUrl("/page"));
        assertEquals("/page", template.encodeRedirectUrl("/page"));
        verify(response, never()).encodeURL(anyString());
        assertFalse(template.encodeURL("/page").contains("jsessionid"));
    }
}
