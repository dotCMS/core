package com.dotcms.graphql.datafetcher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.assertNotEquals;

import com.dotcms.IntegrationTestBase;
import com.dotcms.contenttype.model.type.ContentType;
import com.dotcms.datagen.ContentTypeDataGen;
import com.dotcms.datagen.ContentletDataGen;
import com.dotcms.datagen.SiteDataGen;
import com.dotcms.datagen.TestUserUtils;
import com.dotcms.datagen.UserDataGen;
import com.dotcms.datagen.VariantDataGen;
import com.dotcms.graphql.business.GraphqlQueryRunner;
import com.dotcms.mock.request.MockAttributeRequest;
import com.dotcms.mock.request.MockHttpRequestIntegrationTest;
import com.dotcms.util.ContentSearchLimit;
import com.dotcms.util.IntegrationTestInitService;
import com.dotcms.variant.VariantAPI;
import com.dotcms.variant.model.Variant;
import com.dotmarketing.beans.Host;
import com.dotmarketing.beans.Permission;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.PermissionAPI;
import com.dotmarketing.business.Role;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.portlets.contentlet.model.IndexPolicy;
import com.dotmarketing.util.Config;
import com.liferay.portal.util.WebKeys;
import com.liferay.portal.model.User;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import javax.servlet.http.HttpServletRequest;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

/**
 * Covers the scope {@link ContentletDataFetcher} applies to the query it runs.
 *
 * <p>The fetcher hands the caller's Lucene query to {@code ContentletAPI.searchPaginated} after
 * prepending a type clause, and the search layer adds {@code +live:true} and the default-variant
 * clause for a caller without back-end access. The fetcher also drops any variant term such a
 * caller wrote, so that a query naming a variant is answered on the default one rather than
 * answered with nothing.
 *
 * <p>These tests pin the scope a front-end caller must get: content versioned on a named variant
 * belongs to that variant's audience, so a query arriving without back-end access resolves on the
 * default variant whatever its text says. Both root fields are exercised because they take
 * different branches inside the fetcher — a typed collection gets a {@code +contentType:} clause
 * prepended, {@code search} gets nothing.
 */
public class ContentletDataFetcherTest extends IntegrationTestBase {

    private static User anonymous;
    private static Host site;
    private static ContentType contentType;
    private static Variant variant;
    private static Contentlet onDefaultVariant;
    private static Contentlet onNamedVariant;
    private static Contentlet onBothVariants;
    private static Contentlet onBothVariantsNamedVersion;
    private static User limitedBackEndUser;
    private static ContentType limitType;
    private static final List<Contentlet> limitItems = new ArrayList<>();
    private static ContentType draftType;
    private static Contentlet publishedWithDraft;
    private static Contentlet publishedWithDraftLiveVersion;
    private static Contentlet neverPublished;
    private static User backEndUserWithoutGrant;
    private static User backEndUserWithGrant;

