package com.dotcms.health.checks.cdi;

import com.dotcms.content.index.domain.SearchClusterHealth;
import com.dotcms.health.config.HealthCheckConfig.HealthCheckMode;
import com.dotcms.health.model.HealthStatus;
import com.dotcms.health.util.HealthCheckBase;
import com.dotcms.observability.ObservabilityFeature;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.util.Logger;

import javax.enterprise.context.ApplicationScoped;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Reports Search availability without failing readiness or liveness.
 */
@ApplicationScoped
public class ElasticsearchHealthCheck extends HealthCheckBase {

    /**
     * The cluster health summary fetched by the current run, handed from {@link #performCheck()}
     * to {@link #buildStructuredData} on the same thread, so the data describes the answer the
     * check was judged on without asking the cluster a second time.
     */
    private static final ThreadLocal<SearchClusterHealth> CURRENT_SUMMARY = new ThreadLocal<>();
    
    @Override
    protected CheckResult performCheck() throws Exception {
        // Skip expensive Elasticsearch operations during shutdown
        if (isShutdownInProgress()) {
            Logger.debug(this, "Skipping Elasticsearch connectivity test during shutdown");
            return new CheckResult(false, 0L, "Elasticsearch health check skipped during shutdown to avoid network calls while search services are shutting down");
        }
        
        // Use the utility method for consistent timing and error handling
        return measureExecution(() -> {
            // Test actual Elasticsearch connectivity
            boolean isHealthy = testElasticsearchConnectivity();
            
            if (isHealthy) {
                return "Elasticsearch API available";
            } else {
                throw new Exception("Elasticsearch API not available");
            }
        });
    }
    
    /**
     * Checks the active search backend without collecting stats from every node, and keeps the
     * summary for the structured data.
     *
     * @return true when the cluster answered without timing out
     */
    private boolean testElasticsearchConnectivity() {
        try {
            final var indexAPI = APILocator.getESIndexAPI();
            if (indexAPI == null) {
                return false;
            }

            final SearchClusterHealth health = indexAPI.getClusterHealthSummary();
            if (ObservabilityFeature.isEnabled()) {
                CURRENT_SUMMARY.set(health);
            }
            return health != null && !health.timedOut();
            
        } catch (Exception e) {
            // Any exception means Elasticsearch is not responding properly
            Logger.debug(this, () -> "Elasticsearch cluster health check failed: " + e.getMessage());
            return false;
        }
    }
    
    @Override
    public String getName() {
        return "elasticsearch";
    }
    
    /**
     * Keeps Search failures visible without draining pods. An explicit disable still skips the check.
     */
    @Override
    protected HealthCheckMode getMode() {
        return super.getMode() == HealthCheckMode.DISABLED
                ? HealthCheckMode.DISABLED
                : HealthCheckMode.MONITOR_MODE;
    }
    
    @Override
    public int getOrder() {
        return 40; // Medium priority - search dependency
    }
    
    /**
     * NOT safe for liveness - search issues should not trigger restarts
     */
    @Override
    public boolean isLivenessCheck() {
        return false;
    }
    
    /**
     * Reports Search degradation on readiness without failing the probe.
     */
    @Override
    public boolean isReadinessCheck() {
        HealthCheckMode mode = getMode();
        return mode != HealthCheckMode.DISABLED;
    }
    
    @Override
    public String getDescription() {
        return "Verifies Elasticsearch API availability and connectivity";
    }
    
    /**
     * Builds the check's data: whether the API answered, the response time, the time limit, and,
     * when the cluster answered, its status in upper case ({@code clusterStatus}, for example
     * {@code GREEN}), the {@code engine} that answered and whether the health request
     * {@code timedOut}. The observability portlet reads these instead of asking the cluster again.
     * While the Observability feature is off, which is the default, those three are not added.
     */
    @Override
    protected Map<String, Object> buildStructuredData(CheckResult result, HealthStatus originalStatus, 
                                                      HealthStatus finalStatus, HealthCheckMode mode) {
        final SearchClusterHealth summary = CURRENT_SUMMARY.get();
        CURRENT_SUMMARY.remove();
        Map<String, Object> data = new HashMap<>();
        
        // Include API availability status
        data.put("apiAvailable", originalStatus == HealthStatus.UP);

        if (summary != null) {
            if (summary.status() != null) {
                data.put("clusterStatus", summary.status().toUpperCase(Locale.ROOT));
            }
            if (summary.engine() != null) {
                data.put("engine", summary.engine().name());
            }
            data.put("timedOut", summary.timedOut());
        }
        
        // Include response timing since it's relevant for performance monitoring
        if (result.durationMs > 0) {
            data.put("responseTimeMs", result.durationMs);
        }
        
        // Include timeout configuration for monitoring
        int timeoutMs = getTimeoutMs();
        data.put("timeoutMs", timeoutMs);
        
        // Include error type for Elasticsearch-related failures
        if (result.error != null) {
            data.put("errorType", "elasticsearch_connectivity");
        }
        
        return data;
    }
}
