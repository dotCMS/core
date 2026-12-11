package com.dotcms.content.index.migration.equivalence;

import com.dotcms.content.index.migration.equivalence.Outcome.Equivalent;
import com.dotcms.content.index.migration.equivalence.Outcome.NoEquivalent;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Classifies every public member of the old Elasticsearch search-result types — the
 * {@code $estool.esSearch} result, the {@code $estool.esRaw} response, their hits, each hit and each
 * item — into a neutral equivalent or "no equivalent" (FR-006). It depends on neither Velocity nor
 * REST, and names the old types by their class names only, so any migration audit, such as the
 * plugin audit of #37466, can use the same table (FR-009).
 *
 * <p>A member is marked equivalent only when a rendering test prints the old and the rewritten
 * template identically against real content ({@code EquivalenceRenderingTest}). Every other member
 * has no equivalent, with the reason shown to the operator; a member whose neutral counterpart has
 * the same name but has not been proven yet says so, so proving it later only changes its row.
 */
public final class EquivalenceTable {

    private static final String ES_CONTENT_TOOL = "com.dotcms.rendering.velocity.viewtools.ESContentTool";
    private static final String CONTENTLET = "com.dotmarketing.portlets.contentlet.model.Contentlet";
    private static final String ES_SEARCH_RESULTS = "com.dotcms.content.elasticsearch.business.ESSearchResults";
    private static final String SEARCH_RESPONSE = "org.elasticsearch.action.search.SearchResponse";
    private static final String SEARCH_HITS = "org.elasticsearch.search.SearchHits";
    private static final String SEARCH_HIT = "org.elasticsearch.search.SearchHit";
    private static final String TOTAL_HITS = "org.apache.lucene.search.TotalHits";
    private static final String AGGREGATIONS = "org.elasticsearch.search.aggregations.Aggregations";
    private static final String AGGREGATION = "org.elasticsearch.search.aggregations.Aggregation";
    private static final String MULTI_BUCKETS =
            "org.elasticsearch.search.aggregations.bucket.MultiBucketsAggregation";
    private static final String MULTI_BUCKETS_BUCKET = MULTI_BUCKETS + "$Bucket";
    private static final String TERMS = "org.elasticsearch.search.aggregations.bucket.terms.Terms";
    private static final String TERMS_BUCKET = TERMS + "$Bucket";
    private static final String TIME_VALUE = "org.elasticsearch.common.unit.TimeValue";

    /** The issue that closes the gaps of the neutral response. */
    private static final String GAPS_ISSUE = "#38766";

    private static final String NOT_PROVEN = "The neutral result has a member with this name, but no "
            + "test has proven yet that it returns and prints the same value; rewrite it by hand.";
    private static final String ITEMS_CHANGED = "The items of the new result are content maps, not "
            + "contentlets, so any read that returns, finds or compares items behaves differently; "
            + "rewrite it by hand.";
    private static final String LIST_CHANGE = "Changing the result list from a template is not "
            + "rewritten: the old result ignored some of these calls, the new one applies them.";
    private static final String INTERNAL = "An internal Elasticsearch member with no use in a "
            + "template and no neutral counterpart.";
    private static final String SHARD_GAP = "The neutral response does not carry shard, timing or "
            + "cluster information yet.";
    private static final String AGGREGATIONS_CHANGED = "Aggregations changed shape: the neutral "
            + "result exposes a map of aggregations by name instead of the Elasticsearch tree; "
            + "rewrite it by hand.";
    private static final String TOOK_ONLY = "Reached only through took, which has no equivalent "
            + "that prints the same text yet.";
    private static final String SUGGEST_CHANGED = "Suggestions changed shape in the neutral result; "
            + "rewrite it by hand.";
    private static final String AS_JSON = "The old value printed Elasticsearch JSON; the new one "
            + "prints something else, so templates that use it as JSON break silently.";

    /**
     * The uses under which a returned object behaves like the old one: reading a member of it,
     * iterating it or assigning it to a variable that is then followed. Printing it, comparing it or
     * passing it on exposes that it is a different type.
     */
    private static final Set<ValueUse> OBJECT_USES =
            Collections.unmodifiableSet(EnumSet.of(ValueUse.MEMBER_ACCESS, ValueUse.ITERATE, ValueUse.ASSIGN));