    /**
     * Builds one content type holding two live items: one on the default variant and one on a
     * named variant, both readable by the anonymous role so the only thing separating them in a
     * query is the variant they are stored on.
     */
    @BeforeClass
    public static void prepare() throws Exception {
        IntegrationTestInitService.getInstance().init();
        anonymous = APILocator.getUserAPI().getAnonymousUser();
        site = new SiteDataGen().nextPersisted();
        contentType = new ContentTypeDataGen().host(site).nextPersisted();
        variant = new VariantDataGen().nextPersisted();

        onDefaultVariant = publishedItem(null);
        onNamedVariant = publishedItem(variant);

        // A third item lives on both axes at once. It is the only fixture that can tell a query
        // that was scoped from a query that was emptied: scoped, it answers with the default
        // version; emptied, it answers with nothing.
        onBothVariants = publishedItem(null);
        onBothVariantsNamedVersion = ContentletDataGen.createNewVersion(onBothVariants, variant,
                Map.of());
        onBothVariantsNamedVersion.setIndexPolicy(IndexPolicy.WAIT_FOR);
        ContentletDataGen.publish(onBothVariantsNamedVersion);

        // The back-end role is granted too, so the control below can use a user who holds it
        // without holding the administrator role: an administrator never reaches the scope at all.
        final PermissionAPI permissionAPI = APILocator.getPermissionAPI();
        final Role backEndRole = TestUserUtils.getBackendRole();
        for (final Role role : List.of(APILocator.getRoleAPI().loadCMSAnonymousRole(), backEndRole)) {
            permissionAPI.save(new Permission(PermissionAPI.INDIVIDUAL_PERMISSION_TYPE,
                            contentType.getPermissionId(), role.getId(),
                            PermissionAPI.PERMISSION_READ, true),
                    contentType, APILocator.systemUser(), false);
            for (final Contentlet contentlet : List.of(onDefaultVariant, onNamedVariant,
                    onBothVariants)) {
                permissionAPI.save(new Permission(PermissionAPI.INDIVIDUAL_PERMISSION_TYPE,
                                contentlet.getPermissionId(), role.getId(),
                                PermissionAPI.PERMISSION_READ, true),
                        contentlet, APILocator.systemUser(), false);
            }
        }
        limitedBackEndUser = new UserDataGen().roles(backEndRole).nextPersisted();

        // A separate type with three live items, all readable by the anonymous role, so a query on
        // it can tell how many results a limit lets through
        limitType = new ContentTypeDataGen().host(site).nextPersisted();
        permissionAPI.save(new Permission(PermissionAPI.INDIVIDUAL_PERMISSION_TYPE,
                        limitType.getPermissionId(),
                        APILocator.getRoleAPI().loadCMSAnonymousRole().getId(),
                        PermissionAPI.PERMISSION_READ, true),
                limitType, APILocator.systemUser(), false);
        for (int i = 0; i < 3; i++) {
            final Contentlet item = new ContentletDataGen(limitType.id()).host(site)
                    .setPolicy(IndexPolicy.WAIT_FOR).nextPersisted();
            ContentletDataGen.publish(item);
            permissionAPI.save(new Permission(PermissionAPI.INDIVIDUAL_PERMISSION_TYPE,
                            item.getPermissionId(),
                            APILocator.getRoleAPI().loadCMSAnonymousRole().getId(),
                            PermissionAPI.PERMISSION_READ, true),
                    item, APILocator.systemUser(), false);
            limitItems.add(item);
        }

        prepareDraftFixture(permissionAPI, backEndRole);
    }

    /**
     * Builds a content type with two items readable by the anonymous role: one published and then
     * edited again without publishing, so its newest version is a draft, and one saved but never
     * published. Two non-admin back-end users are created: one without any grant of its own on
     * the items, and one granted READ on them through its own user role.
     */
    private static void prepareDraftFixture(final PermissionAPI permissionAPI,
            final Role backEndRole) throws Exception {
        draftType = new ContentTypeDataGen().host(site).nextPersisted();
        backEndUserWithoutGrant = new UserDataGen().roles(backEndRole).nextPersisted();
        backEndUserWithGrant = new UserDataGen().roles(backEndRole).nextPersisted();
        final Role grantedUserRole = APILocator.getRoleAPI().getUserRole(backEndUserWithGrant);

        publishedWithDraftLiveVersion = new ContentletDataGen(draftType.id()).host(site)
                .setPolicy(IndexPolicy.WAIT_FOR).nextPersisted();
        ContentletDataGen.publish(publishedWithDraftLiveVersion);
        neverPublished = new ContentletDataGen(draftType.id()).host(site)
                .setPolicy(IndexPolicy.WAIT_FOR).nextPersisted();

        for (final Contentlet contentlet : List.of(publishedWithDraftLiveVersion, neverPublished)) {
            for (final Role role : List.of(APILocator.getRoleAPI().loadCMSAnonymousRole(),
                    grantedUserRole)) {
                permissionAPI.save(new Permission(PermissionAPI.INDIVIDUAL_PERMISSION_TYPE,
                                contentlet.getPermissionId(), role.getId(),
                                PermissionAPI.PERMISSION_READ, true),
                        contentlet, APILocator.systemUser(), false);
            }
        }

        // A new version on the default variant, saved but not published: it becomes the
        // item's newest version while the earlier one stays live
        publishedWithDraft = newDraftOf(publishedWithDraftLiveVersion);
        // Saved once more, so the index also holds the never-published item with its grants
        neverPublished = newDraftOf(neverPublished);

        assertFalse("fixture problem: the newest version is live", publishedWithDraft.isLive());
        assertNotEquals("fixture problem: no new version was created",
                publishedWithDraftLiveVersion.getInode(), publishedWithDraft.getInode());
        assertFalse("fixture problem: the never-published item is live", neverPublished.isLive());
    }

