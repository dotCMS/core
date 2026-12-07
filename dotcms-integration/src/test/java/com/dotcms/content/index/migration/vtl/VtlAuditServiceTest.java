package com.dotcms.content.index.migration.vtl;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import com.dotcms.ai.workflow.OpenAIContentPromptActionlet;
import com.dotcms.content.index.migration.vtl.Finding.Affects;
import com.dotcms.content.index.migration.vtl.Finding.Classification;
import com.dotcms.content.index.migration.vtl.Finding.Severity;
import com.dotcms.content.index.migration.vtl.Finding.Status;
import com.dotcms.contenttype.model.field.Field;
import com.dotcms.contenttype.model.field.FieldBuilder;
import com.dotcms.contenttype.model.field.ImmutableBinaryField;
import com.dotcms.contenttype.model.field.ImmutableConstantField;
import com.dotcms.contenttype.model.field.ImmutableCustomField;
import com.dotcms.contenttype.model.type.BaseContentType;
import com.dotcms.contenttype.model.type.ContentType;
import com.dotcms.contenttype.model.type.WidgetContentType;
import com.dotcms.datagen.ContainerDataGen;
import com.dotcms.datagen.ContentTypeDataGen;
import com.dotcms.datagen.ContentletDataGen;
import com.dotcms.datagen.DotAssetDataGen;
import com.dotcms.datagen.FileAssetDataGen;
import com.dotcms.datagen.LanguageDataGen;
import com.dotcms.datagen.SiteDataGen;
import com.dotcms.datagen.TemplateDataGen;
import com.dotcms.datagen.WorkflowDataGen;
import com.dotcms.util.IntegrationTestInitService;
import com.dotmarketing.beans.Host;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.common.db.DotConnect;
import com.dotmarketing.portlets.containers.model.Container;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.portlets.fileassets.business.FileAssetAPI;
import com.dotmarketing.portlets.folders.model.Folder;
import com.dotmarketing.portlets.languagesmanager.model.Language;
import com.dotmarketing.portlets.templates.model.Template;
import com.dotmarketing.portlets.workflows.actionlet.EmailActionlet;
import com.dotmarketing.portlets.workflows.actionlet.SetValueActionlet;
import com.dotmarketing.portlets.workflows.actionlet.VelocityScriptActionlet;
import com.dotmarketing.portlets.workflows.business.BaseWorkflowIntegrationTest;
import com.dotmarketing.portlets.workflows.model.WorkflowActionClass;
import com.dotmarketing.portlets.workflows.model.WorkflowActionClassParameter;
import com.dotmarketing.portlets.workflows.model.WorkflowScheme;
import com.dotmarketing.util.Logger;
import com.liferay.portal.model.User;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

/**
 * Integration test of the read-only VTL audit (issue #37520, User Story 1) over a reference
 * fixture that plants the deprecated calls in every store the audit must read: database templates
 * and containers, file assets (shared includes, a {@code .vm}, an {@code .html} partial, a file
 * container, a scripting endpoint), a DotAsset and a binary field reached through {@code /dA/},
 * content type fields and workflow step parameters.
 *
 * <p>The integration database is shared with other tests, so every assertion is filtered by the
 * ids of the objects this class created.
 */
public class VtlAuditServiceTest extends BaseWorkflowIntegrationTest {

    /** An auto-rewritable esRaw use: the call on line 1, two members read on line 2. */
    private static final String RAW = "#set($r = $estool.esRaw('{\"query\":{\"match_all\":{}}}'))\n"
            + "$r.hits.getAt(0).id";

    /** The same code already migrated: must produce no finding. */
    private static final String MIGRATED = "#set($r = $estool.raw('{\"query\":{\"match_all\":{}}}'))\n"
            + "$r.hits.hits.get(0).id";

    /** The result itself rendered: the silent, highest-risk case. */
    private static final String TO_STRING = "#set($r = $estool.esRaw('{}'))\n$r";

    /** An esSearch whose loop variable reads the old item map. */
    private static final String SEARCH_ITEM_MAP = "#set($res = $estool.esSearch('{}'))\n"
            + "#foreach($item in $res)\n"
            + "$item.map.title\n"
            + "#end";

    /** A member with no equivalent. */
    private static final String MAX_SCORE = "#set($r = $estool.esRaw('{}'))\n$r.hits.maxScore";

    /** Suggestions, whose shape changed. */
    private static final String SUGGESTIONS = "#set($results = $estool.esSearch('{}'))\n"
            + "#foreach($s in $results.suggestions)$s#end";

    /** The result variable is assigned again. */
    private static final String REASSIGNED = "#set($r = $estool.esRaw('{}'))\n"
            + "#set($r = \"x\")\n"
            + "$r.hits";

    /** Not valid Velocity. */
    private static final String NOT_PARSEABLE = "#if($estool.esRaw('{}')\n$r";

    /** A call only inside a comment, below a real one. */
    private static final String RAW_AND_COMMENT = RAW + "\n## $estool.esRaw('{}')";

    private static final String RUN = String.valueOf(System.currentTimeMillis());

    private static User user;
    private static Host site;
    private static Language secondLanguage;

    private static Template template;
    private static Template layoutOnlyTemplate;
    private static Template includerTemplate;
    private static Template migratedTemplate;
    private static Container container;
    private static ContentType containerType;

    private static String sharedFolderPath;
    private static Contentlet mainVtl;
    private static Contentlet partialHtml;
    private static Contentlet vmFile;
    private static Contentlet languageVtl;
    private static Contentlet convertedVtl;
    private static Contentlet migratedVtl;
    private static Contentlet apiVtl;
    private static Contentlet bigVtl;
    private static Contentlet latin1Vtl;
    private static final List<Contentlet> fileContainerFiles = new ArrayList<>();

