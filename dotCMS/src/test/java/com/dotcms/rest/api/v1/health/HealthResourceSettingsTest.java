package com.dotcms.rest.api.v1.health;

import static org.junit.Assert.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.dotcms.observability.ObservabilityFeature;
import com.dotcms.rest.InitDataObject;
import com.dotcms.rest.WebResource;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.ws.rs.NotFoundException;
import org.junit.After;
import org.junit.Test;

/**
 * {@code GET /v1/health/settings} exists for the Observability portlet, so it is absent while that feature is off.
 */
public class HealthResourceSettingsTest {

    @After
    public void tearDown() {
        ObservabilityFeature.setEnabledForTesting(null);
    }

    /**
     * Given Scenario: the feature flag is off, as on a default install.
     * Expected Result: the settings answer 404 before the caller is looked at.
     */
    @Test
    public void testGetHealthSettings_WhenFeatureIsOff_ShouldAnswerNotFoundBeforeAnyWork() {
        ObservabilityFeature.setEnabledForTesting(false);
        final WebResource webResource = mock(WebResource.class);
        final HealthResource resource = new HealthResource(webResource);

        assertThrows(NotFoundException.class, () -> resource.getHealthSettings(
                mock(HttpServletRequest.class), mock(HttpServletResponse.class)));

        verifyNoInteractions(webResource);
    }

    /**
     * Given Scenario: the feature flag is on.
     * Expected Result: the caller is checked as before, so the endpoint works for an administrator.
     */
    @Test
    public void testGetHealthSettings_WhenFeatureIsOn_ShouldCheckTheCallerAndAnswer() {
        ObservabilityFeature.setEnabledForTesting(true);
        final WebResource webResource = mock(WebResource.class);
        when(webResource.init(any(WebResource.InitBuilder.class))).thenReturn(mock(InitDataObject.class));
        final HealthResource resource = new HealthResource(webResource);

        resource.getHealthSettings(mock(HttpServletRequest.class), mock(HttpServletResponse.class));

        verify(webResource).init(any(WebResource.InitBuilder.class));
    }
}
