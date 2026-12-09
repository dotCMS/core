package com.dotcms.rest.api.v2.tags;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.dotcms.IntegrationTestBase;
import com.dotcms.datagen.RoleDataGen;
import com.dotcms.datagen.SiteDataGen;
import com.dotcms.datagen.TestDataUtils;
import com.dotcms.datagen.UserDataGen;
import com.dotcms.mock.response.MockHttpResponse;
import com.dotcms.rest.InitDataObject;
import com.dotcms.rest.ResponseEntityBooleanView;
import com.dotcms.rest.ResponseEntityPaginatedDataView;
import com.dotcms.rest.ResponseEntityTagOperationView;
import com.dotcms.rest.ResponseEntityView;
import com.dotcms.rest.WebResource;
import com.dotcms.rest.api.BulkResultView;
import com.dotcms.rest.tag.RestTag;
import com.dotcms.util.IntegrationTestInitService;
import com.dotmarketing.beans.Host;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.PermissionAPI;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.tag.business.TagAPI;
import com.dotmarketing.tag.business.TagTestFixtures;
import com.dotmarketing.tag.model.Tag;
import com.dotmarketing.util.PortletID;
import com.dotmarketing.util.UUIDGenerator;
import com.liferay.portal.model.User;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.ws.rs.ForbiddenException;
import javax.ws.rs.core.Response;
import javax.ws.rs.core.StreamingOutput;
import org.glassfish.jersey.media.multipart.ContentDisposition;
import org.glassfish.jersey.media.multipart.FormDataBodyPart;
import org.glassfish.jersey.media.multipart.FormDataMultiPart;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

/**
 * Integration tests for the v2 TagResource, covering tagStorage-aware
 * site handling and UTF-8/Unicode support across create, update, import,
 * and export operations.
 *
 * @author hassandotcms
 */
public class TagResourceIntegrationTest extends IntegrationTestBase {

    private static final String TAGS_FIELD = "tags";

    private static final TagTestFixtures fixtures = new TagTestFixtures();

    private static TagAPI tagAPI;
    private static User systemUser;

    @AfterClass
    public static void cleanUpTagPermissionFixtures() throws Exception {
        fixtures.cleanUp();
    }

    @BeforeClass
    public static void prepare() throws Exception {
        IntegrationTestInitService.getInstance().init();
        tagAPI = APILocator.getTagAPI();
        systemUser = APILocator.systemUser();
    }

    /**
     * When a site has tagStorage=SYSTEM_HOST, POST should store the tag under SYSTEM_HOST.
     */
    @Test
    public void test_createTag_withSiteWhoseTagStorageIsSystemHost_shouldStoreUnderSystemHost() throws Exception {
        final Host site = createSiteWithTagStorage(Host.SYSTEM_HOST);
        final String tagName = "create-syshost-" + UUIDGenerator.shorty();

        try {
            final TagResource resource = createTagResource();
            final HttpServletRequest request = mock(HttpServletRequest.class);
            when(request.getRequestURI()).thenReturn("/api/v2/tags");
            final HttpServletResponse response = new MockHttpResponse();

            final List<TagForm> forms = List.of(
                    new TagForm(tagName, site.getIdentifier(), null, null));
            final Response result = resource.createTags(request, response, forms);

            assertEquals(201,result.getStatus());
            @SuppressWarnings("unchecked")
            final ResponseEntityView<Map<String, Object>> entity =
                    (ResponseEntityView<Map<String, Object>>) result.getEntity();
            @SuppressWarnings("unchecked")
            final List<RestTag> tags = (List<RestTag>) entity.getEntity().get("created");
            assertFalse("Should return created tag", tags.isEmpty());
            assertEquals("Tag should be stored under SYSTEM_HOST per tagStorage",
                    Host.SYSTEM_HOST, tags.get(0).siteId);

        } finally {
            cleanup(tagName, Host.SYSTEM_HOST);
        }
    }

    /**
     * When a site has tagStorage=ownId, POST should store the tag under the site itself.
     */
    @Test
    public void test_createTag_withSiteWhoseTagStorageIsSelf_shouldStoreUnderSite() throws Exception {
        final Host site = new SiteDataGen().nextPersisted();
        site.setTagStorage(site.getIdentifier());
        APILocator.getHostAPI().save(site, systemUser, false);

        final String tagName = "create-self-" + UUIDGenerator.shorty();

        try {
            final TagResource resource = createTagResource();
            final HttpServletRequest request = mock(HttpServletRequest.class);
            when(request.getRequestURI()).thenReturn("/api/v2/tags");
            final HttpServletResponse response = new MockHttpResponse();

            final List<TagForm> forms = List.of(
                    new TagForm(tagName, site.getIdentifier(), null, null));
            final Response result = resource.createTags(request, response, forms);

            assertEquals(201,result.getStatus());
            @SuppressWarnings("unchecked")
            final ResponseEntityView<Map<String, Object>> entity =
                    (ResponseEntityView<Map<String, Object>>) result.getEntity();
            @SuppressWarnings("unchecked")
            final List<RestTag> tags = (List<RestTag>) entity.getEntity().get("created");
            assertFalse(tags.isEmpty());
            assertEquals("Tag should be stored under site's own ID",
                    site.getIdentifier(), tags.get(0).siteId);

        } finally {
            cleanup(tagName, site.getIdentifier());
        }
    }

