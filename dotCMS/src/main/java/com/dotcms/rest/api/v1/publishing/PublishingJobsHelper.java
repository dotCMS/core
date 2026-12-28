package com.dotcms.rest.api.v1.publishing;

import com.dotcms.publisher.bundle.bean.Bundle;
import com.dotcms.publisher.bundle.business.BundleAPI;
import com.dotcms.publisher.business.DotPublisherException;
import com.dotcms.publisher.business.EndpointDetail;
import com.dotcms.publisher.business.PublishAuditHistory;
import com.dotcms.publisher.business.PublishAuditStatus;
import com.dotcms.publisher.business.PublishAuditStatus.Status;
import com.dotcms.publisher.business.PublishAuditUtil;
import com.dotcms.publisher.business.PublishQueueElement;
import com.dotcms.publisher.endpoint.bean.PublishingEndPoint;
import com.dotcms.publisher.endpoint.business.PublishingEndPointAPI;
import com.dotcms.publisher.environment.bean.Environment;
import com.dotcms.publisher.environment.business.EnvironmentAPI;
import com.dotcms.publishing.FilterDescriptor;
import com.dotcms.publishing.PublisherAPI;
import com.dotcms.rest.exception.BadRequestException;
import com.dotcms.rest.exception.ForbiddenException;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.NoSuchUserException;
import com.dotmarketing.business.PermissionAPI;
import com.dotmarketing.business.UserAPI;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.util.DateUtil;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.NumberUtil;
import com.dotmarketing.util.UtilMethods;
import com.google.common.annotations.VisibleForTesting;
import com.liferay.portal.model.User;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Helper class for building publishing job views from audit status and bundle data.
 * This class transforms raw PublishAuditStatus objects into PublishingJobView DTOs
 * with enriched metadata including bundle names, filter titles, and asset previews.
 *
 * @author hassandotcms
 * @since Jan 2026
 */
public class PublishingJobsHelper {

    /**
     * Maximum number of assets to include in the preview list.
     */
    public static final int ASSET_PREVIEW_LIMIT = 3;

    /**
     * Set of status codes that indicate a failure state.
     * Stack traces are only included for these statuses.
     */
    private static final Set<Integer> FAILURE_STATUS_CODES = Set.of(
            Status.FAILED_TO_SENT.getCode(),
            Status.FAILED_TO_PUBLISH.getCode(),
            Status.FAILED_TO_SEND_TO_ALL_GROUPS.getCode(),
            Status.FAILED_TO_SEND_TO_SOME_GROUPS.getCode(),
            Status.FAILED_TO_BUNDLE.getCode(),
            Status.FAILED_INTEGRITY_CHECK.getCode()
    );

    /**
     * Set of statuses that indicate a bundle is actively being processed.
     * Bundles with these statuses cannot be deleted to prevent data corruption.
     */
    public static final Set<Status> IN_PROGRESS_STATUSES = Set.of(
            Status.BUNDLING,
            Status.SENDING_TO_ENDPOINTS,
            Status.PUBLISHING_BUNDLE
    );

    /**
     * Statuses that are safe to purge (not in-progress).
     * Default statuses used when no status filter is specified for bulk purge.
     */
    public static final Set<Status> SAFE_PURGE_STATUSES = Set.of(
            // Terminal statuses
            Status.SUCCESS,
            Status.SUCCESS_WITH_WARNINGS,
            Status.FAILED_TO_PUBLISH,
            Status.FAILED_TO_BUNDLE,
            Status.FAILED_TO_SENT,
            Status.FAILED_TO_SEND_TO_ALL_GROUPS,
            Status.FAILED_TO_SEND_TO_SOME_GROUPS,
            Status.FAILED_INTEGRITY_CHECK,
            Status.INVALID_TOKEN,
            Status.LICENSE_REQUIRED,
            // Queued status (can cancel)
            Status.WAITING_FOR_PUBLISHING,
            // Intermediate non-blocking statuses
            Status.BUNDLE_REQUESTED,
            Status.BUNDLE_SENT_SUCCESSFULLY,
            Status.RECEIVED_BUNDLE,
            Status.BUNDLE_SAVED_SUCCESSFULLY
    );

    private final BundleAPI bundleAPI;
    private final PublisherAPI publisherAPI;
    private final PublishAuditUtil publishAuditUtil;
    private final EnvironmentAPI environmentAPI;
    private final PublishingEndPointAPI publishingEndPointAPI;
    private final PermissionAPI permissionAPI;

    /**
     * Default constructor using APILocator for dependencies.
     */
    public PublishingJobsHelper() {
        this(APILocator.getBundleAPI(),
             APILocator.getPublisherAPI(),
             PublishAuditUtil.getInstance(),
             APILocator.getEnvironmentAPI(),
             APILocator.getPublisherEndPointAPI(),
             APILocator.getPermissionAPI());
    }

