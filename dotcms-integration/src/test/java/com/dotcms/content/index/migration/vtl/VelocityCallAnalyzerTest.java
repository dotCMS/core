package com.dotcms.content.index.migration.vtl;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.dotcms.content.index.migration.equivalence.EquivalenceTable;
import com.dotcms.content.index.migration.vtl.Finding.Classification;
import com.dotcms.content.index.migration.vtl.Finding.Severity;
import com.dotcms.rendering.velocity.util.VelocityUtil;
import com.dotcms.util.IntegrationTestInitService;
import java.util.List;
import java.util.Optional;
import org.junit.BeforeClass;
import org.junit.Test;

/**
 * The analyzer's rules, one case per rule (#37520, FR-006 to FR-008). It needs the running Velocity
 * engine because the parser resolves directives through it, so it is an integration test (T003).
 * No data is created, so there is nothing to clean up.
 */
public class VelocityCallAnalyzerTest {

    private static VelocityCallAnalyzer analyzer;

    @BeforeClass
    public static void prepare() throws Exception {
        IntegrationTestInitService.getInstance().init();
        analyzer = new VelocityCallAnalyzer(EquivalenceTable.standard());
    }

    /**
     * Given Scenario: an {@code esRaw} call whose result is only read through members with an
     * equivalent ({@code hits}, {@code getAt}, {@code id})
     * ExpectedResult: the call is auto-rewritable and every member read is reported with its line
     */
    @Test
    public void testAnalyze_WhenEsRawReadsOnlyEquivalentMembers_ShouldBeAutoRewritable() {
        final List<Finding> findings = analyzer.analyze(piece(
                "#set($r = $estool.esRaw($q))\n"
                        + "$r.hits.getAt(0).id"));

        final Finding call = only(findings, VtlRules.ES_RAW_CALL);
        assertEquals(Classification.AUTO_REWRITABLE, call.classification());
        assertEquals(1, call.line());
        assertTrue(find(findings, VtlRules.member("SearchHits", "getAt")).isPresent());
        assertEquals(2, find(findings, VtlRules.member("SearchHits", "getAt")).get().line());
        assertTrue(find(findings, VtlRules.member("SearchHit", "getId")).isPresent());
    }

    /**
     * Given Scenario: an {@code esSearch} loop reading {@code $item.map.title}
     * ExpectedResult: auto-rewritable through the item rule; the item member is reported
     */
    @Test
    public void testAnalyze_WhenEsSearchLoopReadsItemMap_ShouldBeAutoRewritable() {
        final List<Finding> findings = analyzer.analyze(piece(
                "#set($results = $estool.esSearch($q))\n"
                        + "#foreach($item in $results)\n"
                        + "$item.map.title\n"
                        + "#end"));

        assertEquals(Classification.AUTO_REWRITABLE,
                only(findings, VtlRules.ES_SEARCH_CALL).classification());
        final Finding item = only(findings, VtlRules.member("Contentlet", "map"));
        assertEquals(3, item.line());
        assertEquals(Classification.AUTO_REWRITABLE, item.classification());
    }

    /**
     * Given Scenario: an {@code esSearch} result read through {@code hits.maxScore}, which has no
     * neutral equivalent
     * ExpectedResult: the whole call is manual and its reason names the member (FR-007, Story 1
     * scenario 8)
     */
    @Test
    public void testAnalyze_WhenMemberHasNoEquivalent_ShouldMakeWholeCallManualNamingTheMember() {
        final List<Finding> findings = analyzer.analyze(piece(
                "#set($results = $estool.esSearch($q))\n"
                        + "#foreach($item in $results)$item.map.title#end\n"
                        + "$results.hits.maxScore"));

        final Finding call = only(findings, VtlRules.ES_SEARCH_CALL);
        assertEquals(Classification.MANUAL, call.classification());
        assertTrue(call.reason(), call.reason().contains("maxScore"));
        final Finding member = only(findings, VtlRules.member("SearchHits", "getMaxScore"));
        assertEquals(3, member.line());
        assertEquals(Classification.MANUAL, member.classification());
    }

