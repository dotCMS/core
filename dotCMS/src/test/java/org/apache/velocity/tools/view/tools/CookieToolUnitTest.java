package org.apache.velocity.tools.view.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.dotcms.auth.providers.oauth.OAuthConstants;
import com.liferay.portal.util.CookieKeys;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;
import javax.servlet.http.Cookie;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import org.apache.velocity.tools.view.context.ViewContext;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for the cookies {@link CookieTool} hands to template code.
 */
class CookieToolUnitTest {

    /**
     * The session cookie and the token cookies are left out; other cookies are returned.
     */
    @Test
    void cookieTool_dropsSessionAndTokenCookies() {
        final HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getCookies()).thenReturn(new Cookie[] {
                new Cookie("JSESSIONID", "abc"), new Cookie("theme", "dark"),
                new Cookie(CookieKeys.JWT_ACCESS_TOKEN, "jwt"),
                new Cookie(OAuthConstants.COOKIE_ACCESS_TOKEN, "tok")});
        final ViewContext viewContext = mock(ViewContext.class);
        when(viewContext.getRequest()).thenReturn(request);
        when(viewContext.getResponse()).thenReturn(mock(HttpServletResponse.class));

        final CookieTool tool = new CookieTool();
        tool.init(viewContext);

        assertEquals(List.of("theme"),
                Arrays.stream(tool.getAll()).map(Cookie::getName).collect(Collectors.toList()));
        assertNull(tool.get("JSESSIONID"));
        assertNull(tool.get(CookieKeys.JWT_ACCESS_TOKEN));
        assertEquals("dark", tool.get("theme").getValue());
    }
}
