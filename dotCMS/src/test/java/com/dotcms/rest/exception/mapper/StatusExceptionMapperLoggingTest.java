package com.dotcms.rest.exception.mapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.dotcms.rest.exception.BadRequestException;
import com.dotcms.rest.exception.ForbiddenException;
import com.dotcms.rest.exception.HttpStatusCodeException;
import com.dotcms.rest.exception.InternalServerException;
import com.dotcms.rest.exception.NotFoundException;
import com.dotcms.rest.exception.ServiceUnavailableException;
import com.dotmarketing.exception.DotDataException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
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
import org.opensearch.client.opensearch._types.ErrorResponse;
import org.opensearch.client.opensearch._types.OpenSearchException;

/**
 * Covers what the exception mappers that answer with a status of their own write to the log: a
 * client error for an expected condition is logged at DEBUG only, any other client error as one
 * WARN line without the stack trace, and a server error keeps its WARN line with the stack trace.
 * The response the client gets is unchanged.
 */
class StatusExceptionMapperLoggingTest {

    /**
     * Given a resource that throws a 404 of its own,
     * When the mapper answers it,
     * Then it returns that response and logs only at DEBUG, with the exception, both when the
     * exception is created and when it is mapped.
     */
    @Test
    void httpStatusCodeMapper_whenNotFound_logsAtDebugOnly() {
        final Captured captured = captureHttpStatus(NotFoundException.class,
                () -> new NotFoundException("no rule with id abc"));

        captured.assertReturnsTheExceptionsResponse();
        captured.assertDebugOnly(captured.exception);
    }

    /**
     * Given a resource that refuses an action with a 403 of its own,
     * When the exception is created and the mapper answers it,
     * Then nothing is logged at WARN or above with a stack trace, by the exception's class or by
     * the mapper.
     */
    @Test
    void httpStatusCodeMapper_whenForbidden_logsNoStackTraceAtWarn() {
        final Captured captured = captureHttpStatus(ForbiddenException.class,
                () -> new ForbiddenException("user may not run this action"));

        captured.assertReturnsTheExceptionsResponse();
        captured.assertDebugOnly(captured.exception);
    }

    /**
     * Given a resource that refuses its input with a 400 of its own,
     * When the exception is created and the mapper answers it,
     * Then it returns that response and logs one WARN line without the stack trace.
     */
    @Test
    void httpStatusCodeMapper_whenBadRequest_logsWarnWithoutStackTrace() {
        final Captured captured = captureHttpStatus(BadRequestException.class,
                () -> new BadRequestException("bad rule parameter"));

        captured.assertReturnsTheExceptionsResponse();
        captured.assertWarnWithoutStackTrace();
    }

    /**
     * Given a resource that fails with a 503 of its own,
     * When the exception is created and the mapper answers it,
     * Then it returns that response and the mapper logs one WARN line with the stack trace.
     */
    @Test
    void httpStatusCodeMapper_whenServerError_logsWarnWithStackTrace() {
        final Captured captured = captureHttpStatus(ServiceUnavailableException.class,
                () -> new ServiceUnavailableException("rule engine unavailable"));

        captured.assertReturnsTheExceptionsResponse();
        captured.assertWarnWithStackTrace(captured.exception);
        captured.assertLoggedBy(HttpStatusCodeExceptionMapper.class);
    }

    /**
     * Given an {@link InternalServerException}, which means a server failure although it answers
     * 400,
     * When the exception is created and the mapper answers it,
     * Then the mapper logs exactly one WARN line with the stack trace, as for a server error.
     */
    @Test
    void httpStatusCodeMapper_whenInternalServerException_logsWarnWithStackTrace() {
        final Captured captured = captureHttpStatus(InternalServerException.class,
                () -> new InternalServerException(new java.io.IOException("rule data unreadable"),
                        "Could not create ReST Rule from Server, Rule id '%s'", "abc"));

        captured.assertReturnsTheExceptionsResponse();
        captured.assertWarnWithStackTrace(captured.exception);
        captured.assertLoggedBy(HttpStatusCodeExceptionMapper.class);
    }

