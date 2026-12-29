package com.example.api;

/**
 * Generic holder used to check type-variable anchors.
 *
 * @param <T> the boxed value type
 */
public class GenericBox<T> {

    /**
     * Returns the given value.
     *
     * @param value the value to return
     * @return the same value
     */
    public T identity(T value) {
        return value;
    }
}
