package com.dotcms.graphql.datafetcher.page;

import static com.dotcms.datagen.TestDataUtils.getNewsLikeContentType;
import static org.junit.Assert.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.dotcms.contenttype.model.field.Field;
import com.dotcms.contenttype.model.field.RelationshipField;
import com.dotcms.contenttype.model.type.ContentType;
import com.dotcms.datagen.ContentTypeDataGen;
import com.dotcms.datagen.ContentletDataGen;
import com.dotcms.datagen.FieldRelationshipDataGen;
import com.dotcms.datagen.RoleDataGen;
import com.dotcms.datagen.TestDataUtils;
import com.dotcms.datagen.UserDataGen;
import com.dotcms.graphql.DotGraphQLContext;
import com.dotcms.graphql.datafetcher.ContentMapDataFetcher;
import com.dotcms.graphql.datafetcher.RelationshipFieldDataFetcher;
import com.dotcms.util.IntegrationTestInitService;
import com.dotcms.variant.VariantAPI;
import com.dotmarketing.beans.Permission;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.PermissionAPI;
import com.dotmarketing.business.Role;
import com.dotmarketing.business.UserAPI;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.portlets.languagesmanager.model.Language;
import com.liferay.portal.model.User;
import graphql.schema.DataFetchingEnvironment;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Integration tests for {@link ContentMapDataFetcher}.
 * <p>
 * These tests verify that:
 * - Raw fields (ending in "_raw") are preserved as strings
 * - Corresponding base fields are replaced with parsed JSON if they exist
 * - No new base fields are added unless explicitly present in the contentlet
 * - Related content is filtered with the front-end roles of a user who is not a back-end user,
 *   and without them for a back-end user
 */
public class ContentMapDataFetcherTest {

    private static UserAPI userAPI;
    private static User user;
    private static Language defaultLanguage;

    private static ContentType parentType;
    private static ContentType childType;
    private static ContentType grandchildType;
    private static Field parentToChildField;
    private static Field childToGrandchildField;
    private static final List<Contentlet> createdContent = new ArrayList<>();
    private static final List<User> createdUsers = new ArrayList<>();
    private static final List<Role> createdRoles = new ArrayList<>();

    /**
     * Initializes the test environment including default user and language.
     */
    @BeforeClass
    public static void prepare() throws Exception {
        IntegrationTestInitService.getInstance().init();
        userAPI = APILocator.getUserAPI();
        user = userAPI.getSystemUser();
        defaultLanguage = APILocator.getLanguageAPI().getDefaultLanguage();

        grandchildType = new ContentTypeDataGen().nextPersisted();
        childType = new ContentTypeDataGen().nextPersisted();
        parentType = new ContentTypeDataGen().nextPersisted();
        new FieldRelationshipDataGen().parent(childType).child(grandchildType).persist(null);
        new FieldRelationshipDataGen().parent(parentType).child(childType).persist(null);
        parentToChildField = relationshipFieldOf(parentType);
        childToGrandchildField = relationshipFieldOf(childType);
    }

    /**
     * Removes the content, users, roles and content types the relationship tests created.
     *
     * @throws Exception if a content type can't be removed
     */
    @AfterClass
    public static void cleanup() throws Exception {
        createdContent.forEach(ContentletDataGen::remove);
        createdUsers.forEach(UserDataGen::removeReplacingWithAdmin);
        createdRoles.forEach(RoleDataGen::remove);
        for (final ContentType type : new ContentType[]{parentType, childType, grandchildType}) {
            if (type != null) {
                ContentTypeDataGen.remove(type);
            }
        }
    }