    private static final EquivalenceTable STANDARD = new EquivalenceTable(standardEntries());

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

    /**
     * Builds the standard rows. Equivalent rows first, then every remaining public member grouped by
     * the reason it has no equivalent.
     *
     * @return the rows
     */
    private static List<EquivalenceEntry> standardEntries() {
        final Rows rows = new Rows();

        // The deprecated view-tool methods themselves.
        rows.equivalent(ES_CONTENT_TOOL, "esSearch", "search", "ContentSearchResults");
        rows.equivalent(ES_CONTENT_TOOL, "esRaw", "raw", "ContentSearchResponse");

        // Items of esSearch: one structural rule, because ContentMap.getContentObject() returns the
        // very same Contentlet instance the old result held.
        rows.add(new EquivalenceEntry(CONTENTLET, "*", List.of("*"),
                Equivalent.forAllUses("contentObject.*", "Contentlet"), null));

        // ESSearchResults ($estool.esSearch)
        rows.object(ES_SEARCH_RESULTS, "iterator", "iterator", "Iterator");
        rows.equivalent(ES_SEARCH_RESULTS, "size", "size", "int");
        rows.equivalent(ES_SEARCH_RESULTS, "isEmpty", "isEmpty", "boolean");
        rows.object(ES_SEARCH_RESULTS, "get", "get", "ContentMap");
        rows.equivalent(ES_SEARCH_RESULTS, "getTotalResults", "totalResults", "long");
        rows.object(ES_SEARCH_RESULTS, "getHits", "hits", "SearchHits");
        // long against int: the same text, comparison and sum, but not the same object
        rows.add(entry(ES_SEARCH_RESULTS, "getCount", new Equivalent("hits.hits.size()", "int",
                EnumSet.of(ValueUse.RENDER, ValueUse.COMPARE, ValueUse.ARITHMETIC)), null));
        rows.none(ES_SEARCH_RESULTS, ITEMS_CHANGED, null, "contains", "containsAll", "forEach",
                "getFirst", "getLast", "indexOf", "lastIndexOf", "listIterator", "parallelStream",
                "reversed", "spliterator", "stream", "subList", "toArray", "getContentlets");
        rows.none(ES_SEARCH_RESULTS, LIST_CHANGE, null, "add", "addAll", "addFirst", "addLast",
                "clear", "remove", "removeAll", "removeFirst", "removeIf", "removeLast", "replaceAll",
                "retainAll", "set", "sort", "setScrollId");
        rows.none(ES_SEARCH_RESULTS, NOT_PROVEN, null, "getQuery", "getRewrittenQuery",
                "getQueryTook", "getPopulationTook", "getScrollId", "setQuery", "setRewrittenQuery",
                "setPopulationTook", "getResponse");
        rows.none(ES_SEARCH_RESULTS, AGGREGATIONS_CHANGED, null, "getAggregations");
        rows.none(ES_SEARCH_RESULTS, SUGGEST_CHANGED, null, "getSuggestions");
        rows.none(ES_SEARCH_RESULTS, AS_JSON, null, "toString");

        // SearchResponse ($estool.esRaw)
        rows.object(SEARCH_RESPONSE, "getHits", "hits", "SearchHits");
        rows.none(SEARCH_RESPONSE, "took prints a duration such as 12ms or 1.5s; the neutral "
                + "response only has the milliseconds as a number.", GAPS_ISSUE, "getTook");
        rows.none(SEARCH_RESPONSE, SHARD_GAP, GAPS_ISSUE, "isTimedOut", "isTerminatedEarly",
                "getTotalShards", "getSuccessfulShards", "getSkippedShards", "getFailedShards",
                "getShardFailures", "status", "getClusters", "getProfileResults",
                "getNumReducePhases", "pointInTimeId");
        rows.none(SEARCH_RESPONSE, NOT_PROVEN, null, "getScrollId");
        rows.none(SEARCH_RESPONSE, AGGREGATIONS_CHANGED, null, "getAggregations");
        rows.none(SEARCH_RESPONSE, SUGGEST_CHANGED, null, "getSuggest");
        rows.none(SEARCH_RESPONSE, INTERNAL, null, "getInternalResponse", "innerToXContent",
                "isFragment", "remoteAddress", "toXContent", "writeTo");
        rows.none(SEARCH_RESPONSE, AS_JSON, null, "toString");

        // SearchHits
        rows.object(SEARCH_HITS, "getAt", "hits.get", "SearchHit");
        rows.object(SEARCH_HITS, "getHits", "hits", "List<SearchHit>");
        rows.none(SEARCH_HITS, "The old total printed \"12 hits\" and none of its members could be "
                + "read from a template; the neutral total prints differently.", null, "getTotalHits");
        rows.none(SEARCH_HITS, "The neutral hits do not carry the maximum score yet.", GAPS_ISSUE,
                "getMaxScore");
        rows.none(SEARCH_HITS, "The neutral hits do not carry sort fields or collapse information.",
                null, "getSortFields", "getCollapseField", "getCollapseValues");
        rows.none(SEARCH_HITS, NOT_PROVEN, null, "iterator", "forEach", "spliterator");
        rows.none(SEARCH_HITS, INTERNAL, null, "equals", "hashCode", "isFragment", "toXContent",
                "writeTo");
        rows.none(SEARCH_HITS, AS_JSON, null, "toString");

        // SearchHit
        rows.equivalent(SEARCH_HIT, "getId", "id", "String");
        rows.equivalent(SEARCH_HIT, "getIndex", "index", "String");
        rows.equivalent(SEARCH_HIT, "getScore", "score", "float");
        rows.equivalent(SEARCH_HIT, "getSourceAsMap", "sourceAsMap", "Map<String,Object>");
        rows.none(SEARCH_HIT, "The neutral hit returns plain values instead of document fields, and "
                + "sort values as a list instead of an array; rewrite it by hand.", null,
                "getFields", "field", "getSortValues", "sortValues", "getRawSortValues");
        rows.none(SEARCH_HIT, "The neutral hit does not carry this information.", null,
                "getVersion", "version", "getSeqNo", "getPrimaryTerm", "getExplanation",
                "explanation", "getHighlightFields", "highlightFields", "getInnerHits",
                "getMatchedQueries", "matchedQueries", "getShard", "shard", "getSourceAsString",
                "getSourceRef", "sourceRef", "hasSource", "getClusterAlias", "getNestedIdentity",
                "getType", "docId");
        rows.none(SEARCH_HIT, NOT_PROVEN, null, "score", "iterator", "forEach", "spliterator");
        rows.none(SEARCH_HIT, INTERNAL, null, "equals", "hashCode", "isFragment", "toXContent",
                "toInnerXContent", "writeTo", "setDocumentField", "setInnerHits", "setPrimaryTerm",
                "setSeqNo");
        rows.none(SEARCH_HIT, AS_JSON, null, "toString");

        // TotalHits (Lucene), read from SearchHits.getTotalHits
        // Public fields: the in-tree Velocity does not read them, so a template using them always
        // printed the reference literally; rewriting it would print a number instead
        rows.none(TOTAL_HITS, "A public field that templates could never read: the old template "
                + "printed the reference as literal text.", null, "value", "relation");
        rows.none(TOTAL_HITS, "The old total printed \"12 hits\"; the neutral one prints "
                + "differently.", null, "toString");
        rows.none(TOTAL_HITS, INTERNAL, null, "equals", "hashCode");

        // Aggregations: the whole tree changed shape
        rows.none(AGGREGATIONS, AGGREGATIONS_CHANGED, null, "asList", "asMap", "getAsMap", "get",
                "iterator", "forEach", "spliterator", "equals", "hashCode", "isFragment",
                "toXContent", "toXContentInternal", "toString");
        rows.none(AGGREGATION, AGGREGATIONS_CHANGED, null, "getName", "getType", "getMetadata",
                "isFragment", "toXContent");
        rows.none(MULTI_BUCKETS, AGGREGATIONS_CHANGED, null, "getBuckets", "getName", "getType",
                "getMetadata", "isFragment", "toXContent");
        rows.none(MULTI_BUCKETS_BUCKET, AGGREGATIONS_CHANGED, null, "getKey", "getKeyAsString",
                "getDocCount", "getAggregations", "isFragment", "toXContent");
        rows.none(TERMS, AGGREGATIONS_CHANGED, null, "getBuckets", "getBucketByKey",
                "getDocCountError", "getSumOfOtherDocCounts", "getName", "getType", "getMetadata",
                "isFragment", "toXContent");
        rows.none(TERMS_BUCKET, AGGREGATIONS_CHANGED, null, "getKey", "getKeyAsString",
                "getKeyAsNumber", "getDocCount", "getDocCountError", "getAggregations", "isFragment",
                "toXContent");

        // TimeValue, reachable only through took
        rows.none(TIME_VALUE, TOOK_ONLY, GAPS_ISSUE, "compareTo", "days", "daysFrac", "duration",
                "equals", "getDays", "getDaysFrac", "getHours", "getHoursFrac", "getMicros",
                "getMicrosFrac", "getMillis", "getMillisFrac", "getMinutes", "getMinutesFrac",
                "getNanos", "getSeconds", "getSecondsFrac", "getStringRep", "hashCode", "hours",
                "hoursFrac", "micros", "microsFrac", "millis", "millisFrac", "minutes",
                "minutesFrac", "nanos", "seconds", "secondsFrac", "timeUnit",
                "toHumanReadableString", "toString");

        return rows.list;
    }