    private static Contentlet dotAsset;
    private static ContentType binaryType;
    private static Contentlet binaryContent;

    private static ContentType widgetType;
    private static Field widgetCode;
    private static Field widgetPreExecute;
    private static ContentType fieldsType;
    private static Field customField;
    private static Field brokenCustomField;
    private static Field constantField;

    private static WorkflowScheme scheme;
    private static WorkflowActionClass scriptStep;
    private static WorkflowActionClass emailStep;
    private static WorkflowActionClass setValueStep;
    private static WorkflowActionClass aiPromptStep;

    private static Map<String, List<Map<String, Object>>> snapshotBefore;
    private static final VtlAuditService service = new VtlAuditService();
    private static AuditReport fullReport;

    @BeforeClass
    public static void prepare() throws Exception {
        IntegrationTestInitService.getInstance().init();
        user = APILocator.systemUser();
        site = new SiteDataGen().name("vtlaudit" + RUN + ".dotcms.com").nextPersisted();
        secondLanguage = new LanguageDataGen().nextPersisted();

        createDatabaseTemplates();
        createDatabaseContainer();
        createFileAssets();
        createFileContainer();
        createDotAssetAndBinaryField();
        createContentTypeFields();
        createWorkflowSteps();
        createIncluderTemplate();

        snapshotBefore = snapshot();
    }

    @AfterClass
    public static void cleanup() {
        quietly(() -> WorkflowDataGen.remove(scheme));
        quietly(() -> ContentTypeDataGen.remove(widgetType));
        quietly(() -> ContentTypeDataGen.remove(fieldsType));
        quietly(() -> ContentTypeDataGen.remove(binaryType));
        quietly(() -> ContentTypeDataGen.remove(containerType));
        quietly(() -> APILocator.getVersionableAPI().setLocked(template, false, user));
        for (final Template each : List.of(template, layoutOnlyTemplate, includerTemplate, migratedTemplate)) {
            quietly(() -> TemplateDataGen.remove(each));
        }
        quietly(() -> ContainerDataGen.remove(container));
        quietly(() -> ContentletDataGen.destroy(dotAsset));
        quietly(() -> APILocator.getHostAPI().archive(site, user, false));
        quietly(() -> APILocator.getHostAPI().delete(site, user, false));
    }

    // ---------------------------------------------------------------- stores (FR-001, FR-004)

    /**
     * Method to test: {@link VtlAuditService#audit(AuditRequest, User)}
     * Given Scenario: a database template with a deprecated call in body, header, footer and head
     * code
     * ExpectedResult: one finding per part, carrying store, type, id, title, part, line and rule
     */
    @Test
    public void testAudit_WhenDatabaseTemplate_ShouldReportEveryCodePart() {
        final List<Finding> findings = findingsFor(template.getIdentifier());

        final Finding body = only(findings, "body", VtlRules.ES_RAW_CALL);
        assertEquals(Store.DB_TEMPLATE, body.store());
        assertEquals("template", body.objectType());
        assertEquals(template.getTitle(), body.name());
        assertEquals(1, body.line());
        assertEquals(Classification.AUTO_REWRITABLE, body.classification());
        assertEquals(2, only(findings, "body", VtlRules.member("SearchHits", "getAt")).line());

        final Finding header = only(findings, "header", VtlRules.TO_STRING_AS_JSON);
        assertEquals(Classification.MANUAL, header.classification());
        assertEquals(Severity.HIGHEST, header.severity());
        assertEquals(2, header.line());

        assertEquals(Classification.AUTO_REWRITABLE,
                only(findings, "footer", VtlRules.member("Contentlet", "map")).classification());
        assertTrue(has(findings, "head_code", VtlRules.ES_RAW_CALL));
    }

    /**
     * Method to test: {@link VtlAuditService#audit(AuditRequest, User)}
     * Given Scenario: a template whose only mention of the call is in its visual layout
     * ExpectedResult: no finding, the layout is not code (FR-002)
     */
    @Test
    public void testAudit_WhenCallOnlyInTemplateLayout_ShouldReportNothing() {
        assertTrue(findingsFor(layoutOnlyTemplate.getIdentifier()).isEmpty());
    }

    /**
     * Method to test: {@link VtlAuditService#audit(AuditRequest, User)}
     * Given Scenario: a database container with calls in code, pre-loop, post-loop and the
     * per-content-type code, and the call text inside its content query
     * ExpectedResult: one finding per code part, none for the content query (FR-002)
     */
    @Test
    public void testAudit_WhenDatabaseContainer_ShouldReportEveryCodePartButNotTheQuery() {
        final List<Finding> findings = findingsFor(container.getIdentifier());

        assertTrue(findings.stream().allMatch(f -> f.store() == Store.DB_CONTAINER));
        assertTrue(has(findings, "code", VtlRules.ES_RAW_CALL));
        assertEquals(Classification.MANUAL,
                only(findings, "pre_loop", VtlRules.member("SearchHits", "getMaxScore")).classification());
        assertTrue(has(findings, "post_loop", VtlRules.ES_RAW_CALL));
        assertTrue(has(findings, "structure:" + containerType.variable(), VtlRules.ES_RAW_CALL));
        assertEquals("only the four code parts", Set.of("code", "pre_loop", "post_loop",
                "structure:" + containerType.variable()), parts(findings));
    }

