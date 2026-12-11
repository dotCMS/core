package com.dotcms.rest.api.v1.environment;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import io.swagger.v3.oas.annotations.media.Schema;
import org.immutables.value.Value;

import java.util.List;

/**
 * Every push-publishing environment, for the people who manage them, plus what the dialog needs to
 * know about the current user.
 *
 * @since Dec 2026
 */
@Value.Style(typeImmutable = "*", typeAbstract = "Abstract*")
@Value.Immutable
@JsonSerialize(as = EnvironmentsListingView.class)
@JsonDeserialize(as = EnvironmentsListingView.class)
@Schema(description = "Every push-publishing environment, for management")
public interface AbstractEnvironmentsListingView {

    /**
     * Whether the current user may request an authorization token from a receiving server
     * (Get Token): a CMS Admin, on a server where requesting tokens from receivers is turned on.
     *
     * @return {@code true} when Get Token is allowed
     */
    @Schema(description = "Whether the current user may request a token from a receiving server", requiredMode = Schema.RequiredMode.REQUIRED)
    boolean canRequestToken();

    /**
     * Every environment, ordered by name.
     *
     * @return the environments
     */
    @Schema(description = "Every environment, ordered by name", requiredMode = Schema.RequiredMode.REQUIRED)
    List<EnvironmentManagementView> environments();
}
