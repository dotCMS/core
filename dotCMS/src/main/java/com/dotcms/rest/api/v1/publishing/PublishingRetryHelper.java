package com.dotcms.rest.api.v1.publishing;

import com.dotcms.enterprise.publishing.staticpublishing.AWSS3Publisher;
import com.dotcms.enterprise.publishing.staticpublishing.StaticPublisher;
import com.dotcms.publisher.bundle.bean.Bundle;
import com.dotcms.publisher.bundle.business.BundleAPI;
import com.dotcms.publisher.business.DotPublisherException;
import com.dotcms.publisher.business.PublishAuditAPI;
import com.dotcms.publisher.business.PublishAuditHistory;
import com.dotcms.publisher.business.PublishAuditStatus;
import com.dotcms.publisher.business.PublishAuditStatus.Status;
import com.dotcms.publisher.business.PublishQueueElement;
import com.dotcms.publisher.business.PublisherAPI;
import com.dotcms.publisher.endpoint.bean.PublishingEndPoint;
import com.dotcms.publisher.endpoint.business.PublishingEndPointAPI;
import com.dotcms.publisher.environment.bean.Environment;
import com.dotcms.publisher.environment.business.EnvironmentAPI;
import com.dotcms.publisher.pusher.PushPublisherConfig;
import com.dotcms.publishing.BundlerUtil;
import com.dotcms.publishing.DotPublishingException;
import com.dotcms.publishing.Publisher;
import com.dotcms.publishing.PublisherConfig;
import com.dotcms.publishing.PublisherConfig.DeliveryStrategy;
import com.dotcms.publishing.manifest.CSVManifestBuilder;
import com.dotcms.publishing.manifest.CSVManifestReader;
import com.dotcms.publishing.manifest.ManifestItem.ManifestInfo;
import com.dotcms.publishing.manifest.ManifestReaderFactory;
import com.dotcms.publishing.manifest.ManifestReason;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.PermissionAPI;
import com.dotmarketing.db.LocalTransaction;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.util.ConfigUtils;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.UtilMethods;
import com.google.common.annotations.VisibleForTesting;
import com.liferay.portal.model.User;

import javax.servlet.http.HttpServletRequest;
import java.io.File;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Helper class for retrying failed or successful publishing bundles.
 * Extracts and modernizes retry logic from RemotePublishAjaxAction.retry().
 *
 * <p>This helper handles both Push Publishing (sends to remote dotCMS servers)
 * and Static Publishing (publishes to AWS S3 or file systems).</p>
 *
 * <p>This helper throws exceptions on failure - the caller (Resource) is responsible
 * for catching exceptions and building appropriate response views.</p>
 *
 * @author hassandotcms
 * @since Feb 2026
 */
public class PublishingRetryHelper {

    private final PublisherAPI publisherAPI;
    private final PublishAuditAPI publishAuditAPI;
    private final BundleAPI bundleAPI;
    private final EnvironmentAPI environmentAPI;
    private final PublishingEndPointAPI publishingEndPointAPI;
    private final PermissionAPI permissionAPI;

    /**
     * Default constructor using APILocator for dependencies.
     */
    public PublishingRetryHelper() {
        this(PublisherAPI.getInstance(),
             PublishAuditAPI.getInstance(),
             APILocator.getBundleAPI(),
             APILocator.getEnvironmentAPI(),
             APILocator.getPublisherEndPointAPI(),
             APILocator.getPermissionAPI());
    }

    /**
     * Constructor for testing with dependency injection.
     */
    @VisibleForTesting
    public PublishingRetryHelper(final PublisherAPI publisherAPI,
                                  final PublishAuditAPI publishAuditAPI,
                                  final BundleAPI bundleAPI,
                                  final EnvironmentAPI environmentAPI,
                                  final PublishingEndPointAPI publishingEndPointAPI,
                                  final PermissionAPI permissionAPI) {
        this.publisherAPI = publisherAPI;
        this.publishAuditAPI = publishAuditAPI;
        this.bundleAPI = bundleAPI;
        this.environmentAPI = environmentAPI;
        this.publishingEndPointAPI = publishingEndPointAPI;
        this.permissionAPI = permissionAPI;
    }

