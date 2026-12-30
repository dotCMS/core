package com.dotcms.graphql;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.dotcms.adminsite.AdminSiteAPI;
import com.dotcms.api.web.HttpServletRequestThreadLocal;
import com.dotcms.cms.login.LoginServiceAPI;
import com.dotcms.enterprise.license.LicenseManager;
import com.dotcms.filters.interceptor.Result;
import com.dotcms.mock.request.DotCMSMockRequest;
import com.dotcms.mock.request.DotCMSMockRequestWithSession;
import com.dotcms.mock.response.MockHttpWriterCaptureResponse;
import com.dotcms.rest.exception.SecurityException;
import com.dotmarketing.business.CacheLocator;
import com.dotmarketing.business.UserAPI;
import com.liferay.portal.util.CookieKeys;
import com.liferay.portal.util.WebKeys;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.Optional;
import java.util.function.Supplier;
import javax.servlet.http.Cookie;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.HttpSession;
import javax.ws.rs.core.Response;
import org.mockito.MockedConstruction;
import org.mockito.MockedStatic;
import org.junit.Test;

/**
 * Tests for the TTL, mutation and resolved-user handling in {@link GraphqlCacheWebInterceptor}.
 */
public class GraphqlCacheWebInterceptorTest {

    /** Cached content must not be read or written to the response after authentication is denied. */
    @Test
    public void cacheHitCannotBypassAuthentication() throws Exception {
        final GraphQLCache cache = mock(GraphQLCache.class);
        final LicenseManager license = mock(LicenseManager.class);
        final DotCMSMockRequest request = new DotCMSMockRequest();
        request.setMethod("POST");
        request.setContent("{\"query\":\"{ content { title } }\"}");
        request.addHeader("Authorization", "Basic synthetic-credential");
        final HttpServletResponse response = mock(HttpServletResponse.class);
        final StringWriter output = new StringWriter();
        when(response.getWriter()).thenReturn(new PrintWriter(output));
        when(license.isEnterprise()).thenReturn(true);
        when(cache.get(anyString())).thenReturn(Optional.of("{\"data\":\"private-content\"}"));
        final SecurityException denial = new SecurityException("Unauthorized", Response.Status.UNAUTHORIZED);

        try (MockedStatic<CacheLocator> caches = mockStatic(CacheLocator.class);
             MockedStatic<LicenseManager> licenses = mockStatic(LicenseManager.class);
             MockedConstruction<DotGraphQLContextBuilder> contexts = mockConstruction(
                     DotGraphQLContextBuilder.class, (context, ignored) ->
                             when(context.build(any(HttpServletRequest.class), any(HttpServletResponse.class)))
                                     .thenThrow(denial))) {
            caches.when(CacheLocator::getGraphQLCache).thenReturn(cache);
            licenses.when(LicenseManager::getInstance).thenReturn(license);

            assertSame(denial, assertThrows(SecurityException.class,
                    () -> new GraphqlCacheWebInterceptor().intercept(request, response)));
            assertEquals("", output.toString());
            verify(cache, never()).get(anyString());
            verify(contexts.constructed().get(0)).build(request, response);
        }
    }

    /** Refresh must use the caller's site eligibility and restore the worker's request on failure. */
    @Test
    public void refreshScopesRequest() throws Exception {
        final GraphQLCache cache = mock(GraphQLCache.class);
        final LicenseManager license = mock(LicenseManager.class);
        when(license.isEnterprise()).thenReturn(true);
        when(cache.getAndRefresh(anyString(), any(), any())).thenAnswer(call ->
                Optional.of(call.<Supplier<String>>getArgument(1).get()));

        final DotCMSMockRequest request = new DotCMSMockRequestWithSession(null, true);
        request.setMethod("POST");
        request.setContent("{\"query\":\"{ content { title } }\"}");
        request.addHeader(GraphqlCacheWebInterceptor.GRAPHQL_CACHE_REFRESH_PARAM, "true");
        request.setAttribute(AdminSiteAPI._ADMIN_SITE_HOST_REQUESTED, false);

        final HttpServletRequestThreadLocal local = HttpServletRequestThreadLocal.INSTANCE;
        final HttpServletRequest previous = local.getRequest();
        final IllegalStateException failure = new IllegalStateException("Replay failed");
        try (MockedStatic<CacheLocator> caches = mockStatic(CacheLocator.class);
             MockedStatic<LicenseManager> licenses = mockStatic(LicenseManager.class);
             MockedConstruction<DotGraphQLContextBuilder> contexts = mockConstruction(DotGraphQLContextBuilder.class);
             MockedConstruction<DotGraphQLHttpServlet> servlets = mockConstruction(DotGraphQLHttpServlet.class,
                     (servlet, ignored) -> doAnswer(call -> {
                         assertSame(call.getArgument(0), local.getRequest());
                         assertTrue(local.getRequest().isSecure());
                         assertNull(local.getRequest().getSession(false));
                         assertEquals(Boolean.FALSE, local.getRequest().getAttribute(AdminSiteAPI._ADMIN_SITE_HOST_REQUESTED));
                         throw failure;
                     }).when(servlet).doPost(any(), any()))) {
            caches.when(CacheLocator::getGraphQLCache).thenReturn(cache);
            licenses.when(LicenseManager::getInstance).thenReturn(license);
            local.setRequest(request);

            assertSame(failure, assertThrows(IllegalStateException.class,
                    () -> new GraphqlCacheWebInterceptor().intercept(request, mock(HttpServletResponse.class))));
            assertSame(request, local.getRequest());
        } finally {
            local.setRequest(previous);
        }
    }

