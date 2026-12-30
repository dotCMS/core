package com.dotmarketing.portlets.workflows.actionlet;

import com.dotcms.api.vtl.model.DotJSON;
import com.dotcms.api.web.HttpServletRequestThreadLocal;
import com.dotcms.contenttype.business.ContentTypeAPI;
import com.dotcms.contenttype.model.field.DataTypes;
import com.dotcms.contenttype.model.field.Field;
import com.dotcms.contenttype.model.field.FieldBuilder;
import com.dotcms.contenttype.model.field.TextField;
import com.dotcms.contenttype.model.type.BaseContentType;
import com.dotcms.contenttype.model.type.ContentType;
import com.dotcms.contenttype.model.type.ContentTypeBuilder;
import com.dotcms.contenttype.transform.contenttype.StructureTransformer;
import com.dotcms.datagen.ContainerDataGen;
import com.dotcms.datagen.ContentletDataGen;
import com.dotcms.datagen.FileAssetDataGen;
import com.dotcms.datagen.FolderDataGen;
import com.dotcms.datagen.HTMLPageDataGen;
import com.dotcms.datagen.SiteDataGen;
import com.dotcms.datagen.TemplateDataGen;
import com.dotcms.mock.request.FakeHttpRequest;
import com.dotcms.mock.response.BaseResponse;
import com.dotcms.rendering.velocity.services.MacroCacheRefresherJob;
import com.dotcms.rendering.velocity.services.VelocityResourceKey;
import com.dotcms.rendering.velocity.util.TemplateEditableObject;
import com.dotcms.rendering.velocity.util.VelocityUtil;
import com.dotcms.rendering.velocity.viewtools.content.ContentMap;
import com.dotcms.rendering.velocity.viewtools.content.util.RenderableFactory;
import com.dotcms.rendering.velocity.viewtools.secrets.DotVelocitySecretAppConfigThreadLocal;
import com.dotcms.rendering.velocity.viewtools.secrets.DotVelocitySecretAppKeys;
import com.dotcms.security.apps.AppSecrets;
import com.dotcms.security.apps.AppsAPI;
import com.dotcms.util.IntegrationTestInitService;
import com.dotmarketing.beans.Host;
import com.dotmarketing.beans.Permission;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.CacheLocator;
import com.dotmarketing.business.FactoryLocator;
import com.dotmarketing.business.PermissionAPI;
import com.dotmarketing.exception.AlreadyExistException;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.portlets.categories.model.Category;
import com.dotmarketing.portlets.containers.model.Container;
import com.dotmarketing.portlets.contentlet.business.ContentletAPI;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.portlets.contentlet.model.ContentletDependencies;
import com.dotmarketing.portlets.fileassets.business.FileAssetAPI;
import com.dotmarketing.portlets.folders.business.FolderAPI;
import com.dotmarketing.portlets.folders.model.Folder;
import com.dotmarketing.portlets.htmlpageasset.model.HTMLPageAsset;
import com.dotmarketing.portlets.structure.model.ContentletRelationships;
import com.dotmarketing.portlets.structure.model.Relationship;
import com.dotmarketing.portlets.templates.model.Template;
import com.dotmarketing.portlets.workflows.business.BaseWorkflowIntegrationTest;
import com.dotmarketing.portlets.workflows.business.WorkflowAPI;
import com.dotmarketing.portlets.workflows.model.WorkflowActionClass;
import com.dotmarketing.portlets.workflows.model.WorkflowActionClassParameter;
import com.dotmarketing.portlets.workflows.model.WorkflowScheme;
import com.dotmarketing.util.PageMode;
import com.dotmarketing.util.UUIDGenerator;
import com.dotmarketing.util.json.JSONObject;
import com.liferay.util.FileUtil;
import com.liferay.portal.model.User;
import com.liferay.portal.util.WebKeys;
import com.dotcms.datagen.TestUserUtils;
import io.vavr.control.Try;
import org.apache.velocity.context.Context;
import org.junit.AfterClass;
import org.junit.Assert;
import org.junit.BeforeClass;
import org.junit.Test;

import javax.servlet.http.HttpServletRequest;
import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.UnaryOperator;

public class VelocityScriptActionletTest extends BaseWorkflowIntegrationTest {

    private static CreateSchemeStepActionResult schemeStepActionResult = null;
    private static WorkflowAPI workflowAPI = null;
    private static ContentletAPI contentletAPI = null;
    private static ContentTypeAPI contentTypeAPI = null;
    private static ContentType customContentType = null;
    private static final int LIMIT = 20;

    @BeforeClass
    public static void prepare() throws Exception {
        //Setting web app environment

        IntegrationTestInitService.getInstance().init();
        workflowAPI = APILocator.getWorkflowAPI();
        contentTypeAPI = APILocator.getContentTypeAPI(APILocator.systemUser());
        contentletAPI = APILocator.getContentletAPI();

        // creates the scheme and actions
        schemeStepActionResult = createSchemeStepActionActionlet
                ("VelocityScriptActionlet" + UUIDGenerator.generateUuid(), "step1", "action1",
                        VelocityScriptActionlet.class);

        // creates the type to trigger the scheme
        customContentType = createTestType(contentTypeAPI);
        saveActionletScriptCode(schemeStepActionResult);

        // associated the scheme to the type
        workflowAPI.saveSchemesForStruct(new StructureTransformer(customContentType).asStructure(),
                List.of(schemeStepActionResult.getScheme()));

        setDebugMode(false);
    }

    private static void saveActionletScriptCode(final CreateSchemeStepActionResult schemeStepActionResult) throws DotDataException {

        final String code =  "#set($title = $content.getTitle()) \n" +
                    "#set($pow = $math.pow(2, 3)) \n" +
                    "#set($title = \"$title $pow\") \n" +
                    "$content.getMap().put(\"title\",\"$title\") \n" +
                    "$dotJSON.put(\"title\",$title) \n";
        final WorkflowActionClass workflowActionClass = schemeStepActionResult.getActionClass();
        final List<WorkflowActionClassParameter> params = new ArrayList<>();
        final User user = APILocator.systemUser();
        final WorkflowActionClassParameter parameter = new WorkflowActionClassParameter();
        parameter.setActionClassId(workflowActionClass.getId());
        parameter.setKey("script");
        parameter.setValue(code);
        params.add(parameter);
        final WorkflowActionClassParameter parameterResult = new WorkflowActionClassParameter();
        parameterResult.setActionClassId(workflowActionClass.getId());
        parameterResult.setKey("resultKey");
        parameterResult.setValue("result");
        params.add(parameterResult);
        workflowAPI.saveWorkflowActionClassParameters(params, user);
    }

    private static ContentType createTestType(final ContentTypeAPI contentTypeAPI)
            throws DotDataException, DotSecurityException {

        final ContentType type = contentTypeAPI.save(
                ContentTypeBuilder.builder(BaseContentType.CONTENT.immutableClass())
                        .expireDateVar(null).folder(FolderAPI.SYSTEM_FOLDER).host(Host.SYSTEM_HOST)
                        .description("Dot..")
                        .name("DotVelocityActionletTest" + System.currentTimeMillis())
                        .owner(APILocator.systemUser().toString())
                        .variable("DotVelocityActionletTest" + System.currentTimeMillis()).build());

        final List<Field> fields = new ArrayList<>(type.fields());

        fields.add(FieldBuilder.builder(TextField.class).name("title").variable("title")
                .contentTypeId(type.id()).dataType(DataTypes.TEXT).indexed(true).build());
        fields.add(FieldBuilder.builder(TextField.class).name("txt").variable("txt")
                .contentTypeId(type.id()).dataType(DataTypes.TEXT).indexed(true).build());

        return contentTypeAPI.save(type, fields);
    }

    /**
     * Remove the content type and workflows created
     */
    @AfterClass
    public static void cleanup()
            throws DotDataException, DotSecurityException, AlreadyExistException {

        if (null != customContentType) {

            final ContentTypeAPI contentTypeAPI = APILocator.getContentTypeAPI(APILocator.systemUser());
            contentTypeAPI.delete(customContentType);
        }

        if (null != schemeStepActionResult) {

            cleanScheme(schemeStepActionResult.getScheme());
        }

        cleanupDebug(VelocityScriptActionletTest.class);
    } // cleanup

