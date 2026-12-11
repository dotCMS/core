package com.dotcms.rest.api.v1.environment;

import com.dotcms.annotations.Nullable;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import io.swagger.v3.oas.annotations.media.Schema;
import org.immutables.value.Value;

/**
 * Whether this server can reach an endpoint's receiver and the receiver accepts its key, as the
 * Status column of the Publishing Environments dialog shows it.
 *
 * @since Dec 2026
 */
@Value.Style(typeImmutable = "*", typeAbstract = "Abstract*")
@Value.Immutable
@JsonSerialize(as = EndpointStatusView.class)
@JsonDeserialize(as = EndpointStatusView.class)
@Schema(description = "Outcome of the status check of a push-publishing endpoint")
public interface AbstractEndpointStatusView {

    /**
     * Endpoint id.
     *
     * @return the id
     */
    @Schema(description = "Endpoint id", requiredMode = Schema.RequiredMode.REQUIRED)
    String endpointId();

    /**
     * {@code SUCCESS}, {@code FAILED}, {@code NOT_AVAILABLE} when the receiver's answer says nothing
     * about the key, or {@code NOT_APPLICABLE} for static endpoints, which have no receiver to ask.
     *
     * @return the status
     */
    @Schema(description = "Outcome of the check", requiredMode = Schema.RequiredMode.REQUIRED,
            allowableValues = {"SUCCESS", "FAILED", "NOT_AVAILABLE", "NOT_APPLICABLE"})
    String status();

    /**
     * Why the check failed: {@code UNREACHABLE}, {@code TOKEN_INVALID}, {@code TOKEN_EXPIRED} or
     * {@code NO_KEY}; {@code null} unless the status is {@code FAILED}.
     *
     * @return the reason, or {@code null}
     */
    @Nullable
    @Schema(description = "Why the check failed; null unless status is FAILED",
            allowableValues = {"UNREACHABLE", "TOKEN_INVALID", "TOKEN_EXPIRED", "NO_KEY"})
    String reason();

    /**
     * When the receiver was asked, as ISO-8601; {@code null} when it was not asked.
     *
     * @return the check time, or {@code null}
     */
    @Nullable
    @Schema(description = "ISO-8601 time the receiver was asked; null when it was not")
    String checkedAt();
}