    /** A remember-me-only request must reach AutoLoginFilter with its body untouched. */
    @Test
    public void rememberMeOnlyRequestBypassesCacheUntilAutoLogin() throws Exception {
        final GraphQLCache cache = mock(GraphQLCache.class);
        final LicenseManager license = mock(LicenseManager.class);
        when(license.isEnterprise()).thenReturn(true);
        final DotCMSMockRequest request = spy(new DotCMSMockRequest());
        final String body = "{\"query\":\"{ content { title } }\"}";
        request.setMethod("POST");
        request.setContent(body);
        when(request.getCookies()).thenReturn(new Cookie[] {
                new Cookie(CookieKeys.REMEMBER_ME_COOKIE.get(), "synthetic-remember-me")});
        final HttpServletResponse response = mock(HttpServletResponse.class);

        try (MockedStatic<CacheLocator> caches = mockStatic(CacheLocator.class);
             MockedStatic<LicenseManager> licenses = mockStatic(LicenseManager.class);
             MockedConstruction<DotGraphQLContextBuilder> contexts = mockConstruction(
                     DotGraphQLContextBuilder.class)) {
            caches.when(CacheLocator::getGraphQLCache).thenReturn(cache);
            licenses.when(LicenseManager::getInstance).thenReturn(license);

            assertSame(Result.NEXT, new GraphqlCacheWebInterceptor().intercept(request, response));
            assertTrue(contexts.constructed().isEmpty());
            verify(cache, never()).get(anyString());
            verify(request, never()).getReader();
            assertEquals(body, request.getReader().readLine());
        }
    }

    /**
     * A request whose session is due to renew its login cookie is not answered from the cache, so
     * it reaches AutoLoginFilter, where the renewal happens. It is still authenticated and marked
     * as uncached, so its response is not stored either.
     */
    @Test
    public void dueLoginCookieRenewalSkipsTheCache() throws Exception {
        final GraphQLCache cache = mock(GraphQLCache.class);
        final LicenseManager license = mock(LicenseManager.class);
        when(license.isEnterprise()).thenReturn(true);
        final DotCMSMockRequest request = dueRenewalRequest();
        when(cache.get(anyString())).thenReturn(Optional.of("{\"data\":\"cached\"}"));

        try (MockedStatic<CacheLocator> caches = mockStatic(CacheLocator.class);
             MockedStatic<LicenseManager> licenses = mockStatic(LicenseManager.class);
             MockedConstruction<DotGraphQLContextBuilder> contexts = mockConstruction(
                     DotGraphQLContextBuilder.class)) {
            caches.when(CacheLocator::getGraphQLCache).thenReturn(cache);
            licenses.when(LicenseManager::getInstance).thenReturn(license);

            final Result result = new GraphqlCacheWebInterceptor().intercept(request,
                    mock(HttpServletResponse.class));

            assertFalse(Result.SKIP_NO_CHAIN == result);
            verify(cache, never()).get(anyString());
            verify(contexts.constructed().get(0)).build(any(HttpServletRequest.class),
                    any(HttpServletResponse.class));
            assertEquals(Boolean.TRUE, request.getAttribute(GraphqlCacheWebInterceptor.GRAPHQL_BYPASS_CACHE));
            assertTrue(request.getAttribute(GraphqlCacheWebInterceptor.GRAPHQL_CACHE_KEY) instanceof String);
        }
    }

