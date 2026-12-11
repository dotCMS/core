package com.dotcms.content.index.migration.vtl;

/**
 * Ids of the rules a {@link Finding} can carry. Members read from a search result use
 * {@link #member(String, String)}; every other rule is a fixed pattern that the equivalence table
 * cannot express.
 */
public final class VtlRules {

    /** A call to {@code $estool.esRaw(...)}. */
    public static final String ES_RAW_CALL = "ES_RAW_CALL";

    /** A call to {@code $estool.esSearch(...)}. */
    public static final String ES_SEARCH_CALL = "ES_SEARCH_CALL";

    /** The search result itself is rendered or turned into a string, which templates use as JSON. */
    public static final String TO_STRING_AS_JSON = "TO_STRING_AS_JSON";

    /** The template walks the suggestions of a result, whose shape changed. */
    public static final String SUGGESTIONS = "SUGGESTIONS";

    /** The result, or a loop variable over it, leaves the piece of code through an include or a macro. */
    public static final String ESCAPES_FILE = "ESCAPES_FILE";

    /** The result variable is assigned again in the same piece, so its uses cannot be attributed. */
    public static final String REASSIGNED_VARIABLE = "REASSIGNED_VARIABLE";

    /** The code does not parse as Velocity. */
    public static final String NOT_PARSEABLE = "NOT_PARSEABLE";

    /** An include whose path is computed at render time. */
    public static final String INCLUDE_NOT_RESOLVABLE = "INCLUDE_NOT_RESOLVABLE";

    /** A deprecated call that appears only inside a Velocity comment. */
    public static final String IN_COMMENT = "IN_COMMENT";

    /**
     * A result, its hits, a hit or an item is used as a whole value — rendered, compared, passed to
     * a tool or method, or put in a map or list — rather than through one of its members. The new
     * object is a different type, so such a use is never provably equivalent.
     */
    public static final String VALUE_USED_WHOLE = "VALUE_USED_WHOLE";

    /** A member read on a result that the equivalence table does not know, so it cannot be judged. */
    public static final String UNKNOWN_MEMBER = "UNKNOWN_MEMBER";

    /** A version whose file could not be read (too large, or the storage failed), so it was not audited. */
    public static final String NOT_READABLE = "NOT_READABLE";

    private VtlRules() {
    }

    /**
     * The rule id of one member of an old result type, e.g. {@code MEMBER:SearchHits.getMaxScore}.
     *
     * @param oldTypeSimpleName the simple name of the old type
     * @param member            the Java member name
     * @return the rule id
     */
    public static String member(final String oldTypeSimpleName, final String member) {
        return "MEMBER:" + oldTypeSimpleName + "." + member;
    }
}