    /**
     * Given Scenario: the raw response rendered directly, or turned into a string, which templates
     * use as JSON
     * ExpectedResult: manual with the highest severity, because it fails silently (FR-007)
     */
    @Test
    public void testAnalyze_WhenResponseRenderedAsString_ShouldBeManualWithHighestSeverity() {
        for (final String use : List.of("$r", "$r.toString()", "${r}")) {
            final List<Finding> findings = analyzer.analyze(piece(
                    "#set($r = $estool.esRaw($q))\n" + use));

            final Finding json = only(findings, VtlRules.TO_STRING_AS_JSON);
            assertEquals(use, Classification.MANUAL, json.classification());
            assertEquals(use, Severity.HIGHEST, json.severity());
            assertEquals(use, Classification.MANUAL,
                    only(findings, VtlRules.ES_RAW_CALL).classification());
        }
    }

    /**
     * Given Scenario: a template walking the suggestions of a result
     * ExpectedResult: manual, because the shape of suggestions changed (FR-007)
     */
    @Test
    public void testAnalyze_WhenSuggestionsTraversed_ShouldBeManual() {
        final List<Finding> findings = analyzer.analyze(piece(
                "#set($results = $estool.esSearch($q))\n"
                        + "#foreach($s in $results.suggestions)$s#end"));

        assertEquals(Classification.MANUAL, only(findings, VtlRules.SUGGESTIONS).classification());
        assertEquals(Classification.MANUAL,
                only(findings, VtlRules.ES_SEARCH_CALL).classification());
    }

    /**
     * Given Scenario: the result, or a loop variable over it, can be seen by code outside the
     * piece: passed to a macro, or followed by an include that shares the context
     * ExpectedResult: manual with rule {@code ESCAPES_FILE} (FR-007, FR-008)
     */
    @Test
    public void testAnalyze_WhenResultEscapesThePiece_ShouldBeManual() {
        final List<String> escapes = List.of(
                "#set($results = $estool.esSearch($q))\n#showResults($results)",
                "#set($results = $estool.esSearch($q))\n#foreach($item in $results)#showItem($item)#end",
                "#set($results = $estool.esSearch($q))\n#dotParse('/application/vtl/show.vtl')",
                "#set($results = $estool.esSearch($q))\n#parse('/application/vtl/show.vtl')");

        for (final String code : escapes) {
            final List<Finding> findings = analyzer.analyze(piece(code));

            assertTrue(code, find(findings, VtlRules.ESCAPES_FILE).isPresent());
            assertEquals(code, Classification.MANUAL,
                    only(findings, VtlRules.ES_SEARCH_CALL).classification());
        }
    }

    /**
     * Given Scenario: the result variable is assigned another value later in the same piece
     * ExpectedResult: manual, because its uses cannot be attributed safely (edge case)
     */
    @Test
    public void testAnalyze_WhenResultVariableReassigned_ShouldBeManual() {
        final List<Finding> findings = analyzer.analyze(piece(
                "#set($r = $estool.esRaw($q))\n"
                        + "#set($r = $other)\n"
                        + "$r.hits"));

        assertTrue(find(findings, VtlRules.REASSIGNED_VARIABLE).isPresent());
        assertEquals(Classification.MANUAL, only(findings, VtlRules.ES_RAW_CALL).classification());
    }

    /**
     * Given Scenario: the deprecated calls appear only inside {@code ##} and {@code #* *#} comments
     * ExpectedResult: reported as informational, never as a call to rewrite (edge case)
     */
    @Test
    public void testAnalyze_WhenCallsOnlyInComments_ShouldBeInformational() {
        final List<Finding> findings = analyzer.analyze(piece(
                "## $estool.esSearch($q)\n"
                        + "#* $estool.esRaw($q) *#\n"
                        + "plain text"));

        final List<Finding> inComments = all(findings, VtlRules.IN_COMMENT);
        assertEquals(2, inComments.size());
        inComments.forEach(f -> assertEquals(Classification.INFORMATIONAL, f.classification()));
        assertFalse(find(findings, VtlRules.ES_SEARCH_CALL).isPresent());
        assertFalse(find(findings, VtlRules.ES_RAW_CALL).isPresent());
    }

