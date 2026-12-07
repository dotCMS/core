package com.dotmarketing.util;

import com.dotcms.IntegrationTestBase;
import com.dotcms.contenttype.model.field.DataTypes;
import com.dotcms.contenttype.model.field.JSONField;
import com.dotcms.contenttype.model.field.StoryBlockField;
import com.dotcms.contenttype.model.field.TextField;
import com.dotcms.contenttype.model.type.ContentType;
import com.dotcms.datagen.ContentTypeDataGen;
import com.dotcms.datagen.ContentletDataGen;
import com.dotcms.datagen.FieldDataGen;
import com.dotcms.datagen.SiteDataGen;
import com.dotcms.datagen.TemplateDataGen;
import com.dotcms.datagen.TestDataUtils;
import com.dotcms.util.IntegrationTestInitService;
import com.dotmarketing.beans.Host;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.common.db.DotConnect;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.portlets.templates.model.Template;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

/**
 * Maintenance Utilities integration tests.
 *
 * @author victor
 */
public class MaintenanceUtilTest extends IntegrationTestBase {

    private static final List<Contentlet> createdContentlets = new ArrayList<>();
    private static final List<Template> createdTemplates = new ArrayList<>();
    private static final List<ContentType> createdContentTypes = new ArrayList<>();
    private static final List<Host> createdSites = new ArrayList<>();
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @BeforeClass
    public static void prepare() throws Exception {
        IntegrationTestInitService.getInstance().init();
    }

    @AfterClass
    public static void cleanup() {
        createdContentlets.forEach(contentlet -> ContentletDataGen.destroy(contentlet, true));
        createdTemplates.forEach(TemplateDataGen::remove);
        createdContentTypes.forEach(ContentTypeDataGen::remove);
        createdSites.forEach(SiteDataGen::remove);
    }

    /**
     * Method to test: DBSearchAndReplace
     * Given Scenario: Given a Rich Text contentlet with non latin characters, in this case Russian.
     * ExpectedResult: after replacing text for contentlets the non latin character should remain.
     */
    @Test
    public void test_nonLatinCharactersRemainAfter_DBSearchAndReplace() {
        final String bodyWithRussian = "This is some Russian: ижф";
        final Contentlet persisted = TestDataUtils.getRichTextContent(
                true,
                APILocator.getLanguageAPI().getDefaultLanguage().getId(),
                bodyWithRussian);
        Optional<Contentlet> fetched = APILocator.getContentletAPI().findInDb(persisted.getInode());
        assertTrue(fetched.isPresent());
        assertEquals(bodyWithRussian, fetched.get().getStringProperty("body"));

        MaintenanceUtil.DBSearchAndReplace("intelligent", "smart");
        fetched = APILocator.getContentletAPI().findInDb(persisted.getInode());
        assertTrue(fetched.isPresent());
        assertEquals(bodyWithRussian, fetched.get().getStringProperty("body"));
    }

    /**
     * Method to test: DBSearchAndReplace
     * Given Scenario: A contentlet stored as JSON is published with a marker in a text field, then
     * a newer unpublished version is saved, so the live and the working versions are different rows.
     * ExpectedResult: the replace reports no errors and both versions hold the replacement text.
     */
    @Test
    public void test_DBSearchAndReplace_updatesLiveAndWorkingVersionsOfContentStoredAsJson()
            throws Exception {
        final String marker = "qasr" + UUID.randomUUID().toString().replace("-", "");
        final String replacement = marker + "-replaced";
        final Contentlet published = new ContentletDataGen(TestDataUtils.getRichTextLikeContentType().id())
                .languageId(APILocator.getLanguageAPI().getDefaultLanguage().getId())
                .setProperty("title", "Search and replace " + marker)
                .setProperty("body", "<p>" + marker + " live</p>")
                .nextPersistedAndPublish();
        createdContentlets.add(published);

        final Contentlet draft = ContentletDataGen.checkout(published);
        draft.setStringProperty("body", "<p>" + marker + " draft</p>");
        final Contentlet working = ContentletDataGen.checkin(draft);
        assertNotEquals("the draft must be a separate row from the live version",
                published.getInode(), working.getInode());
        assertTrue("the contentlet must be stored as JSON for this scenario",
                UtilMethods.isSet(new DotConnect()
                        .setSQL("SELECT contentlet_as_json FROM contentlet WHERE inode = ?")
                        .addParam(published.getInode())
                        .getString("contentlet_as_json")));

        final boolean hasErrors = MaintenanceUtil.DBSearchAndReplace(marker, replacement);

        assertFalse(hasErrors);
        assertEquals("<p>" + replacement + " live</p>",
                APILocator.getContentletAPI().findInDb(published.getInode()).orElseThrow()
                        .getStringProperty("body"));
        assertEquals("<p>" + replacement + " draft</p>",
                APILocator.getContentletAPI().findInDb(working.getInode()).orElseThrow()
                        .getStringProperty("body"));
    }

