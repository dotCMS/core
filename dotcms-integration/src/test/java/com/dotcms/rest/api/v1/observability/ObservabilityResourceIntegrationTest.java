package com.dotcms.rest.api.v1.observability;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import com.dotcms.datagen.LayoutDataGen;
import com.dotcms.datagen.RoleDataGen;
import com.dotcms.datagen.TestUserUtils;
import com.dotcms.datagen.UserDataGen;
import com.dotcms.health.api.HealthCheck;
import com.dotcms.health.checks.SystemHealthCheck;
import com.dotcms.health.checks.ThreadHealthCheck;
import com.dotcms.health.service.HealthStateManager;
import com.dotcms.mock.request.MockAttributeRequest;
import com.dotcms.mock.request.MockHeaderRequest;
import com.dotcms.mock.request.MockHttpRequestIntegrationTest;
import com.dotcms.mock.request.MockSessionRequest;
import com.dotcms.mock.response.MockHttpResponse;
import com.dotcms.observability.ObservabilityFeature;
import com.dotcms.rest.api.v1.health.HealthResource;
import com.dotcms.rest.exception.SecurityException;
import com.dotcms.util.IntegrationTestInitService;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.Layout;
import com.dotmarketing.business.Role;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.Logger;
import com.liferay.portal.model.User;
import com.liferay.portal.util.WebKeys;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import javax.servlet.http.HttpServletRequest;
import javax.ws.rs.NotFoundException;
import javax.ws.rs.core.Response;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

/**
 * Who may read node health, metrics and audit counts through the observability endpoints, and what they get, with
 * real users, roles and layouts: a CMS Administrator gets the health with switched-off checks listed as such, and
 * every metric key of the contract; an anonymous caller, a back-end user, and a back-end user whose layout holds the
 * {@code observability-beta} portlet all get 401 (FR-001, SC-008).
 * The audit counts follow the same access rule and say the audit stream is not in this version until it ships
 * (FR-037). The re-run records newer results (FR-009), and the read-only health settings are for administrators
 * whatever {@code health.detailed.authentication.required} says (FR-007).
 */
public class ObservabilityResourceIntegrationTest {

    private static final String THREADS_MODE = "health.check.threads.mode";
    private static final String DETAILED_AUTH = "health.detailed.authentication.required";

    private static final Map<String, String> previous = new HashMap<>();
    /** Checks this class registered, removed again in {@link #cleanUp()}. */
    private static final List<String> addedChecks = new ArrayList<>();
    private static Layout observabilityLayout;
    private static Role observabilityRole;
    private static User portletOnlyUser;
    private static User backendUser;
    private static User adminUser;

    @BeforeClass
    public static void prepare() throws Exception {
        IntegrationTestInitService.getInstance().init();
        // The feature is off unless an operator turns it on before startup; these tests exercise it switched on.
        ObservabilityFeature.setEnabledForTesting(true);
        previous.put(THREADS_MODE, Config.getStringProperty(THREADS_MODE, null));
        previous.put(DETAILED_AUTH, Config.getStringProperty(DETAILED_AUTH, null));
        Config.setProperty(THREADS_MODE, "DISABLED");
        register(new ThreadHealthCheck());
        // The probe servlet registers the checks at web-app start, which this JVM never runs: register one
        // switched-on check so a re-run has something to run.
        register(new SystemHealthCheck());

        final Role backendRole = TestUserUtils.getBackendRole();
        observabilityLayout = new LayoutDataGen().portletIds("observability-beta").nextPersisted();
        observabilityRole = new RoleDataGen().layout(observabilityLayout).nextPersisted();

        portletOnlyUser = new UserDataGen().nextPersisted();
        APILocator.getRoleAPI().addRoleToUser(backendRole, portletOnlyUser);
        APILocator.getRoleAPI().addRoleToUser(observabilityRole, portletOnlyUser);

        backendUser = new UserDataGen().nextPersisted();
        APILocator.getRoleAPI().addRoleToUser(backendRole, backendUser);

        adminUser = new UserDataGen().roles(APILocator.getRoleAPI().loadCMSAdminRole(), backendRole).nextPersisted();
    }

