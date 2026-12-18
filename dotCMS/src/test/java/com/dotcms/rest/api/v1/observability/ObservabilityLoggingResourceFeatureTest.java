package com.dotcms.rest.api.v1.observability;

import static org.junit.Assert.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import com.dotcms.observability.ObservabilityFeature;
import com.dotcms.rest.WebResource;
import java.util.List;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.ws.rs.NotFoundException;
import org.junit.After;
import org.junit.Test;
import org.junit.function.ThrowingRunnable;

/**
 * While the Observability feature is off, every logging endpoint answers 404 first, before the caller is looked at,
 * as if the endpoint did not exist.
 */
public class ObservabilityLoggingResourceFeatureTest {

    private final HttpServletRequest request = mock(HttpServletRequest.class);
    private final HttpServletResponse response = mock(HttpServletResponse.class);

    @After
    public void tearDown() {
        ObservabilityFeature.setEnabledForTesting(null);
    }

    /**
     * Given Scenario: the feature flag is off.
     * Expected Result: each of the eight logging endpoints throws {@link NotFoundException}, and the caller is never
     * checked.
     */
    @Test
    public void testEveryEndpoint_WhenFeatureIsOff_ShouldAnswerNotFoundBeforeAnyWork() {
        ObservabilityFeature.setEnabledForTesting(false);
        final WebResource webResource = mock(WebResource.class);
        final ObservabilityLoggingResource resource = new ObservabilityLoggingResource(webResource);

        final List<ThrowingRunnable> calls = List.of(
                () -> resource.getProfiles(request, response),
                () -> resource.getLoggers(request, response, null, 1, 50),
                () -> resource.createChange(request, response, null),
                () -> resource.getActiveChanges(request, response),
                () -> resource.getChange(request, response, "c-1"),
                () -> resource.extendChange(request, response, "c-1", null),
                () -> resource.turnOffChange(request, response, "c-1"),
                () -> resource.getHistory(request, response, null, null, 1, 50));

        calls.forEach(call -> assertThrows(NotFoundException.class, call));
        verifyNoInteractions(webResource);
    }
}