    /**
     * PUT to change siteId (where tagStorage=SYSTEM_HOST) should resolve through tagStorage
     * and keep the tag visible in GET results.
     */
    @Test
    public void test_updateTag_withTagStorageSystemHost_shouldResolveAndRemainVisible() throws Exception {
        final Host site = createSiteWithTagStorage(Host.SYSTEM_HOST);
        final String tagName = "update-visible-" + UUIDGenerator.shorty();

        try {
            // Create tag under SYSTEM_HOST
            final Tag createdTag = tagAPI.getTagAndCreate(tagName, "", Host.SYSTEM_HOST, false, false);
            assertNotNull(createdTag);
            assertEquals(Host.SYSTEM_HOST, createdTag.getHostId());

            final TagResource resource = createTagResource();
            final HttpServletRequest request = mock(HttpServletRequest.class);
            when(request.getRequestURI()).thenReturn("/api/v2/tags");
            final HttpServletResponse response = new MockHttpResponse();

            // PUT: update tag siteId to the site (whose tagStorage=SYSTEM_HOST)
            final UpdateTagForm updateForm = new UpdateTagForm.Builder()
                    .tagName(tagName)
                    .siteId(site.getIdentifier())
                    .build();

            final ResponseEntityRestTagView updateResult =
                    resource.updateTag(request, response, createdTag.getTagId(), null, updateForm);

            assertNotNull(updateResult);
            assertEquals("Updated tag should resolve to SYSTEM_HOST via tagStorage",
                    Host.SYSTEM_HOST, updateResult.getEntity().siteId);

            // Verify tag is still visible in list
            final ResponseEntityPaginatedDataView listResult = resource.list(
                    request, response, tagName, false, Host.SYSTEM_HOST, false,
                    1, 25, "tagname", "ASC");

            assertNotNull(listResult);
            final List<?> items = (List<?>) listResult.getEntity();
            assertFalse("Tag should be visible in GET after PUT", items.isEmpty());

        } finally {
            cleanup(tagName, Host.SYSTEM_HOST);
        }
    }

    /**
     * PUT to move a tag from SYSTEM_HOST to a site with tagStorage=ownId
     * should store under the site and be visible when listing that site.
     */
    @Test
    public void test_updateTag_moveBetweenSites_withDifferentTagStorage() throws Exception {
        final Host siteB = new SiteDataGen().nextPersisted();
        siteB.setTagStorage(siteB.getIdentifier());
        APILocator.getHostAPI().save(siteB, systemUser, false);

        final String tagName = "move-sites-" + UUIDGenerator.shorty();

        try {
            // Create tag under SYSTEM_HOST
            final Tag createdTag = tagAPI.getTagAndCreate(tagName, "", Host.SYSTEM_HOST, false, false);
            assertEquals(Host.SYSTEM_HOST, createdTag.getHostId());

            final TagResource resource = createTagResource();
            final HttpServletRequest request = mock(HttpServletRequest.class);
            when(request.getRequestURI()).thenReturn("/api/v2/tags");
            final HttpServletResponse response = new MockHttpResponse();

            // PUT: move tag to site B (tagStorage=own ID)
            final UpdateTagForm updateForm = new UpdateTagForm.Builder()
                    .tagName(tagName)
                    .siteId(siteB.getIdentifier())
                    .build();

            final ResponseEntityRestTagView updateResult =
                    resource.updateTag(request, response, createdTag.getTagId(), null, updateForm);

            assertNotNull(updateResult);
            assertEquals("Tag should move to site B's own storage",
                    siteB.getIdentifier(), updateResult.getEntity().siteId);

            // Verify visible when listing site B
            final ResponseEntityPaginatedDataView listResult = resource.list(
                    request, response, tagName, false, siteB.getIdentifier(), false,
                    1, 25, "tagname", "ASC");

            assertNotNull(listResult);
            final List<?> items = (List<?>) listResult.getEntity();
            assertFalse("Tag should be visible under site B", items.isEmpty());

        } finally {
            cleanup(tagName, siteB.getIdentifier());
            cleanup(tagName, Host.SYSTEM_HOST);
        }
    }

    /**
     * GET with siteId filter should find tags in the site's effective tag storage.
     */
    @Test
    public void test_listTags_filterBySiteId_findsTagsInEffectiveStorage() throws Exception {
        final Host site = createSiteWithTagStorage(Host.SYSTEM_HOST);
        final String tagName = "filter-site-" + UUIDGenerator.shorty();

        try {
            // Create tag under SYSTEM_HOST
            tagAPI.getTagAndCreate(tagName, "", Host.SYSTEM_HOST, false, false);

            final TagResource resource = createTagResource();
            final HttpServletRequest request = mock(HttpServletRequest.class);
            when(request.getRequestURI()).thenReturn("/api/v2/tags");
            final HttpServletResponse response = new MockHttpResponse();

            // GET with siteId (whose tagStorage=SYSTEM_HOST) and global=true
            final ResponseEntityPaginatedDataView listResult = resource.list(
                    request, response, tagName, true, site.getIdentifier(), false,
                    1, 25, "tagname", "ASC");

            assertNotNull(listResult);
            final List<?> items = (List<?>) listResult.getEntity();
            assertFalse("GET with siteId should find tags in effective tag storage",
                    items.isEmpty());

        } finally {
            cleanup(tagName, Host.SYSTEM_HOST);
        }
    }

