package com.dotcms.content.index.migration.drift;

import java.util.Optional;

/** The content slot a drift walk compares: the working versions or the live ones. */
public enum DriftSlot {

    WORKING("working"),
    LIVE("live");

    private final String wireName;

    DriftSlot(final String wireName) {
        this.wireName = wireName;
    }

    /**
     * The name used in the {@code index} request parameter, the response and the cursor.
     *
     * @return {@code working} or {@code live}
     */
    public String wireName() {
        return wireName;
    }

    /**
     * Reads the {@code index} request parameter. Only the exact lower-case names are accepted.
     *
     * @param value the raw parameter value, possibly null
     * @return the slot, or empty when the value is not a known slot name
     */
    public static Optional<DriftSlot> parse(final String value) {
        for (final DriftSlot slot : values()) {
            if (slot.wireName.equals(value)) {
                return Optional.of(slot);
            }
        }
        return Optional.empty();
    }
}