    /**
     * A credentialed request with {@code dotcachettl=-1} still removes its cache entry when it is
     * also due to renew the login cookie, and its response is not stored.
     */
    @Test
    public void dueLoginCookieRenewal_stillInvalidatesTheEntry() throws Exception {
        final GraphQLCache cache = mock(GraphQLCache.class);
        final LicenseManager license = mock(LicenseManager.class);
        when(license.isEnterprise()).thenReturn(true);
        final DotCMSMockRequest request = dueRenewalRequest();
        request.addHeader("dotcachettl", "-1");
        final HttpServletResponse response = mock(HttpServletResponse.class);
        when(response.getStatus()).thenReturn(HttpServletResponse.SC_OK);
        when(response.getWriter()).thenReturn(new PrintWriter(new StringWriter()));

        try (MockedStatic<CacheLocator> caches = mockStatic(CacheLocator.class);
             MockedStatic<LicenseManager> licenses = mockStatic(LicenseManager.class);
             MockedConstruction<DotGraphQLContextBuilder> contexts = mockConstruction(
                     DotGraphQLContextBuilder.class)) {
            caches.when(CacheLocator::getGraphQLCache).thenReturn(cache);
            licenses.when(LicenseManager::getInstance).thenReturn(license);
            final GraphqlCacheWebInterceptor interceptor = new GraphqlCacheWebInterceptor();

            final Result result = interceptor.intercept(request, response);
            final String key = (String) request.getAttribute(GraphqlCacheWebInterceptor.GRAPHQL_CACHE_KEY);
            assertEquals(Boolean.TRUE, request.getAttribute(GraphqlCacheWebInterceptor.GRAPHQL_CACHE_CREDENTIALED));
            ((MockHttpWriterCaptureResponse) result.getResponse()).writer.write("{\"data\":{\"content\":[]}}");
            interceptor.afterIntercept(result.getRequest(), result.getResponse());

            verify(cache).remove(key);
            verify(cache, never()).put(anyString(), anyString(), anyLong());
            verify(cache, never()).put(anyString(), anyString());
        }
    }

    /**
     * A request whose session names a user that did not resolve for this request (the record
     * could not be read, so the id stays for a retry) is not answered from the cache: its key is
     * credentialed for that user, and an entry under it may hold that user's data, which this
     * request is not entitled to until the user resolves again. It runs uncached, like a request
     * due to renew its login cookie, and its response is not stored either, as for any credential
     * the servlet cannot resolve.
     */
    @Test
    public void unresolvedSessionUserSkipsTheCache() throws Exception {
        final GraphQLCache cache = mock(GraphQLCache.class);
        final LicenseManager license = mock(LicenseManager.class);
        when(license.isEnterprise()).thenReturn(true);
        final DotCMSMockRequest request = sessionUserRequest();
        when(cache.get(anyString())).thenReturn(Optional.of("{\"data\":\"cached-for-session-user\"}"));
        final HttpServletResponse response = mock(HttpServletResponse.class);
        final StringWriter output = new StringWriter();
        when(response.getWriter()).thenReturn(new PrintWriter(output));

        try (MockedStatic<CacheLocator> caches = mockStatic(CacheLocator.class);
             MockedStatic<LicenseManager> licenses = mockStatic(LicenseManager.class);
             MockedConstruction<DotGraphQLContextBuilder> contexts = mockConstruction(
                     DotGraphQLContextBuilder.class)) {
            caches.when(CacheLocator::getGraphQLCache).thenReturn(cache);
            licenses.when(LicenseManager::getInstance).thenReturn(license);

            final Result result = new GraphqlCacheWebInterceptor().intercept(request, response);

            assertFalse(Result.SKIP_NO_CHAIN == result);
            assertEquals("", output.toString());
            verify(cache, never()).get(anyString());
            verify(contexts.constructed().get(0)).build(request, response);
            assertEquals(Boolean.TRUE, request.getAttribute(GraphqlCacheWebInterceptor.GRAPHQL_BYPASS_CACHE));
        }
    }

