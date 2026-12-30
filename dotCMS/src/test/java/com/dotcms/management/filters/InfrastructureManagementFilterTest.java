package com.dotcms.management.filters;

import com.dotcms.UnitTestBase;
import com.dotcms.management.config.InfrastructureConstants;
import com.dotcms.health.config.HealthEndpointConstants;
import com.dotmarketing.util.Config;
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

        filter.doFilter(request, response, chain);

        verify(response).sendError(HttpServletResponse.SC_NOT_FOUND);
        verify(chain, never()).doFilter(request, response);
    }

    /**
     * A request accepted by the application connector is refused even when it carries an
     * X-Forwarded-Port header naming the management port: only the accepting connector counts.
     */
    @Test
    public void forwardedPortHeaderOnApplicationConnectorIsRefused() throws IOException, ServletException {
        assertRefusedOnApplicationConnectorWithHeader("X-Forwarded-Port");
    }

    /**
     * A request accepted by the application connector is refused even when it carries an
     * X-Original-Port header naming the management port.
     */
    @Test
    public void originalPortHeaderOnApplicationConnectorIsRefused() throws IOException, ServletException {
        assertRefusedOnApplicationConnectorWithHeader("X-Original-Port");
    }

    /**
     * The server port can be reported differently from the connector's own port (a proxy port,
     * or a value the remote IP valve takes from the request). A request accepted by the
     * application connector is refused even when its server port equals the management port.
     */
    @Test
    public void serverPortMatchingManagementPortOnApplicationConnectorIsRefused()
            throws IOException, ServletException {
        reset(request, response, chain, writer, requestDispatcher);
        when(response.getWriter()).thenReturn(writer);

        final String requestURI = HealthEndpointConstants.Endpoints.LIVENESS;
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
     * A request accepted by the management connector is served even when the connector reports a
     * different proxy port as its server port.
     */
    @Test
    public void managementConnectorWithDifferentProxyPortIsServed() throws IOException, ServletException {
        reset(request, response, chain, writer, requestDispatcher);
        when(response.getWriter()).thenReturn(writer);

        final String requestURI = HealthEndpointConstants.Endpoints.READINESS;
        when(request.getRequestURI()).thenReturn(requestURI);
        when(request.getLocalPort()).thenReturn(InfrastructureConstants.Ports.DEFAULT_MANAGEMENT_PORT);
        when(request.getServerPort()).thenReturn(80);
        when(request.getRequestDispatcher(requestURI)).thenReturn(requestDispatcher);

        filter.doFilter(request, response, chain);

        verify(requestDispatcher).forward(request, response);
        verify(chain, never()).doFilter(request, response);
        verify(response, never()).sendError(anyInt());
    }

    /**
     * With the strict port check turned off, management requests are served on any connector.
     */
    @Test
    public void strictCheckDisabledServesOnAnyConnector() throws IOException, ServletException {
        reset(request, response, chain, writer, requestDispatcher);
        when(response.getWriter()).thenReturn(writer);

        final String requestURI = HealthEndpointConstants.Endpoints.LIVENESS;
        when(request.getRequestURI()).thenReturn(requestURI);
        when(request.getLocalPort()).thenReturn(InfrastructureConstants.Ports.DEFAULT_APPLICATION_PORT);
        when(request.getRequestDispatcher(requestURI)).thenReturn(requestDispatcher);

        Config.setProperty(InfrastructureConstants.Ports.STRICT_CHECK_PROPERTY, false);
        try {
            filter.doFilter(request, response, chain);
        } finally {
            Config.setProperty(InfrastructureConstants.Ports.STRICT_CHECK_PROPERTY, null);
        }

        verify(requestDispatcher).forward(request, response);
        verify(response, never()).sendError(anyInt());
    }

    /**
     * Sends a management request accepted by the application connector, carrying the given header
     * set to the management port, and checks that it is refused with a 404 and never forwarded.
     *
     * @param headerName the request header set to the management port
     */
    private void assertRefusedOnApplicationConnectorWithHeader(final String headerName)
            throws IOException, ServletException {
        reset(request, response, chain, writer, requestDispatcher);
        when(response.getWriter()).thenReturn(writer);

        final String requestURI = HealthEndpointConstants.Endpoints.HEALTH;
        when(request.getRequestURI()).thenReturn(requestURI);
        when(request.getLocalPort()).thenReturn(InfrastructureConstants.Ports.DEFAULT_APPLICATION_PORT);
        when(request.getServerPort()).thenReturn(InfrastructureConstants.Ports.DEFAULT_APPLICATION_PORT);
        when(request.getHeader(headerName))
                .thenReturn(String.valueOf(InfrastructureConstants.Ports.DEFAULT_MANAGEMENT_PORT));
        when(request.getRequestDispatcher(requestURI)).thenReturn(requestDispatcher);

        filter.doFilter(request, response, chain);

        verify(response).sendError(HttpServletResponse.SC_NOT_FOUND);
        verify(requestDispatcher, never()).forward(request, response);
        verify(chain, never()).doFilter(request, response);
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