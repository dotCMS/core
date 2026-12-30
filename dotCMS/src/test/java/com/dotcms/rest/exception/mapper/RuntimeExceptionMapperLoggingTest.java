package com.dotcms.rest.exception.mapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mockStatic;

import com.dotmarketing.exception.DotRuntimeException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.util.ConfigUtils;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import javax.ws.rs.NotFoundException;
import javax.ws.rs.core.Response;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Property;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

/**
 * Covers what {@link RuntimeExceptionMapper} writes to the log: an expected client error (not found,
 * no permission) is logged at DEBUG only; any other 400 is logged at WARN through
 * {@code Logger.warnAndDebug} (the status, the exception's message, the top stack frame) with the full
 * stack trace at DEBUG, or as one WARN line with the stack trace when the cause is an unexpected
 * state; a server error (5xx) keeps its WARN line with the stack trace. The response the client gets
 * is unchanged.
 */
class RuntimeExceptionMapperLoggingTest {

    /**
     * Given a request for a path no resource matches,
     * When the mapper answers it,
     * Then it answers 404 and logs nothing at WARN or above, only a DEBUG line with the message.
     */
    @Test
    void toResponse_whenClientError_logsAtDebugOnly() {
        final NotFoundException exception = new NotFoundException("no resource for /api/v1/nothing");

        final Captured captured = capture(exception);

        assertEquals(Response.Status.NOT_FOUND.getStatusCode(), captured.response.getStatus());
        assertEquals(List.of(), captured.atLeast(Level.WARN), "nothing at WARN or above");
        final List<LogEvent> debug = captured.events;
        assertEquals(1, debug.size(), "one DEBUG line");
        assertTrue(debug.get(0).getMessage().getFormattedMessage()
                .contains("no resource for /api/v1/nothing"));
    }

    /**
     * Given an unexpected failure inside a resource,
     * When the mapper answers it,
     * Then it answers 500 and logs a WARN line that carries the stack trace.
     */
    @Test
    void toResponse_whenServerError_logsWarnWithStackTrace() {
        final RuntimeException exception = new UnsupportedOperationException("unexpected failure");

        final Captured captured = capture(exception);

        assertEquals(Response.Status.INTERNAL_SERVER_ERROR.getStatusCode(),
                captured.response.getStatus());
        final List<LogEvent> warnings = captured.atLeast(Level.WARN);
        assertEquals(1, warnings.size(), "one WARN line");
        assertEquals(Level.WARN, warnings.get(0).getLevel());
        assertNotNull(warnings.get(0).getThrown(), "the WARN line carries the stack trace");
    }

