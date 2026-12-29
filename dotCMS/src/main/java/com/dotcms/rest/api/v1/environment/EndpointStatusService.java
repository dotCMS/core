package com.dotcms.rest.api.v1.environment;

import com.dotcms.publisher.endpoint.bean.PublishingEndPoint;
import com.dotcms.publisher.pusher.AuthCredentialPushPublishUtil;
import com.dotcms.publisher.pusher.PushPublisher;
import com.dotcms.rest.RestClientBuilder;
import com.dotmarketing.util.Config;
import com.dotmarketing.exception.DotRuntimeException;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.UUIDGenerator;
import com.dotmarketing.util.UtilMethods;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.glassfish.jersey.client.ClientProperties;

import javax.ws.rs.ProcessingException;
import javax.ws.rs.client.Client;
import javax.ws.rs.core.HttpHeaders;
import javax.ws.rs.core.Response;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Checks whether this server can push to an endpoint: it asks the receiver for a bundle that does
 * not exist through {@code GET /api/auditPublishing/get/{id}}, with the same Authorization header a
 * push sends. That read only runs a SELECT on the receiver and exists on every receiver version, so
 * the check changes nothing on either server. A receiver that accepts the key answers 404; one that
 * refuses it answers 401 and says why.
 *
 * <p>The receiver logs every refused key, so each endpoint's result is kept for
 * {@code PUSH_PUBLISH_STATUS_CHECK_CACHE_SECONDS} (default 30) and dropped when the endpoint is saved
 * or deleted. No caller can skip that. Once an endpoint has been called, a new address saved on it
 * is not called until {@code PUSH_PUBLISH_STATUS_CHECK_MIN_INTERVAL_SECONDS} (default 10) have
 * passed; until then its status is NOT_AVAILABLE. Saving the same address, for a new key, is checked
 * at once. Each check waits at most {@code PUSH_PUBLISH_STATUS_CHECK_TIMEOUT_MS} (default 5000)
 * to connect and as long again to read, and the endpoints of an environment are checked at the same
 * time.</p>
 *
 * @since Dec 2026
 */
public final class EndpointStatusService {

    static final String TIMEOUT_PROPERTY = "PUSH_PUBLISH_STATUS_CHECK_TIMEOUT_MS";
    static final String CACHE_PROPERTY = "PUSH_PUBLISH_STATUS_CHECK_CACHE_SECONDS";
    static final String MIN_INTERVAL_PROPERTY = "PUSH_PUBLISH_STATUS_CHECK_MIN_INTERVAL_SECONDS";
    private static final String PROBE_PATH = "/api/auditPublishing/get/";
    private static final String AWS_S3 = "awss3";
    private static final String STATIC = "static";

    private static final EndpointStatusService INSTANCE = new EndpointStatusService();

