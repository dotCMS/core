package com.dotcms.content.index.migration.equivalence;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeFalse;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.dotcms.IntegrationTestBase;
import com.dotcms.api.web.HttpServletRequestThreadLocal;
import com.dotcms.content.index.IndexConfigHelper;
import com.dotcms.content.index.migration.equivalence.Outcome.Equivalent;
import com.dotcms.contenttype.model.field.Field;
import com.dotcms.contenttype.model.field.TextField;
import com.dotcms.contenttype.model.type.ContentType;
import com.dotcms.datagen.ContentTypeDataGen;
import com.dotcms.datagen.ContentletDataGen;
import com.dotcms.datagen.FieldDataGen;
import com.dotcms.rendering.velocity.util.VelocityUtil;
import com.dotcms.rendering.velocity.viewtools.ESContentTool;
import com.dotcms.util.IntegrationTestInitService;
import com.dotmarketing.beans.Host;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.util.PageMode;
import com.dotmarketing.util.WebKeys;
import com.liferay.portal.model.User;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.HttpSession;
import org.apache.velocity.VelocityContext;
import org.apache.velocity.context.Context;
import org.apache.velocity.tools.view.context.ViewContext;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

/**
 * Proves each "equivalent" row of the shared table by rendering (#37520, FR-006): the old
 * expression on {@code $estool.esSearch}/{@code $estool.esRaw} and its replacement on
 * {@code search}/{@code raw} must print exactly the same text against the same content. Every
 * equivalent row must be proven by at least one case here, so a row cannot be marked equivalent on
 * belief alone.
 */
public class EquivalenceRenderingTest extends IntegrationTestBase {

    /**
     * One rendering comparison.
     *
     * @param proves  the table rows this case proves, as {@code SimpleOldType.member}
     * @param oldVtl  the template written against the old calls
     * @param newVtl  the same template after the rewrite
     */
    private record Case(Set<String> proves, String oldVtl, String newVtl) {
    }

    private static User systemUser;
    private static Host defaultHost;
    private static ContentType contentType;
    private static String query;

    @BeforeClass
    public static void prepare() throws Exception {
        IntegrationTestInitService.getInstance().init();
        systemUser = APILocator.systemUser();
        defaultHost = APILocator.getHostAPI().findDefaultHost(systemUser, false);

        final Field title = new FieldDataGen()
                .name("title").velocityVarName("title").type(TextField.class).indexed(true).next();
        contentType = new ContentTypeDataGen()
                .name("VtlAuditEquivalence" + System.currentTimeMillis())
                .host(defaultHost)
                .field(title)
                .nextPersisted();
        for (final String value : List.of("alpha", "bravo", "charlie")) {
            final Contentlet contentlet = new ContentletDataGen(contentType)
                    .host(defaultHost)
                    .setProperty("title", value)
                    .nextPersisted();
            ContentletDataGen.publish(contentlet);
            APILocator.getContentletAPI().isInodeIndexed(contentlet.getInode(), true);
        }
        query = "{\"query\":{\"query_string\":{\"query\":\"+contentType:" + contentType.variable()
                + " +live:true\"}},\"sort\":[{\"title_dotraw\":{\"order\":\"asc\"}}],\"size\":10}";
    }

    @AfterClass
    public static void cleanUp() {
        if (contentType != null) {
            ContentTypeDataGen.remove(contentType);
        }
    }

    private static List<Case> cases() {
        return List.of(
                new Case(Set.of("ESContentTool.esRaw", "SearchResponse.getHits", "SearchHits.getAt",
                        "SearchHit.getId", "SearchHit.getSourceAsMap", "SearchHit.getIndex",
                        "SearchHit.getScore"),
                        "#set($r = $estool.esRaw($q))#foreach($n in [0..2])$r.hits.getAt($n).id|"
                                + "$r.hits.getAt($n).sourceAsMap.inode|$r.hits.getAt($n).index|"
                                + "$r.hits.getAt($n).score;#end",
                        "#set($r = $estool.raw($q))#foreach($n in [0..2])$r.hits.hits.get($n).id|"
                                + "$r.hits.hits.get($n).sourceAsMap.inode|$r.hits.hits.get($n).index|"
                                + "$r.hits.hits.get($n).score;#end"),
                new Case(Set.of("SearchHits.getHits"),
                        "#set($r = $estool.esRaw($q))#foreach($h in $r.hits.hits)$h.id,#end|"
                                + "$r.hits.hits.size()|$r.hits.hits.get(1).id",
                        "#set($r = $estool.raw($q))#foreach($h in $r.hits.hits)$h.id,#end|"
                                + "$r.hits.hits.size()|$r.hits.hits.get(1).id"),
                new Case(Set.of("ESContentTool.esSearch", "ESSearchResults.getCount"),
                        "#set($r = $estool.esSearch($q))$r.count|#if($r.count == 3)three#end|"
                                + "#set($n = $r.count + 1)$n",
                        "#set($r = $estool.search($q))$r.hits.hits.size()|"
                                + "#if($r.hits.hits.size() == 3)three#end|"
                                + "#set($n = $r.hits.hits.size() + 1)$n"),
                new Case(Set.of("Contentlet.*", "ESSearchResults.iterator"),
                        "#set($r = $estool.esSearch($q))#foreach($i in $r)$i.map.title|"
                                + "$i.getStringProperty('title')|$i.title|$i.identifier|$i.inode;#end",
                        "#set($r = $estool.search($q))#foreach($i in $r)$i.contentObject.map.title|"
                                + "$i.contentObject.getStringProperty('title')|$i.contentObject.title|"
                                + "$i.contentObject.identifier|$i.contentObject.inode;#end"),
                new Case(Set.of("ESSearchResults.size", "ESSearchResults.isEmpty",
                        "ESSearchResults.get"),
                        "#set($r = $estool.esSearch($q))$r.size()|$r.isEmpty()|$r.get(0).identifier",
                        "#set($r = $estool.search($q))$r.size()|$r.isEmpty()|"
                                + "$r.get(0).contentObject.identifier"),
                new Case(Set.of("ESSearchResults.getTotalResults"),
                        "#set($r = $estool.esSearch($q))$r.totalResults",
                        "#set($r = $estool.search($q))$r.totalResults"),
                new Case(Set.of("ESSearchResults.getHits"),
                        "#set($r = $estool.esSearch($q))$r.hits.getAt(0).id",
                        "#set($r = $estool.search($q))$r.hits.hits.get(0).id"));
    }