    /**
     * Regression: SYSTEM_HOST tags should continue to work normally.
     */
    @Test
    public void test_createAndUpdateTag_onSystemHost_shouldWorkNormally() throws Exception {
        final String tagName = "syshost-reg-" + UUIDGenerator.shorty();
        final String renamedName = "syshost-ren-" + UUIDGenerator.shorty();

        try {
            final TagResource resource = createTagResource();
            final HttpServletRequest request = mock(HttpServletRequest.class);
            when(request.getRequestURI()).thenReturn("/api/v2/tags");
            final HttpServletResponse response = new MockHttpResponse();

            // Create on SYSTEM_HOST
            final List<TagForm> forms = List.of(
                    new TagForm(tagName, Host.SYSTEM_HOST, null, null));
            final Response createResult = resource.createTags(request, response, forms);
            assertEquals(201,createResult.getStatus());

            @SuppressWarnings("unchecked")
            final ResponseEntityView<Map<String, Object>> createEntity =
                    (ResponseEntityView<Map<String, Object>>) createResult.getEntity();
            @SuppressWarnings("unchecked")
            final String tagId = ((List<RestTag>) createEntity.getEntity().get("created")).get(0).id;

            // Rename, keep on SYSTEM_HOST
            final UpdateTagForm updateForm = new UpdateTagForm.Builder()
                    .tagName(renamedName)
                    .siteId(Host.SYSTEM_HOST)
                    .build();

            final ResponseEntityRestTagView updateResult =
                    resource.updateTag(request, response, tagId, null, updateForm);

            assertEquals(Host.SYSTEM_HOST, updateResult.getEntity().siteId);
            assertEquals(renamedName, updateResult.getEntity().label);

            // Verify visible in list
            final ResponseEntityPaginatedDataView listResult = resource.list(
                    request, response, renamedName, false, Host.SYSTEM_HOST, false,
                    1, 25, "tagname", "ASC");

            final List<?> items = (List<?>) listResult.getEntity();
            assertFalse("Renamed tag should be visible", items.isEmpty());

        } finally {
            cleanup(tagName, Host.SYSTEM_HOST);
            cleanup(renamedName, Host.SYSTEM_HOST);
        }
    }

    /**
     * Regression for issue #34880: a chained tagStorage must not cause a double-hop on PUT.
     *
     * Chain: siteA.tagStorage = siteB, siteB.tagStorage = SYSTEM_HOST
     *
     * A tag created for siteA is stored at siteB (one hop, done by TagAPIImpl on create).
     * GET returns siteId = siteB (the physical storage host).
     * A subsequent PUT that sends back siteId = siteB must keep the tag at siteB.
     * Before the fix, PUT would re-resolve siteB.tagStorage = SYSTEM_HOST and silently
     * move the tag to SYSTEM_HOST on every no-op edit.
     */
    @Test
    public void test_updateTag_noSiteChange_withTagStorageChain_shouldNotDoubleHop()
            throws Exception {

        final Host siteB = new SiteDataGen().nextPersisted();
        siteB.setTagStorage(Host.SYSTEM_HOST);
        APILocator.getHostAPI().save(siteB, systemUser, false);

        final Host siteA = new SiteDataGen().nextPersisted();
        siteA.setTagStorage(siteB.getIdentifier());
        APILocator.getHostAPI().save(siteA, systemUser, false);

        final String tagName = "double-hop-" + UUIDGenerator.shorty();

        try {
            // Create tag for siteA. saveTag resolves siteA.tagStorage = siteB → tag stored at siteB.
            // This is the exact create-side behaviour the issue describes as working correctly.
            final Tag createdTag = tagAPI.getTagAndCreate(tagName, "", siteA.getIdentifier(), false, false);
            assertEquals("Tag must be stored at siteB after tagStorage chain resolution from siteA",
                    siteB.getIdentifier(), createdTag.getHostId());

            final TagResource resource = createTagResource();
            final HttpServletRequest request = mock(HttpServletRequest.class);
            when(request.getRequestURI()).thenReturn("/api/v2/tags");
            final HttpServletResponse response = new MockHttpResponse();

            // PUT with the already-resolved siteId (siteB) — simulates a no-op UI edit
            final UpdateTagForm updateForm = new UpdateTagForm.Builder()
                    .tagName(tagName)
                    .siteId(siteB.getIdentifier())
                    .build();

            final ResponseEntityRestTagView result =
                    resource.updateTag(request, response, createdTag.getTagId(), null, updateForm);

            assertEquals("Tag must stay at siteB — must not double-hop to SYSTEM_HOST",
                    siteB.getIdentifier(), result.getEntity().siteId);

        } finally {
            cleanup(tagName, siteB.getIdentifier());
            cleanup(tagName, Host.SYSTEM_HOST);
        }
    }

    // --- UTF-8 / Unicode Tests ---

    /**
     * Bulk creation of tags across multiple Unicode scripts (Chinese, Japanese,
     * Arabic, Korean, Cyrillic, mixed) should all succeed and be searchable.
     */
    @Test
    public void test_createTags_withMultipleUnicodeScripts_shouldSucceed() throws Exception {
        final String chinese = "百度一下-" + UUIDGenerator.shorty();
        final String japanese = "東京タワー-" + UUIDGenerator.shorty();
        final String arabic = "مرحبا-" + UUIDGenerator.shorty();
        final String korean = "태그테스트-" + UUIDGenerator.shorty();
        final String cyrillic = "тегтест-" + UUIDGenerator.shorty();
        final String mixed = "dotCMS-百度-タグ-" + UUIDGenerator.shorty();
        final List<String> allNames = List.of(chinese, japanese, arabic, korean, cyrillic, mixed);

        try {
            final TagResource resource = createTagResource();
            final HttpServletRequest request = mock(HttpServletRequest.class);
            when(request.getRequestURI()).thenReturn("/api/v2/tags");
            final HttpServletResponse response = new MockHttpResponse();

            final List<TagForm> forms = List.of(
                    new TagForm(chinese, Host.SYSTEM_HOST, null, null),
                    new TagForm(japanese, Host.SYSTEM_HOST, null, null),
                    new TagForm(arabic, Host.SYSTEM_HOST, null, null),
                    new TagForm(korean, Host.SYSTEM_HOST, null, null),
                    new TagForm(cyrillic, Host.SYSTEM_HOST, null, null),
                    new TagForm(mixed, Host.SYSTEM_HOST, null, null));

            final Response createResult = resource.createTags(request, response, forms);
            assertEquals(201,createResult.getStatus());
            @SuppressWarnings("unchecked")
            final ResponseEntityView<Map<String, Object>> entity =
                    (ResponseEntityView<Map<String, Object>>) createResult.getEntity();
            @SuppressWarnings("unchecked")
            final List<RestTag> created = (List<RestTag>) entity.getEntity().get("created");
            assertEquals("All 6 Unicode tags should be created", 6, created.size());

            // Verify Chinese tag is searchable
            final ResponseEntityPaginatedDataView listResult = resource.list(
                    request, response, "百度", false, Host.SYSTEM_HOST, false, 1, 25, "tagname", "ASC");
            assertFalse("Chinese tag should be findable via search",
                    ((List<?>) listResult.getEntity()).isEmpty());
        } finally {
            allNames.forEach(name -> cleanup(name.toLowerCase(), Host.SYSTEM_HOST));
        }
    }