    /**
     * Given a contentlet with both `blockEditor_raw` and `blockEditor`, with `blockEditor` hydrated.
     * When fetched through ContentMapDataFetcher,
     * Then the base field is replaced with the parsed JSON object of the `blockEditor`
     */
    @Test
    @SuppressWarnings("unchecked") // safe cast after instanceof check
    public void testMapIncludesRawAndParsedHydratedBlockEditor() throws Exception {
        Contentlet contentlet = TestDataUtils.getNewsContent(true, defaultLanguage.getId(), getNewsLikeContentType().id());
        String rawJson = "{\"foo\": \"bar\"}";
        contentlet.setStringProperty("blockEditor_raw", rawJson);
        contentlet.setStringProperty("blockEditor",
                "{\"type\":\"doc\",\"attrs\":{\"charCount\":4},\"marks\":[{\"type\":\"underline\"},{\"type\":\"bold\"}]}"); // base field pre-exists

        var environment = mock(DataFetchingEnvironment.class);
        HttpServletRequest request = mock(HttpServletRequest.class);
        HttpServletResponse response = mock(HttpServletResponse.class);

        DotGraphQLContext context = mock(DotGraphQLContext.class);
        when(context.getHttpServletRequest()).thenReturn(request);
        when(context.getHttpServletResponse()).thenReturn(response);
        when(context.getUser()).thenReturn(user);

        when(environment.getContext()).thenReturn(context);
        when(environment.getArgument("key")).thenReturn(null);
        when(environment.getArgument("depth")).thenReturn(0);
        when(environment.getArgument("render")).thenReturn(false);
        when(environment.getSource()).thenReturn(contentlet);

        var fetcher = new ContentMapDataFetcher();
        Object result = fetcher.get(environment);

        assertNotNull(result);
        assertTrue("Expected result to be a Map", result instanceof Map);

        Map<String, Object> map = (Map<String, Object>) result;

        assertTrue(map.containsKey("blockEditor_raw"));
        assertTrue(map.get("blockEditor_raw") instanceof String);
        assertEquals(rawJson, map.get("blockEditor_raw"));

        assertTrue(map.containsKey("blockEditor"));
        assertTrue(map.get("blockEditor") instanceof Map);

        Map<String, Object> parsed = (Map<String, Object>) map.get("blockEditor");
        assertEquals("doc", parsed.get("type"));
        assertTrue(parsed.containsKey("attrs"));
        assertTrue(parsed.containsKey("marks"));
    }

    /**
     * Given a contentlet with both `blockEditor_raw` and `blockEditor`, with `blockEditor` equal to an empty string.
     * When fetched through ContentMapDataFetcher,
     * Then the base field is replaced with the parsed JSON object of the `blockEditor_raw`
     */
    @Test
    @SuppressWarnings("unchecked") // safe cast after instanceof check
    public void testMapIncludesRawAndParsedEmptyStringBlockEditor() throws Exception {
        Contentlet contentlet = TestDataUtils.getNewsContent(true, defaultLanguage.getId(), getNewsLikeContentType().id());
        String rawJson = "{\"type\":\"doc\",\"attrs\":{\"charCount\":4}}";
        contentlet.setStringProperty("blockEditor_raw", rawJson);
        contentlet.setStringProperty("blockEditor", ""); // base field set to empty string

        var environment = mock(DataFetchingEnvironment.class);
        HttpServletRequest request = mock(HttpServletRequest.class);
        HttpServletResponse response = mock(HttpServletResponse.class);

        DotGraphQLContext context = mock(DotGraphQLContext.class);
        when(context.getHttpServletRequest()).thenReturn(request);
        when(context.getHttpServletResponse()).thenReturn(response);
        when(context.getUser()).thenReturn(user);

        when(environment.getContext()).thenReturn(context);
        when(environment.getArgument("key")).thenReturn(null);
        when(environment.getArgument("depth")).thenReturn(0);
        when(environment.getArgument("render")).thenReturn(false);
        when(environment.getSource()).thenReturn(contentlet);

        var fetcher = new ContentMapDataFetcher();
        Object result = fetcher.get(environment);

        assertNotNull(result);
        assertTrue("Expected result to be a Map", result instanceof Map);

        Map<String, Object> map = (Map<String, Object>) result;

        assertTrue(map.containsKey("blockEditor_raw"));
        assertTrue(map.get("blockEditor_raw") instanceof String);
        assertEquals(rawJson, map.get("blockEditor_raw"));

        assertTrue(map.containsKey("blockEditor"));
        assertTrue(map.get("blockEditor") instanceof Map);

        Map<String, Object> parsed = (Map<String, Object>) map.get("blockEditor");
        assertEquals("doc", parsed.get("type"));
        assertTrue(parsed.containsKey("attrs"));
    }

