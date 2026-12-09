package com.dotcms.inference.rest;

import com.dotcms.inference.model.InferenceError;
import com.dotcms.rest.WebResource;
import com.dotcms.rest.exception.SecurityException;
import com.dotmarketing.util.Logger;
import com.liferay.portal.model.User;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.ws.rs.core.Response;
import java.util.Optional;

/**
 * Works out who is calling an {@code /api/inference/v1} endpoint.
 *
 * <p>The family authenticates exactly the way every other dotCMS REST endpoint does, through
 * {@link WebResource.InitBuilder}: an API token sent as {@code Authorization: Bearer}, or the
 * logged-in session of a dotAdmin page. When a request carries both, the session decides who the
 * caller is, because {@code WebResource} reads it before any header.</p>
 *
 * <p>The one difference is the shape of a refusal. {@code WebResource} rejects an anonymous caller
 * by throwing a {@link SecurityException} whose body is plain text, while a client of this family
 * expects the standard {@code {"error":{...}}} object it can deserialize with no adapter. Each
 * resource therefore asks this class for the caller and, when there is none, answers with
 * {@link #authenticationRequired()}.</p>
 *
 * <p>Cross-origin pages still cannot use a visitor's session here: the resources carry
 * {@link com.dotcms.rest.annotation.NoCors}, so a browser blocks the call.</p>
 */
final class InferenceAuthentication {

    /** Not instantiated: the class only groups the family's authentication calls. */
    private InferenceAuthentication() {
    }

    /**
     * Resolves the caller of a request, admitting any authenticated user, backend or frontend.
     *
     * @param request  the inbound request
     * @param response the outbound response, used by the authentication handshake
     * @return the authenticated {@link User}, or empty when the request authenticates nobody
     */
    static Optional<User> authenticatedUser(final HttpServletRequest request,
                                            final HttpServletResponse response) {
        try {
            return Optional.ofNullable(new WebResource.InitBuilder(request, response)
                    .requiredBackendUser(true)
                    .requiredFrontendUser(true)
                    .init()
                    .getUser());
        } catch (final SecurityException e) {
            // An anonymous caller is an expected outcome, and the exception's message can name the
            // user it refused, so only that a refusal happened is recorded.
            Logger.debug(InferenceAuthentication.class,
                    "Inference request refused: the caller is not authenticated");
            return Optional.empty();
        }
    }

    /**
     * Builds the refusal sent to a caller who is not authenticated.
     *
     * @return a 401 {@link InferenceError} in the standard error shape
     */
    static InferenceError authenticationRequired() {
        return new InferenceError(
                "invalid_request_error",
                "Authentication required: send a dotCMS API token as"
                        + " 'Authorization: Bearer <token>', or call from a logged-in dotCMS session.",
                null,
                Response.Status.UNAUTHORIZED.getStatusCode());
    }
}
