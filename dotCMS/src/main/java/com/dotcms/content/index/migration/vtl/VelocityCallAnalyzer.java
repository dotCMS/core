package com.dotcms.content.index.migration.vtl;

import com.dotcms.content.index.migration.equivalence.EquivalenceTable;
import java.util.List;

/**
 * Finds the deprecated {@code $estool.esSearch}/{@code $estool.esRaw} calls in one piece of
 * Velocity code and every member read from their results, and classifies each through the
 * {@link EquivalenceTable}. It parses the code without rendering it, so it never runs customer code
 * and never registers or clears macros.
 */
public class VelocityCallAnalyzer {

    private final EquivalenceTable table;

    /**
     * @param table the equivalence table used to classify every member read from a result
     */
    public VelocityCallAnalyzer(final EquivalenceTable table) {
        this.table = table;
    }

    /**
     * Analyses one piece of code. The returned findings have no includers yet and are marked
     * {@link Finding.Status#OPEN}; the audit service merges versions and adds includers.
     *
     * @param piece the code to analyse
     * @return every finding in the piece, in source order
     */
    public List<Finding> analyze(final CodePiece piece) {
        throw new UnsupportedOperationException("Not implemented yet (#37520 T017)");
    }
}
