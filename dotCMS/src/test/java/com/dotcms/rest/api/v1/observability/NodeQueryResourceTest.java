package com.dotcms.rest.api.v1.observability;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.dotcms.observability.ObservabilityFeature;
import com.dotcms.observability.cluster.NodeCallTokens;
import com.dotmarketing.business.Role;
import com.dotmarketing.business.RoleAPI;
import com.dotmarketing.exception.DotDataException;
import com.liferay.portal.model.User;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import javax.servlet.http.HttpServletRequest;
import javax.ws.rs.NotFoundException;
import javax.ws.rs.core.MultivaluedHashMap;
import javax.ws.rs.core.Response;
import javax.ws.rs.core.UriInfo;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/**
 * Tests {@link NodeQueryResource}, the internal endpoint another node of this installation calls for an every-node
 * query. It accepts only a node-call token in {@code X-DotCMS-Node-Call}, checks it, then checks again that the user
 * it names is a CMS Administrator. Every refusal is a 403 with no detail; an unknown query and a turned-off feature
 * are 404.
 */
public class NodeQueryResourceTest {

    private final NodeCallTokens tokens = new NodeCallTokens(() -> "secret".getBytes(StandardCharsets.UTF_8),
            Clock.systemUTC());
    private final User admin = mock(User.class);
    private final User editor = mock(User.class);
    private final AtomicReference<Map<String, String>> paramsSeen = new AtomicReference<>();
    private NodeQueryResource resource;

    @Before
    public void setUp() {
        ObservabilityFeature.setEnabledForTesting(true);
        final Map<String, User> users = Map.of("admin", admin, "editor", editor);
        resource = new NodeQueryResource(tokens, () -> "me", users::get, user -> user == admin,
                Map.of("metrics", (params, user) -> {
                    paramsSeen.set(params);
                    return Map.of("answeredFor", user == admin ? "admin" : "other");
                }));
    }

    @After
    public void tearDown() {
        ObservabilityFeature.setEnabledForTesting(null);
    }

    /**
     * Given: a valid token for this node, the metrics query and an administrator.
     * When:  the endpoint is called with a parameter.
     * Then:  it answers 200 with the query's answer, built with the parameters and the user.
     */
    @Test
    public void query_answersAValidCall() {
        final Response response = resource.query(request(tokens.issue("admin", "me", "metrics")), "metrics",
                uri(Map.of("level", "WARN")));

        assertEquals(200, response.getStatus());
        assertEquals(Map.of("answeredFor", "admin"), response.getEntity());
        assertEquals(Map.of("level", "WARN"), paramsSeen.get());
    }

    /**
     * Given: calls with no token, a token for another node, a token for another query, a token used twice, and a
     *        valid token for a user who is not a CMS Administrator or no longer exists.
     * When:  each calls the endpoint.
     * Then:  each is refused with 403 and no body, and the query never runs.
     */
    @Test
    public void query_refusesEveryInvalidCall() {
        final String used = tokens.issue("admin", "me", "metrics");
        assertEquals(200, resource.query(request(used), "metrics", uri(Map.of())).getStatus());
        paramsSeen.set(null);

        for (final String token : List.of("", tokens.issue("admin", "other-node", "metrics"),
                tokens.issue("admin", "me", "logs"), used, tokens.issue("editor", "me", "metrics"),
                tokens.issue("nobody", "me", "metrics"))) {
            final Response response = resource.query(request(token), "metrics", uri(Map.of()));
            assertEquals(403, response.getStatus());
            assertNull(response.getEntity());
        }
        assertEquals(403, resource.query(mock(HttpServletRequest.class), "metrics", uri(Map.of())).getStatus());
        assertNull(paramsSeen.get());
    }

    /**
     * Given: an API token sent as a bearer value instead of a node-call token.
     * When:  the endpoint is called.
     * Then:  it is refused; the endpoint reads only its own header.
     */
    @Test
    public void query_ignoresAuthorization() {
        final HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getHeader("Authorization")).thenReturn("Bearer " + tokens.issue("admin", "me", "metrics"));

        assertEquals(403, resource.query(request, "metrics", uri(Map.of())).getStatus());
    }

    /**
     * Given: a query name that no handler answers, and then the feature turned off.
     * When:  the endpoint is called.
     * Then:  both answer 404.
     */
    @Test
    public void query_answersNotFoundForAnUnknownQueryOrWhenOff() {
        assertThrows(NotFoundException.class,
                () -> resource.query(request(tokens.issue("admin", "me", "nope")), "nope", uri(Map.of())));

        ObservabilityFeature.setEnabledForTesting(false);
        assertThrows(NotFoundException.class,
                () -> resource.query(request(tokens.issue("admin", "me", "metrics")), "metrics", uri(Map.of())));
        assertTrue(paramsSeen.get() == null);
    }

    /**
     * Given: no user, an inactive administrator, an active user without the CMS Administrator role, and an active
     *        administrator.
     * When:  each is checked, and the roles cannot be read.
     * Then:  only the active administrator may read, and nobody may when the check fails.
     */
    @Test
    public void isActiveAdministrator_needsAnActiveUserWithTheAdministratorRole() throws Exception {
        final RoleAPI roles = mock(RoleAPI.class);
        final Role adminRole = mock(Role.class);
        when(roles.loadCMSAdminRole()).thenReturn(adminRole);
        when(roles.doesUserHaveRole(admin, adminRole)).thenReturn(true);
        final User inactive = mock(User.class);
        when(roles.doesUserHaveRole(inactive, adminRole)).thenReturn(true);
        when(admin.isActive()).thenReturn(true);
        when(editor.isActive()).thenReturn(true);

        assertFalse(NodeQueryResource.isActiveAdministrator(null, roles));
        assertFalse(NodeQueryResource.isActiveAdministrator(inactive, roles));
        assertFalse(NodeQueryResource.isActiveAdministrator(editor, roles));
        assertTrue(NodeQueryResource.isActiveAdministrator(admin, roles));

        when(roles.loadCMSAdminRole()).thenThrow(new DotDataException("unreadable"));
        assertFalse(NodeQueryResource.isActiveAdministrator(admin, roles));
    }

    private static HttpServletRequest request(final String token) {
        final HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getHeader(NodeCallTokens.HEADER)).thenReturn(token);
        return request;
    }

    private static UriInfo uri(final Map<String, String> params) {
        final MultivaluedHashMap<String, String> map = new MultivaluedHashMap<>();
        new HashMap<>(params).forEach(map::add);
        final UriInfo uriInfo = mock(UriInfo.class);
        when(uriInfo.getQueryParameters()).thenReturn(map);
        return uriInfo;
    }
}
