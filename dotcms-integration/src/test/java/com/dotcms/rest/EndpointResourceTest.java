package com.dotcms.rest;

import com.dotcms.datagen.EnvironmentDataGen;
import com.dotcms.datagen.PushPublishingEndPointDataGen;
import com.dotcms.datagen.RoleDataGen;
import com.dotcms.datagen.TestUserUtils;
import com.dotcms.datagen.UserDataGen;
import com.dotcms.enterprise.LicenseUtil;
import com.dotcms.enterprise.license.LicenseLevel;
import com.dotcms.publisher.endpoint.bean.PublishingEndPoint;
import com.dotcms.publisher.environment.bean.Environment;
import com.dotcms.rest.exception.ForbiddenException;
import com.dotcms.util.IntegrationTestInitService;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.cms.factories.PublicEncryptionFactory;
import com.dotmarketing.exception.PublishingEndPointValidationException;
import com.liferay.portal.model.User;
import com.liferay.portal.util.WebKeys;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;
import org.mockito.MockedStatic;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

/**
 * Integration tests for {@link EndpointResource#update(HttpServletRequest, HttpServletResponse, String, EndpointForm)}:
 * the stored key is never returned, so an edit that leaves the token empty must keep it (FR-022).
 */
public class EndpointResourceTest {

    private static final String STORED_KEY = "the-stored-key";
    private static final String S3_CONFIGURATION =
            "aws_access_key=AKIAEXAMPLE\naws_secret_access_key=the-secret\naws_bucket_name=a-bucket";
    private static final String STATIC_CONFIGURATION = "static_publish_to=dotcms-static-{hostname}";

    private static EndpointResource resource;
    private static User adminUser;
    private static Environment environment;
    private static final List<Environment> createdEnvironments = new ArrayList<>();
    private static final List<User> createdUsers = new ArrayList<>();

    @BeforeClass
    public static void prepare() throws Exception {
        IntegrationTestInitService.getInstance().init();
        resource = new EndpointResource();
        adminUser = TestUserUtils.getAdminUser();
        environment = new EnvironmentDataGen().name("endpoint-key-env-" + System.nanoTime()).nextPersisted();
        createdEnvironments.add(environment);
    }

    @AfterClass
    public static void cleanup() throws Exception {
        // Cleared after use: the runner may call this more than once.
        for (final Environment created : createdEnvironments) {
            APILocator.getEnvironmentAPI().deleteEnvironment(created.getId());
        }
        createdEnvironments.clear();
        for (final User user : createdUsers) {
            UserDataGen.remove(user, Boolean.TRUE);
        }
        createdUsers.clear();
    }

    /**
     * Method to Test: {@link EndpointResource#create(HttpServletRequest, HttpServletResponse, EndpointForm)},
     *                 {@link EndpointResource#update(HttpServletRequest, HttpServletResponse, String, EndpointForm)}
     *                 and {@link EndpointResource#delete(HttpServletRequest, HttpServletResponse, String)}
     * Given: a backend user who is neither a CMS Admin nor has the Configuration tool
     * When:  they create, update or delete an endpoint
     * Should: be refused each time, and the endpoint be left as it was (FR-036).
     */
    @Test
    public void test_endpointWrites_backendUserWithoutConfiguration_areForbidden() throws Exception {
        final PublishingEndPoint endpoint = newEndpoint();
        final User backendUser = new UserDataGen()
                .roles(APILocator.getRoleAPI().loadBackEndUserRole(), new RoleDataGen().nextPersisted())
                .nextPersisted();
        createdUsers.add(backendUser);
        final HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute(WebKeys.USER)).thenReturn(backendUser);
        final HttpServletResponse response = mock(HttpServletResponse.class);

        assertThrows(ForbiddenException.class, () -> resource.create(request, response,
                new EndpointForm("forbidden-" + System.nanoTime(), "http", "receiver.example.com", "8080",
                        "a-token", true, false, environment.getId())));
        assertThrows(ForbiddenException.class, () -> resource.update(request, response, endpoint.getId(),
                new EndpointForm(endpoint.getServerName().toString(), "http", "other.example.com", "8080",
                        null, false, false, environment.getId())));
        assertThrows(ForbiddenException.class, () -> resource.delete(request, response, endpoint.getId()));

