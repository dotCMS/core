package com.dotcms.rest.api.v1.environment;

import com.dotcms.annotations.Nullable;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.Objects;

/**
 * Whether this server can reach an endpoint's receiver and the receiver accepts its key, as the
 * Status column of the Publishing Environments dialog shows it.
 *
 * @param endpointId endpoint id
 * @param status     {@code SUCCESS}, {@code FAILED}, {@code NOT_AVAILABLE} when the receiver's answer
 *                   says nothing about the key, {@code NOT_APPLICABLE} for static endpoints, which
 *                   have no receiver to ask, or {@code DISABLED} for an endpoint whose Enabled switch
 *                   is off, which a push skips and whose receiver is not asked
 * @param reason     why the check failed: {@code UNREACHABLE}, {@code TOKEN_INVALID},
 *                   {@code TOKEN_EXPIRED} or {@code NO_KEY}; {@code null} unless the status is
 *                   {@code FAILED}
 * @param checkedAt  when the receiver was asked, as ISO-8601; {@code null} when it was not asked
 * @since Dec 2026
 */
@Schema(description = "Outcome of the status check of a push-publishing endpoint")
public record EndpointStatusView(
        @Schema(description = "Endpoint id", requiredMode = Schema.RequiredMode.REQUIRED)
        String endpointId,
        @Schema(description = "Outcome of the check", requiredMode = Schema.RequiredMode.REQUIRED,
                allowableValues = {"SUCCESS", "FAILED", "NOT_AVAILABLE", "NOT_APPLICABLE", "DISABLED"})
        String status,
        @Nullable
        @Schema(description = "Why the check failed; null unless status is FAILED",
                allowableValues = {"UNREACHABLE", "TOKEN_INVALID", "TOKEN_EXPIRED", "NO_KEY"})
        String reason,
        @Nullable
        @Schema(description = "ISO-8601 time the receiver was asked; null when it was not")
        String checkedAt) {

    /**
     * Checks that every required value is present.
     */
    public EndpointStatusView {
        Objects.requireNonNull(endpointId, "endpointId");
        Objects.requireNonNull(status, "status");
    }

    /**
     * Starts a view.
     *
     * @return a new builder
     */
    public static Builder builder() {
        return new Builder();
    }

    /** Builds an {@link EndpointStatusView}; replace with {@code @RecordBuilder} going forward. */
    public static final class Builder {
        private String endpointId;
        private String status;
        private String reason;
        private String checkedAt;

        /**
         * @param endpointId the endpoint id
         * @return this builder
         */
        public Builder endpointId(final String endpointId) {
            this.endpointId = endpointId;
            return this;
        }

        /**
         * @param status the outcome
         * @return this builder
         */
        public Builder status(final String status) {
            this.status = status;
            return this;
        }

        /**
         * @param reason why it failed, or {@code null}
         * @return this builder
         */
        public Builder reason(final String reason) {
            this.reason = reason;
            return this;
        }

        /**
         * @param checkedAt when the receiver was asked, or {@code null}
         * @return this builder
         */
        public Builder checkedAt(final String checkedAt) {
            this.checkedAt = checkedAt;
            return this;
        }

        /**
         * @return the view
         */
        public EndpointStatusView build() {
            return new EndpointStatusView(endpointId, status, reason, checkedAt);
        }
    }
}
