package com.dotcms.rest.api.v1.observability;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * A user as the logging views show one: the user id and the name at the time. Never an email address.
 *
 * @param userId the user id
 * @param name   the display name, or {@code null}
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record UserRefView(String userId, String name) {

    /**
     * Builds the view, or none when there is no user.
     *
     * @param userId the user id, or {@code null}
     * @param name   the display name, or {@code null}
     * @return the view, or {@code null} when {@code userId} is {@code null}
     */
    public static UserRefView of(final String userId, final String name) {
        return userId == null ? null : new UserRefView(userId, name);
    }
}