    /**
     * Given Scenario: each case renders the old and the rewritten template against the same three
     * published contentlets, in Phases 0–2 where the deprecated calls still run
     * ExpectedResult: identical output, and non-empty, so an unresolved reference on both sides
     * cannot pass as "equal"
     */
    @Test
    public void testRender_WhenOldAndRewrittenTemplate_ShouldPrintTheSameText() throws Exception {
        assumeFalse("the deprecated calls fail in Phase 3",
                IndexConfigHelper.MigrationPhase.current().isMigrationComplete());

        for (final Case aCase : cases()) {
            final String oldOutput = VelocityUtil.eval(aCase.oldVtl(), velocityContext());
            final String newOutput = VelocityUtil.eval(aCase.newVtl(), velocityContext());

            assertFalse("old template rendered a literal reference: " + oldOutput,
                    oldOutput.contains("$r") || oldOutput.contains("$i") || oldOutput.contains("$h"));
            assertEquals("rows " + aCase.proves(), oldOutput, newOutput);
        }
    }

    /**
     * Given Scenario: every row of the shared table marked equivalent
     * ExpectedResult: each is proven by a case above; the spec's known equivalents are present
     */
    @Test
    public void testStandardTable_WhenRowIsEquivalent_ShouldBeProvenByARenderingCase() {
        final Set<String> proven = new HashSet<>();
        cases().forEach(aCase -> proven.addAll(aCase.proves()));

        final Set<String> unproven = new TreeSet<>();
        for (final EquivalenceEntry entry : EquivalenceTable.standard().entries()) {
            if (entry.outcome() instanceof Equivalent) {
                final String key = simpleName(entry.oldType()) + "." + entry.member();
                if (!proven.contains(key)) {
                    unproven.add(key);
                }
            }
        }
        assertTrue("Equivalent rows without a rendering case: " + unproven, unproven.isEmpty());

        for (final String known : List.of("ESContentTool.esRaw", "ESContentTool.esSearch",
                "SearchHits.getAt", "ESSearchResults.getCount", "Contentlet.*")) {
            final String[] parts = known.split("\\.", 2);
            assertTrue(known + " must be in the table as equivalent",
                    EquivalenceTable.standard().entries().stream().anyMatch(e ->
                            simpleName(e.oldType()).equals(parts[0]) && e.member().equals(parts[1])
                                    && e.outcome() instanceof Equivalent));
        }
    }

    private static String simpleName(final String className) {
        final String afterPackage = className.substring(className.lastIndexOf('.') + 1);
        return afterPackage.substring(afterPackage.lastIndexOf('$') + 1);
    }

    private Context velocityContext() {
        final Context ctx = new VelocityContext();
        ctx.put("estool", liveContentTool());
        ctx.put("q", query);
        ctx.put("response", mock(HttpServletResponse.class));
        return ctx;
    }

    /** An {@link ESContentTool} in LIVE mode with the system user, as in {@code ContentSearchToolTest}. */
    private static ESContentTool liveContentTool() {
        final ViewContext viewContext = mock(ViewContext.class);
        final Context velocityContext = mock(Context.class);
        final HttpServletRequest request = mock(HttpServletRequest.class);
        final HttpSession session = mock(HttpSession.class);

        when(viewContext.getVelocityContext()).thenReturn(velocityContext);
        when(viewContext.getRequest()).thenReturn(request);
        when(request.getParameter("host_id")).thenReturn(defaultHost.getInode());
        when(request.getSession(false)).thenReturn(session);
        when(request.getSession(true)).thenReturn(session);
        when(request.getSession()).thenReturn(session);
        when(request.getParameter(WebKeys.PAGE_MODE_PARAMETER)).thenReturn(PageMode.LIVE.name());
        when(session.getAttribute(WebKeys.CMS_USER)).thenReturn(systemUser);
        HttpServletRequestThreadLocal.INSTANCE.setRequest(request);

        final ESContentTool tool = new ESContentTool();
        tool.init(viewContext);
        return tool;
    }
}