    /**
     * The same request is answered from the cache once its session user resolves: the context
     * builder marks the request with the resolved user id, as the authentication does, and the
     * entry under the user's key is served.
     */
    @Test
    public void resolvedSessionUserIsServedFromTheCache() throws Exception {
        final GraphQLCache cache = mock(GraphQLCache.class);
        final LicenseManager license = mock(LicenseManager.class);
        when(license.isEnterprise()).thenReturn(true);
        final DotCMSMockRequest request = sessionUserRequest();
        final String cached = "{\"data\":\"cached-for-session-user\"}";
        when(cache.get(anyString())).thenReturn(Optional.of(cached));
        final HttpServletResponse response = mock(HttpServletResponse.class);
        final StringWriter output = new StringWriter();
        when(response.getWriter()).thenReturn(new PrintWriter(output));

        try (MockedStatic<CacheLocator> caches = mockStatic(CacheLocator.class);
             MockedStatic<LicenseManager> licenses = mockStatic(LicenseManager.class);
             MockedConstruction<DotGraphQLContextBuilder> contexts = mockConstruction(
                     DotGraphQLContextBuilder.class, (context, ignored) ->
                             when(context.build(any(HttpServletRequest.class), any(HttpServletResponse.class)))
                                     .thenAnswer(invocation -> {
                                         invocation.<HttpServletRequest>getArgument(0)
                                                 .setAttribute(WebKeys.USER_ID, "session-user");
                                         return null;
                                     }))) {
            caches.when(CacheLocator::getGraphQLCache).thenReturn(cache);
            licenses.when(LicenseManager::getInstance).thenReturn(license);

            final Result result = new GraphqlCacheWebInterceptor().intercept(request, response);

            assertSame(Result.SKIP_NO_CHAIN, result);
            assertEquals(cached, output.toString());
            verify(cache).get(anyString());
        }
    }

    /**
     * A GraphQL POST from a session that holds a user id and no login cookie.
     */
    private static DotCMSMockRequest sessionUserRequest() {
        final DotCMSMockRequest request = spy(new DotCMSMockRequest());
        request.setMethod("POST");
        request.setContent("{\"query\":\"{ content { title } }\"}");
        final HttpSession session = mock(HttpSession.class);
        when(session.getAttribute(WebKeys.USER_ID)).thenReturn("session-user");
        when(request.getSession(false)).thenReturn(session);
        return request;
    }

    /**
     * A GraphQL POST from a logged-in session whose login cookie renewal is due.
     */
    private static DotCMSMockRequest dueRenewalRequest() {
        final DotCMSMockRequest request = spy(new DotCMSMockRequest());
        request.setMethod("POST");
        request.setContent("{\"query\":\"{ content { title } }\"}");
        final HttpSession session = mock(HttpSession.class);
        when(session.getAttribute(WebKeys.USER_ID)).thenReturn("session-user");
        when(session.getAttribute(LoginServiceAPI.SESSION_LOGIN_TOKEN_RENEW_AT))
                .thenReturn(System.currentTimeMillis() - 1_000L);
        when(request.getSession(false)).thenReturn(session);
        return request;
    }

    /**
     * Method to test: {@link GraphqlCacheWebInterceptor#capTTL(int, int)}
     * Given Scenario: a requested TTL above the configured maximum
     * ExpectedResult: the maximum is applied
     */
    @Test
    public void capTTL_capsValuesAboveTheMaximum() {
        assertEquals(3600, GraphqlCacheWebInterceptor.capTTL(999999, 3600));
        assertEquals(3600, GraphqlCacheWebInterceptor.capTTL(3601, 3600));
    }

    /**
     * Method to test: {@link GraphqlCacheWebInterceptor#capTTL(int, int)}
     * Given Scenario: a requested TTL at or below the configured maximum
     * ExpectedResult: the requested value is kept
     */
    @Test
    public void capTTL_keepsValuesWithinTheMaximum() {
        assertEquals(15, GraphqlCacheWebInterceptor.capTTL(15, 3600));
        assertEquals(3600, GraphqlCacheWebInterceptor.capTTL(3600, 3600));
    }

    /**
     * Method to test: {@link GraphqlCacheWebInterceptor#capTTL(int, int)}
     * Given Scenario: the bypass (0) and invalidate (-1) values
     * ExpectedResult: they are returned unchanged so they keep their meaning
     */
    @Test
    public void capTTL_keepsSpecialValues() {
        assertEquals(0, GraphqlCacheWebInterceptor.capTTL(0, 3600));
        assertEquals(GraphqlCacheWebInterceptor.INVALIDATE_CACHE,
                GraphqlCacheWebInterceptor.capTTL(GraphqlCacheWebInterceptor.INVALIDATE_CACHE, 3600));
    }

