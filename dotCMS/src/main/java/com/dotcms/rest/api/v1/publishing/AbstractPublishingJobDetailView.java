package com.dotcms.rest.api.v1.publishing;

import com.dotcms.annotations.Nullable;
import com.dotcms.publisher.business.PublishAuditStatus;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import io.swagger.v3.oas.annotations.media.Schema;
import org.immutables.value.Value;

import java.time.Instant;
import java.util.List;

/**
 * Represents detailed publishing job information with full environment/endpoint breakdown.
 * This view provides complete status information including per-endpoint success/failure status,
 * error messages, stack traces, and all timestamps.
 *
 * @since Jan 2026
 */
@Value.Style(typeImmutable = "*", typeAbstract = "Abstract*")
@Value.Immutable
@JsonSerialize(as = PublishingJobDetailView.class)
@JsonDeserialize(as = PublishingJobDetailView.class)
@Schema(description = "Detailed publishing job with environment/endpoint breakdown")
public interface AbstractPublishingJobDetailView {

    /**
     * Unique bundle identifier.
     *
     * @return Bundle ID
     */
    @Schema(
            description = "Unique bundle identifier",
            example = "01KJWNJM2C67DM56GHBJ4S7B89",
            requiredMode = Schema.RequiredMode.REQUIRED
    )
    String bundleId();

    /**
     * Human-readable bundle name.
     *
     * @return Bundle name or null if not set
     */
    @Schema(
            description = "Human-readable bundle name",
            example = "bundle-testName"
    )
    @Nullable
    String bundleName();

    /**
     * Current publishing status, or {@code null} for a bundle that has not been pushed yet (New).
     *
     * @return Status enum value, or null for a New bundle
     */
    @Schema(
            description = "Current publishing status; null for a bundle that has not been pushed yet",
            example = "SUCCESS",
            nullable = true
    )
    @Nullable
    PublishAuditStatus.Status status();

    /**
     * Publishing filter name used for this bundle.
     *
     * @return Filter name or null if not set
     */
    @Schema(
            description = "Publishing filter name used",
            example = "Live to Staging"
    )
    @Nullable
    String filterName();

    /**
     * Publishing filter key used for this bundle.
     * Pass this value as the {@code filterKey} field in {@code POST /api/v1/publishing/push/{bundleId}}
     * to reproduce the same push configuration.
     *
     * @return Filter key or null if not set
     */
    @Schema(
            description = "Publishing filter key (pass to POST /push/{bundleId} filterKey to reproduce this push)",
            example = "ForcePush.yml"
    )
    @Nullable
    String filterKey();

    /**
     * Total number of assets in the bundle.
     *
     * @return Asset count
     */
    @Schema(
            description = "Total number of assets in the bundle",
            example = "47",
            requiredMode = Schema.RequiredMode.REQUIRED
    )
    int assetCount();

    /**
     * List of environments with their endpoints and individual status.
     *
     * @return List of environments with endpoint details
     */
    @Schema(
            description = "Environments with their endpoints and status details",
            requiredMode = Schema.RequiredMode.REQUIRED
    )
    List<EnvironmentDetailView> environments();

    /**
     * All timestamps related to this publishing job.
     *
     * @return Timestamps view
     */
    @Schema(
            description = "Publishing job timestamps",
            requiredMode = Schema.RequiredMode.REQUIRED
    )
    TimestampsView timestamps();

    /**
     * Number of publish attempts.
     *
     * @return Number of tries
     */
    @Schema(
            description = "Number of publish attempts",
            example = "1",
            requiredMode = Schema.RequiredMode.REQUIRED
    )
    int numTries();

    /**
     * Scheduled execution time for a bundle in {@code SCHEDULED} status — the future
     * {@code publishDate} it was pushed with, before the publisher cron picks it up. Null for
     * every other status.
     *
     * @return Scheduled publish date/time, or null when the bundle is not in SCHEDULED status
     */
    @Schema(
            description = "Scheduled execution time (future publishDate) for SCHEDULED bundles; "
                    + "null for all other statuses",
            example = "2026-03-15T14:30:00Z"
    )
    @Nullable
    Instant scheduledPublishDate();

    /**
     * Full name of the user who last pushed or retried the bundle. Null when it was not recorded
     * (a bundle pushed before this was recorded, or a received one) or the user no longer exists.
     *
     * @return the pusher's name, or null
     */
    @Schema(description = "Full name of who last pushed or retried the bundle; null when not recorded "
            + "or the user no longer exists", example = "Jane Doe")
    @Nullable
    String pushedBy();

    /**
     * Full name of who created the bundle; for a bundle uploaded by hand, of who uploaded it. Null
     * for a bundle received from another server, or when the user no longer exists.
     *
     * @return the creator's name, or null
     */
    @Schema(description = "Full name of who created the bundle, or of who uploaded it by hand; null for a "
            + "bundle received from another server or when the user no longer exists", example = "John Doe")
    @Nullable
    String createdBy();

    /**
     * Whether this server sent the bundle or received it. Null when its publishing history cannot
     * be read, rather than a guess.
     *
     * @return the direction, or null
     */
    @Schema(description = "SENT when this server sent the bundle, RECEIVED when it was received from another "
            + "server or uploaded by hand; null when the publishing history cannot be read")
    @Nullable
    PublishingDirection direction();

    /**
     * Host a received bundle came from. Null for sent bundles and for bundles uploaded by hand.
     *
     * @return the sender's host, or null
     */
    @Schema(description = "Host a received bundle came from; null for sent bundles and bundles uploaded by hand",
            example = "staging.example.com")
    @Nullable
    String originHost();

}
