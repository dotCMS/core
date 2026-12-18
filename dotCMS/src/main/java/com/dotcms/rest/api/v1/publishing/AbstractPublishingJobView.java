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
 * Represents a publishing job combining audit status and bundle metadata.
 * This view provides a unified representation of publishing operations including
 * status, bundle information, asset preview, and timing details.
 *
 * @author hassandotcms
 * @since Jan 2026
 */
@Value.Style(typeImmutable = "*", typeAbstract = "Abstract*")
@Value.Immutable
@JsonSerialize(as = PublishingJobView.class)
@JsonDeserialize(as = PublishingJobView.class)
@Schema(description = "Publishing job combining audit status and bundle metadata")
public interface AbstractPublishingJobView {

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
     * Current publishing status.
     *
     * @return Status enum value
     */
    @Schema(
            description = "Current publishing status",
            example = "SUCCESS",
            requiredMode = Schema.RequiredMode.REQUIRED
    )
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
     *
     * @return Filter key or null if not set
     */
    @Schema(
            description = "Publishing filter key identifier (use this for API calls)",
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
     * Preview of first 3 assets in the bundle.
     *
     * @return List of asset previews (max 3)
     */
    @Schema(
            description = "Preview of first 3 assets in the bundle",
            requiredMode = Schema.RequiredMode.REQUIRED
    )
    List<AssetPreviewView> assetPreview();

    /**
     * Number of target environments for this bundle.
     *
     * @return Environment count
     */
    @Schema(
            description = "Number of target environments",
            example = "3",
            requiredMode = Schema.RequiredMode.REQUIRED
    )
    int environmentCount();

    /**
     * Bundle creation timestamp.
     *
     * @return Creation date/time
     */
    @Schema(
            description = "Bundle creation timestamp in ISO 8601 format",
            example = "2026-01-15T10:29:55Z",
            requiredMode = Schema.RequiredMode.REQUIRED
    )
    Instant createDate();

    /**
     * Last status update timestamp.
     *
     * @return Status update date/time or null
     */
    @Schema(
            description = "Last status update timestamp in ISO 8601 format",
            example = "2026-01-15T10:31:22Z"
    )
    @Nullable
    Instant statusUpdated();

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
     * Scheduled execution time for bundles in the {@code SCHEDULED} status — the future
     * {@code publishDate} the bundle was pushed with, before the publisher cron picks it up.
     * Null for every other status, including a queued bundle whose publish date is already due:
     * that one is reported as {@code BUNDLE_REQUESTED} with the publish date as
     * {@link #createDate()} instead, since it is waiting for the job, not for a date (#37449).
     * For {@code SCHEDULED} bundles {@link #createDate()} is when the assets entered the queue.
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
