package com.dotcms.management.filters;

import com.dotcms.UnitTestBase;
import com.dotcms.management.config.InfrastructureConstants;
import com.dotcms.health.config.HealthEndpointConstants;
import com.dotmarketing.util.Config;
import org.junit.After;
import org.junit.BeforeClass;
import org.junit.Test;

import javax.servlet.FilterChain;
import javax.servlet.FilterConfig;
import javax.servlet.RequestDispatcher;
import javax.servlet.ServletException;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.PrintWriter;

import static org.mockito.Mockito.*;

public class InfrastructureManagementFilterTest extends UnitTestBase {

    private static InfrastructureManagementFilter filter;
    private static HttpServletRequest request;
    private static HttpServletResponse response;
    private static FilterChain chain;
    private static PrintWriter writer;
    private static FilterConfig filterConfig;
    private static RequestDispatcher requestDispatcher;

    @BeforeClass
    public static void setup() throws Exception {
        // Mock servlet components
        request = mock(HttpServletRequest.class);
        response = mock(HttpServletResponse.class);
        chain = mock(FilterChain.class);
        writer = mock(PrintWriter.class);
        filterConfig = mock(FilterConfig.class);
        requestDispatcher = mock(RequestDispatcher.class);
        
        when(response.getWriter()).thenReturn(writer);
        
        // Create filter instance - simplified without CDI
        filter = new InfrastructureManagementFilter();
        filter.init(filterConfig);
    }

    @Test
    public void testManagementEndpointOnCorrectPort() throws IOException, ServletException {
        // Reset mocks for this test
        reset(request, response, chain, writer, requestDispatcher);
        when(response.getWriter()).thenReturn(writer);
        
        // Setup - management endpoint on correct port
        String requestURI = HealthEndpointConstants.Endpoints.LIVENESS;
        when(request.getRequestURI()).thenReturn(requestURI);
        when(request.getLocalPort()).thenReturn(InfrastructureConstants.Ports.DEFAULT_MANAGEMENT_PORT);
        when(request.getRequestDispatcher(requestURI)).thenReturn(requestDispatcher);

        // Execute
        filter.doFilter(request, response, chain);

        // Verify request is forwarded directly to servlet (bypassing chain)
        verify(requestDispatcher).forward(request, response);
        verify(chain, never()).doFilter(request, response);
        verify(response, never()).sendError(anyInt());
    }

    @Test
    public void testManagementEndpointBlockedOnWrongPort() throws IOException, ServletException {
        // Reset mocks for this test
        reset(request, response, chain, writer);
        when(response.getWriter()).thenReturn(writer);
        
        // Setup - management endpoint on wrong port
        String requestURI = HealthEndpointConstants.Endpoints.LIVENESS;
        when(request.getRequestURI()).thenReturn(requestURI);
        when(request.getLocalPort()).thenReturn(InfrastructureConstants.Ports.DEFAULT_APPLICATION_PORT); // Application port, not management port
        when(request.getHeader(InfrastructureConstants.Headers.X_FORWARDED_PORT)).thenReturn(null); // No proxy headers

        // Execute
        filter.doFilter(request, response, chain);

        // Verify request is blocked with 404 error
        verify(response).sendError(HttpServletResponse.SC_NOT_FOUND);
        verify(chain, never()).doFilter(request, response);
    }

    /**
     * The container dispatches /x/%2e%2e/dotmgt/livez to /dotmgt/livez, so the port check must
     * apply even though the raw URI does not start with /dotmgt.
     */
    @Test
    public void testManagementEndpointBlockedOnWrongPortWhenRawUriDiffers() throws IOException, ServletException {
        reset(request, response, chain, writer);
        when(response.getWriter()).thenReturn(writer);

        when(request.getRequestURI()).thenReturn("/x/%2e%2e" + HealthEndpointConstants.Endpoints.LIVENESS);
        when(request.getServletPath()).thenReturn(HealthEndpointConstants.Endpoints.LIVENESS);
        when(request.getLocalPort()).thenReturn(InfrastructureConstants.Ports.DEFAULT_APPLICATION_PORT);
        when(request.getHeader(InfrastructureConstants.Headers.X_FORWARDED_PORT)).thenReturn(null);

        filter.doFilter(request, response, chain);

        verify(response).sendError(HttpServletResponse.SC_NOT_FOUND);
        verify(chain, never()).doFilter(request, response);
    }