    /**
     * Constructor for testing with dependency injection.
     *
     * @param bundleAPI              Bundle API for retrieving bundle metadata
     * @param publisherAPI           Publisher API for filter lookup
     * @param publishAuditUtil       Utility for asset title resolution
     * @param environmentAPI         Environment API for environment lookup
     * @param publishingEndPointAPI  Publishing endpoint API for endpoint lookup
     * @param permissionAPI          Permission API for permission checks
     */
    @VisibleForTesting
    public PublishingJobsHelper(final BundleAPI bundleAPI,
                                final PublisherAPI publisherAPI,
                                final PublishAuditUtil publishAuditUtil,
                                final EnvironmentAPI environmentAPI,
                                final PublishingEndPointAPI publishingEndPointAPI,
                                final PermissionAPI permissionAPI) {
        this.bundleAPI = bundleAPI;
        this.publisherAPI = publisherAPI;
        this.publishAuditUtil = publishAuditUtil;
        this.environmentAPI = environmentAPI;
        this.publishingEndPointAPI = publishingEndPointAPI;
        this.permissionAPI = permissionAPI;
    }

    /**
     * Transforms a PublishAuditStatus into a PublishingJobView with enriched data.
     * Fetches bundle metadata, resolves filter names, and builds asset previews.
     *
     * @param auditStatus The raw audit status to transform
     * @return A fully populated PublishingJobView
     */
    public PublishingJobView toPublishingJobView(final PublishAuditStatus auditStatus) {
        return toPublishingJobView(auditStatus, new UserNames());
    }

    /**
     * Transforms a PublishAuditStatus into a PublishingJobView, looking user names up through the
     * given memo so a page of rows resolves each user once.
     *
     * @param auditStatus The raw audit status to transform
     * @param names       the user names already looked up for this request
     * @return A fully populated PublishingJobView, with who pushed and created it and where it came from
     */
    public PublishingJobView toPublishingJobView(final PublishAuditStatus auditStatus, final UserNames names) {
        final String bundleId = auditStatus.getBundleId();
        final Bundle bundle = getBundleSafely(bundleId);
        final PublishAuditHistory history = auditStatus.getStatusPojo();
        final Origin origin = origin(history, bundle, names);

        return PublishingJobView.builder()
                .bundleId(bundleId)
                .bundleName(bundle != null ? bundle.getName() : null)
                .status(auditStatus.getStatus())
                .filterName(resolveFilterName(bundle))
                .filterKey(bundle != null ? bundle.getFilterKey() : null)
                .assetCount(auditStatus.getTotalNumberOfAssets())
                .assetPreview(buildAssetPreviews(history))
                .environmentCount(countEnvironments(history))
                .createDate(toInstant(auditStatus.getCreateDate()))
                .statusUpdated(toInstant(auditStatus.getStatusUpdated()))
                .numTries(history != null ? history.getNumTries() : 0)
                .pushedBy(origin.pushedBy)
                .createdBy(origin.createdBy)
                .direction(origin.direction)
                .originHost(origin.originHost)
                .build();
    }

    /**
     * Transforms a synthesized "scheduled" bundle row (from
     * {@link PublisherAPI#getScheduledBundleIds(int, int, String)}) into a PublishingJobView with
     * {@link Status#SCHEDULED}. These bundles have no audit row yet, so the asset/environment counts
     * and dates come from the queue/bundle tables rather than the audit history pojo — which is why
     * they cannot flow through {@link #toPublishingJobView(PublishAuditStatus)}.
     *
     * @param row a scheduled bundle row map (see the DAO method for its keys)
     * @return a PublishingJobView in SCHEDULED status
     */
    public PublishingJobView toScheduledJobView(final Map<String, Object> row) {
        return toScheduledJobView(row, new UserNames());
    }

