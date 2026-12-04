package com.dotcms.content.index.migration.equivalence;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.dotcms.content.elasticsearch.business.ESSearchResults;
import com.dotcms.content.index.migration.equivalence.Outcome.Equivalent;
import com.dotcms.content.index.migration.equivalence.Outcome.NoEquivalent;
import java.util.EnumSet;
import org.apache.lucene.search.TotalHits;
import org.elasticsearch.action.search.SearchResponse;
import org.elasticsearch.search.SearchHits;
import org.junit.Test;

/**
 * The individual rows the spec names (#37520, FR-006 and FR-007): the known equivalents with their
 * exact replacement, and the members that must never be rewritten.
 */
public class EquivalenceTableRowsTest {

    /** The uses under which a returned object behaves the same as its neutral counterpart. */
    private static final EnumSet<ValueUse> OBJECT_USES =
            EnumSet.of(ValueUse.MEMBER_ACCESS, ValueUse.ITERATE, ValueUse.ASSIGN);

    private final EquivalenceTable table = EquivalenceTable.standard();

    /**
     * Method to test: {@link EquivalenceTable#find(String, String)}
     * Given Scenario: {@code $r.hits.getAt(n)} on an {@code esRaw} response
     * ExpectedResult: rewritten to {@code $r.hits.hits.get(n)}, valid only where the hit is read
     * further, iterated or assigned
     */
    @Test
    public void testFind_WhenGetAt_ShouldMapToHitsGet() {
        final Equivalent outcome = equivalent(SearchHits.class, "getAt");

        assertEquals("hits.get", outcome.replacement());
        assertEquals(OBJECT_USES, outcome.allowedUses());
    }

    /**
     * Method to test: {@link EquivalenceTable#find(String, String)}
     * Given Scenario: members that return an object whose neutral counterpart is a different type,
     * so printing it, comparing it or passing it on would not behave the same
     * ExpectedResult: each is equivalent only for member access, iteration and assignment
     */
    @Test
    public void testFind_WhenMemberReturnsObject_ShouldAllowOnlyMemberAccessIterateAssign() {
        assertEquals(OBJECT_USES, equivalent(ESSearchResults.class, "get").allowedUses());
        assertEquals(OBJECT_USES, equivalent(ESSearchResults.class, "getHits").allowedUses());
        assertEquals(OBJECT_USES, equivalent(ESSearchResults.class, "iterator").allowedUses());
        assertEquals(OBJECT_USES, equivalent(SearchResponse.class, "getHits").allowedUses());
        assertEquals(OBJECT_USES, equivalent(SearchHits.class, "getAt").allowedUses());
        assertEquals(OBJECT_USES, equivalent(SearchHits.class, "getHits").allowedUses());
    }

    /**
     * Method to test: {@link EquivalenceTable#find(String, String)}
     * Given Scenario: {@code $results.count} returns a {@code long}; its replacement
     * {@code hits.hits.size()} returns an {@code int}
     * ExpectedResult: equivalent only when the value is rendered, compared or used in arithmetic;
     * a method called on it ({@code .equals(5)} differs) or passing it on is manual
     */
    @Test
    public void testFind_WhenCount_ShouldMapToHitsSizeForRenderCompareArithmeticOnly() {
        final Equivalent outcome = equivalent(ESSearchResults.class, "getCount");

        assertEquals("hits.hits.size()", outcome.replacement());
        assertEquals(EnumSet.of(ValueUse.RENDER, ValueUse.COMPARE, ValueUse.ARITHMETIC),
                outcome.allowedUses());
        assertFalse(outcome.allowedUses().contains(ValueUse.MEMBER_ACCESS));
        assertFalse(outcome.allowedUses().contains(ValueUse.ARGUMENT));
    }

    /**
     * Method to test: {@link EquivalenceTable#find(String, String)}
     * Given Scenario: members whose neutral counterpart is missing or has a different shape
     * ExpectedResult: each is "no equivalent", with a reason the operator can read
     */
    @Test
    public void testFind_WhenMemberHasNoNeutralCounterpart_ShouldBeNoEquivalentWithReason() {
        assertNoEquivalent(SearchHits.class, "getMaxScore");
        assertNoEquivalent(ESSearchResults.class, "getSuggestions");
        assertNoEquivalent(SearchResponse.class, "getSuggest");
        assertNoEquivalent(ESSearchResults.class, "setScrollId");
        assertNoEquivalent(ESSearchResults.class, "addAll");
        assertNoEquivalent(ESSearchResults.class, "toString");
        assertNoEquivalent(SearchResponse.class, "toString");
        assertNoEquivalent(SearchResponse.class, "isTimedOut");
        assertNoEquivalent(SearchResponse.class, "getTotalShards");
    }

    /**
     * Method to test: {@link EquivalenceTable#find(String, String)}
     * Given Scenario: the old {@code $r.hits.totalHits} printed {@code 12 hits}, and its
     * {@code value} is a public field the in-tree Velocity never reads, so
     * {@code $r.hits.totalHits.value} always printed as literal text (proven by rendering)
     * ExpectedResult: neither the total nor its fields have an equivalent; rewriting them would
     * change what the page prints
     */
    @Test
    public void testFind_WhenTotalHits_ShouldHaveNoEquivalent() {
        assertNoEquivalent(SearchHits.class, "getTotalHits");
        assertNoEquivalent(TotalHits.class, "value");
        assertNoEquivalent(TotalHits.class, "relation");
    }

    /**
     * Method to test: {@link EquivalenceTable#find(String, String)}
     * Given Scenario: the gap members tracked for the neutral types
     * ExpectedResult: {@code maxScore} and the shard information point at #38766 (FR-007a)
     */
    @Test
    public void testFind_WhenGapMember_ShouldBeTrackedIn38766() {
        assertEquals("#38766", entry(SearchHits.class, "getMaxScore").trackedIn());
        assertEquals("#38766", entry(SearchResponse.class, "getTotalShards").trackedIn());
    }

    private EquivalenceEntry entry(final Class<?> type, final String member) {
        return table.find(type.getName(), member)
                .orElseThrow(() -> new AssertionError("no entry for " + type.getSimpleName() + "." + member));
    }

    private Equivalent equivalent(final Class<?> type, final String member) {
        final Outcome outcome = entry(type, member).outcome();
        assertTrue(type.getSimpleName() + "." + member + " should be equivalent",
                outcome instanceof Equivalent);
        return (Equivalent) outcome;
    }

    private void assertNoEquivalent(final Class<?> type, final String member) {
        final Outcome outcome = entry(type, member).outcome();
        assertTrue(type.getSimpleName() + "." + member + " should have no equivalent",
                outcome instanceof NoEquivalent);
        assertFalse(type.getSimpleName() + "." + member + " needs a reason",
                ((NoEquivalent) outcome).reason().isBlank());
    }
}
