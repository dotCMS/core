package com.dotcms.management.filters;

import com.dotcms.management.config.InfrastructureConstants;
import com.dotcms.util.HttpRequestDataUtil;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.Logger;

import javax.servlet.*;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.function.UnaryOperator;

/**
 * Generic infrastructure management filter for any management endpoints.
 * 
 * This filter is SERVICE-AGNOSTIC and only handles:
 * 1. Port validation for requests under the management prefix
 * 2. Access control based on management port vs application port
 * 3. Forwarding valid requests to servlet mappings
 * 
 * DECOUPLING PRINCIPLE:
 * - This filter knows ONLY about the management path prefix (/dotmgt)
 * - This filter does NOT know about specific services (health, metrics, etc.)
 * - Specific services define their own endpoints under the shared prefix
 * - Servlet mappings handle routing to appropriate service servlets
 * 
 * This enables multiple management services without filter changes.
 */
public class InfrastructureManagementFilter implements Filter {

    /** The last unusable management port value warned about, so the warning is not repeated per request. */
    private volatile String lastInvalidPortValue;

    /** Looks a name up in the process environment. */
    private final UnaryOperator<String> environmentLookup;

    /** Looks a name up in the JVM system properties. */
    private final UnaryOperator<String> systemPropertyLookup;

    /**
     * Creates the filter as the container does, reading the process environment and the JVM
     * system properties.
     *
     * <p>These two lookups read {@link System#getenv(String)} and
     * {@link System#getProperty(String)} directly, a deliberate exception to reading settings
     * through {@link Config}. The filter must use the value Tomcat binds the management connector
     * to, and Tomcat reads only these two sources, the environment first. {@link Config} also
     * reads the dotCMS configuration, and
     * {@link com.dotmarketing.util.EnvironmentVariablesService} lets system properties override the
     * environment, so either could name a different port than the connector's. Only
     * {@code CMS_MANAGEMENT_PORT} is read this way (see {@link #getManagementPortFromEnvironment()}).</p>
     */
    public InfrastructureManagementFilter() {
        this(System::getenv, System::getProperty);
    }

    /**
     * Creates the filter with the given sources for the management port setting, so tests can
     * supply their own values.
     *
     * @param environmentLookup    returns a process environment value by name, or {@code null}
     * @param systemPropertyLookup returns a JVM system property by name, or {@code null}
     */
    InfrastructureManagementFilter(final UnaryOperator<String> environmentLookup,
                                   final UnaryOperator<String> systemPropertyLookup) {
        this.environmentLookup = environmentLookup;
        this.systemPropertyLookup = systemPropertyLookup;
    }

    @Override
    public void init(FilterConfig filterConfig) throws ServletException {
        Logger.info(this, "InfrastructureManagementFilter initialized");
    }

    /**
     * Sends management requests (those the container dispatches under {@code /dotmgt}) straight
     * to their servlet when they arrive on the management port, and refuses them otherwise. The
     * decision uses the dispatched path, not the raw request URI.
     */
    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {

        HttpServletRequest httpRequest = (HttpServletRequest) request;
        HttpServletResponse httpResponse = (HttpServletResponse) response;
        String requestURI = HttpRequestDataUtil.getDispatchPath(httpRequest);

        // Only process management requests - let everything else pass through
        if (requestURI != null && requestURI.startsWith(InfrastructureConstants.MANAGEMENT_PATH_PREFIX)) {
            Logger.debug(this, () -> "Management endpoint detected: " + requestURI);
            
            if (isManagementAccessAuthorized(httpRequest)) {
                Logger.debug(this, "Port validation passed - forwarding directly to servlet (bypassing remaining filters)");
                // CRITICAL: Forward directly to servlet, bypassing all remaining expensive filters
                // This prevents database hangs, CDI delays, and other expensive processing
                forwardToManagementServlet(httpRequest, httpResponse);
            } else {
                Logger.debug(this, "Port validation failed - blocking access");
                sendManagementAccessDenied(httpResponse);
            }
            return; // Management endpoints handled (either forwarded or blocked)
        }

        // Continue with normal filter chain for all non-management requests
        chain.doFilter(request, response);
    }

    /**
     * Decides whether a management request may be served. It may when the connector that
     * accepted the connection listens on the management port ({@code CMS_MANAGEMENT_PORT}, the
     * same value server.xml uses), or when {@code management.port.strict.check.enabled} is false.
     *
     * <p>The decision uses {@link HttpServletRequest#getLocalPort()}, the port of the accepting
     * connector. Request headers such as {@code X-Forwarded-Port} play no part, and neither does
     * {@link HttpServletRequest#getServerPort()}, which reflects a connector's {@code proxyPort}
     * or a value the remote IP valve sets from the request. A proxy that should reach these
     * endpoints must forward to the management connector itself.</p>
     *
     * @param request the incoming request
     * @return {@code true} when the request may be forwarded to the management servlet
     */
    private boolean isManagementAccessAuthorized(final HttpServletRequest request) {
        if (request.getLocalPort() == getManagementPortFromEnvironment()) {
            return true;
        }

        // Check if management port enforcement is disabled (for development/testing)
        final boolean strictChecking = Config.getBooleanProperty(
                InfrastructureConstants.Ports.STRICT_CHECK_PROPERTY, true);
        if (!strictChecking) {
            Logger.debug(this, "Management port strict checking disabled - allowing access");
            return true;
        }

        return false;
    }

