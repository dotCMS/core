package com.dotcms.rest.api.v1.system.logger;

import static com.dotcms.observability.logging.LoggingTestSupport.created;
import static com.dotcms.observability.logging.LoggingTestSupport.errorCode;
import static com.dotcms.observability.logging.LoggingTestSupport.invoke;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.dotcms.cdi.CDIUtils;
import com.dotcms.mock.request.MockAttributeRequest;
import com.dotcms.mock.request.MockHeaderRequest;
import com.dotcms.mock.request.MockHttpRequestIntegrationTest;
import com.dotcms.mock.request.MockSessionRequest;
import com.dotcms.mock.response.MockHttpResponse;
import com.dotcms.observability.logging.ChangeOrigin;
import com.dotcms.observability.logging.LoggingChange;
import com.dotcms.observability.logging.LoggingStateReconciler;
import com.dotcms.observability.logging.LoggingTestSupport;
import com.dotcms.observability.logging.RecordAction;
import com.dotcms.rest.ResponseEntityView;
import com.dotcms.rest.exception.SecurityException;
import com.dotcms.test.util.ApiTokenTestUtils;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.common.db.DotConnect;
import com.dotmarketing.exception.DoesNotExistException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.loggers.Log4jUtil;
import com.liferay.portal.ejb.UserTestUtil;
import com.liferay.portal.model.User;
import java.util.List;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.ws.rs.core.Response;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

/**
 * Integration tests for the changed {@code PUT /api/v1/logger} and its reads (contracts/logger-api-changes.md,
 * FR-029, FR-031, FR-034, FR-036): the answer keeps its fields and adds {@code confirmation}; a package reaches its
 * classes; protected and malformed names are refused and nothing is applied; changes are recorded with origin API;
 * names are trimmed; {@code ROOT} is the root logger; the duration is optional and bounded; access rules are
 * unchanged; the deprecated cluster event is no longer published; and the reads create no logger.
 */
public class LoggerResourceIntegrationTest {

    private static final ApiTokenTestUtils TOKENS = new ApiTokenTestUtils();
    private static final String PKG = "com.dotcms.observability.it.legacy";
    private final LoggerResource resource = new LoggerResource();

    @BeforeClass
    public static void prepare() throws Exception {
        LoggingTestSupport.prepare();
    }

    @AfterClass
    public static void cleanUp() throws Exception {
        TOKENS.close();
        LoggingTestSupport.cleanUp();
    }

    private static MockHeaderRequest baseRequest() {
        return new MockHeaderRequest(new MockSessionRequest(new MockAttributeRequest(
                new MockHttpRequestIntegrationTest("localhost", "/api/v1/logger").request()).request()).request());
    }

    private static HttpServletRequest admin() {
        final MockHeaderRequest request = baseRequest();
        request.setHeader("Authorization", TOKENS.adminBearerHeader());
        return request;
    }

    private static HttpServletResponse response() {
        return new MockHttpResponse().response();
    }

    /** Remembers and returns the active change holding exactly these names, set through the legacy API. */
    private static LoggingChange activeChangeFor(final List<String> names) {
        final LoggingChange change = CDIUtils.getBeanThrows(LoggingStateReconciler.class).activeChanges().stream()
                .filter(c -> c.names().equals(names)).findFirst().orElseThrow();
        created(change.id());
        return change;
    }

    /**
     * Given: a package nobody logs through, set to DEBUG with a duration.
     * When:  the answer and the stored state are read.
     * Then:  the entity still lists name and level, a {@code confirmation} is added, classes in the package are
     *        debug-enabled, and a LEVEL_SET entry with origin API was recorded for a change ending in 5 minutes.
     */
    @Test
    public void put_keepsTheAnswer_addsConfirmation_andRecordsTheChange() throws Exception {
        final String pkg = PKG + ".put" + System.nanoTime();

        final Response response = resource.changeLoggerLevel(admin(), response(), new TimedChangeLoggerForm(pkg, "DEBUG", 5));

        assertEquals(200, response.getStatus());
        final ResponseEntityLoggerChangeView body = (ResponseEntityLoggerChangeView) response.getEntity();
        assertEquals(1, body.getEntity().size());
        assertEquals(pkg, body.getEntity().get(0).getName());
        assertEquals("DEBUG", body.getEntity().get(0).getLevel());
        assertNotNull(body.getConfirmation());
        assertTrue(LogManager.getLogger(pkg + ".sub.Klass").isDebugEnabled());

        final LoggingChange change = activeChangeFor(List.of(pkg));
        assertEquals(ChangeOrigin.API, change.origin());
        assertTrue(change.endsAt().isPresent());
        assertEquals(1, LoggingTestSupport.records(change.id(), RecordAction.LEVEL_SET));
    }