    /**
     * Given a contentlet with both `blockEditor_raw` and `blockEditor`, with `blockEditor` equal to null.
     * When fetched through ContentMapDataFetcher,
     * Then the base field is replaced with the parsed JSON object of the `blockEditor_raw`
     */
    @Test
    @SuppressWarnings("unchecked") // safe cast after instanceof check
    public void testMapIncludesRawAndParsedNullBlockEditor() throws Exception {
        Contentlet contentlet = TestDataUtils.getNewsContent(true, defaultLanguage.getId(), getNewsLikeContentType().id());
        String rawJson = "{\"type\":\"doc\",\"attrs\":{\"charCount\":4}}";
        contentlet.setStringProperty("blockEditor_raw", rawJson);
        contentlet.setStringProperty("blockEditor", null); // base field set to null

        var environment = mock(DataFetchingEnvironment.class);
        HttpServletRequest request = mock(HttpServletRequest.class);
        HttpServletResponse response = mock(HttpServletResponse.class);

        DotGraphQLContext context = mock(DotGraphQLContext.class);
        when(context.getHttpServletRequest()).thenReturn(request);
        when(context.getHttpServletResponse()).thenReturn(response);
        when(context.getUser()).thenReturn(user);

        when(environment.getContext()).thenReturn(context);
        when(environment.getArgument("key")).thenReturn(null);
        when(environment.getArgument("depth")).thenReturn(0);
        when(environment.getArgument("render")).thenReturn(false);
        when(environment.getSource()).thenReturn(contentlet);

        var fetcher = new ContentMapDataFetcher();
        Object result = fetcher.get(environment);

        assertNotNull(result);
        assertTrue("Expected result to be a Map", result instanceof Map);

        Map<String, Object> map = (Map<String, Object>) result;

        assertTrue(map.containsKey("blockEditor_raw"));
        assertTrue(map.get("blockEditor_raw") instanceof String);
        assertEquals(rawJson, map.get("blockEditor_raw"));

        // Since blockEditor was set to null and the base key doesn't exist in the hydrated map,
        // enrichWithParsedRawFields should not add it (only parses if base key already exists)
        assertFalse("blockEditor should not be added when it was null", map.containsKey("blockEditor"));
    }

    /**
     * Given a contentlet with only a `customField_raw`,
     * When fetched through ContentMapDataFetcher,
     * Then the base field `customField` should NOT be present in the result
     */
    @Test
    @SuppressWarnings("unchecked")
    public void testRawFieldDoesNotAddMissingBaseField() throws Exception {
        Contentlet contentlet = TestDataUtils.getNewsContent(true, defaultLanguage.getId(), getNewsLikeContentType().id());
        String rawJson = "{\"foo\": \"bar\"}";
        contentlet.setStringProperty("customField_raw", rawJson); // base field not set

        var environment = mock(DataFetchingEnvironment.class);
        HttpServletRequest request = mock(HttpServletRequest.class);
        HttpServletResponse response = mock(HttpServletResponse.class);

        DotGraphQLContext context = mock(DotGraphQLContext.class);
        when(context.getHttpServletRequest()).thenReturn(request);
        when(context.getHttpServletResponse()).thenReturn(response);
        when(context.getUser()).thenReturn(user);

        when(environment.getContext()).thenReturn(context);
        when(environment.getArgument("key")).thenReturn(null);
        when(environment.getArgument("depth")).thenReturn(0);
        when(environment.getArgument("render")).thenReturn(false);
        when(environment.getSource()).thenReturn(contentlet);

        var fetcher = new ContentMapDataFetcher();
        Object result = fetcher.get(environment);

        assertNotNull(result);
        assertTrue(result instanceof Map);

        Map<String, Object> map = (Map<String, Object>) result;

        assertTrue(map.containsKey("customField_raw"));
        assertEquals(rawJson, map.get("customField_raw"));
        assertFalse("Parsed base field should not be added", map.containsKey("customField"));
    }

    /**
     * Verifies that when no variant is set in the request,
     * the contentlet is hydrated using the default variant implicitly.
     */
    @Test
    @SuppressWarnings("unchecked")
    public void returnsMapWhenVariantAttributeIsNull() throws Exception {
        // Mock request with no variant attribute
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute(VariantAPI.VARIANT_KEY)).thenReturn(null);

        HttpServletResponse response = mock(HttpServletResponse.class);

        // Mock GraphQL context
        DotGraphQLContext context = mock(DotGraphQLContext.class);
        when(context.getHttpServletRequest()).thenReturn(request);
        when(context.getHttpServletResponse()).thenReturn(response);
        when(context.getUser()).thenReturn(user);

