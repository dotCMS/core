package com.dotcms.filters.interceptor.dotcms;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.dotcms.UnitTestBase;
import com.dotcms.filters.interceptor.Result;
import com.dotcms.util.SecurityUtils;
import com.liferay.portal.model.User;
import com.liferay.portal.util.WebKeys;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.List;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import org.junit.Test;
import org.mockito.Mockito;

/**
 * Unit tests for {@link XSSPreventionWebInterceptor}: what a request whose referer check fails
 * gets back, depending on the path and on whether a user is logged in.
 */
public class XSSPreventionWebInterceptorTest extends UnitTestBase {

    /**
     * Each row is {request URI, logged in, gets the page that sends the user to the back end}.
     * Every row fails the referer check; rows that do not get that page must get the 401 page.
     */
    private static final Object[][] FAILED_REFERER_ROWS = {
            {"/c", true, true},
            {"/c/", true, true},
            {"/c/portal/layout", true, true},
            {"/c", false, false},
            {"/html/x", true, false},
            {"/C", true, false},
    };

    /**
     * Method to test: {@link XSSPreventionWebInterceptor#intercept}
     * Given scenario: requests that fail the referer check, logged in or not, on paths at and
     * under {@code /c} and elsewhere
     * Expected result: a logged-in user on {@code /c} or under {@code /c/} gets the page that sends
     * the browser to {@code /dotAdmin/} with no 401; every other row gets the 401 page
     */
    @Test
    public void intercept_failedReferer_sends_logged_in_back_end_paths_to_back_end() throws Exception {

        final SecurityUtils securityUtils = mock(SecurityUtils.class);
        when(securityUtils.validateReferer(any())).thenReturn(false);
        final XSSPreventionWebInterceptor interceptor = new XSSPreventionWebInterceptor(securityUtils);

        final List<String> wrongDecisions = new ArrayList<>();
        for (final Object[] row : FAILED_REFERER_ROWS) {
            final String uri = (String) row[0];
            final boolean loggedIn = (Boolean) row[1];
            final boolean sentToBackEnd = (Boolean) row[2];

            final HttpServletRequest request = mock(HttpServletRequest.class, Mockito.withSettings().lenient());
            final HttpServletResponse response = mock(HttpServletResponse.class, Mockito.withSettings().lenient());
            final StringWriter body = new StringWriter();
            when(request.getRequestURI()).thenReturn(uri);
            when(request.getAttribute(WebKeys.USER)).thenReturn(loggedIn ? backEndUser() : null);
            when(response.getWriter()).thenReturn(new PrintWriter(body));

            if (Result.SKIP_NO_CHAIN != interceptor.intercept(request, response)) {
                wrongDecisions.add(uri + " was let through");
                continue;
            }
            final boolean gotBackEndPage = body.toString().contains("top.location.href='/dotAdmin/'");
            try {
                if (sentToBackEnd) {
                    verify(response, never()).setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                } else {
                    verify(response).setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                }
            } catch (final AssertionError e) {
                wrongDecisions.add(uri + (loggedIn ? " (logged in)" : " (anonymous)") + " wrong status");
                continue;
            }
            if (gotBackEndPage != sentToBackEnd) {
                wrongDecisions.add(uri + (loggedIn ? " (logged in)" : " (anonymous)") + " wrong page");
            }
        }

        assertTrue("Wrong decisions: " + wrongDecisions, wrongDecisions.isEmpty());
    }

    /**
     * Method to test: {@link XSSPreventionWebInterceptor#intercept}
     * Given scenario: a logged-in user on {@code /c} whose request passes the referer check
     * Expected result: the request continues and nothing is written to the response
     */
    @Test
    public void intercept_goodReferer_passes_through() throws Exception {

        final SecurityUtils securityUtils = mock(SecurityUtils.class);
        final HttpServletRequest request = mock(HttpServletRequest.class, Mockito.withSettings().lenient());
        final HttpServletResponse response = mock(HttpServletResponse.class);
        when(securityUtils.validateReferer(request)).thenReturn(true);
        when(request.getRequestURI()).thenReturn("/c");
        when(request.getAttribute(WebKeys.USER)).thenReturn(backEndUser());

        assertEquals(Result.NEXT, new XSSPreventionWebInterceptor(securityUtils).intercept(request, response));
        verify(response, never()).getWriter();
        verify(response, never()).setStatus(HttpServletResponse.SC_UNAUTHORIZED);
    }

    private static User backEndUser() {
        final User user = new User();
        user.setUserId("dotcms.org.1");
        user.setEmailAddress("admin@dotcms.com");
        return user;
    }
}