    /**
     * Retry a single bundle. Throws exceptions on failure.
     *
     * @param bundleId         The bundle identifier to retry
     * @param forcePush        Whether to force push (override existing content)
     * @param deliveryStrategy Which endpoints to retry (ALL or FAILED only)
     * @param user             The user performing the retry
     * @param request          The HTTP request (used for sendingBundle check)
     * @return RetryResultDTO with success details
     * @throws IllegalArgumentException if bundleId is empty
     * @throws DotPublisherException if bundle not found, not sent yet, not retryable, or already in queue
     * @throws DotDataException if database error occurs
     * @throws DotPublishingException if publishing error occurs
     */
    public RetryResultDTO retryBundle(
            final String bundleId,
            final boolean forcePush,
            final DeliveryStrategy deliveryStrategy,
            final User user,
            final HttpServletRequest request)
            throws DotPublisherException, DotDataException, DotPublishingException {

        // Validate bundle ID is provided
        if (!UtilMethods.isSet(bundleId) || bundleId.trim().isEmpty()) {
            throw new IllegalArgumentException("Bundle ID is required");
        }

        final String trimmedBundleId = bundleId.trim();

        // Get audit status
        final PublishAuditStatus status = publishAuditAPI.getPublishAuditStatus(trimmedBundleId);
        if (status == null) {
            throw new DotPublisherException(notSentMessage(trimmedBundleId));
        }

        // Validate bundle is retryable
        if (!BundlerUtil.isRetryable(status)) {
            throw new DotPublisherException(
                    String.format("Cannot retry bundles with status %s - only failed or successful bundles can be retried",
                            status.getStatus().name()));
        }

        // Authorization: retry re-sends the bundle to every environment it targets, so the caller
        // must hold USE permission on each of them (push enforces the same check via
        // PublishingJobsHelper#validateEnvironmentPermissions). Admins pass automatically.
        validateRetryEnvironmentPermissions(trimmedBundleId, user);

        // Check if bundle is already in queue
        final List<PublishQueueElement> foundBundles =
                publisherAPI.getQueueElementsByBundleId(trimmedBundleId);
        if (foundBundles != null && !foundBundles.isEmpty()) {
            throw new DotPublisherException(
                    "Bundle already in queue - cannot retry while publishing: " + trimmedBundleId);
        }

        // Get audit history for updating numTries
        final String pojoString = status.getStatusPojo().getSerialized();
        final PublishAuditHistory auditHistory = PublishAuditHistory.getObjectFromString(pojoString);

        // Check if this is a static bundle
        final PublisherConfig basicConfig = new PublisherConfig();
        basicConfig.setId(trimmedBundleId);
        final File bundleRoot = BundlerUtil.getBundleRoot(basicConfig.getName(), false);
        final File bundleStaticFile = new File(bundleRoot.getAbsolutePath() + PublisherConfig.STATIC_SUFFIX);

        if (bundleStaticFile.exists()) {
            // Handle static publishing (AWS S3 or static file system)
            return retryStaticBundle(trimmedBundleId, auditHistory, status, deliveryStrategy, user);
        } else {
            // Handle push publishing
            return retryPushBundle(trimmedBundleId, forcePush, deliveryStrategy,
                    auditHistory, status, user, request, basicConfig);
        }
    }

