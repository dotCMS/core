package com.dotcms.rest.api.v1.observability;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import com.dotcms.datagen.SiteDataGen;
import com.dotcms.mock.request.MockAttributeRequest;
import com.dotcms.mock.request.MockHeaderRequest;
import com.dotcms.mock.request.MockHttpRequestIntegrationTest;
import com.dotcms.mock.request.MockSessionRequest;
import com.dotcms.mock.response.MockHttpResponse;
import com.dotcms.observability.ObservabilityFeature;
import com.dotcms.observability.logviewer.LogCapture;
import com.dotcms.observability.logviewer.LogCaptureAppender;
import com.dotcms.rest.ResponseEntityView;
import com.dotcms.test.util.ApiTokenTestUtils;
import com.dotcms.util.IntegrationTestInitService;
import com.dotmarketing.beans.Host;
import com.dotmarketing.business.APILocator;
import com.liferay.portal.ejb.UserTestUtil;
import com.liferay.portal.model.User;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.ws.rs.WebApplicationException;
import javax.ws.rs.core.Response;
import javax.ws.rs.core.StreamingOutput;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.config.Configuration;
import org.apache.logging.log4j.core.config.Configurator;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

/**
 * Integration tests for {@link ObservabilityLogResource} ({@code /api/v1/observability/logs}) on the running
 * server's own logging: entries come back with their stack trace; the level, part-of-name, scoped-name, text and
 * time filters; the cursor; the buffer's state in every answer; level notes; the download with every match and the
 * time offset; refusals; and administrator-only access (FR-046 to FR-049, FR-051, FR-052, SC-008). Capture itself is
 * proven by {@code LogCaptureIntegrationTest}.
 *
 * <p>Each test writes through its own logger names below {@link #PKG}, made unique per run, so entries written by
 * the rest of the server never affect the expected results.</p>
 */
public class ObservabilityLogResourceIntegrationTest {

    private static final ApiTokenTestUtils TOKENS = new ApiTokenTestUtils();
    private static final String PKG = "com.dotcms.observability.logresourcetest" + System.nanoTime();
    private static final Pattern DOWNLOAD_NAME =
            Pattern.compile("attachment; filename=\"?dotcms-log-[A-Za-z0-9._-]+-\\d{8}-\\d{6}\\.txt\"?");

    private static ObservabilityLogResource resource;
    private static Host site;
    private static User nonAdmin;
    private static LoggerContext context;
    private static boolean attachedHere;

    @BeforeClass
    public static void prepare() throws Exception {
        IntegrationTestInitService.getInstance().init();
        ObservabilityFeature.setEnabledForTesting(true);
        context = (LoggerContext) LogManager.getContext(false);
        attachedHere = !context.getConfiguration().getRootLogger().getAppenders().containsKey(LogCaptureAppender.NAME);
        LogCapture.get().attach();
        Configurator.setLevel(PKG, Level.DEBUG);
        resource = new ObservabilityLogResource();
        site = new SiteDataGen().nextPersisted();
        nonAdmin = UserTestUtil.getUser("obslogs" + System.nanoTime(), false, true);
        APILocator.getRoleAPI().addRoleToUser(APILocator.getRoleAPI().loadBackEndUserRole(), nonAdmin);
    }