        final PublishingEndPoint stored = APILocator.getPublisherEndPointAPI().findEndPointById(endpoint.getId());
        assertEquals("receiver.example.com", stored.getAddress());
        assertTrue(stored.isEnabled());
    }

    /**
     * Method to Test: {@link EndpointResource#create(HttpServletRequest, HttpServletResponse, EndpointForm)}
     * Given: a license below Platform
     * When:  an admin creates an AWS S3 or a static endpoint through the API
     * Should: be refused and nothing be saved, as the dialog does not offer either type (FR-021).
     */
    @Test
    public void test_create_staticTypes_belowPlatform_areForbidden() throws Exception {
        try (MockedStatic<LicenseUtil> license = belowPlatform()) {
            for (final String protocol : List.of("awss3", "static")) {
                final String name = "below-platform-" + protocol + "-" + System.nanoTime();

                assertThrows(protocol, ForbiddenException.class, () -> resource.create(adminRequest(),
                        mock(HttpServletResponse.class), new EndpointForm(name, protocol, "static", "80",
                                S3_CONFIGURATION, true, false, environment.getId())));

                assertNull(protocol, APILocator.getPublisherEndPointAPI().findEndPointByName(name));
            }
        }
    }

    /**
     * Method to Test: {@link EndpointResource#update(HttpServletRequest, HttpServletResponse, String, EndpointForm)}
     * Given: a license below Platform and a dotCMS receiver
     * When:  an admin changes it into a static endpoint through the API
     * Should: be refused and the endpoint stay as it was.
     */
    @Test
    public void test_update_toStaticType_belowPlatform_isForbidden() throws Exception {
        final PublishingEndPoint endpoint = newEndpoint();

        try (MockedStatic<LicenseUtil> license = belowPlatform()) {
            assertThrows(ForbiddenException.class, () -> update(endpoint, "static", STATIC_CONFIGURATION, true));
        }

        final PublishingEndPoint stored = APILocator.getPublisherEndPointAPI().findEndPointById(endpoint.getId());
        assertEquals("http", stored.getProtocol());
        assertEquals(STORED_KEY, storedKey(endpoint));
    }

    /**
     * Method to Test: {@link EndpointResource#update(HttpServletRequest, HttpServletResponse, String, EndpointForm)}
     * Given: a static endpoint saved while the license was Platform, and a license now below it
     * When:  an admin edits it and keeps its type
     * Should: save the change, so an endpoint left from a higher license can still be fixed or
     *         disabled; it publishes nothing without Platform anyway.
     */
    @Test
    public void test_update_keepingStaticType_belowPlatform_isSaved() throws Exception {
        final PublishingEndPoint endpoint = newEndpoint("static", STATIC_CONFIGURATION);

        try (MockedStatic<LicenseUtil> license = belowPlatform()) {
            resource.update(adminRequest(), mock(HttpServletResponse.class), endpoint.getId(),
                    new EndpointForm(endpoint.getServerName().toString(), "static", "static", "80",
                            null, false, false, environment.getId()));
        }

        final PublishingEndPoint stored = APILocator.getPublisherEndPointAPI().findEndPointById(endpoint.getId());
        assertEquals("static", stored.getProtocol());
        assertFalse(stored.isEnabled());
    }

    /**
     * Method to Test: {@link EndpointResource#update(HttpServletRequest, HttpServletResponse, String, EndpointForm)}
     * Given: an endpoint with a stored key
     * When:  it is updated with no authorization token
     * Should: keep the stored key.
     */
    @Test
    public void test_update_nullToken_keepsStoredKey() throws Exception {
        final PublishingEndPoint endpoint = newEndpoint();

        update(endpoint, null, true);

        assertEquals(STORED_KEY, storedKey(endpoint));
    }

    /**
     * Method to Test: {@link EndpointResource#update(HttpServletRequest, HttpServletResponse, String, EndpointForm)}
     * Given: an endpoint with a stored key
     * When:  it is updated with a blank authorization token
     * Should: keep the stored key.
     */
    @Test
    public void test_update_blankToken_keepsStoredKey() throws Exception {
        final PublishingEndPoint endpoint = newEndpoint();

        update(endpoint, "   ", true);

        assertEquals(STORED_KEY, storedKey(endpoint));
    }

    /**
     * Method to Test: {@link EndpointResource#update(HttpServletRequest, HttpServletResponse, String, EndpointForm)}
     * Given: an endpoint with a stored key
     * When:  it is updated with a new authorization token
     * Should: replace the stored key.
     */
    @Test
    public void test_update_newToken_replacesStoredKey() throws Exception {
        final PublishingEndPoint endpoint = newEndpoint();

        update(endpoint, "a-new-key", true);

        assertEquals("a-new-key", storedKey(endpoint));
    }

    /**
     * Method to Test: {@link EndpointResource#update(HttpServletRequest, HttpServletResponse, String, EndpointForm)}
     * Given: an enabled endpoint with a stored key
     * When:  it is switched off and back on without sending a token, as the dialog's Enabled switch does
     * Should: keep the stored key and apply the switch.
     */
    @Test
    public void test_update_enabledToggle_keepsStoredKey() throws Exception {
        final PublishingEndPoint endpoint = newEndpoint();

        update(endpoint, null, false);
        assertFalse(APILocator.getPublisherEndPointAPI().findEndPointById(endpoint.getId()).isEnabled());
        assertEquals(STORED_KEY, storedKey(endpoint));

        update(endpoint, null, true);
        assertTrue(APILocator.getPublisherEndPointAPI().findEndPointById(endpoint.getId()).isEnabled());
        assertEquals(STORED_KEY, storedKey(endpoint));
    }

    /**
     * Method to Test: {@link EndpointResource#update(HttpServletRequest, HttpServletResponse, String, EndpointForm)}
     * Given: a stored push publishing endpoint without a usable key: an empty one, or the path of a
     *        key file that does not exist
     * When:  it is switched off, and then back on, without sending a token
     * Should: save it switched off, since a push skips it, and refuse to switch it back on.
     */
    @Test
    public void test_update_endpointWithoutUsableKey_canOnlyBeDisabled() throws Exception {
        for (final String key : List.of("", "/no/such/directory/endpoint.key")) {
            final PublishingEndPoint endpoint = newEndpoint("http", key);

            update(endpoint, null, false);
            assertFalse(APILocator.getPublisherEndPointAPI().findEndPointById(endpoint.getId()).isEnabled());

            assertThrows(PublishingEndPointValidationException.class, () -> update(endpoint, null, true));
            assertFalse(APILocator.getPublisherEndPointAPI().findEndPointById(endpoint.getId()).isEnabled());
        }
    }

    /**
     * Method to Test: {@link EndpointResource#update(HttpServletRequest, HttpServletResponse, String, EndpointForm)}
     * Given: an AWS S3 endpoint, whose key is its S3 configuration
     * When:  it is changed to a dotCMS HTTP receiver without sending a token
     * Should: refuse the change and leave the stored endpoint as it was, since the S3
     *         configuration is not a token and every push would fail with it.
     */
    @Test
    public void test_update_awsS3ToHttp_withoutToken_isRefusedAndKeepsTheEndpoint() throws Exception {
        final PublishingEndPoint endpoint = newEndpoint("awss3", S3_CONFIGURATION);

        assertThrows(IllegalArgumentException.class, () -> update(endpoint, "http", null, true));

        final PublishingEndPoint stored = APILocator.getPublisherEndPointAPI().findEndPointById(endpoint.getId());
        assertEquals("awss3", stored.getProtocol());
        assertEquals(S3_CONFIGURATION, storedKey(endpoint));
    }

    /**
     * Method to Test: {@link EndpointResource#update(HttpServletRequest, HttpServletResponse, String, EndpointForm)}
     * Given: an AWS S3 endpoint
     * When:  it is changed to a dotCMS HTTPS receiver with a new token
     * Should: store the new token as its key.
     */
    @Test
    public void test_update_awsS3ToHttps_withToken_storesTheToken() throws Exception {
        final PublishingEndPoint endpoint = newEndpoint("awss3", S3_CONFIGURATION);

        update(endpoint, "https", "a-receiver-token", true);

        assertEquals("a-receiver-token", storedKey(endpoint));
    }

    /**
     * Method to Test: {@link EndpointResource#update(HttpServletRequest, HttpServletResponse, String, EndpointForm)}
     * Given: a dotCMS HTTP receiver with a stored key
     * When:  it is changed to HTTPS without sending a token
     * Should: keep the stored key, since both are dotCMS receivers that take the same token.
     */
    @Test
    public void test_update_httpToHttps_withoutToken_keepsStoredKey() throws Exception {
        final PublishingEndPoint endpoint = newEndpoint();

        update(endpoint, "https", null, true);

        assertEquals(STORED_KEY, storedKey(endpoint));
    }

    /**
     * Method to Test: {@link EndpointResource#update(HttpServletRequest, HttpServletResponse, String, EndpointForm)}
     * Given: a dotCMS receiver stored with an empty key
     * When:  it is updated with a blank authorization token
     * Should: refuse the update, since a blank token keeps the stored key and the receiver would
     *         be left with none.
     */
    @Test
    public void test_update_receiverWithEmptyStoredKey_blankToken_isRefused() throws Exception {
        final PublishingEndPoint endpoint = APILocator.getPublisherEndPointAPI().createEndPoint("http");
        endpoint.setServerName(new StringBuilder("endpoint-key-" + System.nanoTime()));
        endpoint.setProtocol("http");
        endpoint.setAddress("receiver.example.com");
        endpoint.setPort("8080");
        endpoint.setAuthKey(new StringBuilder());
        endpoint.setEnabled(true);
        endpoint.setSending(false);
        endpoint.setGroupId(environment.getId());
        APILocator.getPublisherEndPointAPI().saveEndPoint(endpoint);

        assertThrows(IllegalArgumentException.class, () -> update(endpoint, "   ", true));
    }

    /**
     * Method to Test: {@link EndpointResource#update(HttpServletRequest, HttpServletResponse, String, EndpointForm)}
     * Given: a dotCMS receiver whose stored key is an empty token, encrypted, as one created with
     *        an empty token before receivers needed one
     * When:  it is updated with a blank authorization token
     * Should: refuse the update, since the stored key decrypts to nothing.
     */
    @Test
    public void test_update_receiverWithEncryptedEmptyKey_blankToken_isRefused() throws Exception {
        final PublishingEndPoint endpoint = newEndpoint("http", "");

        assertThrows(IllegalArgumentException.class, () -> update(endpoint, "   ", true));
    }

    /**
     * Method to Test: {@link EndpointResource#create(HttpServletRequest, HttpServletResponse, EndpointForm)}
     * Given: an allowed sender whose environment id matches no environment
     * When:  it is created
     * Should: refuse it and save nothing.
     */
    @Test
    public void test_create_senderWithUnknownEnvironment_isRefused() throws Exception {
        final String name = "sender-unknown-env-" + System.nanoTime();

        assertThrows(IllegalArgumentException.class, () -> resource.create(adminRequest(),
                mock(HttpServletResponse.class), new EndpointForm(name, "http", "sender.example.com",
                        "8080", "", true, true, "no-such-environment-" + System.nanoTime())));

        assertNull(APILocator.getPublisherEndPointAPI().findEndPointByName(name));
    }

    /**
     * Method to Test: {@link EndpointResource#create(HttpServletRequest, HttpServletResponse, EndpointForm)}
     * Given: an allowed sender with no environment, as the old Publishing Environments screen saves one
     * When:  it is created
     * Should: save it.
     */
    @Test
    public void test_create_senderWithNoEnvironment_isSaved() throws Exception {
        final String name = "sender-no-env-" + System.nanoTime();

        resource.create(adminRequest(), mock(HttpServletResponse.class),
                new EndpointForm(name, "http", "sender.example.com", "8080", "", true, true, ""));

        final PublishingEndPoint saved = APILocator.getPublisherEndPointAPI().findEndPointByName(name);
        try {
            assertTrue("the sender should be saved", saved != null && saved.isSending());
        } finally {
            if (saved != null) {
                APILocator.getPublisherEndPointAPI().deleteEndPointById(saved.getId());
            }
        }
    }

    /**
     * Creates an endpoint with {@link #STORED_KEY} in the test environment.
     *
     * @return the persisted endpoint
     */
    private static PublishingEndPoint newEndpoint() {
        return new PushPublishingEndPointDataGen().environment(environment)
                .serverName("endpoint-key-" + System.nanoTime())
                .address("receiver.example.com").port("8080").authKey(STORED_KEY).enabled(true)
                .nextPersisted();
    }

    /**
     * Creates an endpoint of the given type in the test environment.
     *
     * @param protocol the endpoint type, such as {@code awss3}
     * @param key      its key, stored encrypted
     * @return the persisted endpoint
     */
    private static PublishingEndPoint newEndpoint(final String protocol, final String key) throws Exception {
        final PublishingEndPoint endpoint = APILocator.getPublisherEndPointAPI().createEndPoint(protocol);
        endpoint.setServerName(new StringBuilder("endpoint-key-" + System.nanoTime()));
        endpoint.setProtocol(protocol);
        endpoint.setAddress("static");
        endpoint.setPort("80");
        endpoint.setAuthKey(new StringBuilder(PublicEncryptionFactory.encryptString(key)));
        endpoint.setEnabled(true);
        endpoint.setSending(false);
        endpoint.setGroupId(environment.getId());
        APILocator.getPublisherEndPointAPI().saveEndPoint(endpoint);
        return APILocator.getPublisherEndPointAPI().findEndPointById(endpoint.getId());
    }

    /**
     * Updates an endpoint as an admin to an HTTP receiver, keeping its name, address and port.
     *
     * @param endpoint the endpoint
     * @param token    the authorization token sent, or {@code null}
     * @param enabled  whether it is enabled
     */
    private static void update(final PublishingEndPoint endpoint, final String token, final boolean enabled)
            throws Exception {
        update(endpoint, "http", token, enabled);
    }

    /**
     * Updates an endpoint as an admin to a dotCMS receiver of the given protocol, keeping its name.
     *
     * @param endpoint the endpoint
     * @param protocol {@code http} or {@code https}
     * @param token    the authorization token sent, or {@code null}
     * @param enabled  whether it is enabled
     */
    private static void update(final PublishingEndPoint endpoint, final String protocol, final String token,
                               final boolean enabled) throws Exception {
        final HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute(WebKeys.USER)).thenReturn(adminUser);
        resource.update(request, mock(HttpServletResponse.class), endpoint.getId(),
                new EndpointForm(endpoint.getServerName().toString(), protocol, "receiver.example.com", "8080",
                        token, enabled, false, environment.getId()));
    }

    /**
     * Makes the license read as Prime, the level just below Platform, until the result is closed.
     *
     * @return the mock to close
     */
    private static MockedStatic<LicenseUtil> belowPlatform() {
        final MockedStatic<LicenseUtil> license = mockStatic(LicenseUtil.class, CALLS_REAL_METHODS);
        license.when(LicenseUtil::getLevel).thenReturn(LicenseLevel.PRIME.level);
        return license;
    }

    /**
     * A request made by the admin user.
     *
     * @return the request
     */
    private static HttpServletRequest adminRequest() {
        final HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute(WebKeys.USER)).thenReturn(adminUser);
        return request;
    }

    /**
     * The key stored for an endpoint, decrypted.
     *
     * @param endpoint the endpoint
     * @return the stored key
     */
    private static String storedKey(final PublishingEndPoint endpoint) throws Exception {
        return PublicEncryptionFactory.decryptString(
                APILocator.getPublisherEndPointAPI().findEndPointById(endpoint.getId()).getAuthKey().toString());
    }
}