    /**
     * Explains why a bundle with no audit row can't be retried. A bundle gets its audit row the first
     * time it is sent, so having none means it either doesn't exist or hasn't been sent yet: it is
     * scheduled for later, due and waiting for the publishing job, or was never pushed. The message
     * names the bundle so a bulk retry result can be read without looking up ids.
     *
     * @param bundleId the trimmed bundle id
     * @return the message to report for this bundle
     * @throws DotDataException      if the bundle can't be read
     * @throws DotPublisherException if the bundle's queue rows can't be read
     */
    private String notSentMessage(final String bundleId) throws DotDataException, DotPublisherException {
        final Bundle bundle = bundleAPI.getBundleById(bundleId);
        if (bundle == null) {
            return "Bundle not found";
        }
        final String name = UtilMethods.isSet(bundle.getName()) ? bundle.getName() : bundleId;

        // Same criterion as the SCHEDULED tier of the jobs list: only queue rows with a publish
        // date count, which leaves out bundles whose assets were added but never pushed.
        final List<PublishQueueElement> queued = publisherAPI.getQueueElementsByBundleId(bundleId);
        final Date publishDate = queued == null ? null : queued.stream()
                .map(PublishQueueElement::getPublishDate)
                .filter(Objects::nonNull)
                .findFirst()
                .orElse(null);

        if (publishDate == null) {
            return String.format("'%s' hasn't been sent yet, so there is nothing to retry.", name);
        }
        if (publishDate.after(new Date())) {
            return String.format("'%s' is scheduled and hasn't been sent yet, so there is nothing to retry.", name);
        }
        return String.format("'%s' is waiting to be sent, so there is nothing to retry.", name);
    }

    /**
     * Verifies the caller is allowed to re-send the given bundle.
     *
     * <p>Unlike {@code push} (where the caller selects a permitted subset of environments), retry
     * re-fires the bundle to <b>all</b> of its already-configured environments at once. The caller
     * must therefore hold {@link PermissionAPI#PERMISSION_USE} on every one of them; lacking it on
     * any single environment rejects the whole retry. CMS Administrators pass automatically via the
     * {@link PermissionAPI}.</p>
     *
     * @param bundleId the bundle being retried
     * @param user     the user requesting the retry
     * @throws DotPublisherException if the user lacks USE permission on any targeted environment
     * @throws DotDataException      if a data access error occurs while resolving permissions
     */
    private void validateRetryEnvironmentPermissions(final String bundleId, final User user)
            throws DotDataException, DotPublisherException {
        final List<Environment> environments = environmentAPI.findEnvironmentsByBundleId(bundleId);
        for (final Environment environment : environments) {
            if (!permissionAPI.doesUserHavePermission(environment, PermissionAPI.PERMISSION_USE, user)) {
                throw new DotPublisherException(String.format(
                        "User '%s' cannot push bundle '%s' because it does not have permission to use environment '%s'",
                        user.getUserId(), bundleId, environment.getName()));
            }
        }
    }

