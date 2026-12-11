package com.dotcms.content.index.migration.equivalence;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.dotcms.content.elasticsearch.business.ESSearchResults;
import com.dotcms.content.index.migration.equivalence.Outcome.Equivalent;
import com.dotcms.content.index.migration.equivalence.Outcome.NoEquivalent;
import com.dotcms.rendering.velocity.viewtools.ESContentTool;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import org.apache.lucene.search.TotalHits;
import org.elasticsearch.action.search.SearchResponse;
import org.elasticsearch.common.unit.TimeValue;
import org.elasticsearch.search.SearchHit;
import org.elasticsearch.search.SearchHits;
import org.elasticsearch.search.aggregations.Aggregation;
import org.elasticsearch.search.aggregations.Aggregations;
import org.elasticsearch.search.aggregations.bucket.MultiBucketsAggregation;
import org.elasticsearch.search.aggregations.bucket.terms.Terms;
import org.junit.Test;

/**
 * Completeness of the shared equivalence table (#37520, FR-006, SC-006a): every public member of
 * every old search-result type a template can reach must be classified, so no member is ever
 * rewritten or skipped by accident.
 */
public class EquivalenceTableTest {

    /** The old types a template can reach from {@code $estool.esSearch}/{@code $estool.esRaw}. */
    private static final List<Class<?>> OLD_TYPES = List.of(
            ESSearchResults.class,
            SearchResponse.class,
            SearchHits.class,
            SearchHit.class,
            TotalHits.class,
            Aggregations.class,
            Aggregation.class,
            MultiBucketsAggregation.class,
            MultiBucketsAggregation.Bucket.class,
            Terms.class,
            Terms.Bucket.class,
            TimeValue.class);

    /**
     * Method to test: {@link EquivalenceTable#standard()}
     * Given Scenario: every public instance method and public field of every old result type
     * ExpectedResult: each member name has exactly one entry; a missing or duplicated member fails
     * with the full list so it can be classified in one go
     */
    @Test
    public void testStandard_WhenOldTypesReflected_ShouldClassifyEveryPublicMember() {
        final EquivalenceTable table = EquivalenceTable.standard();
        final List<String> missing = new ArrayList<>();
        final List<String> duplicated = new ArrayList<>();

        for (final Class<?> type : OLD_TYPES) {
            for (final String member : publicMembers(type)) {
                final long entries = table.entries().stream()
                        .filter(e -> e.oldType().equals(type.getName()) && e.member().equals(member))
                        .count();
                if (entries == 0) {
                    missing.add(type.getSimpleName() + "." + member);
                } else if (entries > 1) {
                    duplicated.add(type.getSimpleName() + "." + member);
                }
            }
        }

        assertTrue("Unclassified members: " + missing, missing.isEmpty());
        assertTrue("Members classified more than once: " + duplicated, duplicated.isEmpty());
    }

    /**
     * Method to test: {@link EquivalenceTable#find(String, String)}
     * Given Scenario: the items of an {@code esSearch} result are raw {@link Contentlet}s, while the
     * items of {@code search} are {@code ContentMap}s whose {@code contentObject} is that same
     * contentlet
     * ExpectedResult: one structural entry maps every item member to {@code contentObject.<member>}
     */
    @Test
    public void testFind_WhenContentletItem_ShouldUseStructuralContentObjectRule() {
        final Optional<EquivalenceEntry> entry =
                EquivalenceTable.standard().find(Contentlet.class.getName(), "*");

        assertTrue("structural item rule missing", entry.isPresent());
        assertTrue(entry.get().outcome() instanceof Equivalent);
        assertEquals("contentObject.*", ((Equivalent) entry.get().outcome()).replacement());
    }

    /**
     * Method to test: {@link EquivalenceTable#find(String, String)}
     * Given Scenario: the neutral response has no {@code took} that prints like the old
     * {@link TimeValue} ({@code 12ms}, {@code 1.5s}) until #38766 lands
     * ExpectedResult: {@code getTook} has no equivalent and is tracked in #38766 (FR-009)
     */
    @Test
    public void testFind_WhenTook_ShouldBeNoEquivalentTrackedIn38766() {
        final Optional<EquivalenceEntry> entry =
                EquivalenceTable.standard().find(SearchResponse.class.getName(), "getTook");

        assertTrue(entry.isPresent());
        assertTrue(entry.get().outcome() instanceof NoEquivalent);
        assertEquals("#38766", entry.get().trackedIn());
        assertTrue(entry.get().velocityForms().containsAll(List.of("took", "getTook()")));
    }

    /**
     * Method to test: {@link EquivalenceTable#find(String, String)}
     * Given Scenario: the two deprecated view-tool methods
     * ExpectedResult: {@code esSearch} maps to {@code search} and {@code esRaw} to {@code raw}
     */
    @Test
    public void testFind_WhenDeprecatedToolMethods_ShouldMapToNeutralMethods() {
        final EquivalenceTable table = EquivalenceTable.standard();

        assertEquals("search", replacement(table, ESContentTool.class.getName(), "esSearch"));
        assertEquals("raw", replacement(table, ESContentTool.class.getName(), "esRaw"));
    }

    private static String replacement(final EquivalenceTable table, final String type,
            final String member) {
        final EquivalenceEntry entry = table.find(type, member)
                .orElseThrow(() -> new AssertionError("no entry for " + type + "." + member));
        assertTrue(type + "." + member + " should be equivalent",
                entry.outcome() instanceof Equivalent);
        return ((Equivalent) entry.outcome()).replacement();
    }

    /**
     * Public instance members a Velocity template can reach: public non-static methods (except the
     * ones inherited from {@link Object}, but keeping {@code toString}) and public instance fields.
     */
    private static Set<String> publicMembers(final Class<?> type) {
        final Set<String> members = new TreeSet<>();
        for (final Method method : type.getMethods()) {
            if (Modifier.isStatic(method.getModifiers()) || method.isSynthetic() || method.isBridge()) {
                continue;
            }
            if (method.getDeclaringClass() == Object.class && !"toString".equals(method.getName())) {
                continue;
            }
            members.add(method.getName());
        }
        for (final Field field : type.getFields()) {
            if (!Modifier.isStatic(field.getModifiers())) {
                members.add(field.getName());
            }
        }
        return members;
    }
}
