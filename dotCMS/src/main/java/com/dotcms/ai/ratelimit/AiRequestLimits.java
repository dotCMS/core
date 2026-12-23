package com.dotcms.ai.ratelimit;

import com.dotcms.ai.AiKeys;
import com.dotcms.ai.ratelimit.Decision.Outcome;
import com.dotcms.business.interceptor.RequestCostHandler;
import com.dotcms.cost.RequestPrices.Price;
import com.dotcms.inference.model.InferenceError;
import com.dotcms.inference.rest.view.InferenceErrorView;
import com.dotmarketing.util.Logger;
import com.liferay.portal.model.User;

import javax.servlet.http.HttpServletRequest;
import javax.ws.rs.core.MediaType;
import javax.ws.rs.core.Response;
import java.util.Map;

/**
 * The one place a dotAI resource asks whether a request may run.
 *
 * <p>Each covered resource method calls {@link #checkV1} or {@link #checkInference} once, right
 * after it knows who the user is, and gets an {@link Admission} back. A refusal carries the
 * response to return, in that family's error shape. An allowed request carries its
 * {@link Permit}, which the resource closes when the request ends — in a {@code finally} for a
 * whole answer, inside the stream for a streamed one. The permit is also stored on the request,
 * so {@link AiPermitRequestListener} can close it when the request ends if nothing else did (a
 * stream the container never writes). Closing is idempotent, so whichever comes first wins.</p>
 *
 * <p>A failure inside the limiter never fails the request: an abuse control must not turn its own
 * bug into an outage of every AI feature. The request runs as if the limits were off, and the
 * error is logged at most once a minute.</p>
 *
 * @author hassandotcms
 */
public final class AiRequestLimits {

    /** Request attribute holding the {@link Permit} of an allowed request. */
    public static final String PERMIT_ATTRIBUTE = AiRequestLimits.class.getName() + ".permit";

    private static final String RETRY_AFTER_HEADER = "Retry-After";
    private static final String RATE_LIMIT_ERROR = "rate_limit_error";
    private static final String COUNT_PARAM = "n";
    private static final int LOG_EVERY_MILLIS = 60_000;

    private static final AiRequestLimits INSTANCE = new AiRequestLimits(new AiRateLimiterImpl());

    private final AiRateLimiter limiter;

    /**
     * The outcome of one check, as a resource sees it.
     *
     * @param refusal the response to return when the request is refused; null when it may run
     * @param permit  what an allowed request holds and must close when it ends; {@link Permit#NONE}
     *                when refused or when nothing was taken
     */
    public record Admission(Response refusal, Permit permit) {

        /**
         * @return whether the request was refused, in which case {@link #refusal()} is returned
         */
        public boolean refused() {
            return refusal != null;
        }

        private static Admission allowed(final Permit permit) {
            return new Admission(null, permit);
        }

        private static Admission refusedWith(final Response refusal) {
            return new Admission(refusal, Permit.NONE);
        }
    }

    /**
     * @param limiter the limiter to ask
     */
    AiRequestLimits(final AiRateLimiter limiter) {
        this.limiter = limiter;
    }

    /**
     * @return the node's shared instance
     */
    public static AiRequestLimits get() {
        return INSTANCE;
    }

    /**
     * Checks a request to one of the {@code /api/v1/ai/*} endpoints. When it may run, charges it
     * once on the request-cost meter, at the price the inference endpoints use for one remote call.
     *
     * @param request  the inbound request
     * @param user     the signed-in user
     * @param stream   whether the answer is streamed
     * @param resource the resource class, for the request-cost report
     * @param method   the resource method name, for the request-cost report
     * @return the refusal to return, or the permit the request holds
     */
    public Admission checkV1(final HttpServletRequest request, final User user,
                                      final boolean stream, final Class<?> resource,
                                      final String method) {
        final Decision decision = decide(request, user, 1, stream);
        if (decision.allowed()) {
            // Charged here, after the checks, so a refused request costs nothing. No arguments are
            // passed: the request-cost report records them, and they would include the prompt.
            RequestCostHandler.incrementCost(Price.HTTP_FETCH, resource, method, new Object[0]);
            return Admission.allowed(decision.permit());
        }
        return Admission.refusedWith(Response.status(Response.Status.TOO_MANY_REQUESTS)
                .entity(Map.of(AiKeys.ERROR, v1Message(decision)))
                .type(MediaType.APPLICATION_JSON)
                .header(RETRY_AFTER_HEADER, decision.retryAfterSeconds())
                .build());
    }