    /**
     * Retries a static publishing bundle (AWS S3 or static file system) and records the retrying
     * user as who pushed it, once its configuration has been read and before it is sent again.
     *
     * @param bundleId         the bundle
     * @param auditHistory     its publishing history, whose tries are reset
     * @param status           its current status
     * @param deliveryStrategy how to deliver it
     * @param user             the user retrying it
     * @return what was retried
     * @throws DotPublisherException  if it has no sending endpoints or cannot be published
     * @throws DotDataException       if the bundle or its environments cannot be read
     * @throws DotPublishingException if the static publisher fails
     */
    private RetryResultDTO retryStaticBundle(
            final String bundleId,
            final PublishAuditHistory auditHistory,
            final PublishAuditStatus status,
            final DeliveryStrategy deliveryStrategy,
            final User user)
            throws DotPublisherException, DotDataException, DotPublishingException {

        final PublisherConfig basicConfig = new PublisherConfig();
        basicConfig.setId(bundleId);
        final File bundleRoot = BundlerUtil.getBundleRoot(basicConfig.getName(), false);
        final File bundleStaticFile = new File(bundleRoot.getAbsolutePath() + PublisherConfig.STATIC_SUFFIX);

        // Read the bundle configuration
        final File readBundleFile = new File(bundleStaticFile.getAbsolutePath() + File.separator + "bundle.xml");
        final PublisherConfig readConfig = (PublisherConfig) BundlerUtil.xmlToObject(readBundleFile);

        final PublisherConfig configStatic = new PublisherConfig();
        configStatic.setId(bundleId);
        configStatic.setOperation(readConfig.getOperation());

        recordPusher(bundleId, user);

        // Reset number of tries
        auditHistory.setNumTries(0);
        publishAuditAPI.updatePublishAuditStatus(configStatic.getId(), status.getStatus(), auditHistory, true);

        // Get environments
        final List<Environment> environments = environmentAPI.findEnvironmentsByBundleId(bundleId);

        // Process each environment
        boolean anyEndpointProcessed = false;
        for (final Environment environment : environments) {
            final List<PublishingEndPoint> endPoints =
                    publishingEndPointAPI.findSendingEndPointsByEnvironment(environment.getId());

            if (endPoints.isEmpty()) {
                continue;
            }

            anyEndpointProcessed = true;
            final PublishingEndPoint targetEndpoint = endPoints.get(0);
            final Publisher staticPublisher;

            // Choose appropriate publisher based on protocol
            if (AWSS3Publisher.PROTOCOL_AWS_S3.equalsIgnoreCase(targetEndpoint.getProtocol())) {
                staticPublisher = new AWSS3Publisher();
            } else {
                staticPublisher = new StaticPublisher();
            }

            // Initialize and process
            staticPublisher.init(configStatic);
            staticPublisher.process(null);
        }

        if (!anyEndpointProcessed) {
            throw new DotPublisherException(
                    "No sending endpoints configured for bundle environments: " + bundleId);
        }

        Logger.info(this, "Successfully retried static bundle: " + bundleId);

        return new RetryResultDTO(
                bundleId + PublisherConfig.STATIC_SUFFIX,
                false, // forcePush not applicable for static
                readConfig.getOperation(),
                deliveryStrategy,
                0 // assetCount not easily retrievable for static
        );
    }

    /**
     * Records the user retrying a bundle as who pushed it. Recording it must not stop the retry, so
     * a failure is only logged, as the legacy retry path does ({@code RemotePublishAjaxAction}).
     *
     * @param bundleId the bundle
     * @param user     the user retrying it
     */
    @VisibleForTesting
    void recordPusher(final String bundleId, final User user) {
        try {
            final Bundle bundle = bundleAPI.getBundleById(bundleId);
            if (bundle != null) {
                bundle.setPushedBy(user.getUserId());
                bundleAPI.updateBundle(bundle);
            }
        } catch (final DotDataException e) {
            Logger.warnAndDebug(PublishingRetryHelper.class, "Could not record who retried bundle " + bundleId, e);
        }
    }

