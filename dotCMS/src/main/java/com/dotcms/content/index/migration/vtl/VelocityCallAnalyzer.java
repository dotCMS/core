package com.dotcms.content.index.migration.vtl;

import com.dotcms.content.index.migration.equivalence.EquivalenceEntry;
import com.dotcms.content.index.migration.equivalence.EquivalenceTable;
import com.dotcms.content.index.migration.equivalence.Outcome.Equivalent;
import com.dotcms.content.index.migration.equivalence.Outcome.NoEquivalent;
import com.dotcms.content.index.migration.equivalence.ValueUse;
import com.dotcms.content.index.migration.vtl.Finding.Affects;
import com.dotcms.content.index.migration.vtl.Finding.Classification;
import com.dotcms.content.index.migration.vtl.Finding.Severity;
import com.dotcms.content.index.migration.vtl.Finding.Status;
import com.dotcms.rendering.velocity.util.VelocityUtil;
import com.dotmarketing.util.Logger;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.apache.velocity.runtime.parser.ParseException;
import org.apache.velocity.runtime.parser.Token;
import org.apache.velocity.runtime.parser.TokenMgrError;
import org.apache.velocity.runtime.parser.node.ASTAddNode;
import org.apache.velocity.runtime.parser.node.ASTAndNode;
import org.apache.velocity.runtime.parser.node.ASTBlock;
import org.apache.velocity.runtime.parser.node.ASTDirective;
import org.apache.velocity.runtime.parser.node.ASTDivNode;
import org.apache.velocity.runtime.parser.node.ASTEQNode;
import org.apache.velocity.runtime.parser.node.ASTElseIfStatement;
import org.apache.velocity.runtime.parser.node.ASTExpression;
import org.apache.velocity.runtime.parser.node.ASTGENode;
import org.apache.velocity.runtime.parser.node.ASTGTNode;
import org.apache.velocity.runtime.parser.node.ASTIdentifier;
import org.apache.velocity.runtime.parser.node.ASTIfStatement;
import org.apache.velocity.runtime.parser.node.ASTIndex;
import org.apache.velocity.runtime.parser.node.ASTLENode;
import org.apache.velocity.runtime.parser.node.ASTLTNode;
import org.apache.velocity.runtime.parser.node.ASTMethod;
import org.apache.velocity.runtime.parser.node.ASTModNode;
import org.apache.velocity.runtime.parser.node.ASTMulNode;
import org.apache.velocity.runtime.parser.node.ASTNENode;
import org.apache.velocity.runtime.parser.node.ASTNotNode;
import org.apache.velocity.runtime.parser.node.ASTOrNode;
import org.apache.velocity.runtime.parser.node.ASTReference;
import org.apache.velocity.runtime.parser.node.ASTSetDirective;
import org.apache.velocity.runtime.parser.node.ASTStringLiteral;
import org.apache.velocity.runtime.parser.node.ASTSubtractNode;
import org.apache.velocity.runtime.parser.node.ASTprocess;
import org.apache.velocity.runtime.parser.node.Node;
import org.apache.velocity.runtime.parser.node.SimpleNode;

/**
 * Finds the deprecated {@code $estool.esSearch}/{@code $estool.esRaw} calls in one piece of
 * Velocity code and every member read from their results, and classifies each through the
 * {@link EquivalenceTable}. It parses the code without rendering it, so it never runs customer code
 * and never registers or clears macros.
 *
 * <p>The tree is read before {@code init()}, so names and positions come from the tokens (research
 * R9). Results are followed through {@code #set} variables, {@code #foreach} loop variables and
 * member chains; anything the analyzer cannot follow safely makes the call manual.
 */
public class VelocityCallAnalyzer {

    private static final String TOOL = "estool";
    private static final String ES_RAW = "esRaw";
    private static final String ES_SEARCH = "esSearch";

    private static final String ES_SEARCH_RESULTS = "com.dotcms.content.elasticsearch.business.ESSearchResults";
    private static final String SEARCH_RESPONSE = "org.elasticsearch.action.search.SearchResponse";
    private static final String SEARCH_HITS = "org.elasticsearch.search.SearchHits";
    private static final String SEARCH_HIT = "org.elasticsearch.search.SearchHit";
    private static final String TOTAL_HITS = "org.apache.lucene.search.TotalHits";
    private static final String AGGREGATIONS = "org.elasticsearch.search.aggregations.Aggregations";
    private static final String TIME_VALUE = "org.elasticsearch.common.unit.TimeValue";
    private static final String CONTENTLET = "com.dotmarketing.portlets.contentlet.model.Contentlet";
    /** Not a Java type: the array returned by {@code SearchHits.getHits()}. */
    private static final String HIT_ARRAY = "SearchHit[]";

