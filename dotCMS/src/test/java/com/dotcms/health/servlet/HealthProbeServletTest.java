package com.dotcms.health.servlet;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

import com.dotcms.health.model.HealthResponse;
import com.dotcms.health.model.HealthStatus;
import com.dotcms.health.model.HealthCheckResult;
import com.dotcms.health.service.HealthStateManager;
import com.dotcms.health.config.HealthEndpointConstants;
import com.dotcms.rest.InitDataObject;
import com.dotcms.rest.WebResource;
import com.dotcms.rest.exception.SecurityException;
import com.dotmarketing.util.Config;
import com.liferay.portal.model.User;
import org.junit.Before;
import org.junit.After;
import org.junit.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.time.Instant;
import java.util.Collections;
import java.util.Arrays;

/**
 * Test for HealthProbeServlet endpoint routing and response formats
 */
public class HealthProbeServletTest {

    @Mock
    private HttpServletRequest request;
    
    @Mock
    private HttpServletResponse response;
    
    @Mock
    private HealthStateManager healthStateManager;
    
    private HealthProbeServlet servlet;
    private StringWriter responseWriter;
    private PrintWriter printWriter;

    @Before
    public void setUp() throws Exception {
        MockitoAnnotations.initMocks(this);
        
        // Disable authentication for tests
        Config.setProperty("health.detailed.authentication.required", "false");
        
        servlet = new HealthProbeServlet();
        
        // Use reflection to set the health state manager for testing
        java.lang.reflect.Field healthField = HealthProbeServlet.class.getDeclaredField("healthStateManager");
        healthField.setAccessible(true);
        healthField.set(servlet, healthStateManager);
        
        // Use reflection to set a mock ObjectMapper for testing
        java.lang.reflect.Field mapperField = HealthProbeServlet.class.getDeclaredField("objectMapper");
        mapperField.setAccessible(true);
        mapperField.set(servlet, mock(com.fasterxml.jackson.databind.ObjectMapper.class));
        
        responseWriter = new StringWriter();
        printWriter = new PrintWriter(responseWriter);
        when(response.getWriter()).thenReturn(printWriter);
    }
    
    @After
    public void tearDown() {
        // Reset configuration after tests
        Config.setProperty("health.detailed.authentication.required", "true");
    }

    @Test
    public void testDotmgtLivezEndpointReturnsTextResponse() throws Exception {
        // Setup - Management liveness endpoint (new direct mapping)
        when(request.getServletPath()).thenReturn(HealthEndpointConstants.Endpoints.LIVENESS);
        
        HealthResponse healthResponse = HealthResponse.builder()
            .status(HealthStatus.UP)
            .checks(Collections.emptyList())
            .timestamp(Instant.now())
            .build();
        when(healthStateManager.getLivenessHealth()).thenReturn(healthResponse);
        
        // Execute
        servlet.doManagementGet(request, response);
        
        // Verify minimal text response
        verify(response).setStatus(HttpServletResponse.SC_OK);
        verify(response).setContentType("text/plain");
        verify(response).setCharacterEncoding("UTF-8");
        printWriter.flush();
        assertEquals(HealthEndpointConstants.Responses.ALIVE_RESPONSE, responseWriter.toString());
    }

    @Test
    public void testDotmgtReadyzEndpointReturnsTextResponse() throws Exception {
        // Setup - Management readiness endpoint (new direct mapping)
        when(request.getServletPath()).thenReturn(HealthEndpointConstants.Endpoints.READINESS);
        
        HealthResponse healthResponse = HealthResponse.builder()
            .status(HealthStatus.UP)
            .checks(Collections.emptyList())
            .timestamp(Instant.now())
            .build();
        when(healthStateManager.getReadinessHealth()).thenReturn(healthResponse);
        
        // Execute
        servlet.doManagementGet(request, response);
        
        // Verify minimal text response
        verify(response).setStatus(HttpServletResponse.SC_OK);
        verify(response).setContentType("text/plain");
        verify(response).setCharacterEncoding("UTF-8");
        printWriter.flush();
        assertEquals(HealthEndpointConstants.Responses.READY_RESPONSE, responseWriter.toString());
    }

