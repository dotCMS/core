package com.dotcms.rest.api.v1.environment;

import com.dotcms.datagen.EnvironmentDataGen;
import com.dotcms.datagen.PushPublishingEndPointDataGen;
import com.dotcms.datagen.RoleDataGen;
import com.dotcms.datagen.TestUserUtils;
import com.dotcms.datagen.UserDataGen;
import com.dotcms.publisher.endpoint.bean.PublishingEndPoint;
import com.dotcms.publisher.endpoint.bean.impl.AWSS3PublishingEndPoint;
import com.dotcms.publisher.environment.bean.Environment;
import com.dotcms.rest.EndpointResource;
import com.dotcms.rest.EndpointForm;
import com.dotcms.rest.exception.ForbiddenException;
import com.dotcms.util.IntegrationTestInitService;
import com.dotcms.util.WireMockTestHelper;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.cms.factories.PublicEncryptionFactory;
import com.dotmarketing.exception.DoesNotExistException;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.UUIDGenerator;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.MappingBuilder;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.liferay.portal.model.User;
import com.liferay.portal.util.WebKeys;
import com.sun.net.httpserver.HttpServer;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.exactly;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.matching;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Integration tests for the endpoint status check,
 * {@link EnvironmentsResource#endpointStatus(HttpServletRequest, HttpServletResponse, String)}
 * (FR-035, #38027). WireMock plays the receiver over real HTTP, answering the probe
 * {@code GET /api/auditPublishing/get/{id}} the way a dotCMS receiver does in each case.
 *
 * <p>The status of each endpoint is cached by endpoint id, so every test creates its own endpoints
 * and never sees another test's result.</p>
 */
public class EndpointStatusResourceTest {

    private static final String PROBE_PATH = "/api/auditPublishing/get/.*";
    private static final String TIMEOUT_PROPERTY = "PUSH_PUBLISH_STATUS_CHECK_TIMEOUT_MS";
    private static final String MIN_INTERVAL_PROPERTY = "PUSH_PUBLISH_STATUS_CHECK_MIN_INTERVAL_SECONDS";
    private static final int TIMEOUT_MS = 1000;
    /** Long enough to be well past the timeout, short enough to keep the class fast. */
    private static final int SLOW_MS = 3000;
    /** Timeout of the concurrency check: it only runs this long if the probes are not concurrent. */
    private static final int LATCH_TIMEOUT_MS = 10000;
    private static final String SECRET_KEY = "status-check-key-that-must-never-be-returned-or-logged";

    private static EnvironmentsResource resource;
    private static WireMockServer receiver;
    private static User adminUser;
    private static User backendUser;
    private static int originalTimeout;
    private static final List<Environment> createdEnvironments = new ArrayList<>();
    private static final List<User> createdUsers = new ArrayList<>();

    @BeforeClass
    public static void prepare() throws Exception {
        IntegrationTestInitService.getInstance().init();
        resource = new EnvironmentsResource();
        adminUser = TestUserUtils.getAdminUser();
        backendUser = new UserDataGen()
                .roles(APILocator.getRoleAPI().loadBackEndUserRole(), new RoleDataGen().nextPersisted())
                .nextPersisted();
        createdUsers.add(backendUser);

        originalTimeout = Config.getIntProperty(TIMEOUT_PROPERTY, 5000);
        Config.setProperty(TIMEOUT_PROPERTY, TIMEOUT_MS);

        receiver = WireMockTestHelper.wireMockServer(null);
        receiver.start();
    }

    @AfterClass
    public static void cleanup() throws Exception {
        Config.setProperty(TIMEOUT_PROPERTY, originalTimeout);
        if (receiver != null) {
            receiver.stop();
            receiver = null;
        }
        // Cleared after use: the runner may call this more than once.
        for (final Environment environment : createdEnvironments) {
            APILocator.getEnvironmentAPI().deleteEnvironment(environment.getId());
        }
        createdEnvironments.clear();
        for (final User user : createdUsers) {
            UserDataGen.remove(user, Boolean.TRUE);
        }
        createdUsers.clear();
    }

    @Before
    public void resetReceiver() {
        receiver.resetAll();
    }

    /**
     * Method to Test: {@link EnvironmentsResource#endpointStatus(HttpServletRequest, HttpServletResponse, String)}
     * Given: a receiver that accepts the token and does not know the random bundle id
     * When:  the status is checked
     * Should: report SUCCESS, having sent the same Authorization header a push sends.
     */
    @Test
    public void test_endpointStatus_tokenAccepted_isSuccess() {
        stubProbe(aResponse().withStatus(404));
        final Environment environment = newEnvironment();
        final PublishingEndPoint endpoint = newEndpoint(environment, receiver.port(), SECRET_KEY);

        final EndpointStatusView status = single(statusAs(adminUser, environment));

        assertEquals(endpoint.getId(), status.endpointId());
        assertEquals("SUCCESS", status.status());
        assertNull(status.reason());
        assertTrue("a checked endpoint says when", status.checkedAt() != null);
        receiver.verify(exactly(1), getRequestedFor(urlPathMatching(PROBE_PATH))
                .withHeader("Authorization", matching("Bearer .+")));
    }

    /**
     * Method to Test: {@link EnvironmentsResource#endpointStatus(HttpServletRequest, HttpServletResponse, String)}
     * Given: a receiver that refuses the token as expired
     * When:  the status is checked
     * Should: report FAILED with reason TOKEN_EXPIRED.
     */
    @Test
    public void test_endpointStatus_expiredToken_isFailedTokenExpired() {
        stubProbe(refusal("__expired_token__"));
        final Environment environment = newEnvironment();
        newEndpoint(environment, receiver.port(), SECRET_KEY);

        final EndpointStatusView status = single(statusAs(adminUser, environment));

        assertEquals("FAILED", status.status());
        assertEquals("TOKEN_EXPIRED", status.reason());
    }

    /**
     * Method to Test: {@link EnvironmentsResource#endpointStatus(HttpServletRequest, HttpServletResponse, String)}
     * Given: a receiver that refuses the token as invalid
     * When:  the status is checked
     * Should: report FAILED with reason TOKEN_INVALID.
     */
    @Test
    public void test_endpointStatus_invalidToken_isFailedTokenInvalid() {
        stubProbe(refusal("__invalid_token__"));
        final Environment environment = newEnvironment();
        newEndpoint(environment, receiver.port(), SECRET_KEY);

        final EndpointStatusView status = single(statusAs(adminUser, environment));

        assertEquals("FAILED", status.status());
        assertEquals("TOKEN_INVALID", status.reason());
    }

    /**
     * Method to Test: {@link EnvironmentsResource#endpointStatus(HttpServletRequest, HttpServletResponse, String)}
     * Given: a receiver that answers later than {@code PUSH_PUBLISH_STATUS_CHECK_TIMEOUT_MS}
     * When:  the status is checked
     * Should: report FAILED with reason UNREACHABLE, without waiting for the answer.
     */
    @Test
    public void test_endpointStatus_slowReceiver_isUnreachableWithinTheTimeout() {
        stubProbe(aResponse().withStatus(404).withFixedDelay(SLOW_MS));
        final Environment environment = newEnvironment();
        newEndpoint(environment, receiver.port(), SECRET_KEY);

        final EndpointStatusView status = single(statusAs(adminUser, environment));

        // Had the check waited for the answer it would have read a 404 and reported SUCCESS.
        assertEquals("FAILED", status.status());
        assertEquals("UNREACHABLE", status.reason());
    }

    /**
     * Method to Test: {@link EnvironmentsResource#endpointStatus(HttpServletRequest, HttpServletResponse, String)}
     * Given: an endpoint whose port nothing listens on
     * When:  the status is checked
     * Should: report FAILED with reason UNREACHABLE.
     */
    @Test
    public void test_endpointStatus_connectionRefused_isUnreachable() throws Exception {
        final Environment environment = newEnvironment();
        newEndpoint(environment, closedPort(), SECRET_KEY);

        final EndpointStatusView status = single(statusAs(adminUser, environment));

        assertEquals("FAILED", status.status());
        assertEquals("UNREACHABLE", status.reason());
    }

    /**
     * Method to Test: {@link EnvironmentsResource#endpointStatus(HttpServletRequest, HttpServletResponse, String)}
     * Given: an endpoint whose address cannot even be turned into a request (it holds a URI
     *        template), so the check fails before any connection is tried
     * When:  the status is checked
     * Should: report NOT_AVAILABLE rather than UNREACHABLE, which would blame the network, and
     *         log the failure at WARN.
     */
    @Test
    public void test_endpointStatus_unexpectedFailure_isNotAvailableAndWarns() {
        final Environment environment = newEnvironment();
        final PublishingEndPoint endpoint = new PushPublishingEndPointDataGen().environment(environment)
                .address("localhost{broken}").port(String.valueOf(receiver.port())).authKey(SECRET_KEY)
                .sending(false).nextPersisted();

        final CapturingAppender appender = new CapturingAppender();
        appender.start();
        final Logger rootLogger = (Logger) LogManager.getRootLogger();
        rootLogger.addAppender(appender);
        final EndpointStatusView status;
        try {
            status = single(statusAs(adminUser, environment));
        } finally {
            rootLogger.removeAppender(appender);
            appender.stop();
        }

        assertEquals("NOT_AVAILABLE", status.status());
        assertNull(status.reason());
        assertTrue("the failure is logged at WARN: " + appender.warnings(), appender.warnings().stream()
                .anyMatch(message -> message != null && message.contains(endpoint.getId())));
    }

    /**
     * Method to Test: {@link EnvironmentsResource#endpointStatus(HttpServletRequest, HttpServletResponse, String)}
     * Given: a receiver that answers with a server error
     * When:  the status is checked
     * Should: report NOT_AVAILABLE, since the answer says nothing about the token.
     */
    @Test
    public void test_endpointStatus_serverError_isNotAvailable() {
        stubProbe(aResponse().withStatus(500));
        final Environment environment = newEnvironment();
        newEndpoint(environment, receiver.port(), SECRET_KEY);

        final EndpointStatusView status = single(statusAs(adminUser, environment));

        assertEquals("NOT_AVAILABLE", status.status());
        assertNull(status.reason());
    }

    /**
     * Method to Test: {@link EnvironmentsResource#endpointStatus(HttpServletRequest, HttpServletResponse, String)}
     * Given: an endpoint with no stored key
     * When:  the status is checked
     * Should: report FAILED with reason NO_KEY without sending anything to the receiver, which
     *         would fail on an empty Bearer header.
     */
    @Test
    public void test_endpointStatus_noKey_isFailedNoKeyAndNotProbed() {
        stubProbe(aResponse().withStatus(404));
        final Environment environment = newEnvironment();
        newEndpoint(environment, receiver.port(), "");

        final EndpointStatusView status = single(statusAs(adminUser, environment));

        assertEquals("FAILED", status.status());
        assertEquals("NO_KEY", status.reason());
        receiver.verify(exactly(0), getRequestedFor(urlPathMatching(PROBE_PATH)));
    }

    /**
     * Method to Test: {@link EnvironmentsResource#endpointStatus(HttpServletRequest, HttpServletResponse, String)}
     * Given: a Dynamic endpoint with a key whose Enabled switch is off
     * When:  the status is checked
     * Should: report DISABLED with no reason and no check time, and send nothing to the receiver,
     *         which a push skips too.
     */
    @Test
    public void test_endpointStatus_disabledEndpoint_isDisabledAndNotProbed() throws Exception {
        stubProbe(aResponse().withStatus(404));
        final Environment environment = newEnvironment();
        final PublishingEndPoint endpoint = newEndpoint(environment, receiver.port(), "a-key");
        endpoint.setEnabled(false);
        APILocator.getPublisherEndPointAPI().updateEndPoint(endpoint);

        final EndpointStatusView status = single(statusAs(adminUser, environment));

        assertEquals("DISABLED", status.status());
        assertNull(status.reason());
        assertNull(status.checkedAt());
        receiver.verify(exactly(0), getRequestedFor(urlPathMatching(PROBE_PATH)));
    }

    /**
     * Method to Test: {@link EnvironmentsResource#endpointStatus(HttpServletRequest, HttpServletResponse, String)}
     * Given: an endpoint whose stored key cannot be decrypted
     * When:  the status is checked
     * Should: report NOT_AVAILABLE, not FAILED / NO_KEY, since a key is stored; log the failure at
     *         WARN; and send nothing to the receiver.
     */
    @Test
    public void test_endpointStatus_unreadableKey_isNotAvailableAndWarns() throws Exception {
        stubProbe(aResponse().withStatus(404));
        final Environment environment = newEnvironment();
        final PublishingEndPoint endpoint = newEndpoint(environment, receiver.port(), SECRET_KEY);
        endpoint.setAuthKey(new StringBuilder("not-an-encrypted-key"));
        APILocator.getPublisherEndPointAPI().updateEndPoint(endpoint);

        final CapturingAppender appender = new CapturingAppender();
        appender.start();
        final Logger rootLogger = (Logger) LogManager.getRootLogger();
        rootLogger.addAppender(appender);
        final EndpointStatusView status;
        try {
            status = single(statusAs(adminUser, environment));
        } finally {
            rootLogger.removeAppender(appender);
            appender.stop();
        }

        assertEquals("NOT_AVAILABLE", status.status());
        assertNull(status.reason());
        assertTrue("the failure is logged at WARN: " + appender.warnings(), appender.warnings().stream()
                .anyMatch(message -> message != null && message.contains(endpoint.getId())));
        receiver.verify(exactly(0), getRequestedFor(urlPathMatching(PROBE_PATH)));
    }

    /**
     * Method to Test: {@link EnvironmentsResource#endpointStatus(HttpServletRequest, HttpServletResponse, String)}
     * Given: an AWS S3 endpoint, which has no dotCMS receiver to ask
     * When:  the status is checked
     * Should: report NOT_APPLICABLE with no check time, and send nothing.
     */
    @Test
    public void test_endpointStatus_staticEndpoint_isNotApplicable() throws Exception {
        final Environment environment = newEnvironment();
        final AWSS3PublishingEndPoint s3Endpoint = new AWSS3PublishingEndPoint();
        s3Endpoint.setId(UUIDGenerator.generateUuid());
        s3Endpoint.setServerName(new StringBuilder("s3-status-" + System.nanoTime()));
        s3Endpoint.setAddress("localhost");
        s3Endpoint.setPort(String.valueOf(receiver.port()));
        s3Endpoint.setProtocol("awss3");
        s3Endpoint.setEnabled(true);
        s3Endpoint.setSending(false);
        s3Endpoint.setGroupId(environment.getId());
        s3Endpoint.setAuthKey(new StringBuilder(PublicEncryptionFactory.encryptString(
                "aws_access_key=key\naws_secret_access_key=secret\naws_bucket_name=bucket")));
        APILocator.getPublisherEndPointAPI().saveEndPoint(s3Endpoint);

        final EndpointStatusView status = single(statusAs(adminUser, environment));

        assertEquals(s3Endpoint.getId(), status.endpointId());
        assertEquals("NOT_APPLICABLE", status.status());
        assertNull(status.checkedAt());
        receiver.verify(exactly(0), getRequestedFor(urlPathMatching(PROBE_PATH)));
    }

    /**
     * Method to Test: {@link EnvironmentsResource#endpointStatus(HttpServletRequest, HttpServletResponse, String)}
     * Given: an environment with three endpoints whose receiver answers none of them until it has
     *        received all three probes
     * When:  the status is checked
     * Should: report SUCCESS for all three, which only happens when the probes are sent at the same
     *         time: checked one after another, the first probe would wait for the other two until
     *         it timed out. No wall-clock time is measured, so a slow machine cannot fail it.
     */
    @Test
    public void test_endpointStatus_checksEndpointsConcurrently() throws Exception {
        final int endpoints = 3;
        final CountDownLatch allProbesReceived = new CountDownLatch(endpoints);
        final HttpServer latchedReceiver = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        final ExecutorService handlers = Executors.newCachedThreadPool();
        latchedReceiver.setExecutor(handlers);
        latchedReceiver.createContext("/api/auditPublishing/get/", exchange -> {
            allProbesReceived.countDown();
            try {
                // Bounded, so a sequential check cannot hang the receiver after the test.
                allProbesReceived.await(2L * LATCH_TIMEOUT_MS, TimeUnit.MILLISECONDS);
            } catch (final InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            exchange.sendResponseHeaders(404, -1);
            exchange.close();
        });
        latchedReceiver.start();
        // Long enough for three probes sent together to all arrive, even on a loaded runner.
        Config.setProperty(TIMEOUT_PROPERTY, LATCH_TIMEOUT_MS);
        try {
            final Environment environment = newEnvironment();
            for (int i = 0; i < endpoints; i++) {
                newEndpoint(environment, latchedReceiver.getAddress().getPort(), SECRET_KEY);
            }

            final List<EndpointStatusView> statuses = statusAs(adminUser, environment);

            assertEquals(endpoints, statuses.size());
            statuses.forEach(status -> assertEquals("probed together: " + status.reason(),
                    "SUCCESS", status.status()));
        } finally {
            Config.setProperty(TIMEOUT_PROPERTY, TIMEOUT_MS);
            latchedReceiver.stop(0);
            handlers.shutdownNow();
        }
    }

    /**
     * Method to Test: {@link EnvironmentsResource#endpointStatus(HttpServletRequest, HttpServletResponse, String)}
     * Given: an endpoint checked a moment ago
     * When:  the status is asked again
     * Should: answer from the kept result without asking the receiver again, which logs every
     *         refused token. No caller can skip this: the old {@code refresh} parameter is gone.
     */
    @Test
    public void test_endpointStatus_cachedWithinTheWindow() {
        stubProbe(aResponse().withStatus(404));
        final Environment environment = newEnvironment();
        newEndpoint(environment, receiver.port(), SECRET_KEY);

        statusAs(adminUser, environment);
        final EndpointStatusView cached = single(statusAs(adminUser, environment));

        assertEquals("SUCCESS", cached.status());
        receiver.verify(exactly(1), getRequestedFor(urlPathMatching(PROBE_PATH)));
    }

    /**
     * Method to Test: {@link EnvironmentsResource#endpointStatus(HttpServletRequest, HttpServletResponse, String)}
     * Given: an endpoint checked a moment ago, then saved with a different address
     * When:  the status is asked again within the minimum interval between checks
     * Should: not call the new address yet, and report NOT_AVAILABLE without keeping it, so a
     *         check after the interval asks the receiver.
     */
    @Test
    public void test_endpointStatus_newAddressWithinTheMinimumInterval_isNotCalledYet() throws Exception {
        final int originalInterval = Config.getIntProperty(MIN_INTERVAL_PROPERTY, 10);
        Config.setProperty(MIN_INTERVAL_PROPERTY, 60);
        try {
            stubProbe(aResponse().withStatus(404));
            final Environment environment = newEnvironment();
            final PublishingEndPoint endpoint = newEndpoint(environment, receiver.port(), SECRET_KEY);
            statusAs(adminUser, environment);

            // 127.0.0.1 reaches the same receiver as localhost, so a call would be counted.
            new EndpointResource().update(requestAs(adminUser), mock(HttpServletResponse.class),
                    endpoint.getId(), new EndpointForm(endpoint.getServerName().toString(), "http",
                            "127.0.0.1", String.valueOf(receiver.port()), null, true, false,
                            environment.getId()));
            final EndpointStatusView status = single(statusAs(adminUser, environment));

            assertEquals("NOT_AVAILABLE", status.status());
            receiver.verify(exactly(1), getRequestedFor(urlPathMatching(PROBE_PATH)));

            Config.setProperty(MIN_INTERVAL_PROPERTY, 0);
            assertEquals("SUCCESS", single(statusAs(adminUser, environment)).status());
            receiver.verify(exactly(2), getRequestedFor(urlPathMatching(PROBE_PATH)));
        } finally {
            Config.setProperty(MIN_INTERVAL_PROPERTY, originalInterval);
        }
    }

    /**
     * Method to Test: {@link EnvironmentsResource#endpointStatus(HttpServletRequest, HttpServletResponse, String)}
     * Given: an endpoint checked a moment ago, then saved with the same address
     * When:  the status is asked again
     * Should: ask the receiver again, since the saved key may have changed and the same address
     *         was called a moment ago anyway.
     */
    @Test
    public void test_endpointStatus_savingTheEndpointClearsItsCachedStatus() throws Exception {
        stubProbe(aResponse().withStatus(404));
        final Environment environment = newEnvironment();
        final PublishingEndPoint endpoint = newEndpoint(environment, receiver.port(), SECRET_KEY);
        statusAs(adminUser, environment);

        final HttpServletRequest request = requestAs(adminUser);
        new EndpointResource().update(request, mock(HttpServletResponse.class), endpoint.getId(),
                new EndpointForm(endpoint.getServerName().toString(), "http", "localhost",
                        String.valueOf(receiver.port()), null, true, false, environment.getId()));
        statusAs(adminUser, environment);

        receiver.verify(exactly(2), getRequestedFor(urlPathMatching(PROBE_PATH)));
    }

    /**
     * Method to Test: {@link EnvironmentsResource#endpointStatus(HttpServletRequest, HttpServletResponse, String)}
     * Given: a receiver that refuses the token
     * When:  the status is checked
     * Should: never put the stored key in the response or in anything logged during the check.
     */
    @Test
    public void test_endpointStatus_neverReturnsOrLogsTheKey() throws Exception {
        stubProbe(refusal("__invalid_token__"));
        final Environment environment = newEnvironment();
        newEndpoint(environment, receiver.port(), SECRET_KEY);

        final CapturingAppender appender = new CapturingAppender();
        appender.start();
        final Logger rootLogger = (Logger) LogManager.getRootLogger();
        rootLogger.addAppender(appender);
        final List<EndpointStatusView> statuses;
        try {
            statuses = statusAs(adminUser, environment);
        } finally {
            rootLogger.removeAppender(appender);
            appender.stop();
        }

        assertFalse("not in the response",
                new ObjectMapper().writeValueAsString(statuses).contains(SECRET_KEY));
        for (final String message : appender.messages()) {
            assertFalse("not in the log: " + message, message != null && message.contains(SECRET_KEY));
            assertFalse("no Authorization value in the log: " + message,
                    message != null && message.contains("Bearer "));
        }
    }

    /**
     * Method to Test: {@link EnvironmentsResource#endpointStatus(HttpServletRequest, HttpServletResponse, String)}
     * Given: a backend user who is neither a CMS Admin nor has the Configuration tool
     * When:  they check an environment's status
     * Should: be refused, and nothing is sent to the receiver.
     */
    @Test
    public void test_endpointStatus_nonManager_isForbidden() {
        stubProbe(aResponse().withStatus(404));
        final Environment environment = newEnvironment();
        newEndpoint(environment, receiver.port(), SECRET_KEY);

        assertThrows(ForbiddenException.class, () -> statusAs(backendUser, environment));
        receiver.verify(exactly(0), getRequestedFor(urlPathMatching(PROBE_PATH)));
    }

    /**
     * Method to Test: {@link EnvironmentsResource#endpointStatus(HttpServletRequest, HttpServletResponse, String)}
     * Given: an environment id that does not exist
     * When:  its status is checked
     * Should: answer not found.
     */
    @Test
    public void test_endpointStatus_unknownEnvironment_isNotFound() {
        assertThrows(DoesNotExistException.class, () -> resource.endpointStatus(requestAs(adminUser),
                mock(HttpServletResponse.class), UUIDGenerator.generateUuid()));
    }

    /**
     * Method to Test: {@link EnvironmentsResource#oneEndpointStatus(HttpServletRequest, HttpServletResponse, String, String)}
     * Given: an environment with two endpoints on a receiver that accepts their tokens
     * When:  the status of one of them is checked
     * Should: report that endpoint's status and ask the receiver about it alone, so one slow
     *         receiver cannot hold back the status of the others.
     */
    @Test
    public void test_oneEndpointStatus_checksOnlyThatEndpoint() {
        stubProbe(aResponse().withStatus(404));
        final Environment environment = newEnvironment();
        final PublishingEndPoint endpoint = newEndpoint(environment, receiver.port(), SECRET_KEY);
        newEndpoint(environment, receiver.port(), SECRET_KEY);

        final EndpointStatusView status = oneStatusAs(adminUser, environment, endpoint.getId());

        assertEquals(endpoint.getId(), status.endpointId());
        assertEquals("SUCCESS", status.status());
        receiver.verify(exactly(1), getRequestedFor(urlPathMatching(PROBE_PATH)));
    }

    /**
     * Method to Test: {@link EnvironmentsResource#oneEndpointStatus(HttpServletRequest, HttpServletResponse, String, String)}
     * Given: an endpoint that belongs to another environment
     * When:  its status is checked through this environment
     * Should: answer not found, and nothing is sent to the receiver.
     */
    @Test
    public void test_oneEndpointStatus_endpointOfAnotherEnvironment_isNotFound() {
        stubProbe(aResponse().withStatus(404));
        final Environment environment = newEnvironment();
        final PublishingEndPoint elsewhere = newEndpoint(newEnvironment(), receiver.port(), SECRET_KEY);

        assertThrows(DoesNotExistException.class,
                () -> oneStatusAs(adminUser, environment, elsewhere.getId()));
        receiver.verify(exactly(0), getRequestedFor(urlPathMatching(PROBE_PATH)));
    }

    /**
     * Method to Test: {@link EnvironmentsResource#oneEndpointStatus(HttpServletRequest, HttpServletResponse, String, String)}
     * Given: an environment id that does not exist
     * When:  the status of an endpoint in it is checked
     * Should: answer not found.
     */
    @Test
    public void test_oneEndpointStatus_unknownEnvironment_isNotFound() {
        assertThrows(DoesNotExistException.class, () -> resource.oneEndpointStatus(requestAs(adminUser),
                mock(HttpServletResponse.class), UUIDGenerator.generateUuid(), UUIDGenerator.generateUuid()));
    }

    /**
     * Method to Test: {@link EnvironmentsResource#oneEndpointStatus(HttpServletRequest, HttpServletResponse, String, String)}
     * Given: a backend user who is neither a CMS Admin nor has the Configuration tool
     * When:  they check the status of an endpoint
     * Should: be refused, and nothing is sent to the receiver.
     */
    @Test
    public void test_oneEndpointStatus_nonManager_isForbidden() {
        stubProbe(aResponse().withStatus(404));
        final Environment environment = newEnvironment();
        final PublishingEndPoint endpoint = newEndpoint(environment, receiver.port(), SECRET_KEY);

        assertThrows(ForbiddenException.class, () -> oneStatusAs(backendUser, environment, endpoint.getId()));
        receiver.verify(exactly(0), getRequestedFor(urlPathMatching(PROBE_PATH)));
    }

    /**
     * Stubs the receiver's answer to the probe.
     *
     * @param answer the answer
     */
    private static void stubProbe(final ResponseDefinitionBuilder answer) {
        final MappingBuilder probe = get(urlPathMatching(PROBE_PATH));
        receiver.stubFor(probe.willReturn(answer));
    }

    /**
     * The answer a dotCMS receiver gives when it refuses a push token.
     *
     * @param errorKey {@code __expired_token__} or {@code __invalid_token__}
     * @return the 401 answer
     */
    private static ResponseDefinitionBuilder refusal(final String errorKey) {
        return aResponse().withStatus(401).withHeader("WWW-Authenticate", String.format(
                "Bearer realm=\"example\",error=\"invalid_token\",error_key=\"%s\",error_description=\"\"",
                errorKey));
    }

    /**
     * Checks an environment's endpoint status as the given user.
     *
     * @param user        the acting user
     * @param environment the environment
     * @return the status of each endpoint
     */
    private static List<EndpointStatusView> statusAs(final User user, final Environment environment) {
        try {
            return resource.endpointStatus(requestAs(user), mock(HttpServletResponse.class),
                    environment.getId()).getEntity();
        } catch (final RuntimeException e) {
            throw e;
        } catch (final Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Checks the status of one endpoint of an environment as the given user.
     *
     * @param user        the acting user
     * @param environment the environment
     * @param endpointId  the endpoint
     * @return its status
     */
    private static EndpointStatusView oneStatusAs(final User user, final Environment environment,
                                                  final String endpointId) {
        try {
            return resource.oneEndpointStatus(requestAs(user), mock(HttpServletResponse.class),
                    environment.getId(), endpointId).getEntity();
        } catch (final RuntimeException e) {
            throw e;
        } catch (final Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * The one status of an environment with a single endpoint.
     *
     * @param statuses the statuses
     * @return the only one
     */
    private static EndpointStatusView single(final List<EndpointStatusView> statuses) {
        assertEquals(1, statuses.size());
        return statuses.get(0);
    }

    /**
     * A request made by the given user.
     *
     * @param user the user
     * @return the request
     */
    private static HttpServletRequest requestAs(final User user) {
        final HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute(WebKeys.USER)).thenReturn(user);
        return request;
    }

    /**
     * Creates an environment that is removed after the class.
     *
     * @return the environment
     */
    private static Environment newEnvironment() {
        final Environment environment = new EnvironmentDataGen()
                .name("status-env-" + System.nanoTime()).nextPersisted();
        createdEnvironments.add(environment);
        return environment;
    }

    /**
     * Creates an endpoint this server sends to, on localhost.
     *
     * @param environment the environment it belongs to
     * @param port        the receiver's port
     * @param key         the stored key, or empty for none
     * @return the endpoint
     */
    private static PublishingEndPoint newEndpoint(final Environment environment, final int port,
                                                  final String key) {
        return new PushPublishingEndPointDataGen().environment(environment).address("localhost")
                .port(String.valueOf(port)).authKey(key).sending(false).nextPersisted();
    }

    /**
     * A local port nothing listens on.
     *
     * @return the port
     */
    private static int closedPort() throws Exception {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    /** Keeps every message logged while attached, with the messages of any exception. */
    private static final class CapturingAppender extends AbstractAppender {

        private final List<String> captured = Collections.synchronizedList(new ArrayList<>());
        private final List<String> warnings = Collections.synchronizedList(new ArrayList<>());

        private CapturingAppender() {
            super("EndpointStatusCapture", null, null, true, null);
        }

        @Override
        public void append(final LogEvent event) {
            final String message = event.getMessage() == null ? null : event.getMessage().getFormattedMessage();
            captured.add(message);
            if (event.getLevel() == Level.WARN) {
                warnings.add(message);
            }
            for (Throwable current = event.getThrown(); current != null && current != current.getCause();
                    current = current.getCause()) {
                captured.add(current.getMessage());
            }
        }

        /**
         * The messages captured so far.
         *
         * @return a copy of them
         */
        private List<String> messages() {
            synchronized (captured) {
                return new ArrayList<>(captured);
            }
        }

        /**
         * The messages logged at WARN so far.
         *
         * @return a copy of them
         */
        private List<String> warnings() {
            synchronized (warnings) {
                return new ArrayList<>(warnings);
            }
        }
    }
}
