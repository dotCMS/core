package com.dotcms.rest.api.v1.index;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.dotcms.content.index.MigrationIndexVisibility;
import com.dotcms.content.index.migration.vtl.AuditReport;
import com.dotcms.content.index.migration.vtl.AuditRequest;
import com.dotcms.content.index.migration.vtl.Store;
import com.dotcms.content.index.migration.vtl.VtlAuditService;
import com.dotcms.datagen.RoleDataGen;
import com.dotcms.datagen.SiteDataGen;
import com.dotcms.datagen.TemplateDataGen;
import com.dotcms.datagen.UserDataGen;
import com.dotcms.mock.request.MockAttributeRequest;
import com.dotcms.mock.request.MockHeaderRequest;
import com.dotcms.mock.request.MockHttpRequestIntegrationTest;
import com.dotcms.mock.request.MockSessionRequest;
import com.dotcms.mock.response.MockHttpResponse;
import com.dotcms.rest.api.v1.DotObjectMapperProvider;
import com.dotcms.rest.exception.SecurityException;
import com.dotcms.util.IntegrationTestInitService;
import com.dotmarketing.beans.Host;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.Role;
import com.dotmarketing.business.RoleAPI;
import com.dotmarketing.portlets.templates.model.Template;
import com.fasterxml.jackson.databind.JsonNode;
import com.liferay.portal.model.User;
import com.liferay.portal.util.WebKeys;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import javax.servlet.http.HttpServletRequest;
import javax.ws.rs.ForbiddenException;
import javax.ws.rs.core.Response;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;

/**
 * Integration tests for {@code GET /api/v1/index/migration/velocity/findings} ({@link VtlAuditResource},
 * issue #37520): only a CMS administrator who also holds the migration support role gets the
 * report; everyone else is refused before anything is read. The resource is called directly with
 * mocked requests, and its audit service is wrapped to record every call it receives.
 */
public class VtlAuditResourceTest {

    private static final String RAW = "#set($r = $estool.esRaw('{\"query\":{\"match_all\":{}}}'))\n$r";
    private static final long RUN = System.currentTimeMillis();

    private static final RecordingService service = new RecordingService();
    private static final VtlAuditResource resource = new VtlAuditResource(service);

    private static Host site;
    private static Template template;
    private static Role migrationRole;
    private static boolean createdMigrationRole;
    private static User adminWithRole;
    private static User adminWithoutRole;
    private static User nonAdminWithRole;

    @BeforeClass
    public static void prepare() throws Exception {
        IntegrationTestInitService.getInstance().init();
        final RoleAPI roleAPI = APILocator.getRoleAPI();
        migrationRole = roleAPI.loadRoleByKey(MigrationIndexVisibility.DEFAULT_VISIBILITY_ROLE_KEY);
        if (migrationRole == null) {
            migrationRole = new RoleDataGen().name("vtlaudit-migration-" + RUN)
                    .key(MigrationIndexVisibility.DEFAULT_VISIBILITY_ROLE_KEY).nextPersisted();
            createdMigrationRole = true;
        }
        final Role admin = roleAPI.loadCMSAdminRole();
        final Role backend = roleAPI.loadBackEndUserRole();
        adminWithRole = new UserDataGen().roles(admin, backend, migrationRole).nextPersisted();
        adminWithoutRole = new UserDataGen().roles(admin, backend).nextPersisted();
        nonAdminWithRole = new UserDataGen().roles(backend, migrationRole).nextPersisted();

        site = new SiteDataGen().name("vtlauditresource" + RUN + ".dotcms.com").nextPersisted();
        template = new TemplateDataGen().site(site).title("vtlaudit-resource-" + RUN).body(RAW)
                .nextPersisted();
    }

    @AfterClass
    public static void cleanup() {
        quietly(() -> TemplateDataGen.remove(template));
        for (final User user : List.of(adminWithRole, adminWithoutRole, nonAdminWithRole)) {
            quietly(() -> UserDataGen.remove(user));
        }
        if (createdMigrationRole) {
            quietly(() -> RoleDataGen.remove(migrationRole));
        }
        quietly(() -> APILocator.getHostAPI().archive(site, APILocator.systemUser(), false));
        quietly(() -> APILocator.getHostAPI().delete(site, APILocator.systemUser(), false));
    }

    @Before
    public void resetCalls() {
        service.calls.clear();
    }

    /**
     * Method to test: {@link VtlAuditResource#audit}
     * Given Scenario: a request with no authenticated user
     * ExpectedResult: 401, and the audit never runs
     */
    @Test
    public void testAudit_WhenAnonymous_ShouldReturn401AndReadNothing() {
        try {
            resource.audit(baseRequest(), new MockHttpResponse().response(), List.of(), false, false);
            fail("an anonymous call must be rejected");
        } catch (final SecurityException expected) {
            assertEquals(Response.Status.UNAUTHORIZED.getStatusCode(), expected.getResponse().getStatus());
        }
        assertTrue("nothing read", service.calls.isEmpty());
    }