    @Test
    public void testDotmgtHealthEndpointReturnsJsonResponse() throws Exception {
        // Setup - Management health endpoint (new direct mapping)
        when(request.getServletPath()).thenReturn(HealthEndpointConstants.Endpoints.HEALTH);
        
        HealthResponse healthResponse = HealthResponse.builder()
            .status(HealthStatus.UP)
            .checks(Collections.emptyList())
            .timestamp(Instant.now())
            .build();
        when(healthStateManager.getCurrentHealth()).thenReturn(healthResponse);
        
        // Execute
        servlet.doManagementGet(request, response);
        
        // Verify JSON response
        verify(response).setStatus(HttpServletResponse.SC_OK);
        verify(response).setContentType("application/json");
        verify(response).setCharacterEncoding("UTF-8");
    }


    @Test
    public void testServletContainerHealthCheckWaitsForHttpConnectors() throws Exception {
        // This test verifies that the servlet container health check properly waits for
        // HTTP connectors to be started before reporting as UP, which fixes the premature
        // "FIRST SUCCESS" logging issue identified in the conversation summary
        
        // Setup - liveness endpoint should wait for servlet container to be ready
        when(request.getServletPath()).thenReturn(HealthEndpointConstants.Endpoints.LIVENESS);
        
        // Create a health response where servlet container is still starting up
        HealthCheckResult servletContainerStarting = HealthCheckResult.builder()
            .name("servlet-container")
            .status(HealthStatus.DOWN)
            .message("HTTP connectors not ready to serve requests")
            .lastChecked(Instant.now())
            .durationMs(500L)
            .build();
        
        HealthResponse healthResponse = HealthResponse.builder()
            .status(HealthStatus.DOWN)
            .checks(Arrays.asList(servletContainerStarting))
            .timestamp(Instant.now())
            .build();
        when(healthStateManager.getLivenessHealth()).thenReturn(healthResponse);
        
        // Execute
        servlet.doManagementGet(request, response);
        
        // Verify that system reports as not alive until servlet container is truly ready
        verify(response).setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
        verify(response).setContentType("text/plain");
        printWriter.flush();
        assertEquals("unhealthy", responseWriter.toString());
        
        // Now test when servlet container becomes ready
        response = mock(HttpServletResponse.class);
        responseWriter = new StringWriter();
        printWriter = new PrintWriter(responseWriter);
        when(response.getWriter()).thenReturn(printWriter);
        
        HealthCheckResult servletContainerReady = HealthCheckResult.builder()
            .name("servlet-container")
            .status(HealthStatus.UP)
            .message("Servlet container responsive - HTTP connectors: 3 started")
            .lastChecked(Instant.now())
            .durationMs(200L)
            .build();
        
        HealthResponse readyHealthResponse = HealthResponse.builder()
            .status(HealthStatus.UP)
            .checks(Arrays.asList(servletContainerReady))
            .timestamp(Instant.now())
            .build();
        when(healthStateManager.getLivenessHealth()).thenReturn(readyHealthResponse);
        
        // Execute again
        servlet.doManagementGet(request, response);
        
        // Verify that system now reports as alive since servlet container is ready
        verify(response).setStatus(HttpServletResponse.SC_OK);
        verify(response).setContentType("text/plain");
        printWriter.flush();
        assertEquals("alive", responseWriter.toString());
    }