    /**
     * Retries a push publishing bundle and records the retrying user as who pushed it. Every
     * asset the user included in the bundle is queued again, or none of them: the retry fails when
     * the user may not add any one of them, and then the bundle is left as it was.
     *
     * @param bundleId         the bundle
     * @param forcePush        whether to force the push (always forced for a successful bundle)
     * @param deliveryStrategy how to deliver it
     * @param auditHistory     its publishing history, whose tries are reset
     * @param status           its current status
     * @param user             the user retrying it
     * @param request          the HTTP request, used to tell a sent bundle from a received one
     * @param basicConfig      the bundle's base configuration
     * @return what was retried
     * @throws DotPublisherException if the bundle cannot be retried
     * @throws DotDataException      if the bundle cannot be read or saved
     */
    private RetryResultDTO retryPushBundle(
            final String bundleId,
            final boolean forcePush,
            final DeliveryStrategy deliveryStrategy,
            final PublishAuditHistory auditHistory,
            final PublishAuditStatus status,
            final User user,
            final HttpServletRequest request,
            final PublisherConfig basicConfig)
            throws DotPublisherException, DotDataException {

        // Verify bundle tar.gz file exists
        final File bundleFile = new File(ConfigUtils.getBundlePath() + File.separator + basicConfig.getId() + ".tar.gz");
        if (!bundleFile.exists()) {
            Logger.warn(this, "No Push Publish Bundle with id: " + bundleId + " found.");
            throw new DotPublisherException("Bundle file not found: " + bundleId);
        }

        if (!BundlerUtil.bundleExists(basicConfig)) {
            Logger.error(this, String.format("Bundle's tar.gzip file for %s not exists", bundleId));
            throw new DotPublisherException("Bundle descriptor not found: " + bundleId);
        }

        // Read the manifest to get operation and assets
        final CSVManifestReader csvManifestReader = ManifestReaderFactory.INSTANCE
                .createCSVManifestReader(basicConfig.getId());

        final String operationStr = csvManifestReader
                .getMetadata(CSVManifestBuilder.OPERATION_METADATA_NAME);

        final PushPublisherConfig config = new PushPublisherConfig();
        config.setOperation(PushPublisherConfig.Operation.valueOf(operationStr));

        // Check if this is a sending bundle (not received)
        if (request != null && !isSendingBundle(request, bundleId)) {
            throw new DotPublisherException(
                    "Cannot retry received bundles - only bundles sent from this server can be retried");
        }

        // Get the bundle
        final Bundle bundle = bundleAPI.getBundleById(bundleId);
        if (bundle == null) {
            Logger.error(this, "No Bundle with id: " + bundleId + " found.");
            throw new DotPublisherException("Bundle not found: " + bundleId);
        }

        // Determine force push value
        final boolean effectiveForcePush;
        if (status.getStatus().equals(Status.SUCCESS) ||
            status.getStatus().equals(Status.SUCCESS_WITH_WARNINGS)) {
            // Always force push for successful bundles
            effectiveForcePush = true;
        } else {
            effectiveForcePush = forcePush;
        }

        // Get identifiers from manifest
        final HashSet<String> identifiers = new HashSet<>();
        final Collection<ManifestInfo> assets = csvManifestReader.getAssets(ManifestReason.INCLUDE_BY_USER);

        if (assets != null && !assets.isEmpty()) {
            for (final ManifestInfo asset : assets) {
                identifiers.add(asset.queueAssetId());
            }
        }

        // Add every asset of the bundle or none, so the bundle is never re-sent in part. The bundle
        // and its audit record are updated only once every asset was added, in the same
        // transaction, so a refused retry changes nothing
        final Map<String, Object> queueResult = queueAndResetBundle(bundle, effectiveForcePush,
                new ArrayList<>(identifiers), config.getOperation(), deliveryStrategy,
                auditHistory, status, user);
        failIfAssetsNotQueued(bundleId, queueResult);

        Logger.info(this, String.format("Successfully re-queued bundle %s with %d assets for %s",
                bundleId, identifiers.size(), config.getOperation().name()));

        return new RetryResultDTO(
                bundleId,
                effectiveForcePush,
                config.getOperation(),
                deliveryStrategy,
                identifiers.size()
        );
    }

