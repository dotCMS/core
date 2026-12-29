package com.dotcms.rest.api.v1.content;

import com.dotcms.test.util.ApiTokenTestUtils;
import org.junit.ClassRule;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;

import com.dotcms.contenttype.model.field.Field;
import com.dotcms.contenttype.model.field.ImmutableCategoryField;
import com.dotcms.contenttype.model.field.RelationshipField;
import com.dotcms.contenttype.model.type.ContentType;
import com.dotcms.datagen.CategoryDataGen;
import com.dotcms.datagen.ContainerDataGen;
import com.dotcms.datagen.ContentTypeDataGen;
import com.dotcms.datagen.ContentletDataGen;
import com.dotcms.datagen.FieldDataGen;
import com.dotcms.datagen.FieldVariableDataGen;
import com.dotcms.datagen.FolderDataGen;
import com.dotcms.datagen.HTMLPageDataGen;
import com.dotcms.datagen.PersonaDataGen;
import com.dotcms.datagen.SiteDataGen;
import com.dotcms.datagen.StructureDataGen;
import com.dotcms.datagen.TemplateDataGen;
import com.dotcms.datagen.TestDataUtils;
import com.dotcms.datagen.TestUserUtils;
import com.dotcms.datagen.UserDataGen;
import com.dotcms.datagen.VariantDataGen;
import com.dotcms.mock.request.MockAttributeRequest;
import com.dotcms.mock.request.MockHeaderRequest;
import com.dotcms.mock.request.MockHttpRequestIntegrationTest;
import com.dotcms.mock.request.MockSessionRequest;
import com.dotcms.rest.AnonymousAccess;
import com.dotcms.rest.CountView;
import com.dotcms.rest.ResponseEntityCountView;
import com.dotcms.rest.ResponseEntityPaginatedDataView;
import com.dotcms.rest.ResponseEntityView;
import com.dotcms.rest.SearchView;
import com.dotcms.util.ContentSearchLimit;
import com.dotcms.util.IntegrationTestInitService;
import com.dotcms.variant.VariantAPI;
import com.dotcms.variant.model.Variant;
import com.dotmarketing.beans.Host;
import com.dotmarketing.beans.MultiTree;
import com.dotmarketing.beans.Permission;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.CacheLocator;
import com.dotmarketing.business.DotValidationException;
import com.dotmarketing.business.PermissionAPI;
import com.dotmarketing.exception.DoesNotExistException;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.portlets.categories.model.Category;
import com.dotmarketing.portlets.containers.model.Container;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.portlets.contentlet.model.IndexPolicy;
import com.dotmarketing.portlets.folders.model.Folder;
import com.dotmarketing.portlets.htmlpageasset.model.HTMLPageAsset;
import com.dotmarketing.portlets.languagesmanager.model.Language;
import com.dotmarketing.portlets.personas.model.Persona;
import com.dotmarketing.portlets.structure.model.Relationship;
import com.dotmarketing.portlets.structure.model.Structure;
import com.dotmarketing.portlets.templates.model.Template;
import com.dotmarketing.servlets.ServletTestUtils;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.UUIDGenerator;
import com.dotmarketing.util.WebKeys.Relationship.RELATIONSHIP_CARDINALITY;
import com.dotmarketing.util.json.JSONArray;
import com.liferay.portal.model.User;
import com.liferay.util.StringPool;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.ws.rs.core.Response;
import javax.ws.rs.core.Response.Status;
import org.apache.velocity.exception.ResourceNotFoundException;
import org.junit.BeforeClass;
import org.junit.Test;

/**
 * Integration tests for {@link ContentResource} (v1 endpoint: /api/v1/content).
 */
public class ContentResourceIntegrationTest {

    @ClassRule
    public static final ApiTokenTestUtils TOKEN_UTILS = new ApiTokenTestUtils();

    private static User systemUser;

    @BeforeClass
    public static void prepare() throws Exception {
        IntegrationTestInitService.getInstance().init();
        systemUser = APILocator.getUserAPI().getSystemUser();
    }

    /**
     * Method to test: {@link ContentResource#getContent}
     * <p>
     * Given scenario:
     * <ul>
     *     <li>Parent content type with a relationship field to a child content type</li>
     *     <li>Child content exists ONLY in default language (EN)</li>
     *     <li>Parent content exists ONLY in default language (EN), related to the child</li>
     *     <li>DEFAULT_CONTENT_TO_DEFAULT_LANGUAGE is enabled (fallback active)</li>
     *     <li>Request the parent with a non-default language (Spanish) and depth=1</li>
     * </ul>
     * <p>
     * Expected result: The parent should resolve via fallback to the default language,
     * and the relationship should be hydrated using the contentlet's actual language (EN),
     * returning the related child content correctly.
     * <p>
     * Before the fix, the relationship was hydrated using the request's language (Spanish),
     * which could fail to find the related content in that language.
     */
    @Test
    public void test_getContent_withFallbackLanguage_shouldHydrateRelationshipsWithContentletLanguage()
            throws Exception {

        final Language defaultLanguage = APILocator.getLanguageAPI().getDefaultLanguage();
        final Language spanishLanguage = TestDataUtils.getSpanishLanguage();

        // Save original config and enable fallback
        final boolean originalConfig = Config.getBooleanProperty(
                "DEFAULT_CONTENT_TO_DEFAULT_LANGUAGE", false);
        Config.setProperty("DEFAULT_CONTENT_TO_DEFAULT_LANGUAGE", true);

        try {
            // Create child content type (simple: title)
            final ContentType childContentType = new ContentTypeDataGen()
                    .fields(List.of(
                            new FieldDataGen().name("Title")
                                    .velocityVarName("title").next()
                    ))
                    .nextPersisted();

            // Create parent content type with relationship field to child
            final ContentType parentContentType = new ContentTypeDataGen()
                    .fields(List.of(
                            new FieldDataGen().name("Title")
                                    .velocityVarName("title").next(),
                            new FieldDataGen().type(RelationshipField.class)
                                    .name("Children")
                                    .velocityVarName("children")
                                    .relationType(childContentType.variable())
                                    .values(String.valueOf(
                                            RELATIONSHIP_CARDINALITY.ONE_TO_MANY.ordinal()))
                                    .next()
                    ))
                    .nextPersisted();

            // Get the relationship object
            final com.dotcms.contenttype.model.field.Field relationshipField =
                    parentContentType.fields(RelationshipField.class).get(0);
            final Relationship relationship = APILocator.getRelationshipAPI()
                    .getRelationshipFromField(relationshipField, systemUser);

            // Create child content in default language (EN) only
            final Contentlet childEN = new ContentletDataGen(childContentType.id())
                    .languageId(defaultLanguage.getId())
                    .setProperty("title", "Child EN Title")
                    .nextPersisted();

            // Create parent content in default language (EN) with relationship to child
            Contentlet parentEN = new ContentletDataGen(parentContentType.id())
                    .languageId(defaultLanguage.getId())
                    .setProperty("title", "Parent EN Title")
                    .next();
            parentEN.setIndexPolicy(IndexPolicy.FORCE);
            parentEN = APILocator.getContentletAPI().checkin(parentEN,
                    Map.of(relationship, List.of(childEN)), systemUser, false);

            // Create new ContentResource instance (gets fresh Lazy config evaluation)
            final ContentResource contentResource = new ContentResource();

            // Build request with admin auth
            final HttpServletRequest request = createAuthenticatedRequest();
            final HttpServletResponse response = mock(HttpServletResponse.class);

            // Request the parent with SPANISH language and depth=1
            // Parent doesn't exist in Spanish -> fallback to EN
            // Fix ensures relationships are hydrated with EN (contentlet's language),
            // not Spanish (request's language)
            final Response endpointResponse = contentResource.getContent(
                    request, response,
                    parentEN.getIdentifier(),
                    String.valueOf(spanishLanguage.getId()),
                    "DEFAULT",
                    1);

            // Verify the response is successful
            assertEquals(Status.OK.getStatusCode(), endpointResponse.getStatus());

            // Extract the contentlet map from the response
            @SuppressWarnings("unchecked")
            final ResponseEntityView<Map<String, Object>> entityView =
                    (ResponseEntityView<Map<String, Object>>) endpointResponse.getEntity();
            final Map<String, Object> contentletMap = entityView.getEntity();

            assertNotNull("Response map should not be null", contentletMap);

            // Verify the contentlet resolved in default language (EN)
            assertEquals("Contentlet should be in default language",
                    defaultLanguage.getId(),
                    Long.parseLong(contentletMap.get("languageId").toString()));

            // Verify the relationship field is present and contains the child
            final Object relationshipValue = contentletMap.get(relationshipField.variable());
            assertNotNull("Relationship field should be present in response",
                    relationshipValue);

            assertTrue("Relationship value should be a list",
                    relationshipValue instanceof List);

            @SuppressWarnings("unchecked")
            final List<Map<String, Object>> relatedItems =
                    (List<Map<String, Object>>) relationshipValue;
            assertEquals("Should have one related child", 1, relatedItems.size());

            final Map<String, Object> relatedChild = relatedItems.get(0);
            assertEquals("Related child should have the correct identifier",
                    childEN.getIdentifier(), relatedChild.get("identifier"));
            assertEquals("Related child should be in default language",
                    defaultLanguage.getId(),
                    Long.parseLong(relatedChild.get("languageId").toString()));

        } finally {
            Config.setProperty("DEFAULT_CONTENT_TO_DEFAULT_LANGUAGE", originalConfig);
        }
    }