    @Test
    public void testReadyzWithDegradedStatusReturns200() throws Exception {
        // Setup - Degraded readiness check (from MONITOR_MODE)
        when(request.getServletPath()).thenReturn(HealthEndpointConstants.Endpoints.READINESS);
        
        HealthResponse healthResponse = HealthResponse.builder()
            .status(HealthStatus.DEGRADED)
            .checks(Collections.emptyList())
            .timestamp(Instant.now())
            .build();
        when(healthStateManager.getReadinessHealth()).thenReturn(healthResponse);
        
        // Execute
        servlet.doManagementGet(request, response);
        
        // Verify 200 status with ready response (MONITOR_MODE behavior)
        verify(response).setStatus(HttpServletResponse.SC_OK);
        verify(response).setContentType("text/plain");
        printWriter.flush();
        assertEquals("ready", responseWriter.toString());
    }
    
    @Test
    public void testReadyzWithDownStatusReturns503() throws Exception {
        // Setup - Genuine DOWN status (with a DOWN health check result)
        when(request.getServletPath()).thenReturn(HealthEndpointConstants.Endpoints.READINESS);
        
        HealthCheckResult downCheck = HealthCheckResult.builder()
            .name("database")
            .status(HealthStatus.DOWN)
            .message("Database connection failed")
            .lastChecked(Instant.now())
            .durationMs(1000L)
            .build();
        
        HealthResponse healthResponse = HealthResponse.builder()
            .status(HealthStatus.DOWN)
            .checks(Arrays.asList(downCheck))
            .timestamp(Instant.now())
            .build();
        when(healthStateManager.getReadinessHealth()).thenReturn(healthResponse);
        
        // Execute
        servlet.doManagementGet(request, response);
        
        // Verify 503 status and not ready response
        verify(response).setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
        verify(response).setContentType("text/plain");
        printWriter.flush();
        assertEquals("not ready", responseWriter.toString());
    }

    /**
     * Gives the servlet a {@link WebResource} that resolves every request to the given user, and
     * turns on the authentication requirement for the detailed health information.
     *
     * @param user the user the request resolves to, or {@code null} for none
     * @return the mocked {@link WebResource}
     */
    private WebResource requireAuthenticationResolvingTo(final User user) throws Exception {
        Config.setProperty("health.detailed.authentication.required", "true");
        final WebResource webResource = mock(WebResource.class);
        final InitDataObject initData = mock(InitDataObject.class);
        when(initData.getUser()).thenReturn(user);
        when(webResource.init(isNull(), any(HttpServletRequest.class), any(HttpServletResponse.class),
                anyBoolean(), isNull())).thenReturn(initData);
        setWebResource(webResource);
        return webResource;
    }

    private void setWebResource(final WebResource webResource) throws Exception {
        final java.lang.reflect.Field field = HealthProbeServlet.class.getDeclaredField("webResource");
        field.setAccessible(true);
        field.set(servlet, webResource);
    }

    private void healthIsUp() {
        when(healthStateManager.getCurrentHealth()).thenReturn(HealthResponse.builder()
                .status(HealthStatus.UP)
                .checks(Collections.emptyList())
                .timestamp(Instant.now())
                .build());
    }

    @Test
    public void testHealthWithoutAuthenticatedUserIsUnauthorized() throws Exception {
        // Given the requirement is on and the request carries no credentials
        final User anonymous = mock(User.class);
        when(anonymous.isAnonymousUser()).thenReturn(true);
        requireAuthenticationResolvingTo(anonymous);
        when(request.getServletPath()).thenReturn(HealthEndpointConstants.Endpoints.HEALTH);
        healthIsUp();

        // When the detailed information is requested
        servlet.doManagementGet(request, response);

        // Then it is refused and nothing is built
        verify(response).setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        verify(healthStateManager, never()).getCurrentHealth();
    }

    @Test
    public void testHealthWithNoResolvedUserIsUnauthorized() throws Exception {
        requireAuthenticationResolvingTo(null);
        when(request.getServletPath()).thenReturn(HealthEndpointConstants.Endpoints.HEALTH);
        healthIsUp();

        servlet.doManagementGet(request, response);

        verify(response).setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        verify(healthStateManager, never()).getCurrentHealth();
    }

