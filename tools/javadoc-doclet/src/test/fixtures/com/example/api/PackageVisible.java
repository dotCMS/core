package com.example.api;

/**
 * Package-private type that the HTML run includes because {@code show} is package.
 */
class PackageVisible {

    /**
     * Package-private operation.
     *
     * @return a label
     */
    String label() {
        return "package";
    }
}
