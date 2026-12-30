package com.dotcms.rest.api.v1.menu;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.dotcms.rest.WebResource;
import com.dotcms.rest.exception.InternalServerException;
import com.dotcms.rest.exception.SecurityException;
import com.dotmarketing.business.LayoutAPI;
import com.dotmarketing.business.UserAPI;
import com.dotmarketing.exception.DotRuntimeException;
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

/**
 * Covers what {@link MenuResource#getMenus} writes to the log when it cannot build the menu: an
 * expected outcome, such as a session that has expired, is logged at DEBUG only; any other failure
 * keeps one WARN line with the stack trace. The response is unchanged: 403, the status of the
 * {@link com.dotcms.rest.exception.ForbiddenException} the resource builds it from.
 */
class MenuResourceLoggingTest {

    /**
     * Given a request whose session has expired, so {@link WebResource} refuses it with a
     * {@link SecurityException},
     * When the menu is requested,
     * Then the response is 403 as before, and the log has nothing at WARN or above.
     */
    @Test
    void getMenus_whenNotAuthenticated_logsAtDebugOnly() {
        final RuntimeException exception = new SecurityException("Invalid User",
                Response.Status.UNAUTHORIZED);

        final Captured captured = capture(exception);

        assertEquals(Response.Status.FORBIDDEN.getStatusCode(),
                captured.response.getStatus());
        assertEquals(List.of(), captured.atLeast(Level.WARN), "nothing at WARN or above");
        assertEquals(1, captured.events.size(), "one DEBUG line");
        assertSame(exception, captured.events.get(0).getThrown(), "the exception is attached");
    }

    /**
     * Given a failure that is not an expected outcome,
     * When the menu is requested,
     * Then the response is 403 and the log has one WARN line with the stack trace.
     */
    @Test
    void getMenus_whenBuildingTheMenuFails_logsWarnWithStackTrace() {
        assertWarnWithStackTrace(new DotRuntimeException("layouts could not be loaded"));
    }

    /**
     * Given a server failure carried by a JAX-RS exception, which is not an expected outcome
     * although it is a {@link javax.ws.rs.WebApplicationException},
     * When the menu is requested,
     * Then the response is 403 and the log has one WARN line with the stack trace.
     */
    @Test
    void getMenus_whenInternalServerException_logsWarnWithStackTrace() {
        assertWarnWithStackTrace(new InternalServerException(
                new java.io.IOException("layout data unreadable"), "Could not load the layouts"));
    }

    private static void assertWarnWithStackTrace(final RuntimeException exception) {
        final Captured captured = capture(exception);

        assertEquals(Response.Status.FORBIDDEN.getStatusCode(),
                captured.response.getStatus());
        final List<LogEvent> warnings = captured.atLeast(Level.WARN);
        assertEquals(1, warnings.size(), "one WARN line");
        assertEquals(Level.WARN, warnings.get(0).getLevel());
        assertNotNull(warnings.get(0).getThrown(), "the stack trace");
        assertSame(exception, warnings.get(0).getThrown());
    }

    private static Captured capture(final RuntimeException initFailure) {
        final WebResource webResource = mock(WebResource.class);
        when(webResource.init(any(WebResource.InitBuilder.class))).thenThrow(initFailure);
        final MenuResource resource = new MenuResource(mock(LayoutAPI.class), mock(UserAPI.class),
                MenuHelper.INSTANCE, webResource);

        final Logger logger = (Logger) LogManager.getLogger(MenuResource.class);
        final Level previousLevel = logger.getLevel();
        final CapturingAppender appender = new CapturingAppender();
        appender.start();
        logger.addAppender(appender);
        logger.setLevel(Level.DEBUG);
        try {
            final Response response = resource.getMenus(mock(HttpServletRequest.class),
                    mock(HttpServletResponse.class));
            return new Captured(response, appender.events());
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
            super("MenuResourceLoggingTest-appender", null, null, true, Property.EMPTY_ARRAY);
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
