package com.dotcms.management.config;

/**
 * Shared routing and port-validation constants for management endpoints.
 * Services and the management filter share routes. The connector check applies to the whole prefix.
 */
public final class InfrastructureConstants {
    
    private InfrastructureConstants() {
        throw new AssertionError("InfrastructureConstants should not be instantiated");
    }
    
    /**
     * Base path prefix for all management endpoints.
     */
    public static final String MANAGEMENT_PATH_PREFIX = "/dotmgt";

    /** Metrics path suffix, also exposed by the service's endpoint constants. */
    public static final String METRICS_SUFFIX = "/metrics";

    /** Metrics route shared by the filter and the metrics service. */
    public static final String METRICS_PATH = MANAGEMENT_PATH_PREFIX + METRICS_SUFFIX;
    
         /**
      * Port configuration for management access validation.
      * 
      * IMPORTANT: These values must match server.xml configuration:
      * <Connector port="${CMS_MANAGEMENT_PORT:-8090}" ... />
      */
     public static final class Ports {
         private Ports() {}
         
         /** Default management port - must match server.xml default */
         public static final int DEFAULT_MANAGEMENT_PORT = 8090;
         public static final int DEFAULT_APPLICATION_PORT = 8080;
         
         /** Environment variable name used by server.xml - do not change */
         public static final String MANAGEMENT_PORT_PROPERTY = "CMS_MANAGEMENT_PORT";
         
         /** Config property for disabling strict port checking (development/testing) */
         public static final String STRICT_CHECK_PROPERTY = "management.port.strict.check.enabled";
     }
    
    /**
     * HTTP header names once read to decide which port a management request arrived on.
     *
     * @deprecated management access is decided by the connector that accepted the request, and
     *             these headers are no longer read. Kept for code that still references them.
     */
    @Deprecated
    public static final class Headers {
        private Headers() {}

        /** @deprecated no longer read; see {@link Headers}. */
        @Deprecated
        public static final String X_FORWARDED_PORT = "X-Forwarded-Port";

        /** @deprecated no longer read; see {@link Headers}. */
        @Deprecated
        public static final String X_ORIGINAL_PORT = "X-Original-Port";
    }
    
} 