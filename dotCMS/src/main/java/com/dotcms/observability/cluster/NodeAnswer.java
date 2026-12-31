package com.dotcms.observability.cluster;

/**
 * How a node answered an every-node query.
 */
public enum NodeAnswer {
    /** The node answered in time. */
    ANSWERED,
    /** The node did not answer within its deadline, or refused the connection. */
    NOT_ANSWERING,
    /** The call failed in any other way, such as an error status or an answer that could not be read. */
    FAILED
}
