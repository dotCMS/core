package com.dotcms.content.index.migration.equivalence;

import java.util.EnumSet;
import java.util.Set;

/**
 * How one member of an old search-result type maps onto the neutral types: either it has an
 * equivalent the tool may write, or it has none and a person must decide (FR-006).
 */
public sealed interface Outcome permits Outcome.Equivalent, Outcome.NoEquivalent {

    /**
     * The member has a replacement that returns the same value, renders the same text and behaves
     * the same for the listed uses.
     *
     * @param replacement the member path written instead, relative to the same receiver, e.g.
     *                    {@code hits.hits.size()} for {@code count}
     * @param newType     the simple name of the neutral type the replacement returns
     * @param allowedUses the uses for which the replacement is equivalent; any other use of the
     *                    value makes the finding manual
     */
    record Equivalent(String replacement, String newType, Set<ValueUse> allowedUses)
            implements Outcome {

        /**
         * Builds an equivalent that holds for every use.
         *
         * @param replacement the member path written instead
         * @param newType     the simple name of the neutral type the replacement returns
         * @return the outcome
         */
        public static Equivalent forAllUses(final String replacement, final String newType) {
            return new Equivalent(replacement, newType, EnumSet.allOf(ValueUse.class));
        }
    }

    /**
     * The member has no neutral replacement.
     *
     * @param reason why, in words shown to the operator
     */
    record NoEquivalent(String reason) implements Outcome {
    }
}
