package com.dotcms.rest.exception;

import javax.ws.rs.WebApplicationException;
import javax.ws.rs.core.MediaType;
import javax.ws.rs.core.Response;
import com.dotmarketing.util.json.JSONException;
import com.dotmarketing.util.json.JSONObject;

/**
 * Parent class for HTTP Status Code oriented exceptions.
 * Subclasses will represent specific HTTP Status codes, such as Bad Request and Forbidden.
 *
 *
 * Note 1:
 * The message provided to constructors for subclasses is provided to the client via response headers.
 * Therefore the message should be specific to 'throw' case, and should take care to not expose potentially sensitive details. It should also not
 * be overly verbose.
 * In the ideal case, the message should be a simple error code, or message key ("rest.host.not_found") that the consumer can look up on their own
 *
 * Note 2:
 * This probably shouldn't extend WebApplicationException, as it brings with it a number of assumptions we
 * don't necessarily agree with. However, existing exceptions in the .rest.* package seem likely to be relying on the behaviour
 * included with WebApplicationException, so not using it here needs a bit of research. There's also a tug at the memory centers that makes me think
 * that the JAX-RS spec won't play nice without it.
 *
 * @todo ggranum: Revisit this after discussion with interested parties.
 */
public abstract class HttpStatusCodeException extends WebApplicationException {

    private static final long serialVersionUID = 1L;

    HttpStatusCodeException(Response.Status status, String key, String message, String... messageArgs) {
        this(null, status, key, message, messageArgs);
    }

    /**
     * Builds the exception and the JSON response it carries. Nothing is logged here: the exception
     * mapper or the resource that handles the exception logs it once.
     *
     * @param cause       the underlying failure, or {@code null}
     * @param status      the status of the response
     * @param key         the error key sent in the {@code error-key} header
     * @param message     the message, optionally a format string
     * @param messageArgs the format arguments, possibly none
     */
    HttpStatusCodeException(Throwable cause, Response.Status status, String key, String message, String... messageArgs) {
        super(cause, toResponse(status, key, getFormattedMessage( message, messageArgs )));
    }

    /**
     * Builds the exception with a response that carries the given entity. Nothing is logged here:
     * the exception mapper or the resource that handles the exception logs it once.
     *
     * @param cause   the underlying failure, or {@code null}
     * @param status  the status of the response
     * @param key     the error key sent in the {@code error-key} header
     * @param entity  the body of the response
     * @param message the message sent in the {@code error-message} header
     */
    HttpStatusCodeException(final Throwable cause, final Response.Status status, String key, final Object entity, final String message) {
        super(cause, toResponse(status, entity, key, message));
    }

    /**
     * Applies the format arguments to the message. A message given without arguments is used
     * as is: callers often build it from user-supplied text such as a URL, and a percent sign
     * in that text must not be read as a format specifier.
     *
     * @param message     the message, optionally a format string
     * @param messageArgs the format arguments, possibly none
     * @return the message to put in the response
     */
    private static String getFormattedMessage(final String message, final String... messageArgs) {

        if (message == null || messageArgs == null || messageArgs.length == 0) {
            return message;
        }
        return String.format(message, (Object[]) messageArgs);
    }

    private static Response toResponse(Response.Status status,
                                       String key,
                                       String message) {
        // @todo ggranum: i18 the message using the property key. Or don't, and provide endpoint(s) for retrieving error messages.
        String msg = key + ": " + message;
        String entity;
        try {
            JSONObject json = new JSONObject();
            json.put("error", msg);
            entity = json.toString();
        } catch (JSONException e) {
            entity = "{ \"error\": \"" + msg.replace("\"", "\\\"") + "\" }";
        }
        return Response.status(status)
                       .header("error-key", key)
                       .header("error-message", message)
                       .entity(entity).type(MediaType.APPLICATION_JSON_TYPE).build();
    }

    private static Response toResponse(final Response.Status status,
                                       final Object entity,
                                       final String key,
                                       final String message) {

        return Response.status(status)
                .header("error-key", key)
                .header("error-message", message)
                .entity(entity).type(MediaType.APPLICATION_JSON_TYPE).build();
    }
}