    /**
     * A request accepted by the application connector stays refused when it carries
     * {@code X-Forwarded-Port} naming the management port: request headers do not decide which
     * connector accepted it.
     */
    @Test
    public void testForwardedPortHeaderDoesNotOpenManagementEndpointOnApplicationConnector()
            throws IOException, ServletException {
        reset(request, response, chain, writer, requestDispatcher);
        when(response.getWriter()).thenReturn(writer);

        final String requestURI = HealthEndpointConstants.Endpoints.HEALTH;
        when(request.getRequestURI()).thenReturn(requestURI);
        when(request.getLocalPort()).thenReturn(InfrastructureConstants.Ports.DEFAULT_APPLICATION_PORT);
        when(request.getHeader(InfrastructureConstants.Headers.X_FORWARDED_PORT))
                .thenReturn(String.valueOf(InfrastructureConstants.Ports.DEFAULT_MANAGEMENT_PORT));
        when(request.getRequestDispatcher(requestURI)).thenReturn(requestDispatcher);

        filter.doFilter(request, response, chain);

        verify(response).sendError(HttpServletResponse.SC_NOT_FOUND);
        verify(requestDispatcher, never()).forward(request, response);
        verify(chain, never()).doFilter(request, response);
    }

    /**
     * Same as above with {@code X-Original-Port}.
     */
    @Test
    public void testOriginalPortHeaderDoesNotOpenManagementEndpointOnApplicationConnector()
            throws IOException, ServletException {
        reset(request, response, chain, writer, requestDispatcher);
        when(response.getWriter()).thenReturn(writer);

        final String requestURI = HealthEndpointConstants.Endpoints.LIVENESS;
        when(request.getRequestURI()).thenReturn(requestURI);
        when(request.getLocalPort()).thenReturn(InfrastructureConstants.Ports.DEFAULT_APPLICATION_PORT);
        when(request.getHeader(InfrastructureConstants.Headers.X_ORIGINAL_PORT))
                .thenReturn(String.valueOf(InfrastructureConstants.Ports.DEFAULT_MANAGEMENT_PORT));
        when(request.getRequestDispatcher(requestURI)).thenReturn(requestDispatcher);

        filter.doFilter(request, response, chain);

        verify(response).sendError(HttpServletResponse.SC_NOT_FOUND);
        verify(requestDispatcher, never()).forward(request, response);
        verify(chain, never()).doFilter(request, response);
    }

    /**
     * {@code getServerPort()} can report the management port for a request the application
     * connector accepted (a proxy valve rewriting it, or a connector's {@code proxyPort}). Only
     * the accepting connector's own port counts.
     */
    @Test
    public void testReportedServerPortDoesNotOpenManagementEndpointOnApplicationConnector()
            throws IOException, ServletException {
        reset(request, response, chain, writer, requestDispatcher);
        when(response.getWriter()).thenReturn(writer);

        final String requestURI = HealthEndpointConstants.Endpoints.READINESS;
        when(request.getRequestURI()).thenReturn(requestURI);
        when(request.getLocalPort()).thenReturn(InfrastructureConstants.Ports.DEFAULT_APPLICATION_PORT);
        when(request.getServerPort()).thenReturn(InfrastructureConstants.Ports.DEFAULT_MANAGEMENT_PORT);
        when(request.getRequestDispatcher(requestURI)).thenReturn(requestDispatcher);

        filter.doFilter(request, response, chain);

        verify(response).sendError(HttpServletResponse.SC_NOT_FOUND);
        verify(requestDispatcher, never()).forward(request, response);
        verify(chain, never()).doFilter(request, response);
    }

