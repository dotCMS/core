package com.dotcms.content.index.migration.vtl;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.StringTokenizer;
import org.apache.velocity.runtime.parser.ParseException;
import org.apache.velocity.runtime.parser.TokenMgrError;
import org.apache.velocity.runtime.parser.node.ASTDirective;
import org.apache.velocity.runtime.parser.node.ASTStringLiteral;
import org.apache.velocity.runtime.parser.node.Node;
import org.apache.velocity.runtime.parser.node.SimpleNode;

/**
 * Reads the {@code #parse} and {@code #dotParse} includes of a piece of Velocity code without
 * rendering it, so that a finding inside an included file can be attributed to every object that
 * includes it (FR-003). Resolving a path or a {@code /dA/} reference to a concrete object is done by
 * the audit service, which has database access.
 */
public final class IncludeGraph {

    private static final Set<String> INCLUDE_DIRECTIVES = Set.of("parse", "dotParse");
    private static final String DOT_ASSET_PREFIX = "/dA";
    private static final String SITE_PREFIX = "//";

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
        final String code = piece.code();
        if (code == null || (!code.contains("parse") && !code.contains("Parse"))) {
            return List.of();
        }
        final SimpleNode root;
        try {
            root = VtlParser.parse(code);
        } catch (final ParseException | TokenMgrError e) {
            // the analyzer reports the piece as not parseable; there is nothing to follow here
            return List.of();
        }
        final List<Include> includes = new ArrayList<>();
        collect(root, includes);
        return List.copyOf(includes);
    }

    /**
     * Resolves one include argument the way {@code DotParse} reads it at render time, without
     * looking anything up: {@code /dA/<id>[/<field>[/<name>]]}, {@code //site/path} or a path on
     * the includer's site.
     *
     * @param path the literal argument, without quotes
     * @return the target
     */
    static Target targetOf(final String path) {
        if (path.startsWith(DOT_ASSET_PREFIX)) {
            final StringTokenizer tokens = new StringTokenizer(path, "/");
            if (tokens.countTokens() < 2) {
                return new Unresolvable("A /dA/ include without an id.");
            }
            tokens.nextToken();
            final String idOrInode = tokens.nextToken();
            final String field = tokens.hasMoreTokens() ? tokens.nextToken() : null;
            return new DotAssetTarget(idOrInode, field);
        }
        if (path.startsWith(SITE_PREFIX)) {
            final String withoutPrefix = path.substring(SITE_PREFIX.length());
            final int slash = withoutPrefix.indexOf('/');
            if (slash <= 0) {
                return new Unresolvable("A //site include without a path.");
            }
            return new PathTarget(withoutPrefix.substring(0, slash), withoutPrefix.substring(slash));
        }
        return new PathTarget(null, path);
    }

    /**
     * Adds every {@code #parse}/{@code #dotParse} found under a node, in source order.
     *
     * @param node     the node to search
     * @param includes where the includes are added
     */
    private static void collect(final Node node, final List<Include> includes) {
        if (node instanceof ASTDirective directive
                && INCLUDE_DIRECTIVES.contains(directive.getDirectiveName())
                && directive.jjtGetNumChildren() > 0) {
            includes.add(include(directive));
        }
        for (int i = 0; i < node.jjtGetNumChildren(); i++) {
            collect(node.jjtGetChild(i), includes);
        }
    }

    /**
     * Describes one include directive: its path, its line and what that path points to.
     *
     * @param directive an include directive with at least one argument
     * @return the include; unresolvable when its path is built at render time
     */
    private static Include include(final ASTDirective directive) {
        final Node argument = directive.jjtGetChild(0);
        final int line = directive.getFirstToken().beginLine;
        final String name = directive.getDirectiveName();
        if (argument instanceof ASTStringLiteral literal) {
            final String image = literal.getFirstToken().image;
            final String path = image.length() >= 2 ? image.substring(1, image.length() - 1) : image;
            if (image.startsWith("\"") && (path.contains("$") || path.contains("#"))) {
                return new Include(name, path, line,
                        new Unresolvable("The path is built at render time."));
            }
            return new Include(name, path, line, targetOf(path));
        }
        final String raw = argument instanceof SimpleNode simple && simple.literal() != null
                ? simple.literal().trim() : "";
        return new Include(name, raw, line, new Unresolvable("The path is computed at render time."));
    }
}