    /**
     * Given Scenario: code that does not parse as Velocity
     * ExpectedResult: one manual {@code NOT_PARSEABLE} finding and no exception
     */
    @Test
    public void testAnalyze_WhenCodeDoesNotParse_ShouldReportNotParseable() {
        final List<Finding> findings = analyzer.analyze(piece(
                "#if($x\n$estool.esRaw($q)"));

        assertEquals(Classification.MANUAL, only(findings, VtlRules.NOT_PARSEABLE).classification());
    }

    /**
     * Given Scenario: a call inside an interpolated string literal
     * ExpectedResult: found, like any other call
     */
    @Test
    public void testAnalyze_WhenCallInsideInterpolatedString_ShouldBeFound() {
        final List<Finding> findings = analyzer.analyze(piece(
                "#set($s = \"$estool.esRaw($q)\")"));

        assertTrue(find(findings, VtlRules.ES_RAW_CALL).isPresent());
    }

    /**
     * Given Scenario: a call that does not start the line
     * ExpectedResult: line and column point at the {@code $estool} reference, 1-based
     */
    @Test
    public void testAnalyze_WhenCallIndented_ShouldReportLineAndColumnOfTheReference() {
        final List<Finding> findings = analyzer.analyze(piece(
                "\n\n  #set($r = $estool.esRaw($q))\n$r.hits.getAt(0).id"));

        final Finding call = only(findings, VtlRules.ES_RAW_CALL);
        assertEquals(3, call.line());
        assertEquals(13, call.column());
    }

    /**
     * Given Scenario: {@code count} rendered, compared and added, against {@code count} with a
     * method called on it
     * ExpectedResult: the first is auto-rewritable; the second is manual and names {@code count},
     * because {@code long} and {@code int} differ under {@code equals} (FR-006)
     */
    @Test
    public void testAnalyze_WhenCountUsedPerUse_ShouldClassifyByUse() {
        final List<Finding> ok = analyzer.analyze(piece(
                "#set($results = $estool.esSearch($q))\n"
                        + "#if($results.count > 0)$results.count#end\n"
                        + "#set($n = $results.count + 1)"));
        assertEquals(Classification.AUTO_REWRITABLE,
                only(ok, VtlRules.ES_SEARCH_CALL).classification());

        final List<Finding> notOk = analyzer.analyze(piece(
                "#set($results = $estool.esSearch($q))\n"
                        + "$results.count.equals(5)"));
        final Finding call = only(notOk, VtlRules.ES_SEARCH_CALL);
        assertEquals(Classification.MANUAL, call.classification());
        assertTrue(call.reason(), call.reason().contains("count"));
    }

    /**
     * Given Scenario: code defining a macro is analysed
     * ExpectedResult: analysing never registers it, so the audit cannot change how pages render
     */
    @Test
    public void testAnalyze_WhenCodeDefinesMacro_ShouldNotRegisterIt() {
        analyzer.analyze(piece("#macro(vtlAuditProbeMacro)$estool.esRaw($q)#end"));

        assertFalse(VelocityUtil.getEngine().getRuntimeServices()
                .isVelocimacro("vtlAuditProbeMacro", "vtlAuditProbeMacro"));
    }

    /**
     * Given Scenario: code that uses only the neutral calls
     * ExpectedResult: no findings at all
     */
    @Test
    public void testAnalyze_WhenAlreadyMigrated_ShouldReportNothing() {
        final List<Finding> findings = analyzer.analyze(piece(
                "#set($r = $estool.raw($q))\n$r.hits.hits.get(0).id\n"
                        + "#set($results = $estool.search($q))\n"
                        + "#foreach($item in $results)$item.contentObject.map.title#end"));

        assertTrue(findings.toString(), findings.isEmpty());
    }

    /**
     * Given Scenario: a result, its hits, a hit or an item used as a whole value instead of through
     * a member: passed to a tool, put in a map, rendered or compared with {@code ==}
     * ExpectedResult: the call is manual, because the replacement is a different object, and the
     * use is reported as {@link VtlRules#VALUE_USED_WHOLE} or as a manual member
     */
    @Test
    public void testAnalyze_WhenResultUsedAsWholeValue_ShouldBeManual() {
        for (final String code : List.of(
                "#set($results = $estool.esSearch($q))\n$myTool.process($results)",
                "#set($r = $estool.esRaw($q))\n#set($m = {\"hits\": $r.hits})",
                "#set($results = $estool.esSearch($q))\n#foreach($item in $results)$item#end",
                "#set($r = $estool.esRaw($q))\n$r.hits.hits",
                "#set($results = $estool.esSearch($q))\n#if($results == $other)x#end")) {
            final List<Finding> findings = analyzer.analyze(piece(code));
            assertEquals(code, Classification.MANUAL, call(findings).classification());
        }
    }