    /**
     * Transforms a scheduled bundle row into a PublishingJobView, looking user names up through
     * the given memo. A scheduled bundle is always one this server is sending.
     *
     * @param row   a scheduled bundle row map (see the DAO method for its keys)
     * @param names the user names already looked up for this request
     * @return a PublishingJobView in SCHEDULED or BUNDLE_REQUESTED status
     */
    public PublishingJobView toScheduledJobView(final Map<String, Object> row, final UserNames names) {
        final String filterKey = Objects.toString(row.get("filter_key"), null);
        final Instant publishDate = toInstant(DateUtil.asDate(row.get("publish_date")));
        final Instant enteredDate = toInstant(DateUtil.asDate(row.get("entered_date")));
        final boolean due = isDue(publishDate);

        return PublishingJobView.builder()
                .bundleId(Objects.toString(row.get("bundle_id"), null))
                .bundleName(Objects.toString(row.get("bundle_name"), null))
                // Due but not yet picked up: the state the job is about to write. Future: scheduled.
                .status(due ? Status.BUNDLE_REQUESTED : Status.SCHEDULED)
                .filterName(resolveFilterNameByKey(filterKey))
                .filterKey(filterKey)
                .assetCount(NumberUtil.asInt(row.get("asset_count")))
                // No audit history exists yet, so there is no per-asset preview to build.
                .assetPreview(List.of())
                .environmentCount(NumberUtil.asInt(row.get("environment_count")))
                // Due: createDate is the requested publish time (the push, for a "push now").
                // Future: when the assets entered the queue; the run time goes in scheduledPublishDate.
                .createDate(due ? publishDate : (enteredDate != null ? enteredDate : publishDate))
                .statusUpdated(null)
                .numTries(0)
                .scheduledPublishDate(due ? null : publishDate)
                .pushedBy(names.nameOf(Objects.toString(row.get("pushed_by"), null)))
                .createdBy(names.nameOf(Objects.toString(row.get("owner"), null)))
                .direction(PublishingDirection.SENT)
                .build();
    }

    /**
     * A queue-only bundle is due when its publish date is not in the future, judged by the JVM
     * clock, the same one {@code PublisherQueueJob} uses to pick bundles up. Null counts as due.
     */
    private static boolean isDue(final Instant publishDate) {
        return publishDate == null || !publishDate.isAfter(Instant.now());
    }

    /**
     * Parses a comma-separated status string into a list of Status enum values.
     * Invalid status names are logged and skipped.
     *
     * @param statusParam Comma-separated status values (e.g., "SUCCESS,FAILED_TO_PUBLISH")
     * @return List of valid Status enum values, or empty list if input is null/empty
     */
    public List<Status> parseStatuses(final String statusParam) {
        if (!UtilMethods.isSet(statusParam)) {
            return List.of();
        }
        return Arrays.stream(statusParam.split(","))
                .map(String::trim)
                .filter(UtilMethods::isSet)
                .map(this::parseStatusSafely)
                .flatMap(Optional::stream)
                .collect(Collectors.toList());
    }

    /**
     * Validates that all provided status values are valid.
     *
     * @param statusParam Comma-separated status values
     * @return List of invalid status names, or empty list if all are valid
     */
    public List<String> getInvalidStatuses(final String statusParam) {
        if (!UtilMethods.isSet(statusParam)) {
            return List.of();
        }
        return Arrays.stream(statusParam.split(","))
                .map(String::trim)
                .filter(UtilMethods::isSet)
                .filter(name -> parseStatusSafely(name).isEmpty())
                .collect(Collectors.toList());
    }

    /**
     * Gets the list of all valid status names.
     *
     * @return List of valid status names
     */
    public List<String> getValidStatusNames() {
        return Arrays.stream(Status.values())
                .map(Status::name)
                .collect(Collectors.toList());
    }

    /**
     * Checks if any of the provided statuses are in-progress (cannot be purged).
     *
     * @param statuses List of statuses to check
     * @return List of in-progress statuses found (empty if all are safe)
     */
    public List<Status> getInProgressStatuses(final List<Status> statuses) {
        if (statuses == null) {
            return List.of();
        }
        return statuses.stream()
                .filter(IN_PROGRESS_STATUSES::contains)
                .collect(Collectors.toList());
    }

    /**
     * Checks if the given status indicates the bundle is actively being processed.
     * Bundles with in-progress status cannot be deleted to prevent data corruption.
     *
     * @param status The status to check
     * @return true if the bundle is in progress and cannot be deleted
     */
    public boolean isInProgressStatus(final Status status) {
        return status != null && IN_PROGRESS_STATUSES.contains(status);
    }

    /**
     * Who pushed and created a bundle, and whether this server sent or received it (FR-042 to
     * FR-044). A receiver records a bundle's history as one group holding one endpoint, both keyed
     * by where it came from: the sender's host, or the uploader's user id for a bundle uploaded by
     * hand. Any other shape is a bundle this server sends, including one still being prepared,
     * whose history has no endpoints yet. A recorded pusher settles it first: only this server's
     * push and retry paths record one, and a receiver never does, so a bundle a server pushed to
     * itself is still SENT although the receiving side wrote its history last. An unreadable
     * history gives no direction rather than a guess.
     *
     * @param history the bundle's publishing history, or {@code null} when it cannot be read
     * @param bundle  the bundle row, or {@code null} for a received bundle
     * @param names   the user names already looked up for this request
     * @return the origin
     */
    private Origin origin(final PublishAuditHistory history, final Bundle bundle, final UserNames names) {
        if (bundle != null && UtilMethods.isSet(bundle.getPushedBy())) {
            return new Origin(names.nameOf(bundle.getPushedBy()), names.nameOf(bundle.getOwner()),
                    PublishingDirection.SENT, null);
        }
        final String receivedFrom = receivedFrom(history);
        if (receivedFrom != null) {
            final String uploader = names.nameOf(receivedFrom);
            return new Origin(null, uploader, PublishingDirection.RECEIVED, uploader == null ? receivedFrom : null);
        }
        return new Origin(
                bundle != null ? names.nameOf(bundle.getPushedBy()) : null,
                bundle != null ? names.nameOf(bundle.getOwner()) : null,
                history != null ? PublishingDirection.SENT : null,
                null);
    }

