package com.dotcms.observability.logging;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.io.Serializable;

/**
 * Published on {@code CLUSTER_WIDE_EVENT} after every write to the logging state. It only prompts each node to re-read
 * the stored state; a node never applies what the event carries, so duplicates and any order of arrival are harmless.
 */
public class LoggingStateChangedEvent implements Serializable {

    private static final long serialVersionUID = 1L;

    private long version;
    private String serverId;

    /** For deserialisers that need a no-argument constructor. */
    public LoggingStateChangedEvent() {
    }

    /**
     * @param version  the version of the write
     * @param serverId the node that made it
     */
    @JsonCreator
    public LoggingStateChangedEvent(@JsonProperty("version") final long version,
            @JsonProperty("serverId") final String serverId) {
        this.version = version;
        this.serverId = serverId;
    }

    /**
     * Returns the version of the write.
     *
     * @return the version
     */
    public long getVersion() {
        return version;
    }

    /**
     * Returns the node that made the write.
     *
     * @return its server id
     */
    public String getServerId() {
        return serverId;
    }
}