    /** The old types each followed member returns, so the chain can go on. */
    private static final Map<String, String> RETURNS = Map.ofEntries(
            Map.entry(ES_SEARCH_RESULTS + "#getHits", SEARCH_HITS),
            Map.entry(ES_SEARCH_RESULTS + "#get", CONTENTLET),
            Map.entry(ES_SEARCH_RESULTS + "#getResponse", SEARCH_RESPONSE),
            Map.entry(ES_SEARCH_RESULTS + "#getAggregations", AGGREGATIONS),
            Map.entry(SEARCH_RESPONSE + "#getHits", SEARCH_HITS),
            Map.entry(SEARCH_RESPONSE + "#getTook", TIME_VALUE),
            Map.entry(SEARCH_RESPONSE + "#getAggregations", AGGREGATIONS),
            Map.entry(SEARCH_HITS + "#getAt", SEARCH_HIT),
            Map.entry(SEARCH_HITS + "#getHits", HIT_ARRAY),
            Map.entry(SEARCH_HITS + "#getTotalHits", TOTAL_HITS));

    /** Members whose fixed rule replaces the member finding, because their shape changed. */
    private static final Set<String> SUGGESTION_MEMBERS =
            Set.of(ES_SEARCH_RESULTS + "#getSuggestions", SEARCH_RESPONSE + "#getSuggest");

    /**
     * Uses of a followed value as a whole that would expose that the replacement is a different
     * type. Member access, iteration and assignment are followed instead.
     */
    private static final Set<ValueUse> WHOLE_VALUE_USES =
            EnumSet.of(ValueUse.RENDER, ValueUse.ARGUMENT, ValueUse.ARITHMETIC, ValueUse.COMPARE);

    private static final Pattern CALL_TEXT = Pattern.compile("\\$!?\\{?estool}?\\.(esSearch|esRaw)\\b");
    /** Unparsed blocks first, so a comment marker inside one is not taken as a comment. */
    private static final Pattern COMMENT = Pattern.compile("(?s)#\\[\\[.*?]]#|#\\*.*?\\*#|##[^\\n]*");
    private static final Pattern MENTIONS_CALL = Pattern.compile("es(Search|Raw)");

    private final EquivalenceTable table;
    private final Map<String, Map<String, EquivalenceEntry>> entriesByForm = new HashMap<>();

    /**
     * @param table the equivalence table used to classify every member read from a result
     */
    public VelocityCallAnalyzer(final EquivalenceTable table) {
        this.table = table;
        for (final EquivalenceEntry entry : table.entries()) {
            final Map<String, EquivalenceEntry> forms =
                    entriesByForm.computeIfAbsent(entry.oldType(), type -> new HashMap<>());
            forms.putIfAbsent(entry.member(), entry);
            entry.velocityForms().stream()
                    .filter(form -> !form.endsWith("()"))
                    .forEach(form -> forms.putIfAbsent(form, entry));
        }
    }

    /**
     * Analyses one piece of code. The returned findings have no includers yet and are marked
     * {@link Finding.Status#OPEN}; the audit service merges versions and adds includers.
     *
     * @param piece the code to analyse
     * @return every finding in the piece, in source order
     */
    public List<Finding> analyze(final CodePiece piece) {
        return analyze(piece, false);
    }

    /**
     * Analyses one piece of code, knowing whether other code shares its Velocity context.
     *
     * @param piece  the code to analyse
     * @param shared whether code that runs after this piece can read its variables: the piece is
     *               included by other code, or it is container code
     * @return every finding in the piece, in source order
     */
    public List<Finding> analyze(final CodePiece piece, final boolean shared) {
        if (piece.unreadable() != null) {
            // the version was not read, so say so instead of leaving it out of the report
            return List.of(new Walk(piece).finding(1, 1, VtlRules.NOT_READABLE, Classification.MANUAL,
                    Severity.NORMAL, piece.unreadable()));
        }
        final String code = piece.code();
        if (code == null || !MENTIONS_CALL.matcher(code).find()) {
            return List.of();
        }
        final Walk walk = new Walk(piece);
        final SimpleNode root;
        try {
            root = VtlParser.parse(code);
        } catch (final ParseException | TokenMgrError e) {
            // a template that does not parse is an expected condition: report it, never its code
            Logger.debug(VelocityCallAnalyzer.class, () -> "VTL audit: cannot parse " + piece
                    + ": " + e.getClass().getSimpleName());
            return List.of(walk.finding(1, 1, VtlRules.NOT_PARSEABLE, Classification.MANUAL,
                    Severity.NORMAL, "The code does not parse as Velocity; review it by hand."));
        }
        walk.walk(root, 0, 0);
        if (shared) {
            walk.leftInScope();
        }
        walk.comments(code);
        return walk.result();
    }

    /** One deprecated call and everything that makes it manual. */
    private static final class Call {

        private final String rule;
        private final int line;
        private final int column;
        private final Set<String> issues = new LinkedHashSet<>();

        /**
         * @param rule   the rule of the deprecated call
         * @param line   the line of the call
         * @param column the column of the call
         */
        private Call(final String rule, final int line, final int column) {
            this.rule = rule;
            this.line = line;
            this.column = column;
        }
    }

    /**
     * What a reference resolves to.
     *
     * @param type the old type of its value, or {@code null} when it is not followed
     * @param call the call it comes from, or {@code null}
     */
    private record Resolved(String type, Call call) {