    /**
     * Where a received bundle came from, read from the shape of its history.
     *
     * @param history the publishing history, or {@code null}
     * @return the sender's host or the uploader's id, or {@code null} when the bundle was not received
     */
    private static String receivedFrom(final PublishAuditHistory history) {
        final Map<String, Map<String, EndpointDetail>> groups = history != null ? history.getEndpointsMap() : null;
        if (groups == null || groups.size() != 1) {
            return null;
        }
        final Map.Entry<String, Map<String, EndpointDetail>> group = groups.entrySet().iterator().next();
        final Map<String, EndpointDetail> endpoints = group.getValue();
        if (endpoints == null || endpoints.size() != 1) {
            return null;
        }
        final String key = group.getKey();
        return UtilMethods.isSet(key) && key.equals(endpoints.keySet().iterator().next()) ? key : null;
    }

    /** Who pushed and created a bundle and where it came from; any of them may be unknown. */
    private static final class Origin {
        private final String pushedBy;
        private final String createdBy;
        private final PublishingDirection direction;
        private final String originHost;

        private Origin(final String pushedBy, final String createdBy, final PublishingDirection direction,
                       final String originHost) {
            this.pushedBy = pushedBy;
            this.createdBy = createdBy;
            this.direction = direction;
            this.originHost = originHost;
        }
    }

    /**
     * Full names of users, looked up once per request. A page of the queue names the same few
     * users many times, and a value that is not a user id (a sender's host) is looked up once too.
     */
    public static final class UserNames {

        private final Map<String, Optional<String>> names = new HashMap<>();
        private final UserAPI userAPI;

        /**
         * Names users through the system's {@link UserAPI}.
         */
        public UserNames() {
            this(APILocator.getUserAPI());
        }

        /**
         * Names users through the given {@link UserAPI}.
         *
         * @param userAPI where users are read from
         */
        @VisibleForTesting
        UserNames(final UserAPI userAPI) {
            this.userAPI = userAPI;
        }

        /**
         * The full name of a user.
         *
         * @param userId the user id, or {@code null}
         * @return the name, or {@code null} when the id is blank, no such user exists or users
         *         cannot be read; the last case is logged at WARN
         */
        public String nameOf(final String userId) {
            if (!UtilMethods.isSet(userId)) {
                return null;
            }
            return names.computeIfAbsent(userId, id -> {
                try {
                    final User user = userAPI.loadUserById(id);
                    return Optional.ofNullable(user).map(User::getFullName).filter(UtilMethods::isSet);
                } catch (final NoSuchUserException e) {
                    // Expected: a received bundle names its sender's host here, not a user.
                    Logger.debug(PublishingJobsHelper.class, () -> "No user with id " + id);
                    return Optional.empty();
                } catch (final Exception e) {
                    // Kept as empty for this request, so a page logs it once rather than per row.
                    Logger.warnAndDebug(PublishingJobsHelper.class, "Could not read the name of user " + id, e);
                    return Optional.empty();
                }
            }).orElse(null);
        }
    }

    /**
     * Safely retrieves a bundle by ID, returning null if not found or on error.
     */
    private Bundle getBundleSafely(final String bundleId) {
        try {
            return bundleAPI.getBundleById(bundleId);
        } catch (Exception e) {
            Logger.debug(this, e, () -> "Unable to get bundle: " + bundleId);
            return null;
        }
    }

    /**
     * Resolves the human-readable filter name from a bundle's filter key.
     */
    private String resolveFilterName(final Bundle bundle) {
        return bundle == null ? null : resolveFilterNameByKey(bundle.getFilterKey());
    }

    /**
     * Resolves the human-readable filter name from a filter key, falling back to the key itself
     * when no descriptor matches. Returns null for an unset key.
     */
    private String resolveFilterNameByKey(final String filterKey) {
        if (!UtilMethods.isSet(filterKey)) {
            return null;
        }
        try {
            final FilterDescriptor filter = publisherAPI.getFilterDescriptorByKey(filterKey);
            return filter != null ? filter.getTitle() : filterKey;
        } catch (Exception e) {
            Logger.debug(this, e, () -> "Unable to resolve filter: " + filterKey);
            return filterKey;
        }
    }