    /**
     * Builds one entry with the Velocity forms derived from the member name.
     *
     * @param oldType   fully qualified name of the old type
     * @param member    the Java member name
     * @param outcome   the replacement, or why there is none
     * @param trackedIn the issue tracking a gap, or {@code null}
     * @return the entry
     */
    private static EquivalenceEntry entry(final String oldType, final String member,
            final Outcome outcome, final String trackedIn) {
        return new EquivalenceEntry(oldType, member, velocityForms(oldType, member), outcome, trackedIn);
    }

    /**
     * Every form in which a template can write a member: {@code took} and {@code getTook()} for a
     * getter, {@code timedOut} and {@code isTimedOut()} for a boolean getter, {@code value} for a
     * public field, and {@code name()} for any other method.
     *
     * @param oldType fully qualified name of the old type
     * @param member  the Java member name
     * @return the forms, the property form first when there is one
     */
    static List<String> velocityForms(final String oldType, final String member) {
        if (TOTAL_HITS.equals(oldType) && ("value".equals(member) || "relation".equals(member))) {
            return List.of(member);
        }
        for (final String prefix : List.of("get", "is")) {
            if (member.length() > prefix.length() && member.startsWith(prefix)
                    && Character.isUpperCase(member.charAt(prefix.length()))) {
                final String property = Character.toLowerCase(member.charAt(prefix.length()))
                        + member.substring(prefix.length() + 1);
                return List.of(property, member + "()");
            }
        }
        return List.of(member + "()");
    }

