package com.dotcms.rest.api.v1.environment;

import com.dotcms.datagen.EnvironmentDataGen;
import com.dotcms.datagen.LayoutDataGen;
import com.dotcms.datagen.PushPublishingEndPointDataGen;
import com.dotcms.datagen.RoleDataGen;
import com.dotcms.datagen.TestUserUtils;
import com.dotcms.datagen.UserDataGen;
import com.dotcms.publisher.endpoint.bean.PublishingEndPoint;
import com.dotcms.publisher.endpoint.bean.impl.AWSS3PublishingEndPoint;
import com.dotmarketing.cms.factories.PublicEncryptionFactory;
import com.dotmarketing.util.UUIDGenerator;
import com.dotcms.publisher.environment.bean.Environment;
import com.dotcms.rest.EnvironmentForm;
import com.dotcms.rest.EnvironmentResource;
import com.dotcms.rest.PushMode;
import com.dotcms.rest.ResponseEntityView;
import com.dotcms.rest.api.v1.portlet.PortletResource;
import com.dotcms.rest.exception.ForbiddenException;
import com.dotcms.util.IntegrationTestInitService;
import com.dotmarketing.beans.Permission;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.Layout;
import com.dotmarketing.business.PermissionAPI;
import com.dotmarketing.business.Role;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotRuntimeException;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.PortletID;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.liferay.portal.model.User;
import com.liferay.portal.util.WebKeys;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.ws.rs.core.Response;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import static com.dotcms.util.CollectionsUtils.list;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Integration tests for {@link EnvironmentsResource#listEnvironments(HttpServletRequest, HttpServletResponse)}:
 * the Publishing Environments dialog lists every environment to the people who manage them, as the
 * Configuration tab does, without any endpoint key (FR-015, FR-037, FR-021).
 */
public class EnvironmentsResourceTest {

    private static final String PROXY_TOKEN_FLAG = "ENABLE_PROXY_TOKEN_REQUESTS";
    private static final String SECRET_KEY = "a-secret-key-that-must-never-be-returned";

    private static EnvironmentsResource resource;
    private static User adminUser;
    private static User configurationUser;
    private static User backendUser;
    private static Environment emptyEnvironment;
    private static Environment otherRoleEnvironment;
    private static Role otherRole;
    private static PublishingEndPoint sendingEndpoint;
    private static PublishingEndPoint receivingEndpoint;
    private static Environment s3Environment;
    private static final String S3_ACCESS_KEY = "AKIA-NEVER-RETURNED";
    private static final String S3_SECRET = "s3-secret-never-returned";
    private static final List<User> createdUsers = new ArrayList<>();
    private static final List<Environment> createdEnvironments = new ArrayList<>();

    @BeforeClass
    public static void prepare() throws Exception {
        IntegrationTestInitService.getInstance().init();
        resource = new EnvironmentsResource();
        adminUser = TestUserUtils.getAdminUser();

        final Role configurationRole = new RoleDataGen().nextPersisted();
        final Layout layout = new LayoutDataGen().portletIds(PortletID.CONFIGURATION.toString()).nextPersisted();
        APILocator.getRoleAPI().addLayoutToRole(layout, configurationRole);
        configurationUser = newUser(configurationRole);
        backendUser = newUser(new RoleDataGen().nextPersisted());

        // An environment with no endpoints, which today's list hides from non-admins.
        emptyEnvironment = new EnvironmentDataGen().name("empty-env-" + System.nanoTime()).nextPersisted();
        createdEnvironments.add(emptyEnvironment);

        // An environment none of the Configuration user's roles can send to, with one endpoint this
        // server sends to and one it receives from.
        otherRole = new RoleDataGen().nextPersisted();
        // Saved once with its permission: saveEnvironment inserts, and fills in the permission's id.
        otherRoleEnvironment = new EnvironmentDataGen().name("other-role-env-" + System.nanoTime())
                .pushToAll(false).next();
        APILocator.getEnvironmentAPI().saveEnvironment(otherRoleEnvironment, list(new Permission(
                null, otherRole.getId(), PermissionAPI.PERMISSION_USE)));
        createdEnvironments.add(otherRoleEnvironment);
        sendingEndpoint = new PushPublishingEndPointDataGen().environment(otherRoleEnvironment)
                .address("receiver.example.com").port("8080").authKey(SECRET_KEY).sending(false)
                .nextPersisted();
        receivingEndpoint = new PushPublishingEndPointDataGen().environment(otherRoleEnvironment)
                .address("sender.example.com").port("8080").authKey(SECRET_KEY).sending(true)
                .nextPersisted();

        // An AWS S3 endpoint, saved through the API, which stores it without trying AWS.
        s3Environment = new EnvironmentDataGen().name("s3-env-" + System.nanoTime()).nextPersisted();
        createdEnvironments.add(s3Environment);
        final AWSS3PublishingEndPoint s3Endpoint = new AWSS3PublishingEndPoint();
        s3Endpoint.setId(UUIDGenerator.generateUuid());
        s3Endpoint.setServerName(new StringBuilder("s3-endpoint-" + System.nanoTime()));
        s3Endpoint.setAddress("static.dotcms.com");
        s3Endpoint.setPort("80");
        s3Endpoint.setProtocol("awss3");
        s3Endpoint.setEnabled(true);
        s3Endpoint.setSending(false);
        s3Endpoint.setGroupId(s3Environment.getId());
        s3Endpoint.setAuthKey(new StringBuilder(PublicEncryptionFactory.encryptString(
                "aws_access_key=" + S3_ACCESS_KEY + "\naws_secret_access_key=" + S3_SECRET
                        + "\naws_bucket_name=dotcms-bucket-{hostname}-{languageIso}\naws_bucket_region=us-west-2")));
        APILocator.getPublisherEndPointAPI().saveEndPoint(s3Endpoint);
    }

    @AfterClass
    public static void cleanup() throws Exception {
        // Cleared after use: the runner may call this more than once, and deleting an environment
        // that is already gone fails.
        for (final Environment environment : createdEnvironments) {
            if (environment != null && environment.getId() != null) {
                APILocator.getEnvironmentAPI().deleteEnvironment(environment.getId());
            }
        }
        createdEnvironments.clear();
        for (final User user : createdUsers) {
            UserDataGen.remove(user, Boolean.TRUE);
        }
        createdUsers.clear();
    }

    /**
     * Method to Test: {@link EnvironmentsResource#listEnvironments(HttpServletRequest, HttpServletResponse)}
     * Given: a non-admin user with the Configuration tool
     * When:  they list environments
     * Should: see an environment with no endpoints and one none of their roles can send to, as the
     *         Configuration tab shows them (FR-037).
     */
    @Test
    public void test_listEnvironments_configurationUser_seesEveryEnvironment() {
        final EnvironmentsListingView listing = listAs(configurationUser);

        assertTrue("the empty environment is listed", find(listing, emptyEnvironment).isPresent());
        assertTrue("the environment of another role is listed", find(listing, otherRoleEnvironment).isPresent());
    }

    /**
     * Method to Test: {@link EnvironmentsResource#listEnvironments(HttpServletRequest, HttpServletResponse)}
     * Given: an environment in Push to One mode with one role allowed to send, one endpoint this
     *        server sends to and one it receives from
     * When:  it is listed
     * Should: report its push mode and who can send, list only the endpoint this server sends to
     *         with {@code hasKey} true, and never include the key.
     */
    @Test
    public void test_listEnvironments_reportsPushModeWhoCanSendAndEndpointsWithoutKeys() throws Exception {
        final EnvironmentsListingView listing = listAs(configurationUser);
        final EnvironmentManagementView environment = find(listing, otherRoleEnvironment).orElseThrow();

        assertEquals("PUSH_TO_ONE", environment.pushMode());
        assertEquals(1, environment.whoCanSend().size());
        assertEquals(otherRole.getId(), environment.whoCanSend().get(0).id());
        assertEquals(otherRole.getName(), environment.whoCanSend().get(0).name());
        assertEquals("ROLE", environment.whoCanSend().get(0).type());

        assertEquals("receiving endpoints are not listed", 1, environment.endpoints().size());
        final EndpointManagementView endpoint = environment.endpoints().get(0);
        assertEquals(sendingEndpoint.getId(), endpoint.id());
        assertEquals("http", endpoint.protocol());
        assertEquals("receiver.example.com", endpoint.address());
        assertEquals("8080", endpoint.port());
        assertTrue(endpoint.hasKey());
        assertNull("properties are only for static types", endpoint.properties());

        final String json = new ObjectMapper().writeValueAsString(listing);
        assertFalse("the stored key never leaves the server", json.contains(SECRET_KEY));
        assertFalse("no key field at all", json.toLowerCase().contains("authkey"));
        assertFalse("the receiving endpoint is not listed", json.contains(receivingEndpoint.getId()));
    }

    /**
     * Method to Test: {@link EnvironmentsResource#listEnvironments(HttpServletRequest, HttpServletResponse)}
     * Given: an AWS S3 endpoint whose configuration holds an access key and a secret
     * When:  it is listed
     * Should: return its configuration with the bucket and region and the credentials masked, and
     *         never the credentials themselves (FR-022).
     */
    @Test
    public void test_listEnvironments_awsS3Properties_masksCredentials() throws Exception {
        final EnvironmentsListingView listing = listAs(adminUser);
        final EndpointManagementView endpoint = find(listing, s3Environment).orElseThrow().endpoints().get(0);

        assertEquals("awss3", endpoint.protocol());
        assertTrue(endpoint.properties().contains("aws_bucket_name=dotcms-bucket-{hostname}-{languageIso}"));
        assertTrue(endpoint.properties().contains("aws_access_key=" + EndpointSecretProperties.MASK));
        assertTrue(endpoint.properties().contains("aws_secret_access_key=" + EndpointSecretProperties.MASK));

        final String json = new ObjectMapper().writeValueAsString(listing);
        assertFalse("the access key never leaves the server", json.contains(S3_ACCESS_KEY));
        assertFalse("the secret never leaves the server", json.contains(S3_SECRET));
    }

    /**
     * Method to Test: {@link EnvironmentsResource#listEnvironments(HttpServletRequest, HttpServletResponse)}
     * Given: an environment nobody is allowed to send to
     * When:  it is listed
     * Should: report an empty who-can-send list and no endpoints.
     */
    @Test
    public void test_listEnvironments_emptyEnvironment() {
        final EnvironmentManagementView environment = find(listAs(adminUser), emptyEnvironment).orElseThrow();

        assertTrue(environment.whoCanSend().isEmpty());
        assertTrue(environment.endpoints().isEmpty());
        assertEquals("PUSH_TO_ALL", environment.pushMode());
    }

    /**
     * Method to Test: {@link EnvironmentsResource#listEnvironments(HttpServletRequest, HttpServletResponse)}
     * Given: a CMS Admin and a Configuration user, with requesting tokens from receivers turned on,
     *        and then off
     * When:  each lists environments
     * Should: allow Get Token only for the admin while the setting is on (FR-021).
     */
    @Test
    public void test_listEnvironments_canRequestToken() {
        final boolean original = Config.getBooleanProperty(PROXY_TOKEN_FLAG, true);
        try {
            Config.setProperty(PROXY_TOKEN_FLAG, true);
            assertTrue("admin with the setting on", listAs(adminUser).canRequestToken());
            assertFalse("non-admin", listAs(configurationUser).canRequestToken());

            Config.setProperty(PROXY_TOKEN_FLAG, false);
            assertFalse("admin with the setting off", listAs(adminUser).canRequestToken());
        } finally {
            Config.setProperty(PROXY_TOKEN_FLAG, original);
        }
    }

    /**
     * Method to Test: {@link EnvironmentsResource#listEnvironments(HttpServletRequest, HttpServletResponse)}
     * Given: a backend user who is neither a CMS Admin nor has the Configuration tool
     * When:  they list environments
     * Should: be refused (FR-036).
     */
    @Test
    public void test_listEnvironments_backendUserWithoutConfiguration_isForbidden() {
        assertThrows(ForbiddenException.class, () -> listAs(backendUser));
    }

    /**
     * Method to Test: {@link EnvironmentResource#loadAllEnvironments(HttpServletRequest, HttpServletResponse)},
     *                 the list the push dialog offers
     * Given: a user of a role allowed to send to one environment, and a user with the Configuration
     *        tool but none of that role
     * When:  each asks for the environments they can push to
     * Should: list only those their roles can send to: managing environments does not widen what a
     *         user can push to.
     */
    @Test
    public void test_pushDialogEnvironments_stayFilteredByRole() throws Exception {
        final User sender = newUser(otherRole);

        final List<String> senderSees = pushDialogEnvironmentIds(sender);
        final List<String> configurationSees = pushDialogEnvironmentIds(configurationUser);

        assertTrue(senderSees.contains(otherRoleEnvironment.getId()));
        assertFalse(senderSees.contains(emptyEnvironment.getId()));
        assertFalse(configurationSees.contains(otherRoleEnvironment.getId()));
        assertFalse(configurationSees.contains(emptyEnvironment.getId()));
    }

    /**
     * Method to Test: {@link PortletResource#doesUserHaveAccessToPortlet(HttpServletRequest, String)},
     *                 the check the Publishing Queue asks before it shows the Environments button
     * Given: a CMS Admin with no tool of their own, and a user with only the Configuration tool;
     *        neither has a Beta portlet
     * When:  the Publishing Queue asks whether they may use the Configuration tool
     * Should: answer yes for both: the button does not depend on the Beta portlets.
     */
    @Test
    public void test_environmentsButton_adminOrConfigurationWithoutBeta_isShown() throws Exception {
        final User admin = newUser(APILocator.getRoleAPI().loadCMSAdminRole());

        assertFalse("the admin has no Beta portlet", hasBetaPortlet(admin));
        assertFalse("the Configuration user has no Beta portlet", hasBetaPortlet(configurationUser));
        assertTrue("CMS Admin", mayUseConfiguration(admin));
        assertTrue("Configuration tool", mayUseConfiguration(configurationUser));
        assertFalse("neither", mayUseConfiguration(backendUser));
    }

    /**
     * Method to Test: {@link EnvironmentResource#create(HttpServletRequest, HttpServletResponse, EnvironmentForm)},
     *                 {@link EnvironmentResource#update(HttpServletRequest, HttpServletResponse, String, EnvironmentForm)}
     *                 and {@link EnvironmentResource#delete(HttpServletRequest, HttpServletResponse, String)}
     * Given: a backend user who is neither a CMS Admin nor has the Configuration tool
     * When:  they create, update or delete an environment
     * Should: be refused each time, and the environment be left as it was (FR-036).
     */
    @Test
    public void test_environmentWrites_backendUserWithoutConfiguration_areForbidden() throws Exception {
        final EnvironmentResource writes = new EnvironmentResource();
        final HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute(WebKeys.USER)).thenReturn(backendUser);
        final HttpServletResponse response = mock(HttpServletResponse.class);
        final String name = emptyEnvironment.getName();

        assertThrows(ForbiddenException.class, () -> writes.create(request, response,
                new EnvironmentForm("forbidden-env-" + System.nanoTime(), PushMode.PUSH_TO_ONE, List.of())));
        assertThrows(ForbiddenException.class, () -> writes.update(request, response, emptyEnvironment.getId(),
                new EnvironmentForm("renamed-" + System.nanoTime(), PushMode.PUSH_TO_ALL, List.of())));
        assertThrows(ForbiddenException.class, () -> writes.delete(request, response, emptyEnvironment.getId()));

        final Environment stored = APILocator.getEnvironmentAPI().findEnvironmentById(emptyEnvironment.getId());
        assertEquals(name, stored.getName());
    }

    /**
     * Method to Test: {@link EnvironmentsResource#listEnvironments(HttpServletRequest, HttpServletResponse)}
     * Given: several environments
     * When:  they are listed
     * Should: come back ordered by name.
     */
    @Test
    public void test_listEnvironments_orderedByName() {
        final List<String> names = listAs(adminUser).environments().stream()
                .map(EnvironmentManagementView::name).collect(Collectors.toList());
        final List<String> sorted = new ArrayList<>(names);
        sorted.sort(String.CASE_INSENSITIVE_ORDER);

        assertEquals(sorted, names);
    }

    /**
     * Lists environments as the given user.
     *
     * @param user the acting user
     * @return the listing
     */
    private static EnvironmentsListingView listAs(final User user) {
        final HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute(WebKeys.USER)).thenReturn(user);
        try {
            return resource.listEnvironments(request, mock(HttpServletResponse.class)).getEntity();
        } catch (final DotDataException e) {
            throw new DotRuntimeException(e);
        }
    }

    /**
     * The ids of the environments the push dialog offers the given user.
     *
     * @param user the acting user
     * @return the environment ids
     */
    private static List<String> pushDialogEnvironmentIds(final User user) throws Exception {
        final HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute(WebKeys.USER)).thenReturn(user);
        return new EnvironmentResource().loadAllEnvironments(request, mock(HttpServletResponse.class))
                .getEntity().stream().map(Environment::getId).collect(Collectors.toList());
    }

    /**
     * Whether any of the user's tools is a Beta portlet.
     *
     * @param user the user
     * @return {@code true} if one of their layouts holds a portlet whose id ends in {@code -beta}
     */
    private static boolean hasBetaPortlet(final User user) throws DotDataException {
        return APILocator.getLayoutAPI().loadLayoutsForUser(user).stream()
                .flatMap(layout -> layout.getPortletIds().stream())
                .anyMatch(portletId -> portletId.endsWith("-beta"));
    }

    /**
     * Asks, as the Publishing Queue does, whether the user may use the Configuration tool.
     *
     * @param user the acting user
     * @return the endpoint's answer
     */
    @SuppressWarnings("unchecked")
    private static boolean mayUseConfiguration(final User user) {
        final HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute(WebKeys.USER)).thenReturn(user);
        final Response response = new PortletResource()
                .doesUserHaveAccessToPortlet(request, PortletID.CONFIGURATION.toString());
        final Map<String, Boolean> entity =
                (Map<String, Boolean>) ((ResponseEntityView<?>) response.getEntity()).getEntity();
        return entity.get("response");
    }

    /**
     * Finds an environment in a listing.
     *
     * @param listing     the listing
     * @param environment the environment to find
     * @return the listed environment, if present
     */
    private static Optional<EnvironmentManagementView> find(final EnvironmentsListingView listing,
                                                            final Environment environment) {
        return listing.environments().stream().filter(view -> view.id().equals(environment.getId())).findFirst();
    }

    /**
     * Creates a backend user with the given extra role.
     *
     * @param role the extra role
     * @return the persisted user
     */
    private static User newUser(final Role role) throws Exception {
        final User user = new UserDataGen()
                .roles(APILocator.getRoleAPI().loadBackEndUserRole(), role)
                .nextPersisted();
        createdUsers.add(user);
        return user;
    }
}