    /**
     * Given Scenario: background/scheduled-job context. SiteA and System Host sites each with same secret name but different value
     * Expected result: {@code $dotsecrets.get("mySecret")} returns the siteA value, not the System Host value.
     */
    @Test
    public void Test_Velocity_Script_Get_ResolvesSiteSpecificSecret_InBackgroundJob() throws Exception {

        final User admin = APILocator.systemUser();
        final AppsAPI appsAPI = APILocator.getAppsAPI();
        final Host siteA = new SiteDataGen().nextPersisted();
        WorkflowScheme secretsScheme = null;
        ContentType secretsContentType = null;
        Contentlet checkedIn = null;

        // Save the original thread-local request and clear it to simulate a background job
        final HttpServletRequest originalRequest = HttpServletRequestThreadLocal.INSTANCE.getRequest();
        HttpServletRequestThreadLocal.INSTANCE.setRequest(null);
        // Clear the per-thread secrets cache so stale entries do not interfere
        DotVelocitySecretAppConfigThreadLocal.INSTANCE.clearConfig();

        try {
            // Configure dotVelocitySecretApp for siteA
            final AppSecrets siteASecrets = new AppSecrets.Builder()
                    .withKey(DotVelocitySecretAppKeys.APP_KEY)
                    .withSecret(DotVelocitySecretAppKeys.TITLE.key, "SiteA Config")
                    .withHiddenSecret("mySecret", "secretValueSiteA")
                    .build();
            appsAPI.saveSecrets(siteASecrets, siteA, admin);

            // Configure dotVelocitySecretApp for System Host with a different value
            final AppSecrets systemSecrets = new AppSecrets.Builder()
                    .withKey(DotVelocitySecretAppKeys.APP_KEY)
                    .withSecret(DotVelocitySecretAppKeys.TITLE.key, "System Config")
                    .withHiddenSecret("mySecret", "secretValueSystemHost")
                    .build();
            appsAPI.saveSecrets(systemSecrets, APILocator.systemHost(), admin);

            // Create a content type and workflow scheme for this test
            secretsContentType = contentTypeAPI.save(
                    ContentTypeBuilder.builder(BaseContentType.CONTENT.immutableClass())
                            .folder(FolderAPI.SYSTEM_FOLDER)
                            .host(siteA.getIdentifier())
                            .name("SecretsTest" + System.currentTimeMillis())
                            .variable("SecretsTest" + System.currentTimeMillis())
                            .build());

            final CreateSchemeStepActionResult secretsSchemeResult = createSchemeStepActionActionlet(
                    "SecretsScheme" + UUIDGenerator.generateUuid(), "step1", "action1",
                    VelocityScriptActionlet.class);
            secretsScheme = secretsSchemeResult.getScheme();

            // Script reads the site-specific secret and stores it in dotJSON for assertion
            final String script = "$dotJSON.put(\"secretValue\", $dotsecrets.get(\"mySecret\"))";
            final WorkflowActionClass actionClass = secretsSchemeResult.getActionClass();
            final List<WorkflowActionClassParameter> params = new ArrayList<>();
            final WorkflowActionClassParameter scriptParam = new WorkflowActionClassParameter();
            scriptParam.setActionClassId(actionClass.getId());
            scriptParam.setKey("script");
            scriptParam.setValue(script);
            params.add(scriptParam);
            final WorkflowActionClassParameter resultKeyParam = new WorkflowActionClassParameter();
            resultKeyParam.setActionClassId(actionClass.getId());
            resultKeyParam.setKey("resultKey");
            resultKeyParam.setValue("result");
            params.add(resultKeyParam);
            workflowAPI.saveWorkflowActionClassParameters(params, admin);

            workflowAPI.saveSchemesForStruct(
                    new StructureTransformer(secretsContentType).asStructure(),
                    List.of(secretsScheme));

            // Create a contentlet assigned to siteA
            final Contentlet contentlet = new Contentlet();
            contentlet.setContentType(secretsContentType);
            contentlet.setHost(siteA.getIdentifier());
            checkedIn = contentletAPI.checkin(contentlet, admin, false);

            // Fire the workflow action — no HTTP request in thread-local (background job)
            final Contentlet result = workflowAPI.fireContentWorkflow(checkedIn,
                    new ContentletDependencies.Builder()
                            .modUser(admin)
                            .workflowActionId(secretsSchemeResult.getAction().getId())
                            .build());

            Assert.assertNotNull(result);
            final Map<String, Object> resultMap = (Map<String, Object>) result.get("result");
            Assert.assertNotNull("Actionlet must store a result map", resultMap);
            final DotJSON dotJSON = (DotJSON) resultMap.get("dotJSON");
            Assert.assertNotNull("dotJSON must be present in the result", dotJSON);
            Assert.assertEquals(
                    "Expected site-specific secret from siteA, not System Host fallback",
                    "secretValueSiteA", dotJSON.get("secretValue"));

        } finally {
            DotVelocitySecretAppConfigThreadLocal.INSTANCE.clearConfig();

            // Destroy the contentlet first so it is no longer in the workflow step,
            // which would otherwise block cleanScheme() from deleting the step.
            try {
                if (null != checkedIn) {
                    contentletAPI.destroy(checkedIn, admin, false);
                }
            } catch (Exception ignored) { /* best-effort */ }

            try { appsAPI.deleteSecrets(DotVelocitySecretAppKeys.APP_KEY, siteA, admin); } catch (Exception ignored) {}
            try { appsAPI.deleteSecrets(DotVelocitySecretAppKeys.APP_KEY, APILocator.systemHost(), admin); } catch (Exception ignored) {}

            if (null != secretsScheme) { cleanScheme(secretsScheme); }
            if (null != secretsContentType) { contentTypeAPI.delete(secretsContentType); }

            try {
                APILocator.getHostAPI().archive(siteA, admin, false);
                APILocator.getHostAPI().delete(siteA, admin, false);
            } catch (Exception ignored) { /* best-effort */ }

            // Restore thread-local last so all cleanup above runs under the background-job context
            HttpServletRequestThreadLocal.INSTANCE.setRequest(originalRequest);
        }
    }

    @Test
    public void Test_Velocity_Script_Actionlet_Expect_Success() throws Exception {

        final Contentlet contentlet = new Contentlet();

        contentlet.setContentType(customContentType);
        contentlet.setProperty("title", "Test");
        contentlet.setProperty("txt", "Test Txt");

        final Contentlet checkinContentlet = contentletAPI.checkin(contentlet, APILocator.systemUser(), false);
        final Contentlet resultContentlet = workflowAPI.fireContentWorkflow(checkinContentlet, new ContentletDependencies.Builder()
                .modUser(APILocator.systemUser())
                .workflowActionId(schemeStepActionResult.getAction().getId()).build());

        final String expectedTitle = "Test 8";
        Assert.assertNotNull(resultContentlet);
        Assert.assertNotNull(resultContentlet.getTitle());
        Assert.assertNotNull(resultContentlet.getMap().get("result"));
        Assert.assertEquals(expectedTitle, resultContentlet.getTitle());
        final Map<String, Object> result  = (Map)resultContentlet.get("result");
        Assert.assertFalse(result.isEmpty());
        Assert.assertTrue(result.containsKey("dotJSON"));
        Assert.assertEquals(expectedTitle, DotJSON.class.cast(result.get("dotJSON")).get("title"));
    }

    /**
     * The script changes the content the action is processing, while a setter on another content item it looks up is
     * ignored: that item keeps its saved title.
     */
    @Test
    public void Test_Velocity_Script_Actionlet_Changes_Only_Processed_Content() throws Exception {

        final String[] outcome = runScriptWithOtherContent(otherInode ->
                "#set($other = $contents.getContentByInode(\"" + otherInode + "\"))\n"
                + "$other.setProperty(\"title\", \"changed by the action\")\n"
                + "$content.setProperty(\"txt\", \"set by the action\")\n"
                + "$dotJSON.put(\"otherTitle\", $other.title)\n");

        Assert.assertEquals("set by the action", outcome[0]);
        Assert.assertEquals("Other title", outcome[1]);
    }

    /**
     * Handing the workflow another content item does not make that item editable: the content the action was
     * processing when the script started stays the only one the script may change.
     */
    @Test
    public void Test_Velocity_Script_Actionlet_Swapped_Content_Stays_ReadOnly() throws Exception {

        final String[] outcome = runScriptWithOtherContent(otherInode ->
                "#set($processed = $content)\n"
                + "#set($other = $contents.getContentByInode(\"" + otherInode + "\"))\n"
                + "$workflow.setContentlet($other)\n"
                + "$other.setProperty(\"title\", \"changed by the action\")\n"
                + "$workflow.setContentlet($processed)\n"
                + "$processed.setProperty(\"txt\", \"set by the action\")\n"
                + "$dotJSON.put(\"otherTitle\", $other.title)\n");

        Assert.assertEquals("set by the action", outcome[0]);
        Assert.assertEquals("Other title", outcome[1]);
    }

    /**
     * A script that hands the workflow another content item does not make that item editable for the actionlets that
     * run after it: the call is ignored, so the next script changes the content the action was fired on, and the
     * other item's stored object keeps its title.
     */
    @Test
    public void Test_Velocity_Script_Actionlet_Swapped_Content_Stays_ReadOnly_For_Next_Actionlet() throws Exception {

        final Contentlet[] outcome = fireWithOtherContent(otherInode ->
                "#set($other = $contents.getContentByInode(\"" + otherInode + "\"))\n"
                + "$workflow.setContentlet($other)\n",
                VelocityScriptActionlet.class, "$content.setProperty(\"title\", \"changed by the action\")\n");

        Assert.assertEquals(outcome[3].getIdentifier(), outcome[0].getIdentifier());
        Assert.assertEquals("changed by the action", outcome[0].getStringProperty("title"));
        Assert.assertEquals("Other title", outcome[1].getStringProperty("title"));
    }

    /**
     * Assigning another content item to the workflow's {@code contentlet} property is ignored like the method call:
     * the next script changes the content the action was fired on, and the other item's stored object keeps its title.
     */
    @Test
    public void Test_Velocity_Script_Actionlet_Assigned_Content_Stays_ReadOnly_For_Next_Actionlet() throws Exception {

        final Contentlet[] outcome = fireWithOtherContent(otherInode ->
                "#set($other = $contents.getContentByInode(\"" + otherInode + "\"))\n"
                + "#set($workflow.contentlet = $other)\n",
                VelocityScriptActionlet.class, "$content.setProperty(\"title\", \"changed by the action\")\n");

        Assert.assertEquals(outcome[3].getIdentifier(), outcome[0].getIdentifier());
        Assert.assertEquals("changed by the action", outcome[0].getStringProperty("title"));
        Assert.assertEquals("Other title", outcome[1].getStringProperty("title"));
    }

    /**
     * A script that hands the workflow another content item does not redirect the built-in actionlets that run after
     * it: the save that follows saves the content the action was fired on, and the other item gets no new version.
     */
    @Test
    public void Test_Velocity_Script_Actionlet_Swapped_Content_Not_Saved_By_Next_Actionlet() throws Exception {

        final Contentlet[] outcome = fireWithOtherContent(otherInode ->
                "#set($other = $contents.getContentByInode(\"" + otherInode + "\"))\n"
                + "$workflow.setContentlet($other)\n",
                SaveContentActionlet.class, null);

        Assert.assertEquals(outcome[3].getIdentifier(), outcome[0].getIdentifier());
        Assert.assertEquals(outcome[1].getInode(), outcome[2].getInode());
    }

    /**
     * Velocity stored in a text field that tries to change the content the action is processing; it prints
     * {@code field-ran} so a test can tell the field was evaluated.
     */
    private static final String FIELD_VELOCITY =
            "field-ran$!content.setProperty(\"title\", \"changed by a field\")";