    /** Collects rows in declaration order. */
    private static final class Rows {

        private final List<EquivalenceEntry> list = new ArrayList<>();

        /**
         * Adds one entry as is.
         *
         * @param entry the entry
         */
        private void add(final EquivalenceEntry entry) {
            list.add(entry);
        }

        /**
         * Adds a member that has an equivalent for every use.
         *
         * @param oldType     fully qualified name of the old type
         * @param member      the Java member name
         * @param replacement the member path written instead
         * @param newType     the simple name of the type the replacement returns
         */
        private void equivalent(final String oldType, final String member, final String replacement,
                final String newType) {
            list.add(entry(oldType, member, Equivalent.forAllUses(replacement, newType), null));
        }

        /**
         * Adds a member that returns an object, equivalent only when the object is read further,
         * iterated or assigned ({@link #OBJECT_USES}).
         *
         * @param oldType     fully qualified name of the old type
         * @param member      the Java member name
         * @param replacement the member path written instead
         * @param newType     the simple name of the type the replacement returns
         */
        private void object(final String oldType, final String member, final String replacement,
                final String newType) {
            list.add(entry(oldType, member, new Equivalent(replacement, newType, OBJECT_USES), null));
        }

        /**
         * Adds members of one type that share the reason they have no equivalent.
         *
         * @param oldType   fully qualified name of the old type
         * @param reason    why, in words shown to the operator
         * @param trackedIn the issue tracking the gap, or {@code null}
         * @param members   the Java member names
         */
        private void none(final String oldType, final String reason, final String trackedIn,
                final String... members) {
            for (final String member : members) {
                list.add(entry(oldType, member, new NoEquivalent(reason), trackedIn));
            }
        }
    }
}
