package com.dotcms.rest.api.v1.authentication;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.dotcms.browser.ESQueryTooComplexException;
import com.dotcms.rest.exception.BadRequestException;
import com.dotcms.rest.exception.ForbiddenException;
import com.dotcms.rest.exception.InternalServerException;
import com.dotcms.rest.exception.NotFoundException;
import com.dotcms.rest.exception.ServiceUnavailableException;
import com.dotmarketing.business.DotStateException;
import com.dotmarketing.exception.DoesNotExistException;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotDataValidationException;
import com.dotmarketing.exception.DotHibernateException;
import com.dotmarketing.exception.DotRuntimeException;
import com.dotmarketing.exception.DotSecurityException;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import javax.ws.rs.WebApplicationException;
import javax.ws.rs.core.Response;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Property;
import org.junit.jupiter.api.Test;

/**
 * Covers what {@link ResponseUtil#mapExceptionResponse(Class, String, Throwable)} writes to the log
 * for a resource that used to log every exception at ERROR with its stack trace: an expected client
 * error (no permission, not found) is logged at DEBUG only; any other 400 keeps one WARN line with
 * the stack trace at DEBUG; an unexpected state or a server error keeps the ERROR line with the stack
 * trace. The response is the one {@link ResponseUtil#mapExceptionResponse(Throwable)} gives.
 */
class ResponseUtilLoggingTest {

    private static final String MESSAGE = "Error loading the thing 'abc'";

    /**
     * Given a permission failure wrapped in a {@link DotRuntimeException},
     * When a resource maps it,
     * Then the caller gets 403 and the log has one DEBUG line with the caller's message and the
     * exception, and nothing at WARN or above.
     */
    @Test
    void mapExceptionResponse_whenPermissionDenied_logsAtDebugOnly() {
        final Throwable exception = new DotRuntimeException("load failed",
                new DotSecurityException("user may not read the content"));

        final Captured captured = capture(exception);

        assertEquals(Response.Status.FORBIDDEN.getStatusCode(), captured.response.getStatus());
        assertDebugOnly(captured, exception);
    }

    /**
     * Given an id that does not exist,
     * When a resource maps the {@link DoesNotExistException},
     * Then the caller gets 404 and the log has one DEBUG line and nothing at WARN or above.
     */
    @Test
    void mapExceptionResponse_whenNotFound_logsAtDebugOnly() {
        final Throwable exception = new DoesNotExistException("no thing with id abc");

        final Captured captured = capture(exception);

        assertEquals(Response.Status.NOT_FOUND.getStatusCode(), captured.response.getStatus());
        assertDebugOnly(captured, exception);
    }