        private static final Resolved NONE = new Resolved(null, null);
    }

    /** One walk over one piece: variable bindings, calls and findings. */
    private final class Walk {

        private final CodePiece piece;
        private final Map<String, Resolved> bindings = new HashMap<>();
        private final List<Call> calls = new ArrayList<>();
        private final List<Finding> findings = new ArrayList<>();

        /**
         * @param piece the piece this walk reads
         */
        private Walk(final CodePiece piece) {
            this.piece = piece;
        }

        /**
         * Visits a node and its children in source order.
         *
         * @param node       the node
         * @param lineOffset lines to add to token positions, for code inside a string literal
         * @param colOffset  columns to add on the first line, for code inside a string literal
         */
        private void walk(final Node node, final int lineOffset, final int colOffset) {
            if (node instanceof ASTReference reference) {
                reference(reference, useOf(reference), lineOffset, colOffset);
            } else if (node instanceof ASTSetDirective set) {
                set(set, lineOffset, colOffset);
            } else if (node instanceof ASTDirective directive) {
                directive(directive, lineOffset, colOffset);
            } else if (node instanceof ASTStringLiteral literal) {
                stringLiteral(literal, lineOffset, colOffset);
            } else {
                children(node, lineOffset, colOffset);
            }
        }

        /**
         * Visits the children of a node in source order.
         *
         * @param node       the node
         * @param lineOffset lines to add to token positions
         * @param colOffset  columns to add on the first line
         */
        private void children(final Node node, final int lineOffset, final int colOffset) {
            for (int i = 0; i < node.jjtGetNumChildren(); i++) {
                walk(node.jjtGetChild(i), lineOffset, colOffset);
            }
        }

        /**
         * Follows one reference: the call it makes or the variable it reads, then every member of
         * the chain, classified by how its value is used.
         */
        private Resolved reference(final ASTReference reference, final ValueUse use,
                final int lineOffset, final int colOffset) {
            final Token first = reference.getFirstToken();
            final String root = rootOf(first);
            final List<Node> segments = new ArrayList<>();
            for (int i = 0; i < reference.jjtGetNumChildren(); i++) {
                segments.add(reference.jjtGetChild(i));
            }
            // arguments and indexes are references of their own
            for (final Node segment : segments) {
                final int from = segment instanceof ASTMethod ? 1 : 0;
                for (int i = from; i < segment.jjtGetNumChildren(); i++) {
                    walk(segment.jjtGetChild(i), lineOffset, colOffset);
                }
            }
            if (root == null) {
                return Resolved.NONE;
            }
            final boolean presence = isPresenceTest(reference);

            String type;
            Call call;
            int next = 0;
            if (TOOL.equals(root) && !segments.isEmpty() && segments.get(0) instanceof ASTMethod method
                    && (ES_RAW.equals(name(method)) || ES_SEARCH.equals(name(method)))) {
                final boolean raw = ES_RAW.equals(name(method));
                call = new Call(raw ? VtlRules.ES_RAW_CALL : VtlRules.ES_SEARCH_CALL,
                        line(first, lineOffset), column(first, lineOffset, colOffset));
                calls.add(call);
                type = raw ? SEARCH_RESPONSE : ES_SEARCH_RESULTS;
                next = 1;
            } else if (bindings.containsKey(root)) {
                type = bindings.get(root).type();
                call = bindings.get(root).call();
            } else {
                return Resolved.NONE;
            }

            if (next == segments.size()) {
                if (use == ValueUse.RENDER && (SEARCH_RESPONSE.equals(type) || ES_SEARCH_RESULTS.equals(type))) {
                    asJson(call, first, lineOffset, colOffset);
                    return new Resolved(null, call);
                }
                if (type != null && WHOLE_VALUE_USES.contains(use) && !presence
                        && !isMacroArgument(reference)) {
                    final String written = next == 1 ? TOOL + "." + name(segments.get(0)) + "(...)" : root;
                    wholeValue(call, written, use, first, lineOffset, colOffset);
                    return new Resolved(null, call);
                }
                return new Resolved(type, call);
            }

            for (int i = next; i < segments.size() && type != null; i++) {
                final Node segment = segments.get(i);
                final boolean last = i == segments.size() - 1;
                final ValueUse segmentUse = last ? use : ValueUse.MEMBER_ACCESS;
                final boolean presenceTest = last && presence;
                final boolean isMethod = segment instanceof ASTMethod;
                final String written = segment instanceof ASTIndex ? "get" : name(segment);
                final Token token = ((SimpleNode) segment).getFirstToken();

                if (CONTENTLET.equals(type)) {
                    // the structural item rule covers every member of an item
                    member(call, CONTENTLET, written, table.find(CONTENTLET, "*").orElseThrow(),
                            written, segmentUse, presenceTest, token, lineOffset, colOffset);
                    type = null;
                    continue;
                }
                if (HIT_ARRAY.equals(type)) {
                    if ("get".equals(written)) {
                        type = SEARCH_HIT;
                    } else {
                        unknownMember(call, "hits array", written, token, lineOffset, colOffset);
                        type = null;
                    }
                    continue;
                }
                if ("toString".equals(written) && isMethod
                        && (SEARCH_RESPONSE.equals(type) || ES_SEARCH_RESULTS.equals(type))) {
                    asJson(call, token, lineOffset, colOffset);
                    type = null;
                    continue;
                }
                final EquivalenceEntry entry = lookup(type, written);
                if (entry == null) {
                    unknownMember(call, simpleName(type), written, token, lineOffset, colOffset);
                    type = null;
                    continue;
                }
                if (SUGGESTION_MEMBERS.contains(type + "#" + entry.member())) {
                    call.issues.add(written + ": suggestions changed shape");
                    findings.add(finding(line(token, lineOffset), column(token, lineOffset, colOffset),
                            VtlRules.SUGGESTIONS, Classification.MANUAL, Severity.NORMAL,
                            reasonOf(entry)));
                    type = null;
                    continue;
                }
                member(call, type, entry.member(), entry, written, segmentUse, presenceTest, token,
                        lineOffset, colOffset);
                type = RETURNS.get(type + "#" + entry.member());
            }
            return new Resolved(type, call);
        }