    /**
     * Builds asset preview list from the audit history.
     * Returns the first 3 assets with their resolved titles.
     */
    private List<AssetPreviewView> buildAssetPreviews(final PublishAuditHistory history) {
        if (history == null || !UtilMethods.isSet(history.getAssets())) {
            return List.of();
        }

        return history.getAssets().entrySet().stream()
                .limit(ASSET_PREVIEW_LIMIT)
                .map(entry -> AssetPreviewView.builder()
                        .id(entry.getKey())
                        .type(normalizeAssetType(entry.getValue()))
                        .title(resolveAssetTitle(entry.getValue(), entry.getKey()))
                        .build())
                .collect(Collectors.toList());
    }

    /**
     * Resolves the human-readable title for an asset.
     * Falls back to the asset type if title cannot be resolved.
     */
    private String resolveAssetTitle(final String assetType, final String assetId) {
        try {
            final String title = publishAuditUtil.getTitle(assetType, assetId);
            return UtilMethods.isSet(title) ? title : assetType;
        } catch (Exception e) {
            Logger.debug(this, e, () -> "Unable to resolve title for " + assetType + ":" + assetId);
            return assetType;
        }
    }

    /**
     * Normalizes asset type to lowercase for consistency.
     */
    private String normalizeAssetType(final String assetType) {
        return UtilMethods.isSet(assetType) ? assetType.toLowerCase() : "unknown";
    }

    /**
     * Counts the number of environment groups from the audit history.
     */
    private int countEnvironments(final PublishAuditHistory history) {
        if (history == null || !UtilMethods.isSet(history.getEndpointsMap())) {
            return 0;
        }
        return history.getEndpointsMap().size();
    }

    /**
     * Safely converts a Date to Instant.
     */
    private Instant toInstant(final Date date) {
        return date != null ? date.toInstant() : null;
    }

    /**
     * Safely parses a status name to Status enum (case-insensitive).
     *
     * @param statusName The status name to parse
     * @return Optional containing the Status if valid, empty otherwise
     */
    private Optional<Status> parseStatusSafely(final String statusName) {
        try {
            return Optional.of(Status.valueOf(statusName.toUpperCase()));
        } catch (IllegalArgumentException e) {
            Logger.warn(this, "Invalid status value: " + statusName);
            return Optional.empty();
        }
    }

    // =========================================================================
    // DETAIL VIEW METHODS - For GET /v1/publishing/{bundleId}
    // =========================================================================

    /**
     * Transforms a PublishAuditStatus into a detailed PublishingJobDetailView
     * with full environment/endpoint breakdown.
     *
     * @param auditStatus The raw audit status to transform
     * @return A fully populated PublishingJobDetailView
     */
    public PublishingJobDetailView toPublishingJobDetailView(final PublishAuditStatus auditStatus) {
        final String bundleId = auditStatus.getBundleId();
        final Bundle bundle = getBundleSafely(bundleId);
        final PublishAuditHistory history = auditStatus.getStatusPojo();
        final Origin origin = origin(history, bundle, new UserNames());

        return PublishingJobDetailView.builder()
                .bundleId(bundleId)
                .bundleName(bundle != null ? bundle.getName() : null)
                .status(auditStatus.getStatus())
                .filterName(resolveFilterName(bundle))
                .filterKey(bundle != null ? bundle.getFilterKey() : null)
                .assetCount(auditStatus.getTotalNumberOfAssets())
                .environments(buildEnvironmentDetails(history))
                .timestamps(buildTimestamps(auditStatus, history))
                .numTries(history != null ? history.getNumTries() : 0)
                .pushedBy(origin.pushedBy)
                .createdBy(origin.createdBy)
                .direction(origin.direction)
                .originHost(origin.originHost)
                .build();
    }