    /**
     * Method to test: {@link VtlAuditService#audit(AuditRequest, User)}
     * Given Scenario: a shared {@code .vtl} whose esSearch result escapes through {@code #parse}
     * into an {@code .html} partial that is reached only by that include
     * ExpectedResult: the {@code .vtl} is manual (the result leaves the file); the partial is
     * audited and lists the {@code .vtl} as its includer (FR-001c, FR-003); both are named by
     * {@code //site/path}, never a disk path
     */
    @Test
    public void testAudit_WhenSharedIncludeAndPartial_ShouldAttributeTheIncluder() {
        final Finding escape = only(findingsFor(mainVtl.getIdentifier()), null, VtlRules.ESCAPES_FILE);
        assertEquals(Store.FILE_ASSET, escape.store());
        assertEquals(Classification.MANUAL, escape.classification());
        assertEquals(sitePath(sharedFolderPath + "main.vtl"), escape.name());

        final Finding partial = only(findingsFor(partialHtml.getIdentifier()), null, VtlRules.ES_RAW_CALL);
        assertEquals(sitePath(sharedFolderPath + "partial.html"), partial.name());
        assertTrue("the partial lists the .vtl that parses it", partial.includedBy().stream()
                .anyMatch(ref -> mainVtl.getIdentifier().equals(ref.objectId())));
    }

    /**
     * Method to test: {@link VtlAuditService#audit(AuditRequest, User)}
     * Given Scenario: a {@code .vm} file walking the suggestions of a result
     * ExpectedResult: a manual suggestions finding on the {@code .vm} (FR-001c)
     */
    @Test
    public void testAudit_WhenVmFile_ShouldBeAudited() {
        final Finding finding = only(findingsFor(vmFile.getIdentifier()), null, VtlRules.SUGGESTIONS);
        assertEquals(Classification.MANUAL, finding.classification());
        assertEquals(sitePath(sharedFolderPath + "macros.vm"), finding.name());
    }

    /**
     * Method to test: {@link VtlAuditService#audit(AuditRequest, User)}
     * Given Scenario: a file container whose code lives in five files besides its metadata
     * ExpectedResult: every code file reported; the metadata file has nothing to report
     */
    @Test
    public void testAudit_WhenFileContainer_ShouldReportEveryCodeFile() {
        for (final Contentlet file : fileContainerFiles) {
            final List<Finding> findings = findingsFor(file.getIdentifier());
            assertTrue("reported: " + file.getTitle(), has(findings, null, VtlRules.ES_RAW_CALL));
            assertTrue(findings.get(0).name().startsWith("//" + site.getHostname() + "/application/containers/"));
        }
    }

    /**
     * Method to test: {@link VtlAuditService#audit(AuditRequest, User)}
     * Given Scenario: a scripting endpoint under {@code /application/apivtl/} with a real call
     * and a commented-out one
     * ExpectedResult: the real call is reported; the comment only when informational findings are
     * requested
     */
    @Test
    public void testAudit_WhenScriptingEndpointWithComment_ShouldReportCommentOnlyOnRequest() {
        final List<Finding> byDefault = findingsFor(apiVtl.getIdentifier());
        assertTrue(has(byDefault, null, VtlRules.ES_RAW_CALL));
        assertFalse(has(byDefault, null, VtlRules.IN_COMMENT));

        final List<Finding> informational = filter(service.audit(
                new AuditRequest(EnumSet.allOf(Store.class), false, true), user), apiVtl.getIdentifier());
        assertEquals(Classification.INFORMATIONAL,
                only(informational, null, VtlRules.IN_COMMENT).classification());
    }

    /**
     * Method to test: {@link VtlAuditService#audit(AuditRequest, User)}
     * Given Scenario: a DotAsset {@code .vtl} included by {@code /dA/<id>} and a binary field of a
     * plain content included by {@code /dA/<id>/<field>}
     * ExpectedResult: both audited, identified by content id and title (and field), each listing
     * the template that includes it (FR-001f, FR-003)
     */
    @Test
    public void testAudit_WhenDotAssetAndBinaryField_ShouldBeAuditedAndAttributed() {
        final Finding asset = only(findingsFor(dotAsset.getIdentifier()), null, VtlRules.ES_RAW_CALL);
        assertEquals(Store.DOT_ASSET, asset.store());
        assertTrue(asset.includedBy().stream()
                .anyMatch(ref -> includerTemplate.getIdentifier().equals(ref.objectId())));

        final Finding binary = only(findingsFor(binaryContent.getIdentifier()), "code", VtlRules.ES_RAW_CALL);
        assertEquals(Store.DOT_ASSET, binary.store());
        assertTrue(binary.includedBy().stream()
                .anyMatch(ref -> includerTemplate.getIdentifier().equals(ref.objectId())));
    }

    /**
     * Method to test: {@link VtlAuditService#audit(AuditRequest, User)}
     * Given Scenario: an include whose path is computed at render time
     * ExpectedResult: reported as not resolvable and counted in the totals (FR-003)
     */
    @Test
    public void testAudit_WhenIncludePathIsComputed_ShouldReportNotResolvable() {
        assertTrue(has(findingsFor(includerTemplate.getIdentifier()), "body",
                VtlRules.INCLUDE_NOT_RESOLVABLE));
        assertTrue(report().totals().unresolvableIncludes() >= 1);
    }

