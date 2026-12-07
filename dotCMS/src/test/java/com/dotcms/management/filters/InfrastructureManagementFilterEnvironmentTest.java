package com.dotcms.management.filters;

import com.dotcms.UnitTestBase;
import com.dotcms.management.config.InfrastructureConstants;
import com.dotcms.health.config.HealthEndpointConstants;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.EnvironmentVariablesService;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.After;

import javax.servlet.FilterChain;
import javax.servlet.FilterConfig;
import javax.servlet.RequestDispatcher;
import javax.servlet.ServletException;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.PrintWriter;

import static org.mockito.Mockito.*;

/**
 * Tests where InfrastructureManagementFilter takes the management port from.
 *
 * <p>The filter reads {@code CMS_MANAGEMENT_PORT} from the process environment and JVM system
 * properties, the same sources Tomcat uses to bind the management connector in server.xml, and
 * falls back to the default port when the value is missing or unusable. A value set only in the
 * dotCMS configuration does not move the connector, so the filter does not use it either.</p>
 */
public class InfrastructureManagementFilterEnvironmentTest extends UnitTestBase {

    private static final String PORT_KEY = InfrastructureConstants.Ports.MANAGEMENT_PORT_PROPERTY;

    private static InfrastructureManagementFilter filter;
    private static HttpServletRequest request;
    private static HttpServletResponse response;
    private static FilterChain chain;
    private static PrintWriter writer;
    private static FilterConfig filterConfig;
    private static RequestDispatcher requestDispatcher;
    private static String originalEnvironmentValue;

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

        originalEnvironmentValue = EnvironmentVariablesService.getInstance().getenv().get(PORT_KEY);