    /**
     * Method to test: {@link VtlAuditResource#audit}
     * Given Scenario: a back-end user who holds the migration role but is not a CMS administrator
     * ExpectedResult: 403, and the audit never runs
     */
    @Test
    public void testAudit_WhenRoleWithoutAdmin_ShouldReturn403AndReadNothing() {
        assertForbidden(nonAdminWithRole);
    }

    /**
     * Method to test: {@link VtlAuditResource#audit}
     * Given Scenario: a CMS administrator without the migration role
     * ExpectedResult: 403 (an administrator alone is not enough), and the audit never runs
     */
    @Test
    public void testAudit_WhenAdminWithoutRole_ShouldReturn403AndReadNothing() {
        assertForbidden(adminWithoutRole);
    }

    /**
     * Method to test: {@link VtlAuditResource#audit}
     * Given Scenario: a CMS administrator holding the migration role, with a template that calls
     * esRaw
     * ExpectedResult: 200 with the contract's fields; the template is reported by location, and the
     * response carries no code
     */
    @Test
    public void testAudit_WhenAdminWithRole_ShouldReturnTheReportWithoutCode() throws Exception {
        final Response response = resource.audit(requestFor(adminWithRole),
                new MockHttpResponse().response(), List.of(), false, false);

        assertEquals(Response.Status.OK.getStatusCode(), response.getStatus());
        final AuditReport report = (AuditReport) response.getEntity();
        assertTrue(report.findings().stream()
                .anyMatch(finding -> template.getIdentifier().equals(finding.objectId())));

        final String json = DotObjectMapperProvider.getInstance().getDefaultObjectMapper()
                .writeValueAsString(report);
        final JsonNode body = DotObjectMapperProvider.getInstance().getDefaultObjectMapper().readTree(json);
        for (final String field : List.of("generatedAt", "totals", "noEquivalentUsage", "findings")) {
            assertTrue("contract field " + field, body.has(field));
        }
        assertNotNull(body.get("totals").get("unresolvableIncludes"));
        assertFalse("no code in the report", json.contains("estool"));
        assertEquals(List.of(new AuditRequest(EnumSet.allOf(Store.class), false, false)), service.calls);
    }

    /**
     * Method to test: {@link VtlAuditResource#audit}
     * Given Scenario: the store, locked-only and informational query parameters are set
     * ExpectedResult: they reach the audit as given, and only the requested store is returned
     */
    @Test
    public void testAudit_WhenQueryParameters_ShouldPassThemToTheAudit() {
        final Response response = resource.audit(requestFor(adminWithRole), new MockHttpResponse().response(),
                List.of("DB_TEMPLATE", "FILE_ASSET"), true, true);

        assertEquals(Response.Status.OK.getStatusCode(), response.getStatus());
        assertEquals(List.of(new AuditRequest(EnumSet.of(Store.DB_TEMPLATE, Store.FILE_ASSET), true, true)),
                service.calls);
        assertTrue(((AuditReport) response.getEntity()).findings().stream()
                .allMatch(finding -> finding.store() == Store.DB_TEMPLATE
                        || finding.store() == Store.FILE_ASSET));
    }

    // ================================================================ helpers

    private static void assertForbidden(final User user) {
        try {
            resource.audit(requestFor(user), new MockHttpResponse().response(), List.of(), false, false);
            fail("the call must be refused");
        } catch (final ForbiddenException expected) {
            assertEquals(Response.Status.FORBIDDEN.getStatusCode(), expected.getResponse().getStatus());
        }
        assertTrue("nothing read", service.calls.isEmpty());
    }

    private static HttpServletRequest baseRequest() {
        return new MockHeaderRequest(new MockSessionRequest(new MockAttributeRequest(
                new MockHttpRequestIntegrationTest(site.getHostname(), "/api/v1/index/migration/velocity/findings")
                        .request()).request()).request());
    }

    private static HttpServletRequest requestFor(final User user) {
        final HttpServletRequest request = baseRequest();
        request.getSession().setAttribute(WebKeys.USER_ID, user.getUserId());
        request.getSession().setAttribute(WebKeys.USER, user);
        return request;
    }

    private static void quietly(final ThrowingRunnable action) {
        try {
            action.run();
        } catch (final Exception e) {
            // cleanup must not hide the test result
        }
    }

    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Exception;
    }

    /** The real audit, recording every request it receives. */
    private static final class RecordingService extends VtlAuditService {

        private final List<AuditRequest> calls = new ArrayList<>();

        @Override
        public AuditReport audit(final AuditRequest request, final User user) {
            calls.add(request);
            return super.audit(request, user);
        }
    }
}