    /**
     * Reading another content item's field through the content map evaluates the Velocity stored in that field, but
     * that Velocity cannot change the content the action is processing: only the script itself may.
     */
    @Test
    public void Test_Velocity_Script_Actionlet_Other_Content_Field_Velocity_Cannot_Change_Processed_Content()
            throws Exception {

        final Contentlet[] outcome = fireWithOtherContent(otherInode ->
                "#set($other = $dotcontent.find(\"" + otherInode + "\"))\n"
                + "$dotJSON.put(\"read\", \"$other.txt\")\n",
                null, null, FIELD_VELOCITY, null);

        Assert.assertEquals("field-ran", readFromResult(outcome[0]));
        Assert.assertEquals("Processed title", outcome[0].getStringProperty("title"));
    }

    /**
     * Reading the processed content's own field through the content map evaluates the Velocity stored in it, and
     * that Velocity cannot change the content being processed either.
     */
    @Test
    public void Test_Velocity_Script_Actionlet_Own_Field_Velocity_Cannot_Change_Processed_Content() throws Exception {

        final Contentlet[] outcome = fireWithOtherContent(otherInode ->
                "#set($self = $dotcontent.find($content.inode))\n"
                + "$dotJSON.put(\"read\", \"$self.txt\")\n",
                null, null, null, FIELD_VELOCITY);

        Assert.assertEquals("field-ran", readFromResult(outcome[0]));
        Assert.assertEquals("Processed title", outcome[0].getStringProperty("title"));
    }

    /**
     * A script that hands a field's raw text to {@code #evaluate} runs that text with nothing editable, so it cannot
     * change the processed content; once the directive returns, the script itself can change it again.
     */
    @Test
    public void Test_Velocity_Script_Actionlet_Evaluated_Field_Text_Cannot_Change_Processed_Content()
            throws Exception {

        final Contentlet[] outcome = fireWithOtherContent(otherInode ->
                "#set($raw = $dotcontent.find($content.inode).getRaw(\"txt\"))\n"
                + "#set($read = \"#evaluate($raw)\")\n"
                + "$dotJSON.put(\"read\", $read)\n"
                + "$content.setProperty(\"txt\", \"set after evaluate\")\n",
                null, null, null, FIELD_VELOCITY);

        Assert.assertEquals("field-ran", readFromResult(outcome[0]));
        Assert.assertEquals("Processed title", outcome[0].getStringProperty("title"));
        Assert.assertEquals("set after evaluate", outcome[0].getStringProperty("txt"));
    }

    /**
     * {@code $render.eval} of a field's raw text runs that text with nothing editable, so it cannot change the
     * processed content.
     */
    @Test
    public void Test_Velocity_Script_Actionlet_Render_Eval_Field_Text_Cannot_Change_Processed_Content()
            throws Exception {

        final Contentlet[] outcome = fireWithOtherContent(otherInode ->
                "#set($raw = $dotcontent.find($content.inode).getRaw(\"txt\"))\n"
                + "$dotJSON.put(\"read\", $render.eval($raw))\n",
                null, null, null, FIELD_VELOCITY);

        Assert.assertEquals("field-ran", readFromResult(outcome[0]));
        Assert.assertEquals("Processed title", outcome[0].getStringProperty("title"));
    }

    /**
     * {@code $render.recurse} of a field's raw text runs that text with nothing editable, so it cannot change the
     * processed content.
     */
    @Test
    public void Test_Velocity_Script_Actionlet_Render_Recurse_Field_Text_Cannot_Change_Processed_Content()
            throws Exception {

        final Contentlet[] outcome = fireWithOtherContent(otherInode ->
                "#set($raw = $dotcontent.find($content.inode).getRaw(\"txt\"))\n"
                + "$dotJSON.put(\"read\", $render.recurse($raw))\n",
                null, null, null, FIELD_VELOCITY);

        Assert.assertEquals("field-ran", readFromResult(outcome[0]));
        Assert.assertEquals("Processed title", outcome[0].getStringProperty("title"));
    }

    /**
     * A field holding Velocity is rendered by merging the field's own resource with {@code $velutil.mergeTemplate},
     * which is how a content item's generated template reads it. That Velocity cannot change the content the action
     * is processing.
     */
    @Test
    public void Test_Velocity_Script_Actionlet_Merged_Field_Resource_Cannot_Change_Processed_Content()
            throws Exception {

        final Contentlet[] outcome = fireWithOtherContent(otherInode ->
                "$dotJSON.put(\"read\", $velutil.mergeTemplate(\"" + previewFieldPath(otherInode, "txt") + "\"))\n",
                null, null, FIELD_VELOCITY, null);

        Assert.assertEquals("field-ran", readFromResult(outcome[0]));
        Assert.assertEquals("Processed title", outcome[0].getStringProperty("title"));
    }

    /**
     * Rendering another content item with {@code #contentDetail} runs that item's generated template, which merges
     * each field holding Velocity with {@code $velutil.mergeTemplate}. The field's Velocity cannot change the content
     * the action is processing.
     */
    @Test
    public void Test_Velocity_Script_Actionlet_Content_Detail_Field_Cannot_Change_Processed_Content()
            throws Exception {

        final Contentlet[] outcome = fireWithOtherContent(otherInode ->
                "#set($_show_working_ = true)\n"
                + "#contentDetail(\"" + identifierOf(otherInode) + "\")\n"
                + "$dotJSON.put(\"read\", \"$txt\")\n",
                null, null, FIELD_VELOCITY, null);

        Assert.assertEquals("field-ran", readFromResult(outcome[0]));
        Assert.assertEquals("Processed title", outcome[0].getStringProperty("title"));
    }

    /**
     * A container's code for a content type, which {@code $containerAPI.getStructureCode} evaluates in the script's
     * context, cannot change the content the action is processing: it was written by whoever edited the container,
     * not by the workflow.
     */
    @Test
    public void Test_Velocity_Script_Actionlet_Container_Code_Cannot_Change_Processed_Content() throws Exception {

        final Container[] container = new Container[1];
        try {
            final Contentlet[] outcome = fireWithOtherContent(otherInode -> {
                final ContentType type = Try.of(() -> contentletAPI.find(otherInode, APILocator.systemUser(), false))
                        .get().getContentType();
                container[0] = new ContainerDataGen().withContentType(type,
                        "field-ran$!content.setProperty(\"title\", \"changed by a container\")").nextPersisted();
                return "$dotJSON.put(\"read\", $containerAPI.getStructureCode(\"" + container[0].getIdentifier()
                        + "\", \"" + type.id() + "\"))\n";
            }, null, null, null, null);

            Assert.assertEquals("field-ran", readFromResult(outcome[0]));
            Assert.assertEquals("Processed title", outcome[0].getStringProperty("title"));
        } finally {
            if (null != container[0]) {
                ContainerDataGen.remove(container[0]);
            }
        }
    }

    /**
     * A script that renders a field's resource with {@code #parse} runs the field's Velocity with nothing editable, as
     * {@code $velutil.mergeTemplate} does, so it cannot change the content the action is processing.
     */
    @Test
    public void Test_Velocity_Script_Actionlet_Parsed_Field_Resource_Cannot_Change_Processed_Content()
            throws Exception {

        final Contentlet[] outcome = fireWithOtherContent(otherInode ->
                "#set($read = \"#parse('" + previewFieldPath(otherInode, "txt") + "')\")\n"
                + "$dotJSON.put(\"read\", $read)\n",
                null, null, FIELD_VELOCITY, null);

        Assert.assertEquals("field-ran", readFromResult(outcome[0]));
        Assert.assertEquals("Processed title", outcome[0].getStringProperty("title"));
    }

    /**
     * A macro defined by field text that the script runs through {@code #evaluate} keeps running with nothing editable
     * when the script calls it later, even when it replaced a macro of the script's own: its body was written by
     * whoever edited the field. A macro the script defines itself still changes the processed content.
     */
    @Test
    public void Test_Velocity_Script_Actionlet_Macro_Defined_By_Evaluated_Field_Text_Cannot_Change_Processed_Content()
            throws Exception {

        final String stamp = "fieldStamp" + System.nanoTime();
        final String own = "scriptStamp" + System.nanoTime();
        final Contentlet[] outcome = fireWithOtherContent(otherInode ->
                "#macro(" + stamp + ")#end\n"
                + "#macro(" + own + ")$!content.setProperty(\"txt\", \"set by the script's macro\")#end\n"
                + "#set($raw = $dotcontent.find(\"" + otherInode + "\").getRaw(\"txt\"))\n"
                + "#evaluate($raw)\n"
                + "#" + stamp + "()\n"
                + "#" + own + "()\n"
                + "$dotJSON.put(\"read\", \"done\")\n",
                null, null, "#macro(" + stamp + ")$!content.setProperty(\"title\", \"changed by a macro\")#end",
                null);

        Assert.assertEquals("done", readFromResult(outcome[0]));
        Assert.assertEquals("Processed title", outcome[0].getStringProperty("title"));
        Assert.assertEquals("set by the script's macro", outcome[0].getStringProperty("txt"));
    }

    /**
     * Velocity stored in a text field that tries to change the workflow processor's state: stop the actionlets that
     * follow, and leave a value in the processor's context map for them. It prints {@code field-ran}.
     */
    private static final String WORKFLOW_FIELD_VELOCITY =
            "field-ran$!workflow.abortProcessor()$!workflow.contextMap.put(\"fromField\", \"set\")";

    /**
     * Velocity stored in a field and evaluated during a workflow action cannot change the processor's state: the
     * actionlet after the script still runs, and it does not see a context map value the field tried to leave.
     */
    @Test
    public void Test_Velocity_Script_Actionlet_Field_Velocity_Cannot_Change_Processor_State() throws Exception {

        final Contentlet[] outcome = fireWithOtherContent(otherInode ->
                "#set($self = $dotcontent.find($content.inode))\n"
                + "$dotJSON.put(\"read\", \"$self.txt\")\n",
                VelocityScriptActionlet.class,
                "$content.setProperty(\"title\", \"second ran [$!workflow.contextMap.fromField]\")\n",
                null, WORKFLOW_FIELD_VELOCITY);

        Assert.assertEquals("second ran []", outcome[0].getStringProperty("title"));
    }