    @AfterClass
    public static void cleanUp() throws Exception {
        ObservabilityFeature.setEnabledForTesting(null);
        final Configuration configuration = context.getConfiguration();
        configuration.removeLogger(PKG);
        context.updateLoggers();
        if (attachedHere) {
            LogCapture.get().detach();
        }
        if (nonAdmin != null) {
            APILocator.getUserAPI().delete(nonAdmin, APILocator.systemUser(), false);
        }
        TOKENS.close();
        if (attachedHere) {
            assertFalse("capture must be detached again",
                    context.getConfiguration().getRootLogger().getAppenders().containsKey(LogCaptureAppender.NAME));
        }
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

    private static Response invoke(final Callable<Response> call) throws Exception {
        try {
            return call.call();
        } catch (final WebApplicationException refusal) {
            return refusal.getResponse();
        }
    }

    private static String errorCode(final Response response) {
        return ((ResponseEntityView<?>) response.getEntity()).getErrors().get(0).getErrorCode();
    }

    /** Reads the entries with only a scoped name, as a link from the Logging section would. */
    private static LogEntriesView logs(final String level, final String logger, final String names,
            final String text, final String from, final String to, final String after) throws Exception {
        final Response response = invoke(() -> resource.getLogs(admin(), response(), level, logger, names, text,
                from, to, after, null, null));
        assertEquals(200, response.getStatus());
        return (LogEntriesView) ((ResponseEntityView<?>) response.getEntity()).getEntity();
    }

    private static List<String> messages(final LogEntriesView view) {
        return view.entries().stream().map(LogEntryView::message).collect(Collectors.toList());
    }

    private static String download(final String names, final String tz) throws Exception {
        final Response response = invoke(() -> resource.downloadLogs(admin(), response(), null, null, names, null,
                null, null, "this", tz));
        assertEquals(200, response.getStatus());
        assertEquals("text/plain", response.getMediaType().getType() + "/" + response.getMediaType().getSubtype());
        assertEquals("utf-8", response.getMediaType().getParameters().get("charset").toLowerCase());
        final String disposition = response.getHeaderString("Content-Disposition");
        assertTrue(disposition, DOWNLOAD_NAME.matcher(disposition).matches());
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        ((StreamingOutput) response.getEntity()).write(out);
        return out.toString(StandardCharsets.UTF_8);
    }

    /**
     * Given an ERROR entry with an exception, written through a logger below a scoped name,
     * When the entries are read with that scoped name,
     * Then the entry comes back with its level, logger, thread and stack trace, and the answer carries the node,
     *      the time it was built and the buffer's state.
     */
    @Test
    public void entries_comeBackWithStackTrace_andBufferState() throws Exception {
        final String names = PKG + ".trace";
        context.getLogger(names + ".Worker").error("failed-" + names, new IllegalStateException("boom-" + names));

        final LogEntriesView view = logs(null, null, names, null, null, null, null);

        assertEquals(1, view.entries().size());
        final LogEntryView entry = view.entries().get(0);
        assertEquals("ERROR", entry.level());
        assertEquals(names + ".Worker", entry.logger());
        assertEquals(Thread.currentThread().getName(), entry.thread());
        assertEquals("failed-" + names, entry.message());
        assertTrue(entry.thrown(), entry.thrown().startsWith("java.lang.IllegalStateException: boom-" + names));
        assertTrue(entry.thrown().contains("\tat "));
        assertFalse(entry.messageTruncated());
        assertEquals(1, view.matched());

        assertNotNull(view.node().serverId());
        assertNotNull(Instant.parse(view.generatedAt()));
        assertNotNull(view.earliestTimestamp());
        assertTrue(view.heldEntries() >= 1);
        assertNotNull(view.capturingSince());
        assertTrue(view.maxEntries() >= 20_000);
        assertEquals(48L * 1024 * 1024, view.maxBytes());
        assertNotNull(view.notHeld());
        assertTrue(view.cursor() >= entry.seq());
    }

    /**
     * Given entries at DEBUG, INFO, WARN and ERROR through two loggers below one package,
     * When they are read with a minimum level, a part of a name, a scoped name and a text,
     * Then each answer holds exactly the matching entries and states how many matched.
     */
    @Test
    public void filters_levelLoggerNamesText() throws Exception {
        final String base = PKG + ".filters";
        context.getLogger(base + ".alpha.One").debug("debug-one");
        context.getLogger(base + ".alpha.One").info("info-one");
        context.getLogger(base + ".alpha.One").warn("warn-one MixedCase");
        context.getLogger(base + ".alpha2.Two").error("error-two");

        assertEquals(List.of("warn-one MixedCase", "error-two"), messages(logs("WARN", null, base, null, null, null,
                null)));
        assertEquals(2, logs("WARN", null, base, null, null, null, null).matched());
        assertEquals(List.of("error-two"), messages(logs(null, base + ".alpha2", null, null, null, null, null)));
        assertEquals(List.of("debug-one", "info-one", "warn-one MixedCase"),
                messages(logs(null, null, base + ".alpha", null, null, null, null)));
        assertEquals(List.of("warn-one MixedCase"), messages(logs(null, null, base, "mixedcase", null, null, null)));
    }

    /**
     * Given an entry written before an instant and one written after it,
     * When they are read from that instant and up to it,
     * Then each range holds only its entry.
     */
    @Test
    public void filters_timeRange() throws Exception {
        final String names = PKG + ".range";
        context.getLogger(names).info("before");
        Thread.sleep(20);
        final String middle = Instant.now().toString();
        Thread.sleep(20);
        context.getLogger(names).info("after");

        assertEquals(List.of("after"), messages(logs(null, null, names, null, middle, null, null)));
        assertEquals(List.of("before"), messages(logs(null, null, names, null, null, middle, null)));
    }

    /**
     * Given a cursor from a first read and a new entry written after it,
     * When the entries are read again from that cursor,
     * Then only the new entry comes back.
     */
    @Test
    public void cursor_returnsOnlyNewEntries() throws Exception {
        final String names = PKG + ".cursor";
        context.getLogger(names).info("first");
        final long cursor = logs(null, null, names, null, null, null, null).cursor();
        context.getLogger(names).info("second");

        final LogEntriesView next = logs(null, null, names, null, null, null, String.valueOf(cursor));
        assertEquals(List.of("second"), messages(next));
        assertFalse(next.reset());
    }

    /**
     * Given a cursor above the newest entry held, as a viewer has after the node restarted,
     * When the entries are read from it,
     * Then the answer says the buffer started over and holds the newest entries.
     */
    @Test
    public void cursor_beyondTheNewestEntry_isAReset() throws Exception {
        final String names = PKG + ".reset";
        context.getLogger(names).info("after restart");

        final LogEntriesView view = logs(null, null, names, null, null, null, String.valueOf(Long.MAX_VALUE / 2));

        assertTrue(view.reset());
        assertEquals(List.of("after restart"), messages(view));
    }

    /**
     * Given a package whose loggers write DEBUG,
     * When TRACE is asked for with that package as the scoped name,
     * Then a level note names the package and its effective level, DEBUG.
     */
    @Test
    public void levelNotes_whenTheLevelAskedForIsNotWritten() throws Exception {
        final LogEntriesView view = logs("TRACE", null, PKG, null, null, null, null);

        assertEquals(1, view.levelNotes().size());
        assertEquals(PKG, view.levelNotes().get(0).name());
        assertEquals("DEBUG", view.levelNotes().get(0).effectiveLevel());
    }

    /**
     * Given 2,500 matching entries, more than the 2,000 the section loads at first,
     * When they are downloaded in Europe/Paris,
     * Then the text file holds every one of them, each line with its time and offset from UTC, and the file name
     *      and type are those of the contract.
     */
    @Test
    public void download_everyMatch_withOffset() throws Exception {
        final String names = PKG + ".download";
        for (int i = 0; i < 2_500; i++) {
            context.getLogger(names).info("line-" + i);
        }
        assertEquals(2_000, logs(null, null, names, null, null, null, null).entries().size());

        final String file = download(names, "Europe/Paris");

        final List<String> lines = file.lines().collect(Collectors.toList());
        assertEquals(2_500, lines.size());
        for (int i = 0; i < 2_500; i++) {
            assertTrue(lines.get(i), lines.get(i).endsWith(" - line-" + i));
            assertTrue(lines.get(i), lines.get(i).matches("\\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d:\\d\\d\\.\\d{3}"
                    + "\\+0[12]:00 INFO \\[.*] .+ " + Pattern.quote(names) + " - line-\\d+"));
        }
    }

    /**
     * Given invalid parameters,
     * When the entries are read or downloaded,
     * Then each answers 400 with its error code.
     */
    @Test
    public void invalidInput_answers400() throws Exception {
        assertRefused("INVALID_LOG_LEVEL", () -> resource.getLogs(admin(), response(), "VERBOSE", null, null, null,
                null, null, null, null, null));
        assertRefused("INVALID_NAMES_FILTER", () -> resource.getLogs(admin(), response(), null, null, "a b", null,
                null, null, null, null, null));
        assertRefused("INVALID_TEXT_FILTER", () -> resource.getLogs(admin(), response(), null, null, null,
                "x".repeat(501), null, null, null, null, null));
        assertRefused("INVALID_RANGE", () -> resource.getLogs(admin(), response(), null, null, null, null,
                "2026-12-09T14:00:01Z", "2026-12-09T14:00:00Z", null, null, null));
        assertRefused("INVALID_RANGE", () -> resource.getLogs(admin(), response(), null, null, null, null,
                null, "+999999999-12-31T23:59:59Z", null, null, null));
        assertRefused("INVALID_LOG_PAGING", () -> resource.getLogs(admin(), response(), null, null, null, null,
                null, null, "abc", null, null));
        assertRefused("INVALID_LOG_PAGING", () -> resource.getLogs(admin(), response(), null, null, null, null,
                null, null, null, null, "0"));
        assertRefused("INVALID_LOG_PAGING", () -> resource.getLogs(admin(), response(), null, null, null, null,
                null, null, null, null, String.valueOf(LogCapture.get().buffer().maxEntries() + 1)));
        assertRefused("INVALID_TIME_ZONE", () -> resource.downloadLogs(admin(), response(), null, null, null, null,
                null, null, "this", "Mars/Olympus"));
        assertRefused("INVALID_NODES", () -> resource.downloadLogs(admin(), response(), null, null, null, null,
                null, null, "some", "UTC"));
    }

    private static void assertRefused(final String code, final Callable<Response> call) throws Exception {
        final Response response = invoke(call);
        assertEquals(code, 400, response.getStatus());
        assertEquals(code, errorCode(response));
    }

    /**
     * Given a signed-in backend user who is not an administrator, and an anonymous caller,
     * When they read or download the entries,
     * Then 401 and no data.
     */
    @Test
    public void nonAdministrators_get401() throws Exception {
        for (final HttpServletRequest request : List.of(as(nonAdmin), (HttpServletRequest) baseRequest())) {
            assertEquals(401, invoke(() -> resource.getLogs(request, response(), null, null, null, null, null, null,
                    null, null, null)).getStatus());
            assertEquals(401, invoke(() -> resource.downloadLogs(request, response(), null, null, null, null, null,
                    null, "this", "UTC")).getStatus());
        }
    }

    /**
     * Given the feature flag is off,
     * When an administrator, a non-administrator and an anonymous caller read or download the entries,
     * Then every one of them gets 404, the same as for a path that does not exist.
     */
    @Test
    public void whenFeatureIsOff_everyCallerGets404() throws Exception {
        ObservabilityFeature.setEnabledForTesting(false);
        try {
            for (final HttpServletRequest request : List.of(admin(), as(nonAdmin), (HttpServletRequest) baseRequest())) {
                assertEquals(404, invoke(() -> resource.getLogs(request, response(), null, null, null, null, null,
                        null, null, null, null)).getStatus());
                assertEquals(404, invoke(() -> resource.downloadLogs(request, response(), null, null, null, null,
                        null, null, "this", "UTC")).getStatus());
            }
        } finally {
            ObservabilityFeature.setEnabledForTesting(true);
        }
    }
}