    /**
     * A UTF-8 tag should be renamable to another UTF-8 name and remain searchable.
     */
    @Test
    public void test_updateTag_renameUtf8ToUtf8_shouldSucceed() throws Exception {
        final String originalName = "百度一下-" + UUIDGenerator.shorty();
        final String renamedName = "谷歌搜索-" + UUIDGenerator.shorty();

        try {
            final TagResource resource = createTagResource();
            final HttpServletRequest request = mock(HttpServletRequest.class);
            when(request.getRequestURI()).thenReturn("/api/v2/tags");
            final HttpServletResponse response = new MockHttpResponse();

            final Tag created = tagAPI.getTagAndCreate(
                    originalName, "", Host.SYSTEM_HOST, false, false);

            final UpdateTagForm updateForm = new UpdateTagForm.Builder()
                    .tagName(renamedName)
                    .siteId(Host.SYSTEM_HOST)
                    .build();

            final ResponseEntityRestTagView result = resource.updateTag(
                    request, response, created.getTagId(), null, updateForm);

            assertEquals(renamedName.toLowerCase(), result.getEntity().label);

            final ResponseEntityPaginatedDataView listResult = resource.list(
                    request, response, "谷歌", false, Host.SYSTEM_HOST, false, 1, 25, "tagname", "ASC");
            assertFalse("Renamed UTF-8 tag should be findable",
                    ((List<?>) listResult.getEntity()).isEmpty());
        } finally {
            cleanup(originalName.toLowerCase(), Host.SYSTEM_HOST);
            cleanup(renamedName.toLowerCase(), Host.SYSTEM_HOST);
        }
    }

    /**
     * Importing a CSV with multi-script tag names (Japanese, Korean, Cyrillic)
     * should create all tags and persist them correctly in the database.
     */
    @Test
    public void test_importTags_withMultipleUnicodeScripts_shouldCreateAll() throws Exception {
        final String japanese = "東京タワー-" + UUIDGenerator.shorty();
        final String korean = "태그테스트-" + UUIDGenerator.shorty();
        final String cyrillic = "тегтест-" + UUIDGenerator.shorty();
        final List<String> allNames = List.of(japanese, korean, cyrillic);

        try {
            final TagResource resource = createTagResource();
            final HttpServletRequest request = mock(HttpServletRequest.class);
            when(request.getRequestURI()).thenReturn("/api/v2/tags");
            final HttpServletResponse response = new MockHttpResponse();

            final String csv = buildCsv(allNames, Host.SYSTEM_HOST);
            final FormDataMultiPart multipart = createMultipartWithCsv(csv);
            final ResponseEntityTagOperationView importResult =
                    resource.importTags(request, response, multipart);
            assertNotNull(importResult);
            @SuppressWarnings("unchecked")
            final Map<String, Object> stats = (Map<String, Object>) importResult.getEntity();
            assertEquals("All 3 tags should import", 3, stats.get("successCount"));

            for (final String name : allNames) {
                assertNotNull(name + " should exist in DB",
                        tagAPI.getTagByNameAndHost(name.toLowerCase(), Host.SYSTEM_HOST));
            }
        } finally {
            allNames.forEach(name -> cleanup(name.toLowerCase(), Host.SYSTEM_HOST));
        }
    }

    /**
     * Exporting tags as JSON should preserve UTF-8 characters in the output.
     */
    @Test
    public void test_exportTagsJson_withUtf8Tags_shouldPreserveCharacters() throws Exception {
        final String tag = "json导出-" + UUIDGenerator.shorty();

        try {
            final TagResource resource = createTagResource();
            final HttpServletRequest request = mock(HttpServletRequest.class);
            when(request.getRequestURI()).thenReturn("/api/v2/tags");
            final HttpServletResponse response = new MockHttpResponse();

            tagAPI.getTagAndCreate(tag, "", Host.SYSTEM_HOST, false, false);

            final Response result = resource.exportTags(
                    request, response, "json", false, Host.SYSTEM_HOST, tag);

            assertEquals(200, result.getStatus());
            final String json = streamToString(result);
            assertTrue("JSON should contain UTF-8 tag", json.contains(tag.toLowerCase()));
            assertTrue("JSON should have tags array", json.contains("\"tags\""));
        } finally {
            cleanup(tag.toLowerCase(), Host.SYSTEM_HOST);
        }
    }

