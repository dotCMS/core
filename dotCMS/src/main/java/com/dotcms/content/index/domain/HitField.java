package com.dotcms.content.index.domain;

import java.util.List;
import javax.annotation.Nullable;

/**
 * One field value the query asked for ({@code docvalue_fields}, {@code fields}, {@code stored_fields}),
 * read in templates as {@code $hit.fields.name}. Answers the members of Elasticsearch's
 * {@code DocumentField} templates use (#38914).
 *
 * @param getName   the field name
 * @param getValues the values the engine returned; empty, never {@code null}
 */
public record HitField(String getName, List<Object> getValues) {

    /** Canonical constructor; a {@code null} value list becomes empty. */
    public HitField {
        getValues = getValues == null ? List.of() : getValues;
    }

    /** @return the first value, or {@code null} when there is none */
    @Nullable
    public Object getValue() {
        return getValues.isEmpty() ? null : getValues.get(0);
    }
}
