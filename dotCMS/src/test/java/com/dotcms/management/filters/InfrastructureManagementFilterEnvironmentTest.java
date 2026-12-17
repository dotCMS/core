package com.dotcms.management.filters;

import com.dotcms.UnitTestBase;
import com.dotcms.management.config.InfrastructureConstants;
import com.dotcms.health.config.HealthEndpointConstants;
import com.dotmarketing.util.Config;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import javax.servlet.FilterChain;
import javax.servlet.RequestDispatcher;
import javax.servlet.ServletException;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

import static org.mockito.Mockito.*;

/**
 * Tests where InfrastructureManagementFilter takes the management port from.
 *
 * <p>The filter reads {@code CMS_MANAGEMENT_PORT} the way Tomcat does to bind the management
 * connector in server.xml: the process environment first, then the JVM system properties, then the
 * default port. A missing or unusable value (blank, not a number, outside 1..65535) gives the
 * default port. A value set only in the dotCMS configuration does not move the connector, so the
 * filter does not use it either.</p>
 */
public class InfrastructureManagementFilterEnvironmentTest extends UnitTestBase {

    private static final String PORT_KEY = InfrastructureConstants.Ports.MANAGEMENT_PORT_PROPERTY;

    private final Map<String, String> environment = new HashMap<>();
    private final Map<String, String> systemProperties = new HashMap<>();

    private InfrastructureManagementFilter filter;
    private HttpServletRequest request;
    private HttpServletResponse response;
    private FilterChain chain;
    private RequestDispatcher requestDispatcher;

    @Before
    public void setUp() {
        request = mock(HttpServletRequest.class);
        response = mock(HttpServletResponse.class);
        chain = mock(FilterChain.class);
        requestDispatcher = mock(RequestDispatcher.class);
        environment.clear();
        systemProperties.clear();
        Config.setProperty(PORT_KEY, null);
        filter = new InfrastructureManagementFilter(environment::get, systemProperties::get);
    }

    @After
    public void cleanup() {
        Config.setProperty(PORT_KEY, null);
    }

    /** Sends a request for {@code requestURI} that arrives on a connector listening on {@code localPort}. */
    private void sendOnLocalPort(final String requestURI, final int localPort)
            throws IOException, ServletException {
        when(request.getRequestURI()).thenReturn(requestURI);
        when(request.getLocalPort()).thenReturn(localPort);
        when(request.getRequestDispatcher(requestURI)).thenReturn(requestDispatcher);
        filter.doFilter(request, response, chain);
    }

    /** Asserts the request went to the management servlet. */
    private void assertServed() throws IOException, ServletException {
        verify(requestDispatcher).forward(request, response);
        verify(chain, never()).doFilter(request, response);
        verify(response, never()).sendError(anyInt());
    }

    /** Asserts the request was answered with 404 and reached nothing else. */
    private void assertNotFound() throws IOException, ServletException {
        verify(response).sendError(HttpServletResponse.SC_NOT_FOUND);
        verify(requestDispatcher, never()).forward(request, response);
        verify(chain, never()).doFilter(request, response);
    }

    /**
     * Given CMS_MANAGEMENT_PORT=9090 in the environment, when a request arrives on a connector
     * listening on 9090, then it is forwarded to the management servlet.
     */
    @Test
    public void testUsesEnvironmentVariableFromServerXml() throws IOException, ServletException {
        environment.put(PORT_KEY, "9090");
        sendOnLocalPort(HealthEndpointConstants.Endpoints.LIVENESS, 9090);
        assertServed();
    }

    /**
     * Given CMS_MANAGEMENT_PORT=9090 in the environment, when a request arrives on 8090, then it
     * is answered with 404.
     */
    @Test
    public void testBlocksWhenNotOnEnvironmentConfiguredPort() throws IOException, ServletException {
        environment.put(PORT_KEY, "9090");
        sendOnLocalPort(HealthEndpointConstants.Endpoints.LIVENESS,
                InfrastructureConstants.Ports.DEFAULT_MANAGEMENT_PORT);
        assertNotFound();
    }

    /**
     * Given a CMS_MANAGEMENT_PORT value that is not a number, when a request arrives on the
     * default port, then it is served: the default port applies.
     */
    @Test
    public void testFallsBackToDefaultWhenEnvironmentVariableInvalid() throws IOException, ServletException {
        environment.put(PORT_KEY, "invalid");
        sendOnLocalPort(HealthEndpointConstants.Endpoints.HEALTH,
                InfrastructureConstants.Ports.DEFAULT_MANAGEMENT_PORT);
        assertServed();
    }

    /**
     * Given a blank CMS_MANAGEMENT_PORT, when a request arrives on the default port, then it is
     * served: the default port applies.
     */
    @Test
    public void testFallsBackToDefaultWhenEnvironmentVariableBlank() throws IOException, ServletException {
        environment.put(PORT_KEY, "  ");
        sendOnLocalPort(HealthEndpointConstants.Endpoints.READINESS,
                InfrastructureConstants.Ports.DEFAULT_MANAGEMENT_PORT);
        assertServed();
    }

