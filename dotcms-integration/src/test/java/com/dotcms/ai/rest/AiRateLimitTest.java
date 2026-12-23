package com.dotcms.ai.rest;

import com.dotcms.ai.AiTest;
import com.dotcms.ai.api.CompletionsAPIImpl;
import com.dotcms.ai.api.DotAIAPIFacadeImpl;
import com.dotcms.ai.app.AppConfig;
import com.dotcms.ai.model.AIImageRequestDTO;
import com.dotcms.ai.ratelimit.AiRateLimits;
import com.dotcms.ai.rest.forms.CompletionsForm;
import com.dotcms.api.web.HttpServletRequestThreadLocal;
import com.dotcms.cost.RequestPrices.Price;
import com.dotcms.datagen.TestUserUtils;
import com.dotcms.datagen.UserDataGen;
import com.dotcms.inference.rest.ChatCompletionsResource;
import com.dotcms.inference.rest.EmbeddingsResource;
import com.dotcms.inference.rest.ImagesResource;
import com.dotcms.inference.rest.view.ChatCompletionRequestView;
import com.dotcms.inference.rest.view.EmbeddingsRequestView;
import com.dotcms.inference.rest.view.ImageGenerationRequestView;
import com.dotcms.inference.rest.view.InferenceErrorView;
import com.dotcms.mock.request.MockAttributeRequest;
import com.dotcms.mock.request.MockHeaderRequest;
import com.dotcms.mock.request.MockHttpRequestIntegrationTest;
import com.dotcms.mock.request.MockSessionRequest;
import com.dotcms.rest.EmptyHttpResponse;
import com.dotcms.rest.exception.SecurityException;
import com.dotcms.test.util.ApiTokenTestUtils;
import com.dotcms.util.IntegrationTestInitService;
import com.dotcms.util.network.IPUtils;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.json.JSONObject;
import com.fasterxml.jackson.databind.node.TextNode;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.liferay.portal.model.User;
import org.junit.After;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.ClassRule;
import org.junit.Test;

import javax.servlet.http.HttpServletRequest;
import javax.ws.rs.core.Response;
import javax.ws.rs.core.StreamingOutput;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;

