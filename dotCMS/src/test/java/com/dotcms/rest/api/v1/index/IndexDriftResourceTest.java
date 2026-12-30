package com.dotcms.rest.api.v1.index;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.dotcms.content.index.MigrationIndexVisibility;
import com.dotcms.content.index.migration.drift.DriftException;
import com.dotcms.content.index.migration.drift.DriftFilters;
import com.dotcms.content.index.migration.drift.DriftSlot;
import com.dotcms.content.index.migration.drift.IndexDriftPage;
import com.dotcms.content.index.migration.drift.IndexDriftService;
import com.dotcms.content.index.migration.drift.IndexDriftService.Request;
import com.dotcms.rest.InitDataObject;
import com.dotcms.rest.WebResource;
import com.dotcms.rest.api.v1.index.IndexDriftResource.DriftError;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.Role;
import com.dotmarketing.business.RoleAPI;
import com.dotmarketing.business.UserAPI;
import com.dotmarketing.util.Config;
import com.liferay.portal.model.User;
import io.swagger.v3.oas.annotations.Hidden;
import java.lang.reflect.Method;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.ws.rs.ForbiddenException;
import javax.ws.rs.NotAuthorizedException;
import javax.ws.rs.core.Response;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

/**
 * The endpoint is a support tool that must stay invisible and harmless to everyone else. These tests
 * prove the order of its checks (authentication, then the access gate, then the parameters, and only
 * then the service), that a refused user learns nothing about the migration, that every bad parameter
 * is named in a 400, that the service's failures map to their statuses without leaking internals, and
 * that the endpoint stays out of the public API document.
 */
class IndexDriftResourceTest {

    private WebResource webResource;
    private User user;
    private IndexDriftService service;
    private final AtomicInteger serviceBuilt = new AtomicInteger();
    private boolean allowed;
    private final AtomicInteger gateCalls = new AtomicInteger();

    @BeforeEach
    void setUp() {
        webResource = mock(WebResource.class);
        user = mock(User.class);
        final InitDataObject init = mock(InitDataObject.class);
        when(init.getUser()).thenReturn(user);
        when(webResource.init(any(WebResource.InitBuilder.class))).thenReturn(init);
        service = mock(IndexDriftService.class);
        allowed = true;
    }

    private IndexDriftResource resource() {
        return new IndexDriftResource(webResource, () -> {
            serviceBuilt.incrementAndGet();
            return service;
        }, u -> {
            gateCalls.incrementAndGet();
            return allowed;
        });
    }

    private Response call(final String index, final String limit, final String cursor,
            final String contentType, final String since) {
        return resource().drift(mock(HttpServletRequest.class), mock(HttpServletResponse.class),
                index, limit, cursor, contentType, since);
    }

    private static IndexDriftPage page() {
        return new IndexDriftPage("working", IndexDriftPage.ENGINE, "idx.os",
                new IndexDriftPage.Phase(1, "PHASE_1_DUAL_WRITE_ES_READS"), List.of(), null, List.of(),
                false, null);
    }

    private void assertBadRequest(final Response response, final String parameter) {
        assertEquals(400, response.getStatus());
        final DriftError error = (DriftError) response.getEntity();
        assertTrue(error.message().contains(parameter), error.message());
        assertEquals(0, serviceBuilt.get(), "nothing is read for a bad request");
    }

    /** Not authenticated: the failure of authentication propagates and the gate is never asked. */
    @Test
    void notAuthenticated_beforeGate() {
        when(webResource.init(any(WebResource.InitBuilder.class)))
                .thenThrow(new NotAuthorizedException("auth"));
        assertThrows(NotAuthorizedException.class, () -> call("working", null, null, null, null));
        assertEquals(0, gateCalls.get());
    }

    /** Not a migration support user: 403 with a message that says nothing about the migration. */
    @Test
    void notSupportUser_403_accessDenied() {
        allowed = false;
        final ForbiddenException e = assertThrows(ForbiddenException.class,
                () -> call("working", null, null, null, null));
        assertEquals(IndexDriftResource.ACCESS_DENIED, e.getMessage());
        assertEquals("Access denied", e.getMessage());
        assertEquals(0, serviceBuilt.get());
    }

    /** The gate comes before validation: a refused user with bad parameters still gets 403. */
    @Test
    void gateBeforeValidation() {
        allowed = false;
        assertThrows(ForbiddenException.class, () -> call("foo", "0", null, null, "yesterday"));
    }

    /** {@code index} must be working or live. */
    @Test
    void badIndex_400() {
        assertBadRequest(call("foo", null, null, null, null), "index");
        assertBadRequest(call(null, null, null, null, null), "index");
    }

    /** {@code limit} must be a whole number from 1 to 1000. */
    @Test
    void badLimit_400() {
        assertBadRequest(call("working", "0", null, null, null), "limit");
        assertBadRequest(call("working", "1001", null, null, null), "limit");
        assertBadRequest(call("working", "ten", null, null, null), "limit");
    }

    /** {@code since} must be an ISO-8601 instant. */
    @Test
    void badSince_400() {
        assertBadRequest(call("working", null, null, null, "yesterday"), "since");
    }