    /**
     * Builds a detail view for a bundle that has no audit row yet. Returns {@code null} when the
     * bundle does not exist, or when it is New and the user is neither its owner nor a CMS
     * Administrator, as the list of unsent bundles does not show them another user's bundle
     * either, so the caller can answer 404.
     *
     * <p>The queue is read once and both cases come from that one read, so a push landing in
     * between cannot show a scheduled bundle as New:</p>
     * <ul>
     *   <li>Scheduled: it was pushed with a publish date and the cron has not picked it up. Only
     *   queue rows with a publish date count, as in the list query. Its status is SCHEDULED while
     *   the date is ahead and BUNDLE_REQUESTED once it is due. The configured target environments
     *   and endpoints are listed with a null per-endpoint status, since nothing has been
     *   attempted yet.</li>
     *   <li>New: it has not been pushed, so none of its queued assets has a publish date. It has
     *   no status, and its create date is the moment its first asset was queued, or null when it
     *   has no assets, since the bundle table keeps no creation date.</li>
     * </ul>
     *
     * @param bundleId the bundle identifier
     * @param user     the user asking for the detail
     * @return the detail view, or null if there is no such bundle or the user may not see it
     * @throws DotPublisherException if the bundle's queued assets cannot be read. It is not
     *                               swallowed, since an empty list would show a Scheduled bundle
     *                               as an empty New one
     * @throws DotDataException      if the bundle or the user's roles cannot be read. A failed
     *                               bundle lookup is not taken for a missing bundle
     */
    public PublishingJobDetailView toQueuedJobDetailView(final String bundleId, final User user)
            throws DotPublisherException, DotDataException {
        final Bundle bundle = bundleAPI.getBundleById(bundleId);
        if (bundle == null) {
            return null;
        }
        // The queue/audit API, distinct from the filter-lookup publisherAPI field
        final List<PublishQueueElement> elements = com.dotcms.publisher.business.PublisherAPI
                .getInstance().getQueueElementsByBundleId(bundleId);
        final List<PublishQueueElement> scheduledElements = elements.stream()
                .filter(element -> element.getPublishDate() != null)
                .collect(Collectors.toList());
        if (!scheduledElements.isEmpty()) {
            return toScheduledJobDetailView(bundle, scheduledElements);
        }
        return isOwnerOrAdmin(bundle, user) ? toUnsentJobDetailView(bundle, elements) : null;
    }

    /**
     * Whether the user owns the bundle or is a CMS Administrator, the rule the list of unsent
     * bundles and the bundle changes apply.
     */
    private static boolean isOwnerOrAdmin(final Bundle bundle, final User user) throws DotDataException {
        return user.getUserId().equals(bundle.getOwner()) || APILocator.getUserAPI().isCMSAdmin(user);
    }

    /**
     * Builds the detail of a scheduled bundle from its queue rows that have a publish date.
     */
    private PublishingJobDetailView toScheduledJobDetailView(final Bundle bundle,
            final List<PublishQueueElement> scheduledElements) {
        final Instant publishDate = toInstant(scheduledElements.get(0).getPublishDate());
        final Instant enteredDate = scheduledElements.stream()
                .map(PublishQueueElement::getEnteredDate)
                .filter(java.util.Objects::nonNull)
                .min(Date::compareTo)
                .map(Date::toInstant)
                .orElse(publishDate);
        final boolean due = isDue(publishDate);
        final UserNames names = new UserNames();

        return PublishingJobDetailView.builder()
                .bundleId(bundle.getId())
                .bundleName(bundle.getName())
                .status(due ? Status.BUNDLE_REQUESTED : Status.SCHEDULED)
                .filterName(resolveFilterName(bundle))
                .filterKey(bundle.getFilterKey())
                .assetCount(scheduledElements.size())
                .environments(buildConfiguredEnvironmentDetails(bundle.getId()))
                .timestamps(TimestampsView.builder()
                        .createDate(due ? publishDate : enteredDate)
                        .build())
                .numTries(0)
                .scheduledPublishDate(due ? null : publishDate)
                .pushedBy(names.nameOf(bundle.getPushedBy()))
                .createdBy(names.nameOf(bundle.getOwner()))
                .direction(PublishingDirection.SENT)
                .build();
    }

    /**
     * Builds the detail of a bundle that has not been pushed yet (New) from its queue rows. It names
     * who created it; nobody has pushed it yet.
     */
    private PublishingJobDetailView toUnsentJobDetailView(final Bundle bundle,
            final List<PublishQueueElement> elements) {
        final Instant firstQueued = elements.stream()
                .map(PublishQueueElement::getEnteredDate)
                .filter(java.util.Objects::nonNull)
                .min(Date::compareTo)
                .map(Date::toInstant)
                .orElse(null);

        return PublishingJobDetailView.builder()
                .bundleId(bundle.getId())
                .bundleName(bundle.getName())
                .filterName(resolveFilterName(bundle))
                .filterKey(bundle.getFilterKey())
                .assetCount(elements.size())
                .createdBy(new UserNames().nameOf(bundle.getOwner()))
                .environments(buildConfiguredEnvironmentDetails(bundle.getId()))
                .timestamps(TimestampsView.builder()
                        .createDate(firstQueued)
                        .build())
                .numTries(0)
                .build();
    }