    /**
     * Round-trip: export UTF-8 tags as CSV, verify the output preserves characters,
     * then re-import — should detect duplicates, not create new tags.
     */
    @Test
    public void test_exportCsvThenReimport_withUtf8Tags_shouldRoundTrip() throws Exception {
        final String tag1 = "往返测试-" + UUIDGenerator.shorty();
        final String tag2 = "ラウンドトリップ-" + UUIDGenerator.shorty();

        try {
            final TagResource resource = createTagResource();
            final HttpServletRequest request = mock(HttpServletRequest.class);
            when(request.getRequestURI()).thenReturn("/api/v2/tags");
            final HttpServletResponse response = new MockHttpResponse();

            tagAPI.getTagAndCreate(tag1, "", Host.SYSTEM_HOST, false, false);
            tagAPI.getTagAndCreate(tag2, "", Host.SYSTEM_HOST, false, false);

            // Export as CSV
            final Response exportResult = resource.exportTags(
                    request, response, "csv", false, Host.SYSTEM_HOST, null);
            assertEquals(200, exportResult.getStatus());

            final String csv = streamToString(exportResult);
            assertTrue("CSV should contain tag1", csv.contains(tag1.toLowerCase()));
            assertTrue("CSV should contain tag2", csv.contains(tag2.toLowerCase()));

            // Re-import — all should be duplicates
            final FormDataMultiPart multipart = createMultipartWithCsv(csv);
            final ResponseEntityTagOperationView importResult =
                    resource.importTags(request, response, multipart);
            assertNotNull(importResult);
            @SuppressWarnings("unchecked")
            final Map<String, Object> stats = (Map<String, Object>) importResult.getEntity();
            assertTrue("Should detect duplicates",
                    (int) stats.get("duplicateCount") >= 2);
            assertEquals("No new tags on re-import", 0, stats.get("successCount"));
        } finally {
            cleanup(tag1.toLowerCase(), Host.SYSTEM_HOST);
            cleanup(tag2.toLowerCase(), Host.SYSTEM_HOST);
        }
    }

    // --- Helpers ---

    /**
     * Given: a tag on a contentlet the user can't edit
     * Expected: deleting it by id returns 403 and the tag is kept
     */
    @Test
    public void test_delete_userCannotEditTaggedContent_shouldBeForbidden() throws Exception {
        final User limitedUser = new UserDataGen().roles(new RoleDataGen().nextPersisted()).nextPersisted();
        final Contentlet contentlet = TestDataUtils.getGenericContentContent(true,
                APILocator.getLanguageAPI().getDefaultLanguage().getId());
        final String tagName = "delete-limited-" + UUIDGenerator.shorty();

        try {
            final Tag tag = tagAPI.getTagAndCreate(tagName, systemUser.getUserId(), Host.SYSTEM_HOST);
            tagAPI.addContentletTagInode(tag, contentlet.getInode(), TAGS_FIELD);

            try {
                createTagResource(limitedUser).delete(mock(HttpServletRequest.class),
                        new MockHttpResponse(), tag.getTagId());
                fail("Deleting a tag on content the user can't edit should be forbidden");
            } catch (final ForbiddenException e) {
                // expected
            }
            assertNotNull("The tag should be kept", tagAPI.getTagByTagId(tag.getTagId()));
        } finally {
            cleanup(tagName, Host.SYSTEM_HOST);
            UserDataGen.remove(limitedUser);
        }
    }

    /**
     * Given: an unused tag
     * Expected: a user without admin rights can delete it by id
     */
    @Test
    public void test_delete_unusedTag_shouldDelete() throws Exception {
        final User limitedUser = new UserDataGen().roles(new RoleDataGen().nextPersisted()).nextPersisted();
        final String tagName = "delete-unused-" + UUIDGenerator.shorty();

        try {
            final Tag tag = tagAPI.saveTag(tagName, systemUser.getUserId(), Host.SYSTEM_HOST);
            final ResponseEntityBooleanView result = createTagResource(limitedUser)
                    .delete(mock(HttpServletRequest.class), new MockHttpResponse(), tag.getTagId());

            assertTrue(result.getEntity());
            assertNull("The tag should be deleted", tagAPI.getTagByTagId(tag.getTagId()));
        } finally {
            cleanup(tagName, Host.SYSTEM_HOST);
            UserDataGen.remove(limitedUser);
        }
    }

    /**
     * Given: two tags, one unused and one on a contentlet the user can't edit
     * Expected: the bulk delete removes the unused one and reports the other as failed
     */
    @Test
    public void test_bulkDelete_userCannotEditTaggedContent_shouldReportFailure() throws Exception {
        final User limitedUser = new UserDataGen().roles(new RoleDataGen().nextPersisted()).nextPersisted();
        final Contentlet contentlet = TestDataUtils.getGenericContentContent(true,
                APILocator.getLanguageAPI().getDefaultLanguage().getId());
        final String usedTagName = "bulk-used-" + UUIDGenerator.shorty();
        final String unusedTagName = "bulk-unused-" + UUIDGenerator.shorty();

        try {
            final Tag usedTag = tagAPI.getTagAndCreate(usedTagName, systemUser.getUserId(), Host.SYSTEM_HOST);
            tagAPI.addContentletTagInode(usedTag, contentlet.getInode(), TAGS_FIELD);
            final Tag unusedTag = tagAPI.saveTag(unusedTagName, systemUser.getUserId(), Host.SYSTEM_HOST);

            final BulkResultView result = createTagResource(limitedUser).bulkDelete(
                    mock(HttpServletRequest.class), new MockHttpResponse(),
                    List.of(usedTag.getTagId(), unusedTag.getTagId())).getEntity();

            assertEquals(Long.valueOf(1), result.getSuccessCount());
            assertEquals(1, result.getFails().size());
            assertEquals(usedTag.getTagId(), result.getFails().get(0).getElement());
            assertNotNull("The tag in use should be kept", tagAPI.getTagByTagId(usedTag.getTagId()));
            assertNull("The unused tag should be deleted", tagAPI.getTagByTagId(unusedTag.getTagId()));
        } finally {
            cleanup(usedTagName, Host.SYSTEM_HOST);
            cleanup(unusedTagName, Host.SYSTEM_HOST);
            UserDataGen.remove(limitedUser);
        }
    }