    /**
     * Adds every asset of the bundle again, or none of them, and only when all of them were added
     * sets the bundle's force flag, records the retrying user as who pushed it and resets its number
     * of tries, all in one transaction.
     *
     * @param bundle            the bundle being retried
     * @param forcePush         the force flag the bundle is sent with
     * @param identifiers       the assets the user included in the bundle
     * @param operation         publish or unpublish
     * @param deliveryStrategy  which endpoints the bundle is sent to
     * @param auditHistory      the bundle's audit history
     * @param status            the bundle's audit status
     * @param user              the user retrying the bundle
     * @return the summary of adding the assets; its {@code errors} count is above zero when none
     *         was added and the bundle was left as it was
     * @throws DotPublisherException when the assets could not be added
     * @throws DotDataException      when the bundle or its audit record could not be updated
     */
    private Map<String, Object> queueAndResetBundle(final Bundle bundle, final boolean forcePush,
            final List<String> identifiers, final PushPublisherConfig.Operation operation,
            final DeliveryStrategy deliveryStrategy, final PublishAuditHistory auditHistory,
            final PublishAuditStatus status, final User user)
            throws DotPublisherException, DotDataException {
        try {
            return LocalTransaction.wrapReturn(() -> {
                final Map<String, Object> queueResult =
                        operation.equals(PushPublisherConfig.Operation.PUBLISH)
                                ? publisherAPI.addContentsToPublish(identifiers, bundle.getId(),
                                        new Date(), user, deliveryStrategy, true)
                                : publisherAPI.addContentsToUnpublish(identifiers, bundle.getId(),
                                        new Date(), user, deliveryStrategy, true);
                if (!hasErrors(queueResult)) {
                    // Whoever retries the bundle is now who pushed it
                    bundle.setForcePush(forcePush);
                    bundle.setPushedBy(user.getUserId());
                    bundleAPI.updateBundle(bundle);
                    auditHistory.setNumTries(0);
                    publishAuditAPI.updatePublishAuditStatus(bundle.getId(), status.getStatus(),
                            auditHistory, true);
                }
                return queueResult;
            });
        } catch (final DotPublisherException | DotDataException | RuntimeException e) {
            throw e;
        } catch (final Exception e) {
            throw new DotDataException(e.getMessage(), e);
        }
    }

    /**
     * Tells whether the summary of adding assets reports any asset as an error.
     *
     * @param queueResult the summary returned when the assets were added
     * @return {@code true} when at least one asset was reported as an error
     */
    private static boolean hasErrors(final Map<String, Object> queueResult) {
        final Object errors = queueResult != null ? queueResult.get("errors") : null;
        return errors instanceof Integer && (Integer) errors > 0;
    }

    /**
     * Fails the retry when the queue reported any of the bundle's assets as an error, in which
     * case none of them was queued.
     *
     * @param bundleId    the bundle being retried
     * @param queueResult the summary returned when the bundle's assets were queued
     * @throws DotPublisherException when any asset of the bundle could not be queued
     */
    private void failIfAssetsNotQueued(final String bundleId, final Map<String, Object> queueResult)
            throws DotPublisherException {
        final Object errors = queueResult != null ? queueResult.get("errors") : null;
        if (errors instanceof Integer && (Integer) errors > 0) {
            throw new DotPublisherException(String.format(
                    "Bundle '%s' was not retried: %d of its assets could not be added to the queue",
                    bundleId, (Integer) errors));
        }
    }

    /**
     * Checks if the bundle is being sent from this server (not received).
     */
    private boolean isSendingBundle(final HttpServletRequest request, final String bundleId) {
        try {
            String remoteIP = request.getRemoteHost();
            final int port = request.getLocalPort();
            if (!UtilMethods.isSet(remoteIP)) {
                remoteIP = request.getRemoteAddr();
            }

            final List<Environment> environments = environmentAPI.findEnvironmentsByBundleId(bundleId);

            for (final Environment environment : environments) {
                final List<PublishingEndPoint> endPoints =
                        publishingEndPointAPI.findSendingEndPointsByEnvironment(environment.getId());

                for (final PublishingEndPoint endPoint : endPoints) {
                    final String endPointAddress = endPoint.getAddress();
                    final String endPointPort = endPoint.getPort();

                    if (endPointAddress.equals(remoteIP) &&
                        endPointPort.equals(String.valueOf(port))) {
                        return false;
                    }
                }
            }

            return true;
        } catch (DotDataException e) {
            Logger.error(this, "Error checking if bundle " + bundleId + " is sending: " + e.getMessage(), e);
            return true;
        }
    }
}