    /**
     * Saves a new version of a content item on the default variant without publishing it.
     *
     * @param contentlet the version to start from
     * @return the new version
     */
    private static Contentlet newDraftOf(final Contentlet contentlet) throws Exception {
        final Contentlet checkout = APILocator.getContentletAPI()
                .checkout(contentlet.getInode(), APILocator.systemUser(), false);
        checkout.setVariantId(VariantAPI.DEFAULT_VARIANT.name());
        checkout.setIndexPolicy(IndexPolicy.WAIT_FOR);
        return APILocator.getContentletAPI().checkin(checkout, APILocator.systemUser(), false);
    }

    @AfterClass
    public static void cleanUp() throws Exception {
        for (final Contentlet contentlet : List.of(onNamedVariant, onDefaultVariant,
                onBothVariants)) {
            ContentletDataGen.remove(contentlet);
        }
        for (final Contentlet item : limitItems) {
            ContentletDataGen.remove(item);
        }
        // Fields left null by a setup that failed partway are skipped, so the cleanup does not
        // hide that failure behind a NullPointerException of its own
        for (final Contentlet contentlet : Arrays.asList(publishedWithDraft, neverPublished)) {
            if (null != contentlet) {
                ContentletDataGen.remove(contentlet);
            }
        }
        // Handed to the admin user: the system user has no user role in the test database
        for (final User user : Arrays.asList(limitedBackEndUser, backEndUserWithoutGrant,
                backEndUserWithGrant)) {
            UserDataGen.removeReplacingWithAdmin(user);
        }
        if (null != draftType) {
            ContentTypeDataGen.remove(draftType);
        }
        ContentTypeDataGen.remove(limitType);
        ContentTypeDataGen.remove(contentType);
        APILocator.getHostAPI().archive(site, APILocator.systemUser(), false);
        APILocator.getHostAPI().delete(site, APILocator.systemUser(), false);
    }

    /**
     * Given: a live item stored on a named variant, readable by the anonymous role.
     * When: an anonymous caller asks the typed collection for it by identifier.
     * Then: it is not returned, while the item on the default variant still is.
     */
    @Test
    public void test_typedCollection_anonymousCaller_resolvesOnTheDefaultVariantOnly()
            throws Exception {
        assertEquals("an item versioned on a named variant must not reach a caller without "
                        + "back-end access", List.of(),
                identifiersFromCollection(onNamedVariant.getIdentifier()));
        assertEquals("the item on the default variant must still be returned",
                List.of(onDefaultVariant.getIdentifier()),
                identifiersFromCollection(onDefaultVariant.getIdentifier()));
    }

    /**
     * Given: the same item on a named variant.
     * When: an anonymous caller reaches it through the untyped {@code search} root field, which
     * is the branch of the fetcher that prepends no clause of its own.
     * Then: it is not returned either.
     */
    @Test
    public void test_search_anonymousCaller_resolvesOnTheDefaultVariantOnly() throws Exception {
        assertEquals("the untyped search field must apply the same scope as a typed collection",
                List.of(), identifiersFromSearch("+identifier:" + onNamedVariant.getIdentifier()));
        assertEquals(List.of(onDefaultVariant.getIdentifier()),
                identifiersFromSearch("+identifier:" + onDefaultVariant.getIdentifier()));
    }

    /**
     * Given: a caller that names the variant in its own query text, which is the one way the
     * query reaching the index can carry a variant today.
     * When: that caller has no back-end access.
     * Then: naming the variant changes nothing — the scope is imposed, not defaulted.
     */
    @Test
    public void test_search_anonymousCallerNamingTheVariant_isStillScopedToTheDefaultVariant()
            throws Exception {
        assertEquals("a caller without back-end access must not be able to choose the variant "
                        + "its query resolves on", List.of(),
                identifiersFromSearch("+identifier:" + onNamedVariant.getIdentifier()
                        + " +variant:" + variant.name()));
    }