    /**
     * Lists the bundle's configured target environments and their endpoints with a null per-endpoint
     * status (nothing has been attempted yet for a scheduled bundle).
     */
    private List<EnvironmentDetailView> buildConfiguredEnvironmentDetails(final String bundleId) {
        final List<EnvironmentDetailView> environments = new ArrayList<>();
        try {
            for (final Environment environment : environmentAPI.findEnvironmentsByBundleId(bundleId)) {
                final List<EndpointDetailView> endpoints =
                        publishingEndPointAPI.findSendingEndPointsByEnvironment(environment.getId()).stream()
                                .map(this::buildPendingEndpointDetailView)
                                .collect(Collectors.toList());
                environments.add(EnvironmentDetailView.builder()
                        .id(environment.getId())
                        .name(environment.getName() != null ? environment.getName() : environment.getId())
                        .endpoints(endpoints)
                        .build());
            }
        } catch (Exception e) {
            Logger.debug(this, e, () -> "Unable to build environments for scheduled bundle: " + bundleId);
        }
        return environments;
    }

    /**
     * Builds an endpoint detail view for a not-yet-attempted (scheduled) endpoint: connection
     * metadata only, with a null status and no message/stack trace.
     */
    private EndpointDetailView buildPendingEndpointDetailView(final PublishingEndPoint endpoint) {
        return EndpointDetailView.builder()
                .id(endpoint.getId())
                .serverName(endpoint.getServerName() != null ? endpoint.getServerName().toString() : endpoint.getId())
                .address(endpoint.getAddress() != null ? endpoint.getAddress() : "")
                .port(endpoint.getPort() != null ? endpoint.getPort() : "")
                .protocol(endpoint.getProtocol() != null ? endpoint.getProtocol() : "")
                .status(null)
                .statusMessage(null)
                .stackTrace(null)
                .build();
    }

    /**
     * Builds the list of environment details with their endpoints from the audit history.
     *
     * @param history The audit history containing endpoint map
     * @return List of environment detail views
     */
    private List<EnvironmentDetailView> buildEnvironmentDetails(final PublishAuditHistory history) {
        if (history == null || !UtilMethods.isSet(history.getEndpointsMap())) {
            return List.of();
        }

        final List<EnvironmentDetailView> environments = new ArrayList<>();

        for (final Map.Entry<String, Map<String, EndpointDetail>> groupEntry :
                history.getEndpointsMap().entrySet()) {

            final String environmentId = groupEntry.getKey();
            final Environment environment = getEnvironmentSafely(environmentId);

            final List<EndpointDetailView> endpoints = groupEntry.getValue().entrySet().stream()
                    .map(endpointEntry -> buildEndpointDetailView(
                            endpointEntry.getKey(),
                            endpointEntry.getValue()))
                    .collect(Collectors.toList());

            environments.add(EnvironmentDetailView.builder()
                    .id(environmentId)
                    .name(environment != null ? environment.getName() : environmentId)
                    .endpoints(endpoints)
                    .build());
        }

        return environments;
    }

    /**
     * Builds the endpoint detail view from an endpoint ID and its status detail.
     *
     * @param endpointId The endpoint identifier
     * @param detail     The endpoint status detail
     * @return Endpoint detail view
     */
    private EndpointDetailView buildEndpointDetailView(final String endpointId,
                                                       final EndpointDetail detail) {
        final PublishingEndPoint endpoint = getEndpointSafely(endpointId);
        final Status statusEnum = detail != null
                ? PublishAuditStatus.getStatusObjectByCode(detail.getStatus())
                : null;

        return EndpointDetailView.builder()
                .id(endpointId)
                .serverName(endpoint != null && endpoint.getServerName() != null
                        ? endpoint.getServerName().toString()
                        : endpointId)
                .address(endpoint != null ? endpoint.getAddress() : "")
                .port(endpoint != null ? endpoint.getPort() : "")
                .protocol(endpoint != null ? endpoint.getProtocol() : "")
                .status(statusEnum)
                .statusMessage(detail != null ? detail.getInfo() : null)
                .stackTrace(shouldIncludeStackTrace(detail) ? detail.getStackTrace() : null)
                .build();
    }

    /**
     * Determines whether to include the stack trace in the response.
     * Stack traces are only included for failure statuses.
     *
     * @param detail The endpoint detail
     * @return true if stack trace should be included
     */
    private boolean shouldIncludeStackTrace(final EndpointDetail detail) {
        if (detail == null || !UtilMethods.isSet(detail.getStackTrace())) {
            return false;
        }
        return FAILURE_STATUS_CODES.contains(detail.getStatus());
    }