    /**
     * Given no CMS_MANAGEMENT_PORT anywhere, when a request arrives on the default port, then it
     * is served.
     */
    @Test
    public void testFallsBackToDefaultWhenEnvironmentVariableNotSet() throws IOException, ServletException {
        sendOnLocalPort(HealthEndpointConstants.Endpoints.READINESS,
                InfrastructureConstants.Ports.DEFAULT_MANAGEMENT_PORT);
        assertServed();
    }

    /**
     * Given CMS_MANAGEMENT_PORT=8081 only in the dotCMS configuration, when a request arrives on
     * a connector listening on 8081, then it is answered with 404: that value does not move the
     * management connector.
     */
    @Test
    public void testConfigurationOnlyPortIsNotUsed() throws IOException, ServletException {
        Config.setProperty(PORT_KEY, "8081");
        sendOnLocalPort(HealthEndpointConstants.Endpoints.HEALTH, 8081);
        assertNotFound();
    }

    /**
     * Given CMS_MANAGEMENT_PORT=8081 only in the dotCMS configuration, when a request arrives on
     * the default management port, then it is served.
     */
    @Test
    public void testDefaultPortServedWhenValueOnlyInConfiguration() throws IOException, ServletException {
        Config.setProperty(PORT_KEY, "8081");
        sendOnLocalPort(HealthEndpointConstants.Endpoints.LIVENESS,
                InfrastructureConstants.Ports.DEFAULT_MANAGEMENT_PORT);
        assertServed();
    }

    /**
     * Given CMS_MANAGEMENT_PORT=9001 in the environment and 9002 as a JVM system property, when a
     * request arrives on 9001, then it is served: the environment value is the one Tomcat binds.
     */
    @Test
    public void environmentValueWinsOverSystemProperty() throws IOException, ServletException {
        environment.put(PORT_KEY, "9001");
        systemProperties.put(PORT_KEY, "9002");
        sendOnLocalPort(HealthEndpointConstants.Endpoints.LIVENESS, 9001);
        assertServed();
    }

    /**
     * Given CMS_MANAGEMENT_PORT=9001 in the environment and 9002 as a JVM system property, when a
     * request arrives on 9002, then it is answered with 404.
     */
    @Test
    public void systemPropertyIgnoredWhenEnvironmentSet() throws IOException, ServletException {
        environment.put(PORT_KEY, "9001");
        systemProperties.put(PORT_KEY, "9002");
        sendOnLocalPort(HealthEndpointConstants.Endpoints.LIVENESS, 9002);
        assertNotFound();
    }

    /**
     * Given CMS_MANAGEMENT_PORT=9091 only as a JVM system property, when a request arrives on
     * 9091, then it is served.
     */
    @Test
    public void systemPropertyUsedWhenEnvironmentUnset() throws IOException, ServletException {
        systemProperties.put(PORT_KEY, "9091");
        sendOnLocalPort(HealthEndpointConstants.Endpoints.READINESS, 9091);
        assertServed();
    }

    /**
     * Given CMS_MANAGEMENT_PORT=0, when a request arrives on the default port, then it is served:
     * a value below the port range gives the default.
     */
    @Test
    public void portBelowRangeFallsBackToDefault() throws IOException, ServletException {
        environment.put(PORT_KEY, "0");
        sendOnLocalPort(HealthEndpointConstants.Endpoints.LIVENESS,
                InfrastructureConstants.Ports.DEFAULT_MANAGEMENT_PORT);
        assertServed();
    }

    /**
     * Given CMS_MANAGEMENT_PORT=65536, when a request arrives on the default port, then it is
     * served: a value above the port range gives the default.
     */
    @Test
    public void portAboveRangeFallsBackToDefault() throws IOException, ServletException {
        environment.put(PORT_KEY, "65536");
        sendOnLocalPort(HealthEndpointConstants.Endpoints.LIVENESS,
                InfrastructureConstants.Ports.DEFAULT_MANAGEMENT_PORT);
        assertServed();
    }

    /**
     * Given CMS_MANAGEMENT_PORT=-1, when a request arrives on the default port, then it is served:
     * a negative value gives the default.
     */
    @Test
    public void negativePortFallsBackToDefault() throws IOException, ServletException {
        environment.put(PORT_KEY, "-1");
        sendOnLocalPort(HealthEndpointConstants.Endpoints.LIVENESS,
                InfrastructureConstants.Ports.DEFAULT_MANAGEMENT_PORT);
        assertServed();
    }

    /**
     * Given CMS_MANAGEMENT_PORT=65535, when a request arrives on 65535, then it is served: the
     * highest port number is a valid value.
     */
    @Test
    public void highestValidPortIsUsed() throws IOException, ServletException {
        environment.put(PORT_KEY, "65535");
        sendOnLocalPort(HealthEndpointConstants.Endpoints.LIVENESS, 65535);
        assertServed();
    }
}