    /**
     * Given: an item that has a live version on both the default variant and the named one.
     * When: an anonymous caller asks for it and names the variant in its own query text.
     * Then: it gets the default version back, not the named one and not an empty answer.
     *
     * <p>This is the difference between taking the caller's variant term out of the query and
     * merely contradicting it. Contradicting it is enough to keep the named version away, and the
     * search layer does exactly that for every path; but a caller that asked for a variant would
     * then get nothing at all, which takes the content away from a front end that forwards the
     * variant name it was routed with. Dropping the term leaves the question the caller actually
     * asked and answers it on the default variant.
     */
    @Test
    public void test_search_anonymousCallerNamingTheVariant_answersWithTheDefaultVersion()
            throws Exception {
        final List<String> inodes = inodesFromSearch("+identifier:"
                + onBothVariants.getIdentifier() + " +variant:" + variant.name());

        assertEquals("a caller that named a variant must still be answered, on the default "
                        + "variant", List.of(onBothVariants.getInode()), inodes);
        assertFalse("the version stored on the named variant must not be the one answered with",
                inodes.contains(onBothVariantsNamedVersion.getInode()));
    }

    /**
     * Given: the same two items.
     * When: a user who holds the back-end role, and only that role, runs the query that names the
     * variant.
     * Then: the item is returned, because the scope applies to callers without back-end access and
     * must not take the variant away from the tooling that edits it.
     *
     * <p>The caller is deliberately not an administrator. An administrator is answered before the
     * scope is reached at all, so a control using one would stay green even if the scope were
     * narrowed to exclude every back-end user who is not an administrator.
     */
    @Test
    public void test_limitedBackEndUser_stillReachesTheNamedVariant() throws Exception {
        assertFalse("fixture problem: the caller is an administrator, which is answered before the "
                + "scope is reached", limitedBackEndUser.isAdmin());
        assertTrue("fixture problem: the caller does not hold the back-end role",
                limitedBackEndUser.isBackendUser());

        final List<String> found = identifiersFrom(GraphqlQueryRunner.executeAndExpectSuccess(
                String.format("{ search(query: \"+identifier:%s +variant:%s\") { identifier } }",
                        onNamedVariant.getIdentifier(), variant.name()),
                limitedBackEndUser), "search");
        assertEquals("a back-end caller must still reach the named variant",
                List.of(onNamedVariant.getIdentifier()), found);
    }

    /**
     * Given: three live items readable by the anonymous role, and a configured maximum of 2.
     * When: the untyped {@code search} field asks for 5 of them.
     * Then: 2 are returned.
     */
    @Test
    public void test_search_limitAboveTheConfiguredMaximum_returnsTheMaximum() throws Exception {
        withConfiguredMaximum(2, () -> assertEquals(2,
                identifiersFromSearch("+contentType:" + limitType.variable(), 5).size()));
    }

    /**
     * Given: the same three items and a configured maximum of 2.
     * When: the typed collection field of their type asks for 5 of them.
     * Then: 2 are returned.
     */
    @Test
    public void test_typedCollection_limitAboveTheConfiguredMaximum_returnsTheMaximum()
            throws Exception {
        withConfiguredMaximum(2, () -> {
            final String field = limitType.variable() + "Collection";
            assertEquals(2, identifiersFrom(GraphqlQueryRunner.executeAndExpectSuccess(
                    String.format("{ %s(limit: 5) { identifier } }", field), anonymous),
                    field).size());
        });
    }

    /**
     * Given: the same three items and a configured maximum of 2.
     * When: the untyped {@code search} field asks with a limit of 0.
     * Then: all three are returned, because a zero limit keeps the meaning it has today.
     */
    @Test
    public void test_search_zeroLimit_keepsItsMeaningWithAConfiguredMaximum() throws Exception {
        withConfiguredMaximum(2, () -> assertEquals(3,
                identifiersFromSearch("+contentType:" + limitType.variable() + " +live:true",
                        0).size()));
    }

    /**
     * Runs the given check with the maximum number of search results set to the given value,
     * restoring the previous value afterwards.
     */
    private static void withConfiguredMaximum(final int maximum, final Check check)
            throws Exception {
        final String previous = Config.getStringProperty(ContentSearchLimit.MAX_LIMIT_PROPERTY,
                null);
        Config.setProperty(ContentSearchLimit.MAX_LIMIT_PROPERTY, String.valueOf(maximum));
        try {
            check.run();
        } finally {
            Config.setProperty(ContentSearchLimit.MAX_LIMIT_PROPERTY, previous);
        }
    }

