package com.example.api;

/**
 * Helper type with a nested class and a deprecated method.
 */
public class SampleHelper {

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
     */
    @Deprecated
    public void legacy() {
    }

    /**
     * Current helper entry point.
     */
    public void current() {
    }
}