    /**
     * Puts the configuration back and removes the users, role and layout created for these tests, newest first.
     * Deleting a user or a role empties the role cache, so the system roles are loaded back for the classes that run
     * next.
     */
    @AfterClass
    public static void cleanUp() throws Exception {
        ObservabilityFeature.setEnabledForTesting(null);
        previous.forEach(Config::setProperty);
        addedChecks.forEach(HealthStateManager.getInstance()::unregisterHealthCheck);
        removeUser(adminUser);
        removeUser(backendUser);
        removeUser(portletOnlyUser);
        if (null != observabilityRole) {
            RoleDataGen.remove(observabilityRole);
        }
        if (null != observabilityLayout) {
            try {
                final Layout storedLayout = APILocator.getLayoutAPI().findLayout(observabilityLayout.getId());
                if (null != storedLayout) {
                    APILocator.getLayoutAPI().removeLayout(storedLayout);
                }
            } catch (final Exception e) {
                Logger.error(ObservabilityResourceIntegrationTest.class, "Unable to remove the test layout", e);
            }
        }
        APILocator.getRoleAPI().loadBackEndUserRole();
        APILocator.getRoleAPI().loadFrontEndUserRole();
        APILocator.getRoleAPI().loadCMSAdminRole();
    }

    /**
     * Registers a check in the shared health manager unless one with that name is already there, and remembers it
     * so {@link #cleanUp()} removes only what this class added.
     *
     * @param check the check to register
     */
    private static void register(final HealthCheck check) {
        final HealthStateManager manager = HealthStateManager.getInstance();
        if (manager.settings().stream().noneMatch(settings -> check.getName().equals(settings.name()))) {
            manager.registerHealthCheck(check);
            addedChecks.add(check.getName());
        }
    }