    /**
     * Given: content readable by the anonymous role, one item with a draft newer than its live
     * version and one item never published.
     * When: a non-admin back-end user with no grant of its own on them runs the {@code search}
     * field in the default mode of a back-end request.
     * Then: neither draft is returned.
     */
    @Test
    public void test_search_limitedBackEndUserInDefaultMode_getsNoDraftOfAnonymousContent()
            throws Exception {
        final List<String> inodes = valuesFrom(GraphqlQueryRunner.executeAndExpectSuccess(
                String.format("{ search(query: \"+contentType:%s\") { inode } }",
                        draftType.variable()),
                backEndUserWithoutGrant, requestOf(backEndUserWithoutGrant)), "search", "inode");
        assertFalse("the newest version of the published item is not live and must not be "
                + "returned: " + inodes, inodes.contains(publishedWithDraft.getInode()));
        assertFalse("the item never published must not be returned: " + inodes,
                inodes.contains(neverPublished.getInode()));
    }

    /**
     * Given: the same content.
     * When: the same user asks the typed collection field of the content type.
     * Then: neither draft is returned.
     */
    @Test
    public void test_typedCollection_limitedBackEndUserInDefaultMode_getsNoDraftOfAnonymousContent()
            throws Exception {
        final String field = draftType.variable() + "Collection";
        final List<String> inodes = valuesFrom(GraphqlQueryRunner.executeAndExpectSuccess(
                String.format("{ %s { inode } }", field),
                backEndUserWithoutGrant, requestOf(backEndUserWithoutGrant)), field, "inode");
        assertFalse("the newest version of the published item is not live and must not be "
                + "returned: " + inodes, inodes.contains(publishedWithDraft.getInode()));
        assertFalse("the item never published must not be returned: " + inodes,
                inodes.contains(neverPublished.getInode()));
    }

    /**
     * Given: the same content.
     * When: the same user runs the {@code search} field with no HTTP request, which is live mode.
     * Then: only the live version of the published item is returned.
     */
    @Test
    public void test_search_limitedBackEndUserInLiveMode_getsOnlyTheLiveVersion()
            throws Exception {
        final List<String> inodes = valuesFrom(GraphqlQueryRunner.executeAndExpectSuccess(
                String.format("{ search(query: \"+contentType:%s\") { inode } }",
                        draftType.variable()),
                backEndUserWithoutGrant), "search", "inode");
        assertEquals("live mode must return the live version only",
                List.of(publishedWithDraftLiveVersion.getInode()), inodes);
    }

    /**
     * Given: the same content, and a non-admin back-end user granted READ on it directly.
     * When: that user runs the {@code search} field in the default mode of a back-end request.
     * Then: both drafts are returned, as before.
     */
    @Test
    public void test_search_backEndUserWithOwnReadInDefaultMode_stillGetsDrafts()
            throws Exception {
        final List<String> inodes = valuesFrom(GraphqlQueryRunner.executeAndExpectSuccess(
                String.format("{ search(query: \"+contentType:%s\") { inode } }",
                        draftType.variable()),
                backEndUserWithGrant, requestOf(backEndUserWithGrant)), "search", "inode");
        assertTrue("a user granted READ itself must still get the newest version: " + inodes,
                inodes.contains(publishedWithDraft.getInode()));
        assertTrue("a user granted READ itself must still get the item never published: "
                + inodes, inodes.contains(neverPublished.getInode()));
    }

    /**
     * Given: the same content.
     * When: an administrator runs the {@code search} field with no HTTP request.
     * Then: both drafts are returned, as before: the page mode applies to limited back-end
     * users only.
     */
    @Test
    public void test_search_administratorWithoutRequest_stillGetsDrafts() throws Exception {
        final User administrator = TestUserUtils.getAdminUser();
        assertTrue("fixture problem: the caller is not an administrator", administrator.isAdmin());

        final List<String> inodes = valuesFrom(GraphqlQueryRunner.executeAndExpectSuccess(
                String.format("{ search(query: \"+contentType:%s\") { inode } }",
                        draftType.variable()),
                administrator), "search", "inode");
        assertTrue("an administrator must still get the newest version: " + inodes,
                inodes.contains(publishedWithDraft.getInode()));
        assertTrue("an administrator must still get the item never published: " + inodes,
                inodes.contains(neverPublished.getInode()));
    }