    /**
     * Given Scenario: a result is only tested for presence ({@code #if($results)},
     * {@code #if(!$r)}), or one of its object members is ({@code #if($r.hits)}), and it is otherwise
     * read through equivalent members
     * ExpectedResult: still auto-rewritable; a presence test is not a whole-value use
     */
    @Test
    public void testAnalyze_WhenResultOnlyTestedForPresence_ShouldStayAutoRewritable() {
        for (final String code : List.of(
                "#set($results = $estool.esSearch($q))\n"
                        + "#if($results)#foreach($item in $results)$item.map.title#end#end",
                "#set($r = $estool.esRaw($q))\n#if(!$r)none#end\n$r.hits.getAt(0).id",
                // a presence test on a member that returns an object behaves the same
                "#set($r = $estool.esRaw($q))\n#if($r.hits)$r.hits.getAt(0).id#end",
                "#set($r = $estool.esRaw($q))\n#if($r.hits.getAt(0))found#end",
                "#set($results = $estool.esSearch($q))\n#if(!$results.get(0))none#end",
                "#set($results = $estool.esSearch($q))\n#if($results.hits && $x)yes#end")) {
            final List<Finding> findings = analyzer.analyze(piece(code));
            assertEquals(code + " " + findings, Classification.AUTO_REWRITABLE,
                    call(findings).classification());
        }
    }

    /**
     * Given Scenario: a member the equivalence table does not know is read on a result, or a
     * member other than an index is read on the hits array
     * ExpectedResult: the call is manual and the member is reported as
     * {@link VtlRules#UNKNOWN_MEMBER} (FR-008: any doubt makes the finding manual)
     */
    @Test
    public void testAnalyze_WhenMemberNotInTable_ShouldBeManual() {
        for (final String code : List.of(
                "#set($r = $estool.esRaw($q))\n$r.hits.someUnknownMember",
                "#set($r = $estool.esRaw($q))\n$r.hits.hits.length")) {
            final List<Finding> findings = analyzer.analyze(piece(code));
            assertEquals(code, Classification.MANUAL, call(findings).classification());
            assertTrue(code + " " + findings, find(findings, VtlRules.UNKNOWN_MEMBER).isPresent());
        }
    }

    /**
     * Given Scenario: a {@code #foreach} loop variable or a macro parameter reuses the name of a
     * variable that holds a result
     * ExpectedResult: reported as {@link VtlRules#REASSIGNED_VARIABLE}, and the call is manual,
     * because inside the loop or macro the name no longer means the result
     */
    @Test
    public void testAnalyze_WhenLoopVariableOrMacroParameterShadowsResult_ShouldBeManual() {
        for (final String code : List.of(
                "#set($r = $estool.esRaw($q))\n#foreach($r in $list)$r.count#end",
                "#set($r = $estool.esRaw($q))\n#macro(show $r)$r.count#end")) {
            final List<Finding> findings = analyzer.analyze(piece(code));
            assertTrue(code + " " + findings, find(findings, VtlRules.REASSIGNED_VARIABLE).isPresent());
            assertEquals(code, Classification.MANUAL, call(findings).classification());
        }
    }

    /**
     * Given Scenario: a version whose file could not be read (larger than the limit)
     * ExpectedResult: one manual {@link VtlRules#NOT_READABLE} finding that says why, instead of
     * nothing
     */
    @Test
    public void testAnalyze_WhenPieceUnreadable_ShouldReportNotReadable() {
        final CodePiece unreadable = CodePiece.unreadable(
                new ObjectRef(Store.FILE_ASSET, "fileAsset", "vtl-audit-unreadable", 1L, "//site/big.vtl"),
                "fileAsset", CodePiece.Version.WORKING, "inode-1", "dotcms.org.1", null,
                "The file is larger than 2 MB.");

        final Finding finding = only(analyzer.analyze(unreadable), VtlRules.NOT_READABLE);

        assertEquals(Classification.MANUAL, finding.classification());
        assertEquals("The file is larger than 2 MB.", finding.reason());
    }