    /**
     * Method to test: {@link ObservabilityResource#getHealth}
     * Given scenario: a CMS Administrator, with the {@code threads} check switched off.
     * Expected result: the health names the node and lists {@code threads} as SWITCHED_OFF.
     */
    @Test
    public void getHealth_cmsAdministrator_listsSwitchedOffCheck() {
        final var view = new ObservabilityResource().getHealth(requestFor(adminUser), new MockHttpResponse())
                .getEntity();

        assertNotNull(view.node().serverId());
        assertNotNull(view.generatedAt());
        final var threads = view.checks().stream()
                .filter(check -> "threads".equals(check.name()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("threads check not listed"));
        assertEquals("SWITCHED_OFF", String.valueOf(threads.status()));
    }

    /**
     * Method to test: {@link ObservabilityResource#getHealth}
     * Given scenario: the feature flag is off, as on a default install, and the caller is a CMS Administrator.
     * Expected result: 404, as if the endpoint did not exist.
     */
    @Test
    public void getHealth_featureOff_isNotFound() {
        ObservabilityFeature.setEnabledForTesting(false);
        try {
            assertThrows(NotFoundException.class,
                    () -> new ObservabilityResource().getHealth(requestFor(adminUser), new MockHttpResponse()));
            assertThrows(NotFoundException.class, () -> new HealthResource().getHealthSettings(
                    requestFor(adminUser), new MockHttpResponse()));
        } finally {
            ObservabilityFeature.setEnabledForTesting(true);
        }
    }

    /**
     * Method to test: {@link ObservabilityResource#getHealth}
     * Given scenario: no signed-in user.
     * Expected result: 401.
     */
    @Test
    public void getHealth_anonymous_isRejected() {
        assertUnauthorized(() -> new ObservabilityResource().getHealth(requestFor(null), new MockHttpResponse()));
    }

    /**
     * Method to test: {@link ObservabilityResource#getHealth}
     * Given scenario: a back-end user who is not a CMS Administrator.
     * Expected result: 401.
     */
    @Test
    public void getHealth_backendUser_isRejected() {
        assertUnauthorized(() -> new ObservabilityResource().getHealth(requestFor(backendUser),
                new MockHttpResponse()));
    }

    /**
     * Method to test: {@link ObservabilityResource#getHealth}
     * Given scenario: a back-end user whose role layout holds {@code observability-beta}, and who is not a CMS
     * Administrator.
     * Expected result: 401; holding the portlet does not grant access to node data.
     */
    @Test
    public void getHealth_userWithPortletInLayout_isRejected() {
        assertUnauthorized(() -> new ObservabilityResource().getHealth(requestFor(portletOnlyUser),
                new MockHttpResponse()));
    }

    /**
     * Method to test: {@link ObservabilityResource#rerunHealth}
     * Given scenario: a CMS Administrator, a second after the last results were read.
     * Expected result: the re-run answers with results whose last-run times are newer than before.
     */
    @Test
    public void rerunHealth_cmsAdministrator_recordsNewerResults() throws Exception {
        final ObservabilityResource resource = new ObservabilityResource();
        final Instant before = Instant.now();
        Thread.sleep(1_000);

        final var view = resource.rerunHealth(requestFor(adminUser), new MockHttpResponse()).getEntity();

        assertTrue(view.rerun().completed());
        final var ranChecks = view.checks().stream().filter(check -> check.lastChecked() != null).toList();
        assertFalse("no check has run", ranChecks.isEmpty());
        ranChecks.forEach(check -> assertTrue(check.name() + " was not re-run",
                check.lastChecked().isAfter(before)));
    }

    /**
     * Method to test: {@link ObservabilityResource#rerunHealth}
     * Given scenario: a back-end user whose role layout holds {@code observability-beta}.
     * Expected result: 401.
     */
    @Test
    public void rerunHealth_userWithPortletInLayout_isRejected() {
        assertUnauthorized(() -> new ObservabilityResource().rerunHealth(requestFor(portletOnlyUser),
                new MockHttpResponse()));
    }

    /**
     * Method to test: {@link HealthResource#getHealthSettings}
     * Given scenario: a CMS Administrator.
     * Expected result: the settings list {@code threads} as switched off.
     */
    @Test
    public void getHealthSettings_cmsAdministrator_listsSettings() {
        final var settings = new HealthResource().getHealthSettings(requestFor(adminUser), new MockHttpResponse())
                .getEntity();

        assertTrue(settings.stream().anyMatch(check -> "threads".equals(check.name()) && check.switchedOff()));
    }

    /**
     * Method to test: {@link HealthResource#getHealthSettings}
     * Given scenario: {@code health.detailed.authentication.required} is false, and the caller is a back-end user or
     * anonymous.
     * Expected result: 401 for both; the property does not open this endpoint.
     */
    @Test
    public void getHealthSettings_detailedAuthenticationOff_stillRequiresAdministrator() {
        Config.setProperty(DETAILED_AUTH, "false");
        try {
            assertUnauthorized(() -> new HealthResource().getHealthSettings(requestFor(backendUser),
                    new MockHttpResponse()));
            assertUnauthorized(() -> new HealthResource().getHealthSettings(requestFor(null),
                    new MockHttpResponse()));
        } finally {
            Config.setProperty(DETAILED_AUTH, previous.get(DETAILED_AUTH));
        }
    }

    /**
     * Method to test: {@link ObservabilityResource#getAudit}
     * Given scenario: a CMS Administrator, on a build where nothing implements {@code AuditStreamCountsSource}.
     * Expected result: the answer names the node and says the audit stream is not in this version, with null counts
     * and start time rather than zeros (FR-037).
     */
    @Test
    public void getAudit_cmsAdministrator_notInThisVersion() {
        final var view = new ObservabilityResource().getAudit(requestFor(adminUser), new MockHttpResponse())
                .getEntity();

        assertNotNull(view.node().serverId());
        assertNotNull(view.node().name());
        assertNotNull(view.generatedAt());
        assertEquals("NOT_IN_THIS_VERSION", String.valueOf(view.availability()));
        assertNull(view.written());
        assertNull(view.dropped());
        assertNull(view.failed());
        assertNull(view.since());
    }

    /**
     * Method to test: {@link ObservabilityResource#getAudit}
     * Given scenario: no signed-in user.
     * Expected result: 401.
     */
    @Test
    public void getAudit_anonymous_isRejected() {
        assertUnauthorized(() -> new ObservabilityResource().getAudit(requestFor(null), new MockHttpResponse()));
    }

    /**
     * Method to test: {@link ObservabilityResource#getAudit}
     * Given scenario: a back-end user who is not a CMS Administrator.
     * Expected result: 401.
     */
    @Test
    public void getAudit_backendUser_isRejected() {
        assertUnauthorized(() -> new ObservabilityResource().getAudit(requestFor(backendUser),
                new MockHttpResponse()));
    }

    /**
     * Method to test: {@link ObservabilityResource#getMetrics}
     * Given scenario: a CMS Administrator reads the node's metrics.
     * Expected result: the node that answered, when the answer was built, the collection state, whether
     * configuration is managed, and every metric key of the contract, each with a state; a figure that is not OK
     * carries no value.
     */
    @Test
    public void getMetrics_cmsAdministrator_readsMetrics() {
        final MetricsView view = new ObservabilityResource().getMetrics(requestFor(adminUser), new MockHttpResponse())
                .getEntity();

        assertNotNull(view.node());
        assertNotNull(view.node().serverId());
        assertNotNull(view.generatedAt());
        assertNotNull(view.collection());
        assertFalse(view.configurationManaged());

        final Set<String> keys = view.metrics().stream().map(MetricView::key).collect(Collectors.toSet());
        if ("ENABLED".equals(String.valueOf(view.collection()))) {
            assertEquals(Set.of("db.connections.active", "db.connections.max", "db.connections.waiting",
                    "http.requests.perMinute", "http.errors.serverShare", "http.errors.clientShare",
                    "http.requests.inProgress", "http.responseTime.averageMs", "sessions.active",
                    "memory.heap.usedBytes", "memory.heap.availableBytes", "gc.timePercent",
                    "search.reachable", "search.clusterState", "cache.hitRatePercent",
                    "cache.invalidations.dropped", "cache.invalidations.failed"), keys);
        } else {
            assertEquals(Set.of("search.reachable", "search.clusterState", "cache.invalidations.dropped",
                    "cache.invalidations.failed"), keys);
        }
        for (final MetricView metric : view.metrics()) {
            assertNotNull(metric.key() + " state", metric.state());
            assertNotNull(metric.key() + " unit", metric.unit());
            assertNotNull(metric.key() + " period", metric.period());
            if (!"OK".equals(String.valueOf(metric.state()))) {
                assertNull(metric.key() + " value", metric.value());
                assertNull(metric.key() + " text", metric.text());
            }
        }
    }

    /**
     * Method to test: {@link ObservabilityResource#getMetrics}
     * Given scenario: no signed-in user.
     * Expected result: 401 and no node data.
     */
    @Test
    public void getMetrics_anonymous_isRejected() {
        assertUnauthorized(() -> new ObservabilityResource().getMetrics(requestFor(null), new MockHttpResponse()));
    }

    /**
     * Method to test: {@link ObservabilityResource#getMetrics}
     * Given scenario: a back-end user who is not a CMS Administrator.
     * Expected result: 401 and no node data.
     */
    @Test
    public void getMetrics_backendUser_isRejected() {
        assertUnauthorized(() -> new ObservabilityResource().getMetrics(requestFor(backendUser),
                new MockHttpResponse()));
    }

    /**
     * Method to test: {@link ObservabilityResource#getAudit}
     * Given scenario: a back-end user whose role layout holds {@code observability-beta}, and who is not a CMS
     * Administrator.
     * Expected result: 401; holding the portlet does not grant access to the audit counts.
     */
    @Test
    public void getAudit_userWithPortletInLayout_isRejected() {
        assertUnauthorized(() -> new ObservabilityResource().getAudit(requestFor(portletOnlyUser),
                new MockHttpResponse()));
    }

    /**
     * Method to test: {@link ObservabilityResource#getMetrics}
     * Given scenario: a back-end user whose role layout holds {@code observability-beta}, and who is not a CMS
     * Administrator.
     * Expected result: 401; holding the portlet does not grant access to node data.
     */
    @Test
    public void getMetrics_userWithPortletInLayout_isRejected() {
        assertUnauthorized(() -> new ObservabilityResource().getMetrics(requestFor(portletOnlyUser),
                new MockHttpResponse()));
    }

    private static void assertUnauthorized(final org.junit.function.ThrowingRunnable call) {
        final SecurityException refusal = assertThrows(SecurityException.class, call);
        assertEquals(Response.Status.UNAUTHORIZED.getStatusCode(), refusal.getResponse().getStatus());
    }

    /**
     * Removes a user created for these tests. Deleting a user looks up the role of the system user, which it reaches
     * only while the {@link Role#SYSTEM} role is in the role cache, so the role is loaded back first.
     *
     * @param user the user to remove; {@code null} is ignored
     */
    private static void removeUser(final User user) {
        if (null != user) {
            try {
                APILocator.getRoleAPI().loadRoleByKey(Role.SYSTEM);
            } catch (final DotDataException e) {
                Logger.error(ObservabilityResourceIntegrationTest.class, "Unable to load the System role", e);
            }
            UserDataGen.remove(user);
        }
    }

    /**
     * Builds a request on the observability path, signed in as the given user.
     *
     * @param user the signed-in user, or {@code null} for an anonymous request
     * @return the request
     */
    private static HttpServletRequest requestFor(final User user) {
        final MockHeaderRequest request = new MockHeaderRequest(
                new MockSessionRequest(
                        new MockAttributeRequest(
                                new MockHttpRequestIntegrationTest("localhost", "/api/v1/observability/health")
                                        .request())
                                .request())
                        .request());
        if (null != user) {
            request.setAttribute(WebKeys.USER, user);
        }
        return request;
    }
}
