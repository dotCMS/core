package com.dotcms.rest.api.v1.environment;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/**
 * Every push-publishing environment, for the people who manage them, plus what the dialog needs to
 * know about the current user.
 *
 * @param canRequestToken whether the current user may request an authorization token from a
 *                        receiving server (Get Token): a CMS Admin, on a server where requesting
 *                        tokens from receivers is turned on
 * @param environments    every environment, ordered by name
 * @since Dec 2026
 */
@Schema(description = "Every push-publishing environment, for management")
public record EnvironmentsListingView(
        @Schema(description = "Whether the current user may request a token from a receiving server", requiredMode = Schema.RequiredMode.REQUIRED)
        boolean canRequestToken,
        @Schema(description = "Every environment, ordered by name", requiredMode = Schema.RequiredMode.REQUIRED)
        List<EnvironmentManagementView> environments) {

    /**
     * Keeps an unmodifiable copy of the environments.
     */
    public EnvironmentsListingView {
        environments = List.copyOf(environments);
    }

    /**
     * Starts a view.
     *
     * @return a new builder
     */
    public static Builder builder() {
        return new Builder();
    }

    /** Builds an {@link EnvironmentsListingView}; replace with {@code @RecordBuilder} going forward. */
    public static final class Builder {
        private boolean canRequestToken;
        private List<EnvironmentManagementView> environments = List.of();

        /**
         * @param canRequestToken whether Get Token is allowed
         * @return this builder
         */
        public Builder canRequestToken(final boolean canRequestToken) {
            this.canRequestToken = canRequestToken;
            return this;
        }

        /**
         * @param environments every environment, ordered by name
         * @return this builder
         */
        public Builder environments(final List<EnvironmentManagementView> environments) {
            this.environments = environments;
            return this;
        }

        /**
         * @return the view
         */
        public EnvironmentsListingView build() {
            return new EnvironmentsListingView(canRequestToken, environments);
        }
    }
}