    /**
     * Given an {@link IllegalArgumentException}, which resources throw for input they refuse,
     * When a resource maps it,
     * Then the caller gets 400 and the log has the caller's message at WARN without a stack trace,
     * and the stack trace at DEBUG.
     */
    @Test
    void mapExceptionResponse_whenIllegalArgument_logsWarnWithoutStackTrace() {
        final Throwable exception = new IllegalArgumentException("bad identifier");

        final Captured captured = capture(exception);

        assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), captured.response.getStatus());
        final List<LogEvent> warnings = captured.atLeast(Level.WARN);
        assertTrue(warnings.stream().allMatch(event -> event.getLevel() == Level.WARN),
                "nothing above WARN");
        assertEquals(MESSAGE, warnings.get(0).getMessage().getFormattedMessage(),
                "the WARN line is the caller's message");
        assertTrue(warnings.stream().anyMatch(event -> event.getMessage().getFormattedMessage()
                .contains("bad identifier")), "the WARN names the failure");
        assertTrue(warnings.stream().allMatch(event -> event.getThrown() == null),
                "no stack trace at WARN");
        assertTrue(captured.events.stream().anyMatch(event -> event.getLevel() == Level.DEBUG
                && event.getThrown() == exception), "the stack trace at DEBUG");
    }

    /**
     * Given a caller whose message is null, and an {@link IllegalArgumentException},
     * When a resource maps it,
     * Then the caller still gets 400 and the WARN line reads "null", as the ERROR line did before.
     */
    @Test
    void mapExceptionResponse_whenMessageIsNull_stillAnswersAndWarns() {
        final Throwable exception = new IllegalArgumentException("bad identifier");

        final Captured captured = capture(exception, null);

        assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), captured.response.getStatus());
        final List<LogEvent> warnings = captured.atLeast(Level.WARN);
        assertEquals("null", warnings.get(0).getMessage().getFormattedMessage());
        assertTrue(warnings.stream().allMatch(event -> event.getLevel() == Level.WARN
                && event.getThrown() == null), "one WARN without the stack trace");
    }

    /**
     * Given an exception without a message, for which building the response itself fails,
     * When a resource maps it,
     * Then the original exception is still logged at ERROR with its stack trace, as before, and
     * the failure to build the response reaches the caller.
     */
    @Test
    void mapExceptionResponse_whenMappingFails_logsTheOriginalAtError() {
        // relies on dev mode being off: in dev mode the entity is a HashMap and a null message does not throw
        final Throwable exception = new IllegalStateException();
        final Logger logger = (Logger) LogManager.getLogger(ResponseUtilLoggingTest.class);
        final Level previousLevel = logger.getLevel();
        final CapturingAppender appender = new CapturingAppender();
        appender.start();
        logger.addAppender(appender);
        logger.setLevel(Level.DEBUG);
        try {
            assertThrows(RuntimeException.class, () -> ResponseUtil.mapExceptionResponse(
                    ResponseUtilLoggingTest.class, MESSAGE, exception));
        } finally {
            logger.removeAppender(appender);
            logger.setLevel(previousLevel);
            appender.stop();
        }
        final List<LogEvent> events = appender.events();
        assertEquals(1, events.size(), "one line");
        assertEquals(Level.ERROR, events.get(0).getLevel());
        assertSame(exception, events.get(0).getThrown());
    }

    /**
     * Given an {@link IllegalStateException}, which is answered with 400 but usually means a bug,
     * When a resource maps it,
     * Then the log keeps the ERROR line with the caller's message and the stack trace.
     */
    @Test
    void mapExceptionResponse_whenIllegalState_keepsErrorWithStackTrace() {
        final Throwable exception = new IllegalStateException("unexpected state");

        final Captured captured = capture(exception);

        assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), captured.response.getStatus());
        assertErrorWithStackTrace(captured, exception);
    }

    /**
     * Given a {@link DotStateException} wrapped in a {@link DotRuntimeException},
     * When a resource maps it,
     * Then the log keeps the ERROR line with the caller's message and the stack trace.
     */
    @Test
    void mapExceptionResponse_whenWrappedUnexpectedState_keepsErrorWithStackTrace() {
        final Throwable exception = new DotRuntimeException("save failed",
                new DotStateException("unexpected state"));

        final Captured captured = capture(exception);

        assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), captured.response.getStatus());
        assertErrorWithStackTrace(captured, exception);
    }

    /**
     * Given an {@link InternalServerException}, which means a server failure although it answers
     * 400,
     * When a resource maps it,
     * Then the log keeps the ERROR line with the caller's message and the stack trace.
     */
    @Test
    void mapExceptionResponse_whenInternalServerException_keepsErrorWithStackTrace() {
        final Throwable exception = new InternalServerException(
                new IllegalArgumentException("bad rule data"), "Could not create the rule");

        final Captured captured = capture(exception);

        assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), captured.response.getStatus());
        assertErrorWithStackTrace(captured, exception);
    }

    /**
     * Given a {@link ServiceUnavailableException} built with a cause, which answers 400,
     * When a resource maps it,
     * Then the log keeps the ERROR line with the caller's message and the stack trace.
     */
    @Test
    void mapExceptionResponse_whenServiceUnavailableWithCause_keepsErrorWithStackTrace() {
        final Throwable exception = new ServiceUnavailableException(
                new IllegalArgumentException("backend refused"), "Could not reach the service");

        final Captured captured = capture(exception);

        assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), captured.response.getStatus());
        assertErrorWithStackTrace(captured, exception);
    }

    /**
     * Given a database failure that a resource wrapped in a {@link BadRequestException}, which
     * answers 400,
     * When a resource maps it,
     * Then the log keeps the ERROR line with the caller's message and the stack trace: the database
     * failed, the input did not.
     */
    @Test
    void mapExceptionResponse_whenBadRequestWrapsDatabaseFailure_keepsErrorWithStackTrace() {
        final Throwable exception = new BadRequestException(
                new DotDataException("could not save the rule"), "could not save the rule");

        final Captured captured = capture(exception);

        assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), captured.response.getStatus());
        assertErrorWithStackTrace(captured, exception);
    }

    /**
     * Given a subclass of {@link DotDataException} that also means a database failure,
     * When a resource maps it wrapped in a {@link BadRequestException},
     * Then the log keeps the ERROR line with the stack trace.
     */
    @Test
    void mapExceptionResponse_whenBadRequestWrapsHibernateFailure_keepsErrorWithStackTrace() {
        final Throwable exception = new BadRequestException(
                new DotHibernateException("could not flush the session"), "could not save");

        final Captured captured = capture(exception);

        assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), captured.response.getStatus());
        assertErrorWithStackTrace(captured, exception);
    }

    /**
     * Given a subclass of {@link DotDataException} that means rejected input,
     * When a resource maps it wrapped in a {@link BadRequestException},
     * Then it is logged as a bad request: one WARN line without the stack trace.
     */
    @Test
    void mapExceptionResponse_whenBadRequestWrapsDataValidation_logsWarnWithoutStackTrace() {
        final Throwable exception = new BadRequestException(
                new DotDataValidationException("the role name is not valid"), "bad role");

        final Captured captured = capture(exception);

        assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), captured.response.getStatus());
        assertEquals(List.of(), captured.events.stream()
                .filter(event -> event.getLevel().isMoreSpecificThan(Level.WARN)
                        && event.getThrown() != null)
                .collect(Collectors.toList()), "no stack trace at WARN or above");
        assertTrue(captured.events.stream().anyMatch(event -> event.getLevel() == Level.WARN
                && MESSAGE.equals(event.getMessage().getFormattedMessage())), "a WARN line");
    }

    /**
     * Given a filter query the search index cannot build, which the search layer raises as an
     * {@link ESQueryTooComplexException} around the {@link DotDataException} the search API wraps
     * every index error in, and a resource answers with a {@link BadRequestException},
     * When the resource logs it as a client error,
     * Then it is logged as rejected input: a WARN line without the stack trace, and the caller is
     * told it was logged. The data exception beneath the input exception is its detail, not a
     * database failure.
     */
    @Test
    void logClientError_whenBadRequestWrapsQueryTooComplex_logsWarnWithoutStackTrace() {
        final BadRequestException exception = new BadRequestException(
                new ESQueryTooComplexException("too many clauses",
                        new DotDataException("index rejected the query")),
                "The query is too complex");
        final boolean[] logged = new boolean[1];

        final List<LogEvent> events = record(() -> logged[0] = ResponseUtil.logClientError(
                ResponseUtilLoggingTest.class, MESSAGE, exception, exception.getResponse()));

        assertTrue(logged[0], "logClientError logged it");
        assertEquals(List.of(), events.stream()
                .filter(event -> event.getLevel().isMoreSpecificThan(Level.WARN)
                        && event.getThrown() != null)
                .collect(Collectors.toList()), "no stack trace at WARN or above");
        assertTrue(events.stream().anyMatch(event -> event.getLevel() == Level.WARN
                && MESSAGE.equals(event.getMessage().getFormattedMessage())), "a WARN line");
    }

    /**
     * Given a plain {@link DotDataException} wrapped in a {@link BadRequestException}, with an input
     * exception further down its chain but not above it,
     * When the resource logs it as a client error,
     * Then it is not logged here, so the caller logs it as a database failure with the stack trace.
     */
    @Test
    void logClientError_whenDatabaseFailureWrapsInputException_returnsFalse() {
        final BadRequestException exception = new BadRequestException(
                new DotDataException("could not save the rule",
                        new DotDataValidationException("the rule name is not valid")),
                "could not save the rule");
        final boolean[] logged = new boolean[1];

        final List<LogEvent> events = record(() -> logged[0] = ResponseUtil.logClientError(
                ResponseUtilLoggingTest.class, MESSAGE, exception, exception.getResponse()));

        assertFalse(logged[0], "left to the caller");
        assertEquals(List.of(), events, "nothing logged here");
    }

    /**
     * Given a database exception whose cause is a permission denial, wrapped in a
     * {@link BadRequestException},
     * When a resource maps it,
     * Then the permission denial decides: one DEBUG line and nothing at WARN or above.
     */
    @Test
    void mapExceptionResponse_whenDatabaseExceptionWrapsPermissionDenied_logsAtDebugOnly() {
        final Throwable exception = new BadRequestException(
                new DotDataException("load failed",
                        new DotSecurityException("user may not read the rule")), "load failed");

        final Captured captured = capture(exception);

        assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), captured.response.getStatus());
        assertDebugOnly(captured, exception);
    }

    /**
     * Given a database failure,
     * When a resource maps it,
     * Then the caller gets 500 and the log keeps the ERROR line with the caller's message and the
     * stack trace.
     */
    @Test
    void mapExceptionResponse_whenServerError_keepsErrorWithStackTrace() {
        final Throwable exception = new DotDataException("database unavailable");

        final Captured captured = capture(exception);

        assertEquals(Response.Status.INTERNAL_SERVER_ERROR.getStatusCode(),
                captured.response.getStatus());
        assertErrorWithStackTrace(captured, exception);
    }

    /**
     * Given any exception,
     * When a resource maps it with the logging overload,
     * Then the response has the same status, entity and headers as the plain mapping.
     */
    @Test
    void mapExceptionResponse_returnsTheSameResponseAsThePlainMapping() {
        for (final Throwable exception : List.of(
                new DotSecurityException("no permission"),
                new DoesNotExistException("missing"),
                new IllegalArgumentException("bad input"),
                new IllegalStateException("bad state"),
                new DotDataException("database unavailable"))) {
            final Response expected = ResponseUtil.mapExceptionResponse(exception);
            final Response actual = capture(exception).response;
            assertEquals(expected.getStatus(), actual.getStatus());
            assertEquals(expected.getEntity(), actual.getEntity());
            assertEquals(expected.getStringHeaders(), actual.getStringHeaders());
        }
    }

    /**
     * Given a JAX-RS exception that means a server failure, whatever status it answers,
     * When a caller asks whether it is an expected outcome,
     * Then the answer is no, so the caller logs it with the stack trace.
     */
    @Test
    void isExpectedOutcome_whenServerFailure_isFalse() {
        assertFalse(ResponseUtil.isExpectedOutcome(new InternalServerException(
                new java.io.IOException("rule data unreadable"), "Could not create the rule")),
                "InternalServerException");
        assertFalse(ResponseUtil.isExpectedOutcome(new ServiceUnavailableException(
                new java.io.IOException("backend refused"), "Could not reach the service")),
                "ServiceUnavailableException with a cause");
        assertFalse(ResponseUtil.isExpectedOutcome(new WebApplicationException(
                "storage failed", Response.Status.INTERNAL_SERVER_ERROR)),
                "WebApplicationException with 500");
    }

    /**
     * Given a JAX-RS exception that answers a 4xx of its own,
     * When a caller asks whether it is an expected outcome,
     * Then the answer is yes.
     */
    @Test
    void isExpectedOutcome_whenJaxRsClientError_isTrue() {
        assertTrue(ResponseUtil.isExpectedOutcome(new NotFoundException("no rule with id abc")));
        assertTrue(ResponseUtil.isExpectedOutcome(
                new ForbiddenException("user may not run this action")));
    }

    private static void assertDebugOnly(final Captured captured, final Throwable exception) {
        assertEquals(List.of(), captured.atLeast(Level.INFO), "nothing at INFO or above");
        assertEquals(1, captured.events.size(), "one DEBUG line");
        final LogEvent debug = captured.events.get(0);
        assertEquals(Level.DEBUG, debug.getLevel());
        assertEquals(MESSAGE, debug.getMessage().getFormattedMessage());
        assertSame(exception, debug.getThrown(), "the exception is attached");
    }

    private static void assertErrorWithStackTrace(final Captured captured,
            final Throwable exception) {
        assertEquals(1, captured.events.size(), "one line");
        final LogEvent error = captured.events.get(0);
        assertEquals(Level.ERROR, error.getLevel());
        assertEquals(MESSAGE, error.getMessage().getFormattedMessage());
        assertNotNull(error.getThrown(), "the stack trace");
        assertSame(exception, error.getThrown());
    }

    private static Captured capture(final Throwable exception) {
        return capture(exception, MESSAGE);
    }

    private static Captured capture(final Throwable exception, final String message) {
        final Response[] response = new Response[1];
        final List<LogEvent> events = record(() -> response[0] = ResponseUtil.mapExceptionResponse(
                ResponseUtilLoggingTest.class, message, exception));
        return new Captured(response[0], events);
    }

    private static List<LogEvent> record(final Runnable action) {
        final Logger logger = (Logger) LogManager.getLogger(ResponseUtilLoggingTest.class);
        final Level previousLevel = logger.getLevel();
        final CapturingAppender appender = new CapturingAppender();
        appender.start();
        logger.addAppender(appender);
        logger.setLevel(Level.DEBUG);
        try {
            action.run();
            return appender.events();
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
            super("ResponseUtilLoggingTest-appender", null, null, true, Property.EMPTY_ARRAY);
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
