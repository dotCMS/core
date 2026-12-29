package com.dotcms.inference.rest;

import com.dotcms.ai.AiTest;
import com.dotcms.auth.providers.jwt.beans.ApiToken;
import com.dotcms.datagen.SiteDataGen;
import com.dotcms.datagen.UserDataGen;
import com.dotcms.inference.rest.view.ChatCompletionRequestView;
import com.dotcms.inference.rest.view.ChatCompletionRequestView.MessageView;
import com.dotcms.inference.rest.view.ChatCompletionView;
import com.dotcms.inference.rest.view.InferenceErrorView;
import com.dotcms.inference.rest.view.ModelListView;
import com.dotcms.util.IntegrationTestInitService;
import com.dotcms.util.network.IPUtils;
import com.dotmarketing.beans.Host;
import com.dotmarketing.business.APILocator;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.liferay.portal.model.User;
import org.junit.After;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.HttpSession;
import javax.ws.rs.WebApplicationException;
import javax.ws.rs.core.Response;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Specifies who may call {@code /api/inference/v1} and on whose behalf — the authentication and
 * site-authorization half of User Story 3.
 *
 * <p>The three requirements pull in different directions on purpose, and each is only meaningful
 * next to the others:</p>
 *
 * <ul>
 *     <li>The credential is a dotCMS API token presented as a bearer, or a back-end user's
 *     logged-in session. When a request carries both, the session decides who the caller is, as
 *     it does elsewhere. Anonymous callers are refused. What keeps a session usable only from
 *     dotCMS's own pages is that this family emits no cross-origin headers.</li>
 *     <li>Backend and frontend users are both admitted, because a site calling AI on behalf of a
 *     visitor is a supported use case, but a front-end user only with their own token: a
 *     front-end session alone is refused, so a visitor cannot spend the site's AI budget from a
 *     page of the site with their cookie.</li>
 *     <li>But the moment a caller names a site explicitly, READ on that site is enforced,
 *     and a caller who lacks it is refused. This is the one check that stands between an
 *     authenticated caller and another site's credentials.</li>
 * </ul>
 *
 * <p>Every refusal is rendered as an {@link InferenceErrorView}, so that a standard client can
 * deserialize it with no adapter. The anonymous-caller test still accepts a thrown
 * {@link WebApplicationException} as well, because the surrounding authentication handshake may
 * refuse before the resource body runs and either is a valid refusal.</p>
 */
public class InferenceAuthorizationTest {

    /** Path an OpenAI-compatible provider serves completions on. */
    private static final String COMPLETIONS_PATH = "/chat/completions";

    private static final String REQUEST_URI = "/api/inference/v1/chat/completions";

    /** The chat model the site under test is configured with. */
    private static final String CHAT_MODEL = "gpt-4o-mini";

    private static final String ERROR_TYPE_INVALID_REQUEST = "invalid_request_error";

    /** What the stubbed provider answers whenever a call gets that far. */
    private static final String PROVIDER_RESPONSE = """
            {
              "id": "chatcmpl-auth-1",
              "object": "chat.completion",
              "created": 1789000000,
              "model": "gpt-4o-mini",
              "choices": [
                {
                  "index": 0,
                  "message": {"role": "assistant", "content": "Answered."},
                  "finish_reason": "stop"
                }
              ],
              "usage": {"prompt_tokens": 10, "completion_tokens": 2, "total_tokens": 12}
            }
            """;

    private static WireMockServer wireMockServer;

    /** A backend user who is also an administrator, so site READ is never the thing under test. */
    private static User backendUser;
    private static String backendBearerToken;

    /** A frontend-only user: authenticated, unprivileged, and admitted all the same. */
    private static User frontendUser;
    private static String frontendBearerToken;

    /** A backend user who is not an administrator, and so cannot read an arbitrary site. */
    private static User unprivilegedUser;
    private static String unprivilegedBearerToken;

    private Host host;

    private final ChatCompletionsResource resource = new ChatCompletionsResource();