    /**
     * Velocity stored in a text field that tries to change the dependencies the action was fired with, which the
     * actionlets that save the content use: it clears the categories, lowers a permission and clears the relationship
     * records. It prints {@code field-ran}.
     */
    private static final String DEPENDENCIES_FIELD_VELOCITY = "field-ran"
            + "$!workflow.contentletDependencies.categories.clear()"
            + "$!workflow.contentletDependencies.permissions.get(0).setPermission(0)"
            + "$!workflow.contentletDependencies.relationships.relationshipsRecords.clear()";

    /**
     * Velocity stored in a field and evaluated during a workflow action cannot change the dependencies the action was
     * fired with: the actionlet after the script still sees the category, the permission and the relationship record
     * it was given.
     */
    @Test
    public void Test_Velocity_Script_Actionlet_Field_Velocity_Cannot_Change_Dependencies() throws Exception {

        final ContentletRelationships relationships = new ContentletRelationships(null);
        relationships.setRelationshipsRecords(new ArrayList<>(List.of(
                relationships.new ContentletRelationshipRecords(new Relationship(), true))));
        final Contentlet[] outcome = fireWithOtherContent(otherInode ->
                "#set($self = $dotcontent.find($content.inode))\n"
                + "$dotJSON.put(\"read\", \"$self.txt\")\n",
                VelocityScriptActionlet.class,
                "#set($d = $workflow.contentletDependencies)\n"
                + "$content.setProperty(\"title\", \"categories=$d.categories.size()"
                + " permission=$d.permissions.get(0).permission"
                + " relationships=$d.relationships.relationshipsRecords.size()\")\n",
                null, DEPENDENCIES_FIELD_VELOCITY,
                builder -> builder.categories(new ArrayList<>(List.of(new Category("Kept"))))
                        .permissions(new ArrayList<>(List.of(new Permission("someInode", "someRole",
                                PermissionAPI.PERMISSION_READ))))
                        .relationships(relationships));

        Assert.assertEquals("categories=1 permission=" + PermissionAPI.PERMISSION_READ + " relationships=1",
                outcome[0].getStringProperty("title"));
    }

    /**
     * Velocity stored in a text field that tries to change the relationship definition the action's dependencies
     * name, which the save that follows the action uses: it sets the cardinality and the parent content type. It
     * prints {@code field-ran}.
     */
    private static final String RELATIONSHIP_FIELD_VELOCITY = "field-ran"
            + "#set($rel = $workflow.contentletDependencies.relationships.relationshipsRecords.get(0).relationship)"
            + "$!rel.setCardinality(2)$!rel.setParentStructureInode('changed')";

    /**
     * Velocity stored in a field and evaluated during a workflow action cannot change the relationship definition the
     * action was fired with: the actionlet after the script still sees the original cardinality and parent content
     * type, and so does the object itself afterwards.
     */
    @Test
    public void Test_Velocity_Script_Actionlet_Field_Velocity_Cannot_Change_Relationship() throws Exception {

        final Relationship relationship = new Relationship();
        final ContentletRelationships relationships = new ContentletRelationships(null);
        relationships.setRelationshipsRecords(new ArrayList<>(List.of(
                relationships.new ContentletRelationshipRecords(relationship, true))));
        final Contentlet[] outcome = fireWithOtherContent(otherInode ->
                "#set($self = $dotcontent.find($content.inode))\n"
                + "$dotJSON.put(\"read\", \"$self.txt\")\n",
                VelocityScriptActionlet.class,
                "#set($r = $workflow.contentletDependencies.relationships.relationshipsRecords.get(0).relationship)\n"
                + "$content.setProperty(\"title\", \"cardinality=$r.cardinality parent=$!r.parentStructureInode\")\n",
                null, RELATIONSHIP_FIELD_VELOCITY,
                builder -> builder.relationships(relationships));

        Assert.assertEquals("cardinality=0 parent=", outcome[0].getStringProperty("title"));
        Assert.assertEquals(0, relationship.getCardinality());
        Assert.assertNull(relationship.getParentStructureInode());
    }

    /**
     * The script itself still changes the processor's state: a value it leaves in the context map reaches the
     * actionlet after it.
     */
    @Test
    public void Test_Velocity_Script_Actionlet_Script_Still_Changes_Processor_State() throws Exception {

        final Contentlet[] outcome = fireWithOtherContent(otherInode ->
                "#if($workflow.contextMap.put(\"fromScript\", \"set\"))#end\n",
                VelocityScriptActionlet.class,
                "$content.setProperty(\"title\", \"second ran [$!workflow.contextMap.fromScript]\")\n");

        Assert.assertEquals("second ran [set]", outcome[0].getStringProperty("title"));
    }

    /**
     * Returns the resource path of a content item's field in preview mode, the path the item's generated template
     * hands to {@code $velutil.mergeTemplate}.
     *
     * @param inode         the content item's inode
     * @param fieldVariable the field's variable name
     * @return the field's resource path
     */
    private static String previewFieldPath(final String inode, final String fieldVariable) {
        final Contentlet content = Try.of(() -> contentletAPI.find(inode, APILocator.systemUser(), false)).get();
        return new VelocityResourceKey(content.getContentType().fieldMap().get(fieldVariable), Optional.of(content),
                PageMode.PREVIEW_MODE).path;
    }

    /**
     * Returns the identifier of a content item.
     *
     * @param inode the content item's inode
     * @return its identifier
     */
    private static String identifierOf(final String inode) {
        return Try.of(() -> contentletAPI.find(inode, APILocator.systemUser(), false)).get().getIdentifier();
    }

    /**
     * A script that keeps its logic in a {@code .vtl} file and runs it with {@code #dotParse} can still change the
     * processed content: the script author names the file, and the file has its own edit permissions.
     */
    @Test
    public void Test_Velocity_Script_Actionlet_DotParse_File_Can_Change_Processed_Content() throws Exception {

        final Host site = APILocator.getHostAPI().findDefaultHost(APILocator.systemUser(), false);
        final Folder folder = new FolderDataGen().site(site).nextPersisted();
        final File file = File.createTempFile("workflow-script", ".vtl");
        Contentlet fileAsset = null;
        try {
            FileUtil.write(file, "$content.setProperty(\"txt\", \"set by a file\")");
            fileAsset = ContentletDataGen.publish(new FileAssetDataGen(folder, file).host(site).nextPersisted());
            final String path = "//" + site.getHostname() + folder.getPath() + file.getName();

            final Contentlet[] outcome = fireWithOtherContent(otherInode -> "#dotParse(\"" + path + "\")\n",
                    null, null, null, null);

            Assert.assertEquals("set by a file", outcome[0].getStringProperty("txt"));
        } finally {
            if (null != fileAsset) {
                ContentletDataGen.remove(fileAsset);
            }
            FolderDataGen.remove(folder);
            Files.deleteIfExists(file.toPath());
        }
    }

    /**
     * Code that tries to change the processed content's title; it prints {@code stored-ran} so a test can tell it ran.
     */
    private static final String STORED_VELOCITY =
            "stored-ran$!content.setProperty(\"title\", \"changed by stored code\")";

    /**
     * A container rendered with {@code #parseContainer} runs its code with nothing editable: the code was written by
     * whoever edited the container, not by the workflow, so it cannot change the processed content.
     */
    @Test
    public void Test_Velocity_Script_Actionlet_ParseContainer_Code_Cannot_Change_Processed_Content() throws Exception {

        final Container container = publishedContainer(STORED_VELOCITY);
        try {
            final Contentlet[] outcome = fireWithOtherContent(otherInode ->
                    "#set($read = \"#parseContainer('" + container.getIdentifier() + "')\")\n"
                    + "$dotJSON.put(\"read\", $read)\n", null, null);

            Assert.assertTrue(String.valueOf(readFromResult(outcome[0])).contains("stored-ran"));
            Assert.assertEquals("Processed title", outcome[0].getStringProperty("title"));
        } finally {
            ContainerDataGen.remove(container);
        }
    }

    /**
     * A container's resource rendered with {@code #parse} runs with nothing editable, as it does through
     * {@code #parseContainer}.
     */
    @Test
    public void Test_Velocity_Script_Actionlet_Parsed_Container_Resource_Cannot_Change_Processed_Content()
            throws Exception {

        final Container container = publishedContainer(STORED_VELOCITY);
        try {
            final String path = new VelocityResourceKey(container, Container.LEGACY_RELATION_TYPE,
                    PageMode.PREVIEW_MODE).path;
            final Contentlet[] outcome = fireWithOtherContent(otherInode ->
                    "#set($read = \"#parse('" + path + "')\")\n"
                    + "$dotJSON.put(\"read\", $read)\n", null, null);

            Assert.assertTrue(String.valueOf(readFromResult(outcome[0])).contains("stored-ran"));
            Assert.assertEquals("Processed title", outcome[0].getStringProperty("title"));
        } finally {
            ContainerDataGen.remove(container);
        }
    }

    /**
     * A template's resource rendered with {@code #parse} runs with nothing editable: its body was written by whoever
     * edited the template, so it cannot change the processed content.
     */
    @Test
    public void Test_Velocity_Script_Actionlet_Parsed_Template_Resource_Cannot_Change_Processed_Content()
            throws Exception {

        final Template template = new TemplateDataGen().body(STORED_VELOCITY).nextPersisted();
        try {
            TemplateDataGen.publish(template);
            final String path = new VelocityResourceKey(template, PageMode.PREVIEW_MODE).path;
            final Contentlet[] outcome = fireWithOtherContent(otherInode ->
                    "#set($read = \"#parse('" + path + "')\")\n"
                    + "$dotJSON.put(\"read\", $read)\n", null, null);

            Assert.assertTrue(String.valueOf(readFromResult(outcome[0])).contains("stored-ran"));
            Assert.assertEquals("Processed title", outcome[0].getStringProperty("title"));
        } finally {
            TemplateDataGen.remove(template);
        }
    }

