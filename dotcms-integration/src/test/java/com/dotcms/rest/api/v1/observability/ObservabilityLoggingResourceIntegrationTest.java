package com.dotcms.rest.api.v1.observability;

import static com.dotcms.observability.logging.LoggingTestSupport.created;
import static com.dotcms.observability.logging.LoggingTestSupport.entity;
import static com.dotcms.observability.logging.LoggingTestSupport.errorCode;
import static com.dotcms.observability.logging.LoggingTestSupport.invoke;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.dotcms.datagen.SiteDataGen;
import com.dotcms.mock.request.MockAttributeRequest;
import com.dotcms.mock.request.MockHeaderRequest;
import com.dotcms.mock.request.MockHttpRequestIntegrationTest;
import com.dotcms.mock.request.MockSessionRequest;
import com.dotcms.mock.response.MockHttpResponse;
import com.dotcms.observability.logging.LoggingTestSupport;
import com.dotcms.rest.ResponseEntityView;
import com.dotcms.rest.api.v1.system.logger.TimedChangeLoggerForm;
import com.dotcms.rest.api.v1.system.logger.LoggerResource;
import com.dotcms.test.util.ApiTokenTestUtils;
import com.dotmarketing.beans.Host;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.loggers.Log4jUtil;
import com.liferay.portal.ejb.UserTestUtil;
import com.liferay.portal.model.User;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.ws.rs.core.Response;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

/**
 * Integration tests for {@link ObservabilityLoggingResource} ({@code /api/v1/observability/logging}): durations and
 * their refusals, conflicts, extension, turning off, the record of changes with paging, the protected-logger refusal,
 * the active list including changes made through the legacy API, the logger search, and administrator-only access
 * (FR-020, FR-022, FR-025, FR-026, FR-033, FR-034, FR-036, contracts/logging-api.md).
 */
public class ObservabilityLoggingResourceIntegrationTest {

    private static final ApiTokenTestUtils TOKENS = new ApiTokenTestUtils();
    private static final String PKG = "com.dotcms.observability.it.rest";
    private static ObservabilityLoggingResource resource;
    private static Host site;

    @BeforeClass
    public static void prepare() throws Exception {
        LoggingTestSupport.prepare();
        resource = new ObservabilityLoggingResource();
        site = new SiteDataGen().nextPersisted();
    }

    @AfterClass
    public static void cleanUp() throws Exception {
        TOKENS.close();
        LoggingTestSupport.cleanUp();
    }

    private static MockHeaderRequest baseRequest() {
        return new MockHeaderRequest(new MockSessionRequest(new MockAttributeRequest(
                new MockHttpRequestIntegrationTest(site.getHostname(), "/").request()).request()).request());
    }

    private static HttpServletRequest admin() {
        final MockHeaderRequest request = baseRequest();
        request.setHeader("Authorization", TOKENS.adminBearerHeader());
        return request;
    }

    private static HttpServletRequest as(final User user) {
        final MockHeaderRequest request = baseRequest();
        request.setHeader("Authorization", TOKENS.bearerHeader(user));
        return request;
    }

    private static HttpServletResponse response() {
        return new MockHttpResponse().response();
    }

    private static Response create(final LoggingChangeForm form) throws Exception {
        final Response response = invoke(() -> resource.createChange(admin(), response(), form));
        if (response.getStatus() == 201) {
            created(((LoggingChangeView) entity(response)).changeId());
        }
        return response;
    }

    private static LoggingChangeForm level(final String name, final String level, final Integer minutes) {
        return new LoggingChangeForm("LEVEL", null, name, level, minutes);
    }

    private static LoggingChangeForm profile(final String profileId, final Integer minutes) {
        return new LoggingChangeForm("PROFILE", profileId, null, null, minutes);
    }

