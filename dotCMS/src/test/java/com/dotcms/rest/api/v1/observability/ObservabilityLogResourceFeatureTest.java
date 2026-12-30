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
 * While the Observability feature is off, the Log viewer endpoints answer 404 first, before the caller is looked at,
 * as if the endpoint did not exist.
 */
public class ObservabilityLogResourceFeatureTest {

    private final HttpServletRequest request = mock(HttpServletRequest.class);
    private final HttpServletResponse response = mock(HttpServletResponse.class);

    @After
    public void tearDown() {
        ObservabilityFeature.setEnabledForTesting(null);
    }

    /**
     * Given Scenario: the feature flag is off.
     * Expected Result: both Log viewer endpoints throw {@link NotFoundException} and the caller is never checked.
     */
    @Test
    public void testEveryEndpoint_WhenFeatureIsOff_ShouldAnswerNotFoundBeforeAnyWork() {
        ObservabilityFeature.setEnabledForTesting(false);
        final WebResource webResource = mock(WebResource.class);
        final ObservabilityLogResource resource = new ObservabilityLogResource(webResource);

        final List<ThrowingRunnable> calls = List.of(
                () -> resource.getLogs(request, response, null, null, null, null, null, null, null, null, null),
                () -> resource.downloadLogs(request, response, null, null, null, null, null, null, null, null));

        calls.forEach(call -> assertThrows(NotFoundException.class, call));
        verifyNoInteractions(webResource);
    }
}