        /**
         * Reports one member read and makes the call manual when the use is not equivalent. A
         * presence test on a member whose replacement may be read further ({@code #if($r.hits)}) is
         * equivalent: any non-null object passes it. Members whose value is compared for real, such
         * as a count, are still judged by their comparison use.
         *
         * @param call         the call the value comes from
         * @param type         the old type the member is read on
         * @param member       the Java member name
         * @param entry        the member's table entry
         * @param written      the member as written
         * @param use          how the member's value is used
         * @param presenceTest whether the value is only tested for presence
         * @param token        where it is read
         * @param lineOffset   lines to add to token positions
         * @param colOffset    columns to add on the first line
         */
        private void member(final Call call, final String type, final String member,
                final EquivalenceEntry entry, final String written, final ValueUse use,
                final boolean presenceTest, final Token token, final int lineOffset, final int colOffset) {
            final boolean equivalent = entry.outcome() instanceof Equivalent eq
                    && (eq.allowedUses().contains(use)
                            || (presenceTest && eq.allowedUses().contains(ValueUse.MEMBER_ACCESS)));
            String reason = null;
            if (!equivalent) {
                reason = entry.outcome() instanceof NoEquivalent
                        ? written + ": " + reasonOf(entry)
                        : written + ": the replacement is not the same object when its value is used as "
                                + use.name().toLowerCase().replace('_', ' ');
                call.issues.add(reason);
            }
            findings.add(finding(line(token, lineOffset), column(token, lineOffset, colOffset),
                    VtlRules.member(simpleName(type), member),
                    equivalent ? Classification.AUTO_REWRITABLE : Classification.MANUAL,
                    Severity.NORMAL, reason));
        }

        /**
         * A followed value is used whole — passed on, compared or used in arithmetic, or printed when
         * it is not the result itself — instead of through one of its members. The replacement is a
         * different type, so the call is manual.
         *
         * @param call       the call the value comes from
         * @param variable   the variable or call as written, for the reason
         * @param use        how the value is used
         * @param token      where it is used
         * @param lineOffset lines to add to token positions
         * @param colOffset  columns to add on the first line
         */
        private void wholeValue(final Call call, final String variable, final ValueUse use,
                final Token token, final int lineOffset, final int colOffset) {
            final String how = use.name().toLowerCase().replace('_', ' ');
            call.issues.add("$" + variable + " is used as a whole value (" + how + ")");
            findings.add(finding(line(token, lineOffset), column(token, lineOffset, colOffset),
                    VtlRules.VALUE_USED_WHOLE, Classification.MANUAL, Severity.NORMAL,
                    "$" + variable + " is used as a whole value (" + how + "); the new result is a "
                            + "different type, so this use cannot be rewritten safely."));
        }

        /**
         * A member the equivalence table does not know is read on a followed value, so it cannot be
         * judged and the call is manual (FR-008).
         *
         * @param call       the call the value comes from
         * @param typeName   the simple name of the type the member is read on
         * @param written    the member as written
         * @param token      where it is read
         * @param lineOffset lines to add to token positions
         * @param colOffset  columns to add on the first line
         */
        private void unknownMember(final Call call, final String typeName, final String written,
                final Token token, final int lineOffset, final int colOffset) {
            call.issues.add(written + ": not a known member of " + typeName);
            findings.add(finding(line(token, lineOffset), column(token, lineOffset, colOffset),
                    VtlRules.UNKNOWN_MEMBER, Classification.MANUAL, Severity.NORMAL,
                    written + " is not a known member of " + typeName + "; review it by hand."));
        }

