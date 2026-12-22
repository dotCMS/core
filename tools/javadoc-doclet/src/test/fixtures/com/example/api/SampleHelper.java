package com.example.api;

/**
 * Helper type with a nested class and a deprecated method.
 *
 * Holds {@code List<String>} values. See {@link #current()} and {@link this#current()}.
 */
public class SampleHelper {

    public SampleHelper() {
    }

    /**
     * Find the system host
     *
     * @return the system host
     */
    public String findSystemHost() {
        return "host";
    }

    /**
     * Nested holder documented as its own type.
     */
    public static class Nested {
        /**
         * Nested value.
         */
        public String value;
    }

    /**
     * Old helper entry point.
     *
     * @deprecated Use {@link #current()} instead.
     * @since 1.0
     * @see SampleHelper#current()
     */
    @Deprecated
    public void legacy() {
    }

    /**
     * Current helper entry point.
     *
     * @since 2.0
     * @see #legacy()
     */
    public void current() {
    }
}