    /**
     * Method to test: DBSearchAndReplace
     * Given Scenario: A template is published with a marker in its body, then a newer unpublished
     * version is saved, so the live and the working versions are different rows.
     * ExpectedResult: the replace reports no errors and both versions hold the replacement text.
     */
    @Test
    public void test_DBSearchAndReplace_updatesLiveAndWorkingVersionsOfTemplate() throws Exception {
        final String marker = "qasr" + UUID.randomUUID().toString().replace("-", "");
        final String replacement = marker + "-replaced";
        final Host site = APILocator.getHostAPI().findDefaultHost(APILocator.systemUser(), false);
        final Template published = new TemplateDataGen().site(site)
                .body("<div>" + marker + " live</div>").nextPersisted();
        createdTemplates.add(published);
        TemplateDataGen.publish(published);

        final Template draft = new Template();
        draft.setIdentifier(published.getIdentifier());
        draft.setTitle(published.getTitle());
        draft.setBody("<div>" + marker + " draft</div>");
        final Template working = APILocator.getTemplateAPI()
                .saveTemplate(draft, site, APILocator.systemUser(), false);
        assertNotEquals("the draft must be a separate row from the live version",
                published.getInode(), working.getInode());

        final boolean hasErrors = MaintenanceUtil.DBSearchAndReplace(marker, replacement);

        assertFalse(hasErrors);
        assertEquals("<div>" + replacement + " live</div>", templateBody(published.getInode()));
        assertEquals("<div>" + replacement + " draft</div>", templateBody(working.getInode()));
    }

    /**
     * Method to test: DBSearchAndReplace
     * Given Scenario: A published contentlet whose Story Block holds the search text in a text node, a
     * link href, an image's src and alt, the copy of an embedded content's data, and a node type, and whose
     * JSON field holds it in an object key and in string values.
     * ExpectedResult: in the Story Block only text, href, src and alt change; node types and embedded
     * content data stay as they were. In the JSON field only string values change, never keys.
     */
    @Test
    public void test_DBSearchAndReplace_keepsStructureOfStoryBlockAndJsonFields() throws Exception {
        final String marker = "qasr" + UUID.randomUUID().toString().replace("-", "");
        final String replacement = marker + "-replaced";
        final ContentType contentType = contentTypeWithFields(
                new FieldDataGen().type(StoryBlockField.class).name("Body").velocityVarName("body")
                        .dataType(DataTypes.LONG_TEXT).next(),
                new FieldDataGen().type(JSONField.class).name("Data").velocityVarName("data")
                        .dataType(DataTypes.LONG_TEXT).next());
        final String storyBlock = "{\"type\":\"doc\",\"content\":["
                + "{\"type\":\"paragraph\",\"content\":[{\"type\":\"text\",\"text\":\"" + marker + " link\","
                + "\"marks\":[{\"type\":\"link\",\"attrs\":{\"href\":\"https://example.com/" + marker + "\"}}]}]},"
                + "{\"type\":\"dotImage\",\"attrs\":{\"src\":\"/dA/" + marker + ".png\",\"alt\":\"" + marker + " alt\","
                + "\"data\":{\"identifier\":\"" + marker + "\"}}},"
                + "{\"type\":\"" + marker + "\"}]}";
        final Contentlet published = new ContentletDataGen(contentType.id())
                .languageId(APILocator.getLanguageAPI().getDefaultLanguage().getId())
                .setProperty("body", storyBlock)
                .setProperty("data", "{\"" + marker + "\":\"" + marker + " value\",\"list\":[\"" + marker + " item\"]}")
                .nextPersistedAndPublish();
        createdContentlets.add(published);

        final boolean hasErrors = MaintenanceUtil.DBSearchAndReplace(marker, replacement);

        assertFalse(hasErrors);
        final JsonNode body = MAPPER.readTree(jsonFieldValue(published.getInode(), "body"));
        final JsonNode text = body.get("content").get(0).get("content").get(0);
        assertEquals(replacement + " link", text.get("text").asText());
        assertEquals("https://example.com/" + replacement,
                text.get("marks").get(0).get("attrs").get("href").asText());
        final JsonNode image = body.get("content").get(1).get("attrs");
        assertEquals("/dA/" + replacement + ".png", image.get("src").asText());
        assertEquals(replacement + " alt", image.get("alt").asText());
        assertEquals("embedded content data must not change", marker,
                image.get("data").get("identifier").asText());
        assertEquals("node types must not change", marker, body.get("content").get(2).get("type").asText());

        final JsonNode data = MAPPER.readTree(jsonFieldValue(published.getInode(), "data"));
        assertEquals("keys must not change, only their values: " + data,
                replacement + " value", data.path(marker).asText());
        assertEquals(replacement + " item", data.path("list").path(0).asText());
    }