    /**
     * Given an {@link IllegalStateException}, which the mapper answers with 400 but which usually means
     * a bug,
     * When the mapper answers it,
     * Then it answers 400 and logs a WARN line that carries the stack trace.
     */
    @Test
    void toResponse_whenIllegalState_logsWarnWithStackTrace() {
        final Captured captured = capture(new IllegalStateException("unexpected state"));

        assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), captured.response.getStatus());
        assertWarnWithStackTrace(captured);
    }

    /**
     * Given an {@link IllegalStateException} wrapped in a {@link DotRuntimeException},
     * When the mapper answers it,
     * Then it answers 400 and logs a WARN line that carries the stack trace.
     */
    @Test
    void toResponse_whenWrappedIllegalState_logsWarnWithStackTrace() {
        final Captured captured = capture(new DotRuntimeException("save failed",
                new IllegalStateException("unexpected state")));

        assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), captured.response.getStatus());
        assertWarnWithStackTrace(captured);
    }

    /**
     * Given an {@link IllegalArgumentException}, which resources throw for input they refuse,
     * When the mapper answers it,
     * Then it answers 400 and logs three WARN lines through {@code Logger.warnAndDebug}: the status, the
     * exception's message, and the top frame of the stack, which is only at DEBUG in full. The message
     * is written once.
     */
    @Test
    void toResponse_whenIllegalArgument_logsWarnWithoutStackTrace() {
        final Captured captured = capture(new IllegalArgumentException("bad identifier"));

        assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), captured.response.getStatus());
        final List<LogEvent> warnings = captured.atLeast(Level.WARN);
        final List<String> lines = warnings.stream()
                .map(event -> event.getMessage().getFormattedMessage())
                .collect(Collectors.toList());
        assertEquals(3, lines.size(), () -> "WARN lines: " + lines);
        assertEquals("Answered 400", lines.get(0));
        assertEquals("bad identifier", lines.get(1));
        assertTrue(lines.get(2).contains(RuntimeExceptionMapperLoggingTest.class.getName()),
                () -> "the top frame: " + lines.get(2));
        assertTrue(warnings.stream().allMatch(event -> event.getThrown() == null),
                "no stack trace at WARN");
        assertTrue(captured.events.stream().anyMatch(event -> event.getLevel() == Level.DEBUG
                && event.getThrown() != null), "the stack trace at DEBUG");
    }

    /**
     * Given a permission failure wrapped in a {@link DotRuntimeException},
     * When the mapper answers it,
     * Then it answers with a 4xx status and logs nothing at WARN or above.
     */
    @Test
    void toResponse_whenPermissionDenied_logsAtDebugOnly() {
        final Captured captured = capture(new DotRuntimeException("load failed",
                new DotSecurityException("user may not read the content")));

        assertEquals(Response.Status.Family.CLIENT_ERROR,
                captured.response.getStatusInfo().getFamily());
        assertEquals(List.of(), captured.atLeast(Level.WARN), "nothing at WARN or above");
    }

    /**
     * Given an exception without a message, for which building the error response itself fails
     * (outside dev mode the response body is {@code Map.of("message", message)}, which refuses null),
     * When the mapper answers it outside dev mode (dev mode is pinned off: there the body is a
     * {@code HashMap} and the mapping does not fail),
     * Then the original exception is still logged at WARN with its stack trace, as it was before the
     * mapper built the response first, and the mapping failure propagates.
     */
    @Test
    void toResponse_whenMappingFails_stillLogsOriginalException() {
        final RuntimeException exception = new UnsupportedOperationException();

        final Captured captured;
        try (MockedStatic<ConfigUtils> configUtils = mockStatic(ConfigUtils.class, CALLS_REAL_METHODS)) {
            configUtils.when(ConfigUtils::isDevMode).thenReturn(false);
            captured = capture(exception);
        }

        assertNull(captured.response, "no response was built");
        assertNotNull(captured.failure, "the mapping failure propagates");
        final List<LogEvent> warnings = captured.atLeast(Level.WARN);
        assertEquals(1, warnings.size(), "one WARN line");
        assertSame(exception, warnings.get(0).getThrown(), "the WARN carries the original exception");
    }

    private static void assertWarnWithStackTrace(final Captured captured) {
        final List<LogEvent> warnings = captured.atLeast(Level.WARN);
        assertEquals(1, warnings.size(), "one WARN line");
        assertEquals(Level.WARN, warnings.get(0).getLevel());
        assertNotNull(warnings.get(0).getThrown(), "the WARN line carries the stack trace");
    }

    private static Captured capture(final RuntimeException exception) {
        final Logger logger = (Logger) LogManager.getLogger(RuntimeExceptionMapper.class);
        final Level previousLevel = logger.getLevel();
        final CapturingAppender appender = new CapturingAppender();
        appender.start();
        logger.addAppender(appender);
        logger.setLevel(Level.DEBUG);
        try {
            final Response response = new RuntimeExceptionMapper().toResponse(exception);
            return new Captured(response, appender.events(), null);
        } catch (final RuntimeException mappingFailure) {
            return new Captured(null, appender.events(), mappingFailure);
        } finally {
            logger.removeAppender(appender);
            logger.setLevel(previousLevel);
            appender.stop();
        }
    }

    private static final class Captured {

        private final Response response;
        private final List<LogEvent> events;
        /** What {@code toResponse} threw, or {@code null} when it returned a response. */
        private final RuntimeException failure;

        private Captured(final Response response, final List<LogEvent> events,
                final RuntimeException failure) {
            this.response = response;
            this.events = events;
            this.failure = failure;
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
            super("RuntimeExceptionMapperLoggingTest-appender", null, null, true,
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
