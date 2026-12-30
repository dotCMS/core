package com.dotcms.contenttype.business;

import java.util.List;

/**
 * What {@link StoryBlockAPI#toStoryBlockValue(String, String, java.util.function.Supplier)} made of a value submitted
 * for a Block Editor field.
 *
 * @param value    the value to store in the field: the converted Tiptap JSON document, the
 *                 submitted value as it came (JSON, blank, or a value that could not be
 *                 converted), or the document already stored when the submitted value was not
 *                 applied
 * @param warnings what the caller should tell whoever sent the value, for example that the stored
 *                 document was kept or that blocks of it were replaced; empty when there is
 *                 nothing to say
 */
public record StoryBlockConversion(String value, List<String> warnings) {

    /**
     * Copies the warnings, so the result can't change after it is returned.
     */
    public StoryBlockConversion {
        warnings = List.copyOf(warnings);
    }
}
