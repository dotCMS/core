package com.dotcms.rest.api.v1.environment;

import com.dotcms.annotations.Nullable;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.Objects;

/**
 * An endpoint as the Publishing Environments dialog manages it. The stored key is never part of
 * it: {@link #hasKey()} only says whether one is stored.
 *
 * @param id         endpoint id
 * @param name       endpoint name, unique on the server
 * @param protocol   {@code http}, {@code https}, {@code awss3} or {@code static}
 * @param address    receiver address
 * @param port       receiver port
 * @param enabled    whether the endpoint is enabled
 * @param hasKey     whether a key or key file is stored for the endpoint
 * @param properties {@code key=value} configuration of {@code awss3} / {@code static} endpoints with
 *                   secret values masked; {@code null} for other protocols
 * @since Dec 2026
 */
@Schema(description = "A push-publishing endpoint for management; its key is never returned")
public record EndpointManagementView(
        @Schema(description = "Endpoint id", requiredMode = Schema.RequiredMode.REQUIRED)
        String id,
        @Schema(description = "Endpoint name, unique on the server", requiredMode = Schema.RequiredMode.REQUIRED)
        String name,
        @Schema(description = "Protocol", allowableValues = {"http", "https", "awss3", "static"}, requiredMode = Schema.RequiredMode.REQUIRED)
        String protocol,
        @Schema(description = "Receiver address", requiredMode = Schema.RequiredMode.REQUIRED)
        String address,
        @Schema(description = "Receiver port", requiredMode = Schema.RequiredMode.REQUIRED)
        String port,
        @Schema(description = "Whether the endpoint is enabled", requiredMode = Schema.RequiredMode.REQUIRED)
        boolean enabled,
        @Schema(description = "Whether a key or key file is stored; the key itself is never returned", requiredMode = Schema.RequiredMode.REQUIRED)
        boolean hasKey,
        @Nullable
        @Schema(description = "key=value configuration of awss3/static endpoints, secret values masked; null otherwise")
        String properties) {

    /**
     * Checks that every required value is present.
     */
    public EndpointManagementView {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(protocol, "protocol");
        Objects.requireNonNull(address, "address");
        Objects.requireNonNull(port, "port");
    }

    /**
     * Starts a view.
     *
     * @return a new builder
     */
    public static Builder builder() {
        return new Builder();
    }

    /** Builds an {@link EndpointManagementView}; replace with {@code @RecordBuilder} going forward. */
    public static final class Builder {
        private String id;
        private String name;
        private String protocol;
        private String address;
        private String port;
        private boolean enabled;
        private boolean hasKey;
        private String properties;

        /**
         * @param id the endpoint id
         * @return this builder
         */
        public Builder id(final String id) {
            this.id = id;
            return this;
        }

        /**
         * @param name the endpoint name
         * @return this builder
         */
        public Builder name(final String name) {
            this.name = name;
            return this;
        }

        /**
         * @param protocol the protocol
         * @return this builder
         */
        public Builder protocol(final String protocol) {
            this.protocol = protocol;
            return this;
        }

        /**
         * @param address the receiver address
         * @return this builder
         */
        public Builder address(final String address) {
            this.address = address;
            return this;
        }

        /**
         * @param port the receiver port
         * @return this builder
         */
        public Builder port(final String port) {
            this.port = port;
            return this;
        }

        /**
         * @param enabled whether the endpoint is enabled
         * @return this builder
         */
        public Builder enabled(final boolean enabled) {
            this.enabled = enabled;
            return this;
        }

        /**
         * @param hasKey whether a key is stored
         * @return this builder
         */
        public Builder hasKey(final boolean hasKey) {
            this.hasKey = hasKey;
            return this;
        }

        /**
         * @param properties the masked configuration, or {@code null}
         * @return this builder
         */
        public Builder properties(final String properties) {
            this.properties = properties;
            return this;
        }

        /**
         * @return the view
         */
        public EndpointManagementView build() {
            return new EndpointManagementView(id, name, protocol, address, port, enabled, hasKey, properties);
        }
    }
}