    /**
     * Method to test: DBSearchAndReplace
     * Given Scenario: A Story Block paragraph holds a text node whose whole text is the search text,
     * and the replacement is empty.
     * ExpectedResult: that text node is removed rather than left empty, because the block editor
     * cannot load a document with an empty text node; the rest of the paragraph stays.
     */
    @Test
    public void test_DBSearchAndReplace_removesStoryBlockTextNodesLeftEmpty() throws Exception {
        final String marker = "qasr" + UUID.randomUUID().toString().replace("-", "");
        final ContentType contentType = contentTypeWithFields(
                new FieldDataGen().type(StoryBlockField.class).name("Body").velocityVarName("body")
                        .dataType(DataTypes.LONG_TEXT).next());
        final Contentlet published = new ContentletDataGen(contentType.id())
                .languageId(APILocator.getLanguageAPI().getDefaultLanguage().getId())
                .setProperty("body", "{\"type\":\"doc\",\"content\":[{\"type\":\"paragraph\",\"content\":["
                        + "{\"type\":\"text\",\"text\":\"kept \"},"
                        + "{\"type\":\"text\",\"text\":\"" + marker + "\"}]}]}")
                .nextPersistedAndPublish();
        createdContentlets.add(published);

        final boolean hasErrors = MaintenanceUtil.DBSearchAndReplace(marker, "");

        assertFalse(hasErrors);
        final JsonNode paragraph = MAPPER.readTree(jsonFieldValue(published.getInode(), "body"))
                .get("content").get(0);
        assertEquals("only the emptied text node is removed: " + paragraph, 1, paragraph.get("content").size());
        assertEquals("kept ", paragraph.get("content").get(0).get("text").asText());
    }

    /**
     * Method to test: DBSearchAndReplace
     * Given Scenario: A published contentlet holds the search text in a unique field and in a
     * regular text field, and a site holds it in its aliases, a system field.
     * ExpectedResult: the regular field is replaced; the unique field keeps matching the record the
     * unique-value check keeps for it, and the site keeps resolving by its aliases.
     */
    @Test
    public void test_DBSearchAndReplace_leavesUniqueAndSystemFieldsUnchanged() throws Exception {
        final String marker = "qasr" + UUID.randomUUID().toString().replace("-", "");
        final String replacement = marker + "-replaced";
        final ContentType contentType = contentTypeWithFields(
                new FieldDataGen().type(TextField.class).name("Title").velocityVarName("title").next(),
                new FieldDataGen().type(TextField.class).name("Code").velocityVarName("code")
                        .unique(true).indexed(true).next());
        final Contentlet published = new ContentletDataGen(contentType.id())
                .languageId(APILocator.getLanguageAPI().getDefaultLanguage().getId())
                .setProperty("title", marker + " title")
                .setProperty("code", marker + "-code")
                .nextPersistedAndPublish();
        createdContentlets.add(published);
        final Host site = new SiteDataGen().aliases(marker + ".example.com").nextPersisted();
        createdSites.add(site);

        final boolean hasErrors = MaintenanceUtil.DBSearchAndReplace(marker, replacement);

        assertFalse(hasErrors);
        assertEquals(replacement + " title", jsonFieldValue(published.getInode(), "title"));
        assertEquals(marker + "-code", jsonFieldValue(published.getInode(), "code"));
        assertEquals(marker + ".example.com", jsonFieldValue(site.getInode(), "aliases"));
    }

    /**
     * Creates a content type with the given fields and registers it for cleanup.
     *
     * @param fields the fields of the new content type
     * @return the persisted content type
     */
    private static ContentType contentTypeWithFields(final com.dotcms.contenttype.model.field.Field... fields) {
        final ContentType contentType = new ContentTypeDataGen().fields(List.of(fields)).nextPersisted();
        createdContentTypes.add(contentType);
        return contentType;
    }

    /**
     * Reads one field value from a contentlet version's {@code contentlet_as_json}, bypassing every cache.
     *
     * @param inode the inode of the contentlet version
     * @param field the field variable
     * @return the stored value as text
     */
    private static String jsonFieldValue(final String inode, final String field) {
        return new DotConnect()
                .setSQL("SELECT contentlet_as_json -> 'fields' -> ? ->> 'value' AS val FROM contentlet WHERE inode = ?")
                .addParam(field).addParam(inode).getString("val");
    }

    /**
     * Reads a template version's body straight from the database, bypassing every cache.
     *
     * @param inode the inode of the template version
     * @return the stored body
     */
    private static String templateBody(final String inode) {
        return new DotConnect().setSQL("SELECT body FROM template WHERE inode = ?")
                .addParam(inode).getString("body");
    }
}