    /**
     * Method to test: {@link ContentResource#getContent}
     * <p>
     * Given scenario:
     * <ul>
     *     <li>Parent content type with a relationship field to a child content type</li>
     *     <li>Child content exists in both EN and ES</li>
     *     <li>Parent content exists in both EN and ES, related to the child</li>
     *     <li>Request the parent with Spanish language and depth=1</li>
     * </ul>
     * <p>
     * Expected result: The parent should resolve in Spanish, and the relationship
     * should return the Spanish version of the related child.
     */
    @Test
    public void test_getContent_withMultiLanguageContent_shouldReturnRelationshipsInRequestedLanguage()
            throws Exception {

        final Language defaultLanguage = APILocator.getLanguageAPI().getDefaultLanguage();
        final Language spanishLanguage = TestDataUtils.getSpanishLanguage();

        // Create child content type
        final ContentType childContentType = new ContentTypeDataGen()
                .fields(List.of(
                        new FieldDataGen().name("Title")
                                .velocityVarName("title").next()
                ))
                .nextPersisted();

        // Create parent content type with relationship field to child
        final ContentType parentContentType = new ContentTypeDataGen()
                .fields(List.of(
                        new FieldDataGen().name("Title")
                                .velocityVarName("title").next(),
                        new FieldDataGen().type(RelationshipField.class)
                                .name("Children")
                                .velocityVarName("children")
                                .relationType(childContentType.variable())
                                .values(String.valueOf(
                                        RELATIONSHIP_CARDINALITY.ONE_TO_MANY.ordinal()))
                                .next()
                ))
                .nextPersisted();

        // Get the relationship object
        final com.dotcms.contenttype.model.field.Field relationshipField =
                parentContentType.fields(RelationshipField.class).get(0);
        final Relationship relationship = APILocator.getRelationshipAPI()
                .getRelationshipFromField(relationshipField, systemUser);

        // Create child content in EN
        final Contentlet childEN = new ContentletDataGen(childContentType.id())
                .languageId(defaultLanguage.getId())
                .setProperty("title", "Child EN Title")
                .nextPersisted();

        // Create child content in ES (same identifier, different language)
        final Contentlet childESCheckout = ContentletDataGen.checkout(childEN);
        childESCheckout.setLanguageId(spanishLanguage.getId());
        childESCheckout.setProperty("title", "Child ES Title");
        final Contentlet childES = ContentletDataGen.checkin(childESCheckout);

        // Create parent content in EN with relationship to child
        Contentlet parentEN = new ContentletDataGen(parentContentType.id())
                .languageId(defaultLanguage.getId())
                .setProperty("title", "Parent EN Title")
                .next();
        parentEN.setIndexPolicy(IndexPolicy.FORCE);
        parentEN = APILocator.getContentletAPI().checkin(parentEN,
                Map.of(relationship, List.of(childEN)), systemUser, false);

        // Create parent content in ES with relationship to child ES
        Contentlet parentESCheckout = ContentletDataGen.checkout(parentEN);
        parentESCheckout.setLanguageId(spanishLanguage.getId());
        parentESCheckout.setProperty("title", "Parent ES Title");
        parentESCheckout.setIndexPolicy(IndexPolicy.FORCE);
        final Contentlet parentES = APILocator.getContentletAPI().checkin(parentESCheckout,
                Map.of(relationship, List.of(childES)), systemUser, false);

        final ContentResource contentResource = new ContentResource();
        final HttpServletRequest request = createAuthenticatedRequest();
        final HttpServletResponse response = mock(HttpServletResponse.class);

        // Request the parent with Spanish language and depth=1
        final Response endpointResponse = contentResource.getContent(
                request, response,
                parentEN.getIdentifier(),
                String.valueOf(spanishLanguage.getId()),
                "DEFAULT",
                1);

        assertEquals(Status.OK.getStatusCode(), endpointResponse.getStatus());

        @SuppressWarnings("unchecked")
        final ResponseEntityView<Map<String, Object>> entityView =
                (ResponseEntityView<Map<String, Object>>) endpointResponse.getEntity();
        final Map<String, Object> contentletMap = entityView.getEntity();

        assertNotNull("Response map should not be null", contentletMap);

        // Verify the contentlet resolved in Spanish
        assertEquals("Contentlet should be in Spanish",
                spanishLanguage.getId(),
                Long.parseLong(contentletMap.get("languageId").toString()));

        // Verify the relationship returns the Spanish child
        final Object relationshipValue = contentletMap.get(relationshipField.variable());
        assertNotNull("Relationship field should be present", relationshipValue);
        assertTrue("Relationship value should be a list",
                relationshipValue instanceof List);

        @SuppressWarnings("unchecked")
        final List<Map<String, Object>> relatedItems =
                (List<Map<String, Object>>) relationshipValue;
        assertEquals("Should have one related child", 1, relatedItems.size());

        final Map<String, Object> relatedChild = relatedItems.get(0);
        assertEquals("Related child should have correct identifier",
                childEN.getIdentifier(), relatedChild.get("identifier"));
        assertEquals("Related child should be in Spanish",
                spanishLanguage.getId(),
                Long.parseLong(relatedChild.get("languageId").toString()));
    }