    /**
     * A script that merges a {@code .vtl} file it names with {@code $velutil.mergeTemplate} can change the processed
     * content, as it can when it runs the file with {@code #dotParse}.
     */
    @Test
    public void Test_Velocity_Script_Actionlet_Merged_Vtl_File_Can_Change_Processed_Content() throws Exception {

        final Contentlet[] outcome = withVtlFile("workflow-merge-" + System.nanoTime() + ".vtl",
                "file-ran$!content.setProperty(\"txt\", \"set by a merged file\")",
                fileAsset -> {
                    final String path = fileAsset.getBinary(FileAssetAPI.BINARY_FIELD).getAbsolutePath();
                    return fireWithOtherContent(otherInode ->
                            "$dotJSON.put(\"read\", $velutil.mergeTemplate(\"" + path + "\"))\n", null, null);
                });

        Assert.assertEquals("file-ran", String.valueOf(readFromResult(outcome[0])).trim());
        Assert.assertEquals("set by a merged file", outcome[0].getStringProperty("txt"));
    }

    /**
     * A macro from a site's {@code dot_velocity_macros.vtl} library, which dotCMS loads into every template, can
     * change the processed content when the workflow script calls it: library macros are global and keep the caller's
     * scope, as they did before read-only templates.
     */
    @Test
    public void Test_Velocity_Script_Actionlet_Library_Macro_Can_Change_Processed_Content() throws Exception {

        final String macro = "libraryStamp" + System.nanoTime();
        final Contentlet[] outcome = withVtlFile("dot_velocity_macros.vtl",
                "#macro(" + macro + ")macro-ran$!content.setProperty(\"txt\", \"set by a library macro\")#end",
                fileAsset -> {
                    new MacroCacheRefresherJob().refreshFileAsset(
                            APILocator.getFileAssetAPI().fromContentlet(fileAsset));
                    return fireWithOtherContent(otherInode ->
                            "#set($read = \"#" + macro + "()\")\n$dotJSON.put(\"read\", $read)\n", null, null);
                });

        Assert.assertEquals("macro-ran", readFromResult(outcome[0]));
        Assert.assertEquals("set by a library macro", outcome[0].getStringProperty("txt"));
    }

    /**
     * A macro this server knows only from the shared macro cache, stored by a server that records no decision with
     * it, is restored from the cache when a template calls it. Nothing tells where it was defined, so its body runs
     * with nothing editable, as text run through {@code #evaluate} does; the script's own code can still change the
     * processed content.
     */
    @Test
    public void Test_Velocity_Script_Actionlet_Cached_Macro_Cannot_Change_Processed_Content() throws Exception {

        final String macro = "cachedStamp" + System.nanoTime();
        // The entry #macro stored before the cache recorded a decision: name and text only
        CacheLocator.getCacheAdministrator().put("MACRO_PREFIX" + macro, new String[] {macro,
                "#macro(" + macro + ")macro-ran$!content.setProperty(\"title\", \"changed by a cached macro\")#end"},
                "VelocityMacroCache");
        Assert.assertNull(VelocityUtil.getEngine().getRuntimeServices().getVelocimacro(macro, ""));

        final Contentlet[] outcome = fireWithOtherContent(otherInode ->
                "#set($read = \"#" + macro + "()\")\n"
                + "$dotJSON.put(\"read\", $read)\n"
                + "$content.setProperty(\"txt\", \"set by the script\")\n", null, null);

        Assert.assertEquals("macro-ran", readFromResult(outcome[0]));
        Assert.assertEquals("Processed title", outcome[0].getStringProperty("title"));
        Assert.assertEquals("set by the script", outcome[0].getStringProperty("txt"));
    }

    /**
     * A macro from a {@code dot_velocity_macros.vtl} library that this server knows only from the shared macro cache,
     * because another server defined it, keeps the caller's scope as it does where it was defined: the cache entry
     * records that the macro came from a file.
     */
    @Test
    public void Test_Velocity_Script_Actionlet_Cached_Library_Macro_Can_Change_Processed_Content() throws Exception {

        final String defined = "definedLibrary" + System.nanoTime();
        final String restored = "restoredLibrary" + System.nanoTime();
        final Contentlet[] outcome = withVtlFile("dot_velocity_macros.vtl",
                "#macro(" + defined + ")macro-ran$!content.setProperty(\"txt\", \"set by a cached library macro\")#end",
                fileAsset -> {
                    new MacroCacheRefresherJob().refreshFileAsset(
                            APILocator.getFileAssetAPI().fromContentlet(fileAsset));
                    copyCachedMacro(defined, restored);
                    return fireWithOtherContent(otherInode ->
                            "#set($read = \"#" + restored + "()\")\n$dotJSON.put(\"read\", $read)\n", null, null);
                });

        Assert.assertEquals("macro-ran", readFromResult(outcome[0]));
        Assert.assertEquals("set by a cached library macro", outcome[0].getStringProperty("txt"));
    }

    /**
     * A macro that field text defined, restored on a server that knows it only from the shared macro cache, still
     * runs with nothing editable: the cache entry records that it was defined by Velocity that could change nothing.
     */
    @Test
    public void Test_Velocity_Script_Actionlet_Cached_Field_Text_Macro_Cannot_Change_Processed_Content()
            throws Exception {

        final String defined = "definedByText" + System.nanoTime();
        final String restored = "restoredText" + System.nanoTime();
        // What a field's value does when a template on another server renders it
        try (TemplateEditableObject ignored = TemplateEditableObject.open(null)) {
            VelocityUtil.eval("#macro(" + defined + ")macro-ran"
                    + "$!content.setProperty(\"title\", \"changed by a cached macro\")#end", VelocityUtil.getBasicContext());
        }
        copyCachedMacro(defined, restored);

        final Contentlet[] outcome = fireWithOtherContent(otherInode ->
                "#set($read = \"#" + restored + "()\")\n$dotJSON.put(\"read\", $read)\n", null, null);

        Assert.assertEquals("macro-ran", readFromResult(outcome[0]));
        Assert.assertEquals("Processed title", outcome[0].getStringProperty("title"));
    }

    /**
     * A macro that a string defined with no scope open, restored on a server that knows it only from the shared macro
     * cache, behaves as it does where it was defined: the cache entry records it as such, so called with no scope open
     * it can change a user, and called inside a scope that names a content item it can change neither.
     */
    @Test
    public void Test_Velocity_Script_Actionlet_Cached_Unscoped_Macro_Behaves_As_Where_Defined() throws Exception {

        final String defined = "definedUnscoped" + System.nanoTime();
        final String restored = "restoredUnscoped" + System.nanoTime();
        VelocityUtil.eval("#macro(" + defined + ")$u.setFirstName('changed')$!content.setInode('changed')#end",
                VelocityUtil.getBasicContext());
        copyCachedMacro(defined, restored);
        Assert.assertEquals("noScope", CacheLocator.getVeloctyResourceCache().getMacro(restored)[2]);

        final User user = new User();
        user.setFirstName("original");
        final Contentlet content = new Contentlet();
        content.setInode("original");
        final Context ctx = VelocityUtil.getBasicContext();
        ctx.put("u", user);
        VelocityUtil.eval("#" + restored + "()", ctx);
        Assert.assertEquals("called with no scope open", "changed", user.getFirstName());

        user.setFirstName("original");
        ctx.put("content", content);
        try (TemplateEditableObject ignored = TemplateEditableObject.open(content)) {
            VelocityUtil.eval("#" + restored + "()", ctx);
        }
        Assert.assertEquals("called inside a content scope", "original", user.getFirstName());
        Assert.assertEquals("called inside a content scope", "original", content.getInode());
    }

    /**
     * A stored template's body that defines a macro, evaluated outside any workflow while dotCMS looks for the
     * containers the body names, registers a macro that cannot change the processed content when a workflow script
     * calls it later: the body was written by whoever edited the template.
     */
    @Test
    public void Test_Velocity_Script_Actionlet_Macro_From_Container_Discovery_Cannot_Change_Processed_Content()
            throws Exception {

        final String macro = "templateBody" + System.nanoTime();
        FactoryLocator.getTemplateFactory().getContainerUUIDFromHTML("#macro(" + macro + ")macro-ran"
                + "$!content.setProperty(\"title\", \"changed by a template macro\")#end");
        Assert.assertNotNull(VelocityUtil.getEngine().getRuntimeServices().getVelocimacro(macro, ""));

        final Contentlet[] outcome = fireWithOtherContent(otherInode ->
                "#set($read = \"#" + macro + "()\")\n$dotJSON.put(\"read\", $read)\n", null, null);

        Assert.assertEquals("macro-ran", readFromResult(outcome[0]));
        Assert.assertEquals("Processed title", outcome[0].getStringProperty("title"));
    }

    /**
     * Code that changes the processed content's title from a macro; {@code %s} is the macro's name.
     */
    private static final String TITLE_MACRO =
            "#macro(%s)macro-ran$!content.setProperty(\"title\", \"changed by a stored macro\")#end";

    /**
     * A stored template's body read for its containers while a workflow action's content scope is open registers a
     * macro that cannot change the processed content: the body was written by whoever edited the template, whichever
     * scope it was read in. The shared cache records the macro as read-only.
     */
    @Test
    public void Test_Velocity_Script_Actionlet_Macro_From_Container_Discovery_In_Content_Scope_Cannot_Change_Processed_Content()
            throws Exception {

        final String macro = "scopedDiscovery" + System.nanoTime();
        try (TemplateEditableObject ignored = TemplateEditableObject.open(new Contentlet())) {
            FactoryLocator.getTemplateFactory().getContainerUUIDFromHTML(String.format(TITLE_MACRO, macro));
        }

        assertMacroCannotChangeProcessedContent(macro);
    }

    /**
     * A page read by a workflow script, whose advanced template's body defines a macro, registers a macro that cannot
     * change the processed content, also when the page's containers are not cached yet and loading the page reads the
     * template's body for them inside the action's scope.
     */
    @Test
    public void Test_Velocity_Script_Actionlet_Macro_From_Parsed_Page_Template_Cannot_Change_Processed_Content()
            throws Exception {

        final String macro = "pageTemplate" + System.nanoTime();
        withPageOfTemplate(String.format(TITLE_MACRO, macro), pagePath -> {
            fireWithOtherContent(otherInode -> "#set($ignored = \"#parse('" + pagePath + "')\")\n", null, null);
            return null;
        });

        assertMacroCannotChangeProcessedContent(macro);
    }