    /** {@code contentType} is a variable, at most 255 characters. */
    @Test
    void contentTypeTooLong_400() {
        assertBadRequest(call("working", null, null,
                "x".repeat(IndexDriftResource.MAX_CONTENT_TYPE_LENGTH + 1), null), "contentType");
    }

    /** Valid parameters reach the service as one request; absent limit means 1000. */
    @Test
    void validCall_requestPassedToService() {
        when(service.run(any())).thenReturn(page());
        call("LIVE", null, "c", "Blog", "2026-11-01T00:00:00Z");
        final ArgumentCaptor<Request> request = ArgumentCaptor.forClass(Request.class);
        verify(service).run(request.capture());
        assertEquals(new Request(DriftSlot.LIVE, 1000, "c",
                new DriftFilters("Blog", Instant.parse("2026-11-01T00:00:00Z"))), request.getValue());
    }

    /** No filters: the request carries none. */
    @Test
    void noFilters_none() {
        when(service.run(any())).thenReturn(page());
        call("working", "5", null, null, null);
        verify(service).run(new Request(DriftSlot.WORKING, 5, null, DriftFilters.NONE));
    }

    /** A page is returned as it is, without the ResponseEntityView envelope. */
    @Test
    void ok_returnsThePageItself() {
        final IndexDriftPage page = page();
        when(service.run(any())).thenReturn(page);
        final Response response = call("working", null, null, null, null);
        assertEquals(200, response.getStatus());
        assertSame(page, response.getEntity());
    }

    /** A cursor the service rejects is a 400 that names the cursor. */
    @Test
    void badCursor_400() {
        when(service.run(any())).thenThrow(new DriftException(DriftException.Kind.BAD_REQUEST,
                "The cursor is not valid: it does not decode."));
        final Response response = call("working", null, "tampered", null, null);
        assertEquals(400, response.getStatus());
        assertTrue(((DriftError) response.getEntity()).message().contains("cursor"));
    }

    /** The service's refusals map to 409, 429 and 503 with the service's message only. */
    @Test
    void serviceErrors_mapped_withoutInternals() {
        final Object[][] cases = {
                {DriftException.Kind.CONFLICT, 409},
                {DriftException.Kind.BUSY, 429},
                {DriftException.Kind.UNAVAILABLE, 503}};
        for (final Object[] c : cases) {
            final DriftException.Kind kind = (DriftException.Kind) c[0];
            service = mock(IndexDriftService.class);
            when(service.run(any())).thenThrow(new DriftException(kind, "Try again later.",
                    new IllegalStateException("SELECT secret FROM jdbc:postgresql://db-host:5432")));
            final Response response = call("working", null, null, null, null);
            assertEquals(c[1], response.getStatus(), kind.name());
            final String body = ((DriftError) response.getEntity()).message();
            assertEquals("Try again later.", body);
            assertFalse(body.contains("SELECT") || body.contains("db-host"), body);
        }
    }

    /** The endpoint is absent from the public OpenAPI document. */
    @Test
    void hiddenFromOpenApi() throws Exception {
        assertNotNull(IndexDriftResource.class.getAnnotation(Hidden.class));
        final Method method = IndexDriftResource.class.getMethod("drift", HttpServletRequest.class,
                HttpServletResponse.class, String.class, String.class, String.class, String.class,
                String.class);
        assertNotNull(method.getAnnotation(Hidden.class));
    }

    /**
     * The default gate is the readiness gate itself: changing the role key moves both endpoints
     * together, so they can never admit different users.
     */
    @Test
    void defaultGate_followsTheReadinessRoleKey() throws Exception {
        final String previous = Config.getStringProperty(MigrationIndexVisibility.VISIBILITY_ROLE_KEY, null);
        final UserAPI userAPI = mock(UserAPI.class);
        when(userAPI.isCMSAdmin(user)).thenReturn(true);
        final RoleAPI roleAPI = mock(RoleAPI.class);
        final Role custom = mock(Role.class);
        when(roleAPI.loadRoleByKey("custom_drift_role")).thenReturn(custom);
        when(roleAPI.doesUserHaveRole(user, custom)).thenReturn(true);
        try (MockedStatic<APILocator> api = Mockito.mockStatic(APILocator.class)) {
            api.when(APILocator::getUserAPI).thenReturn(userAPI);
            api.when(APILocator::getRoleAPI).thenReturn(roleAPI);

            Config.setProperty(MigrationIndexVisibility.VISIBILITY_ROLE_KEY, "custom_drift_role");
            assertTrue(MigrationReadinessResource.isMigrationSupportUser(user));
            assertTrue(IndexDriftResource.DEFAULT_ACCESS_GATE.test(user));

            Config.setProperty(MigrationIndexVisibility.VISIBILITY_ROLE_KEY, "another_role");
            assertFalse(MigrationReadinessResource.isMigrationSupportUser(user));
            assertFalse(IndexDriftResource.DEFAULT_ACCESS_GATE.test(user));
        } finally {
            Config.setProperty(MigrationIndexVisibility.VISIBILITY_ROLE_KEY, previous);
        }
        verify(roleAPI, never()).loadRoleByKey(MigrationIndexVisibility.DEFAULT_VISIBILITY_ROLE_KEY);
    }
}
