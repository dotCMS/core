package com.dotcms.ai.ratelimit;

import com.dotcms.ai.ratelimit.Decision.Outcome;
import com.dotcms.inference.rest.view.InferenceErrorView;
import com.liferay.portal.model.User;
import org.junit.Before;
import org.junit.Test;

import javax.servlet.http.HttpServletRequest;
import javax.ws.rs.core.Response;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link AiRequestLimits}: how a limiter decision becomes a response in each
 * endpoint family, and what happens when the limiter itself fails.
 *
 * <p>Requirement ids refer to {@code specs/37155-ai-rate-limiting/spec.md}.</p>
 *
 * @author hassandotcms
 */
public class AiRequestLimitsTest {

    private static final String RETRY_AFTER = "Retry-After";

    private HttpServletRequest request;
    private User user;

    @Before
    public void before() {
        request = requestWithAttributes();
        user = mock(User.class);
        when(user.getUserId()).thenReturn("alice");
    }

    /**
     * Given a limiter that throws
     * When a request is checked
     * Then the request is allowed and holds nothing (FR-020)
     */
    @Test
    public void testCheck_WhenLimiterFails_ShouldAllowRequest() {
        final AiRequestLimits limits = new AiRequestLimits((userId, units, stream) -> {
            throw new IllegalStateException("limiter bug");
        });

        final AiRequestLimits.Admission v1 = limits.checkV1(request, user, false, getClass(), "v1");
        final AiRequestLimits.Admission inference = limits.checkInference(request, user, 1, true);

        assertFalse(v1.refused());
        assertFalse(inference.refused());
        assertSame(Permit.NONE, v1.permit());
        assertSame(Permit.NONE, inference.permit());
    }

    /**
     * Given a rate refusal on a /api/v1/ai/* endpoint
     * When the request is checked
     * Then it is a 429 with Retry-After and an {"error": ...} body (FR-003)
     */
    @Test
    public void testCheckV1_WhenRefusedByRate_ShouldReturn429WithRetryAfterAndErrorBody() {
        final AiRequestLimits limits = refusing(Outcome.RATE, 7);

        final AiRequestLimits.Admission refusal = limits.checkV1(request, user, false, getClass(), "v1");

        assertTrue(refusal.refused());
        assertEquals(429, refusal.refusal().getStatus());
        assertEquals("7", String.valueOf(refusal.refusal().getHeaderString(RETRY_AFTER)));
        final Map<?, ?> body = (Map<?, ?>) refusal.refusal().getEntity();
        assertNotNull(body.get("error"));
    }

    /**
     * Given the running cap and the node ceiling refusing on a /api/v1/ai/* endpoint
     * When the request is checked
     * Then each is a 429 with Retry-After 5 (FR-003, FR-014)
     */
    @Test
    public void testCheckV1_WhenRefusedByRunningCapOrNodeCeiling_ShouldReturn429() {
        for (final Outcome outcome : new Outcome[]{Outcome.RUNNING_CAP, Outcome.NODE_CEILING}) {
            final AiRequestLimits.Admission refusal =
                    refusing(outcome, 5).checkV1(request, user, true, getClass(), "v1");

            assertTrue(outcome.name(), refusal.refused());
            assertEquals(outcome.name(), 429, refusal.refusal().getStatus());
            assertEquals(outcome.name(), "5", refusal.refusal().getHeaderString(RETRY_AFTER));
        }
    }

    /**
     * Given rate, running-cap and node-ceiling refusals on an /api/inference/v1/* endpoint
     * When the request is checked
     * Then each is a 429 rate_limit_error with Retry-After, and the per-user ones say the
     * per-user limit was reached (FR-010)
     */
    @Test
    public void testCheckInference_WhenRefused_ShouldReturnRateLimitError() {
        for (final Outcome outcome : new Outcome[]{
                Outcome.RATE, Outcome.RUNNING_CAP, Outcome.NODE_CEILING}) {
            final AiRequestLimits.Admission refusal =
                    refusing(outcome, 3).checkInference(request, user, 1, true);

            assertTrue(outcome.name(), refusal.refused());
            assertEquals(outcome.name(), 429, refusal.refusal().getStatus());
            assertEquals(outcome.name(), "3", refusal.refusal().getHeaderString(RETRY_AFTER));
            final InferenceErrorView.Body body =
                    ((InferenceErrorView) refusal.refusal().getEntity()).error();
            assertEquals(outcome.name(), "rate_limit_error", body.type());
            if (outcome != Outcome.NODE_CEILING) {
                assertTrue(outcome.name(), body.message().contains("per-user"));
            }
        }
    }

    /**
     * Given an image request asking for more images than the per-minute rate
     * When it is checked
     * Then it is a 400 invalid_request_error naming n, with no Retry-After (FR-001, FR-010)
     */
    @Test
    public void testCheckInference_WhenTooManyUnits_ShouldReturn400NamingN() {
        final AiRequestLimits.Admission refusal =
                refusing(Outcome.TOO_MANY_UNITS, 0).checkInference(request, user, 99, false);

        assertTrue(refusal.refused());
        assertEquals(400, refusal.refusal().getStatus());
        assertEquals(null, refusal.refusal().getHeaderString(RETRY_AFTER));
        final InferenceErrorView.Body body = ((InferenceErrorView) refusal.refusal().getEntity()).error();
        assertEquals("invalid_request_error", body.type());
        assertEquals("n", body.param());
    }

    /**
     * Given an allowed request
     * When it is checked, then its permit is closed by the resource and by the request-end
     * backstop
     * Then the resource gets the permit directly, the request carries the same permit for the
     * backstop, and the slot is given back once (R5)
     */
    @Test
    public void testCheck_WhenAllowed_ShouldReturnPermitAndStoreItOnRequest() {
        // Two running slots taken, one by this request: releasing twice must give back one.
        final UserBudget budget = new UserBudget(1, 0);
        budget.startRunning();
        budget.startRunning();
        final Permit permit = new Permit(budget, null);
        final AiRequestLimits limits = new AiRequestLimits(
                (userId, units, stream) -> Decision.allow(Outcome.GRANTED, permit));

        final AiRequestLimits.Admission admission = limits.checkInference(request, user, 1, false);
        assertFalse(admission.refused());
        assertSame(permit, admission.permit());
        assertSame(permit, request.getAttribute(AiRequestLimits.PERMIT_ATTRIBUTE));

        admission.permit().close();
        AiRequestLimits.releaseAtRequestEnd(request);

        assertEquals(1, budget.running());
    }

    private static AiRequestLimits refusing(final Outcome outcome, final int retryAfter) {
        return new AiRequestLimits((userId, units, stream) -> Decision.refuse(outcome, retryAfter));
    }

    private static HttpServletRequest requestWithAttributes() {
        final Map<String, Object> attributes = new HashMap<>();
        final HttpServletRequest mock = mock(HttpServletRequest.class);
        when(mock.getRequestURI()).thenReturn("/api/v1/ai/test");
        when(mock.getAttribute(anyString())).thenAnswer(a -> attributes.get(a.getArgument(0)));
        doAnswer(a -> attributes.put(a.getArgument(0), a.getArgument(1)))
                .when(mock).setAttribute(anyString(), org.mockito.ArgumentMatchers.any());
        doAnswer(a -> attributes.remove(a.getArgument(0)))
                .when(mock).removeAttribute(anyString());
        return mock;
    }
}