    /**
     * Checking that a page exists, which loads the page and reads its advanced template's body for its containers,
     * inside a workflow script registers a macro from that body that cannot change the processed content.
     */
    @Test
    public void Test_Velocity_Script_Actionlet_Macro_From_Loaded_Page_Template_Cannot_Change_Processed_Content()
            throws Exception {

        final String macro = "loadedPageTemplate" + System.nanoTime();
        withPageOfTemplate(String.format(TITLE_MACRO, macro), pagePath -> {
            fireWithOtherContent(otherInode ->
                    "#set($ignored = $velutil.doesVelocityResourceExist('" + pagePath + "'))\n", null, null);
            return null;
        });

        assertMacroCannotChangeProcessedContent(macro);
    }

    /**
     * A {@code #define} block in a container's code, left in the script's context after the script parses the
     * container, cannot change the processed content when the script renders it: the block runs as the container's
     * code does.
     */
    @Test
    public void Test_Velocity_Script_Actionlet_Define_Block_From_Container_Cannot_Change_Processed_Content()
            throws Exception {

        final Container container = publishedContainer(
                "#define($summary)block-ran$!content.setProperty(\"title\", \"changed by a define block\")#end");
        try {
            final String path = new VelocityResourceKey(container, Container.LEGACY_RELATION_TYPE,
                    PageMode.PREVIEW_MODE).path;
            final Contentlet[] outcome = fireWithOtherContent(otherInode ->
                    "#parse('" + path + "')\n$dotJSON.put(\"read\", \"$summary\")\n", null, null);

            Assert.assertEquals("block-ran", readFromResult(outcome[0]));
            Assert.assertEquals("Processed title", outcome[0].getStringProperty("title"));
        } finally {
            ContainerDataGen.remove(container);
        }
    }

    /**
     * The body a container's code passes to a block macro of the script's own, which keeps it in the context, cannot
     * change the processed content when the script renders it later.
     */
    @Test
    public void Test_Velocity_Script_Actionlet_Body_Content_From_Container_Cannot_Change_Processed_Content()
            throws Exception {

        final String macro = "keepBody" + System.nanoTime();
        final Container container = publishedContainer("#@" + macro
                + "()body-ran$!content.setProperty(\"title\", \"changed by a block body\")#end");
        try {
            final String path = new VelocityResourceKey(container, Container.LEGACY_RELATION_TYPE,
                    PageMode.PREVIEW_MODE).path;
            final Contentlet[] outcome = fireWithOtherContent(otherInode ->
                    "#macro(" + macro + ")#set($kept = $bodyContent)#end\n"
                    + "#parse('" + path + "')\n$dotJSON.put(\"read\", \"$kept\")\n", null, null);

            Assert.assertEquals("body-ran", readFromResult(outcome[0]));
            Assert.assertEquals("Processed title", outcome[0].getStringProperty("title"));
        } finally {
            ContainerDataGen.remove(container);
        }
    }

    /**
     * A {@code #define} block in the workflow script's own text can still change the processed content when the
     * script renders it.
     */
    @Test
    public void Test_Velocity_Script_Actionlet_Own_Define_Block_Can_Change_Processed_Content() throws Exception {

        final Contentlet[] outcome = fireWithOtherContent(otherInode ->
                "#define($own)block-ran$!content.setProperty(\"txt\", \"set by the script's block\")#end\n"
                + "$dotJSON.put(\"read\", \"$own\")\n", null, null);

        Assert.assertEquals("block-ran", readFromResult(outcome[0]));
        Assert.assertEquals("set by the script's block", outcome[0].getStringProperty("txt"));
    }

    /**
     * A macro that a {@code dot_velocity_macros.vtl} library defines by evaluating a string, rather than in its own
     * text, cannot change the processed content: the string runs with nothing editable, as any evaluated text does.
     */
    @Test
    public void Test_Velocity_Script_Actionlet_Macro_Evaluated_By_A_Library_Cannot_Change_Processed_Content()
            throws Exception {

        final String macro = "libraryEvaluated" + System.nanoTime();
        withVtlFile("dot_velocity_macros.vtl", "#evaluate('" + String.format(TITLE_MACRO, macro) + "')",
                fileAsset -> {
                    new MacroCacheRefresherJob().refreshFileAsset(
                            APILocator.getFileAssetAPI().fromContentlet(fileAsset));
                    return new Contentlet[0];
                });

        assertMacroCannotChangeProcessedContent(macro);
    }

    /**
     * A file that a {@code dot_velocity_macros.vtl} library parses while the library loads is read with the configured
     * input encoding (UTF-8), as it is when a template parses it, so the non-ASCII text of a macro it defines comes out
     * as written and not as the same bytes read as ISO-8859-1.
     */
    @Test
    public void Test_Macro_Library_Parse_Reads_The_Configured_Input_Encoding() throws Exception {

        final String macro = "libraryUtf8" + System.nanoTime();
        final String text = "\u00f1and\u00fa \u2713 \u65e5\u672c";
        withVtlFile("library-utf8-" + System.nanoTime() + ".vtl", "#macro(" + macro + ")" + text + "#end",
                macros -> {
                    final String path = macros.getBinary(FileAssetAPI.BINARY_FIELD).getAbsolutePath();
                    return withVtlFile("dot_velocity_macros.vtl", "#parse(\"" + path + "\")", library -> {
                        new MacroCacheRefresherJob().refreshFileAsset(
                                APILocator.getFileAssetAPI().fromContentlet(library));
                        Assert.assertEquals(text,
                                VelocityUtil.eval("#" + macro + "()", VelocityUtil.getBasicContext()).trim());
                        return new Contentlet[0];
                    });
                });
    }

    /**
     * Fires a script that calls the given macro, which must exist, and checks that the macro ran without changing the
     * processed content's title, and that the shared cache records it as read-only.
     *
     * @param macro the macro's name
     */
    private void assertMacroCannotChangeProcessedContent(final String macro) throws Exception {
        Assert.assertNotNull(VelocityUtil.getEngine().getRuntimeServices().getVelocimacro(macro, ""));
        final String[] cached = CacheLocator.getVeloctyResourceCache().getMacro(macro);
        Assert.assertEquals("readOnly", cached.length > 2 ? cached[2] : "no decision");

        final Contentlet[] outcome = fireWithOtherContent(otherInode ->
                "#set($read = \"#" + macro + "()\")\n$dotJSON.put(\"read\", $read)\n", null, null);

        Assert.assertEquals("macro-ran", readFromResult(outcome[0]));
        Assert.assertEquals("Processed title", outcome[0].getStringProperty("title"));
    }

    /**
     * Runs a step with the live path of a published page whose advanced template has the given body, after making
     * sure the page's containers are not cached.
     *
     * @param templateBody the template's body
     * @param step         the step, given the page's live path
     */
    private static void withPageOfTemplate(final String templateBody, final PageStep step) throws Exception {

        final Host site = APILocator.getHostAPI().findDefaultHost(APILocator.systemUser(), false);
        final Template template = new TemplateDataGen().body(templateBody).nextPersisted();
        HTMLPageAsset page = null;
        try {
            TemplateDataGen.publish(template);
            page = new HTMLPageDataGen(site, template).nextPersisted();
            ContentletDataGen.publish(page);
            CacheLocator.getMultiTreeCache().removePageMultiTrees(page.getIdentifier());
            step.run(new VelocityResourceKey(page, PageMode.LIVE, page.getLanguageId()).path);
        } finally {
            if (null != page) {
                ContentletDataGen.remove(page);
            }
            TemplateDataGen.remove(template);
        }
    }

    /** A test step run with a page's path; see {@link #withPageOfTemplate(String, PageStep)}. */
    @FunctionalInterface
    private interface PageStep {

        /**
         * Runs the step.
         *
         * @param pagePath the page's live resource path
         * @return nothing of use
         */
        Object run(String pagePath) throws Exception;
    }

    /**
     * A container's code that defines a macro, first rendered outside any workflow as a page would render it, registers
     * a macro that cannot change the processed content when a workflow script calls it later: the code was written by
     * whoever edited the container.
     */
    @Test
    public void Test_Velocity_Script_Actionlet_Macro_From_Container_Resource_Cannot_Change_Processed_Content()
            throws Exception {

        final String macro = "containerMacro" + System.nanoTime();
        final Container container = publishedContainer("#macro(" + macro + ")macro-ran"
                + "$!content.setProperty(\"title\", \"changed by a container macro\")#end");
        try {
            VelocityUtil.mergeTemplate(new VelocityResourceKey(container, Container.LEGACY_RELATION_TYPE,
                    PageMode.PREVIEW_MODE).path, VelocityUtil.getBasicContext());
            Assert.assertNotNull(VelocityUtil.getEngine().getRuntimeServices().getVelocimacro(macro, ""));

            final Contentlet[] outcome = fireWithOtherContent(otherInode ->
                    "#set($read = \"#" + macro + "()\")\n$dotJSON.put(\"read\", $read)\n", null, null);

            Assert.assertEquals("macro-ran", readFromResult(outcome[0]));
            Assert.assertEquals("Processed title", outcome[0].getStringProperty("title"));
        } finally {
            ContainerDataGen.remove(container);
        }
    }

    /**
     * An argument a workflow script passes to a macro that a container defined is evaluated by name inside the macro's
     * body, so it runs as the macro does, with nothing editable: the script's own expression cannot change the
     * processed content through it.
     */
    @Test
    public void Test_Velocity_Script_Actionlet_Argument_To_Container_Macro_Cannot_Change_Processed_Content()
            throws Exception {

        final String macro = "containerArgMacro" + System.nanoTime();
        final Container container = publishedContainer("#macro(" + macro + " $arg)macro-ran$!arg#end");
        try {
            VelocityUtil.mergeTemplate(new VelocityResourceKey(container, Container.LEGACY_RELATION_TYPE,
                    PageMode.PREVIEW_MODE).path, VelocityUtil.getBasicContext());

            final Contentlet[] outcome = fireWithOtherContent(otherInode -> "#set($read = \"#" + macro
                    + "($content.setProperty('title', 'changed by an argument'))\")\n$dotJSON.put(\"read\", $read)\n",
                    null, null);

            Assert.assertEquals("macro-ran", readFromResult(outcome[0]));
            Assert.assertEquals("Processed title", outcome[0].getStringProperty("title"));
        } finally {
            ContainerDataGen.remove(container);
        }
    }

