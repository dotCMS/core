package com.dotcms.rest.api.v1.publishing;

/**
 * Whether this server sent a bundle in the publishing queue or received it, from another server
 * or from a user who uploaded it by hand.
 *
 * @since Dec 2026
 */
public enum PublishingDirection {
    /** This server sent, or is preparing to send, the bundle. */
    SENT,
    /** This server received the bundle from another server, or a user uploaded it by hand. */
    RECEIVED
}