    /**
     * Method to test: {@link GraphqlCacheWebInterceptor#capTTL(int, int)}
     * Given Scenario: a non-positive maximum
     * ExpectedResult: no cap is applied
     */
    @Test
    public void capTTL_nonPositiveMaximumDisablesTheCap() {
        assertEquals(999999, GraphqlCacheWebInterceptor.capTTL(999999, 0));
        assertEquals(999999, GraphqlCacheWebInterceptor.capTTL(999999, -1));
    }

    /**
     * Method to test: {@link GraphqlCacheWebInterceptor#isMutation(String)}
     * Given Scenario: bodies that run a mutation, as a single operation, as the selected one of
     * several, as a raw document and inside a batch
     * ExpectedResult: all of them are flagged
     */
    @Test
    public void isMutation_flagsBodiesThatRunAMutation() {
        assertTrue(GraphqlCacheWebInterceptor.isMutation(
                "{\"query\":\"mutation { publish(id: \\\"1\\\") { title } }\"}"));
        assertTrue(GraphqlCacheWebInterceptor.isMutation(
                "{\"query\":\"query Pages { page(url: \\\"/\\\") { title } }\\nmutation Publish { publish(id: \\\"1\\\") { title } }\",\"operationName\":\"Publish\"}"));
        assertTrue(GraphqlCacheWebInterceptor.isMutation(
                "mutation { publish(id: \"1\") { title } }"));
        assertTrue(GraphqlCacheWebInterceptor.isMutation(
                "[{\"query\":\"{ BlogCollection { title } }\"},{\"query\":\"mutation { publish(id: \\\"1\\\") { title } }\"}]"));
    }

    /**
     * Method to test: {@link GraphqlCacheWebInterceptor#isMutation(String)}
     * Given Scenario: queries, including ones that carry the word in a literal, a variable or an
     * unselected operation
     * ExpectedResult: none of them is flagged
     */
    @Test
    public void isMutation_ignoresQueriesThatOnlyMentionTheWord() {
        assertFalse(GraphqlCacheWebInterceptor.isMutation(
                "{\"query\":\"{ BlogCollection { title } }\"}"));
        assertFalse(GraphqlCacheWebInterceptor.isMutation(
                "{\"query\":\"{ BlogCollection(query: \\\"+title:mutation\\\") { title } }\"}"));
        assertFalse(GraphqlCacheWebInterceptor.isMutation(
                "{\"query\":\"query Search($text: String) { BlogCollection(query: $text) { title } }\",\"variables\":{\"text\":\"mutation\"}}"));
        assertFalse(GraphqlCacheWebInterceptor.isMutation(
                "{\"query\":\"query Pages { page(url: \\\"/\\\") { title } }\\nmutation Publish { publish(id: \\\"1\\\") { title } }\",\"operationName\":\"Pages\"}"));
        assertFalse(GraphqlCacheWebInterceptor.isMutation(
                "{ mutation: BlogCollection { title } }"));
    }

    /**
     * Method to test: {@link GraphqlCacheWebInterceptor#resolvedToUser(HttpServletRequest)}
     * Given Scenario: the servlet left no user, the anonymous user, or a real user on the request
     * ExpectedResult: only the real user counts as resolved
     */
    @Test
    public void resolvedToUser_requiresARealUser() {
        final HttpServletRequest request = mock(HttpServletRequest.class);
        assertFalse(GraphqlCacheWebInterceptor.resolvedToUser(request));

        when(request.getAttribute(WebKeys.USER_ID)).thenReturn(UserAPI.CMS_ANON_USER_ID);
        assertFalse(GraphqlCacheWebInterceptor.resolvedToUser(request));

        when(request.getAttribute(WebKeys.USER_ID)).thenReturn("dotcms.org.1");
        assertTrue(GraphqlCacheWebInterceptor.resolvedToUser(request));
    }

    /**
     * Method to test: {@link GraphqlCacheWebInterceptor#isMutation(String)}
     * Given Scenario: a body that is not a GraphQL document
     * ExpectedResult: it is kept out of the cache
     */
    @Test
    public void isMutation_flagsUnparseableBodies() {
        assertTrue(GraphqlCacheWebInterceptor.isMutation("{\"query\":\"{ Blog\"}"));
        assertTrue(GraphqlCacheWebInterceptor.isMutation("not a document"));
    }
}