import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Integration tests for the per-user rate limit, the per-user running cap and the shared node
 * stream ceiling on the dotAI REST endpoints (#37155).
 *
 * <p>The resources are called directly with a WireMock model provider, as the other dotAI
 * integration tests do, so the WireMock request count says whether a refused request reached the
 * provider. Each test uses fresh users, because the limits are counted per user for the life of
 * the node. The instance-wide request-cost limiter ({@code RATE_LIMIT_ENABLED}) stays off.</p>
 *
 * <p>Requirement ids refer to {@code specs/37155-ai-rate-limiting/spec.md}.</p>
 *
 * @author hassandotcms
 */
public class AiRateLimitTest {

    @ClassRule
    public static final ApiTokenTestUtils TOKEN_UTILS = new ApiTokenTestUtils();

    private static final String CHAT_MODEL = "gpt-4o-mini";
    private static final String CHAT_PATH = ".*/chat/completions";
    private static final String RETRY_AFTER = "Retry-After";
    private static final List<String> LIMIT_KEYS = List.of(
            AiRateLimits.REQUESTS_PER_MINUTE_KEY,
            AiRateLimits.MAX_RUNNING_KEY,
            AiRateLimits.ENABLED_KEY);

    private static WireMockServer wireMockServer;
    private final List<User> users = new ArrayList<>();
    /** The limit settings as they were before each test, restored after it. */
    private final Map<String, String> previousLimits = new HashMap<>();

    @BeforeClass
    public static void beforeClass() throws Exception {
        IntegrationTestInitService.getInstance().init();
        // Another test in the same suite may leave a stub as the global completions API; these
        // tests need the platform's real implementation, so a granted request reaches WireMock.
        DotAIAPIFacadeImpl.addCompletionsAPIImplementation("default", initArguments -> new CompletionsAPIImpl(
                Arrays.stream(initArguments).filter(AppConfig.class::isInstance).map(AppConfig.class::cast)
                        .findFirst().orElse(null)));
        IPUtils.disabledIpPrivateSubnet(true);
        wireMockServer = AiTest.prepareWireMock();
        AiTest.aiAppSecretsWithProviderConfig(APILocator.systemHost(),
                AiTest.providerConfigJson(AiTest.PORT, CHAT_MODEL));
    }

    @AfterClass
    public static void afterClass() throws Exception {
        try {
            AiTest.removeAiAppSecrets(APILocator.systemHost());
        } finally {
            try {
                wireMockServer.stop();
            } finally {
                IPUtils.disabledIpPrivateSubnet(false);
            }
        }
    }

    @Before
    public void before() {
        LIMIT_KEYS.forEach(key -> previousLimits.put(key, Config.getStringProperty(key, null)));
        wireMockServer.resetAll();
        wireMockServer.stubFor(post(urlPathMatching(CHAT_PATH))
                .willReturn(okJson("{\"id\":\"chatcmpl-rl\",\"object\":\"chat.completion\","
                        + "\"choices\":[{\"index\":0,\"message\":{\"role\":\"assistant\","
                        + "\"content\":\"answer\"},\"finish_reason\":\"stop\"}]}")));
    }

    @After
    public void after() throws Exception {
        // Restored rather than cleared, so a value the suite set elsewhere (or through the
        // environment) is not wiped for the tests that run after this class.
        previousLimits.forEach(Config::setProperty);
        previousLimits.clear();
        HttpServletRequestThreadLocal.INSTANCE.setRequest(null);
        for (final User user : users) {
            UserDataGen.removeReplacingWithAdmin(user);
        }
        users.clear();
    }

    /**
     * Given a rate of 3 a minute
     * When one user sends 4 text generations back to back
     * Then 3 are served, the 4th is a 429 with Retry-After and an error body, and the provider is
     * called 3 times (SC-001, SC-006, US1-2)
     */
    @Test
    public void test_burstAboveTheRate_isRefusedWith429_andNeverReachesTheProvider() throws Exception {
        rate(3);
        final User alice = newUser();

        for (int i = 0; i < 3; i++) {
            assertEquals("request " + i, 200, textGenerate(alice).getStatus());
        }
        final Response refused = textGenerate(alice);

        assertTooManyRequests(refused);
        assertNotNull(((Map<?, ?>) refused.getEntity()).get("error"));
        wireMockServer.verify(3, postRequestedFor(urlPathMatching(CHAT_PATH)));
    }

    /**
     * Given a rate of 3 a minute
     * When one user calls text/generate by GET, search, and inference embeddings, then image/generate
     * Then the first three are not refused and the fourth is: the budget is shared across endpoints
     * and families, and a GET that hands off to its POST counts once (US1-4, US1-5, FR-010)
     */
    @Test
    public void test_budget_isSharedAcrossEndpointsAndFamilies_andGetCountsOnce() throws Exception {
        rate(3);
        final User alice = newUser();

        assertNotEquals(429, new TextResource().doGet(request(alice), response(), "hello").getStatus());
        assertNotEquals(429, new SearchResource().searchByPost(request(alice), response(),
                new CompletionsForm.Builder().prompt("hello").indexName("no-such-index").build()).getStatus());
        assertNotEquals(429, embeddings(alice).getStatus());

        assertTooManyRequests(new ImageResource().handleImageRequest(request(alice), response(),
                new AIImageRequestDTO.Builder().prompt("a cat").build()));
    }

    /**
     * Given user A is refused by the rate
     * When user B sends a request within their own limit
     * Then B is served (SC-002, US2-1, FR-004)
     */
    @Test
    public void test_oneUserRefused_doesNotRefuseAnotherUser() throws Exception {
        rate(1);
        final User alice = newUser();
        final User bob = newUser();

        assertEquals(200, textGenerate(alice).getStatus());
        assertTooManyRequests(textGenerate(alice));

        assertEquals(200, textGenerate(bob).getStatus());
    }

    /**
     * Given a rate of 3 a minute
     * When a user asks the inference images endpoint for 4 images
     * Then it is a 400 invalid_request_error naming n, and the provider is not called
     * (US1-6, FR-001, FR-010)
     */
    @Test
    public void test_imageCountAboveTheRate_isRefusedWith400NamingN() throws Exception {
        rate(3);
        final User alice = newUser();

        final Response response = new ImagesResource().generations(request(alice), response(),
                APILocator.systemHost().getIdentifier(),
                new ImageGenerationRequestView(AiTest.IMAGE_MODEL, "a cat", 4, null));

        assertEquals(400, response.getStatus());
        final InferenceErrorView.Body error = ((InferenceErrorView) response.getEntity()).error();
        assertEquals("invalid_request_error", error.type());
        assertEquals("n", error.param());
        wireMockServer.verify(0, anyRequestedFor(anyUrl()));
    }

    /**
     * Given a rate of 60 and the default per-request image ceiling of 10
     * When a user asks for 50 images, which the endpoint refuses with 400, then sends 11 more
     * requests
     * Then none of the 11 is refused: the invalid request used at most the 10 units it could ever
     * have been served, not 50 (FR-001)
     */
    @Test
    public void test_imageCountAboveThePerRequestCeiling_usesAtMostTheCeilingInUnits() throws Exception {
        rate(60);
        final User alice = newUser();

        final Response refused = new ImagesResource().generations(request(alice), response(),
                APILocator.systemHost().getIdentifier(),
                new ImageGenerationRequestView(AiTest.IMAGE_MODEL, "a cat", 50, null));
        assertEquals(400, refused.getStatus());
        assertEquals("n", ((InferenceErrorView) refused.getEntity()).error().param());

        for (int i = 0; i < 11; i++) {
            assertNotEquals("request " + i, 429, embeddings(alice).getStatus());
        }
        wireMockServer.verify(0, anyRequestedFor(anyUrl()));
    }

    /**
     * Given a running cap of 1
     * When one user sends two whole (non-streamed) requests one after the other
     * Then both are served: a whole answer gives its running slot back when it returns
     * (FR-002, SC-004)
     */
    @Test
    public void test_runningCap_isFreedWhenAWholeAnswerReturns() throws Exception {
        Config.setProperty(AiRateLimits.MAX_RUNNING_KEY, "1");
        final User alice = newUser();

        assertEquals(200, textGenerate(alice).getStatus());
        assertEquals(200, textGenerate(alice).getStatus());
        assertNotEquals(429, embeddings(alice).getStatus());
    }

    /**
     * Given a caller with no credentials
     * When they call every covered endpoint with otherwise valid input
     * Then each is refused with 401 and the provider is never called (SC-008, FR-018)
     */
    @Test
    public void test_anonymousCaller_getsUnauthorizedOnEveryCoveredEndpoint() throws Exception {
        final List<Callable<Response>> v1 = List.of(
                () -> new CompletionsResource().summarizeFromContent(anonymous(), response(),
                        new CompletionsForm.Builder().prompt("hello").build()),
                () -> new CompletionsResource().rawPrompt(anonymous(), response(),
                        new CompletionsForm.Builder().prompt("hello").build()),
                () -> new TextResource().doPost(anonymous(), response(),
                        new CompletionsForm.Builder().prompt("hello").build()),
                () -> new ImageResource().handleImageRequest(anonymous(), response(),
                        new AIImageRequestDTO.Builder().prompt("a cat").build()),
                () -> new SearchResource().searchByPost(anonymous(), response(),
                        new CompletionsForm.Builder().prompt("hello").build()),
                () -> new SearchResource().relatedByPost(anonymous(), response(),
                        new JSONObject(Map.of("identifier", "some-id"))));
        for (int i = 0; i < v1.size(); i++) {
            try {
                v1.get(i).call();
                fail("v1 endpoint " + i + " served an anonymous caller");
            } catch (final SecurityException e) {
                assertEquals("v1 endpoint " + i, 401, e.getResponse().getStatus());
            }
        }

        final String site = APILocator.systemHost().getIdentifier();
        assertEquals(401, new ChatCompletionsResource().completions(anonymous(), response(), site,
                chatRequest(false)).getStatus());
        assertEquals(401, new EmbeddingsResource().embeddings(anonymous(), response(), site,
                new EmbeddingsRequestView(AiTest.EMBEDDINGS_MODEL, new TextNode("hello")))
                .getStatus());
        assertEquals(401, new ImagesResource().generations(anonymous(), response(), site,
                new ImageGenerationRequestView(AiTest.IMAGE_MODEL, "a cat", 1, null)).getStatus());

        wireMockServer.verify(0, anyRequestedFor(anyUrl()));
    }

    /**
     * Given a rate of 1 a minute
     * When a user's first text generation is served and the second is refused
     * Then only the served one is charged on the request-cost meter (FR-013)
     */
    @Test
    public void test_requestCost_isChargedOnlyWhenTheRequestIsAllowed() throws Exception {
        rate(1);
        final User alice = newUser();

        final HttpServletRequest allowed = request(alice);
        HttpServletRequestThreadLocal.INSTANCE.setRequest(allowed);
        assertEquals(200, new TextResource().doPost(allowed, response(),
                new CompletionsForm.Builder().prompt("hello").build()).getStatus());
        assertTrue("an allowed request is charged at least one remote call",
                APILocator.getRequestCostAPI().getRequestCost(allowed) >= Price.HTTP_FETCH.price);

        final HttpServletRequest refused = request(alice);
        HttpServletRequestThreadLocal.INSTANCE.setRequest(refused);
        assertTooManyRequests(new TextResource().doPost(refused, response(),
                new CompletionsForm.Builder().prompt("hello").build()));
        assertEquals("a refused request is not charged",
                0, APILocator.getRequestCostAPI().getRequestCost(refused));
    }

    /**
     * Given a running cap of 1 and a streamed completion that is still open
     * When the same user sends another request
     * Then it is a 429 with Retry-After 5 and makes no provider call; once the stream has been
     * written to the end, the next request is served (SC-003, US3-1, US3-2)
     */
    @Test
    public void test_runningCap_refusesWhileAStreamIsOpen_andFreesItWhenTheStreamEnds() throws Exception {
        Config.setProperty(AiRateLimits.MAX_RUNNING_KEY, "1");
        final User alice = newUser();

        final Response open = rawPromptStream(alice);
        try {
            assertEquals(200, open.getStatus());

            final Response refused = textGenerate(alice);
            assertTooManyRequests(refused);
            assertEquals("5", refused.getHeaderString(RETRY_AFTER));
            wireMockServer.verify(0, postRequestedFor(urlPathMatching(CHAT_PATH)));
        } finally {
            // Always end the stream, so a failed assertion cannot leave a node stream slot taken
            // for the rest of the suite.
            drain(open);
        }
        assertEquals(200, textGenerate(alice).getStatus());
    }

    /**
     * Given a node stream ceiling of 1
     * When an open stream on one family is followed by a stream request on the other, in both
     * orders
     * Then the second is a 429 with Retry-After 5 in its own family's shape, and makes no provider
     * call (SC-007, US4-1, FR-014)
     */
    @Test
    public void test_streamCeiling_isSharedByBothFamilies() throws Exception {
        final String previous = Config.getStringProperty(
                com.dotcms.inference.model.InferenceLimits.MAX_CONCURRENT_STREAMS_KEY, null);
        Config.setProperty(com.dotcms.inference.model.InferenceLimits.MAX_CONCURRENT_STREAMS_KEY, "1");
        try {
            final User alice = newUser();
            final User bob = newUser();
            final String site = APILocator.systemHost().getIdentifier();

            final Response v1Open = rawPromptStream(alice);
            try {
                assertEquals(200, v1Open.getStatus());
                final Response inferenceRefused = new ChatCompletionsResource().completions(
                        request(bob), response(), site, chatRequest(true));
                assertTooManyRequests(inferenceRefused);
                assertEquals("5", inferenceRefused.getHeaderString(RETRY_AFTER));
                assertEquals("rate_limit_error",
                        ((InferenceErrorView) inferenceRefused.getEntity()).error().type());
            } finally {
                drain(v1Open);
            }

            final Response inferenceOpen = new ChatCompletionsResource().completions(
                    request(bob), response(), site, chatRequest(true));
            try {
                assertEquals(200, inferenceOpen.getStatus());
                final Response v1Refused = rawPromptStream(alice);
                assertTooManyRequests(v1Refused);
                assertEquals("5", v1Refused.getHeaderString(RETRY_AFTER));
                assertNotNull(((Map<?, ?>) v1Refused.getEntity()).get("error"));
            } finally {
                drain(inferenceOpen);
            }

            wireMockServer.verify(2, postRequestedFor(urlPathMatching(CHAT_PATH)));
        } finally {
            Config.setProperty(com.dotcms.inference.model.InferenceLimits.MAX_CONCURRENT_STREAMS_KEY,
                    previous);
        }
    }

    // ---------------------------------------------------------------- helpers

    private static Response rawPromptStream(final User user) {
        return new CompletionsResource().rawPrompt(request(user), response(),
                new CompletionsForm.Builder().prompt("hello").stream(true).build());
    }

    /** Writes a streamed answer to the end, as the container would; its outcome is not asserted. */
    private static void drain(final Response response) {
        try {
            ((StreamingOutput) response.getEntity()).write(new ByteArrayOutputStream());
        } catch (final Exception e) {
            // A stub answer the stream cannot parse still ends the stream, which is all that matters.
        }
    }

    private static void rate(final int perMinute) {
        Config.setProperty(AiRateLimits.REQUESTS_PER_MINUTE_KEY, String.valueOf(perMinute));
    }

    private static void assertTooManyRequests(final Response response) {
        assertEquals(429, response.getStatus());
        final String retryAfter = response.getHeaderString(RETRY_AFTER);
        assertNotNull("a refusal says when to retry", retryAfter);
        assertTrue(Integer.parseInt(retryAfter) >= 1);
    }

    private User newUser() throws Exception {
        final User user = new UserDataGen()
                .roles(TestUserUtils.getBackendRole(), TestUserUtils.getFrontendRole(),
                        APILocator.getRoleAPI().loadCMSAdminRole())
                .nextPersisted();
        users.add(user);
        return user;
    }

    private static Response textGenerate(final User user) throws Exception {
        return new TextResource().doPost(request(user), response(),
                new CompletionsForm.Builder().prompt("hello").build());
    }

    private static Response embeddings(final User user) {
        return new EmbeddingsResource().embeddings(request(user), response(),
                APILocator.systemHost().getIdentifier(),
                new EmbeddingsRequestView("no-such-model", new TextNode("hello")));
    }

    private static ChatCompletionRequestView chatRequest(final boolean stream) {
        return new ChatCompletionRequestView(CHAT_MODEL,
                List.of(new ChatCompletionRequestView.MessageView("user", "hello", null, null, null)),
                null, null, null, stream, null, null, null, null, null, null);
    }

    /** A request carrying the user's API token, with working attributes and session. */
    private static HttpServletRequest request(final User user) {
        final MockHeaderRequest request = baseRequest();
        request.setHeader("Authorization", TOKEN_UTILS.bearerHeader(user));
        return request;
    }

    /** A request with no credentials at all. */
    private static HttpServletRequest anonymous() {
        return baseRequest();
    }

    private static MockHeaderRequest baseRequest() {
        return new MockHeaderRequest(new MockSessionRequest(new MockAttributeRequest(
                new MockHttpRequestIntegrationTest("localhost", "/").request()).request()).request());
    }

    private static EmptyHttpResponse response() {
        return new EmptyHttpResponse();
    }
}
