package com.dotcms.content.index.migration.equivalence;

/**
 * What a template does with a value it read from a search result. A replacement can be equivalent
 * for some uses and not others: a {@code long} and an {@code int} holding the same count print,
 * compare and add up the same in Velocity, but {@code $r.count.equals(5)} differs between them
 * (FR-006).
 */
public enum ValueUse {

    /** The value is written into the output, e.g. {@code $r.count}. */
    RENDER,

    /** The value is compared, e.g. {@code #if($r.count > 0)}. */
    COMPARE,

    /** The value takes part in arithmetic, e.g. {@code #set($n = $r.count + 1)}. */
    ARITHMETIC,

    /** The template reads a further property or calls a method on the value. */
    MEMBER_ACCESS,

    /** The value is iterated with {@code #foreach}. */
    ITERATE,

    /** The value is passed as an argument to a method, a macro or a view tool. */
    ARGUMENT,

    /** The value is assigned to another variable with {@code #set}. */
    ASSIGN
}