    /**
     * Method to test: {@link ContentResource#getContentletReferences}
     * <p>
     * Given scenario:
     * <ul>
     *     <li>A contentlet in Spanish is placed on two different pages inside the same
     *     container</li>
     *     <li>The first placement has no explicit personalization (default visitor)</li>
     *     <li>The second placement is tied to a specific Persona</li>
     * </ul>
     * <p>
     * Expected result: Both {@link ContentReferenceView} entries are returned with the correct
     * page identifier, container inode, and personaName. The default-visitor entry carries a
     * non-null "Default Visitor" label, and the persona entry carries the persona's display
     * name. This guards against the key-mismatch bug where the API layer stored the value under
     * {@code "persona"} while the resource layer read {@code "personaName"}, causing
     * {@code personaName} to always be {@code null}.
     */
    @Test
    public void test_getContentletReferences_allFieldsPopulated() throws Exception {
        final Language spanish = TestDataUtils.getSpanishLanguage();

        final String uuid = UUIDGenerator.generateUuid();
        final Structure structure = new StructureDataGen().nextPersisted();
        final Container container = new ContainerDataGen()
                .withStructure(structure, "").nextPersisted();
        final Template template = new TemplateDataGen()
                .withContainer(container.getIdentifier(), uuid).nextPersisted();
        final Folder folder = new FolderDataGen().nextPersisted();

        final HTMLPageAsset pageDefault = new HTMLPageDataGen(folder, template)
                .languageId(spanish.getId()).nextPersisted();
        final HTMLPageAsset pagePersona = new HTMLPageDataGen(folder, template)
                .languageId(spanish.getId()).nextPersisted();

        final Contentlet content = new ContentletDataGen(structure.getInode())
                .languageId(spanish.getId()).nextPersisted();

        final Persona persona = new PersonaDataGen()
                .keyTag(UUIDGenerator.shorty()).nextPersisted();
        final String personalization = Persona.DOT_PERSONA_PREFIX_SCHEME
                + StringPool.COLON + persona.getKeyTag();

        // default-visitor reference (no explicit personalization)
        APILocator.getMultiTreeAPI().saveMultiTree(new MultiTree(
                pageDefault.getIdentifier(), container.getIdentifier(),
                content.getIdentifier(), uuid, 0));

        // persona-specific reference
        APILocator.getMultiTreeAPI().saveMultiTree(new MultiTree(
                pagePersona.getIdentifier(), container.getIdentifier(),
                content.getIdentifier(), uuid, 0, personalization));

        final ContentResource contentResource = new ContentResource();
        final HttpServletRequest request = createAuthenticatedRequest();
        final HttpServletResponse response = mock(HttpServletResponse.class);

        final ResponseEntityContentReferenceListView entityView =
                contentResource.getContentletReferences(
                        request, response,
                        content.getInode(),
                        String.valueOf(spanish.getId()));

        final List<ContentReferenceView> views = entityView.getEntity();

        assertNotNull(views);
        assertEquals("Expected two references (default + persona)", 2, views.size());

        final ContentReferenceView defaultView = views.stream()
                .filter(v -> pageDefault.getIdentifier().equals(v.getPage().getIdentifier()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Default-visitor reference not found"));

        // page
        assertEquals(pageDefault.getIdentifier(), defaultView.getPage().getIdentifier());
        // container
        assertEquals(container.getInode(),
                defaultView.getContainer().getContainer().getInode());
        // personaName — must be non-null (was always null before the key-mismatch fix)
        assertNotNull("personaName must not be null for default-visitor reference",
                defaultView.getPersonaName());
        assertFalse("personaName must not be blank for default-visitor reference",
                defaultView.getPersonaName().isBlank());

        final ContentReferenceView personaView = views.stream()
                .filter(v -> pagePersona.getIdentifier().equals(v.getPage().getIdentifier()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Persona reference not found"));

        // page
        assertEquals(pagePersona.getIdentifier(), personaView.getPage().getIdentifier());
        // container
        assertEquals(container.getInode(),
                personaView.getContainer().getContainer().getInode());
        // personaName — must equal the persisted persona's display name
        assertEquals("personaName must match persona display name",
                persona.getName(), personaView.getPersonaName());
    }

    // -------------------------------------------------------------------------
    // Tests for GET /{inodeOrIdentifier}/references
    // -------------------------------------------------------------------------

    /**
     * Method to test: {@link ContentResource#getContentletReferences}
     * <p>
     * Given scenario:
     * <ul>
     *     <li>A contentlet is created in Spanish</li>
     *     <li>The contentlet is not placed on any page (no MultiTree entries)</li>
     * </ul>
     * <p>
     * Expected result: The endpoint returns a non-null empty list.
     */
    @Test
    public void test_getContentletReferences_noReferences_returnsEmptyList() throws Exception {
        final Language spanish = TestDataUtils.getSpanishLanguage();
        final Structure structure = new StructureDataGen().nextPersisted();
        final Contentlet content = new ContentletDataGen(structure.getInode())
                .languageId(spanish.getId()).nextPersisted();

        final List<ContentReferenceView> views = new ContentResource()
                .getContentletReferences(
                        createAuthenticatedRequest(), mock(HttpServletResponse.class),
                        content.getInode(), String.valueOf(spanish.getId()))
                .getEntity();

        assertNotNull("Result must not be null even when empty", views);
        assertTrue("Expected empty list when content has no references", views.isEmpty());
    }

    /**
     * Method to test: {@link ContentResource#getContentletReferences}
     * <p>
     * Given scenario:
     * <ul>
     *     <li>English contentlet is placed on an English page</li>
     *     <li>The endpoint is called with {@code ?language=<englishId>}</li>
     * </ul>
     * <p>
     * Expected result: The reference is returned and the page identifier matches the placed page.
     * This verifies that the {@code ?language} query parameter is wired into the language filter.
     */
    @Test
    public void test_getContentletReferences_englishContentAndPage_withLanguageParam_returnsReference()
            throws Exception {
        final Language english = APILocator.getLanguageAPI().getDefaultLanguage();
        final String uuid = UUIDGenerator.generateUuid();
        final Structure structure = new StructureDataGen().nextPersisted();
        final Container container = new ContainerDataGen()
                .withStructure(structure, "").nextPersisted();
        final Template template = new TemplateDataGen()
                .withContainer(container.getIdentifier(), uuid).nextPersisted();
        final Folder folder = new FolderDataGen().nextPersisted();
        final HTMLPageAsset page = new HTMLPageDataGen(folder, template)
                .languageId(english.getId()).nextPersisted();
        final Contentlet content = new ContentletDataGen(structure.getInode())
                .languageId(english.getId()).nextPersisted();

        APILocator.getMultiTreeAPI().saveMultiTree(new MultiTree(
                page.getIdentifier(), container.getIdentifier(),
                content.getIdentifier(), uuid, 0));

        final List<ContentReferenceView> views = new ContentResource()
                .getContentletReferences(
                        createAuthenticatedRequest(), mock(HttpServletResponse.class),
                        content.getInode(), String.valueOf(english.getId()))
                .getEntity();

        assertFalse("Expected at least one reference", views.isEmpty());
        assertEquals(page.getIdentifier(), views.get(0).getPage().getIdentifier());
    }

    /**
     * Method to test: {@link ContentResource#getContentletReferences}
     * <p>
     * Given scenario:
     * <ul>
     *     <li>Spanish contentlet is placed on a Spanish page</li>
     *     <li>The endpoint is called with {@code ?language=<spanishId>}</li>
     * </ul>
     * <p>
     * Expected result: The reference is returned and the page identifier matches the placed page.
     * This verifies the {@code ?language} query parameter works for non-default languages.
     */
    @Test
    public void test_getContentletReferences_spanishContentAndPage_withLanguageParam_returnsReference()
            throws Exception {
        final Language spanish = TestDataUtils.getSpanishLanguage();
        final String uuid = UUIDGenerator.generateUuid();
        final Structure structure = new StructureDataGen().nextPersisted();
        final Container container = new ContainerDataGen()
                .withStructure(structure, "").nextPersisted();
        final Template template = new TemplateDataGen()
                .withContainer(container.getIdentifier(), uuid).nextPersisted();
        final Folder folder = new FolderDataGen().nextPersisted();
        final HTMLPageAsset page = new HTMLPageDataGen(folder, template)
                .languageId(spanish.getId()).nextPersisted();
        final Contentlet content = new ContentletDataGen(structure.getInode())
                .languageId(spanish.getId()).nextPersisted();

        APILocator.getMultiTreeAPI().saveMultiTree(new MultiTree(
                page.getIdentifier(), container.getIdentifier(),
                content.getIdentifier(), uuid, 0));

        final List<ContentReferenceView> views = new ContentResource()
                .getContentletReferences(
                        createAuthenticatedRequest(), mock(HttpServletResponse.class),
                        content.getInode(), String.valueOf(spanish.getId()))
                .getEntity();

        assertFalse("Expected at least one reference", views.isEmpty());
        assertEquals(page.getIdentifier(), views.get(0).getPage().getIdentifier());
    }

    /**
     * Method to test: {@link ContentResource#getContentletReferences}
     * <p>
     * Given scenario:
     * <ul>
     *     <li>A page exists only in Spanish</li>
     *     <li>An English contentlet is placed on that Spanish-only page via MultiTree</li>
     *     <li>The endpoint is called for the English contentlet with
     *     {@code ?language=<englishId>}</li>
     * </ul>
     * <p>
     * Expected result: The endpoint returns an empty list because the page language does not
     * match the contentlet language and there is no English fallback page.
     */
    @Test
    public void test_getContentletReferences_languageMismatch_returnsEmptyList() throws Exception {
        final Language english = APILocator.getLanguageAPI().getDefaultLanguage();
        final Language spanish = TestDataUtils.getSpanishLanguage();
        final String uuid = UUIDGenerator.generateUuid();
        final Structure structure = new StructureDataGen().nextPersisted();
        final Container container = new ContainerDataGen()
                .withStructure(structure, "").nextPersisted();
        final Template template = new TemplateDataGen()
                .withContainer(container.getIdentifier(), uuid).nextPersisted();
        final Folder folder = new FolderDataGen().nextPersisted();

        // The page exists only in Spanish
        final HTMLPageAsset spanishPage = new HTMLPageDataGen(folder, template)
                .languageId(spanish.getId()).nextPersisted();
        // The content is in English
        final Contentlet englishContent = new ContentletDataGen(structure.getInode())
                .languageId(english.getId()).nextPersisted();

        // Place the English content on the Spanish page
        APILocator.getMultiTreeAPI().saveMultiTree(new MultiTree(
                spanishPage.getIdentifier(), container.getIdentifier(),
                englishContent.getIdentifier(), uuid, 0));

        final List<ContentReferenceView> views = new ContentResource()
                .getContentletReferences(
                        createAuthenticatedRequest(), mock(HttpServletResponse.class),
                        englishContent.getInode(), String.valueOf(english.getId()))
                .getEntity();

        assertTrue("References should be empty when page language doesn't match content language",
                views.isEmpty());
    }

    /**
     * Method to test: {@link ContentResource#getContentletReferences}
     * <p>
     * Given scenario:
     * <ul>
     *     <li>A page exists only in English (monolingual)</li>
     *     <li>A Spanish contentlet is placed on that English-only page</li>
     *     <li>The endpoint is called for the Spanish contentlet with
     *     {@code ?language=<spanishId>}</li>
     * </ul>
     * <p>
     * Expected result: The endpoint falls back to the English page and returns it in the
     * reference list — the contentlet's language does not have a page of its own but the
     * fallback page exists.
     */
    @Test
    public void test_getContentletReferences_monolingualPage_fallsBackToEnglishPage()
            throws Exception {
        final Language english = APILocator.getLanguageAPI().getDefaultLanguage();
        final Language spanish = TestDataUtils.getSpanishLanguage();
        final String uuid = UUIDGenerator.generateUuid();
        final Structure structure = new StructureDataGen().nextPersisted();
        final Container container = new ContainerDataGen()
                .withStructure(structure, "").nextPersisted();
        final Template template = new TemplateDataGen()
                .withContainer(container.getIdentifier(), uuid).nextPersisted();
        final Folder folder = new FolderDataGen().nextPersisted();

        // Page exists only in English (monolingual)
        final HTMLPageAsset englishPage = new HTMLPageDataGen(folder, template)
                .languageId(english.getId()).nextPersisted();
        final Contentlet spanishContent = new ContentletDataGen(structure.getInode())
                .languageId(spanish.getId()).nextPersisted();

        // Spanish content is placed on the English page
        APILocator.getMultiTreeAPI().saveMultiTree(new MultiTree(
                englishPage.getIdentifier(), container.getIdentifier(),
                spanishContent.getIdentifier(), uuid, 0));

        final List<ContentReferenceView> views = new ContentResource()
                .getContentletReferences(
                        createAuthenticatedRequest(), mock(HttpServletResponse.class),
                        spanishContent.getInode(), String.valueOf(spanish.getId()))
                .getEntity();

        assertFalse("Expected the English fallback page to be returned", views.isEmpty());
        assertEquals(englishPage.getIdentifier(), views.get(0).getPage().getIdentifier());
    }

    /**
     * Method to test: {@link ContentResource#getContentletReferences}
     * <p>
     * Given scenario:
     * <ul>
     *     <li>English contentlet is placed on an English page</li>
     *     <li>The endpoint is called with an empty {@code ?language} parameter (the
     *     {@code @DefaultValue("")} behavior)</li>
     * </ul>
     * <p>
     * Expected result: When the language parameter is empty the endpoint resolves the language
     * from the session (defaulting to English in the test environment) and returns the
     * reference.
     */
    @Test
    public void test_getContentletReferences_noLanguageParam_resolvesFromSession() throws Exception {
        final Language english = APILocator.getLanguageAPI().getDefaultLanguage();
        final String uuid = UUIDGenerator.generateUuid();
        final Structure structure = new StructureDataGen().nextPersisted();
        final Container container = new ContainerDataGen()
                .withStructure(structure, "").nextPersisted();
        final Template template = new TemplateDataGen()
                .withContainer(container.getIdentifier(), uuid).nextPersisted();
        final Folder folder = new FolderDataGen().nextPersisted();
        final HTMLPageAsset page = new HTMLPageDataGen(folder, template)
                .languageId(english.getId()).nextPersisted();
        final Contentlet content = new ContentletDataGen(structure.getInode())
                .languageId(english.getId()).nextPersisted();

        APILocator.getMultiTreeAPI().saveMultiTree(new MultiTree(
                page.getIdentifier(), container.getIdentifier(),
                content.getIdentifier(), uuid, 0));

        // Pass the @DefaultValue("") — session language (default = English) is used instead
        final List<ContentReferenceView> views = new ContentResource()
                .getContentletReferences(
                        createAuthenticatedRequest(), mock(HttpServletResponse.class),
                        content.getInode(), "")
                .getEntity();

        assertFalse("Expected a reference when language resolves from session", views.isEmpty());
        assertEquals(page.getIdentifier(), views.get(0).getPage().getIdentifier());
    }

    /**
     * Method to test: {@link ContentResource#getContentletReferences}
     * <p>
     * Given scenario:
     * <ul>
     *     <li>A Spanish contentlet is placed on the same page and container twice</li>
     *     <li>The first placement uses no explicit personalization (default visitor)</li>
     *     <li>The second placement uses a specific Persona personalization</li>
     * </ul>
     * <p>
     * Expected result: Both references are returned — one with the default-visitor persona name
     * and one with the named persona's display name.
     */
    @Test
    public void test_getContentletReferences_samePageAndContainer_differentPersonas_returnsBoth()
            throws Exception {
        final Language spanish = TestDataUtils.getSpanishLanguage();
        final String uuid = UUIDGenerator.generateUuid();
        final Structure structure = new StructureDataGen().nextPersisted();
        final Container container = new ContainerDataGen()
                .withStructure(structure, "").nextPersisted();
        final Template template = new TemplateDataGen()
                .withContainer(container.getIdentifier(), uuid).nextPersisted();
        final Folder folder = new FolderDataGen().nextPersisted();
        final HTMLPageAsset page = new HTMLPageDataGen(folder, template)
                .languageId(spanish.getId()).nextPersisted();
        final Contentlet content = new ContentletDataGen(structure.getInode())
                .languageId(spanish.getId()).nextPersisted();

        final Persona persona = new PersonaDataGen()
                .keyTag(UUIDGenerator.shorty()).nextPersisted();
        final String personalization = Persona.DOT_PERSONA_PREFIX_SCHEME
                + StringPool.COLON + persona.getKeyTag();

        // Default-visitor entry on the same page+container
        APILocator.getMultiTreeAPI().saveMultiTree(new MultiTree(
                page.getIdentifier(), container.getIdentifier(),
                content.getIdentifier(), uuid, 0));

        // Named-persona entry on the same page+container
        APILocator.getMultiTreeAPI().saveMultiTree(new MultiTree(
                page.getIdentifier(), container.getIdentifier(),
                content.getIdentifier(), uuid, 1, personalization));

        final List<ContentReferenceView> views = new ContentResource()
                .getContentletReferences(
                        createAuthenticatedRequest(), mock(HttpServletResponse.class),
                        content.getInode(), String.valueOf(spanish.getId()))
                .getEntity();

        assertEquals("Both default-visitor and named-persona entries must be returned", 2,
                views.size());
        assertTrue("One entry must carry the named persona's display name",
                views.stream().anyMatch(v -> persona.getName().equals(v.getPersonaName())));
        assertTrue("One entry must carry a non-null default-visitor name",
                views.stream().anyMatch(v -> v.getPersonaName() != null
                        && !persona.getName().equals(v.getPersonaName())));
    }

    /**
     * Method to test: {@link ContentResource#getContentletReferences}
     * <p>
     * Given scenario:
     * <ul>
     *     <li>English contentlet is placed on an English page</li>
     *     <li>The endpoint is called using the contentlet's identifier (not its inode) as the
     *     path parameter</li>
     * </ul>
     * <p>
     * Expected result: The reference is returned. Confirms the path parameter accepts both
     * identifier and inode.
     */
    @Test
    public void test_getContentletReferences_byIdentifier_returnsReference() throws Exception {
        final Language english = APILocator.getLanguageAPI().getDefaultLanguage();
        final String uuid = UUIDGenerator.generateUuid();
        final Structure structure = new StructureDataGen().nextPersisted();
        final Container container = new ContainerDataGen()
                .withStructure(structure, "").nextPersisted();
        final Template template = new TemplateDataGen()
                .withContainer(container.getIdentifier(), uuid).nextPersisted();
        final Folder folder = new FolderDataGen().nextPersisted();
        final HTMLPageAsset page = new HTMLPageDataGen(folder, template)
                .languageId(english.getId()).nextPersisted();
        final Contentlet content = new ContentletDataGen(structure.getInode())
                .languageId(english.getId()).nextPersisted();

        APILocator.getMultiTreeAPI().saveMultiTree(new MultiTree(
                page.getIdentifier(), container.getIdentifier(),
                content.getIdentifier(), uuid, 0));

        // Use identifier instead of inode
        final List<ContentReferenceView> views = new ContentResource()
                .getContentletReferences(
                        createAuthenticatedRequest(), mock(HttpServletResponse.class),
                        content.getIdentifier(), String.valueOf(english.getId()))
                .getEntity();

        assertFalse("Expected a reference when looking up by identifier", views.isEmpty());
        assertEquals(page.getIdentifier(), views.get(0).getPage().getIdentifier());
    }

    /**
     * Method to test: {@link ContentResource#getContentletReferences}
     * <p>
     * Given scenario:
     * <ul>
     *     <li>A random UUID is used as the path parameter — no contentlet with that
     *     inode/identifier exists</li>
     * </ul>
     * <p>
     * Expected result: The endpoint throws {@link DoesNotExistException}, which the JAX-RS
     * exception mapper translates into an HTTP 404 response.
     */
    @Test(expected = DoesNotExistException.class)
    public void test_getContentletReferences_nonExistentId_throwsDoesNotExist() throws Exception {
        new ContentResource().getContentletReferences(
                createAuthenticatedRequest(), mock(HttpServletResponse.class),
                UUIDGenerator.generateUuid(), // random UUID — never persisted
                String.valueOf(APILocator.getLanguageAPI().getDefaultLanguage().getId()));
    }

    /**
     * Method to test: {@link ContentResource#getContentletReferences}
     * <p>
     * Given scenario:
     * <ul>
     *     <li>A limited user is created with only backend and frontend roles (no admin)</li>
     *     <li>A contentlet is created and its individual permissions are overridden to grant
     *     READ only to the system user's role</li>
     *     <li>The endpoint is called authenticated as the limited user</li>
     * </ul>
     * <p>
     * Expected result: The endpoint throws {@link DotSecurityException}, which the JAX-RS
     * exception mapper translates into an HTTP 403 response.
     */
    @Test(expected = DotSecurityException.class)
    public void test_getContentletReferences_noReadPermission_throwsSecurityException()
            throws Exception {
        final Language english = APILocator.getLanguageAPI().getDefaultLanguage();
        final String password = "TestPass" + System.currentTimeMillis() + "!";
        final User limitedUser = new UserDataGen()
                .password(password)
                .roles(TestUserUtils.getBackendRole(), TestUserUtils.getFrontendRole())
                .nextPersisted();

        final Structure structure = new StructureDataGen().nextPersisted();
        final Contentlet content = new ContentletDataGen(structure.getInode())
                .languageId(english.getId()).nextPersisted();

        // Set individual permissions: only admin role gets READ, overriding inherited permissions
        final Permission adminOnlyRead = new Permission(
                content.getPermissionId(),
                APILocator.getRoleAPI().loadRoleByKey(
                        APILocator.getUserAPI().getSystemUser().getUserId()).getId(),
                PermissionAPI.PERMISSION_READ,
                true);
        APILocator.getPermissionAPI().save(adminOnlyRead, content,
                APILocator.systemUser(), false);

        new ContentResource().getContentletReferences(
                createRequestForUser(limitedUser.getEmailAddress(), password),
                mock(HttpServletResponse.class),
                content.getInode(),
                String.valueOf(english.getId()));
    }

    // -------------------------------------------------------------------------
    // Tests for GET /{identifier}/references/count
    // -------------------------------------------------------------------------

    /**
     * Method to test: {@link ContentResource#getAllContentletReferencesCount}
     * <p>
     * Given scenario:
     * <ul>
     *     <li>A contentlet is placed on two different pages (one English, one Spanish) in the
     *     same container</li>
     *     <li>The count endpoint is called with the contentlet's identifier</li>
     * </ul>
     * <p>
     * Expected result: The count is 2 — the endpoint counts every MultiTree entry regardless of
     * language or persona.
     */
    @Test
    public void test_getAllContentletReferencesCount_withReferences_returnsCorrectCount()
            throws Exception {
        final Language english = APILocator.getLanguageAPI().getDefaultLanguage();
        final Language spanish = TestDataUtils.getSpanishLanguage();
        final String uuid = UUIDGenerator.generateUuid();
        final Structure structure = new StructureDataGen().nextPersisted();
        final Container container = new ContainerDataGen()
                .withStructure(structure, "").nextPersisted();
        final Template template = new TemplateDataGen()
                .withContainer(container.getIdentifier(), uuid).nextPersisted();
        final Folder folder = new FolderDataGen().nextPersisted();

        final HTMLPageAsset pageEN = new HTMLPageDataGen(folder, template)
                .languageId(english.getId()).nextPersisted();
        final HTMLPageAsset pageES = new HTMLPageDataGen(folder, template)
                .languageId(spanish.getId()).nextPersisted();

        // Create content with two language versions using the same identifier
        final Contentlet contentEN = new ContentletDataGen(structure.getInode())
                .languageId(english.getId()).nextPersisted();

        APILocator.getMultiTreeAPI().saveMultiTree(new MultiTree(
                pageEN.getIdentifier(), container.getIdentifier(),
                contentEN.getIdentifier(), uuid, 0));
        APILocator.getMultiTreeAPI().saveMultiTree(new MultiTree(
                pageES.getIdentifier(), container.getIdentifier(),
                contentEN.getIdentifier(), uuid, 0));

        final CountView countView = new ContentResource()
                .getAllContentletReferencesCount(
                        createAuthenticatedRequest(), mock(HttpServletResponse.class),
                        contentEN.getIdentifier())
                .getEntity();

        assertEquals("Count must equal the number of MultiTree entries", 2, countView.getCount());
    }

    /**
     * Method to test: {@link ContentResource#getAllContentletReferencesCount}
     * <p>
     * Given scenario:
     * <ul>
     *     <li>A contentlet is created but never placed on any page</li>
     *     <li>The count endpoint is called with the contentlet's identifier</li>
     * </ul>
     * <p>
     * Expected result: The count is 0.
     */
    @Test
    public void test_getAllContentletReferencesCount_noReferences_returnsZero() throws Exception {
        final Language english = APILocator.getLanguageAPI().getDefaultLanguage();
        final Structure structure = new StructureDataGen().nextPersisted();
        final Contentlet content = new ContentletDataGen(structure.getInode())
                .languageId(english.getId()).nextPersisted();

        final CountView countView = new ContentResource()
                .getAllContentletReferencesCount(
                        createAuthenticatedRequest(), mock(HttpServletResponse.class),
                        content.getIdentifier())
                .getEntity();

        assertEquals("Count must be 0 when content has no references", 0, countView.getCount());
    }

    /**
     * Method to test: {@link ContentResource#getAllContentletReferencesCount}
     * <p>
     * Given scenario:
     * <ul>
     *     <li>A random UUID is used as the identifier — no contentlet with that identifier
     *     exists</li>
     * </ul>
     * <p>
     * Expected result: The endpoint returns count = 0. Note that the
     * {@link DoesNotExistException} guard in the resource is unreachable with the current
     * {@code ESContentletAPIImpl} implementation, which always returns
     * {@code Optional.of(count)}, so a non-existent identifier simply resolves to a count of 0
     * rather than a 404.
     */
    @Test
    public void test_getAllContentletReferencesCount_nonExistentIdentifier_returnsZero()
            throws Exception {
        final CountView countView = new ContentResource()
                .getAllContentletReferencesCount(
                        createAuthenticatedRequest(), mock(HttpServletResponse.class),
                        UUIDGenerator.generateUuid()) // never persisted
                .getEntity();

        assertEquals("Count must be 0 for a non-existent identifier", 0, countView.getCount());
    }

    /**
     * Creates an authenticated HttpServletRequest for a specific user.
     */
    private static HttpServletRequest createRequestForUser(final String email,
            final String password) {
        final MockHeaderRequest request = new MockHeaderRequest(
                new MockSessionRequest(
                        new MockAttributeRequest(
                                new MockHttpRequestIntegrationTest("localhost", "/").request()
                        ).request()
                ).request()
        );
        request.setHeader("Authorization",
                TOKEN_UTILS.bearerHeaderForEmail(email));
        return request;
    }

    /**
     * Method to test: {@link ContentResource#getContentletReferences}
     * <p>
     * Given scenario: An unauthenticated (anonymous) HTTP request hits the endpoint,
     * which requires {@code AnonymousAccess.NONE}.
     * <p>
     * Expected result: {@link com.dotcms.rest.exception.SecurityException} is thrown,
     * mapping to HTTP 401 — anonymous callers are rejected before any content lookup.
     */
    @Test(expected = com.dotcms.rest.exception.SecurityException.class)
    public void test_getContentletReferences_anonymousRequest_throwsUnauthorized()
            throws Exception {
        final Language english = APILocator.getLanguageAPI().getDefaultLanguage();
        final Structure structure = new StructureDataGen().nextPersisted();
        final Contentlet content = new ContentletDataGen(structure.getInode())
                .languageId(english.getId()).nextPersisted();

        new ContentResource().getContentletReferences(
                createAnonymousRequest(), mock(HttpServletResponse.class),
                content.getIdentifier(), "");
    }

    /**
     * Method to test: {@link ContentResource#getAllContentletReferencesCount}
     * <p>
     * Given scenario: An unauthenticated (anonymous) HTTP request hits the endpoint,
     * which requires {@code AnonymousAccess.NONE}.
     * <p>
     * Expected result: {@link com.dotcms.rest.exception.SecurityException} is thrown,
     * mapping to HTTP 401 — anonymous callers are rejected before any count lookup.
     */
    @Test(expected = com.dotcms.rest.exception.SecurityException.class)
    public void test_getAllContentletReferencesCount_anonymousRequest_throwsUnauthorized()
            throws Exception {
        final Language english = APILocator.getLanguageAPI().getDefaultLanguage();
        final Structure structure = new StructureDataGen().nextPersisted();
        final Contentlet content = new ContentletDataGen(structure.getInode())
                .languageId(english.getId()).nextPersisted();

        new ContentResource().getAllContentletReferencesCount(
                createAnonymousRequest(), mock(HttpServletResponse.class),
                content.getIdentifier());
    }

    /**
     * Method to test: {@link ContentResource#getPushHistory}
     * <p>
     * Given scenario: a contentlet that has been archived.
     * <p>
     * Expected result: the push history is returned (empty, since it was never pushed)
     * instead of a 404. Archived content still exists and is still editable, so the
     * New Edit Content sidebar must be able to load its push history (#37719).
     */
    @Test
    public void test_getPushHistory_archivedContent_returnsHistory() throws Exception {
        final Language english = APILocator.getLanguageAPI().getDefaultLanguage();
        final Structure structure = new StructureDataGen().nextPersisted();
        final Contentlet content = new ContentletDataGen(structure.getInode())
                .languageId(english.getId()).nextPersisted();
        ContentletDataGen.archive(content);

        final ResponseEntityPaginatedDataView response = new ContentResource().getPushHistory(
                createAuthenticatedRequest(), mock(HttpServletResponse.class),
                content.getIdentifier(), 40, 1);

        assertNotNull(response);
        assertNotNull(response.getEntity());
        assertTrue(((List<?>) response.getEntity()).isEmpty());
    }

    /**
     * Method to test: {@link ContentResource#getPushHistory}
     * <p>
     * Given scenario: an identifier that does not belong to any contentlet.
     * <p>
     * Expected result: the endpoint still answers "not found" — including archived content
     * in the lookup must not make unknown identifiers look valid.
     */
    @Test(expected = ResourceNotFoundException.class)
    public void test_getPushHistory_unknownIdentifier_throwsNotFound() throws Exception {
        new ContentResource().getPushHistory(
                createAuthenticatedRequest(), mock(HttpServletResponse.class),
                UUIDGenerator.generateUuid(), 40, 1);
    }

    /**
     * Method to test: {@link ContentResource#canLockContent}
     * <p>
     * Given scenario: a published contentlet readable by anonymous visitors, a front-end user
     * and a back-end user, locked by another back-end user.
     * <p>
     * Expected result: anonymous and front-end callers get the lock state without the lock
     * owner; the back-end caller gets the owner's id and the owner's full name as a String.
     */
    @Test
    public void test_canLockContent_lockOwnerOnlyForBackendCallers() throws Exception {
        final Language english = APILocator.getLanguageAPI().getDefaultLanguage();
        final String password = "TestPass" + System.currentTimeMillis() + "!";
        User owner = null;
        User backendCaller = null;
        User frontendCaller = null;
        Structure structure = null;
        Contentlet content = null;
        try {
            owner = new UserDataGen().firstName("Lock").lastName("Owner")
                    .roles(TestUserUtils.getBackendRole()).nextPersisted();
            backendCaller = new UserDataGen().password(password)
                    .roles(TestUserUtils.getBackendRole()).nextPersisted();
            frontendCaller = new UserDataGen().password(password)
                    .roles(TestUserUtils.getFrontendRole()).nextPersisted();
            structure = new StructureDataGen().nextPersisted();
            content = ContentletDataGen.publish(new ContentletDataGen(structure.getInode())
                    .languageId(english.getId()).nextPersisted());
            final PermissionAPI permissionAPI = APILocator.getPermissionAPI();
            permissionAPI.save(new Permission(content.getPermissionId(),
                    APILocator.getRoleAPI().loadCMSAnonymousRole().getId(),
                    PermissionAPI.PERMISSION_READ, true), content, systemUser, false);
            permissionAPI.save(new Permission(content.getPermissionId(),
                    APILocator.getRoleAPI().getUserRole(backendCaller).getId(),
                    PermissionAPI.PERMISSION_READ, true), content, systemUser, false);
            permissionAPI.save(new Permission(content.getPermissionId(),
                    APILocator.getRoleAPI().getUserRole(frontendCaller).getId(),
                    PermissionAPI.PERMISSION_READ, true), content, systemUser, false);
            APILocator.getVersionableAPI().setLocked(content, true, owner);

            final Map<String, Object> anonymousView = new ContentResource().canLockContent(
                    createAnonymousRequest(), mock(HttpServletResponse.class),
                    content.getIdentifier(), "-1").getEntity();
            assertEquals(Boolean.TRUE, anonymousView.get("locked"));
            assertFalse(anonymousView.containsKey("lockedBy"));
            assertFalse(anonymousView.containsKey("lockedByName"));

            final Map<String, Object> frontendView = new ContentResource().canLockContent(
                    createRequestForUser(frontendCaller.getEmailAddress(), password),
                    mock(HttpServletResponse.class), content.getIdentifier(), "-1").getEntity();
            assertEquals(Boolean.TRUE, frontendView.get("locked"));
            assertFalse(frontendView.containsKey("lockedBy"));
            assertFalse(frontendView.containsKey("lockedByName"));

            final Map<String, Object> backendView = new ContentResource().canLockContent(
                    createRequestForUser(backendCaller.getEmailAddress(), password),
                    mock(HttpServletResponse.class), content.getIdentifier(), "-1").getEntity();
            assertEquals(Boolean.TRUE, backendView.get("locked"));
            assertEquals(owner.getUserId(), backendView.get("lockedBy"));
            assertEquals(owner.getFullName(), backendView.get("lockedByName"));
        } finally {
            if (content != null) {
                APILocator.getVersionableAPI().setLocked(content, false, APILocator.systemUser());
                ContentletDataGen.destroy(content, true);
            }
            if (structure != null) {
                StructureDataGen.remove(structure);
            }
            for (final User user : new User[]{owner, backendCaller, frontendCaller}) {
                if (user != null) {
                    UserDataGen.remove(user, true);
                }
            }
        }
    }

    /**
     * Method to test: {@link ContentResource#canLockContent}
     * <p>
     * Given scenario: a site, a back-end user with View, Edit and Publish on it, and another
     * with View and Edit only.
     * <p>
     * Expected result: both may lock it, but only the first gets {@code canPublish} true. The
     * editor needs it because a site has no workflow actions to carry the permission (#39145).
     */
    @Test
    public void test_canLockContent_reportsWhetherTheUserCanPublish() throws Exception {
        final String password = "TestPass" + System.currentTimeMillis() + "!";
        User publisher = null;
        User editor = null;
        Host site = null;
        try {
            publisher = new UserDataGen().password(password)
                    .roles(TestUserUtils.getBackendRole()).nextPersisted();
            editor = new UserDataGen().password(password)
                    .roles(TestUserUtils.getBackendRole()).nextPersisted();
            site = new SiteDataGen().nextPersisted();
            final PermissionAPI permissionAPI = APILocator.getPermissionAPI();
            final int viewAndEdit = PermissionAPI.PERMISSION_READ | PermissionAPI.PERMISSION_EDIT;
            permissionAPI.save(new Permission(site.getPermissionId(),
                    APILocator.getRoleAPI().getUserRole(publisher).getId(),
                    viewAndEdit | PermissionAPI.PERMISSION_PUBLISH, true), site, systemUser, false);
            permissionAPI.save(new Permission(site.getPermissionId(),
                    APILocator.getRoleAPI().getUserRole(editor).getId(),
                    viewAndEdit, true), site, systemUser, false);

            final Map<String, Object> publisherView = new ContentResource().canLockContent(
                    createRequestForUser(publisher.getEmailAddress(), password),
                    mock(HttpServletResponse.class), site.getInode(), "-1").getEntity();
            assertEquals(Boolean.TRUE, publisherView.get("canLock"));
            assertEquals(Boolean.TRUE, publisherView.get("canPublish"));

            final Map<String, Object> editorView = new ContentResource().canLockContent(
                    createRequestForUser(editor.getEmailAddress(), password),
                    mock(HttpServletResponse.class), site.getInode(), "-1").getEntity();
            assertEquals(Boolean.TRUE, editorView.get("canLock"));
            assertEquals(Boolean.FALSE, editorView.get("canPublish"));
        } finally {
            if (site != null) {
                APILocator.getHostAPI().archive(site, systemUser, false);
                APILocator.getHostAPI().delete(site, systemUser, false);
            }
            for (final User user : new User[]{publisher, editor}) {
                if (user != null) {
                    UserDataGen.remove(user, true);
                }
            }
        }
    }

    /**
     * Method to test: {@link ContentResource#getContent}
     * <p>
     * Given scenario: a parent related to a child is loaded through the Content API, then read
     * through the endpoint with {@code depth=1}.
     * <p>
     * Expected result: the response lists the child under the relationship field, and the parent
     * the Content API returns afterwards still has no value for that field.
     */
    @Test
    public void test_getContent_withDepth_leavesContentFromTheApiUnchanged() throws Exception {

        ContentType childContentType = null;
        ContentType parentContentType = null;
        Contentlet child = null;
        Contentlet parent = null;
        try {
            childContentType = new ContentTypeDataGen()
                    .fields(List.of(new FieldDataGen().name("Title").velocityVarName("title").next()))
                    .nextPersisted();
            parentContentType = new ContentTypeDataGen()
                    .fields(List.of(
                            new FieldDataGen().name("Title").velocityVarName("title").next(),
                            new FieldDataGen().type(RelationshipField.class)
                                    .name("Children")
                                    .velocityVarName("children")
                                    .relationType(childContentType.variable())
                                    .values(String.valueOf(
                                            RELATIONSHIP_CARDINALITY.ONE_TO_MANY.ordinal()))
                                    .next()))
                    .nextPersisted();
            final com.dotcms.contenttype.model.field.Field relationshipField =
                    parentContentType.fields(RelationshipField.class).get(0);
            final Relationship relationship = APILocator.getRelationshipAPI()
                    .getRelationshipFromField(relationshipField, systemUser);

            child = new ContentletDataGen(childContentType.id())
                    .setProperty("title", "Child").nextPersisted();
            parent = new ContentletDataGen(parentContentType.id())
                    .setProperty("title", "Parent").next();
            parent.setIndexPolicy(IndexPolicy.FORCE);
            parent = APILocator.getContentletAPI().checkin(parent,
                    Map.of(relationship, List.of(child)), systemUser, false);

            CacheLocator.getContentletCache().remove(parent.getInode());
            final Contentlet loadedBefore = APILocator.getContentletAPI()
                    .find(parent.getInode(), systemUser, false);
            assertFalse(loadedBefore.getMap().containsKey(relationshipField.variable()));

            final Response endpointResponse = new ContentResource().getContent(
                    createAuthenticatedRequest(), mock(HttpServletResponse.class),
                    parent.getIdentifier(),
                    String.valueOf(parent.getLanguageId()),
                    "DEFAULT",
                    1);

            assertEquals(Status.OK.getStatusCode(), endpointResponse.getStatus());
            @SuppressWarnings("unchecked")
            final Map<String, Object> contentletMap =
                    ((ResponseEntityView<Map<String, Object>>) endpointResponse.getEntity()).getEntity();
            @SuppressWarnings("unchecked")
            final List<Map<String, Object>> related =
                    (List<Map<String, Object>>) contentletMap.get(relationshipField.variable());
            assertNotNull(related);
            assertEquals(1, related.size());
            assertEquals(child.getIdentifier(), related.get(0).get("identifier"));

            final Contentlet loadedAfter = APILocator.getContentletAPI()
                    .find(parent.getInode(), systemUser, false);
            assertFalse(loadedAfter.getMap().containsKey(relationshipField.variable()));
        } finally {
            if (null != parent) {
                ContentletDataGen.remove(parent);
            }
            if (null != child) {
                ContentletDataGen.remove(child);
            }
            if (null != parentContentType) {
                ContentTypeDataGen.remove(parentContentType);
            }
            if (null != childContentType) {
                ContentTypeDataGen.remove(childContentType);
            }
        }
    }

    /**
     * Method to test: {@link ContentResource#getContent}
     * <p>
     * Given scenario: a published content that a user can only read although they can edit its
     * content type, another user can edit, and anonymous users can read.
     * <p>
     * Expected result: {@code permissions} lists what each caller can do with the content itself,
     * with and without {@code depth}. The first user may lock the content because of the content
     * type, which is why the editor can't rely on the lock to know the form is read-only (#39178).
     */
    @Test
    public void test_getContent_returnsThePermissionsOfTheCaller() throws Exception {
        final String password = "TestPass" + System.currentTimeMillis() + "!";
        final String previousAnonymousAccess = Config.getStringProperty(
                AnonymousAccess.CONTENT_APIS_ALLOW_ANONYMOUS, AnonymousAccess.NONE.name());
        User reader = null;
        User editor = null;
        ContentType contentType = null;
        Contentlet contentlet = null;
        try {
            Config.setProperty(AnonymousAccess.CONTENT_APIS_ALLOW_ANONYMOUS, AnonymousAccess.READ.name());
            reader = new UserDataGen().password(password)
                    .roles(TestUserUtils.getBackendRole()).nextPersisted();
            editor = new UserDataGen().password(password)
                    .roles(TestUserUtils.getBackendRole()).nextPersisted();
            contentType = new ContentTypeDataGen()
                    .fields(List.of(new FieldDataGen().name("Title").velocityVarName("title").next()))
                    .nextPersisted();
            contentlet = ContentletDataGen.publish(new ContentletDataGen(contentType.id())
                    .setProperty("title", "Permissions").nextPersisted());

            final int readAndEdit = PermissionAPI.PERMISSION_READ | PermissionAPI.PERMISSION_EDIT;
            final String readerRoleId = APILocator.getRoleAPI().getUserRole(reader).getId();
            final PermissionAPI permissionAPI = APILocator.getPermissionAPI();
            permissionAPI.save(new Permission(contentType.getPermissionId(), readerRoleId,
                    readAndEdit, true), contentType, systemUser, false);
            permissionAPI.save(new Permission(contentlet.getPermissionId(), readerRoleId,
                    PermissionAPI.PERMISSION_READ, true), contentlet, systemUser, false);
            permissionAPI.save(new Permission(contentlet.getPermissionId(),
                    APILocator.getRoleAPI().getUserRole(editor).getId(),
                    readAndEdit, true), contentlet, systemUser, false);
            permissionAPI.save(new Permission(contentlet.getPermissionId(),
                    APILocator.getRoleAPI().loadCMSAnonymousRole().getId(),
                    PermissionAPI.PERMISSION_READ, true), contentlet, systemUser, false);

            assertTrue("Edit on the content type is enough to lock the content",
                    APILocator.getContentletAPI().canLock(contentlet, reader));

            for (final int depth : new int[]{-1, 1}) {
                assertEquals(List.of("READ"), permissionsReturnedFor(
                        createRequestForUser(reader.getEmailAddress(), password), contentlet, depth));
                assertEquals(List.of("READ", "WRITE"), permissionsReturnedFor(
                        createRequestForUser(editor.getEmailAddress(), password), contentlet, depth));
                assertEquals(List.of("READ", "WRITE", "PUBLISH", "EDIT_PERMISSIONS"),
                        permissionsReturnedFor(createAuthenticatedRequest(), contentlet, depth));
                assertEquals(List.of("READ"),
                        permissionsReturnedFor(createAnonymousRequest(), contentlet, depth));
            }
        } finally {
            Config.setProperty(AnonymousAccess.CONTENT_APIS_ALLOW_ANONYMOUS, previousAnonymousAccess);
            if (contentlet != null) {
                ContentletDataGen.remove(contentlet);
            }
            if (contentType != null) {
                ContentTypeDataGen.remove(contentType);
            }
            for (final User user : new User[]{reader, editor}) {
                if (user != null) {
                    UserDataGen.remove(user, true);
                }
            }
        }
    }

    /**
     * Method to test: {@link ContentResource#getContent}
     * <p>
     * Given scenario: a user who was given read and publish on a content, but not edit. The
     * permissions screen doesn't allow that combination, but the permissions API does.
     * <p>
     * Expected result: {@code permissions} doesn't list {@code WRITE}, because saving the content
     * would be refused (#39178).
     */
    @Test
    public void test_getContent_doesNotListWriteForAUserWhoCanOnlyPublish() throws Exception {
        final String password = "TestPass" + System.currentTimeMillis() + "!";
        User publisher = null;
        ContentType contentType = null;
        Contentlet contentlet = null;
        try {
            publisher = new UserDataGen().password(password)
                    .roles(TestUserUtils.getBackendRole()).nextPersisted();
            contentType = new ContentTypeDataGen()
                    .fields(List.of(new FieldDataGen().name("Title").velocityVarName("title").next()))
                    .nextPersisted();
            contentlet = ContentletDataGen.publish(new ContentletDataGen(contentType.id())
                    .setProperty("title", "Publish without edit").nextPersisted());
            APILocator.getPermissionAPI().save(new Permission(contentlet.getPermissionId(),
                    APILocator.getRoleAPI().getUserRole(publisher).getId(),
                    PermissionAPI.PERMISSION_READ | PermissionAPI.PERMISSION_PUBLISH, true),
                    contentlet, systemUser, false);

            assertEquals(List.of("READ", "PUBLISH"), permissionsReturnedFor(
                    createRequestForUser(publisher.getEmailAddress(), password), contentlet, -1));
        } finally {
            if (contentlet != null) {
                ContentletDataGen.remove(contentlet);
            }
            if (contentType != null) {
                ContentTypeDataGen.remove(contentType);
            }
            if (publisher != null) {
                UserDataGen.remove(publisher, true);
            }
        }
    }

    /**
     * Method to test: {@link ContentResource#getContent}
     * <p>
     * Given scenario: a published content with a category field that has
     * {@code secondaryPermissionCheck}, and callers without access to the selected category.
     * Anonymous users can read the content and its owner can read and edit it, two cases that are
     * granted before the category is checked. For any other level, that check throws a
     * {@link DotValidationException} instead of answering no.
     * <p>
     * Expected result: the content is still returned, and {@code permissions} lists the levels each
     * caller has, leaving out the ones the check refused (#39178).
     */
    @Test
    public void test_getContent_returnsTheContentWhenTheCategoryCheckRefusesALevel() throws Exception {
        final String unique = String.valueOf(System.currentTimeMillis());
        final String password = "TestPass" + unique + "!";
        final String previousAnonymousAccess = Config.getStringProperty(
                AnonymousAccess.CONTENT_APIS_ALLOW_ANONYMOUS, AnonymousAccess.NONE.name());
        User owner = null;
        Category parentCategory = null;
        Category category = null;
        ContentType contentType = null;
        Contentlet contentlet = null;
        try {
            Config.setProperty(AnonymousAccess.CONTENT_APIS_ALLOW_ANONYMOUS, AnonymousAccess.READ.name());
            owner = new UserDataGen().password(password)
                    .roles(TestUserUtils.getBackendRole()).nextPersisted();
            parentCategory = new CategoryDataGen().setCategoryName("parent" + unique)
                    .setKey("parent" + unique).setCategoryVelocityVarName("parent" + unique)
                    .nextPersisted();
            category = new CategoryDataGen().setCategoryName("child" + unique)
                    .setKey("child" + unique).setCategoryVelocityVarName("child" + unique)
                    .parent(parentCategory).nextPersisted();
            contentType = new ContentTypeDataGen()
                    .fields(List.of(new FieldDataGen().name("Title").velocityVarName("title").next()))
                    .nextPersisted();
            final Field categoryField = new FieldDataGen().type(ImmutableCategoryField.class)
                    .contentTypeId(contentType.id()).name("Topic").velocityVarName("topic")
                    .values(parentCategory.getInode()).nextPersisted();
            new FieldVariableDataGen().key("secondaryPermissionCheck").value("true")
                    .field(categoryField).nextPersisted();
            contentlet = ContentletDataGen.publish(new ContentletDataGen(contentType.id())
                    .setProperty("title", "Restricted category")
                    .setProperty(Contentlet.OWNER_KEY, owner.getUserId())
                    .setProperty(categoryField.variable(), category.getInode())
                    .addCategory(category).nextPersisted());

            final PermissionAPI permissionAPI = APILocator.getPermissionAPI();
            permissionAPI.save(new Permission(contentlet.getPermissionId(),
                    APILocator.getRoleAPI().loadCMSAnonymousRole().getId(),
                    PermissionAPI.PERMISSION_READ, true), contentlet, systemUser, false);
            permissionAPI.save(new Permission(contentlet.getPermissionId(),
                    APILocator.getRoleAPI().loadCMSOwnerRole().getId(),
                    PermissionAPI.PERMISSION_READ | PermissionAPI.PERMISSION_EDIT, true),
                    contentlet, systemUser, false);

            final Contentlet saved = APILocator.getContentletAPI()
                    .find(contentlet.getInode(), systemUser, false);
            final User contentOwner = owner;
            assertEquals(owner.getUserId(), saved.getOwner());
            assertThrows("The category check throws for a level the owner doesn't have",
                    DotValidationException.class, () -> permissionAPI.doesUserHavePermission(
                            saved, PermissionAPI.PERMISSION_PUBLISH, contentOwner, false));

            assertEquals(List.of("READ"),
                    permissionsReturnedFor(createAnonymousRequest(), contentlet, -1));
            assertEquals(List.of("READ", "WRITE"), permissionsReturnedFor(
                    createRequestForUser(owner.getEmailAddress(), password), contentlet, -1));
        } finally {
            Config.setProperty(AnonymousAccess.CONTENT_APIS_ALLOW_ANONYMOUS, previousAnonymousAccess);
            if (contentlet != null) {
                ContentletDataGen.remove(contentlet);
            }
            if (contentType != null) {
                ContentTypeDataGen.remove(contentType);
            }
            if (category != null) {
                CategoryDataGen.delete(category);
            }
            if (parentCategory != null) {
                CategoryDataGen.delete(parentCategory);
            }
            if (owner != null) {
                UserDataGen.remove(owner, true);
            }
        }
    }

    /**
     * Fetches a content through the endpoint and returns the {@code permissions} of the response,
     * checking that they are not also written into the entity.
     *
     * @param request    the request of the caller
     * @param contentlet the {@link Contentlet} to fetch
     * @param depth      the relationship depth to ask for
     * @return the permission names in the response
     */
    private static List<String> permissionsReturnedFor(final HttpServletRequest request,
            final Contentlet contentlet, final int depth) throws Exception {
        final Response response = new ContentResource().getContent(request,
                mock(HttpServletResponse.class), contentlet.getIdentifier(),
                String.valueOf(contentlet.getLanguageId()), "DEFAULT", depth);
        assertEquals(Status.OK.getStatusCode(), response.getStatus());
        @SuppressWarnings("unchecked")
        final ResponseEntityView<Map<String, Object>> view =
                (ResponseEntityView<Map<String, Object>>) response.getEntity();
        assertFalse(view.getEntity().containsKey("permissions"));
        return view.getPermissions();
    }

    /**
     * Creates an unauthenticated (anonymous) HttpServletRequest with no user or auth header.
     */
    private static HttpServletRequest createAnonymousRequest() {
        return new MockAttributeRequest(
                new MockSessionRequest(
                        new MockHttpRequestIntegrationTest("localhost", "/").request()
                ).request()
        ).request();
    }

    /**
     * Method to test: {@link ContentResource#getContent}
     * Given scenario: a published item that also has a published version on a named variant, fetched by an
     * anonymous caller that puts the variant name in the request.
     * Expected result: the version on the default variant is the one returned. The control runs first: a
     * back-end caller naming the same variant does reach the variant's version, so a failure below is about
     * the scope and not about a fixture that never held.
     */
    @Test
    public void test_getContent_anonymousUserNamingAVariant_resolvesOnTheDefaultVariant()
            throws Exception {
        final VariantFixture fixture = createVariantFixture();
        try {
            assertEquals("fixture problem: a back-end caller does not reach the version on the named "
                            + "variant, so there is nothing here for an anonymous caller to reach",
                    fixture.onNamedVariant.getInode(),
                    inodeReturnedFor(createAuthenticatedRequest(),
                            fixture.onDefaultVariant.getIdentifier(), fixture.variant.name()));

            assertEquals("a caller without back-end access must not be able to choose the version the "
                            + "endpoint resolves by naming a variant",
                    fixture.onDefaultVariant.getInode(),
                    inodeReturnedFor(createAnonymousRequest(),
                            fixture.onDefaultVariant.getIdentifier(), fixture.variant.name()));
        } finally {
            ContentletDataGen.destroy(fixture.onDefaultVariant);
        }
    }

    /**
     * Method to test: {@link ContentResource#getContent}
     * Given scenario: the same fixture, with the request naming the inode of the version that lives on the
     * named variant. An inode names one exact version, so the endpoint resolves no variant of its own here.
     * Expected result: the anonymous caller is answered as if that version did not exist, while a back-end
     * caller still reaches it through the same call.
     */
    @Test
    public void test_getContent_anonymousUserNamingAVariantInode_isAnsweredAsAMiss() throws Exception {
        final VariantFixture fixture = createVariantFixture();
        try {
            assertEquals("fixture problem: a version is not reachable by inode at all, so refusing it "
                            + "to another caller proves nothing", fixture.onNamedVariant.getInode(),
                    inodeReturnedFor(createAuthenticatedRequest(), fixture.onNamedVariant.getInode(),
                            VariantAPI.DEFAULT_VARIANT.name()));

            assertThrows("a caller without back-end access must not reach a version on another variant "
                            + "by naming its inode", DoesNotExistException.class,
                    () -> inodeReturnedFor(createAnonymousRequest(), fixture.onNamedVariant.getInode(),
                            VariantAPI.DEFAULT_VARIANT.name()));
        } finally {
            ContentletDataGen.destroy(fixture.onDefaultVariant);
        }
    }

    /**
     * One live item with a second live version on a named variant, readable by the anonymous role, so the
     * only thing separating the two versions is the variant they live on.
     */
    private static final class VariantFixture {
        private final Variant variant;
        private final Contentlet onDefaultVariant;
        private final Contentlet onNamedVariant;

        private VariantFixture(final Variant variant, final Contentlet onDefaultVariant,
                final Contentlet onNamedVariant) {
            this.variant = variant;
            this.onDefaultVariant = onDefaultVariant;
            this.onNamedVariant = onNamedVariant;
        }
    }

    /**
     * Creates the two live versions and lets the anonymous role read them.
     *
     * @return the created fixture
     * @throws Exception if the content cannot be created
     */
    private static VariantFixture createVariantFixture() throws Exception {
        final Variant variant = new VariantDataGen().nextPersisted();
        final Contentlet onDefaultVariant = TestDataUtils.getGenericContentContent(true,
                APILocator.getLanguageAPI().getDefaultLanguage().getId());
        ContentletDataGen.publish(onDefaultVariant);
        final Contentlet onNamedVariant = ContentletDataGen.createNewVersion(onDefaultVariant,
                variant, null);
        ContentletDataGen.publish(onNamedVariant);
        // Keyed by identifier, so the one grant covers both versions
        ServletTestUtils.addAnonymousReadPermission(onDefaultVariant);
        return new VariantFixture(variant, onDefaultVariant, onNamedVariant);
    }

    /**
     * Asks the endpoint for a content item and returns the inode of the version it answered with.
     *
     * @param request the request carrying the caller's credentials, if any
     * @param inodeOrIdentifier what the caller names the content item by
     * @param variantName the variant the request names
     * @return the inode of the version returned
     * @throws DotDataException if the lookup fails
     * @throws DotSecurityException if the caller cannot read the content item
     */
    private static String inodeReturnedFor(final HttpServletRequest request,
            final String inodeOrIdentifier, final String variantName)
            throws DotDataException, DotSecurityException {

        final Response endpointResponse = new ContentResource().getContent(request,
                mock(HttpServletResponse.class), inodeOrIdentifier, StringPool.BLANK, variantName, -1);
        assertEquals(Status.OK.getStatusCode(), endpointResponse.getStatus());

        @SuppressWarnings("unchecked")
        final ResponseEntityView<Map<String, Object>> entityView =
                (ResponseEntityView<Map<String, Object>>) endpointResponse.getEntity();
        return String.valueOf(entityView.getEntity().get("inode"));
    }

    /**
     * Method to test: {@link ContentResource#search}
     * <p>
     * Given scenario: three live items of one type on a site, and a configured maximum of 2 search
     * results; the second page is requested with a page size of 5.
     * <p>
     * Expected result: the page holds the third item, the one right after the first page of 2, so no
     * item is skipped between pages.
     */
    @Test
    public void test_search_perPageAboveTheConfiguredMaximum_pagesWithTheMaximum() throws Exception {
        final Host site = new SiteDataGen().nextPersisted();
        final ContentType type = new ContentTypeDataGen().host(site).nextPersisted();
        final String previous = Config.getStringProperty(ContentSearchLimit.MAX_LIMIT_PROPERTY, null);
        try {
            for (int i = 0; i < 3; i++) {
                new ContentletDataGen(type.id()).host(site).setPolicy(IndexPolicy.WAIT_FOR)
                        .nextPersistedAndPublish();
            }
            final List<String> allInodes = searchInodes(site, type, 1, 3);
            assertEquals("fixture problem: the three items are not all returned", 3, allInodes.size());

            Config.setProperty(ContentSearchLimit.MAX_LIMIT_PROPERTY, "2");
            assertEquals(allInodes.subList(2, 3), searchInodes(site, type, 2, 5));
        } finally {
            Config.setProperty(ContentSearchLimit.MAX_LIMIT_PROPERTY, previous);
            ContentTypeDataGen.remove(type);
            APILocator.getHostAPI().archive(site, systemUser, false);
            APILocator.getHostAPI().delete(site, systemUser, false);
        }
    }

    /**
     * Runs POST /api/v1/content/search on one content type of one site, ordered by identifier so
     * every call pages in the same order, and returns the inodes of the page.
     *
     * @param site the site to search
     * @param type the content type to search
     * @param page the page to ask for
     * @param perPage the page size to ask for
     * @return the inodes returned
     */
    private static List<String> searchInodes(final Host site, final ContentType type, final int page,
            final int perPage) throws Exception {
        final Map<String, Object> systemSearchableFields = new HashMap<>();
        systemSearchableFields.put("siteId", site.getIdentifier());
        systemSearchableFields.put("systemHostContent", false);
        final Map<String, Map<String, Object>> byContentType = new HashMap<>();
        byContentType.put(type.variable(), new HashMap<>());
        final SearchView searchView = new ContentResource().search(createAuthenticatedRequest(),
                mock(HttpServletResponse.class), new ContentSearchForm.Builder()
                        .systemSearchableFields(systemSearchableFields)
                        .searchableFieldsByContentType(byContentType)
                        .orderBy("identifier")
                        .page(page).perPage(perPage).build()).getEntity();
        final JSONArray contentlets = searchView.getJsonObjectView().getJsonObject()
                .optJSONArray("contentlets");
        final List<String> inodes = new ArrayList<>();
        for (int i = 0; contentlets != null && i < contentlets.length(); i++) {
            inodes.add(contentlets.getJSONObject(i).getString("inode"));
        }
        return inodes;
    }

    /**
     * Method to test: {@link ContentResource#pullRelated}
     * <p>
     * Given scenario: a content related to three live contents, and a configured maximum of 2
     * search results.
     * <p>
     * Expected result: a request for 5 related contents with a condition returns 2.
     */
    @Test
    public void test_pullRelated_limitAboveTheConfiguredMaximum_returnsTheMaximum()
            throws Exception {
        final ContentType childType = new ContentTypeDataGen()
                .fields(List.of(new FieldDataGen().name("Title").velocityVarName("title").next()))
                .nextPersisted();
        final ContentType parentType = new ContentTypeDataGen()
                .fields(List.of(
                        new FieldDataGen().name("Title").velocityVarName("title").next(),
                        new FieldDataGen().type(RelationshipField.class).name("Children")
                                .velocityVarName("children").relationType(childType.variable())
                                .values(String.valueOf(RELATIONSHIP_CARDINALITY.ONE_TO_MANY.ordinal()))
                                .next()))
                .nextPersisted();
        final String previous = Config.getStringProperty(ContentSearchLimit.MAX_LIMIT_PROPERTY, null);
        try {
            final List<Contentlet> children = new ArrayList<>();
            for (int i = 0; i < 3; i++) {
                children.add(new ContentletDataGen(childType.id()).setProperty("title", "Child " + i)
                        .setPolicy(IndexPolicy.WAIT_FOR).nextPersistedAndPublish());
            }
            final Relationship relationship = APILocator.getRelationshipAPI().getRelationshipFromField(
                    parentType.fields(RelationshipField.class).get(0), systemUser);
            Contentlet parent = new ContentletDataGen(parentType.id()).setProperty("title", "Parent")
                    .next();
            parent.setIndexPolicy(IndexPolicy.WAIT_FOR);
            parent = APILocator.getContentletAPI().checkin(parent, Map.of(relationship, children),
                    systemUser, false);
            parent.setIndexPolicy(IndexPolicy.WAIT_FOR);
            APILocator.getContentletAPI().publish(parent, systemUser, false);

            Config.setProperty(ContentSearchLimit.MAX_LIMIT_PROPERTY, "2");
            final Response endpointResponse = new ContentResource().pullRelated(
                    createAuthenticatedRequest(), mock(HttpServletResponse.class),
                    new PullRelatedForm.Builder().identifier(parent.getIdentifier())
                            .fieldVariable("children").condition("+live:true").limit(5).build());

            assertEquals(Status.OK.getStatusCode(), endpointResponse.getStatus());
            assertEquals(2, ((List<?>) ((ResponseEntityView<?>) endpointResponse.getEntity())
                    .getEntity()).size());
        } finally {
            Config.setProperty(ContentSearchLimit.MAX_LIMIT_PROPERTY, previous);
            ContentTypeDataGen.remove(parentType);
            ContentTypeDataGen.remove(childType);
        }
    }

    /**
     * Creates an authenticated HttpServletRequest with admin credentials.
     */
    private static HttpServletRequest createAuthenticatedRequest() {
        final MockHeaderRequest request = new MockHeaderRequest(
                new MockSessionRequest(
                        new MockAttributeRequest(
                                new MockHttpRequestIntegrationTest("localhost", "/").request()
                        ).request()
                ).request()
        );
        request.setHeader("Authorization",
                TOKEN_UTILS.adminBearerHeader());
        return request;
    }
}