    /**
     * Given: a contentlet with tags that the user can't edit
     * Expected: removing the contentlet's tags returns 403 and the tags are kept
     */
    @Test
    public void test_deleteTagInodesByInode_userCannotEditContent_shouldBeForbidden() throws Exception {
        final User limitedUser = new UserDataGen().roles(new RoleDataGen().nextPersisted()).nextPersisted();
        final Contentlet contentlet = TestDataUtils.getGenericContentContent(true,
                APILocator.getLanguageAPI().getDefaultLanguage().getId());
        final String tagName = "inode-limited-" + UUIDGenerator.shorty();

        try {
            final Tag tag = tagAPI.getTagAndCreate(tagName, systemUser.getUserId(), Host.SYSTEM_HOST);
            tagAPI.addContentletTagInode(tag, contentlet.getInode(), TAGS_FIELD);

            try {
                createTagResource(limitedUser).deleteTagInodesByInode(mock(HttpServletRequest.class),
                        new MockHttpResponse(), contentlet.getInode());
                fail("Removing tags from content the user can't edit should be forbidden");
            } catch (final ForbiddenException e) {
                // expected
            }
            assertFalse("The contentlet should keep its tags",
                    tagAPI.getTagInodesByInode(contentlet.getInode()).isEmpty());
        } finally {
            cleanup(tagName, Host.SYSTEM_HOST);
            UserDataGen.remove(limitedUser);
        }
    }

    /**
     * Given: a contentlet with tags and an admin user
     * Expected: the contentlet's tags are removed
     */
    @Test
    public void test_deleteTagInodesByInode_adminUser_shouldDelete() throws Exception {
        final Contentlet contentlet = TestDataUtils.getGenericContentContent(true,
                APILocator.getLanguageAPI().getDefaultLanguage().getId());
        final String tagName = "inode-admin-" + UUIDGenerator.shorty();

        try {
            final Tag tag = tagAPI.getTagAndCreate(tagName, systemUser.getUserId(), Host.SYSTEM_HOST);
            tagAPI.addContentletTagInode(tag, contentlet.getInode(), TAGS_FIELD);

            final ResponseEntityBooleanView result = createTagResource().deleteTagInodesByInode(
                    mock(HttpServletRequest.class), new MockHttpResponse(), contentlet.getInode());

            assertTrue(result.getEntity());
            assertTrue(tagAPI.getTagInodesByInode(contentlet.getInode()).isEmpty());
        } finally {
            cleanup(tagName, Host.SYSTEM_HOST);
        }
    }

    /**
     * Given: a contentlet without tags that the user can't edit
     * Expected: removing its tags returns 403 instead of 404
     */
    @Test
    public void test_deleteTagInodesByInode_userCannotEditContentWithoutTags_shouldBeForbidden() throws Exception {
        final User limitedUser = new UserDataGen().roles(new RoleDataGen().nextPersisted()).nextPersisted();
        final Contentlet contentlet = TestDataUtils.getGenericContentContent(true,
                APILocator.getLanguageAPI().getDefaultLanguage().getId());

        try {
            createTagResource(limitedUser).deleteTagInodesByInode(mock(HttpServletRequest.class),
                    new MockHttpResponse(), contentlet.getInode());
            fail("The permission check should run before looking up the tags");
        } catch (final ForbiddenException e) {
            // expected
        } finally {
            UserDataGen.remove(limitedUser);
        }
    }

    /**
     * Given: a Tags portlet user creates a tag owned by another user
     * Expected: 403 and the other user gets no tag
     */
    @Test
    public void test_createTags_ownerIsOtherUser_shouldBeForbidden() throws Exception {
        final User user = fixtures.backEndUser(PortletID.TAGS.toString());
        final User other = fixtures.backEndUser();
        final String tagName = "owner-other-" + UUIDGenerator.shorty();

        try {
            assertThrows(ForbiddenException.class, () -> createTagResource(user).createTags(
                    tagsRequest(), new MockHttpResponse(),
                    List.of(new TagForm(tagName, Host.SYSTEM_HOST, other.getUserId(), null))));
        } finally {
            cleanup(tagName, Host.SYSTEM_HOST);
        }
        assertTrue("The other user should get no tag",
                tagAPI.getTagsForUserByUserId(other.getUserId()).isEmpty());
    }

    /**
     * Given: a Tags portlet user creates a tag with no owner
     * Expected: 201 and the tag is created
     */
    @Test
    public void test_createTags_noOwner_shouldCreateTag() throws Exception {
        final User user = fixtures.backEndUser(PortletID.TAGS.toString());
        final String tagName = "no-owner-" + UUIDGenerator.shorty();

        try {
            final Response result = createTagResource(user).createTags(tagsRequest(),
                    new MockHttpResponse(), List.of(new TagForm(tagName, Host.SYSTEM_HOST, null, null)));
            assertEquals(201, result.getStatus());
        } finally {
            cleanup(tagName, Host.SYSTEM_HOST);
        }
    }

