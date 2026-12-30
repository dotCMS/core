package com.dotcms.observability.cluster;

import com.dotcms.rest.api.v1.DotObjectMapperProvider;

/**
 * One node's reply to an every-node query.
 *
 * @param serverId the node's server id
 * @param name     the node's readable name
 * @param self     whether it is the node that asked
 * @param answer   how it answered
 * @param body     its answer: the object itself for this node; for another node the type it was asked for; {@code null} unless
 *                 it answered
 */
public record NodeReply(String serverId, String name, boolean self, NodeAnswer answer, Object body) {

    /**
     * Returns the answer as the given type, converting parsed JSON when needed.
     *
     * @param type the type to read the answer as
     * @param <T>  the type
     * @return the answer, or {@code null} when the node did not answer
     * @throws IllegalArgumentException when the answer cannot be read as that type
     */
    public <T> T body(final Class<T> type) {
        if (body == null || type.isInstance(body)) {
            return type.cast(body);
        }
        return DotObjectMapperProvider.getInstance().getDefaultObjectMapper().convertValue(body, type);
    }
}
