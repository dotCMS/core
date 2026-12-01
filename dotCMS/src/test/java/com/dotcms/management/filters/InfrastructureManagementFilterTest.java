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
        when(request.getLocalPort()).thenReturn(InfrastructureConstants.Ports.DEFAULT_APPLICATION_PORT); // Application connector, not the management one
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

    private static final int MANAGEMENT_PORT = InfrastructureConstants.Ports.DEFAULT_MANAGEMENT_PORT;
    private static final int APPLICATION_PORT = InfrastructureConstants.Ports.DEFAULT_APPLICATION_PORT;

    /**
     * Removes the configuration overrides the tests in this class set, so later tests see the
     * defaults.
     */
    @After
    public void restoreConfig() {
        Config.setProperty(InfrastructureConstants.Ports.STRICT_CHECK_PROPERTY, null);
        Config.setProperty(InfrastructureConstants.Ports.MANAGEMENT_PORT_PROPERTY, null);
    }

    /**
     * Resets the shared mocks and describes a request for {@code uri} accepted by the connector on
     * {@code localPort}, whose server port (as the container reports it) is {@code serverPort}.
     */
    private static void givenRequest(final String uri, final int localPort, final int serverPort)
            throws IOException {
        reset(request, response, chain, writer, requestDispatcher);
        when(response.getWriter()).thenReturn(writer);
        when(request.getRequestURI()).thenReturn(uri);
        when(request.getLocalPort()).thenReturn(localPort);
        when(request.getServerPort()).thenReturn(serverPort);
        when(request.getRequestDispatcher(uri)).thenReturn(requestDispatcher);
    }

    private static void thenForwarded() throws IOException, ServletException {
        verify(requestDispatcher).forward(request, response);
        verify(chain, never()).doFilter(request, response);
        verify(response, never()).sendError(anyInt());
    }

    private static void thenNotFound() throws IOException, ServletException {
        verify(response).sendError(HttpServletResponse.SC_NOT_FOUND);
        verify(requestDispatcher, never()).forward(request, response);
        verify(chain, never()).doFilter(request, response);
    }

    /**
     * Given a request accepted by the application connector whose server port (taken from the Host
     * header on a connector with no proxy port) equals the management port,
     * When the filter handles a management path,
     * Then it answers 404: only the connector that accepted the request decides.
     */
    @Test
    public void testServerPortMatchingManagementPortOnApplicationConnectorIsNotFound()
            throws IOException, ServletException {
        givenRequest(HealthEndpointConstants.Endpoints.HEALTH, APPLICATION_PORT, MANAGEMENT_PORT);

        filter.doFilter(request, response, chain);

        thenNotFound();
    }

    /**
     * Given a request accepted by the management connector whose reported server port differs
     * (a host port mapped onto the container's management port),
     * When the filter handles a management path,
     * Then it is forwarded to the servlet.
     */
    @Test
    public void testManagementConnectorWithMappedServerPortIsForwarded() throws IOException, ServletException {
        givenRequest(HealthEndpointConstants.Endpoints.LIVENESS, MANAGEMENT_PORT, 9090);

        filter.doFilter(request, response, chain);

        thenForwarded();
    }

    /**
     * Given a request on the application connector where every request header holds the
     * management port number,
     * When the filter handles a management path,
     * Then the headers are not used and the answer is 404.
     */
    @Test
    public void testHeadersOnApplicationConnectorAreNotFound() throws IOException, ServletException {
        for (final String endpoint : HealthEndpointConstants.getAllHealthEndpoints()) {
            givenRequest(endpoint, APPLICATION_PORT, APPLICATION_PORT);
            when(request.getHeader(anyString())).thenReturn(String.valueOf(MANAGEMENT_PORT));

            filter.doFilter(request, response, chain);

            thenNotFound();
        }
    }

    /**
     * Given a request accepted by an application connector whose port is above the management
     * port (the HTTPS connector on 8443),
     * When the filter handles a management path,
     * Then it answers 404.
     */
    @Test
    public void testHttpsApplicationConnectorIsNotFound() throws IOException, ServletException {
        givenRequest(HealthEndpointConstants.Endpoints.HEALTH, 8443, 443);

        filter.doFilter(request, response, chain);

        thenNotFound();
    }

    /**
     * Given the management port is configured to a non-default value,
     * Then a request accepted on that port is forwarded even when its server port says otherwise,
     * and one accepted on another port answers 404 even when its server port is the configured one.
     */
    @Test
    public void testConfiguredManagementPortDecides() throws IOException, ServletException {
        final int configuredPort = 9191;
        Config.setProperty(InfrastructureConstants.Ports.MANAGEMENT_PORT_PROPERTY, configuredPort);

        givenRequest(HealthEndpointConstants.Endpoints.LIVENESS, configuredPort, APPLICATION_PORT);
        filter.doFilter(request, response, chain);
        thenForwarded();

        givenRequest(HealthEndpointConstants.Endpoints.LIVENESS, MANAGEMENT_PORT, configuredPort);
        filter.doFilter(request, response, chain);
        thenNotFound();
    }

    /**
     * Given strict port checking is turned off by configuration,
     * Then a request on the application connector is forwarded.
     */
    @Test
    public void testStrictCheckDisabledIsForwarded() throws IOException, ServletException {
        Config.setProperty(InfrastructureConstants.Ports.STRICT_CHECK_PROPERTY, false);
        givenRequest(HealthEndpointConstants.Endpoints.LIVENESS, APPLICATION_PORT, APPLICATION_PORT);

        filter.doFilter(request, response, chain);

        thenForwarded();
    }
}