        /** The result itself is printed or turned into a string: silent and the riskiest case. */
        private void asJson(final Call call, final Token token, final int lineOffset, final int colOffset) {
            call.issues.add("the result is printed as a string, which templates use as JSON");
            findings.add(finding(line(token, lineOffset), column(token, lineOffset, colOffset),
                    VtlRules.TO_STRING_AS_JSON, Classification.MANUAL, Severity.HIGHEST,
                    "The old result printed Elasticsearch JSON; the new one prints something else, "
                            + "so this breaks silently."));
        }

        /**
         * {@code #set}: binds the variable to a call or to a followed value; assigning anything else
         * to a variable that holds a result makes that result manual.
         */
        private void set(final ASTSetDirective set, final int lineOffset, final int colOffset) {
            final Node target = set.jjtGetChild(0);
            final Node value = set.jjtGetNumChildren() > 1 ? set.jjtGetChild(1) : null;
            Resolved resolved = Resolved.NONE;
            if (value instanceof ASTExpression expression && expression.jjtGetNumChildren() == 1
                    && expression.jjtGetChild(0) instanceof ASTReference reference) {
                resolved = reference(reference, ValueUse.ASSIGN, lineOffset, colOffset);
            } else if (value != null) {
                walk(value, lineOffset, colOffset);
            }
            if (!(target instanceof ASTReference reference)) {
                return;
            }
            if (reference.jjtGetNumChildren() > 0) {
                // $holder.key = result: the result now lives inside another object
                if (resolved.call() != null) {
                    escape(resolved.call(), "the result is stored in "
                            + "$" + rootOf(reference.getFirstToken()) + ", where its uses cannot be followed",
                            reference.getFirstToken(), lineOffset, colOffset);
                }
                return;
            }
            final String variable = rootOf(reference.getFirstToken());
            if (variable == null) {
                return;
            }
            final Resolved previous = bindings.remove(variable);
            if (previous != null && previous.call() != null && previous.call() != resolved.call()) {
                final Token token = reference.getFirstToken();
                previous.call().issues.add("$" + variable + " is assigned again, so its uses cannot be followed");
                findings.add(finding(line(token, lineOffset), column(token, lineOffset, colOffset),
                        VtlRules.REASSIGNED_VARIABLE, Classification.MANUAL, Severity.NORMAL,
                        "$" + variable + " holds a search result and is assigned again."));
            }
            if (resolved.call() != null) {
                bindings.put(variable, resolved);
            }
        }

        /** {@code #foreach}, includes and macro calls. */
        private void directive(final ASTDirective directive, final int lineOffset, final int colOffset) {
            final String name = directive.getDirectiveName();
            if ("foreach".equals(name) && directive.jjtGetNumChildren() >= 3
                    && directive.jjtGetChild(0) instanceof ASTReference variable) {
                foreach(directive, rootOf(variable.getFirstToken()), lineOffset, colOffset);
                return;
            }
            if ("parse".equals(name) || "dotParse".equals(name)) {
                // the included code shares the context, so every result in scope can be read there
                final Token token = directive.getFirstToken();
                bindings.values().stream().map(Resolved::call).distinct().forEach(call -> escape(call,
                        "the result is visible to code included with #" + name, token, lineOffset, colOffset));
                children(directive, lineOffset, colOffset);
                return;
            }
            if ("macro".equals(name)) {
                macro(directive, lineOffset, colOffset);
                return;
            }
            if (isMacroCall(name)) {
                for (int i = 0; i < directive.jjtGetNumChildren(); i++) {
                    final Node argument = directive.jjtGetChild(i);
                    if (argument instanceof ASTReference reference) {
                        final Resolved resolved = reference(reference, ValueUse.ARGUMENT, lineOffset, colOffset);
                        if (resolved.call() != null) {
                            escape(resolved.call(), "the result is passed to macro #" + name,
                                    reference.getFirstToken(), lineOffset, colOffset);
                        }
                    } else {
                        walk(argument, lineOffset, colOffset);
                    }
                }
                return;
            }
            children(directive, lineOffset, colOffset);
        }