    @BeforeClass
    public static void beforeClass() throws Exception {
        IntegrationTestInitService.getInstance().init();
        IPUtils.disabledIpPrivateSubnet(true);
        wireMockServer = AiTest.prepareWireMock();
        stubProvider();

        // Two roles, not one. WebResource.checkRolePermissions matches DOTCMS_BACK_END_USER by
        // key and does not walk inheritance, so being an administrator does not imply it; the
        // administrator role is separately what grants READ on a site.
        backendUser = new UserDataGen()
                .roles(APILocator.getRoleAPI().loadBackEndUserRole(),
                        APILocator.getRoleAPI().loadCMSAdminRole())
                .nextPersisted();
        backendBearerToken = bearerTokenFor(backendUser);

        frontendUser = new UserDataGen()
                .roles(APILocator.getRoleAPI().loadFrontEndUserRole())
                .nextPersisted();
        frontendBearerToken = bearerTokenFor(frontendUser);

        // Deliberately no administrator role: this user passes authentication and the role gate,
        // and then fails on site READ, which is exactly where the boundary lies.
        unprivilegedUser = new UserDataGen()
                .roles(APILocator.getRoleAPI().loadBackEndUserRole())
                .nextPersisted();
        unprivilegedBearerToken = bearerTokenFor(unprivilegedUser);
    }

    @AfterClass
    public static void afterClass() {
        wireMockServer.stop();
        IPUtils.disabledIpPrivateSubnet(false);
    }

    @Before
    public void before() throws Exception {
        host = new SiteDataGen()
                .name("inference-auth-" + UUID.randomUUID() + ".dotcms.com")
                .nextPersisted();
        AiTest.aiAppSecretsWithProviderConfig(
                host, AiTest.providerConfigJson(AiTest.PORT, CHAT_MODEL));
        wireMockServer.resetRequests();
    }

    @After
    public void after() throws Exception {
        AiTest.removeAiAppSecrets(host);
    }

    /**
     * Given a request carrying no credential at all
     * When a completion is requested
     * Then it is refused as unauthorized
     *
     * <p>The refusal carries the standard error shape, as the contract's status table
     * requires of a 401 — a caller's client library should be able to deserialize a refusal into
     * its own error type exactly as it would a success. Accepts a thrown
     * {@link WebApplicationException} too, since the surrounding authentication handshake may
     * refuse before the resource body runs and either is a valid refusal.</p>
     */
    @Test
    public void test_completions_withNoCredential_isUnauthorized() {
        final HttpServletRequest request = mockRequest(host.getHostname(), null);

        try {
            final Response response =
                    resource.completions(request, mockResponse(), null, completionFor(CHAT_MODEL));
            assertEquals("An anonymous request must be refused as unauthorized",
                    Response.Status.UNAUTHORIZED.getStatusCode(), response.getStatus());
            assertTrue("a refusal carries the standard error shape",
                    response.getEntity() instanceof InferenceErrorView);
        } catch (final WebApplicationException e) {
            assertEquals(Response.Status.UNAUTHORIZED.getStatusCode(),
                    e.getResponse().getStatus());
        }
    }

    /**
     * Given a request authenticated by a logged-in session and no bearer token, and otherwise
     * entirely valid
     * When a completion is requested
     * Then it is served
     *
     * <p>This family authenticates the way every other dotCMS REST endpoint does, so dotCMS's own
     * back-office pages can call it with the session they already hold instead of minting a
     * token. Cross-origin pages still cannot, because the family emits no CORS headers.</p>
     */
    @Test
    public void test_completions_withSessionCredentialOnly_isAccepted() {
        final HttpServletRequest request = mockRequest(host.getHostname(), null);
        givenSessionAuthenticatedAs(request, backendUser);

        final Response response = resource.completions(
                request, mockResponse(), null, completionFor(CHAT_MODEL));

        assertNotNull(response);
        assertEquals("A logged-in session must authenticate this family",
                200, response.getStatus());
        assertTrue(response.getEntity() instanceof ChatCompletionView);
    }

    /**
     * Given a request authenticated by a front-end user's logged-in session and no bearer token
     * When a completion is requested
     * Then it is refused as unauthorized, in the standard error shape
     *
     * <p>The session is for back-end users only. A site visitor with an account would otherwise
     * spend the site's AI budget from any page of the site with the cookie their browser already
     * holds; a front-end user needs a deliberately issued token, as before session auth.</p>
     */
    @Test
    public void test_completions_withFrontendSessionOnly_isUnauthorized() {
        final HttpServletRequest request = mockRequest(host.getHostname(), null);
        givenSessionAuthenticatedAs(request, frontendUser);

        final Response response = resource.completions(
                request, mockResponse(), null, completionFor(CHAT_MODEL));

        assertEquals("A front-end session must not authenticate this family",
                Response.Status.UNAUTHORIZED.getStatusCode(), response.getStatus());
        assertTrue("a refusal carries the standard error shape",
                response.getEntity() instanceof InferenceErrorView);
        assertEquals(ERROR_TYPE_INVALID_REQUEST,
                ((InferenceErrorView) response.getEntity()).error().type());
    }

