package com.dotcms.content.index.migration.vtl;

import java.util.List;

/**
 * Reads the {@code #parse} and {@code #dotParse} includes of a piece of Velocity code without
 * rendering it, so that a finding inside an included file can be attributed to every object that
 * includes it (FR-003). Resolving a path or a {@code /dA/} reference to a concrete object is done by
 * the audit service, which has database access.
 */
public final class IncludeGraph {

    private IncludeGraph() {
    }

    /**
     * One include found in the code.
     *
     * @param directive   {@code parse} or {@code dotParse}
     * @param rawArgument the argument as written in the code
     * @param line        1-based line of the directive
     * @param target      what the include points to
     */
    public record Include(String directive, String rawArgument, int line, Target target) {
    }

    /** What an include points to. */
    public sealed interface Target permits PathTarget, DotAssetTarget, Unresolvable {
    }

    /**
     * A file addressed by path.
     *
     * @param siteName the site named in a {@code //site/path} include, or {@code null} for the
     *                 includer's own site
     * @param path     the path within the site, starting with {@code /}
     */
    public record PathTarget(String siteName, String path) implements Target {
    }

    /**
     * A binary addressed through {@code /dA/}.
     *
     * @param idOrInode the identifier or inode (or a shorty of either) after {@code /dA/}
     * @param field     the binary field named after it, or {@code null} for the default field
     */
    public record DotAssetTarget(String idOrInode, String field) implements Target {
    }

    /**
     * An include whose path is computed at render time.
     *
     * @param reason why it cannot be resolved statically
     */
    public record Unresolvable(String reason) implements Target {
    }

    /**
     * Lists every include in a piece of code, in source order.
     *
     * @param piece the code to read
     * @return the includes found
     */
    public static List<Include> includesOf(final CodePiece piece) {
        throw new UnsupportedOperationException("Not implemented yet (#37520 T018)");
    }
}
