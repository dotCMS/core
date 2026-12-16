package com.dotcms.content.index.domain;

import java.util.List;

/**
 * The highlight fragments of one field, read in templates as {@code $hit.highlightFields.title}.
 * Answers the members of Elasticsearch's {@code HighlightField} templates use (#38914).
 *
 * @param getName      the field name
 * @param getFragments the fragments, in engine order; empty, never {@code null}
 */
public record HitHighlightField(String getName, List<String> getFragments) {

    /** Canonical constructor; a {@code null} fragment list becomes empty. */
    public HitHighlightField {
        getFragments = getFragments == null ? List.of() : List.copyOf(getFragments);
    }

    /** @return the field name */
    public String name() {
        return getName;
    }

    /** @return the fragments */
    public List<String> fragments() {
        return getFragments;
    }
}