    /**
     * Given a request carrying a front-end user's session and a bearer header that authenticates
     * nobody
     * When a completion is requested
     * Then it is refused: a token that does not name the session's front-end user does not admit it
     */
    @Test
    public void test_completions_withFrontendSessionAndUnauthenticatedBearer_isUnauthorized() {
        final HttpServletRequest request =
                mockRequest(host.getHostname(), "Bearer not-a-real-token");
        givenSessionAuthenticatedAs(request, frontendUser);

        final Response response = resource.completions(
                request, mockResponse(), null, completionFor(CHAT_MODEL));

        assertEquals(Response.Status.UNAUTHORIZED.getStatusCode(), response.getStatus());
        assertTrue(response.getEntity() instanceof InferenceErrorView);
    }

    /**
     * Given a request carrying a front-end user's session and that same user's own bearer token
     * When a completion is requested
     * Then it is served: the token authenticates the front-end user, as before session auth
     */
    @Test
    public void test_completions_withFrontendSessionAndOwnToken_isAccepted() {
        final HttpServletRequest request = mockRequest(host.getHostname(), frontendBearerToken);
        givenSessionAuthenticatedAs(request, frontendUser);

        final Response response = resource.completions(
                request, mockResponse(), null, completionFor(CHAT_MODEL));

        assertEquals(200, response.getStatus());
        assertTrue(response.getEntity() instanceof ChatCompletionView);
    }

    /**
     * Given an authenticated caller who cannot read the site they name explicitly
     * When a completion is requested with that site as the override
     * Then it is refused as forbidden, in the standard error shape, naming the offending field
     *
     * <p>The caller authenticates and clears the role gate; what stops them is READ on the
     * site whose credentials they asked to spend.</p>
     */
    @Test
    public void test_completions_withOverrideForUnreadableSite_isForbidden() {
        final HttpServletRequest request =
                mockRequest(host.getHostname(), unprivilegedBearerToken);

        final Response response = resource.completions(
                request, mockResponse(), host.getIdentifier(), completionFor(CHAT_MODEL));

        assertNotNull(response);
        assertEquals(Response.Status.FORBIDDEN.getStatusCode(), response.getStatus());
        assertTrue(response.getEntity() instanceof InferenceErrorView);

        final InferenceErrorView errorView = (InferenceErrorView) response.getEntity();
        assertNotNull(errorView.error());
        assertEquals(ERROR_TYPE_INVALID_REQUEST, errorView.error().type());
        assertEquals("siteId", errorView.error().param());
    }

    /**
     * Given a backend user authenticated by bearer token
     * When a completion is requested
     * Then it is served
     *
     * <p>Stated alongside the frontend case because the rule is that
     * <em>both</em> are admitted; either one alone would be satisfied by a rule that excluded the
     * other.</p>
     */
    @Test
    public void test_completions_withBackendUser_isAccepted() {
        final HttpServletRequest request = mockRequest(host.getHostname(), backendBearerToken);

        final Response response = resource.completions(
                request, mockResponse(), null, completionFor(CHAT_MODEL));

        assertNotNull(response);
        assertEquals(200, response.getStatus());
        assertTrue(response.getEntity() instanceof ChatCompletionView);
    }

    /**
     * Given a frontend user authenticated by bearer token
     * When a completion is requested
     * Then it is served
     *
     * <p>A site calling AI on behalf of a visitor is a supported use case,
     * so the bar on this family is authentication, not privilege.</p>
     */
    @Test
    public void test_completions_withFrontendUser_isAccepted() {
        final HttpServletRequest request = mockRequest(host.getHostname(), frontendBearerToken);

        final Response response = resource.completions(
                request, mockResponse(), null, completionFor(CHAT_MODEL));

        assertNotNull(response);
        assertEquals(200, response.getStatus());
        assertTrue(response.getEntity() instanceof ChatCompletionView);
    }

