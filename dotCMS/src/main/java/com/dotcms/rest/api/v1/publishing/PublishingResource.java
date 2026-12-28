package com.dotcms.rest.api.v1.publishing;

import com.dotcms.api.system.event.message.MessageSeverity;
import com.dotcms.api.system.event.message.SystemMessageEventUtil;
import com.dotcms.api.system.event.message.builder.SystemMessageBuilder;
import com.dotcms.concurrent.DotConcurrentFactory;
import com.dotcms.concurrent.DotSubmitter;
import com.dotcms.publisher.bundle.bean.Bundle;
import com.dotcms.publisher.bundle.business.BundleAPI;
import com.dotcms.publisher.bundle.business.BundleDeleteResult;
import com.dotcms.publisher.business.DotPublisherException;
import com.dotcms.publisher.business.PublishAuditAPI;
import com.dotcms.publisher.business.PublishAuditStatus;
import com.dotcms.publisher.business.PublishAuditStatus.Status;
import com.dotcms.publisher.business.PublisherAPI.QueuedTier;
import com.dotcms.publisher.environment.bean.Environment;
import com.dotcms.publishing.FilterDescriptor;
import com.dotcms.publishing.PublisherConfig.DeliveryStrategy;
import com.dotcms.rest.InitDataObject;
import com.dotcms.rest.Pagination;
import com.dotcms.rest.WebResource;
import com.dotcms.rest.annotation.NoCache;
import com.dotcms.rest.annotation.SwaggerCompliant;
import com.dotcms.rest.exception.BadRequestException;
import com.dotcms.rest.exception.ConflictException;
import com.dotcms.rest.exception.NotFoundException;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.common.db.DotConnect;
import com.dotmarketing.db.LocalTransaction;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.util.DateUtil;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.PortletID;
import com.dotmarketing.util.UtilMethods;
import com.google.common.annotations.VisibleForTesting;
import com.liferay.portal.model.User;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.parameters.RequestBody;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.vavr.Lazy;
import org.glassfish.jersey.server.JSONP;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.ws.rs.*;
import javax.ws.rs.core.Context;
import javax.ws.rs.core.MediaType;

import javax.ws.rs.core.Response;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * REST Resource for viewing and managing publishing jobs.
 * Provides endpoints for listing publishing jobs with filtering, pagination,
 * and asset preview capabilities.
 *
 * <p>This resource unifies data from the publishing audit table and bundle
 * metadata to provide a comprehensive view of publishing operations.</p>
 *
 * @author hassandotcms
 * @since Jan 2026
 */
@Path("/v1/publishing")
@SwaggerCompliant(value = "Content and asset management APIs", batch = 2)
@Tag(name = "Publishing", description = "Push publishing job management endpoints")
public class PublishingResource {

    /** Portlets that give access to these operations: {@code publishing-queue} or {@code publishing-queue-beta}. */
    private static final List<String> PUBLISHING_QUEUE_PORTLETS =
            List.of(PortletID.PUBLISHING_QUEUE.toString(), PortletID.PUBLISHING_QUEUE_BETA.toString());
    private static final int DEFAULT_PAGE = 1;
    private static final int DEFAULT_PER_PAGE = 50;
    private static final int MAX_PER_PAGE = 500;
    private static final Pattern BUNDLE_ID_PATTERN = Pattern.compile("^[a-zA-Z0-9_-]+$");

    private final WebResource webResource;
    private final Lazy<PublishAuditAPI> publishAuditAPI;
    private final Lazy<BundleAPI> bundleAPI;
    private final Lazy<com.dotcms.publishing.PublisherAPI> publisherAPI;
    private final Lazy<com.dotcms.publisher.business.PublisherAPI> publisherQueueAPI;
    private final PublishingJobsHelper publishingJobsHelper;
    private final PublishingRetryHelper publishingRetryHelper;

    /**
     * Default constructor for JAX-RS.
     */
    public PublishingResource() {
        this(new WebResource(),
             Lazy.of(PublishAuditAPI::getInstance),
             Lazy.of(APILocator::getBundleAPI),
             Lazy.of(APILocator::getPublisherAPI),
             Lazy.of(com.dotcms.publisher.business.PublisherAPI::getInstance),
             new PublishingJobsHelper(),
             new PublishingRetryHelper());
    }

    /**
     * Constructor for testing with dependency injection.
     *
     * @param webResource            Web resource for authentication
     * @param publishAuditAPI        Audit API for retrieving publishing status
     * @param bundleAPI              Bundle API for bundle operations
     * @param publisherAPI           Publisher API for filter lookup
     * @param publisherQueueAPI      Publisher Queue API for bundle queue operations
     * @param publishingJobsHelper   Helper for transforming data to views
     * @param publishingRetryHelper  Helper for retry operations
     */
    @VisibleForTesting
    public PublishingResource(final WebResource webResource,
                              final Lazy<PublishAuditAPI> publishAuditAPI,
                              final Lazy<BundleAPI> bundleAPI,
                              final Lazy<com.dotcms.publishing.PublisherAPI> publisherAPI,
                              final Lazy<com.dotcms.publisher.business.PublisherAPI> publisherQueueAPI,
                              final PublishingJobsHelper publishingJobsHelper,
                              final PublishingRetryHelper publishingRetryHelper) {
        this.webResource = webResource;
        this.publishAuditAPI = publishAuditAPI;
        this.bundleAPI = bundleAPI;
        this.publisherAPI = publisherAPI;
        this.publisherQueueAPI = publisherQueueAPI;
        this.publishingJobsHelper = publishingJobsHelper;
        this.publishingRetryHelper = publishingRetryHelper;
    }