    /**
     * Method to test: {@link VtlAuditService#audit(AuditRequest, User)}
     * Given Scenario: widget code, widget pre-execute code, a custom field (one valid, one
     * unparseable) and a constant field containing {@code $}
     * ExpectedResult: every field reported in the unversioned field store, with the field id and
     * variable; the reassignment and the parse failure are manual
     */
    @Test
    public void testAudit_WhenContentTypeFields_ShouldReportEachField() {
        final Finding code = only(findingsFor(widgetCode.id()), WidgetContentType.WIDGET_CODE_FIELD_VAR,
                VtlRules.ES_RAW_CALL);
        assertEquals(Store.CONTENT_TYPE_FIELD, code.store());
        assertEquals("widgetCode", code.objectType());
        assertEquals(null, code.lock());

        assertTrue(has(findingsFor(widgetPreExecute.id()), WidgetContentType.WIDGET_PRE_EXECUTE_FIELD_VAR,
                VtlRules.REASSIGNED_VARIABLE));
        assertEquals("customField",
                only(findingsFor(customField.id()), customField.variable(), VtlRules.ES_RAW_CALL).objectType());
        assertEquals(Classification.MANUAL, only(findingsFor(brokenCustomField.id()),
                brokenCustomField.variable(), VtlRules.NOT_PARSEABLE).classification());
        assertTrue(has(findingsFor(constantField.id()), constantField.variable(), VtlRules.ES_RAW_CALL));
    }

    /**
     * Method to test: {@link VtlAuditService#audit(AuditRequest, User)}
     * Given Scenario: workflow steps whose parameters are evaluated as Velocity: Velocity script,
     * e-mail body, set value and the AI content prompt
     * ExpectedResult: each parameter reported in the workflow store, by actionlet and parameter key
     */
    @Test
    public void testAudit_WhenWorkflowSteps_ShouldReportEachVelocityParameter() {
        final Finding script = only(findingsFor(scriptStep.getId()), "script", VtlRules.ES_RAW_CALL);
        assertEquals(Store.WORKFLOW_STEP, script.store());
        assertEquals("VelocityScriptActionlet", script.objectType());

        assertTrue(has(findingsFor(emailStep.getId()), "emailBody", VtlRules.ES_RAW_CALL));
        assertTrue(has(findingsFor(setValueStep.getId()), "value", VtlRules.ES_RAW_CALL));
        assertTrue(has(findingsFor(aiPromptStep.getId()), "openAIPrompt", VtlRules.ES_RAW_CALL));
    }

    // ---------------------------------------------------------------- versions and languages

    /**
     * Method to test: {@link VtlAuditService#audit(AuditRequest, User)}
     * Given Scenario: one file asset in two languages, each using the call
     * ExpectedResult: audited per language: one call finding for each language id
     */
    @Test
    public void testAudit_WhenFileInTwoLanguages_ShouldAuditEachLanguage() {
        final Set<Long> languages = findingsFor(languageVtl.getIdentifier()).stream()
                .filter(f -> VtlRules.ES_RAW_CALL.equals(f.rule()))
                .map(Finding::language)
                .collect(Collectors.toSet());

        assertEquals(Set.of(languageVtl.getLanguageId(), secondLanguage.getId()), languages);
    }

    /**
     * Method to test: {@link VtlAuditService#audit(AuditRequest, User)}
     * Given Scenario: a file whose draft was converted while its published version still calls
     * esRaw
     * ExpectedResult: reported as converted, publish pending, affecting only the live version —
     * never clean, and never as an open finding (FR-003a)
     */
    @Test
    public void testAudit_WhenDraftConvertedButLiveNot_ShouldReportPublishPending() {
        final List<Finding> findings = findingsFor(convertedVtl.getIdentifier());

        assertFalse("never clean", findings.isEmpty());
        assertTrue(findings.stream().allMatch(f -> f.status() == Status.CONVERTED_PUBLISH_PENDING));
        assertTrue(findings.stream().allMatch(f -> f.affects() == Affects.LIVE));
        assertTrue(report().totals().convertedPublishPending() >= 1);
    }

    /**
     * Method to test: {@link VtlAuditService#audit(AuditRequest, User)}
     * Given Scenario: a template and a file that already use the new calls
     * ExpectedResult: no finding at all (Story 1, scenario 5)
     */
    @Test
    public void testAudit_WhenAlreadyMigrated_ShouldReportNothing() {
        assertTrue(findingsFor(migratedTemplate.getIdentifier()).isEmpty());
        assertTrue(findingsFor(migratedVtl.getIdentifier()).isEmpty());
    }

    // ---------------------------------------------------------------- locks (FR-004, FR-004a)

    /**
     * Method to test: {@link VtlAuditService#audit(AuditRequest, User)}
     * Given Scenario: a locked template next to an unlocked container
     * ExpectedResult: the template findings carry who holds the lock and since when; the
     * locked-only filter returns the template and not the container
     */
    @Test
    public void testAudit_WhenTemplateLocked_ShouldCarryLockAndFilter() {
        final Finding locked = findingsFor(template.getIdentifier()).get(0);
        assertNotNull(locked.lock());
        assertEquals(user.getUserId(), locked.lock().lockedBy());
        assertNotNull(locked.lock().lockedOn());
        assertEquals(null, findingsFor(container.getIdentifier()).get(0).lock());

        final AuditReport lockedOnly = service.audit(
                new AuditRequest(EnumSet.allOf(Store.class), true, false), user);
        assertTrue(lockedOnly.findings().stream().allMatch(f -> f.lock() != null));
        assertFalse(filter(lockedOnly, template.getIdentifier()).isEmpty());
        assertTrue(filter(lockedOnly, container.getIdentifier()).isEmpty());
    }

    // ---------------------------------------------------------------- unreadable files (FR-001c)