    /**
     * Given a request authenticated by a back-end user's logged-in session and no bearer token
     * When the site's models are listed
     * Then the list is served, naming the site's chat model
     *
     * <p>The agent screen reads this list with the session it already holds. Each resource of the
     * family authenticates on its own, so the completions cases above say nothing about this one.</p>
     */
    @Test
    public void test_models_withBackendSessionOnly_isAccepted() {
        final HttpServletRequest request = mockRequest(host.getHostname(), null);
        givenSessionAuthenticatedAs(request, backendUser);

        final Response response = new ModelsResource().models(request, mockResponse(), null);

        assertEquals("A back-end session must authenticate the models listing",
                200, response.getStatus());
        assertTrue(response.getEntity() instanceof ModelListView);
        assertTrue("the listing names the site's chat model",
                ((ModelListView) response.getEntity()).data().stream()
                        .anyMatch(model -> CHAT_MODEL.equals(model.id())));
    }

    /**
     * Given a request authenticated by a front-end user's logged-in session and no bearer token
     * When the site's models are listed
     * Then it is refused as unauthorized, in the standard error shape
     */
    @Test
    public void test_models_withFrontendSessionOnly_isUnauthorized() {
        final HttpServletRequest request = mockRequest(host.getHostname(), null);
        givenSessionAuthenticatedAs(request, frontendUser);

        final Response response = new ModelsResource().models(request, mockResponse(), null);

        assertUnauthorized("A front-end session must not list the site's models", response);
    }

    /**
     * Given a request authenticated by a front-end user's logged-in session and no bearer token
     * When embeddings are requested
     * Then it is refused as unauthorized before the request itself is read
     */
    @Test
    public void test_embeddings_withFrontendSessionOnly_isUnauthorized() {
        final HttpServletRequest request = mockRequest(host.getHostname(), null);
        givenSessionAuthenticatedAs(request, frontendUser);

        final Response response =
                new EmbeddingsResource().embeddings(request, mockResponse(), null, null);

        assertUnauthorized("A front-end session must not request embeddings", response);
    }

    /**
     * Given a request authenticated by a front-end user's logged-in session and no bearer token
     * When an image is requested
     * Then it is refused as unauthorized before the request itself is read
     */
    @Test
    public void test_images_withFrontendSessionOnly_isUnauthorized() {
        final HttpServletRequest request = mockRequest(host.getHostname(), null);
        givenSessionAuthenticatedAs(request, frontendUser);

        final Response response =
                new ImagesResource().generations(request, mockResponse(), null, null);

        assertUnauthorized("A front-end session must not generate images", response);
    }

    /**
     * Asserts a 401 in the standard error shape.
     *
     * @param message  what the refusal protects, shown when the status is wrong
     * @param response the response to check
     */
    private static void assertUnauthorized(final String message, final Response response) {
        assertEquals(message, Response.Status.UNAUTHORIZED.getStatusCode(), response.getStatus());
        assertTrue("a refusal carries the standard error shape",
                response.getEntity() instanceof InferenceErrorView);
        assertEquals(ERROR_TYPE_INVALID_REQUEST,
                ((InferenceErrorView) response.getEntity()).error().type());
    }

