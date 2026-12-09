package com.dotcms.inference.rest;

import org.glassfish.jersey.internal.MapPropertiesDelegate;
import org.glassfish.jersey.server.ApplicationHandler;
import org.glassfish.jersey.server.ContainerRequest;
import org.glassfish.jersey.server.ContainerResponse;
import org.glassfish.jersey.server.ResourceConfig;
import org.glassfish.jersey.server.spi.ContainerResponseWriter;
import org.junit.Before;
import org.junit.Test;

import javax.ws.rs.GET;
import javax.ws.rs.HttpMethod;
import javax.ws.rs.Path;
import javax.ws.rs.core.MediaType;
import javax.ws.rs.core.Response;
import javax.ws.rs.core.SecurityContext;
import javax.ws.rs.core.StreamingOutput;
import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.mockito.Mockito.mock;

/**
 * Specifies that a streamed answer from {@code /api/inference/v1} leaves dotCMS as each event is
 * written, not when the stream ends.
 *
 * <p>Jersey holds the first 8 KB of every response in memory so it can send a
 * {@code Content-Length}, and a {@code flush()} before that buffer is committed does nothing. A
 * streamed completion flushes after every event, but until 8 KB had accumulated none of them
 * reached the caller: the first byte of a slow answer arrived seconds late, all at once. These
 * tests run a real in-memory Jersey application, because the buffering lives in Jersey's
 * response pipeline and calling a resource method directly never reaches it.</p>
 */
public class EventStreamCommitInterceptorTest {

    private static final String FIRST_EVENT = "data: {\"n\":1}\n\n";
    private static final String SECOND_EVENT = "data: {\"n\":2}\n\n";

    /** Stands in for the socket: everything Jersey hands to the container ends up here. */
    private static final ByteArrayOutputStream SOCKET = new ByteArrayOutputStream();

    /** What had reached the socket right after the first event was written and flushed. */
    private static final AtomicReference<String> DELIVERED_AFTER_FIRST_FLUSH =
            new AtomicReference<>();

    @Before
    public void before() {
        SOCKET.reset();
        DELIVERED_AFTER_FIRST_FLUSH.set(null);
    }

    /**
     * Given an inference endpoint answering with an event stream
     * When it writes and flushes its first event
     * Then that event has already reached the caller, before the stream ends, and the response
     * declares no length
     *
     * <p>The length matters as much as the timing: committing the headers early with the size
     * buffered so far would announce {@code Content-Length: 0}, and a client would read an empty
     * body while the events were still being written.</p>
     */
    @Test
    public void test_eventStream_firstEventReachesCallerBeforeStreamEnds() {
        final long declaredLength = send("/inference/stream");

        assertEquals("A flushed event must reach the caller while the stream is still open",
                FIRST_EVENT, DELIVERED_AFTER_FIRST_FLUSH.get());
        assertEquals("The whole stream still arrives, in order",
                FIRST_EVENT + SECOND_EVENT, SOCKET.toString(StandardCharsets.UTF_8));
        assertEquals("An event stream has no length to declare", -1L, declaredLength);
    }

    /**
     * Given an inference endpoint answering with ordinary JSON
     * When the response is written
     * Then it arrives intact with its length declared, untouched by the interceptor
     */
    @Test
    public void test_jsonResponse_isUnaffected() {
        final long declaredLength = send("/inference/json");

        assertEquals("{\"ok\":true}", SOCKET.toString(StandardCharsets.UTF_8));
        assertEquals("A buffered response still declares its length",
                "{\"ok\":true}".length(), declaredLength);
    }

    /** Two inference-style endpoints, bound to the family's providers like the real ones. */
    @Path("/inference")
    public static class InferenceStyleEndpoint {

        /**
         * Streams two events, recording what reached the socket after the first flush.
         *
         * @return an event-stream response
         */
        @GET
        @Path("/stream")
        @InferenceEndpoint
        public Response stream() {
            final StreamingOutput body = output -> {
                output.write(FIRST_EVENT.getBytes(StandardCharsets.UTF_8));
                output.flush();
                DELIVERED_AFTER_FIRST_FLUSH.set(SOCKET.toString(StandardCharsets.UTF_8));
                output.write(SECOND_EVENT.getBytes(StandardCharsets.UTF_8));
                output.flush();
            };
            return Response.ok(body).type("text/event-stream").build();
        }

        /**
         * @return a small JSON body
         */
        @GET
        @Path("/json")
        @InferenceEndpoint
        public Response json() {
            return Response.ok("{\"ok\":true}").type(MediaType.APPLICATION_JSON).build();
        }
    }

    /**
     * Sends a GET through an in-memory Jersey application holding the test endpoint and the
     * interceptor under test. The response goes to a container writer that records what Jersey
     * hands a servlet container: the declared length and the bytes, written into {@link #SOCKET}.
     *
     * @param path the request path
     * @return the content length Jersey declared, or -1 when it declared none
     */
    private static long send(final String path) {
        final ApplicationHandler application = new ApplicationHandler(
                new ResourceConfig(InferenceStyleEndpoint.class)
                        .register(EventStreamCommitInterceptor.class));
        final ContainerRequest request = new ContainerRequest(
                URI.create("http://localhost/"),
                URI.create("http://localhost" + path),
                HttpMethod.GET,
                mock(SecurityContext.class),
                new MapPropertiesDelegate(),
                application.getConfiguration());
        final RecordingContainerWriter writer = new RecordingContainerWriter();
        request.setWriter(writer);
        application.handle(request);
        return writer.declaredLength.get();
    }

    /**
     * Plays the servlet container: records the length Jersey declares when it commits the
     * response, and gives it {@link #SOCKET} to write the body into.
     */
    private static final class RecordingContainerWriter implements ContainerResponseWriter {

        private final AtomicLong declaredLength = new AtomicLong(Long.MIN_VALUE);

        /**
         * @param contentLength the length Jersey declares, or -1 when unknown
         * @param response      the response being committed
         * @return the stream standing in for the socket
         */
        @Override
        public OutputStream writeResponseStatusAndHeaders(final long contentLength,
                                                          final ContainerResponse response) {
            declaredLength.set(contentLength);
            return SOCKET;
        }

        /**
         * @return false: the test resources never suspend
         */
        @Override
        public boolean suspend(final long timeOut, final TimeUnit timeUnit,
                               final TimeoutHandler timeoutHandler) {
            return false;
        }

        /** Not used: the test resources never suspend. */
        @Override
        public void setSuspendTimeout(final long timeOut, final TimeUnit timeUnit) {
        }

        /** Nothing to release. */
        @Override
        public void commit() {
        }

        /**
         * @param error the failure Jersey reports, rethrown so the test sees it
         */
        @Override
        public void failure(final Throwable error) {
            throw new IllegalStateException("The in-memory request failed", error);
        }

        /**
         * @return true, as Tomcat's Jersey servlet does, so the content-length buffer is active
         */
        @Override
        public boolean enableResponseBuffering() {
            return true;
        }
    }
}