    /**
     * Given Scenario: the result is stored into a property or map key of another object
     * ({@code #set($cache.news = ...)}), where its later uses cannot be followed
     * ExpectedResult: manual, reported as leaving the code, never auto-rewritable
     */
    @Test
    public void testAnalyze_WhenResultStoredInPropertyOrMapKey_ShouldBeManual() {
        for (final String code : List.of(
                "#set($cache.news = $estool.esSearch($q))",
                "#set($cache.news = $estool.esSearch($q))\n$cache.news.hits")) {
            final List<Finding> findings = analyzer.analyze(piece(code));

            assertTrue(code, find(findings, VtlRules.ESCAPES_FILE).isPresent());
            assertEquals(code, Classification.MANUAL, only(findings, VtlRules.ES_SEARCH_CALL).classification());
        }
    }

    /**
     * Given Scenario: a result variable that is still in scope when the code ends, read only
     * through members with an equivalent. In code that something else includes, or in container
     * code, the including template shares the Velocity context and can read the variable after
     * the include; in a template nothing runs after it
     * ExpectedResult: manual, reported as leaving the code, when the piece is shared; still
     * auto-rewritable when it is not
     */
    @Test
    public void testAnalyze_WhenSharedPieceLeavesResultInScope_ShouldBeManual() {
        final String code = "#set($news = $estool.esRaw($q))\n$news.hits.getAt(0).id";

        final List<Finding> shared = analyzer.analyze(piece(code), true);
        assertTrue(find(shared, VtlRules.ESCAPES_FILE).isPresent());
        assertEquals(Classification.MANUAL, only(shared, VtlRules.ES_RAW_CALL).classification());

        final List<Finding> alone = analyzer.analyze(piece(code), false);
        assertFalse(find(alone, VtlRules.ESCAPES_FILE).isPresent());
        assertEquals(Classification.AUTO_REWRITABLE, only(alone, VtlRules.ES_RAW_CALL).classification());
    }

    /**
     * Given Scenario: shared code whose result variable goes out of scope before the code ends: it
     * is a loop variable, or it was reassigned (already reported)
     * ExpectedResult: no extra "leaves the code" finding for a variable that is no longer there
     */
    @Test
    public void testAnalyze_WhenSharedPieceResultOutOfScope_ShouldNotReportEscape() {
        final List<Finding> findings = analyzer.analyze(piece(
                "#foreach($item in $estool.esSearch($q))$item.map.title#end"), true);

        assertFalse(find(findings, VtlRules.ESCAPES_FILE).isPresent());
        assertEquals(Classification.AUTO_REWRITABLE, only(findings, VtlRules.ES_SEARCH_CALL).classification());
    }

    private static Finding call(final List<Finding> findings) {
        return findings.stream()
                .filter(f -> VtlRules.ES_RAW_CALL.equals(f.rule()) || VtlRules.ES_SEARCH_CALL.equals(f.rule()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no call finding in " + findings));
    }

    private static CodePiece piece(final String code) {
        return new CodePiece(
                new ObjectRef(Store.DB_TEMPLATE, "template", "vtl-audit-analyzer-test", null, "Analyzer test"),
                "body", CodePiece.Version.WORKING, "inode-1", "dotcms.org.1", "fingerprint", code, null, null);
    }

    private static Optional<Finding> find(final List<Finding> findings, final String rule) {
        return findings.stream().filter(f -> f.rule().equals(rule)).findFirst();
    }

    private static List<Finding> all(final List<Finding> findings, final String rule) {
        return findings.stream().filter(f -> f.rule().equals(rule)).toList();
    }

    private static Finding only(final List<Finding> findings, final String rule) {
        final List<Finding> matching = all(findings, rule);
        assertEquals("expected exactly one " + rule + " in " + findings, 1, matching.size());
        return matching.get(0);
    }
}