    /**
     * Given: a batch where only the second tag is owned by another user
     * Expected: 403 and none of the tags is created
     */
    @Test
    public void test_createTags_secondOwnerIsOtherUser_shouldCreateNothing() throws Exception {
        final User user = fixtures.backEndUser(PortletID.TAGS.toString());
        final User other = fixtures.backEndUser();
        final String firstName = "batch-first-" + UUIDGenerator.shorty();
        final String secondName = "batch-second-" + UUIDGenerator.shorty();

        try {
            assertThrows(ForbiddenException.class, () -> createTagResource(user).createTags(
                    tagsRequest(), new MockHttpResponse(), List.of(
                            new TagForm(firstName, Host.SYSTEM_HOST, null, null),
                            new TagForm(secondName, Host.SYSTEM_HOST, other.getUserId(), null))));
            assertNull(tagAPI.getTagByNameAndHost(firstName, Host.SYSTEM_HOST));
        } finally {
            cleanup(firstName, Host.SYSTEM_HOST);
            cleanup(secondName, Host.SYSTEM_HOST);
        }
    }

    /**
     * Given: a Tags portlet user renames a tag nothing uses
     * Expected: the tag is renamed
     */
    @Test
    public void test_updateTag_unusedTagWithTagsPortlet_shouldRename() throws Exception {
        final User user = fixtures.backEndUser(PortletID.TAGS.toString());
        final Tag tag = fixtures.tag("rename-allowed");
        final String newName = tag.getTagName() + "-renamed";
        final UpdateTagForm form = new UpdateTagForm.Builder()
                .tagName(newName).siteId(Host.SYSTEM_HOST).build();

        createTagResource(user).updateTag(tagsRequest(), new MockHttpResponse(), tag.getTagId(), null, form);

        assertEquals(newName, tagAPI.getTagByTagId(tag.getTagId()).getTagName());
    }

    /**
     * Given: a Tags portlet user reads another user's tags
     * Expected: 403
     */
    @Test
    public void test_getTagsByUserId_otherUser_shouldBeForbidden() throws Exception {
        final User user = fixtures.backEndUser(PortletID.TAGS.toString());
        final User other = fixtures.backEndUser();
        tagAPI.addUserTagInode(fixtures.tag("owner-read"), other.getUserId());

        assertThrows(ForbiddenException.class, () -> createTagResource(user).getTagsByUserId(
                tagsRequest(), new MockHttpResponse(), other.getUserId()));
    }

    /**
     * Given: a user with the Tags and Users portlets reads another user's tags
     * Expected: the other user's tags are returned
     */
    @Test
    public void test_getTagsByUserId_usersPortlet_shouldReturnTags() throws Exception {
        final User user = fixtures.backEndUser(PortletID.TAGS.toString(), PortletID.USERS.toString());
        final User other = fixtures.backEndUser();
        final Tag tag = fixtures.tag("owner-read");
        tagAPI.addUserTagInode(tag, other.getUserId());

        final ResponseEntityTagMapView result = createTagResource(user).getTagsByUserId(
                tagsRequest(), new MockHttpResponse(), other.getUserId());

        assertTrue(result.getEntity().containsKey(tag.getTagName()));
    }

    /**
     * Given: a Tags portlet user links a tag to content they can only read
     * Expected: 403 and the content keeps no link to the tag
     */
    @Test
    public void test_linkTagsAndInode_contentWithoutEdit_shouldBeForbidden() throws Exception {
        final User user = fixtures.backEndUser(PortletID.TAGS.toString());
        final Contentlet contentlet = fixtures.contentWithPermission(user, PermissionAPI.PERMISSION_READ);
        final Tag tag = fixtures.tag("link-denied");

        assertThrows(ForbiddenException.class, () -> createTagResource(user).linkTagsAndInode(
                tagsRequest(), new MockHttpResponse(), tag.getTagId(), contentlet.getInode()));
        assertTrue(tagAPI.getTagInodesByInode(contentlet.getInode()).isEmpty());
    }

    /**
     * Given: a Tags portlet user links a tag to content they can edit
     * Expected: the tag is linked
     */
    @Test
    public void test_linkTagsAndInode_contentWithEdit_shouldLink() throws Exception {
        final User user = fixtures.backEndUser(PortletID.TAGS.toString());
        final Contentlet contentlet = fixtures.contentWithPermission(user,
                PermissionAPI.PERMISSION_READ | PermissionAPI.PERMISSION_EDIT);
        final Tag tag = fixtures.tag("link-allowed");

        createTagResource(user).linkTagsAndInode(tagsRequest(), new MockHttpResponse(),
                tag.getTagId(), contentlet.getInode());

        assertFalse(tagAPI.getTagInodesByInode(contentlet.getInode()).isEmpty());
    }

    /**
     * Given: a Tags portlet user reads the tags of content they can't read
     * Expected: 403
     */
    @Test
    public void test_findTagsByInode_contentWithoutRead_shouldBeForbidden() throws Exception {
        final User user = fixtures.backEndUser(PortletID.TAGS.toString());
        final Contentlet contentlet = fixtures.contentWithPermission(user, 0);
        tagAPI.addContentletTagInode(fixtures.tag("inode-read"), contentlet.getInode(), TAGS_FIELD);

        assertThrows(ForbiddenException.class, () -> createTagResource(user).findTagsByInode(
                tagsRequest(), new MockHttpResponse(), contentlet.getInode()));
    }

    /**
     * Given: a Tags portlet user renames a tag on content they can't edit
     * Expected: 403 and the name is kept
     */
    @Test
    public void test_updateTag_tagOnContentWithoutEdit_shouldBeForbidden() throws Exception {
        final User user = fixtures.backEndUser(PortletID.TAGS.toString());
        final Contentlet contentlet = fixtures.contentWithPermission(user, PermissionAPI.PERMISSION_READ);
        final Tag tag = fixtures.tag("rename-denied");
        tagAPI.addContentletTagInode(tag, contentlet.getInode(), TAGS_FIELD);
        final UpdateTagForm form = new UpdateTagForm.Builder()
                .tagName(tag.getTagName() + "-renamed").siteId(Host.SYSTEM_HOST).build();

        assertThrows(ForbiddenException.class, () -> createTagResource(user).updateTag(
                tagsRequest(), new MockHttpResponse(), tag.getTagId(), null, form));
        assertEquals(tag.getTagName(), tagAPI.getTagByTagId(tag.getTagId()).getTagName());
    }