    /**
     * Returns the management port, read the way Tomcat reads it to bind the management connector
     * in server.xml ({@code port="${CMS_MANAGEMENT_PORT:-8090}"}): the {@code CMS_MANAGEMENT_PORT}
     * environment variable, otherwise the {@code CMS_MANAGEMENT_PORT} JVM system property,
     * otherwise the default 8090. setenv.sh registers Tomcat's environment property source, which
     * Tomcat consults before the system properties, so the environment wins when both are set.
     * A blank value, one that is not a number or one outside 1..65535 also gives the default,
     * with a warning logged once per value.
     *
     * <p>The two sources are read directly, not through {@link Config} or
     * {@link com.dotmarketing.util.EnvironmentVariablesService}: the dotCMS configuration (properties
     * files, {@code DOT_}-prefixed variables) does not move the connector, and
     * {@code EnvironmentVariablesService} lets system properties override the environment, the
     * opposite of Tomcat's order. Either would let the filter and the connector disagree on the
     * port.</p>
     *
     * @return the port the management connector listens on
     */
    private int getManagementPortFromEnvironment() {
        final String name = InfrastructureConstants.Ports.MANAGEMENT_PORT_PROPERTY;
        final String environmentValue = environmentLookup.apply(name);
        final String value = environmentValue != null ? environmentValue : systemPropertyLookup.apply(name);
        if (value == null || value.isBlank()) {
            return InfrastructureConstants.Ports.DEFAULT_MANAGEMENT_PORT;
        }
        try {
            final int port = Integer.parseInt(value.trim());
            if (port >= 1 && port <= 65535) {
                return port;
            }
        } catch (final NumberFormatException e) {
            // handled below, like an out-of-range value
        }
        if (!value.equals(lastInvalidPortValue)) {
            lastInvalidPortValue = value;
            Logger.warn(this, "CMS_MANAGEMENT_PORT is not a valid port number, using default: "
                    + InfrastructureConstants.Ports.DEFAULT_MANAGEMENT_PORT);
        }
        return InfrastructureConstants.Ports.DEFAULT_MANAGEMENT_PORT;
    }

    /**
     * Forward management requests directly to the appropriate servlet, bypassing all remaining filters.
     * This is CRITICAL for preventing hangs when external dependencies (database, etc.) are unavailable.
     */
    private void forwardToManagementServlet(HttpServletRequest request, HttpServletResponse response) 
            throws ServletException, IOException {
        
        String requestURI = HttpRequestDataUtil.getDispatchPath(request);
        String servletPath;
        
        // Determine the correct servlet path based on the management endpoint
        if (requestURI.startsWith("/dotmgt/livez") || 
            requestURI.startsWith("/dotmgt/readyz") || 
            requestURI.startsWith("/dotmgt/health")) {
            // Health endpoints → HealthProbeServlet
            servletPath = requestURI; // Direct mapping
        } else if (requestURI.startsWith(InfrastructureConstants.METRICS_PATH)) {
            // Metrics endpoints → ManagementMetricsServlet  
            servletPath = requestURI; // Direct mapping
        } else {
            // Unknown management endpoint - return 404
            Logger.warn(this, "Unknown management endpoint: " + requestURI);
            response.sendError(HttpServletResponse.SC_NOT_FOUND, 
                "Management endpoint not found: " + requestURI);
            return;
        }
        
        // Forward directly to the servlet, bypassing remaining filter chain
        try {
            Logger.debug(this, () -> "Forwarding " + requestURI + " directly to servlet at " + servletPath);
            request.getRequestDispatcher(servletPath).forward(request, response);
        } catch (Exception e) {
            Logger.error(this, "Failed to forward management request to servlet: " + e.getMessage(), e);
            response.sendError(HttpServletResponse.SC_INTERNAL_SERVER_ERROR, 
                "Failed to process management request");
        }
    }

    /**
     * Sends a 404 response for unauthorized management endpoint access.
     * Returns a generic 404 to avoid information disclosure about the existence
     * of management endpoints or system architecture details.
     */
    private void sendManagementAccessDenied(HttpServletResponse response) throws IOException {
        response.sendError(HttpServletResponse.SC_NOT_FOUND);
    }

    @Override
    public void destroy() {
        Logger.info(this, "InfrastructureManagementFilter destroyed");
        // CDI handles cleanup automatically
    }
} 