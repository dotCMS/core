package com.example.api;

/**
 * Sample API used by the doclet fixture tests.
 *
 * @since 1.0
 */
public interface SampleApi extends Labeled {

    /**
     * Finds an item by name.
     *
     * @param name the item name
     * @return the matching item
     * @see SampleApi#find(String, boolean)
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
     * @return a helper
     */
    SampleHelper helper();

    /**
     * {@inheritDoc}
     */
    @Override
    String label();
}
