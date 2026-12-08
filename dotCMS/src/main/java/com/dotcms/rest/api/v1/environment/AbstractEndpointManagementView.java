package com.dotcms.rest.api.v1.environment;

import com.dotcms.annotations.Nullable;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import io.swagger.v3.oas.annotations.media.Schema;
import org.immutables.value.Value;

/**
 * An endpoint as the Publishing Environments dialog manages it. The stored key is never part of
 * it: {@link #hasKey()} only says whether one is stored.
 *
 * @since Dec 2026
 */
@Value.Style(typeImmutable = "*", typeAbstract = "Abstract*")
@Value.Immutable
@JsonSerialize(as = EndpointManagementView.class)
@JsonDeserialize(as = EndpointManagementView.class)
@Schema(description = "A push-publishing endpoint for management; its key is never returned")
public interface AbstractEndpointManagementView {

    /**
     * Endpoint id.
     *
     * @return the id
     */
    @Schema(description = "Endpoint id", requiredMode = Schema.RequiredMode.REQUIRED)
    String id();

    /**
     * Endpoint name, unique on the server.
     *
     * @return the name
     */
    @Schema(description = "Endpoint name, unique on the server", requiredMode = Schema.RequiredMode.REQUIRED)
    String name();

    /**
     * Protocol: {@code http}, {@code https}, {@code awss3} or {@code static}.
     *
     * @return the protocol
     */
    @Schema(description = "Protocol", allowableValues = {"http", "https", "awss3", "static"}, requiredMode = Schema.RequiredMode.REQUIRED)
    String protocol();

    /**
     * Receiver address.
     *
     * @return the address
     */
    @Schema(description = "Receiver address", requiredMode = Schema.RequiredMode.REQUIRED)
    String address();

    /**
     * Receiver port.
     *
     * @return the port
     */
    @Schema(description = "Receiver port", requiredMode = Schema.RequiredMode.REQUIRED)
    String port();

    /**
     * Whether the endpoint is enabled.
     *
     * @return {@code true} when enabled
     */
    @Schema(description = "Whether the endpoint is enabled", requiredMode = Schema.RequiredMode.REQUIRED)
    boolean enabled();

    /**
     * Whether a key or key file is stored for the endpoint.
     *
     * @return {@code true} when a key is stored
     */
    @Schema(description = "Whether a key or key file is stored; the key itself is never returned", requiredMode = Schema.RequiredMode.REQUIRED)
    boolean hasKey();

    /**
     * {@code key=value} configuration of {@code awss3} / {@code static} endpoints with secret
     * values masked; {@code null} for other protocols.
     *
     * @return the masked properties, or {@code null}
     */
    @Nullable
    @Schema(description = "key=value configuration of awss3/static endpoints, secret values masked; null otherwise")
    String properties();
}