    /** Answers every completion that gets as far as the provider with the same finished response. */
    private static void stubProvider() {
        wireMockServer.stubFor(post(urlPathEqualTo(COMPLETIONS_PATH))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody(PROVIDER_RESPONSE)));
    }

    /**
     * @param user the caller to mint a credential for
     * @return the {@code Authorization} header value carrying that caller's API token
     */
    private static String bearerTokenFor(final User user) throws Exception {
        final ApiToken apiToken = APILocator.getApiTokenAPI().persistApiToken(
                user.getUserId(),
                Date.from(Instant.now().plus(Duration.ofDays(1))),
                APILocator.systemUser().getUserId(),
                "127.0.0.1");
        return "Bearer " + APILocator.getApiTokenAPI().getJWT(apiToken, user);
    }

    /**
     * @param model the model to ask for
     * @return the smallest well-formed completion request
     */
    private static ChatCompletionRequestView completionFor(final String model) {
        return new ChatCompletionRequestView(
                model,
                List.of(new MessageView("user", "May I call you?", null, null, null)),
                null, null, null, null, null, null, null, null, null, null);
    }

    /**
     * Gives the request a logged-in session, the way a browser carrying a dotCMS session cookie
     * would present itself to the servlet layer.
     *
     * @param request the request to attach the session to
     * @param user    the user the session is logged in as
     */
    private static void givenSessionAuthenticatedAs(final HttpServletRequest request,
                                                    final User user) {
        final HttpSession session = mock(HttpSession.class);
        when(session.getAttribute(com.liferay.portal.util.WebKeys.USER)).thenReturn(user);
        when(session.getAttribute(com.liferay.portal.util.WebKeys.USER_ID))
                .thenReturn(user.getUserId());
        when(request.getSession(false)).thenReturn(session);
        when(request.getSession()).thenReturn(session);
    }

    /**
     * Builds a request arriving at a given host name, with or without a bearer credential.
     *
     * <p>Request attributes are backed by a real map rather than left as mock no-ops, because the
     * authentication handshake publishes the resolved caller as an attribute and a mock that
     * forgot it would not behave like a servlet container.</p>
     *
     * @param serverName  the host name the request arrives on
     * @param bearerToken the {@code Authorization} header value, or null for no credential
     * @return the mocked request
     */
    private static HttpServletRequest mockRequest(final String serverName,
                                                  final String bearerToken) {
        final HttpServletRequest request = mock(HttpServletRequest.class);
        final Map<String, Object> attributes = new HashMap<>();

        when(request.getRequestURI()).thenReturn(REQUEST_URI);
        when(request.getRequestURL())
                .thenReturn(new StringBuffer("http://" + serverName + REQUEST_URI));
        when(request.getMethod()).thenReturn("POST");
        when(request.getRemoteAddr()).thenReturn("127.0.0.1");
        when(request.getServerName()).thenReturn(serverName);
        when(request.getHeader("Authorization")).thenReturn(bearerToken);

        doAnswer(invocation -> attributes.put(invocation.getArgument(0), invocation.getArgument(1)))
                .when(request).setAttribute(anyString(), any());
        when(request.getAttribute(anyString()))
                .thenAnswer(invocation -> attributes.get(invocation.getArgument(0)));

        return request;
    }

    private static HttpServletResponse mockResponse() {
        return mock(HttpServletResponse.class);
    }

    /**
     * Given a request carrying both a live session and an {@code Authorization} header whose
     * token authenticates nobody
     * When a completion is requested
     * Then it is served as the session's user
     *
     * <p>The session is read before any header, as on every other dotCMS REST endpoint, so the
     * token is never examined. A 200 here can only mean the session authenticated the request:
     * the token on its own authenticates nobody.</p>
     */
    @Test
    public void test_completions_withSessionAndUnauthenticatedBearer_isServedAsSessionUser() {
        final HttpServletRequest request =
                mockRequest(host.getHostname(), "Bearer not-a-real-token");
        givenSessionAuthenticatedAs(request, backendUser);

        final Response response = resource.completions(
                request, mockResponse(), null, completionFor(CHAT_MODEL));

        assertNotNull(response);
        assertEquals("The session must authenticate the request when the token cannot",
                200, response.getStatus());
        assertTrue(response.getEntity() instanceof ChatCompletionView);
    }

    /**
     * Given a request whose session is an administrator and whose bearer token belongs to a user
     * who cannot read the site
     * When a completion is requested naming that site explicitly
     * Then it is served, which only the session's user is allowed
     *
     * <p>The two identities are chosen so the outcome says which one ran the request: the token's
     * user is refused with a 403 on this exact request
     * ({@link #test_completions_withOverrideForUnreadableSite_isForbidden()}), while the session's
     * user can read every site. The session wins, as it does on every other dotCMS REST
     * endpoint.</p>
     */
    @Test
    public void test_completions_withSessionAndTokenNamingDifferentUsers_isServedAsSessionUser() {
        final HttpServletRequest request =
                mockRequest(host.getHostname(), unprivilegedBearerToken);
        givenSessionAuthenticatedAs(request, backendUser);

        final Response response = resource.completions(
                request, mockResponse(), host.getIdentifier(), completionFor(CHAT_MODEL));

        assertNotNull(response);
        assertEquals("The request must run as the session's user, who can read the site",
                200, response.getStatus());
        assertTrue(response.getEntity() instanceof ChatCompletionView);
    }
}