        // Mock GraphQL environment
        DataFetchingEnvironment environment = mock(DataFetchingEnvironment.class);
        when(environment.getContext()).thenReturn(context);
        when(environment.getArgument("key")).thenReturn(null);
        when(environment.getArgument("depth")).thenReturn(0);
        when(environment.getArgument("render")).thenReturn(false);

        // Valid contentlet with default variant data
        Contentlet contentlet = TestDataUtils.getNewsContent(true, defaultLanguage.getId(), getNewsLikeContentType().id());
        when(environment.getSource()).thenReturn(contentlet);

        // Execute data fetcher
        ContentMapDataFetcher fetcher = new ContentMapDataFetcher();
        Object result = fetcher.get(environment);

        // Validate response
        assertNotNull(result);
        assertTrue(result instanceof Map);

        Map<String, Object> map = (Map<String, Object>) result;
        assertFalse("Hydrated map should not be empty", map.isEmpty());
    }

    /**
     * Verifies that when the DEFAULT variant is explicitly set in the request,
     * the contentlet is hydrated successfully and no fallback occurs.
     */
    @Test
    @SuppressWarnings("unchecked")
    public void returnsMapWhenVariantIsDefault() throws Exception {
        // Mock request explicitly setting the DEFAULT variant
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute(VariantAPI.VARIANT_KEY)).thenReturn(VariantAPI.DEFAULT_VARIANT.name());

        HttpServletResponse response = mock(HttpServletResponse.class);

        // Mock context and environment
        DotGraphQLContext context = mock(DotGraphQLContext.class);
        when(context.getHttpServletRequest()).thenReturn(request);
        when(context.getHttpServletResponse()).thenReturn(response);
        when(context.getUser()).thenReturn(user);

        DataFetchingEnvironment environment = mock(DataFetchingEnvironment.class);
        when(environment.getContext()).thenReturn(context);
        when(environment.getArgument("key")).thenReturn(null);
        when(environment.getArgument("depth")).thenReturn(0);
        when(environment.getArgument("render")).thenReturn(false);

        // Valid contentlet with data in DEFAULT variant
        Contentlet contentlet = TestDataUtils.getNewsContent(true, defaultLanguage.getId(), getNewsLikeContentType().id());
        when(environment.getSource()).thenReturn(contentlet);

        // Execute data fetcher
        ContentMapDataFetcher fetcher = new ContentMapDataFetcher();
        Object result = fetcher.get(environment);

        // Validate
        assertNotNull(result);
        assertTrue(result instanceof Map);

        Map<String, Object> map = (Map<String, Object>) result;
        assertFalse("Hydrated map should not be empty", map.isEmpty());
    }

    /**
     * Verifies that when a non-existent variant is set in the request,
     * the fetcher falls back to the DEFAULT variant and still returns content.
     */
    @Test
    @SuppressWarnings("unchecked")
    public void fallsBackToDefaultWhenVariantFails() throws Exception {
        // Mock request with a non-existent variant
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute(VariantAPI.VARIANT_KEY)).thenReturn("non-existent-variant");

        HttpServletResponse response = mock(HttpServletResponse.class);

        // Mock context and environment
        DotGraphQLContext context = mock(DotGraphQLContext.class);
        when(context.getHttpServletRequest()).thenReturn(request);
        when(context.getHttpServletResponse()).thenReturn(response);
        when(context.getUser()).thenReturn(user);

        DataFetchingEnvironment environment = mock(DataFetchingEnvironment.class);
        when(environment.getContext()).thenReturn(context);
        when(environment.getArgument("key")).thenReturn(null);
        when(environment.getArgument("depth")).thenReturn(0);
        when(environment.getArgument("render")).thenReturn(false);

        // Valid contentlet that only exists under DEFAULT variant
        Contentlet contentlet = TestDataUtils.getNewsContent(true, defaultLanguage.getId(), getNewsLikeContentType().id());
        contentlet.setVariantId("non-existent-variant");
        when(environment.getSource()).thenReturn(contentlet);

        // Execute data fetcher
        ContentMapDataFetcher fetcher = new ContentMapDataFetcher();
        Object result = fetcher.get(environment);

        // Validate
        assertNotNull(result);
        assertTrue(result instanceof Map);

        Map<String, Object> map = (Map<String, Object>) result;
        assertFalse("Hydrated map should not be empty even after fallback", map.isEmpty());
    }

    /**
     * Given a user who is not a back-end user and has no roles, and a related child that only
     * CMS Anonymous may read,
     * When the parent's map is fetched with depth 1,
     * Then the child is returned, because the user's front-end roles count (issue #37948).
     */
    @Test
    public void map_userWithOnlyCmsAnonymousRead_returnsRelatedContent() throws Exception {
        final Contentlet child = publishedChildReadableBy(cmsAnonymousRole());
        final Contentlet parent = publishedParentRelatedTo(child);

        final List<Object> related = relatedValues(fetchMap(parent, frontEndUser(), 1));

        assertEquals(List.of(child.getIdentifier()), identifiersOf(related));
    }

    /**
     * Given a user with the Front-end User role, and a related child that only Front-end Users
     * may read,
     * When the parent's map is fetched with depth 1,
     * Then the child is returned.
     */
    @Test
    public void map_frontEndUserRoleRead_returnsRelatedContent() throws Exception {
        final Role frontEndUserRole = APILocator.getRoleAPI().loadFrontEndUserRole();
        final Contentlet child = publishedChildReadableBy(frontEndUserRole);
        final Contentlet parent = publishedParentRelatedTo(child);

        final List<Object> related = relatedValues(fetchMap(parent, frontEndUser(frontEndUserRole), 1));

        assertEquals(List.of(child.getIdentifier()), identifiersOf(related));
    }

    /**
     * Given a user who is not a back-end user and a related child that only CMS Anonymous may
     * read,
     * When the parent's map is fetched with depth 0,
     * Then the child's identifier is returned.
     */
    @Test
    public void map_depthZero_userWithOnlyCmsAnonymousRead_returnsRelatedIdentifier() throws Exception {
        final Contentlet child = publishedChildReadableBy(cmsAnonymousRole());
        final Contentlet parent = publishedParentRelatedTo(child);

        final List<Object> related = relatedValues(fetchMap(parent, frontEndUser(), 0));

        assertEquals(List.of(child.getIdentifier()), related);
    }

    /**
     * Given a user who is not a back-end user, a related child and a grandchild related to it,
     * both of which only CMS Anonymous may read,
     * When the parent's map is fetched with depth 3,
     * Then the child is returned with the grandchild hydrated under it.
     */
    @Test
    @SuppressWarnings("unchecked")
    public void map_depthThree_userWithOnlyCmsAnonymousRead_returnsNestedRelatedContent() throws Exception {
        final Contentlet grandchild = publish(new ContentletDataGen(grandchildType), cmsAnonymousRole());
        final Contentlet child = publish(new ContentletDataGen(childType)
                .setProperty(childToGrandchildField.variable(), List.of(grandchild)), cmsAnonymousRole());
        final Contentlet parent = publishedParentRelatedTo(child);

        final List<Object> related = relatedValues(fetchMap(parent, frontEndUser(), 3));

        assertEquals(List.of(child.getIdentifier()), identifiersOf(related));
        final Object nested = ((Map<String, Object>) related.get(0)).get(childToGrandchildField.variable());
        assertTrue("Expected the grandchild list under the child, got " + nested, nested instanceof List);
        assertEquals(List.of(grandchild.getIdentifier()), identifiersOf((List<Object>) nested));
    }

    /**
     * Given the anonymous user and a related child that only CMS Anonymous may read,
     * When the parent's map is fetched with depth 1,
     * Then the child is returned, as it was before issue #37948.
     */
    @Test
    public void map_anonymousUser_returnsRelatedContent() throws Exception {
        final Contentlet child = publishedChildReadableBy(cmsAnonymousRole());
        final Contentlet parent = publishedParentRelatedTo(child);

        final List<Object> related = relatedValues(
                fetchMap(parent, APILocator.getUserAPI().getAnonymousUser(), 1));

        assertEquals(List.of(child.getIdentifier()), identifiersOf(related));
    }

    /**
     * Given a back-end user with no read permission of their own, and a related child that only
     * CMS Anonymous may read,
     * When the parent's map is fetched with depth 1,
     * Then the child is not returned: front-end roles still don't count for back-end users.
     */
    @Test
    public void map_backEndUserWithoutOwnRead_doesNotCountFrontEndRoles() throws Exception {
        final Contentlet child = publishedChildReadableBy(cmsAnonymousRole());
        final Contentlet parent = publishedParentRelatedTo(child);

        final List<Object> related = relatedValues(fetchMap(parent, backEndUser(), 1));

        assertTrue("Expected no related content, got " + related, related.isEmpty());
    }

    /**
     * Given a back-end user whose own role may read the related child,
     * When the parent's map is fetched with depth 1,
     * Then the child is returned.
     */
    @Test
    public void map_backEndUserWithOwnRead_returnsRelatedContent() throws Exception {
        final Role readerRole = newRole();
        final Contentlet child = publishedChildReadableBy(readerRole);
        final Contentlet parent = publishedParentRelatedTo(child);

        final List<Object> related = relatedValues(fetchMap(parent, backEndUser(readerRole), 1));

        assertEquals(List.of(child.getIdentifier()), identifiersOf(related));
    }

    /**
     * Given a user who is not a back-end user, and a related child that only a role the user
     * doesn't have may read,
     * When the parent's map is fetched with depth 1,
     * Then the child is not returned: front-end roles count, the permission check still runs.
     */
    @Test
    public void map_userWithoutAnyRead_doesNotReturnRelatedContent() throws Exception {
        final Contentlet child = publishedChildReadableBy(newRole());
        final Contentlet parent = publishedParentRelatedTo(child);

        final List<Object> related = relatedValues(fetchMap(parent, frontEndUser(), 1));

        assertTrue("Expected no related content, got " + related, related.isEmpty());
    }

    /**
     * Given a user who is not a back-end user and a related child that only CMS Anonymous may
     * read,
     * When the parent's relationship is resolved both through the typed relationship field and
     * through the map with depth 1,
     * Then both return the same related identifiers.
     */
    @Test
    @SuppressWarnings("unchecked")
    public void map_userWithOnlyCmsAnonymousRead_matchesTypedRelationshipField() throws Exception {
        final Contentlet child = publishedChildReadableBy(cmsAnonymousRole());
        final Contentlet parent = publishedParentRelatedTo(child);
        final User frontEndUser = frontEndUser();

        final DataFetchingEnvironment typedEnvironment = mock(DataFetchingEnvironment.class);
        when(typedEnvironment.getContext()).thenReturn(
                DotGraphQLContext.createServletContext().with(frontEndUser).build());
        when(typedEnvironment.getSource()).thenReturn(parent);
        when(typedEnvironment.getField()).thenReturn(
                new graphql.language.Field(parentToChildField.variable()));
        final List<Object> typed = (List<Object>) new RelationshipFieldDataFetcher().get(typedEnvironment);

        final List<Object> mapped = relatedValues(fetchMap(parent, frontEndUser, 1));

        assertEquals(List.of(child.getIdentifier()), identifiersOf(typed));
        assertEquals(identifiersOf(typed), identifiersOf(mapped));
    }

    /**
     * Returns the relationship field the {@link FieldRelationshipDataGen} added to a content type.
     *
     * @param type the {@link ContentType} that holds the relationship field
     * @return its relationship {@link Field}
     * @throws Exception if the content type's fields can't be read
     */
    private static Field relationshipFieldOf(final ContentType type) throws Exception {
        return APILocator.getContentTypeFieldAPI().byContentTypeId(type.id()).stream()
                .filter(RelationshipField.class::isInstance)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("No relationship field on " + type.variable()));
    }

    /**
     * Returns the CMS Anonymous role.
     *
     * @return the CMS Anonymous {@link Role}
     * @throws Exception if the role can't be loaded
     */
    private static Role cmsAnonymousRole() throws Exception {
        return APILocator.getRoleAPI().loadCMSAnonymousRole();
    }

    /**
     * Creates a role that nobody holds yet; it is deleted after the class runs.
     *
     * @return the new {@link Role}
     */
    private static Role newRole() {
        final Role role = new RoleDataGen().nextPersisted();
        createdRoles.add(role);
        return role;
    }

    /**
     * Creates a user who is not a back-end user, holding only the given roles.
     *
     * @param roles the roles to give the user, if any
     * @return the new {@link User}
     */
    private static User frontEndUser(final Role... roles) {
        final User frontEndUser = new UserDataGen().roles(roles).nextPersisted();
        createdUsers.add(frontEndUser);
        return frontEndUser;
    }

    /**
     * Creates a back-end user holding the Back-end User role and the given roles.
     *
     * @param roles the extra roles to give the user, if any
     * @return the new {@link User}
     * @throws Exception if the Back-end User role can't be loaded
     */
    private static User backEndUser(final Role... roles) throws Exception {
        final UserDataGen userDataGen = new UserDataGen()
                .roles(APILocator.getRoleAPI().loadBackEndUserRole());
        if (roles.length > 0) {
            userDataGen.roles(roles);
        }
        final User backEndUser = userDataGen.nextPersisted();
        createdUsers.add(backEndUser);
        return backEndUser;
    }

    /**
     * Publishes a child contentlet that only the given role may read.
     *
     * @param reader the only {@link Role} given read permission on it
     * @return the published child {@link Contentlet}
     * @throws Exception if the contentlet can't be published or its permission saved
     */
    private static Contentlet publishedChildReadableBy(final Role reader) throws Exception {
        return publish(new ContentletDataGen(childType), reader);
    }

    /**
     * Publishes a parent contentlet related to the given child.
     *
     * @param child the related child {@link Contentlet}
     * @return the published parent {@link Contentlet}
     */
    private static Contentlet publishedParentRelatedTo(final Contentlet child) {
        final Contentlet parent = new ContentletDataGen(parentType)
                .setProperty(parentToChildField.variable(), List.of(child))
                .nextPersistedAndPublish();
        createdContent.add(parent);
        return parent;
    }

    /**
     * Publishes a contentlet and gives read permission on it to the given role only, so no
     * inherited permission applies.
     *
     * @param dataGen the {@link ContentletDataGen} describing the contentlet
     * @param reader the only {@link Role} given read permission on it
     * @return the published {@link Contentlet}
     * @throws Exception if the contentlet can't be published or its permission saved
     */
    private static Contentlet publish(final ContentletDataGen dataGen, final Role reader) throws Exception {
        final Contentlet contentlet = dataGen.nextPersistedAndPublish();
        createdContent.add(contentlet);
        APILocator.getPermissionAPI().save(
                new Permission(contentlet.getPermissionId(), reader.getId(), PermissionAPI.PERMISSION_READ, true),
                contentlet, APILocator.systemUser(), false);
        return contentlet;
    }

    /**
     * Runs the map data fetcher for a contentlet, as the given user, with the given depth.
     *
     * @param contentlet the {@link Contentlet} whose map is fetched
     * @param fetchingUser the {@link User} in the GraphQL context
     * @param depth the depth argument of the map field
     * @return the fetched map
     * @throws Exception if the data fetcher fails
     */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> fetchMap(final Contentlet contentlet, final User fetchingUser,
            final int depth) throws Exception {
        final DotGraphQLContext context = mock(DotGraphQLContext.class);
        when(context.getHttpServletRequest()).thenReturn(mock(HttpServletRequest.class));
        when(context.getHttpServletResponse()).thenReturn(mock(HttpServletResponse.class));
        when(context.getUser()).thenReturn(fetchingUser);

        final DataFetchingEnvironment environment = mock(DataFetchingEnvironment.class);
        when(environment.getContext()).thenReturn(context);
        when(environment.getArgument("key")).thenReturn(null);
        when(environment.getArgument("depth")).thenReturn(depth);
        when(environment.getArgument("render")).thenReturn(false);
        when(environment.getSource()).thenReturn(contentlet);

        return (Map<String, Object>) new ContentMapDataFetcher().get(environment);
    }

    /**
     * Returns the parent-to-child relationship values of a fetched map.
     *
     * @param map the fetched map
     * @return the related values: identifiers at depth 0, content maps otherwise
     */
    @SuppressWarnings("unchecked")
    private static List<Object> relatedValues(final Map<String, Object> map) {
        final Object related = map.get(parentToChildField.variable());
        assertTrue("Expected a list under '" + parentToChildField.variable() + "', got " + related,
                related instanceof List);
        return (List<Object>) related;
    }

    /**
     * Returns the identifier of each related item: a content map from the map data fetcher, or a
     * {@link Contentlet} from the typed relationship field.
     *
     * @param related the related items
     * @return their identifiers, in order
     */
    @SuppressWarnings("unchecked")
    private static List<Object> identifiersOf(final List<Object> related) {
        return related.stream()
                .map(item -> item instanceof Contentlet
                        ? ((Contentlet) item).getIdentifier()
                        : ((Map<String, Object>) item).get("identifier"))
                .collect(Collectors.toList());
    }

}