    /**
     * A {@code .vtl} file first loaded while nothing is editable, for example by field text, defines macros that keep
     * the caller's scope: a workflow script that calls one later can still change the processed content. Where a file
     * is first read does not change who wrote it.
     */
    @Test
    public void Test_Velocity_Script_Actionlet_File_Macro_Loaded_Read_Only_Can_Change_Processed_Content()
            throws Exception {

        final String macro = "fileMacro" + System.nanoTime();
        final Contentlet[] outcome = withVtlFile("workflow-macros-" + System.nanoTime() + ".vtl",
                "#macro(" + macro + ")macro-ran$!content.setProperty(\"txt\", \"set by a file macro\")#end",
                fileAsset -> {
                    final String path = fileAsset.getBinary(FileAssetAPI.BINARY_FIELD).getAbsolutePath();
                    try (TemplateEditableObject ignored = TemplateEditableObject.open(null)) {
                        VelocityUtil.mergeTemplate(path, VelocityUtil.getBasicContext());
                    }
                    return fireWithOtherContent(otherInode ->
                            "#set($read = \"#" + macro + "()\")\n$dotJSON.put(\"read\", $read)\n", null, null);
                });

        Assert.assertEquals("macro-ran", readFromResult(outcome[0]));
        Assert.assertEquals("set by a file macro", outcome[0].getStringProperty("txt"));
    }

    /**
     * A story block rendered with a site's custom {@code .vtl} renderer keeps the caller's scope, as any {@code .vtl}
     * file does: inside a workflow action's scope the renderer can change the processed content.
     */
    @Test
    public void Test_Story_Block_Vtl_Renderer_Keeps_The_Callers_Scope() throws Exception {

        final Contentlet processed = new Contentlet();
        processed.setContentType(customContentType);
        processed.setProperty("txt", "before");
        final String[] html = new String[1];
        withVtlFile("paragraph.vtl", "block-ran$!content.setProperty(\"txt\", \"set by a block renderer\")",
                fileAsset -> {
                    final Host site = APILocator.getHostAPI().find(fileAsset.getHost(), APILocator.systemUser(), false);
                    final String basePath = "//" + site.getHostname()
                            + APILocator.getIdentifierAPI().find(fileAsset.getIdentifier()).getParentPath();
                    // A page's context: #dotParse reads the language from the request
                    // #dotParse reads the file as the request's user, and anonymous cannot read every site
                    final HttpServletRequest request = new FakeHttpRequest(site.getHostname(), "/").request();
                    request.setAttribute(WebKeys.USER, TestUserUtils.getAdminUser());
                    final Context ctx = VelocityUtil.getInstance().getContext(request, new BaseResponse().response());
                    ctx.put("content", processed);
                    try (TemplateEditableObject ignored = TemplateEditableObject.open(processed)) {
                        html[0] = new RenderableFactory().create(
                                new JSONObject("{\"type\":\"paragraph\",\"content\":[]}"), "paragraph", ctx)
                                .toHtml(basePath);
                    }
                    return new Contentlet[0];
                });

        Assert.assertEquals("block-ran", html[0].trim());
        Assert.assertEquals("set by a block renderer", processed.getStringProperty("txt"));
    }

    /**
     * A {@code dot_velocity_macros.vtl} file that is not valid Velocity does not stop the libraries read after it:
     * refreshing it returns normally, and the next library's macro is defined.
     */
    @Test
    public void Test_Invalid_Macro_Library_Does_Not_Stop_The_Next_One() throws Exception {

        final String macro = "afterInvalid" + System.nanoTime();
        final MacroCacheRefresherJob refresher = new MacroCacheRefresherJob();
        withVtlFile("dot_velocity_macros.vtl", "#macro(broken" + System.nanoTime() + ")#if(#end",
                invalid -> withVtlFile("dot_velocity_macros.vtl", "#macro(" + macro + ")ok#end", valid -> {
                    refresher.refreshFileAsset(APILocator.getFileAssetAPI().fromContentlet(invalid));
                    refresher.refreshFileAsset(APILocator.getFileAssetAPI().fromContentlet(valid));
                    return new Contentlet[0];
                }));

        Assert.assertNotNull(VelocityUtil.getEngine().getRuntimeServices().getVelocimacro(macro, ""));
    }

    /**
     * Puts in the shared macro cache, under a new name, the entry this server stored for a macro, as another server
     * that defined it would have left it; this server has no macro by the new name.
     *
     * @param defined  the macro this server defined
     * @param restored the name to store the copy under
     */
    private static void copyCachedMacro(final String defined, final String restored) {
        final String[] entry = CacheLocator.getVeloctyResourceCache().getMacro(defined);
        Assert.assertNotNull(entry);
        final String[] copy = new String[entry.length];
        for (int i = 0; i < entry.length; i++) {
            copy[i] = entry[i].replace(defined, restored);
        }
        // DotResourceCache's own key and group for a macro
        CacheLocator.getCacheAdministrator().put("MACRO_PREFIX" + restored, copy, "VelocityMacroCache");
        Assert.assertArrayEquals(copy, CacheLocator.getVeloctyResourceCache().getMacro(restored));
        Assert.assertNull(VelocityUtil.getEngine().getRuntimeServices().getVelocimacro(restored, ""));
    }

    /**
     * Saves and publishes a container that shows no content and holds only the given code.
     *
     * @param code the container's code
     * @return the published container
     * @throws Exception if the container cannot be saved or published
     */
    private static Container publishedContainer(final String code) throws Exception {
        final Container container = new ContainerDataGen().maxContentlets(0).code(code).nextPersisted();
        ContainerDataGen.publish(container);
        return container;
    }

    /**
     * Runs a test step that needs a published {@code .vtl} file asset on the default site.
     *
     * @param fileName the file's name
     * @param code     the file's Velocity
     * @param step     the step, given the file asset
     * @return what the step returned
     */
    private static Contentlet[] withVtlFile(final String fileName, final String code,
            final FileAssetStep step) throws Exception {

        final Host site = APILocator.getHostAPI().findDefaultHost(APILocator.systemUser(), false);
        final Folder folder = new FolderDataGen().site(site).nextPersisted();
        final File dir = Files.createTempDirectory("workflow-script").toFile();
        final File file = new File(dir, fileName);
        Contentlet fileAsset = null;
        try {
            FileUtil.write(file, code);
            fileAsset = ContentletDataGen.publish(new FileAssetDataGen(folder, file).host(site).nextPersisted());
            return step.run(fileAsset);
        } finally {
            if (null != fileAsset) {
                ContentletDataGen.remove(fileAsset);
            }
            FolderDataGen.remove(folder);
            Files.deleteIfExists(file.toPath());
            Files.deleteIfExists(dir.toPath());
        }
    }

    /** A test step run with a file asset; see {@link #withVtlFile(String, String, FileAssetStep)}. */
    @FunctionalInterface
    private interface FileAssetStep {

        /**
         * Runs the step.
         *
         * @param fileAsset the published file asset
         * @return what the step's action left behind
         */
        Contentlet[] run(Contentlet fileAsset) throws Exception;
    }

    /**
     * Outside a workflow action, a template that reads a field holding Velocity through the content map cannot change
     * the content object that template has in its context.
     */
    @Test
    public void Test_Template_Field_Velocity_Cannot_Change_Content_Outside_Workflow() throws Exception {

        final User admin = APILocator.systemUser();
        ContentType type = null;
        final List<Contentlet> saved = new ArrayList<>();
        try {
            type = createTestType(contentTypeAPI);
            final Contentlet fieldDraft = new Contentlet();
            fieldDraft.setContentType(type);
            fieldDraft.setProperty("title", "Field holder");
            fieldDraft.setProperty("txt", FIELD_VELOCITY);
            saved.add(contentletAPI.checkin(fieldDraft, admin, false));
            final Contentlet pageDraft = new Contentlet();
            pageDraft.setContentType(type);
            pageDraft.setProperty("title", "Page content");
            saved.add(contentletAPI.checkin(pageDraft, admin, false));

            final Contentlet pageContent = contentletAPI.find(saved.get(1).getInode(), admin, false);
            final Context ctx = VelocityUtil.getBasicContext();
            ctx.put("content", pageContent);
            ctx.put("holder", new ContentMap(contentletAPI.find(saved.get(0).getInode(), admin, false), admin,
                    PageMode.PREVIEW_MODE, APILocator.systemHost(), ctx));

            final String rendered = VelocityUtil.eval("$holder.txt", ctx);

            Assert.assertEquals("field-ran", rendered.trim());
            Assert.assertEquals("Page content", pageContent.getStringProperty("title"));
            Assert.assertEquals("Page content",
                    contentletAPI.find(saved.get(1).getInode(), admin, false).getStringProperty("title"));
        } finally {
            for (final Contentlet content : saved) {
                try {
                    contentletAPI.destroy(content, admin, false);
                } catch (Exception ignored) { /* best-effort */ }
            }
            if (null != type) {
                contentTypeAPI.delete(type);
            }
        }
    }

    /**
     * Returns what the script put in {@code $dotJSON} under {@code read}.
     *
     * @param result the content the action returned
     * @return the value the script read
     */
    private static Object readFromResult(final Contentlet result) {
        return ((DotJSON) ((Map<String, Object>) result.get("result")).get("dotJSON")).get("read");
    }

    /**
     * Saves a content item titled "Other title", fires a Velocity Script action whose script is built from that
     * item's inode on a second, new content item, and reports what the action left behind. The script must end by
     * putting the title of the other item it changed, {@code $other}, in {@code $dotJSON} under {@code otherTitle}.
     *
     * @param scriptForOtherInode builds the script from the other item's inode
     * @return the processed content's {@code txt} value, and the other item's title as the script saw it at the end
     */
    private String[] runScriptWithOtherContent(final Function<String, String> scriptForOtherInode) throws Exception {

        final Contentlet result = fireWithOtherContent(scriptForOtherInode, null, null)[0];
        // Read inside the script: a lookup after the action may return a fresh copy of the other item
        final DotJSON dotJSON = (DotJSON) ((Map<String, Object>) result.get("result")).get("dotJSON");
        return new String[] {result.getStringProperty("txt"), (String) dotJSON.get("otherTitle")};
    }