    /**
     * Given: a profile turned on with no duration.
     * When:  the answer is read.
     * Then:  201, ACTIVE, ending 30 minutes after it started, latest allowed end four hours after, with a
     *        confirmation; the profile list shows it as the profile's active change.
     */
    @Test
    public void profile_defaultsTo30Minutes() throws Exception {
        final Response response = create(profile("scheduled-jobs", null));

        assertEquals(201, response.getStatus());
        final LoggingChangeView view = entity(response);
        assertEquals("ACTIVE", view.state());
        assertEquals("PROFILE", view.type());
        assertEquals(Duration.ofMinutes(30), Duration.between(Instant.parse(view.createdAt()),
                Instant.parse(view.endsAt())));
        assertEquals(Duration.ofMinutes(240), Duration.between(Instant.parse(view.createdAt()),
                Instant.parse(view.latestAllowedEndsAt())));
        assertNotNull(view.confirmation());

        final List<LogProfileView> profiles = entity(invoke(() -> resource.getProfiles(admin(), response())));
        assertEquals(7, profiles.size());
        assertEquals(view.changeId(), profiles.stream().filter(p -> p.id().equals("scheduled-jobs")).findFirst()
                .orElseThrow().activeChangeId());

        assertEquals(200, invoke(() -> resource.turnOffChange(admin(), response(), view.changeId())).getStatus());
    }

    /**
     * Given: durations of 0 and 241 minutes, and a WARN level with a duration.
     * When:  each is requested.
     * Then:  400 DURATION_OUT_OF_RANGE for the first two and 400 DURATION_NOT_ALLOWED for the third.
     */
    @Test
    public void durations_outOfRangeAndNotAllowed() throws Exception {
        for (final int minutes : List.of(0, 241)) {
            final Response response = create(level(PKG + ".range", "DEBUG", minutes));
            assertEquals(400, response.getStatus());
            assertEquals("DURATION_OUT_OF_RANGE", errorCode(response));
        }
        final Response notAllowed = create(level(PKG + ".warn", "WARN", 15));
        assertEquals(400, notAllowed.getStatus());
        assertEquals("DURATION_NOT_ALLOWED", errorCode(notAllowed));
    }

    /**
     * Given: an unknown profile, a malformed name, an unknown level, an unknown type and a protected logger.
     * When:  each is requested.
     * Then:  404 UNKNOWN_PROFILE, then 400 with INVALID_LOGGER_NAME, INVALID_LEVEL, INVALID_CHANGE_TYPE and
     *        PROTECTED_LOGGER; nothing is stored for the protected one.
     */
    @Test
    public void refusals_carryTheirCodes() throws Exception {
        final Response unknown = create(profile("no-such-profile", 30));
        assertEquals(404, unknown.getStatus());
        assertEquals("UNKNOWN_PROFILE", errorCode(unknown));

        assertEquals("INVALID_LOGGER_NAME", errorCode(create(level("a..b", "DEBUG", 5))));
        assertEquals("INVALID_LEVEL", errorCode(create(level(PKG, "VERBOSE", 5))));
        assertEquals("INVALID_CHANGE_TYPE", errorCode(create(new LoggingChangeForm("OTHER", null, PKG, "DEBUG", 5))));

        final Response protectedName = create(level("com.dotmarketing.util.SecurityLogger", "OFF", null));
        assertEquals(400, protectedName.getStatus());
        assertEquals("PROTECTED_LOGGER", errorCode(protectedName));
        final List<LoggingChangeView> active = entity(invoke(() -> resource.getActiveChanges(admin(), response())));
        assertTrue(active.stream().noneMatch(c -> c.names().contains("com.dotmarketing.util.SecurityLogger")));
    }

    /**
     * Given: an ACTIVE profile.
     * When:  it is turned on again.
     * Then:  409 PROFILE_ALREADY_ACTIVE carrying the active change, so the UI can offer to extend it.
     */
    @Test
    public void profileAlreadyActive_conflictCarriesTheActiveChange() throws Exception {
        final LoggingChangeView first = entity(create(profile("cache-invalidation", 10)));

        final Response second = create(profile("cache-invalidation", 10));

        assertEquals(409, second.getStatus());
        assertEquals("PROFILE_ALREADY_ACTIVE", errorCode(second));
        assertEquals(first.changeId(), ((LoggingChangeView) entity(second)).changeId());
        invoke(() -> resource.turnOffChange(admin(), response(), first.changeId()));
    }