    /**
     * Given: a Tags portlet user reads the tags stored under another user's id as the inode
     * Expected: 403
     */
    @Test
    public void test_findTagsByInode_otherUserInode_shouldBeForbidden() throws Exception {
        final User user = fixtures.backEndUser(PortletID.TAGS.toString());
        final User other = fixtures.backEndUser();
        tagAPI.addUserTagInode(fixtures.tag("user-inode-read"), other.getUserId());

        assertThrows(ForbiddenException.class, () -> createTagResource(user).findTagsByInode(
                tagsRequest(), new MockHttpResponse(), other.getUserId()));
    }

    /**
     * Given: a Tags portlet user links a tag to another user's id as the inode
     * Expected: 403 and the other user gets no tag
     */
    @Test
    public void test_linkTagsAndInode_otherUserInode_shouldBeForbidden() throws Exception {
        final User user = fixtures.backEndUser(PortletID.TAGS.toString());
        final User other = fixtures.backEndUser();
        final Tag tag = fixtures.tag("user-inode-link");

        assertThrows(ForbiddenException.class, () -> createTagResource(user).linkTagsAndInode(
                tagsRequest(), new MockHttpResponse(), tag.getTagId(), other.getUserId()));
        assertTrue(tagAPI.getTagInodesByInode(other.getUserId()).isEmpty());
    }

    /**
     * Given: a user with the Tags and Users portlets creates a tag whose owner is a contentlet inode
     * Expected: 403 and the content gets no tag
     */
    @Test
    public void test_createTags_contentInodeAsOwner_shouldBeForbidden() throws Exception {
        final User user = fixtures.backEndUser(PortletID.TAGS.toString(), PortletID.USERS.toString());
        final Contentlet contentlet = fixtures.contentWithPermission(user, 0);
        final String tagName = "content-owner-" + UUIDGenerator.shorty();

        try {
            assertThrows(ForbiddenException.class, () -> createTagResource(user).createTags(
                    tagsRequest(), new MockHttpResponse(),
                    List.of(new TagForm(tagName, Host.SYSTEM_HOST, contentlet.getInode(), null))));
        } finally {
            cleanup(tagName, Host.SYSTEM_HOST);
        }
        assertTrue(tagAPI.getTagInodesByInode(contentlet.getInode()).isEmpty());
    }

    private static HttpServletRequest tagsRequest() {
        final HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getRequestURI()).thenReturn("/api/v2/tags");
        return request;
    }

    private TagResource createTagResource() {
        return createTagResource(systemUser);
    }

    private TagResource createTagResource(final User user) {
        final WebResource webResource = mock(WebResource.class);
        final InitDataObject initDataObject = mock(InitDataObject.class);
        when(initDataObject.getUser()).thenReturn(user);
        when(webResource.init(any(WebResource.InitBuilder.class))).thenReturn(initDataObject);

        return new TagResource(
                tagAPI,
                APILocator.getHostAPI(),
                APILocator.getFolderAPI(),
                webResource
        );
    }

    private Host createSiteWithTagStorage(final String tagStorageId) throws Exception {
        final Host site = new SiteDataGen().nextPersisted();
        site.setTagStorage(tagStorageId);
        APILocator.getHostAPI().save(site, systemUser, false);
        return site;
    }

    /**
     * Reads a StreamingOutput response into a UTF-8 string.
     */
    private String streamToString(final Response resp) throws Exception {
        final StreamingOutput streaming = (StreamingOutput) resp.getEntity();
        final ByteArrayOutputStream baos = new ByteArrayOutputStream();
        streaming.write(baos);
        return baos.toString(StandardCharsets.UTF_8);
    }

    /**
     * Builds a CSV string with "Tag Name,Host ID" header and one row per tag name.
     */
    private String buildCsv(final List<String> tagNames, final String hostId) {
        final StringBuilder sb = new StringBuilder(String.format("Tag Name,Host ID%n"));
        for (final String name : tagNames) {
            sb.append(String.format("\"%s\",\"%s\"%n", name, hostId));
        }
        return sb.toString();
    }

    private FormDataMultiPart createMultipartWithCsv(final String csvContent) throws Exception {
        final File tempDir = Files.createTempDirectory("tmp_upload_test").toFile();
        tempDir.deleteOnExit();
        final File csvFile = new File(tempDir, "tags-import.csv");
        csvFile.deleteOnExit();
        Files.write(csvFile.toPath(), csvContent.getBytes(StandardCharsets.UTF_8));

        final InputStream fileInputStream = Files.newInputStream(csvFile.toPath());
        final FormDataBodyPart bodyPart = mock(FormDataBodyPart.class);
        when(bodyPart.getEntityAs(InputStream.class)).thenReturn(fileInputStream);

        final ContentDisposition disposition = ContentDisposition
                .type("form-data")
                .fileName("tags-import.csv")
                .build();
        when(bodyPart.getContentDisposition()).thenReturn(disposition);

        final FormDataMultiPart multipart = mock(FormDataMultiPart.class);
        when(multipart.getFields("file")).thenReturn(List.of(bodyPart));
        when(multipart.getBodyParts()).thenReturn(List.of(bodyPart));

        return multipart;
    }

    private void cleanup(final String tagName, final String hostId) {
        try {
            final Tag tag = tagAPI.getTagByNameAndHost(tagName, hostId);
            if (tag != null) {
                tagAPI.deleteTag(tag.getTagId());
            }
        } catch (Exception e) {
            // Ignore cleanup errors
        }
    }
}