    private final Cache<String, EndpointStatusView> results = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofSeconds(Config.getIntProperty(CACHE_PROPERTY, 30)))
            .build();

    /** The last address each endpoint was called at, and when. Saving an endpoint keeps it. */
    private final Cache<String, LastCall> lastCalls = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofHours(1))
            .maximumSize(10_000)
            .build();

    /**
     * Where and when an endpoint was last called.
     *
     * @param address the URL the call went to, without the bundle id
     * @param at      when it was made
     */
    private record LastCall(String address, Instant at) {
    }

    private EndpointStatusService() {
    }

    /**
     * The shared instance, which holds the cached results.
     *
     * @return the service
     */
    public static EndpointStatusService getInstance() {
        return INSTANCE;
    }

    /**
     * The status of each endpoint, in the order given. Static and disabled endpoints are not
     * checked; the rest are checked at the same time unless a recent result is kept, or a new
     * address was saved on the endpoint too soon after its last call.
     *
     * @param endpoints the endpoints
     * @return the status of each endpoint
     */
    public List<EndpointStatusView> statusOf(final List<PublishingEndPoint> endpoints) {
        final List<EndpointStatusView> statuses = new ArrayList<>();
        final List<Future<EndpointStatusView>> pending = new ArrayList<>();
        final int timeout = Config.getIntProperty(TIMEOUT_PROPERTY, 5000);
        final Client client = RestClientBuilder.newClient()
                .property(ClientProperties.CONNECT_TIMEOUT, timeout)
                .property(ClientProperties.READ_TIMEOUT, timeout);
        // Probes wait on sockets, which is what virtual threads are for. Keys are read here, on the
        // request thread, because a key may be a file on disk.
        try (ExecutorService probes = Executors.newVirtualThreadPerTaskExecutor()) {
            for (final PublishingEndPoint endpoint : endpoints) {
                final EndpointStatusView known = known(endpoint);
                if (known != null) {
                    pending.add(null);
                    statuses.add(known);
                    continue;
                }
                final Optional<String> authorization;
                try {
                    authorization = authorization(endpoint);
                } catch (final IOException | DotRuntimeException e) {
                    // A key is stored but cannot be read: not the same as having none, and
                    // possibly passing, so it is not kept.
                    Logger.warnAndDebug(EndpointStatusService.class, "Could not read the key of endpoint "
                            + endpoint.getId() + ": " + e.getClass().getSimpleName(), e);
                    pending.add(null);
                    statuses.add(notAvailable(endpoint));
                    continue;
                }
                if (authorization.isEmpty()) {
                    pending.add(null);
                    statuses.add(remember(endpoint, "FAILED", "NO_KEY"));
                    continue;
                }
                if (tooSoon(endpoint)) {
                    pending.add(null);
                    statuses.add(notAvailable(endpoint));
                    continue;
                }
                lastCalls.put(endpoint.getId(), new LastCall(endpoint.toURL().toString(), Instant.now()));
                pending.add(probes.submit(() -> probe(client, endpoint, authorization.get())));
                statuses.add(null);
            }
            for (int i = 0; i < statuses.size(); i++) {
                if (pending.get(i) != null) {
                    statuses.set(i, collect(endpoints.get(i), pending.get(i)));
                }
            }
        } finally {
            client.close();
        }
        return statuses;
    }

    /**
     * Drops the kept result of an endpoint, so the next check asks its receiver again.
     *
     * @param endpointId the endpoint id
     */
    public void invalidate(final String endpointId) {
        if (endpointId != null) {
            results.invalidate(endpointId);
        }
    }

    /**
     * A result that needs no request: static endpoints, disabled endpoints, which a push skips and
     * whose receiver is therefore not contacted, and results still kept.
     *
     * @param endpoint the endpoint
     * @return the result, or {@code null} when the receiver must be asked
     */
    private EndpointStatusView known(final PublishingEndPoint endpoint) {
        if (!endpoint.isEnabled()) {
            return EndpointStatusView.builder().endpointId(endpoint.getId()).status("DISABLED").build();
        }
        final String protocol = endpoint.getProtocol();
        if (AWS_S3.equalsIgnoreCase(protocol) || STATIC.equalsIgnoreCase(protocol)) {
            return EndpointStatusView.builder().endpointId(endpoint.getId()).status("NOT_APPLICABLE").build();
        }
        return results.getIfPresent(endpoint.getId());
    }

    /**
     * Whether the endpoint now points at a different address than its last call, made less than
     * {@code PUSH_PUBLISH_STATUS_CHECK_MIN_INTERVAL_SECONDS} ago. Read on every check, so a change
     * applies without a restart.
     *
     * @param endpoint the endpoint
     * @return {@code true} when the new address must wait
     */
    private boolean tooSoon(final PublishingEndPoint endpoint) {
        final LastCall last = lastCalls.getIfPresent(endpoint.getId());
        if (last == null || last.address().equals(endpoint.toURL().toString())) {
            return false;
        }
        final int interval = Config.getIntProperty(MIN_INTERVAL_PROPERTY, 10);
        return last.at().plusSeconds(interval).isAfter(Instant.now());
    }

    /**
     * The Authorization header a push to the endpoint sends, when it has a key.
     *
     * @param endpoint the endpoint
     * @return the header value, or empty when no key is stored
     * @throws IOException         if the key is a file that cannot be read
     * @throws DotRuntimeException if the stored key cannot be decrypted
     */
    private static Optional<String> authorization(final PublishingEndPoint endpoint) throws IOException {
        if (endpoint.getAuthKey() == null) {
            return Optional.empty();
        }
        final Optional<String> key = PushPublisher.retriveEndpointKey(endpoint);
        if (key.isEmpty() || !UtilMethods.isSet(key.get())) {
            return Optional.empty();
        }
        return AuthCredentialPushPublishUtil.INSTANCE.getRequestToken(endpoint);
    }

    /**
     * Asks the receiver for a bundle that does not exist and reads what its answer says about the key.
     * Only a failure to reach the receiver ({@link ProcessingException}: connection refused, a timeout,
     * a name that does not resolve) is reported as UNREACHABLE and kept; any other failure is logged
     * at WARN and reported as NOT_AVAILABLE without being kept.
     *
     * @param client        the HTTP client, with the timeouts set
     * @param endpoint      the endpoint
     * @param authorization the Authorization header value
     * @return the result
     */
    private EndpointStatusView probe(final Client client, final PublishingEndPoint endpoint,
                                     final String authorization) {
        final String url = endpoint.toURL() + PROBE_PATH + UUIDGenerator.generateUuid();
        try (Response response = client.target(url).request()
                .header(HttpHeaders.AUTHORIZATION, authorization).get()) {
            final String challenge = response.getHeaderString(HttpHeaders.WWW_AUTHENTICATE);
            if (response.getStatus() == Response.Status.NOT_FOUND.getStatusCode() && challenge == null) {
                return remember(endpoint, "SUCCESS", null);
            }
            if (response.getStatus() == Response.Status.UNAUTHORIZED.getStatusCode() && challenge != null) {
                if (challenge.contains(AuthCredentialPushPublishUtil.EXPIRED_TOKEN_ERROR_KEY)) {
                    return remember(endpoint, "FAILED", "TOKEN_EXPIRED");
                }
                if (challenge.contains(AuthCredentialPushPublishUtil.INVALID_TOKEN_ERROR_KEY)) {
                    return remember(endpoint, "FAILED", "TOKEN_INVALID");
                }
            }
            Logger.debug(this, () -> "Status check of endpoint " + endpoint.getId()
                    + " got an answer that says nothing about the key: HTTP " + response.getStatus());
            return remember(endpoint, "NOT_AVAILABLE", null);
        } catch (final ProcessingException e) {
            // Connection refused, a timeout or a name that does not resolve.
            Logger.debug(this, () -> "Status check of endpoint " + endpoint.getId()
                    + " could not reach its receiver: " + e.getClass().getSimpleName());
            return remember(endpoint, "FAILED", "UNREACHABLE");
        } catch (final RuntimeException e) {
            // Not a network problem, so not reported as one, and not kept: the next check tries again.
            Logger.warnAndDebug(EndpointStatusService.class, "Status check of endpoint " + endpoint.getId()
                    + " failed before reaching its receiver", e);
            return notAvailable(endpoint);
        }
    }

    /**
     * Waits for a probe. The client's timeouts bound it, so this does not wait longer than they do.
     *
     * @param endpoint the endpoint probed
     * @param probe    the running probe
     * @return its result
     */
    private EndpointStatusView collect(final PublishingEndPoint endpoint, final Future<EndpointStatusView> probe) {
        try {
            return probe.get();
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
            return notAvailable(endpoint);
        } catch (final ExecutionException e) {
            Logger.warnAndDebug(EndpointStatusService.class, "Status check of endpoint " + endpoint.getId()
                    + " failed", e.getCause());
            return notAvailable(endpoint);
        }
    }

    /**
     * A result that says nothing about the endpoint, for a check that could not run. It is not kept,
     * so the next check asks the receiver again.
     *
     * @param endpoint the endpoint
     * @return the result
     */
    private static EndpointStatusView notAvailable(final PublishingEndPoint endpoint) {
        return EndpointStatusView.builder().endpointId(endpoint.getId()).status("NOT_AVAILABLE").build();
    }

    /**
     * Builds a result for a receiver that was asked (or would have been, but has no key) and keeps it.
     *
     * @param endpoint the endpoint
     * @param status   the status
     * @param reason   why it failed, or {@code null}
     * @return the result
     */
    private EndpointStatusView remember(final PublishingEndPoint endpoint, final String status, final String reason) {
        final EndpointStatusView result = EndpointStatusView.builder()
                .endpointId(endpoint.getId())
                .status(status)
                .reason(reason)
                .checkedAt(Instant.now().toString())
                .build();
        results.put(endpoint.getId(), result);
        return result;
    }
}
