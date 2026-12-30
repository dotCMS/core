package com.dotcms.rest.api.v1.observability;

import com.dotcms.rest.ErrorEntity;
import com.dotcms.rest.ResponseEntityView;
import com.dotcms.rest.exception.BadRequestException;
import com.liferay.portal.language.LanguageException;
import com.liferay.portal.language.LanguageUtil;
import com.liferay.portal.model.User;
import java.util.List;
import javax.ws.rs.core.Response;

/**
 * The error shape every observability endpoint uses for a 4xx other than authentication:
 * {@code errors: [{errorCode, message, fieldName}]}, with the message read from
 * {@code observability.error.<CODE>} in the caller's language. Authentication failures are not built here; they
 * keep the shape {@code WebResource} produces.
 */
public final class ObservabilityErrors {

    private static final String KEY_PREFIX = "observability.error.";

    private ObservabilityErrors() {
    }

    /**
     * Builds the exception for a request field that failed validation.
     *
     * @param user      the caller, whose language the message is in
     * @param code      the error code
     * @param fieldName the field that failed
     * @return a 400 carrying the error and no entity
     */
    public static BadRequestException badRequest(final User user, final String code, final String fieldName) {
        final String message = message(user, code);
        return new BadRequestException(null,
                new ResponseEntityView<>(List.of(new ErrorEntity(code, message, fieldName)), (Object) null), message);
    }

    /**
     * Builds the answer for a request that conflicts with the current state.
     *
     * @param user    the caller, whose language the message is in
     * @param code    the error code
     * @param current what is in place now, sent as the entity
     * @return a 409 carrying the error and the current state
     */
    public static Response conflict(final User user, final String code, final Object current) {
        return Response.status(Response.Status.CONFLICT)
                .entity(new ResponseEntityView<>(List.of(new ErrorEntity(code, message(user, code), null)), current))
                .build();
    }

    /**
     * Builds the answer for a request for something that does not exist.
     *
     * @param user the caller, whose language the message is in
     * @param code the error code
     * @return a 404 carrying the error and no entity
     */
    public static Response notFound(final User user, final String code) {
        return Response.status(Response.Status.NOT_FOUND)
                .entity(new ResponseEntityView<>(List.of(new ErrorEntity(code, message(user, code), null)), (Object) null))
                .build();
    }

    /**
     * Builds an error answer with any status, for a code whose message may take arguments.
     *
     * @param user      the caller, whose language the message is in
     * @param status    the HTTP status
     * @param code      the error code
     * @param fieldName the field that failed, or {@code null}
     * @param current   what is in place now, sent as the entity, or {@code null}
     * @param arguments the values for the message's placeholders
     * @return the response carrying the error and the entity
     */
    public static Response error(final User user, final int status, final String code, final String fieldName,
            final Object current, final Object... arguments) {
        return Response.status(status)
                .entity(new ResponseEntityView<>(
                        List.of(new ErrorEntity(code, message(user, code, arguments), fieldName)), current))
                .build();
    }

    private static String message(final User user, final String code, final Object... arguments) {
        try {
            return arguments.length == 0
                    ? LanguageUtil.get(user.getLocale(), KEY_PREFIX + code)
                    : LanguageUtil.get(user.getLocale(), KEY_PREFIX + code, arguments);
        } catch (final LanguageException e) {
            return code;
        }
    }
}