        /**
         * Follows a {@code #foreach} over a search result: binds the loop variable to the item type
         * for the body of the loop, and restores whatever it was bound to before.
         *
         * @param directive  the {@code #foreach} directive
         * @param variable   the loop variable name, or {@code null} when it cannot be read
         * @param lineOffset lines to add to token positions
         * @param colOffset  columns to add on the first line
         */
        private void foreach(final ASTDirective directive, final String variable,
                final int lineOffset, final int colOffset) {
            Resolved collection = Resolved.NONE;
            final Node source = directive.jjtGetChild(2);
            if (source instanceof ASTReference reference) {
                collection = reference(reference, ValueUse.ITERATE, lineOffset, colOffset);
            } else {
                walk(source, lineOffset, colOffset);
            }
            String itemType = null;
            if (ES_SEARCH_RESULTS.equals(collection.type())) {
                itemType = CONTENTLET;
            } else if (HIT_ARRAY.equals(collection.type())) {
                itemType = SEARCH_HIT;
            } else if (SEARCH_HITS.equals(collection.type())) {
                final EquivalenceEntry iterator = lookup(SEARCH_HITS, "iterator");
                final Token token = ((SimpleNode) source).getFirstToken();
                member(collection.call(), SEARCH_HITS, "iterator", iterator, "#foreach over hits",
                        ValueUse.ITERATE, false, token, lineOffset, colOffset);
                itemType = SEARCH_HIT;
            }
            final Resolved previous = variable == null ? null : bindings.get(variable);
            final boolean shadows = itemType == null && previous != null && previous.call() != null;
            if (variable != null && itemType != null) {
                bindings.put(variable, new Resolved(itemType, collection.call()));
            } else if (shadows) {
                // inside the loop the name holds something else, so its uses are not the result's
                shadowed(previous.call(), variable, "#foreach",
                        ((SimpleNode) directive.jjtGetChild(0)).getFirstToken(), lineOffset, colOffset);
                bindings.remove(variable);
            }
            for (int i = 3; i < directive.jjtGetNumChildren(); i++) {
                walk(directive.jjtGetChild(i), lineOffset, colOffset);
            }
            if (shadows) {
                bindings.put(variable, previous);
            } else if (variable != null && itemType != null) {
                // the loop variable goes out of scope with the loop
                if (previous == null) {
                    bindings.remove(variable);
                } else {
                    bindings.put(variable, previous);
                }
            }
        }

        /**
         * A {@code #macro} definition: a parameter named like a variable that holds a result hides
         * that result inside the macro body, so the body is read without those bindings and the
         * parameter is reported.
         *
         * @param directive  the {@code #macro} directive
         * @param lineOffset lines to add to token positions
         * @param colOffset  columns to add on the first line
         */
        private void macro(final ASTDirective directive, final int lineOffset, final int colOffset) {
            final Map<String, Resolved> hidden = new HashMap<>();
            for (int i = 0; i < directive.jjtGetNumChildren(); i++) {
                final Node child = directive.jjtGetChild(i);
                if (!(child instanceof ASTReference parameter)) {
                    continue;
                }
                final String variable = rootOf(parameter.getFirstToken());
                final Resolved bound = variable == null ? null : bindings.get(variable);
                if (bound != null && bound.call() != null && !hidden.containsKey(variable)) {
                    shadowed(bound.call(), variable, "#macro", parameter.getFirstToken(), lineOffset, colOffset);
                    hidden.put(variable, bindings.remove(variable));
                }
            }
            for (int i = 0; i < directive.jjtGetNumChildren(); i++) {
                final Node child = directive.jjtGetChild(i);
                // parameters are names, not reads of a value
                if (!(child instanceof ASTReference)) {
                    walk(child, lineOffset, colOffset);
                }
            }
            bindings.putAll(hidden);
        }

        /**
         * Reports a loop variable or macro parameter that reuses the name of a variable holding a
         * result, which makes that result's call manual.
         *
         * @param call       the call whose variable is hidden
         * @param variable   the variable name
         * @param where      the directive that hides it
         * @param token      where it is hidden
         * @param lineOffset lines to add to token positions
         * @param colOffset  columns to add on the first line
         */
        private void shadowed(final Call call, final String variable, final String where,
                final Token token, final int lineOffset, final int colOffset) {
            call.issues.add("$" + variable + " is reused as a " + where + " variable, so its uses cannot be followed");
            findings.add(finding(line(token, lineOffset), column(token, lineOffset, colOffset),
                    VtlRules.REASSIGNED_VARIABLE, Classification.MANUAL, Severity.NORMAL,
                    "$" + variable + " holds a search result and is reused as a " + where + " variable."));
        }

        /**
         * Marks a call as manual because its result leaves the code being read, and reports where.
         *
         * @param call       the call whose result escapes
         * @param why        how it escapes, shown in the finding
         * @param token      where it escapes
         * @param lineOffset lines to add to token positions
         * @param colOffset  columns to add on the first line
         */
        private void escape(final Call call, final String why, final Token token,
                final int lineOffset, final int colOffset) {
            escape(call, why, line(token, lineOffset), column(token, lineOffset, colOffset));
        }

        /**
         * Reports that a call's result leaves this code, making the call manual.
         *
         * @param call   the call whose result escapes
         * @param why    how it escapes, shown in the finding
         * @param line   where it escapes
         * @param column where it escapes
         */
        private void escape(final Call call, final String why, final int line, final int column) {
            call.issues.add(why);
            findings.add(finding(line, column, VtlRules.ESCAPES_FILE, Classification.MANUAL,
                    Severity.NORMAL,
                    "The result leaves this code (" + why + "), so its uses elsewhere cannot be checked."));
        }

        /**
         * For code whose variables outlive it (included code, container code): every result still
         * held by a variable when the code ends can be read by the code that runs next, which this
         * walk never sees. Reported at the call, once per call.
         */
        private void leftInScope() {
            bindings.entrySet().stream()
                    .filter(binding -> binding.getValue().call() != null)
                    .sorted(Comparator.comparingInt((Map.Entry<String, Resolved> binding) -> binding.getValue().call().line)
                            .thenComparingInt(binding -> binding.getValue().call().column))
                    .collect(Collectors.toMap(binding -> binding.getValue().call(), Map.Entry::getKey,
                            (first, second) -> first, LinkedHashMap::new))
                    .forEach((call, variable) -> escape(call, "$" + variable
                            + " is still set when this code ends, and the code that includes it can read it",
                            call.line, call.column));
        }