    /**
     * A request the management connector accepted is served whatever port the client or a proxy
     * reports in the request.
     */
    @Test
    public void testManagementConnectorServesRequestWhateverPortIsReported()
            throws IOException, ServletException {
        reset(request, response, chain, writer, requestDispatcher);
        when(response.getWriter()).thenReturn(writer);

        final String requestURI = HealthEndpointConstants.Endpoints.LIVENESS;
        final String applicationPort = String.valueOf(InfrastructureConstants.Ports.DEFAULT_APPLICATION_PORT);
        when(request.getRequestURI()).thenReturn(requestURI);
        when(request.getLocalPort()).thenReturn(InfrastructureConstants.Ports.DEFAULT_MANAGEMENT_PORT);
        when(request.getServerPort()).thenReturn(InfrastructureConstants.Ports.DEFAULT_APPLICATION_PORT);
        when(request.getHeader(InfrastructureConstants.Headers.X_FORWARDED_PORT)).thenReturn(applicationPort);
        when(request.getHeader(InfrastructureConstants.Headers.X_ORIGINAL_PORT)).thenReturn(applicationPort);
        when(request.getRequestDispatcher(requestURI)).thenReturn(requestDispatcher);

        filter.doFilter(request, response, chain);

        verify(requestDispatcher).forward(request, response);
        verify(chain, never()).doFilter(request, response);
        verify(response, never()).sendError(anyInt());
    }

    /**
     * With strict checking switched off by configuration, a management request on the
     * application connector is served.
     */
    @Test
    public void testStrictCheckDisabledServesRequestOnApplicationConnector()
            throws IOException, ServletException {
        reset(request, response, chain, writer, requestDispatcher);
        when(response.getWriter()).thenReturn(writer);
        Config.setProperty(InfrastructureConstants.Ports.STRICT_CHECK_PROPERTY, false);

        final String requestURI = HealthEndpointConstants.Endpoints.LIVENESS;
        when(request.getRequestURI()).thenReturn(requestURI);
        when(request.getLocalPort()).thenReturn(InfrastructureConstants.Ports.DEFAULT_APPLICATION_PORT);
        when(request.getRequestDispatcher(requestURI)).thenReturn(requestDispatcher);

        filter.doFilter(request, response, chain);

        verify(requestDispatcher).forward(request, response);
        verify(chain, never()).doFilter(request, response);
        verify(response, never()).sendError(anyInt());
    }

    /**
     * Restores the strict-check property a test may have switched off.
     */
    @After
    public void restoreStrictCheck() {
        Config.setProperty(InfrastructureConstants.Ports.STRICT_CHECK_PROPERTY, null);
    }

    @Test
    public void testRegularEndpointContinuesChain() throws IOException, ServletException {
        // Reset mocks for this test
        reset(request, response, chain, writer);
        when(response.getWriter()).thenReturn(writer);
        
        // Setup - regular application endpoint (not /dotmgt)
        String requestURI = "/api/v1/content";
        when(request.getRequestURI()).thenReturn(requestURI);

        // Execute
        filter.doFilter(request, response, chain);

        // Verify chain continues for non-management requests
        verify(chain).doFilter(request, response);
        verify(response, never()).setStatus(HttpServletResponse.SC_NOT_FOUND);
    }

    @Test
    public void testAllManagementEndpoints() throws IOException, ServletException {
        // Test all health endpoints (health service is aware of infrastructure)
        for (String endpoint : HealthEndpointConstants.getAllHealthEndpoints()) {
            // Reset mocks for each test
            reset(request, response, chain, writer, requestDispatcher);
            when(response.getWriter()).thenReturn(writer);
            
            // Setup - management endpoint on correct port
            when(request.getRequestURI()).thenReturn(endpoint);
            when(request.getLocalPort()).thenReturn(InfrastructureConstants.Ports.DEFAULT_MANAGEMENT_PORT);
            when(request.getRequestDispatcher(endpoint)).thenReturn(requestDispatcher);

            // Execute
            filter.doFilter(request, response, chain);

            // Verify request is forwarded directly to servlet
            verify(requestDispatcher).forward(request, response);
            verify(chain, never()).doFilter(request, response);
            verify(response, never()).sendError(anyInt());
        }
    }
} 