    /**
     * Returns a paginated list of publishing jobs with optional filtering.
     *
     * <p>This endpoint provides a unified view of publishing operations including
     * both completed (audit) and pending (queue) bundles. Results can be filtered
     * by status and/or bundle name/ID.</p>
     *
     * <h3>Usage Examples:</h3>
     * <ul>
     *   <li>Audit view: {@code ?status=SUCCESS,FAILED_TO_PUBLISH,SUCCESS_WITH_WARNINGS}</li>
     *   <li>Queue view: {@code ?status=WAITING_FOR_PUBLISHING}</li>
     *   <li>In-progress: {@code ?status=BUNDLING,SENDING_TO_ENDPOINTS,PUBLISHING_BUNDLE}</li>
     *   <li>All bundles: (omit status parameter)</li>
     *   <li>Search by name: {@code ?filter=staging}</li>
     * </ul>
     *
     * <p>The caller needs the {@code publishing-queue} or {@code publishing-queue-beta} portlet.</p>
     *
     * @param request   The HTTP request
     * @param response  The HTTP response
     * @param page      Page number (starts from 1, default: 1)
     * @param perPage   Results per page (1-500, default: 50)
     * @param filter    Case-insensitive partial match on bundle_id and bundle name
     * @param status    Comma-separated status values to filter by
     * @return Paginated list of publishing jobs with metadata
     */
    @Operation(
            summary = "List publishing jobs",
            description = "Returns a paginated list of publishing jobs combining audit status " +
                    "and bundle metadata. Supports filtering by status and bundle name/ID. " +
                    "Each job includes asset preview (first 3 assets), environment count, and timing information."
    )
    @ApiResponses(value = {
            @ApiResponse(
                    responseCode = "200",
                    description = "Publishing jobs retrieved successfully",
                    content = @Content(
                            mediaType = MediaType.APPLICATION_JSON,
                            schema = @Schema(implementation = ResponseEntityPublishingJobsView.class)
                    )
            ),
            @ApiResponse(
                    responseCode = "400",
                    description = "Invalid request parameters (e.g., invalid status value, pagination out of range)",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON)
            ),
            @ApiResponse(
                    responseCode = "401",
                    description = "Unauthorized - authentication required, or no access to the Publishing Queue portlet",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON)
            ),
            @ApiResponse(
                    responseCode = "403",
                    description = "Forbidden - insufficient permissions",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON)
            )
    })
    @GET
    @JSONP
    @NoCache
    @Produces({MediaType.APPLICATION_JSON, "application/javascript"})
    public ResponseEntityPublishingJobsView listPublishingJobs(
            @Parameter(hidden = true) @Context final HttpServletRequest request,
            @Parameter(hidden = true) @Context final HttpServletResponse response,
            @Parameter(
                    description = "Page number (starts from 1)",
                    example = "1"
            )
            @QueryParam("page") @DefaultValue("1") final int page,
            @Parameter(
                    description = "Results per page (1-500)",
                    example = "50"
            )
            @QueryParam("per_page") @DefaultValue("50") final int perPage,
            @Parameter(
                    description = "Case-insensitive partial match filter on bundle_id and bundle name",
                    example = "staging"
            )
            @QueryParam("filter") final String filter,
            @Parameter(
                    description = "Comma-separated status values to filter (e.g., SUCCESS,FAILED_TO_PUBLISH). " +
                            "Valid values: SCHEDULED, BUNDLE_REQUESTED, WAITING_FOR_PUBLISHING, BUNDLING, " +
                            "SENDING_TO_ENDPOINTS, PUBLISHING_BUNDLE, BUNDLE_SENT_SUCCESSFULLY, " +
                            "RECEIVED_BUNDLE, BUNDLE_SAVED_SUCCESSFULLY, SUCCESS, " +
                            "SUCCESS_WITH_WARNINGS, FAILED_TO_BUNDLE, FAILED_TO_SENT, " +
                            "FAILED_TO_SEND_TO_ALL_GROUPS, FAILED_TO_SEND_TO_SOME_GROUPS, " +
                            "FAILED_TO_PUBLISH, FAILED_INTEGRITY_CHECK, INVALID_TOKEN, " +
                            "LICENSE_REQUIRED. SCHEDULED = bundles pushed with a future publishDate " +
                            "not yet picked up by the publisher cron. BUNDLE_REQUESTED also includes " +
                            "queued bundles whose publishDate is already due but that the publisher " +
                            "has not picked up yet.",
                    example = "SUCCESS,FAILED_TO_PUBLISH"
            )
            @QueryParam("status") final String status) throws DotPublisherException {

        // Initialize request context and authenticate user
        new WebResource.InitBuilder(webResource)
                .requiredBackendUser(true)
                .requiredPortlet(PUBLISHING_QUEUE_PORTLETS.toArray(String[]::new))
                .requiredFrontendUser(false)
                .requestAndResponse(request, response)
                .rejectWhenNoUser(true)
                .init();

        // Validate status parameter if provided
        if (UtilMethods.isSet(status)) {
            final List<String> invalidStatuses = publishingJobsHelper.getInvalidStatuses(status);
            if (!invalidStatuses.isEmpty()) {
                throw new BadRequestException(
                        String.format("Invalid status value(s): %s. Valid values: %s",
                                String.join(", ", invalidStatuses),
                                String.join(", ", publishingJobsHelper.getValidStatusNames())));
            }
        }

        // Validate pagination parameters
        if (page < 1) {
            throw new BadRequestException("Page must be 1 or greater (got: " + page + ")");
        }
        if (perPage < 1 || perPage > MAX_PER_PAGE) {
            throw new BadRequestException(String.format(
                    "per_page must be between 1 and %d (got: %d)", MAX_PER_PAGE, perPage));
        }
        
        final int offset = (page - 1) * perPage;

        // Parse status filter
        final List<Status> statusList = publishingJobsHelper.parseStatuses(status);

        // The result set is the union of two sources: the synthetic SCHEDULED tier (bundles pushed
        // with a future date, not yet picked up by the cron — read from publishing_queue) and the
        // audit tier (everything with a publishing_queue_audit row). SCHEDULED is not a persisted
        // audit status, so it must be stripped before querying the audit table.
        final boolean statusFilterProvided = UtilMethods.isSet(status);
        final List<Status> auditStatusList = statusList.stream()
                .filter(s -> s != Status.SCHEDULED)
                .collect(Collectors.toList());
        // Queue-only bundles (no audit row yet) come in two tiers: publish date still ahead ->
        // SCHEDULED; publish date already due but not yet picked up by the job -> BUNDLE_REQUESTED,
        // the status the job writes first when it does pick the bundle up (#37449).
        final boolean wantsFuture = !statusFilterProvided || statusList.contains(Status.SCHEDULED);
        final boolean wantsDue = !statusFilterProvided || statusList.contains(Status.BUNDLE_REQUESTED);
        // When a status filter is given that resolves to no audit statuses (e.g. ?status=SCHEDULED),
        // the audit tier must return nothing — NOT everything (empty list = "all statuses").
        final boolean wantsAudit = !statusFilterProvided || !auditStatusList.isEmpty();

        final com.dotcms.publisher.business.PublisherAPI queueAPI =
                com.dotcms.publisher.business.PublisherAPI.getInstance();
        final int futureTotal = wantsFuture ? queueAPI.countScheduledBundleIds(filter, QueuedTier.FUTURE) : 0;
        final int dueTotal = wantsDue ? queueAPI.countScheduledBundleIds(filter, QueuedTier.DUE) : 0;
        final int scheduledTotal = futureTotal + dueTotal;
        final int auditTotal = wantsAudit
                ? publishAuditAPI.get().countPublishAuditStatus(filter, auditStatusList) : 0;
        final int totalCount = scheduledTotal + auditTotal;

        // Contiguous-tier paging: the future block occupies [0, futureTotal), the due block
        // [futureTotal, scheduledTotal), the audit block follows. Exact offset math, no interleaving.
        final List<PublishingJobView> jobs = new ArrayList<>();
        // Each user is named once per page, however many of its rows they pushed or created.
        final PublishingJobsHelper.UserNames names = new PublishingJobsHelper.UserNames();

        if (wantsFuture && offset < futureTotal) {
            final int futureLimit = Math.min(perPage, futureTotal - offset);
            queueAPI.getScheduledBundleIds(futureLimit, offset, filter, QueuedTier.FUTURE).stream()
                    .map(row -> publishingJobsHelper.toScheduledJobView(row, names))
                    .forEach(jobs::add);
        }

        if (wantsDue && jobs.size() < perPage && offset < scheduledTotal) {
            final int dueOffset = Math.max(0, offset - futureTotal);
            final int dueLimit = Math.min(perPage - jobs.size(), dueTotal - dueOffset);
            if (dueLimit > 0) {
                queueAPI.getScheduledBundleIds(dueLimit, dueOffset, filter, QueuedTier.DUE).stream()
                        .map(row -> publishingJobsHelper.toScheduledJobView(row, names))
                        .forEach(jobs::add);
            }
        }

        final int remaining = perPage - jobs.size();
        if (wantsAudit && remaining > 0) {
            final int auditOffset = Math.max(0, offset - scheduledTotal);
            publishAuditAPI.get().getPublishAuditStatus(
                            remaining, auditOffset, PublishingJobsHelper.ASSET_PREVIEW_LIMIT,
                            filter, auditStatusList).stream()
                    .map(auditStatus -> publishingJobsHelper.toPublishingJobView(auditStatus, names))
                    .forEach(jobs::add);
        }

        // Build pagination metadata
        final Pagination pagination = new Pagination.Builder()
                .currentPage(page)
                .perPage(perPage)
                .totalEntries(totalCount)
                .build();

        Logger.debug(this, () -> String.format(
                "Listed %d publishing jobs (page %d, total %d) with filter='%s', status='%s'",
                jobs.size(), page, totalCount, filter, status));

        return new ResponseEntityPublishingJobsView(jobs, pagination);
    }

    /**
     * Returns detailed status, endpoints, and timestamps for a specific publishing bundle.
     *
     * <p>This endpoint provides complete environment/endpoint breakdown with individual
     * success/failure status, error messages, and stack traces for failed endpoints. A bundle
     * that has not been pushed yet (New) is returned with a null status.</p>
     *
     * <p>The caller needs the {@code publishing-queue} or {@code publishing-queue-beta} portlet. A
     * New bundle is shown only to its owner and to CMS Administrators; anyone else gets 404, as
     * the list of unsent bundles does not show it to them either.</p>
     *
     * @param request   The HTTP request
     * @param response  The HTTP response
     * @param bundleId  The bundle identifier
     * @return Detailed publishing job view with environment/endpoint breakdown
     */
    @Operation(
            summary = "Get publishing job details",
            description = "Returns detailed status, environments, endpoints, and timestamps " +
                    "for a specific publishing bundle. Includes per-endpoint success/failure " +
                    "status with error messages and stack traces for failed endpoints. A bundle that " +
                    "has not been pushed yet is returned with a null status, and only to its owner " +
                    "or a CMS Administrator."
    )
    @ApiResponses(value = {
            @ApiResponse(
                    responseCode = "200",
                    description = "Publishing job details retrieved successfully",
                    content = @Content(
                            mediaType = MediaType.APPLICATION_JSON,
                            schema = @Schema(implementation = ResponseEntityPublishingJobDetailView.class)
                    )
            ),
            @ApiResponse(
                    responseCode = "400",
                    description = "Invalid bundle ID format",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON)
            ),
            @ApiResponse(
                    responseCode = "401",
                    description = "Unauthorized - authentication required, or no access to the Publishing Queue portlet",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON)
            ),
            @ApiResponse(
                    responseCode = "403",
                    description = "Forbidden - insufficient permissions",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON)
            ),
            @ApiResponse(
                    responseCode = "404",
                    description = "Bundle not found in either the publishing audit history or the bundle table, " +
                            "or a bundle not pushed yet that the user neither owns nor administers",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON)
            )
    })
    @GET
    @Path("/{bundleId}")
    @JSONP
    @NoCache
    @Produces({MediaType.APPLICATION_JSON, "application/javascript"})
    public ResponseEntityPublishingJobDetailView getPublishingJobDetails(
            @Parameter(hidden = true) @Context final HttpServletRequest request,
            @Parameter(hidden = true) @Context final HttpServletResponse response,
            @Parameter(
                    description = "Bundle identifier",
                    required = true,
                    example = "01KJWNJM2C67DM56GHBJ4S7B89"
            )
            @PathParam("bundleId") final String bundleId) throws DotPublisherException, DotDataException {

        // Initialize request context and authenticate user
        final User user = new WebResource.InitBuilder(webResource)
                .requiredBackendUser(true)
                .requiredPortlet(PUBLISHING_QUEUE_PORTLETS.toArray(String[]::new))
                .requiredFrontendUser(false)
                .requestAndResponse(request, response)
                .rejectWhenNoUser(true)
                .init()
                .getUser();

        // Validate bundleId
        validateBundleId(bundleId);

        // Retrieve audit status
        final PublishAuditStatus auditStatus = publishAuditAPI.get()
                .getPublishAuditStatus(bundleId);

        // No audit row may mean the bundle is queued but not yet picked up by the cron: SCHEDULED if
        // its publish date is still ahead, BUNDLE_REQUESTED if it is already due (#37449). Build a
        // synthetic detail from the queue/bundle tables. A bundle that is not scheduled either has
        // not been pushed yet (New) and gets a detail with no status, shown only to its owner or a
        // CMS Administrator, the users DELETE lets remove it. 404 when there is no bundle, or for
        // anyone else's New bundle.
        if (auditStatus == null) {
            final PublishingJobDetailView detail = publishingJobsHelper.toQueuedJobDetailView(bundleId, user);
            if (detail == null) {
                throw new NotFoundException(String.format("Bundle not found: %s", bundleId));
            }
            return new ResponseEntityPublishingJobDetailView(detail);
        }

        // Transform to detailed view
        final PublishingJobDetailView detailView = publishingJobsHelper.toPublishingJobDetailView(auditStatus);

        Logger.debug(this, () -> String.format(
                "Retrieved publishing job details for bundle '%s' with status '%s'",
                bundleId, auditStatus.getStatus()));

        return new ResponseEntityPublishingJobDetailView(detailView);
    }

    /**
     * Deletes a specific publishing job/bundle.
     *
     * <p>This endpoint removes a bundle from the publishing queue. It is designed for
     * canceling queued/scheduled publishes or cleaning up terminal state bundles.
     * Bundles that are actively publishing cannot be deleted to prevent data inconsistency.</p>
     *
     * <h3>Deletable Statuses:</h3>
     * <ul>
     *   <li>Terminal: SUCCESS, FAILED_TO_PUBLISH, FAILED_TO_BUNDLE, etc.</li>
     *   <li>Queued: WAITING_FOR_PUBLISHING</li>
     *   <li>SCHEDULED: cancels a future-dated push (removes its publishing_queue rows)</li>
     * </ul>
     *
     * <h3>Non-Deletable Statuses (409 Conflict):</h3>
     * <ul>
     *   <li>BUNDLING - Creating bundle archive</li>
     *   <li>SENDING_TO_ENDPOINTS - Transmitting to targets</li>
     *   <li>PUBLISHING_BUNDLE - Applying at receiver</li>
     * </ul>
     *
     * <p>The caller needs the {@code publishing-queue} or {@code publishing-queue-beta} portlet.</p>
     *
     * @param request   The HTTP request
     * @param response  The HTTP response
     * @param bundleId  The bundle identifier to delete
     * @return Success message on deletion
     */
    @Operation(
            summary = "Delete a publishing job",
            description = "Removes a specific bundle from the publishing queue. " +
                    "Cannot delete bundles that are actively publishing (BUNDLING, SENDING_TO_ENDPOINTS, PUBLISHING_BUNDLE)."
    )
    @ApiResponses(value = {
            @ApiResponse(
                    responseCode = "200",
                    description = "Bundle deleted successfully",
                    content = @Content(
                            mediaType = MediaType.APPLICATION_JSON,
                            schema = @Schema(type = "object",
                                    description = "Success response with message",
                                    example = "{\"message\": \"Bundle deleted successfully\"}")
                    )
            ),
            @ApiResponse(
                    responseCode = "401",
                    description = "Unauthorized - authentication required, or no access to the Publishing Queue portlet",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON)
            ),
            @ApiResponse(
                    responseCode = "403",
                    description = "Forbidden - insufficient permissions",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON)
            ),
            @ApiResponse(
                    responseCode = "404",
                    description = "Bundle not found in either the publishing audit history or the bundle table",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON)
            ),
            @ApiResponse(
                    responseCode = "409",
                    description = "Cannot delete bundle while publishing is in progress",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON)
            )
    })
    @DELETE
    @Path("/{bundleId}")
    @JSONP
    @NoCache
    @Produces({MediaType.APPLICATION_JSON, "application/javascript"})
    public Response deletePublishingJob(
            @Parameter(hidden = true) @Context final HttpServletRequest request,
            @Parameter(hidden = true) @Context final HttpServletResponse response,
            @Parameter(
                    description = "Bundle identifier",
                    required = true,
                    example = "01KJWNJM2C67DM56GHBJ4S7B89"
            )
            @PathParam("bundleId") final String bundleId) throws DotDataException, DotPublisherException {

        // Initialize request context and authenticate user (requires backend user)
        final InitDataObject initData = new WebResource.InitBuilder(webResource)
                .requiredBackendUser(true)
                .requiredPortlet(PUBLISHING_QUEUE_PORTLETS.toArray(String[]::new))
                .requiredFrontendUser(false)
                .requestAndResponse(request, response)
                .rejectWhenNoUser(true)
                .init();

        final User user = initData.getUser();

        // Validate bundleId
        validateBundleId(bundleId);

        // Check if bundle exists (either in bundle table or audit table)
        final Bundle bundle = bundleAPI.get().getBundleById(bundleId);
        final PublishAuditStatus auditStatus = publishAuditAPI.get().getPublishAuditStatus(bundleId);

        if (bundle == null && auditStatus == null) {
            throw new NotFoundException(String.format("Bundle not found: %s", bundleId));
        }

        // Check if bundle is in-progress (cannot delete)
        if (auditStatus != null && publishingJobsHelper.isInProgressStatus(auditStatus.getStatus())) {
            throw new ConflictException(String.format(
                    "Cannot delete bundle while publishing is in progress (status: %s). " +
                    "Wait for publish to complete or fail.",
                    auditStatus.getStatus().name()));
        }

        // Delete bundle and all dependencies
        bundleAPI.get().deleteBundleAndDependencies(bundleId, user);

        Logger.info(this, String.format("Deleted publishing job '%s' by user '%s'",
                bundleId, user.getUserId()));

        return Response.ok(Map.of("message", "Bundle deleted successfully")).build();
    }

    /**
     * Retries failed or successful bundles by re-queueing them for publishing.
     *
     * <p>This endpoint supports bulk operations, allowing multiple bundles to be retried
     * in a single request. Each bundle is processed independently, with per-bundle
     * success/failure results returned in the response.</p>
     *
     * <h3>Retryable Statuses:</h3>
     * <ul>
     *   <li>SUCCESS - Re-publish successful bundles (force push auto-enabled)</li>
     *   <li>SUCCESS_WITH_WARNINGS - Re-publish with warnings (force push auto-enabled)</li>
     *   <li>FAILED_TO_PUBLISH - Retry failed publishing</li>
     *   <li>FAILED_TO_SEND_TO_ALL_GROUPS - Retry when all endpoints failed</li>
     *   <li>FAILED_TO_SEND_TO_SOME_GROUPS - Retry when some endpoints failed</li>
     *   <li>FAILED_TO_SENT - Retry send failures</li>
     * </ul>
     *
     * <h3>Non-Retryable Statuses:</h3>
     * <ul>
     *   <li>BUNDLING - Bundle creation in progress</li>
     *   <li>SENDING_TO_ENDPOINTS - Transfer in progress</li>
     *   <li>WAITING_FOR_PUBLISHING - Already queued</li>
     * </ul>
     *
     * <p>The caller needs the {@code publishing-queue} or {@code publishing-queue-beta} portlet.</p>
     *
     * @param request   The HTTP request
     * @param response  The HTTP response
     * @param form      Request body containing bundleIds, forcePush, and deliveryStrategy
     * @return Per-bundle retry results
     */
    @Operation(
            summary = "Retry failed or successful bundles",
            description = "Re-attempts sending bundles that were previously pushed but failed, " +
                    "partially failed, or succeeded but need re-synchronization. " +
                    "Supports bulk operations with per-bundle results."
    )
    @ApiResponses(value = {
            @ApiResponse(
                    responseCode = "200",
                    description = "Retry operation completed (check individual results for success/failure)",
                    content = @Content(
                            mediaType = MediaType.APPLICATION_JSON,
                            schema = @Schema(implementation = ResponseEntityRetryBundlesView.class)
                    )
            ),
            @ApiResponse(
                    responseCode = "400",
                    description = "Invalid request parameters (e.g., empty bundleIds, invalid deliveryStrategy)",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON)
            ),
            @ApiResponse(
                    responseCode = "401",
                    description = "Unauthorized - authentication required, or no access to the Publishing Queue portlet",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON)
            ),
            @ApiResponse(
                    responseCode = "403",
                    description = "Forbidden - insufficient permissions",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON)
            )
    })
    @POST
    @Path("/retry")
    @JSONP
    @NoCache
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces({MediaType.APPLICATION_JSON, "application/javascript"})
    public ResponseEntityRetryBundlesView retryBundles(
            @Parameter(hidden = true) @Context final HttpServletRequest request,
            @Parameter(hidden = true) @Context final HttpServletResponse response,
            @RequestBody(
                    description = "Retry request containing bundle IDs and options",
                    required = true,
                    content = @Content(
                            mediaType = MediaType.APPLICATION_JSON,
                            schema = @Schema(implementation = RetryBundlesForm.class)
                    )
            )
            final RetryBundlesForm form) {

        // Initialize request context and authenticate user
        final InitDataObject initData = new WebResource.InitBuilder(webResource)
                .requiredBackendUser(true)
                .requiredPortlet(PUBLISHING_QUEUE_PORTLETS.toArray(String[]::new))
                .requiredFrontendUser(false)
                .requestAndResponse(request, response)
                .rejectWhenNoUser(true)
                .init();

        final User user = initData.getUser();

        // Validate form
        if (form == null || form.bundleIds() == null || form.bundleIds().isEmpty()) {
            throw new BadRequestException("At least one bundle ID is required");
        }

        // Validate delivery strategy
        final DeliveryStrategy deliveryStrategy = form.deliveryStrategy();
        if (deliveryStrategy == null) {
            throw new BadRequestException(
                    "Invalid deliveryStrategy. Valid values: ALL_ENDPOINTS, FAILED_ENDPOINTS");
        }

        // Process each bundle - catch exceptions per item
        final List<RetryBundleResultView> results = new ArrayList<>();

        for (final String retryBundleId : form.bundleIds()) {
            try {
                final RetryResultDTO dto = publishingRetryHelper.retryBundle(
                        retryBundleId,
                        form.forcePush(),
                        deliveryStrategy,
                        user,
                        request
                );

                // Build success result from DTO
                results.add(RetryBundleResultView.builder()
                        .bundleId(dto.getBundleId())
                        .success(true)
                        .message("Bundle successfully re-queued for publishing")
                        .forcePush(dto.isForcePush())
                        .operation(dto.getOperation())
                        .deliveryStrategy(dto.getDeliveryStrategy())
                        .assetCount(dto.getAssetCount())
                        .build());

            } catch (final Exception e) {
                Logger.debug(this, e, () -> "Error retrying bundle " + retryBundleId + ": " + e.getMessage());

                // Build failure result
                results.add(RetryBundleResultView.builder()
                        .bundleId(retryBundleId != null ? retryBundleId.trim() : "unknown")
                        .success(false)
                        .message(e.getMessage())
                        .forcePush(null)
                        .operation(null)
                        .deliveryStrategy(deliveryStrategy)
                        .assetCount(null)
                        .build());
            }
        }

        // Log summary
        final long successCount = results.stream().filter(RetryBundleResultView::success).count();
        final long failureCount = results.size() - successCount;

        Logger.info(this, String.format(
                "Retry operation completed by user '%s': %d succeeded, %d failed out of %d bundles",
                user.getUserId(), successCount, failureCount, results.size()));

        return new ResponseEntityRetryBundlesView(results);
    }

    /**
     * Pushes a bundle to specified environments for publishing.
     *
     * <p>This endpoint schedules an existing bundle (with assets already added)
     * for push publishing to one or more environments. Supports three operations:
     * publish, expire, and publishexpire (publish then auto-expire).</p>
     *
     * <h3>Operations:</h3>
     * <ul>
     *   <li><b>publish</b> - Publish content to target environments</li>
     *   <li><b>expire</b> - Unpublish/expire content from target environments</li>
     *   <li><b>publishexpire</b> - Publish now and schedule automatic expiration</li>
     * </ul>
     *
     * <h3>Date Format:</h3>
     * <p>All dates must be in ISO 8601 format with timezone offset:
     * {@code YYYY-MM-DDTHH:mm:ss±HH:MM} (e.g., {@code 2025-03-15T14:30:00-05:00})</p>
     *
     * <p>The caller needs the {@code publishing-queue} or {@code publishing-queue-beta} portlet.
     * The filter key must name an existing push publishing filter (400 otherwise), and a bundle
     * can be pushed only once: pushing one that is already Scheduled or has a publishing status
     * returns 409.</p>
     *
     * @param request   The HTTP request
     * @param response  The HTTP response
     * @param bundleId  The existing bundle identifier
     * @param form      Push configuration (operation, dates, environments, filter)
     * @return Push result with confirmation of queued bundle
     */
    @Operation(
            summary = "Push bundle to environments",
            description = "Queues an existing bundle for publishing to specified environments. " +
                    "The bundle must exist, have assets already added and not have been pushed yet (409 otherwise). Supports publish, " +
                    "expire, and publishexpire operations with ISO 8601 date/time format."
    )
    @ApiResponses(value = {
            @ApiResponse(
                    responseCode = "200",
                    description = "Bundle successfully queued for publishing",
                    content = @Content(
                            mediaType = MediaType.APPLICATION_JSON,
                            schema = @Schema(implementation = ResponseEntityPushBundleResultView.class)
                    )
            ),
            @ApiResponse(
                    responseCode = "400",
                    description = "Invalid request (missing required fields, invalid operation, invalid date format, unknown filterKey)",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON)
            ),
            @ApiResponse(
                    responseCode = "401",
                    description = "Unauthorized - authentication required, or no access to the Publishing Queue portlet",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON)
            ),
            @ApiResponse(
                    responseCode = "403",
                    description = "Forbidden - no permission to use specified environments",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON)
            ),
            @ApiResponse(
                    responseCode = "404",
                    description = "Bundle or environment not found",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON)
            ),
            @ApiResponse(
                    responseCode = "409",
                    description = "Bundle has already been pushed (it is Scheduled or has a publishing status)",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON)
            )
    })
    @POST
    @Path("/push/{bundleId}")
    @JSONP
    @NoCache
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces({MediaType.APPLICATION_JSON, "application/javascript"})
    public ResponseEntityPushBundleResultView pushBundle(
            @Parameter(hidden = true) @Context final HttpServletRequest request,
            @Parameter(hidden = true) @Context final HttpServletResponse response,
            @Parameter(
                    description = "Bundle identifier",
                    required = true,
                    example = "01KJWNJM2C67DM56GHBJ4S7B89"
            )
            @PathParam("bundleId") final String bundleId,
            @io.swagger.v3.oas.annotations.parameters.RequestBody(
                    description = "Push configuration including operation type, dates, environments, and filter",
                    required = true,
                    content = @Content(
                            mediaType = MediaType.APPLICATION_JSON,
                            schema = @Schema(implementation = PushBundleForm.class)
                    )
            )
            final PushBundleForm form) throws DotDataException, DotPublisherException {

        // 1. Authenticate backend user
        final InitDataObject initData = new WebResource.InitBuilder(webResource)
                .requiredBackendUser(true)
                .requiredPortlet(PUBLISHING_QUEUE_PORTLETS.toArray(String[]::new))
                .requiredFrontendUser(false)
                .requestAndResponse(request, response)
                .rejectWhenNoUser(true)
                .init();
        final User user = initData.getUser();

        // 2. Validate bundleId
        validateBundleId(bundleId);

        // 3. Validate form inputs
        if (form == null) {
            throw new BadRequestException("Request body is required");
        }
        form.checkValid();

        // 4. Pre-validate and parse date formats (before database operations)
        final String operation = form.getOperation().toLowerCase();
        Date publishDate = null;
        Date expireDate = null;
        switch (operation) {
            case "publish":
                publishDate = publishingJobsHelper.parseISO8601Date(form.getPublishDate());
                break;
            case "expire":
                expireDate = publishingJobsHelper.parseISO8601Date(form.getExpireDate());
                break;
            case "publishexpire":
                publishDate = publishingJobsHelper.parseISO8601Date(form.getPublishDate());
                expireDate = publishingJobsHelper.parseISO8601Date(form.getExpireDate());
                break;
            default:
                break; // checkValid() already validated operation
        }
        if (!publisherAPI.get().existsFilterDescriptor(form.getFilterKey())) {
            throw new BadRequestException(String.format(
                    "Invalid filterKey: '%s'. No push publishing filter has that key",
                    form.getFilterKey()));
        }

        // 5. Get and validate bundle exists, and that it has not been pushed yet
        final Bundle bundle = bundleAPI.get().getBundleById(bundleId);
        if (bundle == null) {
            throw new NotFoundException(String.format("Bundle not found: %s", bundleId));
        }
        checkNotPushedYet(bundle);

        // 6. Validate environments and permissions
        final List<Environment> validEnvs = publishingJobsHelper.validateEnvironmentPermissions(
                form.getEnvironments(), user);
        if (validEnvs.isEmpty()) {
            throw new NotFoundException("No valid environments found or user lacks permission");
        }

        // 7. Get filter (its existence was checked in step 4) and extract forcePush
        final FilterDescriptor filter = publisherAPI.get().getFilterDescriptorByKey(form.getFilterKey());
        final boolean forcePush = (boolean) filter.getFilters()
                .getOrDefault(FilterDescriptor.FORCE_PUSH_KEY, false);

        // 8 and 9 run in one transaction: when the operation is refused (an asset the user may
        // not schedule for expiration), the bundle's environments and dates stay as they were.
        // The bundle row is locked first and the check repeated, so of two pushes of the same
        // bundle arriving together the second waits for the first and then gets a 409
        final Date publishOn = publishDate;
        final Date expireOn = expireDate;
        try {
            LocalTransaction.wrapReturn(() -> {
                lockBundle(bundleId);
                // a delete may have removed the bundle since it was first read
                final Bundle lockedBundle = bundleAPI.get().getBundleById(bundleId);
                if (lockedBundle == null) {
                    throw new NotFoundException(String.format("Bundle not found: %s", bundleId));
                }
                checkNotPushedYet(lockedBundle);

                // 8. Update bundle with settings. The filter's own key is saved, since the lookup ignores case.
                // The copy read under the lock is saved, so a change committed before it is kept.
                lockedBundle.setForcePush(forcePush);
                lockedBundle.setFilterKey(filter.getKey());
                lockedBundle.setPushedBy(user.getUserId());
                bundleAPI.get().saveBundleEnvironments(lockedBundle, validEnvs);

                // 9. Execute operation based on type (dates already parsed in step 4)
                switch (operation) {
                    case "publish":
                        lockedBundle.setPublishDate(publishOn);
                        bundleAPI.get().updateBundle(lockedBundle);
                        publisherQueueAPI.get().publishBundleAssets(bundleId, publishOn);
                        break;
                    case "expire":
                        lockedBundle.setExpireDate(expireOn);
                        bundleAPI.get().updateBundle(lockedBundle);
                        publisherQueueAPI.get().unpublishBundleAssets(bundleId, expireOn);
                        break;
                    case "publishexpire":
                        lockedBundle.setPublishDate(publishOn);
                        lockedBundle.setExpireDate(expireOn);
                        bundleAPI.get().updateBundle(lockedBundle);
                        publisherQueueAPI.get().publishAndExpireBundleAssets(bundleId, publishOn, expireOn, user);
                        break;
                    default:
                        throw new BadRequestException(String.format(
                                "Invalid operation: '%s'. Valid values: publish, expire, publishexpire",
                                form.getOperation()));
                }
                return null;
            });
        } catch (final DotDataException | DotPublisherException | RuntimeException e) {
            throw e;
        } catch (final Exception e) {
            throw new DotDataException(e.getMessage(), e);
        }

        // 10. Fire publisher queue immediately (2-second delay for responsive UX)
        publisherQueueAPI.get().firePublisherQueueNow(
                Map.of("deliveryStrategy", DeliveryStrategy.ALL_ENDPOINTS));

        // 11. Build and return result (return actual valid environments, not requested)
        final List<String> validEnvIds = validEnvs.stream()
                .map(Environment::getId)
                .collect(Collectors.toList());
        final PushBundleResultView result = PushBundleResultView.builder()
                .bundleId(bundleId)
                .operation(operation)
                .publishDate(form.getPublishDate())
                .expireDate(form.getExpireDate())
                .environments(validEnvIds)
                .filterKey(filter.getKey())
                .build();

        Logger.info(this, String.format("Pushed bundle '%s' to %d environment(s) by user '%s'",
                bundleId, validEnvs.size(), user.getUserId()));

        return new ResponseEntityPushBundleResultView(result);
    }

    /**
     * Locks the bundle's row until the current transaction ends, so that concurrent pushes of the
     * same bundle run one after the other.
     *
     * @param bundleId the bundle about to be pushed
     * @throws DotDataException if the row cannot be locked
     */
    private static void lockBundle(final String bundleId) throws DotDataException {
        // nosemgrep: gitlab.find_sec_bugs.CUSTOM_INJECTION-2 -- static SQL, the id is a bound parameter
        new DotConnect()
                .setSQL("SELECT id FROM publishing_bundle WHERE id = ? FOR UPDATE")
                .addParam(bundleId)
                .loadResults();
    }

    /**
     * Refuses to push a bundle again once it has been pushed. A second push would attach its
     * environments a second time and, for Publish &amp; Expire, create another expire bundle.
     * A bundle counts as pushed when it has a publish or expire date, when any of its queued
     * assets has a publish date (Scheduled), or when it has a publishing status.
     *
     * @param bundle the {@link Bundle} about to be pushed
     * @throws ConflictException if the bundle has already been pushed
     */
    private void checkNotPushedYet(final Bundle bundle) throws DotPublisherException {
        final String bundleId = bundle.getId();
        final PublishAuditStatus auditStatus = publishAuditAPI.get().getPublishAuditStatus(bundleId);
        final boolean scheduled = publisherQueueAPI.get().getQueueElementsByBundleId(bundleId).stream()
                .anyMatch(element -> element.getPublishDate() != null);
        if (auditStatus != null || scheduled
                || bundle.getPublishDate() != null || bundle.getExpireDate() != null) {
            throw new ConflictException(String.format(
                    "Bundle '%s' has already been pushed (%s). Only a bundle that has not been sent can be pushed",
                    bundleId, auditStatus != null ? auditStatus.getStatus() : Status.SCHEDULED));
        }
    }

    /**
     * Bulk deletes publishing jobs by status.
     *
     * <p>This endpoint is designed for cleaning up terminal state bundles (completed/failed)
     * or canceling queued bundles. It CANNOT purge in-progress bundles to prevent data
     * corruption.</p>
     *
     * <h3>Safe to Purge:</h3>
     * <ul>
     *   <li>Terminal: SUCCESS, FAILED_TO_PUBLISH, FAILED_TO_BUNDLE, etc.</li>
     *   <li>Queued: WAITING_FOR_PUBLISHING (cancels scheduled publishes)</li>
     * </ul>
     *
     * <h3>Cannot Purge (400 Bad Request):</h3>
     * <ul>
     *   <li>BUNDLING - Creating bundle archive</li>
     *   <li>SENDING_TO_ENDPOINTS - Transmitting to targets</li>
     *   <li>PUBLISHING_BUNDLE - Applying at receiver</li>
     * </ul>
     *
     * <p>The caller needs the {@code publishing-queue} or {@code publishing-queue-beta} portlet.</p>
     *
     * @param request  The HTTP request
     * @param response The HTTP response
     * @param status   Comma-separated status values to purge (optional)
     * @return Acknowledgment message with purge details
     */
    @Operation(
            summary = "Bulk delete publishing jobs by status",
            description = "Removes all bundles matching the specified status filter. " +
                    "Cannot purge in-progress bundles (BUNDLING, SENDING_TO_ENDPOINTS, PUBLISHING_BUNDLE). " +
                    "If no status specified, uses safe defaults (all terminal + queued statuses). " +
                    "IMPORTANT: This endpoint processes asynchronously. Results are delivered via WebSocket " +
                    "system messages to browser clients. Non-browser API clients will not receive completion notifications."
    )
    @ApiResponses(value = {
            @ApiResponse(
                    responseCode = "200",
                    description = "Purge operation initiated (processes in background). " +
                            "The result is delivered as a system notification to the triggering user's " +
                            "browser session. Non-browser API clients will not receive the completion event.",
                    content = @Content(
                            mediaType = MediaType.APPLICATION_JSON,
                            schema = @Schema(implementation = ResponseEntityPurgeView.class)
                    )
            ),
            @ApiResponse(
                    responseCode = "400",
                    description = "Invalid status value or attempted to purge in-progress statuses",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON)
            ),
            @ApiResponse(
                    responseCode = "401",
                    description = "Unauthorized - authentication required, or no access to the Publishing Queue portlet",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON)
            ),
            @ApiResponse(
                    responseCode = "403",
                    description = "Forbidden - insufficient permissions",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON)
            )
    })
    @DELETE
    @Path("/purge")
    @JSONP
    @NoCache
    @Produces({MediaType.APPLICATION_JSON, "application/javascript"})
    public ResponseEntityPurgeView purgePublishingJobs(
            @Parameter(hidden = true) @Context final HttpServletRequest request,
            @Parameter(hidden = true) @Context final HttpServletResponse response,
            @Parameter(
                    description = "Comma-separated status values to purge. If omitted, uses safe defaults " +
                            "(all terminal + queued, excludes in-progress). " +
                            "Cannot include: BUNDLING, SENDING_TO_ENDPOINTS, PUBLISHING_BUNDLE. " +
                            "Valid values: BUNDLE_REQUESTED, WAITING_FOR_PUBLISHING, " +
                            "BUNDLE_SENT_SUCCESSFULLY, RECEIVED_BUNDLE, BUNDLE_SAVED_SUCCESSFULLY, " +
                            "SUCCESS, SUCCESS_WITH_WARNINGS, FAILED_TO_BUNDLE, FAILED_TO_SENT, " +
                            "FAILED_TO_SEND_TO_ALL_GROUPS, FAILED_TO_SEND_TO_SOME_GROUPS, " +
                            "FAILED_TO_PUBLISH, FAILED_INTEGRITY_CHECK, INVALID_TOKEN, " +
                            "LICENSE_REQUIRED",
                    example = "SUCCESS,FAILED_TO_PUBLISH"
            )
            @QueryParam("status") final String status) throws DotDataException {

        // Initialize request context and authenticate user (requires backend user)
        final InitDataObject initData = new WebResource.InitBuilder(webResource)
                .requiredBackendUser(true)
                .requiredPortlet(PUBLISHING_QUEUE_PORTLETS.toArray(String[]::new))
                .requiredFrontendUser(false)
                .requestAndResponse(request, response)
                .rejectWhenNoUser(true)
                .init();

        final User user = initData.getUser();

        // Determine statuses to purge
        final List<Status> statusList;
        if (UtilMethods.isSet(status)) {
            // Validate provided statuses
            final List<String> invalidStatuses = publishingJobsHelper.getInvalidStatuses(status);
            if (!invalidStatuses.isEmpty()) {
                throw new BadRequestException(
                        String.format("Invalid status value(s): %s. Valid values: %s",
                                String.join(", ", invalidStatuses),
                                String.join(", ", publishingJobsHelper.getValidStatusNames())));
            }
            statusList = publishingJobsHelper.parseStatuses(status);
        } else {
            // Use safe defaults
            statusList = new ArrayList<>(PublishingJobsHelper.SAFE_PURGE_STATUSES);
        }

        // Check for in-progress statuses (400 Bad Request)
        final List<Status> inProgressFound = publishingJobsHelper.getInProgressStatuses(statusList);
        if (!inProgressFound.isEmpty()) {
            throw new BadRequestException(
                    String.format("Cannot purge bundles with in-progress statuses: %s. " +
                                    "These statuses are excluded to prevent data corruption.",
                            inProgressFound.stream()
                                    .map(Status::name)
                                    .collect(Collectors.joining(", "))));
        }

        // SCHEDULED is a synthetic status with no audit row, so the audit-based bulk purge would
        // silently match nothing. Reject it explicitly and point at the per-bundle cancel instead.
        if (statusList.contains(Status.SCHEDULED)) {
            throw new BadRequestException(
                    "Cannot purge SCHEDULED bundles in bulk - they have no audit record. "
                            + "Cancel a scheduled bundle individually via DELETE /api/v1/publishing/{bundleId}.");
        }

        Logger.info(this, String.format("Purging publishing jobs with statuses: %s by user: %s",
                statusList.stream().map(Status::name).collect(Collectors.joining(", ")),
                user.getUserId()));

        // Execute purge asynchronously (consistent with legacy bulk delete pattern)
        final DotSubmitter dotSubmitter = DotConcurrentFactory
                .getInstance().getSubmitter(DotConcurrentFactory.DOT_SYSTEM_THREAD_POOL);

        dotSubmitter.execute(() -> {
            try {
                final BundleDeleteResult result = bundleAPI.get()
                        .deleteAllBundles(user, statusList.toArray(new Status[0]));

                sendPurgeResultMessage(initData, result);

            } catch (DotDataException e) {
                Logger.error(this, "Error purging publishing jobs", e);
                sendPurgeErrorMessage(initData, e);
            }
        });

        // Return immediate acknowledgment
        final List<String> statusNames = statusList.stream()
                .map(Status::name)
                .collect(Collectors.toList());

        return new ResponseEntityPurgeView(PurgeResultView.builder()
                .message("Purge operation started. Results will be notified when complete.")
                .statusesRequested(statusNames)
                .build());
    }

    /**
     * Sends success/warning message after purge completes.
     */
    private void sendPurgeResultMessage(final InitDataObject initData,
                                         final BundleDeleteResult result) {
        try {
            final int deletedCount = result.getDeleteBundleSet().size();
            final int failedCount = result.getFailedBundleSet().size();
            final String userId = initData.getUser().getUserId();

            final String message;
            final MessageSeverity severity;

            if (failedCount == 0) {
                message = String.format("%d bundles purged successfully", deletedCount);
                severity = MessageSeverity.INFO;
            } else {
                message = String.format("%d bundles purged successfully, %d failed", deletedCount, failedCount);
                severity = MessageSeverity.WARNING;
            }

            final SystemMessageEventUtil systemMessageEventUtil = SystemMessageEventUtil.getInstance();
            systemMessageEventUtil.pushMessage(
                    new SystemMessageBuilder()
                            .setMessage(message)
                            .setLife(DateUtil.SEVEN_SECOND_MILLIS)
                            .setSeverity(severity)
                            .create(),
                    List.of(userId));

            Logger.info(this, String.format("Purge completed: %s (user: %s)", message, userId));

        } catch (Exception e) {
            Logger.error(this, "Error sending purge result message", e);
        }
    }

    /**
     * Sends error message if purge fails.
     */
    private void sendPurgeErrorMessage(final InitDataObject initData,
                                        final Exception e) {
        try {
            final String userId = initData.getUser().getUserId();
            final String message = String.format("Purge operation failed: %s", e.getMessage());

            final SystemMessageEventUtil systemMessageEventUtil = SystemMessageEventUtil.getInstance();
            systemMessageEventUtil.pushMessage(
                    new SystemMessageBuilder()
                            .setMessage(message)
                            .setLife(DateUtil.TEN_SECOND_MILLIS)
                            .setSeverity(MessageSeverity.ERROR)
                            .create(),
                    List.of(userId));

        } catch (Exception ex) {
            Logger.error(this, "Error sending purge error message", ex);
        }
    }

    /**
     * Validates that a bundle ID is present and contains only safe characters.
     *
     * @param bundleId The bundle ID to validate
     * @throws BadRequestException if the bundle ID is missing or contains invalid characters
     */
    private static void validateBundleId(final String bundleId) {
        if (!UtilMethods.isSet(bundleId)) {
            throw new BadRequestException("Bundle ID is required");
        }
        if (!BUNDLE_ID_PATTERN.matcher(bundleId).matches()) {
            throw new BadRequestException(
                    "Invalid bundle ID format. Only alphanumeric characters, hyphens, and underscores are allowed.");
        }
    }
}
