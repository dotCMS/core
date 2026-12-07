package com.dotcms.rest.api.v1.drive;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.dotcms.browser.ESQueryTooComplexException;
import com.dotcms.rest.InitDataObject;
import com.dotcms.rest.WebResource;
import com.dotcms.rest.api.v1.drive.export.ContentDriveExportHelper;
import com.dotcms.rest.api.v1.drive.export.DriveExportRequestForm;
import com.dotcms.rest.exception.BadRequestException;
import com.dotcms.rest.exception.HttpStatusCodeException;
import com.dotcms.rest.exception.NotFoundException;
import com.liferay.portal.model.User;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.ws.rs.core.Response;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Property;
import org.junit.jupiter.api.Test;
import org.mockito.MockedConstruction;
import org.mockito.Mockito;

/**
 * Covers what the Content Drive export writes to the log when the export helper refuses or fails
 * with one of the REST status exceptions, which the resource answers itself without the exception
 * mapper: an expected outcome is logged at DEBUG only, bad input with one WARN line without the
 * stack trace, and a failure behind the status (here a query too complex for the search backend)
 * with the stack trace. The response keeps the exception's status.
 */
class ContentDriveResourceLoggingTest {

    /**
     * Given an export of a folder that does not exist,
     * When the export helper throws a {@link NotFoundException},
     * Then the response is 404 and the log has one DEBUG line and nothing at WARN or above.
     */
    @Test
    void export_whenNotFound_logsAtDebugOnly() {
        final NotFoundException exception = new NotFoundException("folder not found");

        final Captured captured = capture(exception);

        assertEquals(Response.Status.NOT_FOUND.getStatusCode(), captured.response.getStatus());
        assertEquals(List.of(), captured.atLeast(Level.WARN), "nothing at WARN or above");
        assertEquals(1, captured.events.size(), "one DEBUG line");
        assertSame(exception, captured.events.get(0).getThrown(), "the exception is attached");
    }

    /**
     * Given an export request the helper rejects as bad input,
     * When the export helper throws a {@link BadRequestException},
     * Then the response is 400 and the log has a WARN line without the stack trace.
     */
    @Test
    void export_whenBadRequest_logsWarnWithoutStackTrace() {
        final Captured captured = capture(new BadRequestException("only one content type"));

        assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), captured.response.getStatus());
        assertTrue(captured.events.stream().anyMatch(event -> event.getLevel() == Level.WARN),
                "a WARN line");
        assertEquals(List.of(), captured.atLeast(Level.WARN).stream()
                .filter(event -> event.getThrown() != null)
                .collect(Collectors.toList()), "no stack trace at WARN or above");
    }

    /**
     * Given a filter query the search backend cannot run, which the helper wraps in a
     * {@link BadRequestException},
     * When the export runs,
     * Then the response is 400 and the log has one ERROR line with the stack trace.
     */
    @Test
    void export_whenQueryTooComplex_logsErrorWithStackTrace() {
        final BadRequestException exception = new BadRequestException(
                new ESQueryTooComplexException("too many clauses", new RuntimeException("search")),
                "The query is too complex");

        final Captured captured = capture(exception);

        assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), captured.response.getStatus());
        final List<LogEvent> logged = captured.atLeast(Level.WARN);
        assertEquals(1, logged.size(), "one line at WARN or above");
        assertEquals(Level.ERROR, logged.get(0).getLevel());
        assertNotNull(logged.get(0).getThrown(), "the stack trace");
        assertSame(exception, logged.get(0).getThrown());
    }

    private static Captured capture(final HttpStatusCodeException exportFailure) {
        final User user = mock(User.class);
        when(user.getUserId()).thenReturn("dotcms.org.1");
        final InitDataObject initData = mock(InitDataObject.class);
        when(initData.getUser()).thenReturn(user);
        final ContentDriveExportHelper exportHelper = mock(ContentDriveExportHelper.class);

        final Logger logger = (Logger) LogManager.getLogger(ContentDriveResource.class);
        final Level previousLevel = logger.getLevel();
        final CapturingAppender appender = new CapturingAppender();
        appender.start();
        try (MockedConstruction<WebResource> webResources = Mockito.mockConstruction(
                WebResource.class,
                (mock, context) -> when(mock.init(any(WebResource.InitBuilder.class)))
                        .thenReturn(initData));
             MockedConstruction<ContentDriveHelper> driveHelpers =
                     Mockito.mockConstruction(ContentDriveHelper.class)) {
            when(exportHelper.export(any(), any(), any())).thenThrow(exportFailure);
            final ContentDriveResource resource = new ContentDriveResource(exportHelper);

            logger.addAppender(appender);
            logger.setLevel(Level.DEBUG);
            final Response response = resource.export(mock(HttpServletRequest.class),
                    mock(HttpServletResponse.class), DriveExportRequestForm.builder().build());
            return new Captured(response, appender.events());
        } catch (final Exception e) {
            throw new AssertionError(e);
        } finally {
            logger.removeAppender(appender);
            logger.setLevel(previousLevel);
            appender.stop();
        }
    }

    private static final class Captured {

        private final Response response;
        private final List<LogEvent> events;

        private Captured(final Response response, final List<LogEvent> events) {
            this.response = response;
            this.events = events;
        }

        private List<LogEvent> atLeast(final Level level) {
            return events.stream()
                    .filter(event -> event.getLevel().isMoreSpecificThan(level))
                    .collect(Collectors.toList());
        }
    }

    private static final class CapturingAppender extends AbstractAppender {

        private final List<LogEvent> events = new ArrayList<>();

        private CapturingAppender() {
            super("ContentDriveResourceLoggingTest-appender", null, null, true,
                    Property.EMPTY_ARRAY);
        }

        @Override
        public synchronized void append(final LogEvent event) {
            events.add(event.toImmutable());
        }

        private synchronized List<LogEvent> events() {
            return new ArrayList<>(events);
        }
    }
}