    /**
     * Method to test: {@link VtlAuditService#audit(AuditRequest, User)}
     * Given Scenario: a {@code .vtl} file larger than the reader's limit
     * ExpectedResult: reported as a manual {@link VtlRules#NOT_READABLE} finding, so the operator
     * knows it was not audited, instead of being left out of the report
     */
    @Test
    public void testAudit_WhenFileTooLarge_ShouldReportNotReadable() {
        final List<Finding> findings = findingsFor(bigVtl.getIdentifier());

        final Finding notReadable = findings.stream()
                .filter(f -> VtlRules.NOT_READABLE.equals(f.rule()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no NOT_READABLE finding in " + findings));
        assertEquals(Classification.MANUAL, notReadable.classification());
        assertFalse("no code in the reason", notReadable.reason().contains("estool"));
    }

    /**
     * Method to test: {@link VtlAuditService#audit(AuditRequest, User)}
     * Given Scenario: a {@code .vtl} file saved as ISO-8859-1 with an accented character
     * ExpectedResult: still read and audited; the call in it is reported
     */
    @Test
    public void testAudit_WhenFileNotUtf8_ShouldStillReportItsCalls() {
        final List<Finding> findings = findingsFor(latin1Vtl.getIdentifier());

        assertTrue(findings.toString(),
                findings.stream().anyMatch(f -> VtlRules.ES_RAW_CALL.equals(f.rule())));
    }

    // ---------------------------------------------------------------- versions (FR-003a)

    /**
     * Method to test: {@link VtlAuditService#mergeVersions(List)}
     * Given Scenario: the same unconverted call is on line 2 of the published version and, after an
     * edit above it, on line 3 of the draft
     * ExpectedResult: one finding that affects both versions, not two open findings
     */
    @Test
    public void testMergeVersions_WhenCallMovedInDraft_ShouldReportItOnceForBoth() {
        final List<Finding> merged = VtlAuditService.mergeVersions(List.of(
                callFinding(Affects.WORKING, 3), callFinding(Affects.LIVE, 2)));

        assertEquals(merged.toString(), 1, merged.size());
        assertEquals(Affects.BOTH, merged.get(0).affects());
        assertEquals(Status.OPEN, merged.get(0).status());
    }

    /**
     * Method to test: {@link VtlAuditService#mergeVersions(List)}
     * Given Scenario: the published version has two calls of a rule; the draft kept one of them
     * ExpectedResult: one finding for both versions and one for the published version only, still
     * open because the draft has the rule elsewhere
     */
    @Test
    public void testMergeVersions_WhenDraftRemovedOneOfTwoCalls_ShouldKeepTheOtherOnLive() {
        final List<Finding> merged = VtlAuditService.mergeVersions(List.of(
                callFinding(Affects.WORKING, 4), callFinding(Affects.LIVE, 2), callFinding(Affects.LIVE, 5)));

        assertEquals(merged.toString(), 2, merged.size());
        assertEquals(1, merged.stream().filter(f -> f.affects() == Affects.BOTH).count());
        assertEquals(1, merged.stream()
                .filter(f -> f.affects() == Affects.LIVE && f.status() == Status.OPEN).count());
    }

    /**
     * Method to test: {@link VtlAuditService#mergeVersions(List)}
     * Given Scenario: the published version has an unconverted call; the draft was saved with a
     * syntax error, or its file could not be read, so it was never analysed
     * ExpectedResult: the published call stays open; it is not reported as converted in the draft
     */
    @Test
    public void testMergeVersions_WhenDraftNotAnalysed_ShouldKeepLiveFindingsOpen() {
        for (final String rule : List.of(VtlRules.NOT_PARSEABLE, VtlRules.NOT_READABLE)) {
            final List<Finding> merged = VtlAuditService.mergeVersions(List.of(
                    finding(rule, Classification.MANUAL, Affects.WORKING, 1, "why"),
                    callFinding(Affects.LIVE, 2)));

            final Finding live = merged.stream().filter(f -> VtlRules.ES_RAW_CALL.equals(f.rule()))
                    .findFirst().orElseThrow(() -> new AssertionError(rule + ": " + merged));
            assertEquals(rule, Affects.LIVE, live.affects());
            assertEquals(rule, Status.OPEN, live.status());
        }
    }

    /**
     * Method to test: {@link VtlAuditService#mergeVersions(List)}
     * Given Scenario: the same manual call in both versions, but the draft reads one more member
     * without an equivalent, so the reason listing its problems differs
     * ExpectedResult: one finding for both versions with the draft's reason, not one per version
     */
    @Test
    public void testMergeVersions_WhenCallReasonDiffersBetweenVersions_ShouldReportItOnceForBoth() {
        final List<Finding> merged = VtlAuditService.mergeVersions(List.of(
                finding(VtlRules.ES_RAW_CALL, Classification.MANUAL, Affects.WORKING, 1, "a; b"),
                finding(VtlRules.ES_RAW_CALL, Classification.MANUAL, Affects.LIVE, 1, "a")));

        assertEquals(merged.toString(), 1, merged.size());
        assertEquals(Affects.BOTH, merged.get(0).affects());
        assertEquals("a; b", merged.get(0).reason());
    }

    /**
     * Method to test: {@link VtlAuditService#audit(AuditRequest, User)}
     * Given Scenario: an esRaw result left in scope at the end of code that the including code can
     * read afterwards: an {@code .html} partial reached by {@code #parse}, a database container and
     * a file container, all reading only members with an equivalent
     * ExpectedResult: each call is manual and reported as leaving the code; the same code in a
     * template, which nothing includes, stays auto-rewritable
     */
    @Test
    public void testAudit_WhenIncludedOrContainerCodeLeavesResultInScope_ShouldBeManual() {
        final List<List<Finding>> shared = new ArrayList<>(List.of(
                findingsFor(partialHtml.getIdentifier()), findingsFor(container.getIdentifier())));
        fileContainerFiles.forEach(file -> shared.add(findingsFor(file.getIdentifier())));
        for (final List<Finding> findings : shared) {
            assertTrue(findings.toString(), findings.stream()
                    .filter(f -> VtlRules.ES_RAW_CALL.equals(f.rule()))
                    .allMatch(f -> f.classification() == Classification.MANUAL));
            assertTrue(findings.toString(), has(findings, null, VtlRules.ESCAPES_FILE));
        }

        assertEquals(Classification.AUTO_REWRITABLE,
                only(findingsFor(template.getIdentifier()), "body", VtlRules.ES_RAW_CALL).classification());
    }

    // ---------------------------------------------------------------- totals (FR-007a)

    /**
     * Method to test: {@link VtlAuditService#audit(AuditRequest, User)}
     * Given Scenario: the fixture reads {@code maxScore}, which has no equivalent
     * ExpectedResult: the report counts its uses under the name a template writes
     * ({@code maxScore}, not the Java getter) and names the issue that tracks the gap
     */
    @Test
    public void testAudit_WhenMemberWithoutEquivalent_ShouldCountItsUses() {
        final AuditReport.NoEquivalentUsage maxScore = report().noEquivalentUsage().stream()
                .filter(u -> "maxScore".equals(u.member()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no usage entry for maxScore"));

        assertTrue(maxScore.findings() >= 1);
        assertEquals("#38766", maxScore.trackedIn());
    }

    /**
     * Method to test: {@link VtlAuditService#audit(AuditRequest, User)}
     * Given Scenario: the audit is filtered to one store
     * ExpectedResult: only findings of that store are returned
     */
    @Test
    public void testAudit_WhenFilteredByStore_ShouldReturnOnlyThatStore() {
        final AuditReport onlyTemplates = service.audit(
                new AuditRequest(EnumSet.of(Store.DB_TEMPLATE), false, false), user);

        assertTrue(onlyTemplates.findings().stream().allMatch(f -> f.store() == Store.DB_TEMPLATE));
        assertFalse(filter(onlyTemplates, template.getIdentifier()).isEmpty());
    }

    // ---------------------------------------------------------------- read-only (FR-005)

    /**
     * Method to test: {@link VtlAuditService#audit(AuditRequest, User)}
     * Given Scenario: the full fixture, audited with every option
     * ExpectedResult: no version table, code column, field value or workflow parameter of the
     * fixture changed (FR-005, SC-002)
     */
    @Test
    public void testAudit_ShouldChangeNothing() throws Exception {
        report();
        service.audit(new AuditRequest(EnumSet.allOf(Store.class), true, true), user);

        final Map<String, List<Map<String, Object>>> after = snapshot();
        for (final String table : snapshotBefore.keySet()) {
            assertEquals("unchanged: " + table, snapshotBefore.get(table), after.get(table));
        }
    }

    // ================================================================ fixture

    private static void createDatabaseTemplates() throws Exception {
        // persist() reads the builder's own body, so the same instance must persist the candidate
        final TemplateDataGen templateGen = new TemplateDataGen().site(site)
                .title("vtlaudit-template-" + RUN)
                .body(RAW)
                .header(TO_STRING)
                .footer(SEARCH_ITEM_MAP);
        final Template candidate = templateGen.next();
        candidate.setHeadCode(RAW);
        template = templateGen.persist(candidate);
        APILocator.getVersionableAPI().setLocked(template, true, user);

        layoutOnlyTemplate = new TemplateDataGen().site(site)
                .title("vtlaudit-layout-" + RUN)
                .body(MIGRATED)
                .drawedBody("{\"title\":\"$estool.esRaw('{}')\",\"body\":{\"rows\":[]}}")
                .nextPersisted();

        migratedTemplate = new TemplateDataGen().site(site)
                .title("vtlaudit-migrated-" + RUN)
                .body(MIGRATED)
                .nextPersisted();
    }

    private static void createDatabaseContainer() {
        containerType = new ContentTypeDataGen().nextPersisted();
        // persist() reads the builder's content types, so the same instance must persist it
        final ContainerDataGen containerGen = new ContainerDataGen().site(site)
                .title("vtlaudit-container-" + RUN)
                .code(RAW)
                .preLoop(MAX_SCORE)
                .postLoop(RAW)
                .withContentType(containerType, RAW);
        final Container candidate = containerGen.next();
        candidate.setLuceneQuery("+title:\"$estool.esRaw\"");
        container = containerGen.persist(candidate);
    }

    private static void createFileAssets() throws Exception {
        sharedFolderPath = "/application/vtl/vtlaudit" + RUN + "/";
        final Folder shared = folder(sharedFolderPath);

        mainVtl = publishedFile(shared, "main.vtl", "#set($r = $estool.esSearch('{}'))\n"
                + "#parse(\"" + sharedFolderPath + "partial.html\")");
        partialHtml = publishedFile(shared, "partial.html", RAW);
        vmFile = publishedFile(shared, "macros.vm", SUGGESTIONS);
        migratedVtl = publishedFile(shared, "migrated.vtl", MIGRATED);

        languageVtl = publishedFile(shared, "language.vtl", RAW);
        final Contentlet otherLanguage = ContentletDataGen.checkout(languageVtl);
        otherLanguage.setLanguageId(secondLanguage.getId());
        otherLanguage.setProperty(FileAssetAPI.BINARY_FIELD, file("language.vtl", RAW));
        ContentletDataGen.publish(ContentletDataGen.checkin(otherLanguage));

        convertedVtl = publishedFile(shared, "converted.vtl", RAW);
        final Contentlet draft = ContentletDataGen.checkout(convertedVtl);
        draft.setProperty(FileAssetAPI.BINARY_FIELD, file("converted.vtl", MIGRATED));
        ContentletDataGen.checkin(draft);

        // larger than the reader's limit, with a call at the top that must not be lost silently
        bigVtl = publishedFile(shared, "big.vtl", RAW + "\n" + "x".repeat(2 * 1024 * 1024 + 10));
        // saved as ISO-8859-1, as an editor may do; the accented byte is not valid UTF-8
        latin1Vtl = ContentletDataGen.publish(new FileAssetDataGen(shared,
                bytesFile("latin1.vtl", (RAW + "\n<p>Espa\u00f1ol</p>").getBytes(StandardCharsets.ISO_8859_1)))
                .nextPersisted());

        final Folder api = folder("/application/apivtl/vtlaudit" + RUN + "/");
        apiVtl = publishedFile(api, "get.vtl", RAW_AND_COMMENT);
    }

    private static void createFileContainer() throws Exception {
        final Folder folder = folder("/application/containers/vtlaudit" + RUN + "/");
        publishedFile(folder, "container.vtl", "$dotJSON.put(\"title\", \"vtlaudit-" + RUN + "\")");
        for (final String name : List.of("container_code.vtl", "preloop.vtl", "postloop.vtl",
                "default_container.vtl", containerType.variable() + ".vtl")) {
            fileContainerFiles.add(publishedFile(folder, name, RAW));
        }
    }

    private static void createDotAssetAndBinaryField() throws Exception {
        dotAsset = ContentletDataGen.publish(
                new DotAssetDataGen(site, file("vtlaudit-asset.vtl", RAW)).nextPersisted());

        binaryType = new ContentTypeDataGen().host(site).nextPersisted();
        APILocator.getContentTypeFieldAPI().save(ImmutableBinaryField.builder()
                .name("code").variable("code").contentTypeId(binaryType.id()).build(), user);
        binaryContent = ContentletDataGen.publish(new ContentletDataGen(binaryType.id()).host(site)
                .setProperty("code", file("any-name.txt", RAW))
                .nextPersisted());
    }

    private static void createContentTypeFields() throws Exception {
        widgetType = ContentTypeDataGen.createWidgetContentType(RAW).host(site).nextPersisted();
        widgetCode = field(widgetType, WidgetContentType.WIDGET_CODE_FIELD_VAR);
        widgetPreExecute = APILocator.getContentTypeFieldAPI().save(
                FieldBuilder.builder(field(widgetType, WidgetContentType.WIDGET_PRE_EXECUTE_FIELD_VAR))
                        .values(REASSIGNED).build(), user);

        fieldsType = new ContentTypeDataGen().host(site).nextPersisted();
        customField = APILocator.getContentTypeFieldAPI().save(ImmutableCustomField.builder()
                .name("vtlauditCustom").variable("vtlauditCustom").values(RAW)
                .contentTypeId(fieldsType.id()).build(), user);
        brokenCustomField = APILocator.getContentTypeFieldAPI().save(ImmutableCustomField.builder()
                .name("vtlauditBroken").variable("vtlauditBroken").values(NOT_PARSEABLE)
                .contentTypeId(fieldsType.id()).build(), user);
        constantField = APILocator.getContentTypeFieldAPI().save(ImmutableConstantField.builder()
                .name("vtlauditConstant").variable("vtlauditConstant").values(RAW)
                .contentTypeId(fieldsType.id()).build(), user);
    }

    private static void createWorkflowSteps() throws Exception {
        final CreateSchemeStepActionResult result = createSchemeStepActionActionlet(
                "vtlaudit-scheme-" + RUN, "step", "action", VelocityScriptActionlet.class);
        scheme = result.getScheme();
        scriptStep = result.getActionClass();
        parameter(scriptStep, "script", RAW);

        final String actionId = result.getAction().getId();
        emailStep = actionlet(actionId, EmailActionlet.class, 1);
        parameter(emailStep, "emailBody", RAW);
        setValueStep = actionlet(actionId, SetValueActionlet.class, 2);
        parameter(setValueStep, "value", RAW);
        aiPromptStep = actionlet(actionId, OpenAIContentPromptActionlet.class, 3);
        parameter(aiPromptStep, "openAIPrompt", RAW);
    }

    private static void createIncluderTemplate() {
        includerTemplate = new TemplateDataGen().site(site)
                .title("vtlaudit-includer-" + RUN)
                .body("#dotParse(\"/dA/" + dotAsset.getIdentifier() + "\")\n"
                        + "#dotParse(\"/dA/" + binaryContent.getIdentifier() + "/code\")\n"
                        + "#dotParse($computedPath)")
                .nextPersisted();
    }

    // ================================================================ helpers

    private static AuditReport report() {
        if (fullReport == null) {
            fullReport = service.audit(AuditRequest.all(), user);
        }
        return fullReport;
    }

    private static List<Finding> findingsFor(final String objectId) {
        return filter(report(), objectId);
    }

    private static List<Finding> filter(final AuditReport report, final String objectId) {
        return report.findings().stream()
                .filter(f -> objectId.equals(f.objectId()))
                .collect(Collectors.toList());
    }

    private static boolean has(final List<Finding> findings, final String part, final String rule) {
        return findings.stream().anyMatch(f -> rule.equals(f.rule())
                && (part == null || part.equals(f.part())));
    }

    private static Finding only(final List<Finding> findings, final String part, final String rule) {
        final List<Finding> matching = findings.stream()
                .filter(f -> rule.equals(f.rule()) && (part == null || part.equals(f.part())))
                .collect(Collectors.toList());
        assertEquals("findings for " + rule + " in " + part + ": " + findings, 1, matching.size());
        return matching.get(0);
    }

    private static Set<String> parts(final List<Finding> findings) {
        return findings.stream().map(Finding::part).collect(Collectors.toSet());
    }

    private static Finding finding(final String rule, final Classification classification,
            final Affects affects, final int line, final String reason) {
        return new Finding(Store.DB_TEMPLATE, "template", "vtl-audit-merge", null, "Merge", "body",
                line, 1, rule, classification, Severity.NORMAL, affects, Status.OPEN, reason, null,
                List.of(), null);
    }

    private static Finding callFinding(final Affects affects, final int line) {
        return new Finding(Store.DB_TEMPLATE, "template", "vtl-audit-merge", null, "Merge", "body",
                line, 1, VtlRules.ES_RAW_CALL, Classification.AUTO_REWRITABLE, Severity.NORMAL, affects,
                Status.OPEN, null, null, List.of(), null);
    }

    private static String sitePath(final String path) {
        return "//" + site.getHostname() + path;
    }

    private static Folder folder(final String path) throws Exception {
        return APILocator.getFolderAPI().createFolders(path, site, user, false);
    }

    private static File file(final String name, final String code) throws Exception {
        final File file = Files.createTempDirectory("vtlaudit").resolve(name).toFile();
        Files.writeString(file.toPath(), code, StandardCharsets.UTF_8);
        return file;
    }

    private static File bytesFile(final String name, final byte[] bytes) throws Exception {
        final File file = Files.createTempDirectory("vtlaudit").resolve(name).toFile();
        Files.write(file.toPath(), bytes);
        return file;
    }

    private static Contentlet publishedFile(final Folder folder, final String name, final String code)
            throws Exception {
        return ContentletDataGen.publish(new FileAssetDataGen(folder, file(name, code)).nextPersisted());
    }

    private static Field field(final ContentType type, final String variable) throws Exception {
        return APILocator.getContentTypeAPI(user).find(type.id()).fieldMap().get(variable);
    }

    private static WorkflowActionClass actionlet(final String actionId, final Class<?> actionletClass,
            final int order) throws Exception {
        addActionletToAction(actionId, actionletClass, order);
        return APILocator.getWorkflowAPI().findActionClasses(APILocator.getWorkflowAPI()
                        .findAction(actionId, user)).stream()
                .filter(wac -> actionletClass.getName().equals(wac.getClazz()))
                .findFirst()
                .orElseThrow();
    }

    private static void parameter(final WorkflowActionClass actionClass, final String key,
            final String value) throws Exception {
        final WorkflowActionClassParameter parameter = new WorkflowActionClassParameter();
        parameter.setActionClassId(actionClass.getId());
        parameter.setKey(key);
        parameter.setValue(value);
        APILocator.getWorkflowAPI().saveWorkflowActionClassParameters(List.of(parameter), user);
    }

    /**
     * Reads every row the audit could touch for the fixture objects, so the test can prove the
     * audit wrote nothing.
     */
    private static Map<String, List<Map<String, Object>>> snapshot() throws Exception {
        final List<String> templates = List.of(template.getIdentifier(), layoutOnlyTemplate.getIdentifier(),
                includerTemplate.getIdentifier(), migratedTemplate.getIdentifier());
        final List<String> contentlets = new ArrayList<>(List.of(mainVtl.getIdentifier(),
                partialHtml.getIdentifier(), vmFile.getIdentifier(), languageVtl.getIdentifier(),
                convertedVtl.getIdentifier(), migratedVtl.getIdentifier(), apiVtl.getIdentifier(),
                dotAsset.getIdentifier(), binaryContent.getIdentifier()));
        fileContainerFiles.forEach(c -> contentlets.add(c.getIdentifier()));
        final List<String> fields = List.of(widgetCode.id(), widgetPreExecute.id(), customField.id(),
                brokenCustomField.id(), constantField.id());
        final List<String> actionClasses = List.of(scriptStep.getId(), emailStep.getId(),
                setValueStep.getId(), aiPromptStep.getId());

        return Map.of(
                "template_version_info", rows("template_version_info", "identifier", templates),
                "template", rows("template", "identifier", templates),
                "container_version_info", rows("container_version_info", "identifier",
                        List.of(container.getIdentifier())),
                "dot_containers", rows("dot_containers", "identifier", List.of(container.getIdentifier())),
                "container_structures", rows("container_structures", "container_id",
                        List.of(container.getIdentifier())),
                "contentlet_version_info", rows("contentlet_version_info", "identifier", contentlets),
                "contentlet", rows("contentlet", "identifier", contentlets),
                "field", rows("field", "inode", fields),
                "workflow_action_class_pars", rows("workflow_action_class_pars",
                        "workflow_action_class_id", actionClasses));
    }

    private static List<Map<String, Object>> rows(final String table, final String column,
            final List<String> ids) throws Exception {
        final String placeholders = ids.stream().map(id -> "?").collect(Collectors.joining(","));
        final DotConnect dotConnect = new DotConnect().setSQL(
                "select * from " + table + " where " + column + " in (" + placeholders + ") order by 1, 2");
        ids.forEach(dotConnect::addParam);
        return dotConnect.loadObjectResults();
    }

    private static void quietly(final ThrowingRunnable action) {
        try {
            action.run();
        } catch (final Exception e) {
            Logger.warn(VtlAuditServiceTest.class, "Cleanup step failed: " + e.getMessage());
        }
    }

    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Exception;
    }
}