    /**
     * Given: a timed change of 10 minutes and an until-restart change.
     * When:  the first is extended by 20 minutes, then by 240, and the second by 10.
     * Then:  the end moves by 20 minutes; the second extension answers END_TIME_BEYOND_MAXIMUM; the untimed change
     *        answers NOT_EXTENDABLE; an extension of 0 answers DURATION_OUT_OF_RANGE.
     */
    @Test
    public void extend() throws Exception {
        final LoggingChangeView timed = entity(create(level(PKG + ".extend", "DEBUG", 10)));

        final LoggingChangeView extended = entity(invoke(() -> resource.extendChange(admin(), response(),
                timed.changeId(), new ExtendChangeForm(20))));
        assertEquals(Duration.ofMinutes(20), Duration.between(Instant.parse(timed.endsAt()),
                Instant.parse(extended.endsAt())));

        assertEquals("END_TIME_BEYOND_MAXIMUM", errorCode(invoke(() -> resource.extendChange(admin(), response(),
                timed.changeId(), new ExtendChangeForm(240)))));
        assertEquals("DURATION_OUT_OF_RANGE", errorCode(invoke(() -> resource.extendChange(admin(), response(),
                timed.changeId(), new ExtendChangeForm(0)))));

        final LoggingChangeView untimed = entity(create(level(PKG + ".untimed", "WARN", null)));
        assertNull(untimed.endsAt());
        assertEquals("NOT_EXTENDABLE", errorCode(invoke(() -> resource.extendChange(admin(), response(),
                untimed.changeId(), new ExtendChangeForm(10)))));
    }

    /**
     * Given: an ACTIVE change.
     * When:  it is turned off, turned off again, and an unknown id is turned off.
     * Then:  TURNED_OFF with who and when; then 409 CHANGE_NOT_ACTIVE; then 404 CHANGE_NOT_FOUND. Reading it back
     *        shows the TURNED_OFF state.
     */
    @Test
    public void turnOff() throws Exception {
        final LoggingChangeView change = entity(create(level(PKG + ".off", "DEBUG", 10)));

        final LoggingChangeView off = entity(invoke(() -> resource.turnOffChange(admin(), response(),
                change.changeId())));
        assertEquals("TURNED_OFF", off.state());
        assertNotNull(off.endedBy());
        assertNotNull(off.endedAt());

        final Response again = invoke(() -> resource.turnOffChange(admin(), response(), change.changeId()));
        assertEquals(409, again.getStatus());
        assertEquals("CHANGE_NOT_ACTIVE", errorCode(again));

        final Response missing = invoke(() -> resource.turnOffChange(admin(), response(), "no-such-change"));
        assertEquals(404, missing.getStatus());
        assertEquals("CHANGE_NOT_FOUND", errorCode(missing));

        assertEquals("TURNED_OFF", ((LoggingChangeView) entity(invoke(() -> resource.getChange(admin(), response(),
                change.changeId())))).state());
    }

    /**
     * Given: a change turned on, extended and turned off.
     * When:  the record of changes is read, one entry per page, and with bad paging or range.
     * Then:  entries come newest first with paging; 400 INVALID_PAGING and INVALID_RANGE for the bad requests.
     */
    @Test
    public void history_newestFirst_withPaging() throws Exception {
        final LoggingChangeView change = entity(create(level(PKG + ".history", "DEBUG", 10)));
        invoke(() -> resource.extendChange(admin(), response(), change.changeId(), new ExtendChangeForm(5)));
        invoke(() -> resource.turnOffChange(admin(), response(), change.changeId()));

        final Response page1 = invoke(() -> resource.getHistory(admin(), response(), null, null, 1, 100));
        final List<ChangeRecordEntryView> entries = entity(page1);
        final List<String> actions = entries.stream().filter(e -> e.changeId().equals(change.changeId()))
                .map(ChangeRecordEntryView::action).collect(java.util.stream.Collectors.toList());
        assertEquals(List.of("LEVEL_REVERTED", "EXTENDED", "LEVEL_SET"), actions);
        for (int i = 1; i < entries.size(); i++) {
            assertFalse(Instant.parse(entries.get(i).at()).isAfter(Instant.parse(entries.get(i - 1).at())));
        }

        final Response onePerPage = invoke(() -> resource.getHistory(admin(), response(), null, null, 2, 1));
        assertEquals(1, ((List<?>) entity(onePerPage)).size());
        assertEquals(2, ((ResponseEntityView<?>) onePerPage.getEntity()).getPagination().getCurrentPage());
        assertTrue(((ResponseEntityView<?>) onePerPage.getEntity()).getPagination().getTotalEntries() >= 3);

        for (final int[] paging : new int[][]{{0, 50}, {1, 0}, {1, 101}}) {
            assertEquals("INVALID_PAGING", errorCode(invoke(() -> resource.getHistory(admin(), response(), null, null,
                    paging[0], paging[1]))));
        }
        assertEquals("INVALID_RANGE", errorCode(invoke(() -> resource.getHistory(admin(), response(),
                "2026-12-09T15:00:00Z", "2026-12-09T14:00:00Z", 1, 50))));
    }