    /**
     * Given: a request naming an ordinary logger and a protected one.
     * When:  it is sent.
     * Then:  400 PROTECTED_LOGGER, and the ordinary logger was not changed either.
     */
    @Test
    public void protectedName_refusesTheWholeRequest() throws Exception {
        final String ordinary = PKG + ".notApplied" + System.nanoTime();

        final Response response = invoke(() -> resource.changeLoggerLevel(admin(), response(),
                new TimedChangeLoggerForm(ordinary + ",com.dotmarketing.util.SecurityLogger", "OFF", null)));

        assertEquals(400, response.getStatus());
        assertEquals("PROTECTED_LOGGER", errorCode(response));
        assertEquals(Level.INFO, LogManager.getLogger(ordinary).getLevel());
    }

    /**
     * Given: names with spaces and an empty part.
     * When:  they are sent.
     * Then:  {@code a, b,} names {@code a} and {@code b}.
     */
    @Test
    public void names_areTrimmed_andEmptyPartsDropped() throws Exception {
        final String a = PKG + ".trimA" + System.nanoTime();
        final String b = PKG + ".trimB" + System.nanoTime();

        final Response response = resource.changeLoggerLevel(admin(), response(),
                new TimedChangeLoggerForm(a + ", " + b + ",", "WARN", null));

        assertEquals(200, response.getStatus());
        activeChangeFor(List.of(a, b));
        assertEquals(Level.WARN, LogManager.getLogger(a).getLevel());
        assertEquals(Level.WARN, LogManager.getLogger(b).getLevel());
    }

    /**
     * Given: a malformed name.
     * When:  it is sent.
     * Then:  400 INVALID_LOGGER_NAME.
     */
    @Test
    public void malformedName_is400() throws Exception {
        final Response response = invoke(() -> resource.changeLoggerLevel(admin(), response(),
                new TimedChangeLoggerForm("not a logger", "DEBUG", null)));

        assertEquals(400, response.getStatus());
        assertEquals("INVALID_LOGGER_NAME", errorCode(response));
    }

    /**
     * Given: {@code ROOT} at ERROR for one minute.
     * When:  it is sent.
     * Then:  the root logger is ERROR, and no logger literally named ROOT was created; turning it off restores it.
     */
    @Test
    public void root_isTheRootLogger() throws Exception {
        final Level before = Log4jUtil.getLoggerContext().getRootLogger().getLevel();
        try {
            assertEquals(200, resource.changeLoggerLevel(admin(), response(),
                    new TimedChangeLoggerForm("ROOT", "ERROR", 1)).getStatus());

            assertEquals(Level.ERROR, Log4jUtil.getLoggerContext().getRootLogger().getLevel());
            assertFalse(Log4jUtil.getLoggerContext().hasLogger("ROOT"));
        } finally {
            final LoggingChange root = activeChangeFor(List.of(""));
            CDIUtils.getBeanThrows(com.dotcms.observability.logging.LoggingChangeService.class)
                    .turnOff(root.id(), APILocator.systemUser());
        }
        assertEquals(before, Log4jUtil.getLoggerContext().getRootLogger().getLevel());
    }