        /**
         * A call only mentioned in a comment is informational. The lexer discards the text of a
         * comment, so comments are found in the source; a match that is also a real call (for
         * example {@code ##} inside a string) is not a comment.
         */
        private void comments(final String code) {
            final Set<String> realCalls = new HashSet<>();
            calls.forEach(call -> realCalls.add(call.line + ":" + call.column));
            final Matcher region = COMMENT.matcher(code);
            while (region.find()) {
                if (region.group().startsWith("#[[")) {
                    continue;
                }
                final Matcher call = CALL_TEXT.matcher(region.group());
                while (call.find()) {
                    final int offset = region.start() + call.start();
                    final String before = code.substring(0, offset);
                    final int line = (int) before.chars().filter(c -> c == '\n').count() + 1;
                    final int column = offset - before.lastIndexOf('\n');
                    if (!realCalls.contains(line + ":" + column)) {
                        findings.add(finding(line, column, VtlRules.IN_COMMENT,
                                Classification.INFORMATIONAL, Severity.NORMAL,
                                "Inside a comment; it never runs."));
                    }
                }
            }
        }

        /**
         * An interpolated string is parsed only at render time, so its content is parsed here as
         * code of its own, sharing the variables in scope and keeping its positions.
         */
        private void stringLiteral(final ASTStringLiteral literal, final int lineOffset, final int colOffset) {
            final Token token = literal.getFirstToken();
            final String image = token == null ? null : token.image;
            if (image == null || image.length() < 2 || !image.startsWith("\"") || image.indexOf('$') < 0) {
                return;
            }
            final String inner = image.substring(1, image.length() - 1);
            final int innerLineOffset = line(token, lineOffset) - 1;
            // the first line of the content starts one column after the opening quote
            final int innerColOffset = column(token, lineOffset, colOffset);
            final SimpleNode content;
            try {
                content = VtlParser.parse(inner);
            } catch (final ParseException | TokenMgrError e) {
                // the text of a string is not always code; leave it alone
                return;
            }
            walk(content, innerLineOffset, innerColOffset);
        }

        /**
         * @param token      a token
         * @param lineOffset lines to add, for code inside a string literal
         * @return the line of the token in the piece
         */
        private int line(final Token token, final int lineOffset) {
            return token.beginLine + lineOffset;
        }

        /**
         * @param token      a token
         * @param lineOffset lines to add, for code inside a string literal
         * @param colOffset  columns to add on the first line of a string literal
         * @return the column of the token in the piece
         */
        private int column(final Token token, final int lineOffset, final int colOffset) {
            // the column offset only applies to the first line of a string literal's content
            return token.beginLine == 1 ? token.beginColumn + colOffset : token.beginColumn;
        }

        /**
         * Builds a finding located in this walk's piece.
         *
         * @param line           the line
         * @param column         the column
         * @param rule           the rule
         * @param classification how the finding can be fixed
         * @param severity       how serious it is
         * @param reason         why it is manual, or {@code null}
         * @return the finding, open and with no includers yet
         */
        private Finding finding(final int line, final int column, final String rule,
                final Classification classification, final Severity severity, final String reason) {
            return new Finding(piece.object().store(), piece.object().objectType(),
                    piece.object().objectId(), piece.object().language(), piece.object().name(),
                    piece.part(), line, column, rule, classification, severity, affects(), Status.OPEN,
                    reason, piece.lock(), List.of(), null);
        }

        /**
         * @return which version of the object this walk's piece is: draft, published, or both for
         *         unversioned stores
         */
        private Affects affects() {
            return switch (piece.version()) {
                case WORKING -> Affects.WORKING;
                case LIVE -> Affects.LIVE;
                case NONE -> Affects.BOTH;
            };
        }

        /** Member findings plus one finding per call, manual when anything above made it so. */
        private List<Finding> result() {
            final List<Finding> all = new ArrayList<>(findings);
            for (final Call call : calls) {
                final boolean manual = !call.issues.isEmpty();
                all.add(finding(call.line, call.column, call.rule,
                        manual ? Classification.MANUAL : Classification.AUTO_REWRITABLE,
                        Severity.NORMAL, manual ? String.join("; ", call.issues) : null));
            }
            all.sort(Comparator.comparingInt(Finding::line).thenComparingInt(Finding::column));
            return List.copyOf(all);
        }
    }

    // ------------------------------------------------------------------ helpers

    /**
     * Finds the table entry for a member as written in a template, in any of its spellings
     * ({@code getX()}, {@code x}, {@code isX()}).
     *
     * @param type    the old type the member is read on
     * @param written the member as written
     * @return the entry, or {@code null} when the table has none
     */
    private EquivalenceEntry lookup(final String type, final String written) {
        final Map<String, EquivalenceEntry> forms = entriesByForm.get(type);
        if (forms == null) {
            return null;
        }
        return forms.get(written);
    }

