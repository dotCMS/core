# Health Monitoring System

## Health Check Endpoints

These are served by `HealthProbeServlet` on the separate **management port** (default `8090`,
see `management.port` in `parent/pom.xml`), not the main application port — see
`com.dotcms.health.config.HealthEndpointConstants`.

### Kubernetes Probes (Public)
```bash
# Liveness probe - minimal text response
curl http://localhost:8090/dotmgt/livez

# Readiness probe - minimal text response  
curl http://localhost:8090/dotmgt/readyz
```

### Detailed Health API (Authenticated)
```bash
# Comprehensive health information (requires authentication)
curl -H "Authorization: Basic $(echo -n 'admin@dotcms.com:admin' | base64)" \
  http://localhost:8090/dotmgt/health
```

## Health Check Implementation

### Creating Custom Health Checks
`HealthStatus` has four values — `UP`, `DOWN`, plus `DEGRADED` (functional but impaired;
doesn't fail liveness/readiness probes) and `UNKNOWN` (not yet determined). The example
below only uses `UP`/`DOWN` for simplicity.
```java
@ApplicationScoped
public class MyCustomHealthCheck implements HealthCheck {
    
    @Override
    public String getName() {
        return "my-custom-check";
    }
    
    @Override
    public HealthCheckResult check() {
        try {
            // Perform health check logic
            boolean isHealthy = performHealthCheck();
            
            if (isHealthy) {
                return HealthCheckResult.builder()
                    .name(getName())
                    .status(HealthStatus.UP)
                    .message("Service is running normally")
                    .build();
            } else {
                return HealthCheckResult.builder()
                    .name(getName())
                    .status(HealthStatus.DOWN)
                    .message("Service is experiencing issues")
                    .build();
            }
            
        } catch (Exception e) {
            return HealthCheckResult.builder()
                .name(getName())
                .status(HealthStatus.DOWN)
                .message("Health check failed: " + e.getMessage())
                .build();
        }
    }
    
    private boolean performHealthCheck() {
        // Implement specific health check logic
        return true;
    }
}
```

### Health Check Registration
A health check marked `@ApplicationScoped` (like the example above) is discovered and
registered automatically by `HealthCheckRegistry` via CDI — no manual registration
step is needed for the common case. Multiple related checks can also be grouped
behind a `HealthCheckProvider` bean, which the registry discovers the same way.

For dynamic/conditional registration, inject `HealthCheckRegistry` directly:
```java
@Inject
private HealthCheckRegistry healthCheckRegistry;

public void registerDynamicCheck(HealthCheck check) {
    healthCheckRegistry.registerHealthCheck(check);
}
```

## Configuration

### Health Check Properties
Per-check settings follow the convention `health.check.{check-name}.{property}`
(see `HealthCheckBase`'s Javadoc) — there's no `health.checks.*.enabled` flag; setting
a check's `mode` to `DISABLED` is how you turn one off.
```properties
# Global settings (see HealthCheckConfig.java)
health.include.system-details=true
health.check.interval-seconds=30

# Per-check settings (health.check.{check-name}.{property})
health.check.database.mode=PRODUCTION
health.check.database.timeout.seconds=2
health.check.elasticsearch.mode=MONITOR_MODE
```

### Environment Variables
```bash
# Health check configuration via environment variables
DOT_HEALTH_INCLUDE_SYSTEM_DETAILS=true
DOT_HEALTH_CHECK_DATABASE_MODE=PRODUCTION
DOT_HEALTH_CHECK_DATABASE_TIMEOUT_SECONDS=2
```

## Dynamic Log Level Management

### Changing Log Levels on Running Server
```bash
# Change log level for specific class
curl -X PUT \
  -H "Content-Type: application/json" \
  -H "Authorization: Basic $(echo -n 'admin@dotcms.com:admin' | base64)" \
  -d '{"name": "com.dotcms.health.servlet.HealthProbeServlet", "level": "DEBUG"}' \
  "http://localhost:8080/api/v1/logger"

# Change multiple loggers (comma-separated)
curl -X PUT \
  -H "Content-Type: application/json" \
  -H "Authorization: Basic $(echo -n 'admin@dotcms.com:admin' | base64)" \
  -d '{"name": "com.dotcms.health,com.dotmarketing.util", "level": "INFO"}' \
  "http://localhost:8080/api/v1/logger"

# Get current logger levels
curl -H "Authorization: Basic $(echo -n 'admin@dotcms.com:admin' | base64)" \
  "http://localhost:8080/api/v1/logger/com.dotcms.health.servlet.HealthProbeServlet"

# List all current loggers
curl -H "Authorization: Basic $(echo -n 'admin@dotcms.com:admin' | base64)" \
  "http://localhost:8080/api/v1/logger"
```

### Valid Log Levels
- `ALL` - Most verbose (log4j2's broadest level)
- `TRACE` - Most verbose
- `DEBUG` - Debug information
- `INFO` - General information
- `WARN` - Warning messages
- `ERROR` - Error messages
- `FATAL` - Fatal errors
- `OFF` - Disable logging

### What a level change does
- A package name changes every class under it. `ROOT` means the root logger. Names are trimmed; a malformed name is
  refused with 400 `INVALID_LOGGER_NAME`.
- The security, admin and activity loggers (`SecurityLogger`, `AdminLogger`, `ActivityLogger`) and names under
  `com.dotcms.audit` cannot be changed: a request naming one is refused whole with 400 `PROTECTED_LOGGER`. A change to
  a parent package or to the root logger never lowers what those lines write.
- The change applies on every running node and survives a logging reconfiguration. Without a duration it lasts until
  it is changed back or the node restarts; add `"durationMinutes"` (1 to 240) to end it by time:
  ```bash
  curl -X PUT -H "Content-Type: application/json" \
    -H "Authorization: Basic $(echo -n 'admin@dotcms.com:admin' | base64)" \
    -d '{"name": "com.dotcms.health", "level": "DEBUG", "durationMinutes": 30}' \
    "http://localhost:8080/api/v1/logger"
  ```
- Every change is recorded with who made it (`GET /api/v1/observability/logging/history`) and shows in the
  Observability portlet's notice of active changes, where any administrator can turn it off. The answer adds an optional `confirmation` saying which nodes applied it;
  on a cluster the request may wait up to 10 seconds (`OBSERVABILITY_LOGGING_CONFIRM_WAIT_SECONDS`) for it.
- For a set of related loggers, prefer a log profile in the portlet (`/api/v1/observability/logging`): it turns on
  DEBUG for one area for a limited time and turns itself off.
- The portlet's Logging section does the same for one logger, package or class: find it by part of its name and set
  its level. A level more detailed than INFO asks for a duration; the root logger, TRACE and ALL ask for
  confirmation first. Each change can be undone from the notice that reports it. Below that, the record of changes
  lists the last 30 days of changes: who made them, what changed, when and until when.
- To read what a change writes, open the portlet's Log viewer, which every active profile and level change links to,
  filtered to its names. It shows the entries this node holds in memory (at least the last 20,000 of typical size).
  The same entries are available to administrators through `GET /api/v1/observability/logs` (filters, paging and a
  `cursor` for following) and `GET /api/v1/observability/logs/download` (every matching entry as text). Holding the
  entries never changes what is written to the log.

### Reading other nodes of a cluster

The Observability portlet can show another node's health and metrics, and the logs of every node together. To do that,
the node the administrator is connected to calls the other nodes over HTTP on the application port, with a token
signed by the installation that lasts 30 seconds and works once. Nodes need the same signing secret (the one API
tokens use) and clocks no more than 15 seconds apart. Nothing has to be reachable from outside the cluster.

| Setting | Default | What it is |
|---|---|---|
| `OBSERVABILITY_NODE_URL_TEMPLATE` (environment variable `DOT_OBSERVABILITY_NODE_URL_TEMPLATE`) | `http://{ipAddress}:8080` | The address of a node; `{ipAddress}` is replaced with the address the node registered in the cluster |

- **Another port**: the template does not follow `CMS_HTTP_PORT`. When nodes listen on a port other than 8080, put
  that port in the template, for example `http://{ipAddress}:8081`.
- **HTTPS**: use `https://{ipAddress}:8443` (or the port in use). Each node then needs a certificate that is valid for
  the address put in the template, here its IP address, and issued by an authority the other nodes' Java runtime
  trusts.
- **What travels unencrypted**: with the default `http` template, log entries, health and metrics cross the cluster's
  network unencrypted. Keep that network private, or use HTTPS.

Calls between nodes use no proxy and follow no redirect. A node that has not answered within 5 seconds is shown as not
answering; the nodes are asked together, so that is also the longest wait for all of them.

The log buffer of each node is bounded by `OBSERVABILITY_LOG_BUFFER_MAX_MB` (default 48) and
`OBSERVABILITY_LOG_BUFFER_MAX_ENTRIES` (default 25,000); give every node the same values. A node reads at most three
times its own buffer limit from another node, and never less than 128 MiB; a larger reply is shown as failed and logged
at WARN with the limit. A node builds one all-nodes log download at a time and refuses another with HTTP 429 after
10 seconds.

## Health Check Types

### Database Health Check
```java
@ApplicationScoped
public class DatabaseHealthCheck implements HealthCheck {
    
    @Override
    public String getName() {
        return "database";
    }
    
    @Override
    public HealthCheckResult check() {
        try {
            DotConnect dotConnect = new DotConnect();
            dotConnect.setSQL("SELECT 1");
            dotConnect.loadResults();
            
            return HealthCheckResult.builder()
                .name(getName())
                .status(HealthStatus.UP)
                .message("Database connection is healthy")
                .build();
                
        } catch (Exception e) {
            return HealthCheckResult.builder()
                .name(getName())
                .status(HealthStatus.DOWN)
                .message("Database connection failed: " + e.getMessage())
                .build();
        }
    }
}
```

### Elasticsearch Health Check

The Search check uses the active backend's cluster health summary, not node statistics. Failures are reported as `DEGRADED` and do not fail pod probes, even if `health.check.elasticsearch.mode` is set to `PRODUCTION`. `DISABLED` skips the check.

The client defaults to 750 ms for connection, pool acquisition, and response timeouts (`CLUSTER_SEARCH_HEALTH_TIMEOUT_MILLIS`). Retries and migration fallback can take longer.

```java
@ApplicationScoped
public class ElasticsearchHealthCheck implements HealthCheck {
    
    @Override
    public String getName() {
        return "elasticsearch";
    }
    
    @Override
    public HealthCheckResult check() {
        try {
            // Real connectivity test — see the actual implementation in
            // com.dotcms.health.checks.cdi.ElasticsearchHealthCheck for the
            // full version (it extends HealthCheckBase for timing/tolerance)
            var esAPI = APILocator.getESIndexAPI();
            var clusterHealth = esAPI.getClusterHealthSummary();

            if (clusterHealth == null || clusterHealth.timedOut()) {
                return HealthCheckResult.builder()
                    .name(getName())
                    .status(HealthStatus.DOWN)
                    .message("Search cluster health request did not complete")
                    .build();
            }
            
            return HealthCheckResult.builder()
                .name(getName())
                .status(HealthStatus.UP)
                .message("Elasticsearch is healthy")
                .build();
                
        } catch (Exception e) {
            return HealthCheckResult.builder()
                .name(getName())
                .status(HealthStatus.DOWN)
                .message("Elasticsearch check failed: " + e.getMessage())
                .build();
        }
    }
}
```

## Monitoring Integration

`HealthService` already aggregates and queries health checks — there's no need to
build a custom collector or aggregator on top of `HealthCheckLocator` (which doesn't
exist). Inject it directly:

```java
@Inject
private HealthService healthService;

public void collectHealthMetrics() {
    List<HealthCheckResult> results = healthService.getAllHealthChecks();
    
    // Send metrics to monitoring system (e.g., Prometheus, DataDog, etc.)
    sendMetrics(results);
}

public boolean isSystemHealthy() {
    // getOverallHealth() already aggregates every registered check into a
    // single HealthResponse — no need to hand-roll the allMatch/aggregation logic
    HealthResponse overallHealth = healthService.getOverallHealth();
    return healthService.isReady();
}
```

Hook `collectHealthMetrics()` into whatever periodic-task mechanism the caller
already uses — dotCMS doesn't use Spring's `@Scheduled`.

## Location Information
- **Health servlets**: Located in `com.dotcms.health.servlet.*`
- **Health checks**: Found in `com.dotcms.health.checks.*`
- **Logger API**: Located in `com.dotmarketing.util.Logger`
- **Configuration**: Found in `dotmarketing-config.properties`
- **Health documentation**: See `dotCMS/src/main/java/com/dotcms/health/README.md`