    /**
     * Given: durations of 0 and 241, and an invalid level.
     * When:  they are sent.
     * Then:  400 for each; the invalid level keeps today's answer.
     */
    @Test
    public void durationOutOfRange_andInvalidLevel_are400() throws Exception {
        for (final int minutes : List.of(0, 241)) {
            final Response response = invoke(() -> resource.changeLoggerLevel(admin(), response(),
                    new TimedChangeLoggerForm(PKG + ".duration", "DEBUG", minutes)));
            assertEquals(400, response.getStatus());
            assertEquals("DURATION_OUT_OF_RANGE", errorCode(response));
        }
        try {
            resource.changeLoggerLevel(admin(), response(), new TimedChangeLoggerForm(PKG, "VERBOSE", null));
            fail("an invalid level must be refused");
        } catch (final IllegalArgumentException expected) {
            // today's answer: the exception mapper turns this into 400
        }
    }

    /**
     * Given: a signed-in non-administrator, an anonymous caller and an administrator sending no names.
     * When:  each sends a PUT.
     * Then:  403 (DotSecurityException), 401 and 404 (DoesNotExistException), as today.
     */
    @Test
    public void accessRules_areUnchanged() throws Exception {
        final User user = UserTestUtil.getUser("lgr" + System.nanoTime(), false, true);
        APILocator.getRoleAPI().addRoleToUser(APILocator.getRoleAPI().loadBackEndUserRole(), user);
        final MockHeaderRequest nonAdmin = baseRequest();
        nonAdmin.setHeader("Authorization", TOKENS.bearerHeader(user));
        try {
            resource.changeLoggerLevel(nonAdmin, response(), new TimedChangeLoggerForm(PKG, "DEBUG", null));
            fail("a non-administrator must be refused");
        } catch (final DotSecurityException expected) {
            // 403
        }
        try {
            resource.changeLoggerLevel(baseRequest(), response(), new TimedChangeLoggerForm(PKG, "DEBUG", null));
            fail("an anonymous caller must be refused");
        } catch (final SecurityException expected) {
            assertEquals(401, expected.getResponse().getStatus());
        }
        try {
            resource.changeLoggerLevel(admin(), response(), new TimedChangeLoggerForm(null, "DEBUG", null));
            fail("a request with no names must answer 404");
        } catch (final DoesNotExistException expected) {
            // 404
        }
    }

    /**
     * Given: the time before a successful PUT.
     * When:  the PUT has been answered and the asynchronous publish window has passed.
     * Then:  no {@code ChangeLoggerLevelEvent} was written to the system events table.
     */
    @Test
    @SuppressWarnings("deprecation")
    public void successfulPut_publishesNoChangeLoggerLevelEvent() throws Exception {
        final long before = System.currentTimeMillis();
        final String name = PKG + ".noEvent" + System.nanoTime();

        assertEquals(200, resource.changeLoggerLevel(admin(), response(), new TimedChangeLoggerForm(name, "WARN", null))
                .getStatus());
        activeChangeFor(List.of(name));
        Thread.sleep(2_000);

        final List<?> events = new DotConnect().setSQL(
                        "SELECT identifier FROM system_event WHERE created >= ? AND payload LIKE ?")
                .addParam(before).addParam("%" + ChangeLoggerLevelEvent.class.getName() + "%").loadObjectResults();
        assertEquals(List.of(), events);
    }

    /**
     * Given: names nobody has logged through.
     * When:  they are read with {@code GET /api/v1/logger/{name}} and the list is read with {@code GET /api/v1/logger}.
     * Then:  the single read answers the effective level, and neither read creates a Log4j logger.
     */
    @Test
    @SuppressWarnings("unchecked")
    public void reads_reportEffectiveLevels_withoutCreatingLoggers() throws Exception {
        final String pkg = PKG + ".read" + System.nanoTime();
        resource.changeLoggerLevel(admin(), response(), new TimedChangeLoggerForm(pkg, "DEBUG", 5));
        activeChangeFor(List.of(pkg));
        final String child = pkg + ".never.Logged";

        final Response single = resource.getLogger(admin(), response(), child);
        final LoggerView view = (LoggerView) ((ResponseEntityView<?>) single.getEntity()).getEntity();
        assertEquals(child, view.getName());
        assertEquals("DEBUG", view.getLevel());

        final Response all = resource.getLoggers(admin(), response());
        assertTrue(((List<LoggerView>) ((ResponseEntityView<?>) all.getEntity()).getEntity()).size() > 0);
        assertFalse(Log4jUtil.getLoggerContext().hasLogger(child));
    }
}