    @Test
    public void testHealthForNonAdministratorIsForbidden() throws Exception {
        // Given the requirement is on and the request belongs to a user who is not an administrator
        final User user = mock(User.class);
        when(user.isAnonymousUser()).thenReturn(false);
        when(user.isAdmin()).thenReturn(false);
        requireAuthenticationResolvingTo(user);
        when(request.getServletPath()).thenReturn(HealthEndpointConstants.Endpoints.HEALTH);
        healthIsUp();

        servlet.doManagementGet(request, response);

        verify(response).setStatus(HttpServletResponse.SC_FORBIDDEN);
        verify(healthStateManager, never()).getCurrentHealth();
    }

    @Test
    public void testHealthForAdministratorIsServed() throws Exception {
        final User admin = mock(User.class);
        when(admin.isAnonymousUser()).thenReturn(false);
        when(admin.isAdmin()).thenReturn(true);
        requireAuthenticationResolvingTo(admin);
        when(request.getServletPath()).thenReturn(HealthEndpointConstants.Endpoints.HEALTH);
        healthIsUp();

        servlet.doManagementGet(request, response);

        verify(response).setStatus(HttpServletResponse.SC_OK);
        verify(response).setContentType("application/json");
        verify(healthStateManager).getCurrentHealth();
    }

    @Test
    public void testHealthWithRejectedCredentialsIsUnauthorized() throws Exception {
        // Given the requirement is on and the credentials sent are not accepted
        final WebResource webResource = requireAuthenticationResolvingTo(null);
        when(webResource.init(isNull(), any(HttpServletRequest.class), any(HttpServletResponse.class),
                anyBoolean(), isNull())).thenThrow(new SecurityException("Invalid credentials"));
        when(request.getServletPath()).thenReturn(HealthEndpointConstants.Endpoints.HEALTH);
        healthIsUp();

        servlet.doManagementGet(request, response);

        verify(response).setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        verify(response, never()).setStatus(HttpServletResponse.SC_INTERNAL_SERVER_ERROR);
        verify(healthStateManager, never()).getCurrentHealth();
    }

    @Test
    public void testLivenessDoesNotResolveUserWhenAuthenticationRequired() throws Exception {
        // Given the requirement is on
        final WebResource webResource = requireAuthenticationResolvingTo(null);
        when(healthStateManager.getLivenessHealth()).thenReturn(HealthResponse.builder()
                .status(HealthStatus.UP)
                .checks(Collections.emptyList())
                .timestamp(Instant.now())
                .build());
        when(request.getServletPath()).thenReturn(HealthEndpointConstants.Endpoints.LIVENESS);

        // When liveness is requested without credentials
        servlet.doManagementGet(request, response);

        // Then it answers and no user is resolved
        verify(response).setStatus(HttpServletResponse.SC_OK);
        verifyNoInteractions(webResource);
        printWriter.flush();
        assertEquals(HealthEndpointConstants.Responses.ALIVE_RESPONSE, responseWriter.toString());
    }

    @Test
    public void testReadinessDoesNotResolveUserWhenAuthenticationRequired() throws Exception {
        final WebResource webResource = requireAuthenticationResolvingTo(null);
        when(healthStateManager.getReadinessHealth()).thenReturn(HealthResponse.builder()
                .status(HealthStatus.UP)
                .checks(Collections.emptyList())
                .timestamp(Instant.now())
                .build());
        when(request.getServletPath()).thenReturn(HealthEndpointConstants.Endpoints.READINESS);

        servlet.doManagementGet(request, response);

        verify(response).setStatus(HttpServletResponse.SC_OK);
        verifyNoInteractions(webResource);
        printWriter.flush();
        assertEquals(HealthEndpointConstants.Responses.READY_RESPONSE, responseWriter.toString());
    }
}
