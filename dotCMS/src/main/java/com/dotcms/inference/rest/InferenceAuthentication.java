package com.dotcms.inference.rest;

import com.dotcms.auth.dotAuth.rest.DotAuthSessionCredentialProcessorImpl;
import com.dotcms.auth.providers.jwt.services.JsonWebTokenAuthCredentialProcessorImpl;
import com.dotcms.inference.model.InferenceError;
import com.dotcms.rest.WebResource;
import com.dotcms.rest.exception.SecurityException;
import com.dotmarketing.util.Logger;
import com.liferay.portal.model.User;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.ws.rs.core.Response;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Works out who is calling an {@code /api/inference/v1} endpoint.
 *
 * <p>The caller is resolved the way every other dotCMS REST endpoint resolves it, through
 * {@link WebResource.InitBuilder}: an API token sent as {@code Authorization: Bearer}, or the
 * logged-in session of a dotAdmin page. When a request carries both, the session decides who the
 * caller is, because {@code WebResource} reads it before any header.</p>
 *
 * <p>The session is accepted for back-end users only. A front-end user (a site visitor with an
 * account) must send their own API token, as before session auth was added: otherwise a visitor
 * could spend the site's AI budget from any page of the site, same-origin, with the cookie their
 * browser already holds. A token authenticates either kind of user, as it always has.</p>
 *
 * <p>The other difference is the shape of a refusal. {@code WebResource} rejects an anonymous
 * caller by throwing a {@link SecurityException} whose body is plain text, while a client of this
 * family expects the standard {@code {"error":{...}}} object it can deserialize with no adapter.
 * Each resource therefore asks this class for the caller and, when there is none, answers with
 * {@link #authenticationRequired()}.</p>
 *
 * <p>Cross-origin pages still cannot use a session here: the resources carry
 * {@link com.dotcms.rest.annotation.NoCors}, so a browser blocks the call.</p>
 */
final class InferenceAuthentication {

    /** Not instantiated: the class only groups the family's authentication calls. */
    private InferenceAuthentication() {
    }

    /**
     * Resolves the caller of a request: a back-end user by token or session, or a front-end user
     * by their own token.
     *
     * @param request  the inbound request
     * @param response the outbound response, used by the authentication handshake
     * @return the authenticated {@link User}, or empty when the request authenticates nobody this
     *         family admits
     */
    static Optional<User> authenticatedUser(final HttpServletRequest request,
                                            final HttpServletResponse response) {
        final User caller;
        try {
            caller = new WebResource.InitBuilder(request, response)
                    .requiredBackendUser(true)
                    .requiredFrontendUser(true)
                    .init()
                    .getUser();
        } catch (final SecurityException e) {
            // An anonymous caller is an expected outcome, and the exception's message can name the
            // user it refused, so only that a refusal happened is recorded.
            Logger.debug(InferenceAuthentication.class,
                    "Inference request refused: the caller is not authenticated");
            return Optional.empty();
        }
        return admitted(caller, () -> tokenUser(request));
    }

    /**
     * Decides whether a resolved caller may use this family. A back-end user is admitted however
     * they authenticated. A front-end user is admitted only when the request's own token names
     * them, so a front-end session alone, or a front-end session riding someone else's token, is
     * refused.
     *
     * @param caller    the user {@code WebResource} resolved, session first, or null
     * @param tokenUser reads the user the request's bearer token alone authenticates, or null;
     *                  only called for a front-end caller
     * @return the caller when admitted, otherwise empty
     */
    static Optional<User> admitted(final User caller, final Supplier<User> tokenUser) {
        if (caller == null) {
            return Optional.empty();
        }
        if (caller.isBackendUser()) {
            return Optional.of(caller);
        }
        final User byToken = tokenUser.get();
        if (byToken != null && caller.getUserId().equals(byToken.getUserId())) {
            return Optional.of(caller);
        }
        Logger.debug(InferenceAuthentication.class,
                "Inference request refused: a front-end user must authenticate with an API token");
        return Optional.empty();
    }

    /**
     * Resolves the caller from the bearer token alone, ignoring any session on the request.
     *
     * <p>The same two processors {@code WebResource} runs for a bearer header, in its order, so a
     * token accepted elsewhere in dotCMS is accepted here; nothing else is consulted when they
     * decline.</p>
     *
     * @param request the inbound request
     * @return the token's user, or null when the request's token authenticates nobody
     */
    private static User tokenUser(final HttpServletRequest request) {
        try {
            final User sessionRefUser = DotAuthSessionCredentialProcessorImpl.getInstance()
                    .processAuthHeaderFromSessionRef(request);
            if (sessionRefUser != null) {
                return sessionRefUser;
            }
            return JsonWebTokenAuthCredentialProcessorImpl.getInstance()
                    .processAuthHeaderFromJWT(request);
        } catch (final Exception e) {
            // A credential that cannot be processed did not authenticate. Only its kind of failure
            // is logged: the detail describes the token the caller sent.
            Logger.debug(InferenceAuthentication.class,
                    "Bearer credential could not be processed: " + e.getClass().getSimpleName());
            return null;
        }
    }

    /**
     * Builds the refusal sent to a caller this family does not admit: nobody authenticated, or a
     * front-end user without their own token.
     *
     * @return a 401 {@link InferenceError} in the standard error shape
     */
    static InferenceError authenticationRequired() {
        return new InferenceError(
                "invalid_request_error",
                "Authentication required: send a dotCMS API token as"
                        + " 'Authorization: Bearer <token>', or call from a logged-in dotCMS"
                        + " back-end session. A front-end user must send a token.",
                null,
                Response.Status.UNAUTHORIZED.getStatusCode());
    }
}
