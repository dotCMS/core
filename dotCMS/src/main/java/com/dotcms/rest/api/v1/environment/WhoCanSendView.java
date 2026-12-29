package com.dotcms.rest.api.v1.environment;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.Objects;

/**
 * A user or role allowed to send bundles to an environment.
 *
 * @param id   role id, as the environment write form expects it in {@code whoCanSend}; a user is
 *             represented by their own user role
 * @param name display name: the role name, or the user's name for a user role
 * @param type {@code USER} or {@code ROLE}
 * @since Dec 2026
 */
@Schema(description = "A user or role allowed to send bundles to an environment")
public record WhoCanSendView(
        @Schema(description = "Role id; a user is represented by their user role", requiredMode = Schema.RequiredMode.REQUIRED)
        String id,
        @Schema(description = "Role name, or the user's name for a user role", requiredMode = Schema.RequiredMode.REQUIRED)
        String name,
        @Schema(description = "USER or ROLE", allowableValues = {"USER", "ROLE"}, requiredMode = Schema.RequiredMode.REQUIRED)
        String type) {

    /**
     * Checks that every required value is present.
     */
    public WhoCanSendView {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(type, "type");
    }

    /**
     * Starts a view.
     *
     * @return a new builder
     */
    public static Builder builder() {
        return new Builder();
    }

    /** Builds a {@link WhoCanSendView}; replace with {@code @RecordBuilder} going forward. */
    public static final class Builder {
        private String id;
        private String name;
        private String type;

        /**
         * @param id the role id
         * @return this builder
         */
        public Builder id(final String id) {
            this.id = id;
            return this;
        }

        /**
         * @param name the display name
         * @return this builder
         */
        public Builder name(final String name) {
            this.name = name;
            return this;
        }

        /**
         * @param type {@code USER} or {@code ROLE}
         * @return this builder
         */
        public Builder type(final String type) {
            this.type = type;
            return this;
        }

        /**
         * @return the view
         */
        public WhoCanSendView build() {
            return new WhoCanSendView(id, name, type);
        }
    }
}