        // Create filter instance
        filter = new InfrastructureManagementFilter();
        filter.init(filterConfig);
    }

    @AfterClass
    public static void restoreEnvironment() {
        if (originalEnvironmentValue != null) {
            EnvironmentVariablesService.getInstance().put(PORT_KEY, originalEnvironmentValue);
        }
    }

    @Before
    public void clearPortSources() {
        EnvironmentVariablesService.getInstance().getenv().remove(PORT_KEY);
        Config.setProperty(PORT_KEY, null);
        reset(request, response, chain, writer, requestDispatcher);
    }

    @After
    public void cleanup() {
        EnvironmentVariablesService.getInstance().getenv().remove(PORT_KEY);
        Config.setProperty(PORT_KEY, null);
    }

    /**
     * Given CMS_MANAGEMENT_PORT=9090 in the environment, when a request arrives on a connector
     * listening on 9090, then it is forwarded to the management servlet.
     */
    @Test
    public void testUsesEnvironmentVariableFromServerXml() throws IOException, ServletException {
        EnvironmentVariablesService.getInstance().put(PORT_KEY, "9090");

        final String requestURI = HealthEndpointConstants.Endpoints.LIVENESS;
        when(request.getRequestURI()).thenReturn(requestURI);
        when(request.getLocalPort()).thenReturn(9090);
        when(request.getRequestDispatcher(requestURI)).thenReturn(requestDispatcher);

        filter.doFilter(request, response, chain);

        verify(requestDispatcher).forward(request, response);
        verify(chain, never()).doFilter(request, response);
        verify(response, never()).sendError(anyInt());
    }

    /**
     * Given CMS_MANAGEMENT_PORT=9090 in the environment, when a request arrives on 8080, then it
     * is answered with 404.
     */
    @Test
    public void testBlocksWhenNotOnEnvironmentConfiguredPort() throws IOException, ServletException {
        EnvironmentVariablesService.getInstance().put(PORT_KEY, "9090");

        final String requestURI = HealthEndpointConstants.Endpoints.LIVENESS;
        when(request.getRequestURI()).thenReturn(requestURI);
        when(request.getLocalPort()).thenReturn(8080);

        filter.doFilter(request, response, chain);

        verify(response).sendError(HttpServletResponse.SC_NOT_FOUND);
        verify(requestDispatcher, never()).forward(request, response);
        verify(chain, never()).doFilter(request, response);
    }

    /**
     * Given a CMS_MANAGEMENT_PORT value that is not a number, when a request arrives on the
     * default port, then it is served: the default port applies.
     */
    @Test
    public void testFallsBackToDefaultWhenEnvironmentVariableInvalid() throws IOException, ServletException {
        EnvironmentVariablesService.getInstance().put(PORT_KEY, "invalid");

        final String requestURI = HealthEndpointConstants.Endpoints.HEALTH;
        when(request.getRequestURI()).thenReturn(requestURI);
        when(request.getLocalPort()).thenReturn(InfrastructureConstants.Ports.DEFAULT_MANAGEMENT_PORT);
        when(request.getRequestDispatcher(requestURI)).thenReturn(requestDispatcher);

        filter.doFilter(request, response, chain);

        verify(requestDispatcher).forward(request, response);
        verify(chain, never()).doFilter(request, response);
        verify(response, never()).sendError(anyInt());
    }

    /**
     * Given a blank CMS_MANAGEMENT_PORT, when a request arrives on the default port, then it is
     * served: the default port applies.
     */
    @Test
    public void testFallsBackToDefaultWhenEnvironmentVariableBlank() throws IOException, ServletException {
        EnvironmentVariablesService.getInstance().put(PORT_KEY, "  ");

        final String requestURI = HealthEndpointConstants.Endpoints.READINESS;
        when(request.getRequestURI()).thenReturn(requestURI);
        when(request.getLocalPort()).thenReturn(InfrastructureConstants.Ports.DEFAULT_MANAGEMENT_PORT);
        when(request.getRequestDispatcher(requestURI)).thenReturn(requestDispatcher);

        filter.doFilter(request, response, chain);

        verify(requestDispatcher).forward(request, response);
        verify(response, never()).sendError(anyInt());
    }

    /**
     * Given no CMS_MANAGEMENT_PORT anywhere, when a request arrives on the default port, then it
     * is served.
     */
    @Test
    public void testFallsBackToDefaultWhenEnvironmentVariableNotSet() throws IOException, ServletException {
        final String requestURI = HealthEndpointConstants.Endpoints.READINESS;
        when(request.getRequestURI()).thenReturn(requestURI);
        when(request.getLocalPort()).thenReturn(InfrastructureConstants.Ports.DEFAULT_MANAGEMENT_PORT);
        when(request.getRequestDispatcher(requestURI)).thenReturn(requestDispatcher);

        filter.doFilter(request, response, chain);

        verify(requestDispatcher).forward(request, response);
        verify(chain, never()).doFilter(request, response);
        verify(response, never()).sendError(anyInt());
    }

    /**
     * Given CMS_MANAGEMENT_PORT=8081 only in the dotCMS configuration, when a request arrives on
     * a connector listening on 8081, then it is answered with 404: that value does not move the
     * management connector.
     */
    @Test
    public void testConfigurationOnlyPortIsNotUsed() throws IOException, ServletException {
        Config.setProperty(PORT_KEY, "8081");

        final String requestURI = HealthEndpointConstants.Endpoints.HEALTH;
        when(request.getRequestURI()).thenReturn(requestURI);
        when(request.getLocalPort()).thenReturn(8081);
        when(request.getRequestDispatcher(requestURI)).thenReturn(requestDispatcher);

        filter.doFilter(request, response, chain);

        verify(response).sendError(HttpServletResponse.SC_NOT_FOUND);
        verify(requestDispatcher, never()).forward(request, response);
        verify(chain, never()).doFilter(request, response);
    }

    /**
     * Given CMS_MANAGEMENT_PORT=8081 only in the dotCMS configuration, when a request arrives on
     * the default management port, then it is served.
     */
    @Test
    public void testDefaultPortServedWhenValueOnlyInConfiguration() throws IOException, ServletException {
        Config.setProperty(PORT_KEY, "8081");

        final String requestURI = HealthEndpointConstants.Endpoints.LIVENESS;
        when(request.getRequestURI()).thenReturn(requestURI);
        when(request.getLocalPort()).thenReturn(InfrastructureConstants.Ports.DEFAULT_MANAGEMENT_PORT);
        when(request.getRequestDispatcher(requestURI)).thenReturn(requestDispatcher);

        filter.doFilter(request, response, chain);

        verify(requestDispatcher).forward(request, response);
        verify(response, never()).sendError(anyInt());
    }
}