    /**
     * @param entry a table entry
     * @return why the member has no equivalent, or {@code null} when it has one
     */
    private static String reasonOf(final EquivalenceEntry entry) {
        return entry.outcome() instanceof NoEquivalent none ? none.reason() : null;
    }

    /**
     * Whether a directive name is a macro call rather than a built-in or registered directive.
     *
     * @param name the directive name
     * @return {@code true} for a macro call
     */
    private static boolean isMacroCall(final String name) {
        return name != null && (name.startsWith("@")
                || VelocityUtil.getEngine().getRuntimeServices().getDirective(name) == null);
    }

    /**
     * Whether a reference only tests that a value is present: the whole condition of an
     * {@code #if}/{@code #elseif}, the operand of {@code !}, or one side of {@code &&}/{@code ||}.
     * Any non-null object passes such a test, so the replacement behaves the same.
     *
     * @param reference the reference
     * @return {@code true} for a presence test
     */
    private static boolean isPresenceTest(final Node reference) {
        final Node parent = reference.jjtGetParent();
        if (parent instanceof ASTNotNode || parent instanceof ASTAndNode || parent instanceof ASTOrNode) {
            return true;
        }
        if (parent instanceof ASTExpression) {
            final Node grandParent = parent.jjtGetParent();
            return grandParent instanceof ASTIfStatement || grandParent instanceof ASTElseIfStatement;
        }
        return false;
    }

    /**
     * Whether a reference is an argument of a directive, such as a macro call. The directive
     * reports a result passed to it as {@link VtlRules#ESCAPES_FILE}, so it is not also reported as
     * a whole-value use.
     *
     * @param reference the reference
     * @return {@code true} when its parent is a directive
     */
    private static boolean isMacroArgument(final Node reference) {
        return reference.jjtGetParent() instanceof ASTDirective;
    }

    /**
     * Where a reference's value goes, from its parent node: printed, compared, used in arithmetic,
     * iterated, assigned or passed on.
     */
    private static ValueUse useOf(final Node reference) {
        final Node parent = reference.jjtGetParent();
        if (parent == null || parent instanceof ASTprocess || parent instanceof ASTBlock) {
            return ValueUse.RENDER;
        }
        if (parent instanceof ASTEQNode || parent instanceof ASTNENode || parent instanceof ASTGTNode
                || parent instanceof ASTLTNode || parent instanceof ASTGENode || parent instanceof ASTLENode
                || parent instanceof ASTAndNode || parent instanceof ASTOrNode || parent instanceof ASTNotNode) {
            return ValueUse.COMPARE;
        }
        if (parent instanceof ASTAddNode || parent instanceof ASTSubtractNode || parent instanceof ASTMulNode
                || parent instanceof ASTDivNode || parent instanceof ASTModNode) {
            return ValueUse.ARITHMETIC;
        }
        if (parent instanceof ASTExpression) {
            final Node grandParent = parent.jjtGetParent();
            if (grandParent instanceof ASTSetDirective) {
                return ValueUse.ASSIGN;
            }
            if (grandParent instanceof ASTIfStatement || grandParent instanceof ASTElseIfStatement) {
                return ValueUse.COMPARE;
            }
        }
        return ValueUse.ARGUMENT;
    }

    /**
     * The variable name of a reference, read from its first token the way
     * {@code ASTReference.getRoot()} does, or {@code null} for an escaped reference.
     */
    private static String rootOf(final Token first) {
        if (first == null || first.image == null) {
            return null;
        }
        String image = first.image;
        int slashes = 0;
        while (slashes < image.length() && image.charAt(slashes) == '\\') {
            slashes++;
        }
        if (slashes % 2 != 0) {
            return null;
        }
        image = image.substring(slashes);
        if (image.equals("${") || image.startsWith("$!{")) {
            return first.next == null ? null : first.next.image;
        }
        if (image.startsWith("$!")) {
            return image.substring(2);
        }
        if (image.startsWith("$")) {
            return image.substring(1);
        }
        return null;
    }

    /**
     * @param segment one segment of a reference ({@code .x} or {@code .x()})
     * @return the property or method name the segment reads
     */
    private static String name(final Node segment) {
        if (segment instanceof ASTMethod method && method.jjtGetNumChildren() > 0) {
            return ((SimpleNode) method.jjtGetChild(0)).getFirstToken().image;
        }
        if (segment instanceof ASTIdentifier identifier) {
            return identifier.getFirstToken().image;
        }
        return ((SimpleNode) segment).getFirstToken().image;
    }

    /**
     * @param type a fully qualified class name, nested classes included
     * @return the name without package or enclosing class
     */
    private static String simpleName(final String type) {
        final String afterPackage = type.substring(type.lastIndexOf('.') + 1);
        return afterPackage.substring(afterPackage.lastIndexOf('$') + 1);
    }
}