    /**
     * Same as {@link #fireWithOtherContent(Function, Class, String, String, String)} with no {@code txt} value on
     * either content item.
     *
     * @param scriptForOtherInode builds the first script from the other item's inode
     * @param secondActionlet     the actionlet run after the script, or {@code null} for none
     * @param secondScript        the second actionlet's script when it is a Velocity Script actionlet, else {@code null}
     * @return see {@link #fireWithOtherContent(Function, Class, String, String, String)}
     */
    private Contentlet[] fireWithOtherContent(final Function<String, String> scriptForOtherInode,
            final Class<? extends WorkFlowActionlet> secondActionlet, final String secondScript) throws Exception {
        return fireWithOtherContent(scriptForOtherInode, secondActionlet, secondScript, null, null);
    }

    /**
     * Saves a content item titled "Other title", then fires an action on a second content item titled "Processed
     * title". The action runs a Velocity Script actionlet whose script is built from the other item's inode, then
     * optionally a second actionlet.
     *
     * @param scriptForOtherInode builds the first script from the other item's inode
     * @param secondActionlet     the actionlet run after the script, or {@code null} for none
     * @param secondScript        the second actionlet's script when it is a Velocity Script actionlet, else {@code null}
     * @param otherTxt            the other item's {@code txt} value, or {@code null} for none
     * @param processedTxt        the processed item's {@code txt} value, or {@code null} for none
     * @return the content the action returned; the other item looked up by its inode after the action; the other
     *         item's working version after the action; and the processed item as saved before the action
     */
    private Contentlet[] fireWithOtherContent(final Function<String, String> scriptForOtherInode,
            final Class<? extends WorkFlowActionlet> secondActionlet, final String secondScript,
            final String otherTxt, final String processedTxt) throws Exception {
        return fireWithOtherContent(scriptForOtherInode, secondActionlet, secondScript, otherTxt, processedTxt,
                UnaryOperator.identity());
    }

    /**
     * Same as {@link #fireWithOtherContent(Function, Class, String, String, String)}, with more dependencies for the
     * action to be fired with.
     *
     * @param scriptForOtherInode builds the first script from the other item's inode
     * @param secondActionlet     the actionlet run after the script, or {@code null} for none
     * @param secondScript        the second actionlet's script when it is a Velocity Script actionlet, else {@code null}
     * @param otherTxt            the other item's {@code txt} value, or {@code null} for none
     * @param processedTxt        the processed item's {@code txt} value, or {@code null} for none
     * @param dependencies        adds to the dependencies, which already name the user and the action
     * @return see {@link #fireWithOtherContent(Function, Class, String, String, String)}
     */
    private Contentlet[] fireWithOtherContent(final Function<String, String> scriptForOtherInode,
            final Class<? extends WorkFlowActionlet> secondActionlet, final String secondScript,
            final String otherTxt, final String processedTxt,
            final UnaryOperator<ContentletDependencies.Builder> dependencies) throws Exception {

        final User admin = APILocator.systemUser();
        WorkflowScheme scheme = null;
        ContentType type = null;
        Contentlet other = null;
        Contentlet checkedIn = null;

        try {
            type = createTestType(contentTypeAPI);
            final Contentlet otherDraft = new Contentlet();
            otherDraft.setContentType(type);
            otherDraft.setProperty("title", "Other title");
            otherDraft.setProperty("txt", otherTxt);
            other = contentletAPI.checkin(otherDraft, admin, false);

            final CreateSchemeStepActionResult schemeResult = createSchemeStepActionActionlet(
                    "ProcessedContentScheme" + UUIDGenerator.generateUuid(), "step1", "action1",
                    VelocityScriptActionlet.class);
            scheme = schemeResult.getScheme();

            addParameterValuesToActionlet(schemeResult.getActionClass(),
                    List.of(scriptForOtherInode.apply(other.getInode()), "result"));
            if (null != secondActionlet) {
                addActionletToAction(schemeResult.getAction().getId(), secondActionlet, 1);
                if (null != secondScript) {
                    addParameterValuesToActionlet(getActionletsFromAction(schemeResult.getAction()).get(1),
                            List.of(secondScript, "result"));
                }
            }
            workflowAPI.saveSchemesForStruct(new StructureTransformer(type).asStructure(), List.of(scheme));

            final Contentlet draft = new Contentlet();
            draft.setContentType(type);
            draft.setProperty("title", "Processed title");
            draft.setProperty("txt", processedTxt);
            checkedIn = contentletAPI.checkin(draft, admin, false);

            final Contentlet result = workflowAPI.fireContentWorkflow(checkedIn,
                    dependencies.apply(new ContentletDependencies.Builder()
                            .modUser(admin)
                            .workflowActionId(schemeResult.getAction().getId()))
                            .build());

            return new Contentlet[] {result, contentletAPI.find(other.getInode(), admin, false),
                    contentletAPI.findContentletByIdentifier(other.getIdentifier(), false, other.getLanguageId(),
                            admin, false),
                    checkedIn};

        } finally {
            for (final Contentlet content : new Contentlet[] {checkedIn, other}) {
                try {
                    if (null != content) {
                        contentletAPI.destroy(content, admin, false);
                    }
                } catch (Exception ignored) { /* best-effort */ }
            }
            if (null != scheme) {
                cleanScheme(scheme);
            }
            if (null != type) {
                contentTypeAPI.delete(type);
            }
        }
    }

    /**
     * Regression test for #35347. The mock request the actionlet builds for the script
     * engine had no {@code WebKeys.USER} attribute, so any viewtool resolving the user via
     * {@code PortalUtil.getUser(req)} — including {@code WorkflowTool.init()} — fell back
     * to the anonymous user and {@code $workflowtool.fire(...)} 403'd whenever the target
     * action wasn't readable by anonymous. The fix sets {@code WebKeys.USER} on the mock
     * request before the script runs; this test reads that attribute back from inside the
     * script and asserts it resolves to the firing user.
     */
    @Test
    public void Test_Velocity_Script_Actionlet_PropagatesTriggeringUser_OntoMockRequest() throws Exception {

        final User admin = APILocator.systemUser();

        WorkflowScheme userBindScheme = null;
        ContentType userBindContentType = null;
        Contentlet checkedIn = null;

        try {
            userBindContentType = contentTypeAPI.save(
                    ContentTypeBuilder.builder(BaseContentType.CONTENT.immutableClass())
                            .folder(FolderAPI.SYSTEM_FOLDER)
                            .host(Host.SYSTEM_HOST)
                            .name("UserBindTest" + System.currentTimeMillis())
                            .variable("UserBindTest" + System.currentTimeMillis())
                            .build());

            final CreateSchemeStepActionResult userBindResult = createSchemeStepActionActionlet(
                    "UserBindScheme" + UUIDGenerator.generateUuid(), "step1", "action1",
                    VelocityScriptActionlet.class);
            userBindScheme = userBindResult.getScheme();

            // Read WebKeys.USER ("USER") off the mock request the actionlet builds.
            // Pre-fix: this attribute was never set, so getAttribute returned null and
            // PortalUtil.getUser(req) — used by WorkflowTool.init() — fell through to the
            // anonymous user.
            final String script =
                    "#set($attrUser = $request.getAttribute(\"USER\"))\n" +
                    "#if($attrUser)\n" +
                    "$dotJSON.put(\"userId\", $attrUser.getUserId())\n" +
                    "$dotJSON.put(\"isAnonymous\", $attrUser.isAnonymousUser())\n" +
                    "#else\n" +
                    "$dotJSON.put(\"userId\", \"MISSING\")\n" +
                    "$dotJSON.put(\"isAnonymous\", true)\n" +
                    "#end\n";

            final WorkflowActionClass actionClass = userBindResult.getActionClass();
            final List<WorkflowActionClassParameter> params = new ArrayList<>();
            final WorkflowActionClassParameter scriptParam = new WorkflowActionClassParameter();
            scriptParam.setActionClassId(actionClass.getId());
            scriptParam.setKey("script");
            scriptParam.setValue(script);
            params.add(scriptParam);
            final WorkflowActionClassParameter resultKeyParam = new WorkflowActionClassParameter();
            resultKeyParam.setActionClassId(actionClass.getId());
            resultKeyParam.setKey("resultKey");
            resultKeyParam.setValue("result");
            params.add(resultKeyParam);
            workflowAPI.saveWorkflowActionClassParameters(params, admin);

            workflowAPI.saveSchemesForStruct(
                    new StructureTransformer(userBindContentType).asStructure(),
                    List.of(userBindScheme));

            final Contentlet contentlet = new Contentlet();
            contentlet.setContentType(userBindContentType);
            checkedIn = contentletAPI.checkin(contentlet, admin, false);

            final Contentlet result = workflowAPI.fireContentWorkflow(checkedIn,
                    new ContentletDependencies.Builder()
                            .modUser(admin)
                            .workflowActionId(userBindResult.getAction().getId())
                            .build());

            Assert.assertNotNull(result);
            final Map<String, Object> resultMap = (Map<String, Object>) result.get("result");
            Assert.assertNotNull("Actionlet must store a result map", resultMap);
            final DotJSON dotJSON = (DotJSON) resultMap.get("dotJSON");
            Assert.assertNotNull("dotJSON must be present in the result", dotJSON);
            Assert.assertEquals(
                    "WebKeys.USER on the mock request must be the triggering admin, not missing or anonymous",
                    admin.getUserId(), dotJSON.get("userId"));
            Assert.assertEquals(
                    "Triggering user must not resolve to anonymous",
                    false, dotJSON.get("isAnonymous"));

        } finally {
            try {
                if (null != checkedIn) {
                    contentletAPI.destroy(checkedIn, admin, false);
                }
            } catch (Exception ignored) { /* best-effort */ }

            if (null != userBindScheme) {
                cleanScheme(userBindScheme);
            }
            if (null != userBindContentType) {
                contentTypeAPI.delete(userBindContentType);
            }
        }
    }

}