    /**
     * Given a database failure that a resource wrapped in a {@link BadRequestException}, as the
     * rules resources do,
     * When the exception is created and the mapper answers it,
     * Then the mapper logs exactly one WARN line with the stack trace: the database failed, the
     * input did not.
     */
    @Test
    void httpStatusCodeMapper_whenBadRequestWrapsDatabaseFailure_logsWarnWithStackTrace() {
        final Captured captured = captureHttpStatus(BadRequestException.class,
                () -> {
                    final DotDataException failure = new DotDataException("could not save the rule");
                    return new BadRequestException(failure, failure.getMessage());
                });

        captured.assertReturnsTheExceptionsResponse();
        captured.assertWarnWithStackTrace(captured.exception);
        captured.assertLoggedBy(HttpStatusCodeExceptionMapper.class);
    }

    /**
     * Given a query the search backend refuses with 400,
     * When the mapper answers it,
     * Then it answers 400 and logs one WARN line without the stack trace.
     */
    @Test
    void openSearchMapper_whenClientError_logsWarnWithoutStackTrace() {
        final OpenSearchException exception = openSearchException(400);

        final Captured captured = capture(OpenSearchExceptionMapper.class,
                () -> new OpenSearchExceptionMapper().toResponse(exception));

        assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), captured.response.getStatus());
        captured.assertWarnWithoutStackTrace();
    }

    /**
     * Given a search backend that is unavailable,
     * When the mapper answers it,
     * Then it answers 503 and keeps its WARN line with the stack trace.
     */
    @Test
    void openSearchMapper_whenServerError_logsWarnWithStackTrace() {
        final OpenSearchException exception = openSearchException(503);

        final Captured captured = capture(OpenSearchExceptionMapper.class,
                () -> new OpenSearchExceptionMapper().toResponse(exception));

        assertEquals(Response.Status.SERVICE_UNAVAILABLE.getStatusCode(),
                captured.response.getStatus());
        captured.assertWarnWithStackTrace(exception);
    }

    /**
     * Given a search backend that rejects a request because it is overloaded,
     * When the mapper answers the 429 it reports,
     * Then it answers 429 and keeps its WARN line with the stack trace: this is backend state, not
     * bad input.
     */
    @Test
    void openSearchMapper_whenTooManyRequests_logsWarnWithStackTrace() {
        final OpenSearchException exception = openSearchException(429);

        final Captured captured = capture(OpenSearchExceptionMapper.class,
                () -> new OpenSearchExceptionMapper().toResponse(exception));

        assertEquals(Response.Status.TOO_MANY_REQUESTS.getStatusCode(),
                captured.response.getStatus());
        captured.assertWarnWithStackTrace(exception);
    }

    /**
     * Given a search on an index that does not exist,
     * When the mapper answers the 404 OpenSearch reports,
     * Then it answers 404 and keeps its WARN line with the stack trace: a missing index is backend
     * state, not bad input.
     */
    @Test
    void openSearchMapper_whenIndexNotFound_logsWarnWithStackTrace() {
        final OpenSearchException exception = openSearchException(404);

        final Captured captured = capture(OpenSearchExceptionMapper.class,
                () -> new OpenSearchExceptionMapper().toResponse(exception));

        assertEquals(Response.Status.NOT_FOUND.getStatusCode(), captured.response.getStatus());
        captured.assertWarnWithStackTrace(exception);
    }

    private static OpenSearchException openSearchException(final int status) {
        return new OpenSearchException(ErrorResponse.of(response -> response
                .status(status)
                .error(cause -> cause.type("search_failure").reason("search failed"))));
    }

    private static Captured capture(final Class<?> mapperClass, final Supplier<Response> call) {
        return capture(call, null, mapperClass);
    }

    /**
     * Creates the exception and maps it while capturing both the mapper's logger and the logger of
     * the exception's class, since an exception could log when it is created.
     */
    private static <E extends HttpStatusCodeException> Captured captureHttpStatus(
            final Class<E> exceptionClass, final Supplier<E> create) {
        final List<HttpStatusCodeException> created = new ArrayList<>();
        final Captured captured = capture(() -> {
            final E exception = create.get();
            created.add(exception);
            return new HttpStatusCodeExceptionMapper().toResponse(exception);
        }, created, HttpStatusCodeExceptionMapper.class, exceptionClass);
        return captured;
    }

    private static Captured capture(final Supplier<Response> call,
            final List<? extends Throwable> created, final Class<?>... loggerClasses) {
        final List<Logger> loggers = new ArrayList<>();
        final List<Level> previousLevels = new ArrayList<>();
        final CapturingAppender appender = new CapturingAppender();
        appender.start();
        for (final Class<?> loggerClass : loggerClasses) {
            final Logger logger = (Logger) LogManager.getLogger(loggerClass);
            loggers.add(logger);
            previousLevels.add(logger.getLevel());
            logger.addAppender(appender);
        }
        // only after every appender is added: adding one resets the levels set on the others
        loggers.forEach(logger -> logger.setLevel(Level.DEBUG));
        try {
            final Response response = call.get();
            return new Captured(response, appender.events(),
                    created == null || created.isEmpty() ? null : created.get(0));
        } finally {
            for (int i = 0; i < loggers.size(); i++) {
                loggers.get(i).removeAppender(appender);
                loggers.get(i).setLevel(previousLevels.get(i));
            }
            appender.stop();
        }
    }

    private static final class Captured {

        private final Response response;
        private final List<LogEvent> events;
        /** The exception created inside the capture, when the test created one there. */
        private final Throwable exception;

        private Captured(final Response response, final List<LogEvent> events,
                final Throwable exception) {
            this.response = response;
            this.events = events;
            this.exception = exception;
        }

        private List<LogEvent> atLeast(final Level level) {
            return events.stream()
                    .filter(event -> event.getLevel().isMoreSpecificThan(level))
                    .collect(Collectors.toList());
        }

        private void assertDebugOnly(final Throwable exception) {
            assertEquals(List.of(), atLeast(Level.INFO), "nothing at INFO or above");
            assertEquals(1, events.size(), "one DEBUG line");
            assertSame(exception, events.get(0).getThrown(), "the exception is attached");
        }

        private void assertWarnWithoutStackTrace() {
            final List<LogEvent> warnings = atLeast(Level.WARN);
            assertTrue(!warnings.isEmpty(), "a WARN line");
            assertTrue(warnings.stream().allMatch(event -> event.getLevel() == Level.WARN
                    && event.getThrown() == null), "WARN only, without the stack trace");
            assertTrue(events.stream().anyMatch(event -> event.getLevel() == Level.DEBUG
                    && event.getThrown() != null), "the stack trace at DEBUG");
        }

        private void assertReturnsTheExceptionsResponse() {
            assertSame(((WebApplicationException) exception).getResponse(), response);
        }

        private void assertLoggedBy(final Class<?> loggerClass) {
            assertTrue(atLeast(Level.WARN).stream()
                            .allMatch(event -> loggerClass.getName().equals(event.getLoggerName())),
                    () -> "WARN lines logged by " + loggerClass.getSimpleName());
        }

        private void assertWarnWithStackTrace(final Throwable exception) {
            final List<LogEvent> warnings = atLeast(Level.WARN);
            assertEquals(1, warnings.size(), "one WARN line");
            assertEquals(Level.WARN, warnings.get(0).getLevel());
            assertNotNull(warnings.get(0).getThrown(), "the stack trace");
            assertSame(exception, warnings.get(0).getThrown());
        }
    }

    private static final class CapturingAppender extends AbstractAppender {

        private final List<LogEvent> events = new ArrayList<>();

        private CapturingAppender() {
            super("StatusExceptionMapperLoggingTest-appender", null, null, true,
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