    /**
     * Checks a request to one of the {@code /api/inference/v1/*} endpoints. Those endpoints are
     * already charged by their own {@code @RequestCost} annotation, so nothing is charged here.
     *
     * @param request the inbound request
     * @param user    the signed-in user
     * @param units   rate units the request uses: 1, or the number of images it asks for
     * @param stream  whether the answer is streamed
     * @return the refusal to return, in the inference error shape, or the permit the request holds
     */
    public Admission checkInference(final HttpServletRequest request, final User user,
                                             final int units, final boolean stream) {
        final Decision decision = decide(request, user, units, stream);
        if (decision.allowed()) {
            return Admission.allowed(decision.permit());
        }
        if (decision.outcome() == Outcome.TOO_MANY_UNITS) {
            final InferenceError error = InferenceError.invalidRequest(
                    "The n field asks for more images than the per-user AI request limit allows "
                            + "in a minute; ask for fewer", COUNT_PARAM);
            return Admission.refusedWith(Response.status(error.httpStatus())
                    .entity(InferenceErrorView.of(error))
                    .type(MediaType.APPLICATION_JSON)
                    .build());
        }
        final InferenceError error =
                new InferenceError(RATE_LIMIT_ERROR, inferenceMessage(decision), null, 429);
        return Admission.refusedWith(Response.status(error.httpStatus())
                .entity(InferenceErrorView.of(error))
                .type(MediaType.APPLICATION_JSON)
                .header(RETRY_AFTER_HEADER, decision.retryAfterSeconds())
                .build());
    }

    /**
     * Gives back what the request still holds, if anything: the request-end backstop. Safe to
     * call more than once, and after the resource has already closed its permit.
     *
     * @param request the request
     */
    static void releaseAtRequestEnd(final HttpServletRequest request) {
        final Object permit = request.getAttribute(PERMIT_ATTRIBUTE);
        if (permit instanceof Permit) {
            ((Permit) permit).close();
        }
    }

    /**
     * Asks the limiter, stores an allowed request's permit, logs a refusal, and fails open.
     *
     * @param request the inbound request, which carries the permit for the request-end backstop
     * @param user    the signed-in user
     * @param units   rate units the request uses
     * @param stream  whether the answer is streamed
     * @return the decision
     */
    private Decision decide(final HttpServletRequest request, final User user, final int units,
                            final boolean stream) {
        final Decision decision;
        try {
            decision = limiter.acquire(user.getUserId(), units, stream);
        } catch (final RuntimeException e) {
            Logger.errorEvery(AiRequestLimits.class, "ai-rate-limiter-failure",
                    "The dotAI request limiter failed; serving the request without limits: "
                            + e.getMessage(), LOG_EVERY_MILLIS);
            return Decision.allow(Outcome.DISABLED, Permit.NONE);
        }

        if (decision.allowed()) {
            request.setAttribute(PERMIT_ATTRIBUTE, decision.permit());
        } else {
            logRefusal(request, user, decision);
        }
        return decision;
    }

    /**
     * Logs a refusal: once a minute per user (or once a minute for the node ceiling) at warning
     * level, every refusal at debug level. The endpoint and the user id only; never the prompt.
     * An image count that can never fit is bad input rather than a limit being reached, so it is
     * logged at debug level only.
     *
     * @param request  the inbound request, for the endpoint
     * @param user     the signed-in user
     * @param decision the refusal
     */
    private static void logRefusal(final HttpServletRequest request, final User user,
                                   final Decision decision) {
        final String endpoint = request.getRequestURI();
        final String message = "dotAI request refused (" + decision.outcome() + ") for user "
                + user.getUserId() + " on " + endpoint;
        if (decision.outcome() == Outcome.TOO_MANY_UNITS) {
            Logger.debug(AiRequestLimits.class, () -> message);
            return;
        }
        final String key = decision.outcome() == Outcome.NODE_CEILING
                ? "ai-rate-limit-node-ceiling"
                : "ai-rate-limit-user-" + user.getUserId();
        Logger.warnEvery(AiRequestLimits.class, key, message, LOG_EVERY_MILLIS);
        Logger.debug(AiRequestLimits.class, () -> message);
    }

    /**
     * @param decision a refusal
     * @return the message for the {@code /api/v1/ai/*} family
     */
    private static String v1Message(final Decision decision) {
        switch (decision.outcome()) {
            case RUNNING_CAP:
                return "Too many AI requests are running for this user; retry shortly";
            case NODE_CEILING:
                return "This node is already serving its ceiling of concurrent streamed AI "
                        + "responses; retry shortly";
            default:
                return "The per-user AI request limit was reached; retry after "
                        + decision.retryAfterSeconds() + " seconds";
        }
    }

    /**
     * @param decision a refusal
     * @return the message for the {@code /api/inference/v1/*} family
     */
    private static String inferenceMessage(final Decision decision) {
        switch (decision.outcome()) {
            case RUNNING_CAP:
                return "Too many requests are running for this user under the per-user AI limit; "
                        + "retry shortly";
            case NODE_CEILING:
                return "This node is already serving its ceiling of concurrent streamed "
                        + "completions; retry shortly";
            default:
                return "The per-user AI request limit was reached; retry after "
                        + decision.retryAfterSeconds() + " seconds";
        }
    }
}