    /**
     * Builds the HTTP request a logged-in user would send, carrying no page mode of its own.
     *
     * @param user the user the request belongs to
     * @return the request
     */
    private static HttpServletRequest requestOf(final User user) {
        final HttpServletRequest request = new MockAttributeRequest(
                new MockHttpRequestIntegrationTest("localhost", "/api/v1/graphql").request())
                .request();
        request.setAttribute(WebKeys.USER, user);
        return request;
    }

    /** A check that may throw. */
    @FunctionalInterface
    private interface Check {
        void run() throws Exception;
    }

    /**
     * Runs the untyped search root field as the anonymous user with the given limit.
     *
     * @param query the Lucene query to run
     * @param limit the limit to ask for
     * @return the identifiers the query returned
     */
    private static List<String> identifiersFromSearch(final String query, final int limit)
            throws Exception {
        return identifiersFrom(GraphqlQueryRunner.executeAndExpectSuccess(
                String.format("{ search(query: \"%s\", limit: %d) { identifier } }", query, limit),
                anonymous), "search");
    }

    /**
     * Saves a live item of the shared content type, on the given variant when one is passed.
     *
     * @param onVariant the variant to version the item on, or null for the default variant
     * @return the published contentlet
     */
    private static Contentlet publishedItem(final Variant onVariant) {
        final ContentletDataGen dataGen = new ContentletDataGen(contentType.id()).host(site)
                .setPolicy(IndexPolicy.WAIT_FOR);
        Optional.ofNullable(onVariant).ifPresent(dataGen::variant);
        final Contentlet contentlet = dataGen.nextPersisted();
        ContentletDataGen.publish(contentlet);
        return contentlet;
    }

    /**
     * Runs the typed collection field of the shared content type as the anonymous user.
     *
     * @param identifier the identifier to ask for
     * @return the identifiers the query returned
     */
    private static List<String> identifiersFromCollection(final String identifier)
            throws Exception {
        final String field = contentType.variable() + "Collection";
        return identifiersFrom(GraphqlQueryRunner.executeAndExpectSuccess(
                String.format("{ %s(query: \"+identifier:%s\") { identifier } }", field,
                        identifier), anonymous), field);
    }

    /**
     * Runs the untyped search root field as the anonymous user.
     *
     * @param query the Lucene query to run
     * @return the identifiers the query returned
     */
    private static List<String> identifiersFromSearch(final String query) throws Exception {
        return identifiersFrom(GraphqlQueryRunner.executeAndExpectSuccess(
                String.format("{ search(query: \"%s\") { identifier } }", query), anonymous),
                "search");
    }

    /**
     * Runs the untyped search root field as the anonymous user, asking for inodes rather than
     * identifiers, so the version that answered can be told apart.
     *
     * @param query the Lucene query to run
     * @return the inodes the query returned
     */
    private static List<String> inodesFromSearch(final String query) throws Exception {
        return valuesFrom(GraphqlQueryRunner.executeAndExpectSuccess(
                String.format("{ search(query: \"%s\") { inode } }", query), anonymous),
                "search", "inode");
    }

    /**
     * Reads the identifier of every row a root field returned.
     *
     * @param data the data map of an execution result
     * @param field the root field the rows sit under
     * @return the identifiers, in the order the query returned them
     */
    private static List<String> identifiersFrom(final Map<String, Object> data,
            final String field) {
        return valuesFrom(data, field, "identifier");
    }

    /**
     * Reads one field out of every row a root field returned.
     *
     * @param data the data map of an execution result
     * @param field the root field the rows sit under
     * @param key the row field to read
     * @return the values, in the order the query returned them
     */
    @SuppressWarnings("unchecked")
    private static List<String> valuesFrom(final Map<String, Object> data, final String field,
            final String key) {
        final Object rows = data.get(field);
        assertTrue("the root field " + field + " returned nothing at all: " + data,
                rows instanceof List);
        return ((List<Map<String, Object>>) rows).stream()
                .map(row -> String.valueOf(row.get(key))).collect(
                        java.util.stream.Collectors.toList());
    }
}
