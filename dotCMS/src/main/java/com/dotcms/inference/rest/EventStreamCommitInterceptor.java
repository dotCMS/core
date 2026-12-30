package com.dotcms.inference.rest;

import org.glassfish.jersey.message.internal.CommittingOutputStream;

import javax.ws.rs.core.MediaType;
import javax.ws.rs.ext.Provider;
import javax.ws.rs.ext.WriterInterceptor;
import javax.ws.rs.ext.WriterInterceptorContext;
import java.io.IOException;

/**
 * Makes a streamed answer from this family reach the caller as it is written.
 *
 * <p>Jersey holds the first 8 KB of every response in memory so it can send a
 * {@code Content-Length} (its {@code jersey.config.contentLength.buffer}, left at the default),
 * and a {@code flush()} before that buffer is committed does nothing. A streamed completion
 * flushes after every event, yet none of them left dotCMS until 8 KB had piled up: on a slow
 * answer the caller saw nothing for seconds and then most of it at once. An event stream has no
 * length to compute, so for {@code text/event-stream} responses this turns the buffer off before
 * the body is written: the first event then commits the headers with no length (the response is
 * sent chunked), and from then on each flush reaches the socket.</p>
 *
 * <p>The buffer is turned off rather than the stream committed on the spot, because committing an
 * empty buffer declares its size as the length and the caller would be told
 * {@code Content-Length: 0} while the events were still to come.</p>
 *
 * <p>Scoped to this family by {@link InferenceEndpoint} rather than changing the buffer for every
 * dotCMS endpoint, which would drop {@code Content-Length} from all REST responses. Depends on
 * Jersey's {@link CommittingOutputStream}, which is the entity stream Jersey hands the first
 * interceptor; if anything ever wraps it first, the check does not match and the response is
 * written exactly as before, buffered.</p>
 */
@Provider
@InferenceEndpoint
public class EventStreamCommitInterceptor implements WriterInterceptor {

    /**
     * Turns Jersey's content-length buffer off for an event-stream response, then writes the body.
     *
     * @param context the entity being written
     * @throws IOException if writing fails
     */
    @Override
    public void aroundWriteTo(final WriterInterceptorContext context) throws IOException {
        if (isEventStream(context.getMediaType())
                && context.getOutputStream() instanceof CommittingOutputStream committing
                && !committing.isCommitted()) {
            // Zero means "write straight through": the first write commits with no length.
            committing.enableBuffering(0);
        }
        context.proceed();
    }

    /**
     * @param mediaType the response's media type, possibly null
     * @return whether it is {@code text/event-stream}, ignoring parameters such as the charset
     */
    private static boolean isEventStream(final MediaType mediaType) {
        return mediaType != null
                && "text".equalsIgnoreCase(mediaType.getType())
                && "event-stream".equalsIgnoreCase(mediaType.getSubtype());
    }
}
