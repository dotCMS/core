package com.dotcms.rest.api.v1.environment;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import io.swagger.v3.oas.annotations.media.Schema;
import org.immutables.value.Value;

/**
 * A user or role allowed to send bundles to an environment.
 *
 * @since Dec 2026
 */
@Value.Style(typeImmutable = "*", typeAbstract = "Abstract*")
@Value.Immutable
@JsonSerialize(as = WhoCanSendView.class)
@JsonDeserialize(as = WhoCanSendView.class)
@Schema(description = "A user or role allowed to send bundles to an environment")
public interface AbstractWhoCanSendView {

    /**
     * Role id, as the environment write form expects it in {@code whoCanSend}. A user is
     * represented by their own user role.
     *
     * @return the role id
     */
    @Schema(description = "Role id; a user is represented by their user role", requiredMode = Schema.RequiredMode.REQUIRED)
    String id();

    /**
     * Display name: the role name, or the user's name for a user role.
     *
     * @return the display name
     */
    @Schema(description = "Role name, or the user's name for a user role", requiredMode = Schema.RequiredMode.REQUIRED)
    String name();

    /**
     * Whether this entry is a user or a role.
     *
     * @return {@code USER} or {@code ROLE}
     */
    @Schema(description = "USER or ROLE", allowableValues = {"USER", "ROLE"}, requiredMode = Schema.RequiredMode.REQUIRED)
    String type();
}
