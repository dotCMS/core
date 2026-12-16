package com.dotcms.rest.api.v1.environment;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;
import java.util.Objects;

/**
 * An environment as the Publishing Environments dialog manages it: push mode, who can send to it
 * and its endpoints.
 *
 * @param id         environment id
 * @param name       environment name, unique on the server
 * @param pushMode   {@code PUSH_TO_ONE} or {@code PUSH_TO_ALL}
 * @param whoCanSend users and roles allowed to send to the environment
 * @param endpoints  the environment's endpoints that receive bundles from this server, in the order
 *                   the legacy Configuration tab lists them; receiving ("Receive From") endpoints are
 *                   not included
 * @since Dec 2026
 */
@Schema(description = "A push-publishing environment for management")
public record EnvironmentManagementView(
        @Schema(description = "Environment id", requiredMode = Schema.RequiredMode.REQUIRED)
        String id,
        @Schema(description = "Environment name, unique on the server", requiredMode = Schema.RequiredMode.REQUIRED)
        String name,
        @Schema(description = "Push mode", allowableValues = {"PUSH_TO_ONE", "PUSH_TO_ALL"}, requiredMode = Schema.RequiredMode.REQUIRED)
        String pushMode,
        @Schema(description = "Users and roles allowed to send to the environment", requiredMode = Schema.RequiredMode.REQUIRED)
        List<WhoCanSendView> whoCanSend,
        @Schema(description = "Endpoints this server sends to; receiving endpoints excluded", requiredMode = Schema.RequiredMode.REQUIRED)
        List<EndpointManagementView> endpoints) {

    /**
     * Checks that every required value is present and keeps unmodifiable copies of the lists.
     */
    public EnvironmentManagementView {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(pushMode, "pushMode");
        whoCanSend = List.copyOf(whoCanSend);
        endpoints = List.copyOf(endpoints);
    }

    /**
     * Starts a view.
     *
     * @return a new builder
     */
    public static Builder builder() {
        return new Builder();
    }

    /** Builds an {@link EnvironmentManagementView}; replace with {@code @RecordBuilder} going forward. */
    public static final class Builder {
        private String id;
        private String name;
        private String pushMode;
        private List<WhoCanSendView> whoCanSend = List.of();
        private List<EndpointManagementView> endpoints = List.of();

        /**
         * @param id the environment id
         * @return this builder
         */
        public Builder id(final String id) {
            this.id = id;
            return this;
        }

        /**
         * @param name the environment name
         * @return this builder
         */
        public Builder name(final String name) {
            this.name = name;
            return this;
        }

        /**
         * @param pushMode {@code PUSH_TO_ONE} or {@code PUSH_TO_ALL}
         * @return this builder
         */
        public Builder pushMode(final String pushMode) {
            this.pushMode = pushMode;
            return this;
        }

        /**
         * @param whoCanSend the users and roles allowed to send
         * @return this builder
         */
        public Builder whoCanSend(final List<WhoCanSendView> whoCanSend) {
            this.whoCanSend = whoCanSend;
            return this;
        }

        /**
         * @param endpoints the endpoints this server sends to
         * @return this builder
         */
        public Builder endpoints(final List<EndpointManagementView> endpoints) {
            this.endpoints = endpoints;
            return this;
        }

        /**
         * @return the view
         */
        public EnvironmentManagementView build() {
            return new EnvironmentManagementView(id, name, pushMode, whoCanSend, endpoints);
        }
    }
}
