package com.dotcms.observability.logging;

import static com.dotcms.observability.logging.LoggingTestSupport.created;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.dotcms.cdi.CDIUtils;
import com.dotcms.datagen.TestUserUtils;
import com.dotcms.mock.request.MockAttributeRequest;
import com.dotcms.mock.request.MockHeaderRequest;
import com.dotcms.mock.request.MockHttpRequestIntegrationTest;
import com.dotcms.mock.request.MockSessionRequest;
import com.dotcms.mock.response.MockHttpResponse;
import com.dotcms.rest.api.v1.system.logger.TimedChangeLoggerForm;
import com.dotcms.rest.api.v1.system.logger.LoggerResource;
import com.dotcms.test.util.ApiTokenTestUtils;
import java.util.List;
import java.util.Optional;
import javax.ws.rs.core.Response;
import org.apache.logging.log4j.LogManager;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

/**
 * Integration test of the level engine in a running server, on the global logger context: a package set to DEBUG,
 * through the engine's service and through {@code PUT /api/v1/logger}, makes classes in three different sub-packages
 * debug-enabled (FR-029, SC-004), and turning the change off returns them to their previous level.
 */
public class LogLevelEngineIntegrationTest {

    private static final ApiTokenTestUtils TOKENS = new ApiTokenTestUtils();

    @BeforeClass
    public static void prepare() throws Exception {
        LoggingTestSupport.prepare();
    }

    @AfterClass
    public static void cleanUp() throws Exception {
        TOKENS.close();
        LoggingTestSupport.cleanUp();
    }

    private static void assertThreeSubPackages(final String pkg, final boolean debug) {
        for (final String name : List.of(pkg + ".a.A", pkg + ".b.B", pkg + ".c.d.C")) {
            assertEquals(name, debug, LogManager.getLogger(name).isDebugEnabled());
        }
    }

    /**
     * Given: a package nobody logs through yet.
     * When:  it is set to DEBUG through the change service, then turned off.
     * Then:  classes in three sub-packages are debug-enabled, and are not once it is off.
     */
    @Test
    public void packageAtDebug_throughTheService_reachesItsClasses() throws Exception {
        final String pkg = "com.dotcms.observability.it.engine" + System.nanoTime();
        final LoggingChangeService service = CDIUtils.getBeanThrows(LoggingChangeService.class);

        final String changeId = created(service.setLevel(List.of(pkg), "DEBUG", Optional.of(5), ChangeOrigin.PORTLET,
                TestUserUtils.getAdminUser()).change().id());
        assertThreeSubPackages(pkg, true);

        service.turnOff(changeId, TestUserUtils.getAdminUser());
        assertThreeSubPackages(pkg, false);
    }

    /**
     * Given: a package nobody logs through yet.
     * When:  it is set to DEBUG through {@code PUT /api/v1/logger}.
     * Then:  classes in three sub-packages are debug-enabled.
     */
    @Test
    public void packageAtDebug_throughTheLegacyApi_reachesItsClasses() throws Exception {
        final String pkg = "com.dotcms.observability.it.legacy" + System.nanoTime();
        final MockHeaderRequest request = new MockHeaderRequest(new MockSessionRequest(new MockAttributeRequest(
                new MockHttpRequestIntegrationTest("localhost", "/api/v1/logger").request()).request()).request());
        request.setHeader("Authorization", TOKENS.adminBearerHeader());

        final Response response = new LoggerResource().changeLoggerLevel(request, new MockHttpResponse().response(),
                new TimedChangeLoggerForm(pkg, "DEBUG", 5));

        assertEquals(200, response.getStatus());
        assertThreeSubPackages(pkg, true);
        final LoggingChangeService service = CDIUtils.getBeanThrows(LoggingChangeService.class);
        final LoggingChange change = CDIUtils.getBeanThrows(LoggingStateReconciler.class).activeChanges().stream()
                .filter(c -> c.names().equals(List.of(pkg))).findFirst().orElseThrow();
        created(change.id());
        assertTrue(change.endsAt().isPresent());
        service.turnOff(change.id(), TestUserUtils.getAdminUser());
        assertFalse(LogManager.getLogger(pkg + ".a.A").isDebugEnabled());
    }
}
