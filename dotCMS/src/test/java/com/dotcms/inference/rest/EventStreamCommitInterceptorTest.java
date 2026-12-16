package com.dotcms.inference.rest;

import com.dotcms.mock.request.DotCMSMockRequest;
import com.dotcms.mock.response.DotCMSMockResponse;
import org.glassfish.jersey.server.ResourceConfig;
import org.glassfish.jersey.servlet.ServletContainer;
import org.junit.Before;
import org.junit.Test;

import javax.servlet.ServletConfig;
import javax.servlet.ServletContext;
import javax.servlet.ServletException;
import javax.servlet.ServletOutputStream;
import javax.servlet.WriteListener;
import javax.servlet.http.HttpServletRequest;
import javax.ws.rs.GET;
import javax.ws.rs.HttpMethod;
import javax.ws.rs.Path;
import javax.ws.rs.core.MediaType;
import javax.ws.rs.core.Response;
import javax.ws.rs.core.StreamingOutput;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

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
     * interceptor under test, served by Jersey's own servlet container as dotCMS serves its REST
     * API. The response goes to a servlet response that records what Jersey hands the servlet
     * container: the declared length and the bytes, written into {@link #SOCKET}.
     *
     * @param path the request path
     * @return the content length Jersey declared, or -1 when it declared none
     */
    private static long send(final String path) {
        final ServletContainer container = new ServletContainer(
                new ResourceConfig(InferenceStyleEndpoint.class)
                        .register(EventStreamCommitInterceptor.class));
        final RecordingResponse response = new RecordingResponse();
        try {
            container.init(servletConfig());
            try {
                container.service(request(path), response);
            } finally {
                container.destroy();
            }
        } catch (final ServletException | IOException e) {
            throw new IllegalStateException("The in-memory request failed", e);
        }
        return response.declaredLength;
    }

    /**
     * @return the configuration of a servlet with no init parameters, in a context with none
     */
    private static ServletConfig servletConfig() {
        final ServletContext context = mock(ServletContext.class);
        when(context.getInitParameterNames()).thenReturn(Collections.emptyEnumeration());
        final ServletConfig config = mock(ServletConfig.class);
        when(config.getServletContext()).thenReturn(context);
        when(config.getInitParameterNames()).thenReturn(Collections.emptyEnumeration());
        return config;
    }

    /**
     * @param path the request path
     * @return a GET for {@code path} on a servlet mapped at the root of the root context
     */
    private static HttpServletRequest request(final String path) {
        final DotCMSMockRequest request = new DotCMSMockRequest() {
            @Override
            public String getContextPath() {
                return "";
            }
        };
        request.setMethod(HttpMethod.GET);
        request.setServerName("localhost");
        request.setRequestURI(path);
        request.setRequestURL(new StringBuffer("http://localhost" + path));
        request.setServletPath("");
        request.setContent("");
        return request;
    }

    /**
     * Plays the servlet container: records the length Jersey declares when it commits the
     * response, and gives it {@link #SOCKET} to write the body into.
     */
    private static final class RecordingResponse extends DotCMSMockResponse {

        /** Jersey sets no length for a response it cannot measure, so none means -1. */
        private long declaredLength = -1;

        /**
         * @param length the length Jersey declares
         */
        @Override
        public void setContentLength(final int length) {
            declaredLength = length;
        }

        /**
         * @param length the length Jersey declares
         */
        @Override
        public void setContentLengthLong(final long length) {
            declaredLength = length;
        }

        /**
         * @return a stream writing and flushing straight into {@link #SOCKET}
         */
        @Override
        public ServletOutputStream getOutputStream() {
            return new ServletOutputStream() {
                @Override
                public void write(final int b) {
                    SOCKET.write(b);
                }

                @Override
                public void write(final byte[] bytes, final int offset, final int length) {
                    SOCKET.write(bytes, offset, length);
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setWriteListener(final WriteListener listener) {
                    // Blocking writes only.
                }
            };
        }
    }
}
