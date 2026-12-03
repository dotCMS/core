package com.dotcms.content.index.migration.equivalence;

import java.util.List;
import java.util.Optional;

/**
 * Classifies every public member of the old Elasticsearch search-result types — the
 * {@code $estool.esSearch} result, the {@code $estool.esRaw} response, their hits, each hit and each
 * item — into a neutral equivalent or "no equivalent" (FR-006). It depends on neither Velocity nor
 * REST, so any migration audit, such as the plugin audit of #37466, can use the same table (FR-009).
 */
public final class EquivalenceTable {

    private static final EquivalenceTable STANDARD = new EquivalenceTable(List.of());

    private final List<EquivalenceEntry> entries;

    private EquivalenceTable(final List<EquivalenceEntry> entries) {
        this.entries = List.copyOf(entries);
    }

    /**
     * The table used by the product.
     *
     * @return the standard table
     */
    public static EquivalenceTable standard() {
        return STANDARD;
    }

    /**
     * Every entry, in declaration order.
     *
     * @return an unmodifiable list of entries
     */
    public List<EquivalenceEntry> entries() {
        return entries;
    }

    /**
     * Looks up the entry for one member of one old type.
     *
     * @param oldType fully qualified name of the old type
     * @param member  the Java member name
     * @return the entry, or empty when the member is not in the table
     */
    public Optional<EquivalenceEntry> find(final String oldType, final String member) {
        return entries.stream()
                .filter(entry -> entry.oldType().equals(oldType) && entry.member().equals(member))
                .findFirst();
    }
}
