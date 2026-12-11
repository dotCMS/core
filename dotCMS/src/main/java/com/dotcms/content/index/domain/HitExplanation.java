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

    /**
     * Whether this node matched, read in templates as {@code $explanation.match} (#38914). Neither
     * engine's client hands the flag over, so a node with a value other than zero counts as a
     * match, which is how the engines build it.
     *
     * @return {@code true} when the value is set and not zero
     */
    public boolean isMatch() {
        return getValue != null && getValue.doubleValue() != 0d;
    }
}
