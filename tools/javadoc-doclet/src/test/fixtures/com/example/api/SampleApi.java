package com.example.api;

import com.example.other.ImportedType;

/**
 * Sample API used by the doclet fixture tests.
 *
 * Links to {@link ImportedType} and {@link #find(String)}.
 * The default limit is {@value #LIMIT} and the label is {@value #LABEL}.
 *
 * @since 1.0
 */
public interface SampleApi extends Labeled {

    /**
     * Default item limit. {@value}
     */
    int LIMIT = 25;

    /**
     * Fixture label printed by {@code {@value}}.
     */
    String LABEL = "sample";


    /**
     * Finds an item by name, or {@link #find(String, boolean)}.
     *
     * @param name the item name
     * @return the matching item
     * @see <a href="https://example.test/formats">Valid formats</a>
     */
    String find(String name);

    /**
     * Finds an item by name, optionally ignoring case.
     *
     * @param name the item name
     * @param ignoreCase whether to ignore case
     * @return the matching item
     */
    String find(String name, boolean ignoreCase);

    /**
     * Joins values with a separator.
     *
     * @param values the values to join
     * @return the joined text
     */
    String join(String[] values);

    /**
     * Formats values.
     *
     * @param values the values to format
     * @return the formatted text
     */
    String format(String... values);

    /**
     * Links to {@link SampleHelper} and {@link String}.
     *
     * Holds {@code List<String>} values.
     *
     * @return a helper
     */
    SampleHelper helper();

    /**
     * Returns nothing useful.
     *
     * @return
     */
    String emptyReturn();

    /**
     * Looks up a name and documents an undeclared failure.
     *
     * @param name the item name
     * @return the matching item
     * @throws IllegalStateException if the name cannot be resolved
     */
    String lookup(String name);

    /**
     * {@inheritDoc}
     */
    @Override
    String label();
}
