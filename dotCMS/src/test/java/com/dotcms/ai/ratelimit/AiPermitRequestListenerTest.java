package com.dotcms.ai.ratelimit;

import org.junit.Test;

import javax.servlet.ServletRequestEvent;
import javax.servlet.http.HttpServletRequest;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link AiPermitRequestListener}, the request-end backstop that gives back a slot
 * no other path gave back.
 *
 * <p>Requirement ids refer to {@code specs/37155-ai-rate-limiting/spec.md}.</p>
 *
 * @author hassandotcms
 */
public class AiPermitRequestListenerTest {

    /**
     * Given a request whose streamed answer was never written, so its permit is still held
     * When the request ends
     * Then the listener gives the slot back (SC-004, US3-3)
     */
    @Test
    public void testRequestDestroyed_WhenPermitStillHeld_ShouldReleaseIt() {
        final UserBudget budget = new UserBudget(1, 0);
        budget.startRunning();
        final HttpServletRequest request = requestHolding(new Permit(budget, null));

        new AiPermitRequestListener().requestDestroyed(event(request));

        assertEquals(0, budget.running());
    }

    /**
     * Given a request whose resource already gave its slot back
     * When the request ends
     * Then nothing more is given back (SC-004)
     */
    @Test
    public void testRequestDestroyed_WhenPermitAlreadyReleased_ShouldNotReleaseAgain() {
        final UserBudget budget = new UserBudget(1, 0);
        budget.startRunning();
        budget.startRunning();
        final HttpServletRequest request = requestHolding(new Permit(budget, null));

        AiRequestLimits.releaseAtRequestEnd(request);
        new AiPermitRequestListener().requestDestroyed(event(request));

        assertEquals("one of two slots was this request's", 1, budget.running());
    }

    /**
     * Given a request that never touched an AI endpoint
     * When it ends
     * Then the listener does nothing
     */
    @Test
    public void testRequestDestroyed_WhenNoPermit_ShouldDoNothing() {
        new AiPermitRequestListener().requestDestroyed(event(requestHolding(null)));
    }

    private static ServletRequestEvent event(final HttpServletRequest request) {
        final ServletRequestEvent event = mock(ServletRequestEvent.class);
        when(event.getServletRequest()).thenReturn(request);
        return event;
    }

    private static HttpServletRequest requestHolding(final Permit permit) {
        final Map<String, Object> attributes = new HashMap<>();
        if (permit != null) {
            attributes.put(AiRequestLimits.PERMIT_ATTRIBUTE, permit);
        }
        final HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute(anyString())).thenAnswer(a -> attributes.get(a.getArgument(0)));
        doAnswer(a -> attributes.put(a.getArgument(0), a.getArgument(1)))
                .when(request).setAttribute(anyString(), any());
        doAnswer(a -> attributes.remove(a.getArgument(0))).when(request).removeAttribute(anyString());
        return request;
    }
}
