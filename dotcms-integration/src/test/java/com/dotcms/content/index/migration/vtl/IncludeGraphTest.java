package com.dotcms.content.index.migration.vtl;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.dotcms.content.index.migration.vtl.IncludeGraph.DotAssetTarget;
import com.dotcms.content.index.migration.vtl.IncludeGraph.Include;
import com.dotcms.content.index.migration.vtl.IncludeGraph.PathTarget;
import com.dotcms.content.index.migration.vtl.IncludeGraph.Unresolvable;
import com.dotcms.util.IntegrationTestInitService;
import java.util.List;
import org.junit.BeforeClass;
import org.junit.Test;

/**
 * Reading {@code #parse}/{@code #dotParse} includes without rendering (#37520, FR-003, FR-001f).
 * Integration test because the parser needs the running Velocity engine (T003). No data is
 * created.
 */
public class IncludeGraphTest {

    @BeforeClass
    public static void prepare() throws Exception {
        IntegrationTestInitService.getInstance().init();
    }

    /**
     * Given Scenario: includes by path, on the includer's site and on a named site
     * ExpectedResult: path targets with the site only when the include names one
     */
    @Test
    public void testIncludesOf_WhenStaticPaths_ShouldReturnPathTargets() {
        final List<Include> includes = IncludeGraph.includesOf(piece(
                "#parse('/application/vtl/a.vtl')\n"
                        + "#dotParse(\"//demo.dotcms.com/application/vtl/b.vtl\")"));

        assertEquals(2, includes.size());
        assertEquals("parse", includes.get(0).directive());
        assertEquals(1, includes.get(0).line());
        assertEquals(new PathTarget(null, "/application/vtl/a.vtl"), includes.get(0).target());
        assertEquals("dotParse", includes.get(1).directive());
        assertEquals(2, includes.get(1).line());
        assertEquals(new PathTarget("demo.dotcms.com", "/application/vtl/b.vtl"),
                includes.get(1).target());
    }

    /**
     * Given Scenario: {@code /dA/} includes with and without a field, and with a trailing file name
     * ExpectedResult: DotAsset targets that keep the id or inode and the field, as
     * {@code DotParse.resolveDotAsset} tokenizes them
     */
    @Test
    public void testIncludesOf_WhenDotAssetReferences_ShouldReturnDotAssetTargets() {
        final List<Include> includes = IncludeGraph.includesOf(piece(
                "#dotParse('/dA/abc123')\n"
                        + "#dotParse('/dA/abc123/code')\n"
                        + "#dotParse('/dA/abc123/fileAsset/name.vtl')"));

        assertEquals(new DotAssetTarget("abc123", null), includes.get(0).target());
        assertEquals(new DotAssetTarget("abc123", "code"), includes.get(1).target());
        assertEquals(new DotAssetTarget("abc123", "fileAsset"), includes.get(2).target());
    }

    /**
     * Given Scenario: includes whose path is computed at render time
     * ExpectedResult: unresolvable, with the raw argument kept for the report
     */
    @Test
    public void testIncludesOf_WhenPathComputedAtRenderTime_ShouldBeUnresolvable() {
        final List<Include> includes = IncludeGraph.includesOf(piece(
                "#dotParse($path)\n#parse(\"/application/$folder/x.vtl\")"));

        assertEquals(2, includes.size());
        includes.forEach(include -> assertTrue(include.toString(),
                include.target() instanceof Unresolvable));
        assertEquals("$path", includes.get(0).rawArgument());
    }

    /**
     * Given Scenario: includes inside Velocity comments
     * ExpectedResult: ignored, because they never run
     */
    @Test
    public void testIncludesOf_WhenIncludeInsideComment_ShouldIgnoreIt() {
        final List<Include> includes = IncludeGraph.includesOf(piece(
                "## #parse('/a.vtl')\n#* #dotParse('/b.vtl') *#"));

        assertTrue(includes.isEmpty());
    }

    private static CodePiece piece(final String code) {
        return new CodePiece(
                new ObjectRef(Store.DB_TEMPLATE, "template", "vtl-audit-include-test", null, "Include test"),
                "body", CodePiece.Version.WORKING, "inode-1", "dotcms.org.1", "fingerprint", code, null, null);
    }
}