    /**
     * Given: a running server.
     * When:  the active changes are listed.
     * Then:  the answer carries {@code generatedAt}, a time within the call, for the portlet's clock offset.
     */
    @Test
    public void activeList_carriesTheTimeItWasBuilt() throws Exception {
        final Instant before = Instant.now();
        final Response answer = invoke(() -> resource.getActiveChanges(admin(), response()));
        final Instant after = Instant.now();

        assertEquals(200, answer.getStatus());
        final Instant generatedAt = ((ResponseEntityLoggingChangesView) answer.getEntity()).getGeneratedAt();
        assertNotNull(generatedAt);
        assertFalse(generatedAt.isBefore(before));
        assertFalse(generatedAt.isAfter(after));
    }

    /**
     * Given: a level set through the legacy {@code PUT /api/v1/logger}.
     * When:  the active changes are listed.
     * Then:  it is there, marked {@code origin: "API"}.
     */
    @Test
    public void activeList_includesLegacyApiChanges() throws Exception {
        final String name = PKG + ".legacy" + System.nanoTime();
        assertEquals(200, new LoggerResource().changeLoggerLevel(admin(), response(),
                new TimedChangeLoggerForm(name, "DEBUG", 5)).getStatus());

        final List<LoggingChangeView> active = entity(invoke(() -> resource.getActiveChanges(admin(), response())));
        final LoggingChangeView legacy = active.stream().filter(c -> c.names().equals(List.of(name))).findFirst()
                .orElseThrow();
        created(legacy.changeId());
        assertEquals("API", legacy.origin());
    }

    /**
     * Given: a package held by a change, never logged through.
     * When:  the loggers are searched for it with one result per page, and with bad paging.
     * Then:  it is found with paging, no Log4j logger was created for it, and bad paging answers INVALID_PAGING.
     */
    @Test
    public void loggerSearch_pagesAndCreatesNoLogger() throws Exception {
        final String name = PKG + ".search" + System.nanoTime();
        create(level(name, "DEBUG", 5));

        final Response response = invoke(() -> resource.getLoggers(admin(), response(), name, 1, 1));
        final List<LoggerStateView> found = entity(response);
        assertEquals(1, found.size());
        assertEquals(name, found.get(0).name());
        assertEquals("DEBUG", found.get(0).level());
        assertEquals(1, ((ResponseEntityView<?>) response.getEntity()).getPagination().getPerPage());
        assertFalse(Log4jUtil.getLoggerContext().hasLogger(name));

        assertEquals("INVALID_PAGING", errorCode(invoke(() -> resource.getLoggers(admin(), response(), name, 1, 0))));
    }

    /**
     * Given: a signed-in backend user who is not an administrator, and an anonymous caller.
     * When:  they read the profiles or try to turn one on.
     * Then:  401 and no data.
     */
    @Test
    public void nonAdministrators_get401() throws Exception {
        final User user = UserTestUtil.getUser("obs" + System.nanoTime(), false, true);
        APILocator.getRoleAPI().addRoleToUser(APILocator.getRoleAPI().loadBackEndUserRole(), user);

        for (final HttpServletRequest request : List.of(as(user), (HttpServletRequest) baseRequest())) {
            assertEquals(401, invoke(() -> resource.getProfiles(request, response())).getStatus());
            assertEquals(401, invoke(() -> resource.createChange(request, response(),
                    profile("indexing", 5))).getStatus());
            assertEquals(401, invoke(() -> resource.getHistory(request, response(), null, null, 1, 50)).getStatus());
        }
    }
}
