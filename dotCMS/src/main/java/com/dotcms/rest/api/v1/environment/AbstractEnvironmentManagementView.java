package com.dotcms.rest.api.v1.environment;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import io.swagger.v3.oas.annotations.media.Schema;
import org.immutables.value.Value;

import java.util.List;

/**
 * An environment as the Publishing Environments dialog manages it: push mode, who can send to it
 * and its endpoints.
 *
 * @since Dec 2026
 */
@Value.Style(typeImmutable = "*", typeAbstract = "Abstract*")
@Value.Immutable
@JsonSerialize(as = EnvironmentManagementView.class)
@JsonDeserialize(as = EnvironmentManagementView.class)
@Schema(description = "A push-publishing environment for management")
public interface AbstractEnvironmentManagementView {

    /**
     * Environment id.
     *
     * @return the id
     */
    @Schema(description = "Environment id", requiredMode = Schema.RequiredMode.REQUIRED)
    String id();

    /**
     * Environment name, unique on the server.
     *
     * @return the name
     */
    @Schema(description = "Environment name, unique on the server", requiredMode = Schema.RequiredMode.REQUIRED)
    String name();

    /**
     * Push mode: {@code PUSH_TO_ONE} or {@code PUSH_TO_ALL}.
     *
     * @return the push mode
     */
    @Schema(description = "Push mode", allowableValues = {"PUSH_TO_ONE", "PUSH_TO_ALL"}, requiredMode = Schema.RequiredMode.REQUIRED)
    String pushMode();

    /**
     * Users and roles allowed to send to the environment.
     *
     * @return who can send
     */
    @Schema(description = "Users and roles allowed to send to the environment", requiredMode = Schema.RequiredMode.REQUIRED)
    List<WhoCanSendView> whoCanSend();

    /**
     * The environment's endpoints that receive bundles from this server, in the order the legacy
     * Configuration tab lists them. Receiving ("Receive From") endpoints are not included.
     *
     * @return the endpoints
     */
    @Schema(description = "Endpoints this server sends to; receiving endpoints excluded", requiredMode = Schema.RequiredMode.REQUIRED)
    List<EndpointManagementView> endpoints();
}