    /**
     * Builds the timestamps view from audit status and history.
     *
     * @param auditStatus The audit status
     * @param history     The audit history
     * @return Timestamps view
     */
    private TimestampsView buildTimestamps(final PublishAuditStatus auditStatus,
                                           final PublishAuditHistory history) {
        return TimestampsView.builder()
                .bundleStart(history != null ? toInstant(history.getBundleStart()) : null)
                .bundleEnd(history != null ? toInstant(history.getBundleEnd()) : null)
                .publishStart(history != null ? toInstant(history.getPublishStart()) : null)
                .publishEnd(history != null ? toInstant(history.getPublishEnd()) : null)
                .createDate(toInstant(auditStatus.getCreateDate()))
                .statusUpdated(toInstant(auditStatus.getStatusUpdated()))
                .build();
    }

    /**
     * Safely retrieves an environment by ID, returning null if not found or on error.
     *
     * @param environmentId The environment ID
     * @return Environment or null
     */
    private Environment getEnvironmentSafely(final String environmentId) {
        try {
            return environmentAPI.findEnvironmentById(environmentId);
        } catch (Exception e) {
            Logger.debug(this, e, () -> "Unable to get environment: " + environmentId);
            return null;
        }
    }

    /**
     * Safely retrieves a publishing endpoint by ID, returning null if not found or on error.
     *
     * @param endpointId The endpoint ID
     * @return PublishingEndPoint or null
     */
    private PublishingEndPoint getEndpointSafely(final String endpointId) {
        try {
            return publishingEndPointAPI.findEndPointById(endpointId);
        } catch (Exception e) {
            Logger.debug(this, e, () -> "Unable to get endpoint: " + endpointId);
            return null;
        }
    }

    // =========================================================================
    // PUSH BUNDLE HELPER METHODS - For POST /v1/publishing/push/{bundleId}
    // =========================================================================

    /**
     * Parses an ISO 8601 date string with timezone offset to a Date object.
     *
     * <p>Accepts formats like:
     * <ul>
     *   <li>{@code 2025-03-15T14:30:00-05:00} (Eastern Time)</li>
     *   <li>{@code 2025-03-15T19:30:00+00:00} (UTC)</li>
     *   <li>{@code 2025-03-15T19:30:00Z} (UTC with Z)</li>
     * </ul>
     *
     * @param dateStr The ISO 8601 date string to parse
     * @return The parsed Date, or null if dateStr is null/empty
     * @throws BadRequestException if the date format is invalid
     */
    public Date parseISO8601Date(final String dateStr) {
        if (!UtilMethods.isSet(dateStr)) {
            throw new BadRequestException("Date is required and cannot be null or empty");
        }
        try {
            final OffsetDateTime odt = OffsetDateTime.parse(dateStr, DateTimeFormatter.ISO_OFFSET_DATE_TIME);
            return Date.from(odt.toInstant());
        } catch (DateTimeParseException e) {
            throw new BadRequestException(String.format(
                    "Invalid date format: '%s'. Expected ISO 8601 with timezone offset (e.g., 2025-03-15T14:30:00-05:00)",
                    dateStr));
        }
    }

    /**
     * Validates environment IDs and checks user permissions.
     *
     * <p>For each environment ID:
     * <ul>
     *   <li>Looks up the environment by ID</li>
     *   <li>Checks if the user has PERMISSION_USE on the environment</li>
     *   <li>Adds valid environments to the result list</li>
     * </ul>
     *
     * @param environmentIds List of environment IDs to validate
     * @param user           The user performing the operation
     * @return List of valid Environment objects the user has permission to use
     * @throws ForbiddenException if the user lacks permission on all environments
     */
    public List<Environment> validateEnvironmentPermissions(final List<String> environmentIds,
                                                             final User user) {
        if (!UtilMethods.isSet(environmentIds) || environmentIds.isEmpty()) {
            return List.of();
        }

        final List<Environment> validEnvironments = new ArrayList<>();
        final List<String> noPermissionEnvs = new ArrayList<>();

        for (final String envId : environmentIds) {
            try {
                final Environment environment = environmentAPI.findEnvironmentById(envId);
                if (environment == null) {
                    Logger.warn(this, String.format("Environment not found: %s", envId));
                    continue;
                }

                if (permissionAPI.doesUserHavePermission(environment, PermissionAPI.PERMISSION_USE, user)) {
                    validEnvironments.add(environment);
                } else {
                    noPermissionEnvs.add(envId);
                    Logger.debug(this, () -> String.format("User '%s' lacks PERMISSION_USE on environment '%s'",
                            user.getUserId(), envId));
                }
            } catch (Exception e) {
                Logger.warn(this, String.format("Error checking environment '%s': %s", envId, e.getMessage()));
            }
        }

        // If user lacks permission on ALL requested environments, throw Forbidden
        if (validEnvironments.isEmpty() && !noPermissionEnvs.isEmpty()) {
            throw new ForbiddenException(String.format(
                    "User lacks permission on environment(s): %s",
                    String.join(", ", noPermissionEnvs)));
        }

        return validEnvironments;
    }
}
