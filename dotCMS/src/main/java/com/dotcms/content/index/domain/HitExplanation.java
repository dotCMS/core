package com.dotcms.content.index.domain;

import java.util.List;

/**
 * How the engine computed a hit's score, as a tree: each node has a value, a description and the
 * nodes it was computed from. Present only when the query asked for {@code explain} (#38766).
 *
 * @param getValue       the value of this node
 * @param getDescription what this node computed
 * @param getDetails     the nodes this one was computed from; empty, never {@code null}
 */
public record HitExplanation(
        Number getValue,
        String getDescription,
        List<HitExplanation> getDetails) {

    /** Canonical constructor; a {@code null} detail list becomes empty. */
    public HitExplanation {
        getDetails = getDetails == null ? List.of() : List.copyOf(getDetails);
    }
}
