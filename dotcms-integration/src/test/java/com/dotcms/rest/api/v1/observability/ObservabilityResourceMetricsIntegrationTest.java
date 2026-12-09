package com.dotcms.rest.api.v1.observability;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.fail;

import com.dotcms.datagen.LayoutDataGen;
import com.dotcms.datagen.RoleDataGen;
import com.dotcms.datagen.UserDataGen;
import com.dotcms.mock.request.MockAttributeRequest;
import com.dotcms.mock.request.MockHttpRequestIntegrationTest;
import com.dotcms.mock.request.MockSessionRequest;
import com.dotcms.mock.response.MockHttpResponse;
import com.dotcms.rest.exception.SecurityException;
import com.dotcms.util.IntegrationTestInitService;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.Layout;
import com.dotmarketing.business.Role;
import com.dotmarketing.business.RoleAPI;
import com.liferay.portal.model.User;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import javax.servlet.http.HttpServletRequest;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

/**
 * Integration tests for {@link ObservabilityResource}.
 *
 * <p>This branch adds only the {@code GET /api/v1/observability/metrics} cases. The class, its
 * health cases and its suite registration belong to the branch that introduces the resource; when
 * the two meet, these cases move into that class unchanged.</p>
 */
public class ObservabilityResourceMetricsIntegrationTest {

    private static final String PORTLET_ID = "observability-beta";

    private static ObservabilityResource resource;
    private static Role backEndRole;
    private static User administrator;

    private static final List<User> usersToClean = new ArrayList<>();
    private static final List<Role> rolesToClean = new ArrayList<>();
    private static final List<Layout> layoutsToClean = new ArrayList<>();

    @BeforeClass
    public static void prepare() throws Exception {
        IntegrationTestInitService.getInstance().init();
        resource = new ObservabilityResource();
        final RoleAPI roleAPI = APILocator.getRoleAPI();
        backEndRole = roleAPI.loadBackEndUserRole();
        administrator = track(new UserDataGen().roles(backEndRole, roleAPI.loadCMSAdminRole()).nextPersisted());
    }

    @AfterClass
    public static void cleanUp() throws Exception {
        usersToClean.forEach(UserDataGen::remove);
        rolesToClean.forEach(RoleDataGen::remove);
        // delete through a freshly loaded instance: the Hibernate session may already hold another
        // copy of the row, and deleting the data-gen instance would collide with it
        for (final Layout layout : layoutsToClean) {
            APILocator.getLayoutAPI().removeLayout(APILocator.getLayoutAPI().findLayout(layout.getId()));
        }
        // the deletions above cleared the role cache; load the back-end role again so the next
        // class's REST auth check does not start against a cold cache
        APILocator.getRoleAPI().loadBackEndUserRole();
    }

    /**
     * Method to test: {@link ObservabilityResource#getMetrics}
     * Given Scenario: an administrator reads the node's metrics.
     * Expected Result: the node that answered, when the answer was built, the collection state,
     * whether configuration is managed, and every metric key of the contract, each with a state;
     * a figure that is not OK carries no value.
     */
    @Test
    public void administrator_readsMetrics() {
        final ResponseEntityMetricsView response =
                resource.getMetrics(requestFor(administrator), new MockHttpResponse().response());

        final MetricsView view = response.getEntity();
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
     * Given Scenario: no user is signed in.
     * Expected Result: 401 and no node data.
     */
    @Test
    public void anonymous_getsUnauthorized() {
        assertUnauthorized(baseRequest().request());
    }

    /**
     * Method to test: {@link ObservabilityResource#getMetrics}
     * Given Scenario: a back-end user who is not an administrator.
     * Expected Result: 401 and no node data.
     */
    @Test
    public void backEndUser_getsUnauthorized() {
        assertUnauthorized(requestFor(track(new UserDataGen().roles(backEndRole).nextPersisted())));
    }

    /**
     * Method to test: {@link ObservabilityResource#getMetrics}
     * Given Scenario: a back-end user who is not an administrator but whose tools hold the
     * observability portlet.
     * Expected Result: 401: the portlet in the layout does not grant access to node data.
     */
    @Test
    public void userWithPortletInLayout_getsUnauthorized() {
        final Layout layout = new LayoutDataGen().portletIds(PORTLET_ID).nextPersisted();
        layoutsToClean.add(layout);
        final Role toolsRole = new RoleDataGen().layout(layout).nextPersisted();
        rolesToClean.add(toolsRole);

        assertUnauthorized(requestFor(track(new UserDataGen().roles(backEndRole, toolsRole).nextPersisted())));
    }

    private static void assertUnauthorized(final HttpServletRequest request) {
        try {
            resource.getMetrics(request, new MockHttpResponse().response());
            fail("expected 401");
        } catch (final SecurityException e) {
            assertEquals(401, e.getResponse().getStatus());
        }
    }

    private static User track(final User user) {
        usersToClean.add(user);
        return user;
    }

    private static MockSessionRequest baseRequest() {
        return new MockSessionRequest(
                new MockAttributeRequest(
                        new MockHttpRequestIntegrationTest("localhost", "/api/v1/observability/metrics").request())
                        .request());
    }

    private static HttpServletRequest requestFor(final User user) {
        final MockSessionRequest request = baseRequest();
        request.getSession().setAttribute(com.liferay.portal.util.WebKeys.USER_ID, user.getUserId());
        return request.request();
    }
}
