package com.dotcms.contenttype.business;

import com.dotcms.IntegrationTestBase;
import com.dotcms.concurrent.DotConcurrentFactory;
import com.dotcms.concurrent.DotConcurrentFactory.SubmitterConfigBuilder;
import com.dotcms.concurrent.DotSubmitter;
import com.dotcms.JUnit4WeldRunner;
import com.dotcms.api.web.HttpServletRequestThreadLocal;
import com.dotcms.content.elasticsearch.constants.ESMappingConstants;
import com.dotcms.contenttype.model.field.Field;
import com.dotcms.contenttype.model.field.TextField;
import com.dotcms.contenttype.model.type.ContentType;
import com.dotcms.datagen.ContentTypeDataGen;
import com.dotcms.datagen.ContentletDataGen;
import com.dotcms.datagen.FieldDataGen;
import com.dotcms.datagen.FolderDataGen;
import com.dotcms.datagen.LanguageDataGen;
import com.dotcms.datagen.RoleDataGen;
import com.dotcms.datagen.SiteDataGen;
import com.dotcms.datagen.UserDataGen;
import com.dotcms.datagen.VariantDataGen;
import com.dotcms.mock.request.MockAttributeRequest;
import com.dotcms.mock.request.MockHeaderRequest;
import com.dotcms.mock.request.MockHttpRequestIntegrationTest;
import com.dotcms.mock.request.MockSessionRequest;
import com.dotcms.repackage.org.directwebremoting.guice.ApplicationScoped;
import com.dotcms.rest.EmptyHttpResponse;
import com.dotcms.rest.ResponseEntityView;
import com.dotcms.rest.api.v1.workflow.WorkflowResource;
import com.dotcms.variant.VariantAPI;
import com.dotcms.variant.model.Variant;
import com.dotcms.util.IntegrationTestInitService;
import com.dotcms.workflow.form.FireActionForm;
import com.dotmarketing.beans.Host;
import com.dotmarketing.beans.Permission;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.ApiProvider;
import com.dotmarketing.business.CacheLocator;
import com.dotmarketing.business.PermissionAPI;
import com.dotmarketing.business.PermissionCache;
import com.dotmarketing.business.Role;
import com.dotmarketing.common.db.DotConnect;
import com.dotmarketing.common.reindex.ReindexQueueAPI;
import com.dotmarketing.common.reindex.ReindexQueueAPIImpl;
import com.dotmarketing.common.reindex.ReindexThread;
import com.dotmarketing.db.LocalTransaction;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.portlets.contentlet.business.ContentletAPI;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.portlets.contentlet.model.ContentletVersionInfo;
import com.dotmarketing.portlets.contentlet.model.IndexPolicy;
import com.dotmarketing.portlets.folders.model.Folder;
import com.dotmarketing.portlets.languagesmanager.model.Language;
import com.dotmarketing.portlets.structure.model.ContentletRelationships;
import com.dotmarketing.portlets.workflows.business.WorkflowAPI.SystemAction;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.DateUtil;
import com.dotmarketing.util.UtilMethods;
import com.liferay.portal.model.User;
import io.vavr.control.Try;
import com.dotcms.test.util.ApiTokenTestUtils;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import javax.servlet.http.HttpServletRequest;
import javax.ws.rs.core.Response;
import org.junit.Assert;
import org.junit.BeforeClass;
import org.junit.ClassRule;
import org.junit.Test;

import java.util.List;
import org.junit.runner.RunWith;

/**
 * Test for the {@link ContentTypeInitializer}
 * @author jsanca
 */
public class ContentTypeInitializerTest extends IntegrationTestBase {

    @ClassRule
    public static final ApiTokenTestUtils TOKEN_UTILS = new ApiTokenTestUtils();

    @BeforeClass
    public static void prepare() throws Exception {

        //Setting web app environment
        IntegrationTestInitService.getInstance().init();
    }

    /**
     * Method to test: {@link com.dotmarketing.portlets.contentlet.business.ContentletAPI#search(String, int, int, String, User, boolean)}
     * Given Scenario: Creates a few favorite pages
     * ExpectedResult: On search, since favorite pages are system content, they should not be returned
     *
     */
    @Test
    public void test_system_field() throws Exception {

        final ContentType contentType = Try.of(()-> APILocator.getContentTypeAPI(APILocator.systemUser())
                .find(ContentTypeInitializer.FAVORITE_PAGE_VAR_NAME)).getOrNull();

        new ContentletDataGen(contentType).setPolicy(IndexPolicy.WAIT_FOR)
                .setProperty("title", "test").setProperty("url", "test" + System.currentTimeMillis()).nextPersisted();
        new ContentletDataGen(contentType).setPolicy(IndexPolicy.WAIT_FOR)
                .setProperty("title", "test").setProperty("url", "test" + System.currentTimeMillis()).nextPersisted();
        new ContentletDataGen(contentType).setPolicy(IndexPolicy.WAIT_FOR)
                .setProperty("title", "test").setProperty("url", "test" + System.currentTimeMillis()).nextPersisted();

        final StringBuffer luceneQuery = new StringBuffer();
        luceneQuery.append("+contentType:"+contentType.variable() + " ");
        luceneQuery.append("+" + ESMappingConstants.SYSTEM_TYPE + ":false ");
        final List<Contentlet> contentlets = APILocator.getContentletAPI().search(luceneQuery.toString(),
                0, 10, null, APILocator.systemUser(), false);

        Assert.assertNotNull("The contentlets shouldn't be null", contentlets);
        Assert.assertTrue("Should not return any contentlet since they are system contentlets",contentlets.isEmpty());
    }

    /**
     * Method to test: {@link ContentTypeInitializer#init()}
     * Given Scenario: If the content type exists is being deleted, and try the initializer to see if works
     * ExpectedResult: The content type should be created
     *
     */
    @Test
    public void test_content_type_init() throws Exception {
        // make sure its cached. see https://github.com/dotCMS/dotCMS/issues/2465
        final ContentTypeAPI contentTypeAPI = APILocator.getContentTypeAPI(APILocator.systemUser());

        ContentType contentType = Try.of(()-> APILocator.getContentTypeAPI(APILocator.systemUser())
                .find(ContentTypeInitializer.FAVORITE_PAGE_VAR_NAME)).getOrNull();

        if (null != contentType) {
            contentTypeAPI.delete(contentType);
        }

        new ContentTypeInitializer().init();

        contentType = Try.of(()->APILocator.getContentTypeAPI(APILocator.systemUser())
                .find(ContentTypeInitializer.FAVORITE_PAGE_VAR_NAME)).getOrNull();

        Assert.assertNotNull("The content type dotFavoritePage shouldn't be null", contentType);

        Assert.assertTrue("CT : "+contentType, contentType.fieldMap().get("order").indexed());
        //we make sure the url field isn't unique
        Assert.assertFalse("CT : "+contentType,contentType.fieldMap().get("url").unique());

        //we make sure there is no content type using the legacy name
        Assert.assertNull(Try.of(()->APILocator.getContentTypeAPI(APILocator.systemUser())
                .find(ContentTypeInitializer.LEGACY_FAVORITE_PAGE_VAR_NAME)).getOrNull());

        checkPermissionsOnContentlet(contentType);
    }

    /** USE, EDIT, PUBLISH and EDIT_PERMISSIONS: the bits the initializer gives CMS Owner. */
    private static final int OWNER_BITS = PermissionAPI.PERMISSION_USE | PermissionAPI.PERMISSION_EDIT
            | PermissionAPI.PERMISSION_PUBLISH | PermissionAPI.PERMISSION_EDIT_PERMISSIONS;

    /**
     * Method to test: {@link ContentTypeInitializer#init()} and saving a favorite page through
     * {@link WorkflowResource#fireActionDefaultSinglePart}, the call the Favorite Page dialog makes.
     * Given Scenario: The favorite page content type is in the state the starter ships: an
     * individual CMS Owner row and no row its contentlets inherit. A back-end user saves one
     * favorite before the initializer runs and one after, without a permission list.
     * ExpectedResult: The favorite saved before cannot be read anonymously even then, since the
     * save gives it its own CMS Owner row. After the initializer runs, both favorites can be read
     * by their owner only: not anonymously, not by a front-end user and not by another back-end
     * user.
     */
    @Test
    public void test_favorite_pages_are_readable_only_by_their_owner() throws Exception {

        final PermissionAPI permissionAPI = APILocator.getPermissionAPI();
        final Role cmsOwner = APILocator.getRoleAPI().loadCMSOwnerRole();
        ContentType contentType = APILocator.getContentTypeAPI(APILocator.systemUser())
                .find(ContentTypeInitializer.FAVORITE_PAGE_VAR_NAME);
        permissionAPI.removePermissions(contentType);
        permissionAPI.save(new Permission(contentType.getPermissionId(), cmsOwner.getId(), OWNER_BITS, true),
                contentType, APILocator.systemUser(), false);

        final User owner = new UserDataGen().active(true)
                .roles(APILocator.getRoleAPI().loadBackEndUserRole()).nextPersisted();
        final User otherBackEndUser = new UserDataGen().active(true)
                .roles(APILocator.getRoleAPI().loadBackEndUserRole()).nextPersisted();
        final User frontEndUser = new UserDataGen().active(true)
                .roles(APILocator.getRoleAPI().loadFrontEndUserRole()).nextPersisted();
        final User anonymous = APILocator.getUserAPI().getAnonymousUser();
        final List<Contentlet> favorites = new ArrayList<>();
        try {

            final Contentlet savedBefore = saveFavoriteAs(owner);
            favorites.add(savedBefore);
            // in the starter state the type passes nothing to its contentlets, so the save gives
            // the favorite its own CMS Owner row rather than letting it inherit from the System Host
            Assert.assertFalse("In the starter state a favorite must not inherit anonymous READ from the System Host",
                    permissionAPI.doesUserHavePermission(savedBefore, PermissionAPI.PERMISSION_READ, anonymous, true));

            // The check above cached its answer; the initializer must drop it when it repairs.
            new ContentTypeInitializer().init();

            final Contentlet savedAfter = saveFavoriteAs(owner);
            favorites.add(savedAfter);
            for (final Contentlet favorite : favorites) {

                Assert.assertTrue("The owner must read the favorite",
                        permissionAPI.doesUserHavePermission(favorite, PermissionAPI.PERMISSION_READ, owner, true));
                for (final User reader : List.of(anonymous, frontEndUser, otherBackEndUser)) {

                    if (permissionAPI.doesUserHavePermission(favorite, PermissionAPI.PERMISSION_READ, reader, true)) {

                        Assert.fail(reader.getUserId() + " must not read a favorite owned by someone else: "
                                + describePermissions(favorite, favorite == savedBefore ? "saved before init" : "saved after init"));
                    }
                }
            }

            final String query = "+contentType:" + ContentTypeInitializer.FAVORITE_PAGE_VAR_NAME
                    + " +identifier:" + savedAfter.getIdentifier();
            Assert.assertEquals("The owner must find the favorite in a content search", 1,
                    APILocator.getContentletAPI().search(query, 10, 0, null, owner, true).size());
            for (final User reader : List.of(anonymous, frontEndUser, otherBackEndUser)) {

                Assert.assertTrue(reader.getUserId() + " must not find a favorite owned by someone else",
                        APILocator.getContentletAPI().search(query, 10, 0, null, reader, true).isEmpty());
            }

            contentType = APILocator.getContentTypeAPI(APILocator.systemUser())
                    .find(ContentTypeInitializer.FAVORITE_PAGE_VAR_NAME);
            final String cmsOwnerId = cmsOwner.getId();
            Assert.assertTrue("The favorite page content type must pass CMS Owner to its contentlets",
                    permissionAPI.getInheritablePermissions(contentType, true).stream().anyMatch(permission ->
                            Contentlet.class.getCanonicalName().equals(permission.getType())
                                    && cmsOwnerId.equals(permission.getRoleId())
                                    && (permission.getPermission() & OWNER_BITS) == OWNER_BITS));
        } finally {

            favorites.forEach(ContentletDataGen::destroy);
            UserDataGen.remove(owner);
            UserDataGen.remove(otherBackEndUser);
            UserDataGen.remove(frontEndUser);
        }
    }

    /**
     * Method to test: saving a favorite page through
     * {@link WorkflowResource#fireActionDefaultSinglePart}, the call the Favorite Page dialog makes.
     * Given Scenario: The favorite page content type is left as the starter ships it, an
     * individual CMS Owner row and no row its contentlets inherit, as it stays when
     * DO_DEFAULT_PAGE_PERMISSIONS=false turns the initializer's repair off. A back-end user saves
     * a favorite without a permission list.
     * ExpectedResult: The favorite gets its own CMS Owner row, so its owner can read it and an
     * anonymous user and another back-end user cannot, instead of it inheriting from the System
     * Host.
     */
    @Test
    public void test_favorite_saved_while_the_type_passes_nothing_down_is_readable_only_by_its_owner()
            throws Exception {

        final PermissionAPI permissionAPI = APILocator.getPermissionAPI();
        final Role cmsOwner = APILocator.getRoleAPI().loadCMSOwnerRole();
        final ContentType contentType = APILocator.getContentTypeAPI(APILocator.systemUser())
                .find(ContentTypeInitializer.FAVORITE_PAGE_VAR_NAME);
        permissionAPI.removePermissions(contentType);
        permissionAPI.save(new Permission(contentType.getPermissionId(), cmsOwner.getId(), OWNER_BITS, true),
                contentType, APILocator.systemUser(), false);
        final User owner = new UserDataGen().active(true)
                .roles(APILocator.getRoleAPI().loadBackEndUserRole()).nextPersisted();
        final User otherBackEndUser = new UserDataGen().active(true)
                .roles(APILocator.getRoleAPI().loadBackEndUserRole()).nextPersisted();
        Contentlet favorite = null;
        try {

            favorite = saveFavoriteAs(owner);
            CacheLocator.getPermissionCache().clearCache();

            assertOnlyCMSOwnerRows(favorite);
            Assert.assertTrue("The owner must read the favorite",
                    permissionAPI.doesUserHavePermission(favorite, PermissionAPI.PERMISSION_READ, owner, true));
            for (final User reader : List.of(APILocator.getUserAPI().getAnonymousUser(), otherBackEndUser)) {

                Assert.assertFalse(reader.getUserId() + " must not read a favorite owned by someone else: "
                                + describePermissions(favorite, "favorite"),
                        permissionAPI.doesUserHavePermission(favorite, PermissionAPI.PERMISSION_READ, reader, true));
            }
        } finally {

            if (null != favorite) {
                ContentletDataGen.destroy(favorite);
            }
            UserDataGen.remove(owner);
            UserDataGen.remove(otherBackEndUser);
            new ContentTypeInitializer().init();
        }
    }

    /**
     * Method to test: {@link ContentletAPI#copyContentlet(Contentlet, User, boolean)} on a favorite
     * page.
     * Given Scenario: The initializer's repair has not run, and the favorite page content type
     * passes nothing to its contentlets. A favorite saved before favorites got their own CMS Owner
     * row has no rows of its own, and is copied.
     * ExpectedResult: Once the copy has committed, it has its own CMS Owner row with READ, WRITE
     * and PUBLISH and no row of another role, instead of inheriting from the System Host.
     */
    @Test
    public void test_copy_of_a_favorite_without_own_rows_gets_its_own_owner_row() throws Exception {

        final PermissionAPI permissionAPI = APILocator.getPermissionAPI();
        final Role cmsOwner = APILocator.getRoleAPI().loadCMSOwnerRole();
        final ContentType contentType = APILocator.getContentTypeAPI(APILocator.systemUser())
                .find(ContentTypeInitializer.FAVORITE_PAGE_VAR_NAME);
        permissionAPI.removePermissions(contentType);
        permissionAPI.save(new Permission(contentType.getPermissionId(), cmsOwner.getId(), OWNER_BITS, true),
                contentType, APILocator.systemUser(), false);
        final User owner = new UserDataGen().active(true)
                .roles(APILocator.getRoleAPI().loadBackEndUserRole()).nextPersisted();
        Contentlet favorite = null;
        Contentlet copy = null;
        try {

            favorite = saveFavoriteAs(owner);
            dropOwnRows(favorite);
            Assert.assertEquals("The favorite saved before the change has no rows of its own", 0,
                    new DotConnect().setSQL("select count(*) as total from permission where inode_id = ?")
                            .addParam(favorite.getPermissionId()).getInt("total"));

            // the copy commits when the call returns, and the test configuration runs commit
            // listeners at the commit, so what is read next is the final state
            copy = APILocator.getContentletAPI().copyContentlet(favorite, APILocator.systemUser(), false);
            CacheLocator.getPermissionCache().clearCache();

            assertOwnsOwnerRow(copy);
        } finally {

            if (null != copy) {
                ContentletDataGen.destroy(copy);
            }
            if (null != favorite) {
                ContentletDataGen.destroy(favorite);
            }
            UserDataGen.remove(owner);
            new ContentTypeInitializer().init();
        }
    }

    /**
     * Method to test: {@link ContentletAPI#copyContentlet(Contentlet, User, boolean)} on a favorite
     * page.
     * Given Scenario: The initializer's repair has not run, and the favorite page content type
     * passes nothing to its contentlets. A favorite saved after favorites got their own CMS Owner
     * row, so it has that row, is copied.
     * ExpectedResult: Once the copy has committed, it has its own CMS Owner row with READ, WRITE
     * and PUBLISH and no row of another role.
     */
    @Test
    public void test_copy_of_a_favorite_with_an_owner_row_keeps_the_owner_row() throws Exception {

        final PermissionAPI permissionAPI = APILocator.getPermissionAPI();
        final Role cmsOwner = APILocator.getRoleAPI().loadCMSOwnerRole();
        final ContentType contentType = APILocator.getContentTypeAPI(APILocator.systemUser())
                .find(ContentTypeInitializer.FAVORITE_PAGE_VAR_NAME);
        permissionAPI.removePermissions(contentType);
        permissionAPI.save(new Permission(contentType.getPermissionId(), cmsOwner.getId(), OWNER_BITS, true),
                contentType, APILocator.systemUser(), false);
        final User owner = new UserDataGen().active(true)
                .roles(APILocator.getRoleAPI().loadBackEndUserRole()).nextPersisted();
        Contentlet favorite = null;
        Contentlet copy = null;
        try {

            favorite = saveFavoriteAs(owner);
            assertOwnsOwnerRow(favorite);

            copy = APILocator.getContentletAPI().copyContentlet(favorite, APILocator.systemUser(), false);
            CacheLocator.getPermissionCache().clearCache();

            assertOwnsOwnerRow(copy);
        } finally {

            if (null != copy) {
                ContentletDataGen.destroy(copy);
            }
            if (null != favorite) {
                ContentletDataGen.destroy(favorite);
            }
            UserDataGen.remove(owner);
            new ContentTypeInitializer().init();
        }
    }

    /**
     * Method to test: saving a favorite page through
     * {@link WorkflowResource#fireActionDefaultSinglePart}, the call the Favorite Page dialog makes.
     * Given Scenario: The initializer's repair has not run (DO_DEFAULT_PAGE_PERMISSIONS=false), and
     * the favorite page content type passes CMS Owner to its contentlets and also passes READ to
     * another role. A back-end user saves a favorite.
     * ExpectedResult: The favorite gets its own CMS Owner row, so the other role resolves no READ on
     * it.
     */
    @Test
    public void test_favorite_saved_while_the_type_passes_another_role_gets_its_own_owner_row()
            throws Exception {

        final PermissionAPI permissionAPI = APILocator.getPermissionAPI();
        final Role otherRole = new RoleDataGen().nextPersisted();
        final ContentType contentType = typePassingOwnerAndAnotherRole(otherRole);
        final User owner = new UserDataGen().active(true)
                .roles(APILocator.getRoleAPI().loadBackEndUserRole()).nextPersisted();
        Contentlet favorite = null;
        try {

            favorite = saveFavoriteAs(owner);
            CacheLocator.getPermissionCache().clearCache();

            assertOnlyCMSOwnerRows(favorite);
            Assert.assertFalse("The type's other role must not read the favorite: "
                            + describePermissions(favorite, "favorite"),
                    permissionAPI.doesRoleHavePermission(favorite, PermissionAPI.PERMISSION_READ, otherRole));
        } finally {

            if (null != favorite) {
                ContentletDataGen.destroy(favorite);
            }
            UserDataGen.remove(owner);
            permissionAPI.removePermissions(contentType);
            RoleDataGen.remove(otherRole, true);
            new ContentTypeInitializer().init();
        }
    }

    /**
     * Method to test: saving an existing favorite page through the contentlet API.
     * Given Scenario: The initializer's repair has not run. A favorite with no rows of its own was
     * saved while the type passed only CMS Owner to its contentlets; the type now also passes READ
     * to another role, which the favorite inherits. The favorite is edited.
     * ExpectedResult: The save gives the favorite its own CMS Owner row, so the other role resolves
     * no READ on it.
     */
    @Test
    public void test_editing_a_favorite_while_the_type_passes_another_role_gives_it_its_own_owner_row()
            throws Exception {

        final PermissionAPI permissionAPI = APILocator.getPermissionAPI();
        final Role cmsOwner = APILocator.getRoleAPI().loadCMSOwnerRole();
        final Role otherRole = new RoleDataGen().nextPersisted();
        ContentType contentType = APILocator.getContentTypeAPI(APILocator.systemUser())
                .find(ContentTypeInitializer.FAVORITE_PAGE_VAR_NAME);
        permissionAPI.removePermissions(contentType);
        permissionAPI.assignPermissions(List.of(
                new Permission(contentType.getPermissionId(), cmsOwner.getId(), OWNER_BITS, true),
                new Permission(Contentlet.class.getCanonicalName(), contentType.getPermissionId(),
                        cmsOwner.getId(), OWNER_BITS, true)),
                contentType, APILocator.systemUser(), false);
        Contentlet favorite = null;
        try {

            favorite = new ContentletDataGen(contentType).host(APILocator.systemHost())
                    .setPolicy(IndexPolicy.WAIT_FOR)
                    .setProperty("title", "favorite").setProperty("url", "/favorite-" + System.nanoTime())
                    .nextPersisted();
            Assert.assertEquals("A favorite saved while the type passes only CMS Owner has no rows of its own", 0,
                    new DotConnect().setSQL("select count(*) as total from permission where inode_id = ?")
                            .addParam(favorite.getPermissionId()).getInt("total"));
            contentType = typePassingOwnerAndAnotherRole(otherRole);
            Assert.assertTrue("Before the edit the favorite inherits the type's other role: "
                            + describePermissions(favorite, "favorite"),
                    permissionAPI.doesRoleHavePermission(favorite, PermissionAPI.PERMISSION_READ, otherRole));

            final Contentlet edit = APILocator.getContentletAPI()
                    .checkout(favorite.getInode(), APILocator.systemUser(), false);
            edit.setProperty("title", "edited");
            favorite = APILocator.getContentletAPI().checkin(edit, APILocator.systemUser(), false);
            CacheLocator.getPermissionCache().clearCache();

            assertOnlyCMSOwnerRows(favorite);
            Assert.assertFalse("The type's other role must not read the edited favorite: "
                            + describePermissions(favorite, "favorite"),
                    permissionAPI.doesRoleHavePermission(favorite, PermissionAPI.PERMISSION_READ, otherRole));
        } finally {

            if (null != favorite) {
                ContentletDataGen.destroy(favorite);
            }
            permissionAPI.removePermissions(contentType);
            RoleDataGen.remove(otherRole, true);
            new ContentTypeInitializer().init();
        }
    }

    /**
     * Method to test: saving a favorite page through
     * {@link WorkflowResource#fireActionDefaultSinglePart}, the call the Favorite Page dialog makes.
     * Given Scenario: The initializer's repair has not run, and the favorite page content type
     * passes CMS Owner and no other role to its contentlets, but only with READ. A back-end user
     * saves a favorite.
     * ExpectedResult: The favorite gets its own CMS Owner row, so its owner can edit it, rather than
     * inheriting a CMS Owner grant without WRITE from the type.
     */
    @Test
    public void test_favorite_saved_while_the_type_passes_owner_without_write_gets_its_own_owner_row()
            throws Exception {

        final PermissionAPI permissionAPI = APILocator.getPermissionAPI();
        final Role cmsOwner = APILocator.getRoleAPI().loadCMSOwnerRole();
        final ContentType contentType = APILocator.getContentTypeAPI(APILocator.systemUser())
                .find(ContentTypeInitializer.FAVORITE_PAGE_VAR_NAME);
        permissionAPI.removePermissions(contentType);
        permissionAPI.assignPermissions(List.of(
                new Permission(contentType.getPermissionId(), cmsOwner.getId(), OWNER_BITS, true),
                new Permission(Contentlet.class.getCanonicalName(), contentType.getPermissionId(),
                        cmsOwner.getId(), PermissionAPI.PERMISSION_READ, true)),
                contentType, APILocator.systemUser(), false);
        CacheLocator.getPermissionCache().clearCache();
        final User owner = new UserDataGen().active(true)
                .roles(APILocator.getRoleAPI().loadBackEndUserRole()).nextPersisted();
        Contentlet favorite = null;
        try {

            favorite = saveFavoriteAs(owner);
            CacheLocator.getPermissionCache().clearCache();

            Assert.assertTrue("The owner must be able to edit the favorite: "
                            + describePermissions(favorite, "favorite"),
                    permissionAPI.doesUserHavePermission(favorite, PermissionAPI.PERMISSION_WRITE, owner, true));
            assertOnlyCMSOwnerRows(favorite);
        } finally {

            if (null != favorite) {
                ContentletDataGen.destroy(favorite);
            }
            UserDataGen.remove(owner);
            permissionAPI.removePermissions(contentType);
            new ContentTypeInitializer().init();
        }
    }

    /**
     * Method to test: the calls the Favorite Page dialog makes through
     * {@link WorkflowResource#fireActionDefaultSinglePart}: PUBLISH to create a favorite and to save
     * every edit of it (title, URL, thumbnail), and DESTROY to delete it.
     * Given Scenario: The initializer's repair has not run, and the favorite page content type
     * passes CMS Owner and no other role to its contentlets, with READ and WRITE but not PUBLISH.
     * A back-end user creates a favorite, renames it and changes its URL, then deletes it.
     * ExpectedResult: Each call succeeds. Publishing an edit and destroying check PUBLISH on the
     * favorite itself, so the favorite needs its own CMS Owner row rather than inheriting the
     * type's grant without PUBLISH.
     */
    @Test
    public void test_owner_can_edit_and_delete_a_favorite_while_the_type_passes_owner_without_publish()
            throws Exception {

        final PermissionAPI permissionAPI = APILocator.getPermissionAPI();
        final Role cmsOwner = APILocator.getRoleAPI().loadCMSOwnerRole();
        final ContentType contentType = APILocator.getContentTypeAPI(APILocator.systemUser())
                .find(ContentTypeInitializer.FAVORITE_PAGE_VAR_NAME);
        permissionAPI.removePermissions(contentType);
        permissionAPI.assignPermissions(List.of(
                new Permission(contentType.getPermissionId(), cmsOwner.getId(), OWNER_BITS, true),
                new Permission(Contentlet.class.getCanonicalName(), contentType.getPermissionId(),
                        cmsOwner.getId(), PermissionAPI.PERMISSION_READ | PermissionAPI.PERMISSION_WRITE, true)),
                contentType, APILocator.systemUser(), false);
        CacheLocator.getPermissionCache().clearCache();
        final User owner = new UserDataGen().active(true)
                .roles(APILocator.getRoleAPI().loadBackEndUserRole()).nextPersisted();
        Contentlet favorite = null;
        try {

            favorite = saveFavoriteAs(owner);
            final String renamedUrl = "/renamed-" + System.nanoTime() + "?language_id=1";
            final Contentlet edited = fireFavoriteAction(owner, SystemAction.PUBLISH, favorite.getInode(), Map.of(
                    "contentType", ContentTypeInitializer.FAVORITE_PAGE_VAR_NAME,
                    "title", "renamed",
                    "url", renamedUrl,
                    "order", 1));
            Assert.assertEquals("The edit must be saved", "renamed", edited.getTitle());
            Assert.assertEquals("The edit must be saved", renamedUrl, edited.getStringProperty("url"));
            Assert.assertTrue("The edit must be published", edited.isLive());
            favorite = edited;

            fireFavoriteAction(owner, SystemAction.DESTROY, favorite.getInode(), Map.of());
            Assert.assertNull("The owner must be able to delete the favorite",
                    APILocator.getContentletAPI().findContentletByIdentifierAnyLanguage(favorite.getIdentifier()));
            favorite = null;
        } finally {

            if (null != favorite) {
                ContentletDataGen.destroy(favorite);
            }
            UserDataGen.remove(owner);
            permissionAPI.removePermissions(contentType);
            new ContentTypeInitializer().init();
        }
    }

    /**
     * Gives the favorite page content type its CMS Owner rows plus a READ row for the given role
     * that its contentlets inherit, as an install can have it while the initializer's repair is
     * off, clears the permission cache and returns the type.
     */
    private static ContentType typePassingOwnerAndAnotherRole(final Role otherRole) throws Exception {

        final PermissionAPI permissionAPI = APILocator.getPermissionAPI();
        final Role cmsOwner = APILocator.getRoleAPI().loadCMSOwnerRole();
        final ContentType contentType = APILocator.getContentTypeAPI(APILocator.systemUser())
                .find(ContentTypeInitializer.FAVORITE_PAGE_VAR_NAME);
        permissionAPI.removePermissions(contentType);
        permissionAPI.assignPermissions(List.of(
                new Permission(contentType.getPermissionId(), cmsOwner.getId(), OWNER_BITS, true),
                new Permission(Contentlet.class.getCanonicalName(), contentType.getPermissionId(),
                        cmsOwner.getId(), OWNER_BITS, true),
                new Permission(Contentlet.class.getCanonicalName(), contentType.getPermissionId(),
                        otherRole.getId(), PermissionAPI.PERMISSION_READ, true)),
                contentType, APILocator.systemUser(), false);
        CacheLocator.getPermissionCache().clearCache();
        return contentType;
    }

    /**
     * Method to test: {@link ContentTypeInitializer#init()}
     * Given Scenario: The favorite page content type already has both CMS Owner rows, plus a READ
     * row for CMS Anonymous that its contentlets inherit.
     * ExpectedResult: The initializer replaces the type's rows, so the anonymous row is gone and a
     * favorite saved afterwards cannot be read anonymously.
     */
    @Test
    public void test_init_removes_rows_of_other_roles_from_favorite_page_type() throws Exception {

        final PermissionAPI permissionAPI = APILocator.getPermissionAPI();
        final Role cmsOwner = APILocator.getRoleAPI().loadCMSOwnerRole();
        final Role anonymousRole = APILocator.getRoleAPI().loadCMSAnonymousRole();
        final ContentType contentType = APILocator.getContentTypeAPI(APILocator.systemUser())
                .find(ContentTypeInitializer.FAVORITE_PAGE_VAR_NAME);
        permissionAPI.removePermissions(contentType);
        permissionAPI.assignPermissions(List.of(
                new Permission(contentType.getPermissionId(), cmsOwner.getId(), OWNER_BITS, true),
                new Permission(Contentlet.class.getCanonicalName(), contentType.getPermissionId(),
                        cmsOwner.getId(), OWNER_BITS, true),
                new Permission(Contentlet.class.getCanonicalName(), contentType.getPermissionId(),
                        anonymousRole.getId(), PermissionAPI.PERMISSION_READ, true)),
                contentType, APILocator.systemUser(), false);

        new ContentTypeInitializer().init();

        final String anonymousRoleId = anonymousRole.getId();
        Assert.assertTrue("The favorite page content type must not pass CMS Anonymous to its contentlets",
                permissionAPI.getInheritablePermissions(contentType, true).stream()
                        .noneMatch(permission -> anonymousRoleId.equals(permission.getRoleId())));

        final User owner = new UserDataGen().active(true)
                .roles(APILocator.getRoleAPI().loadBackEndUserRole()).nextPersisted();
        Contentlet favorite = null;
        try {

            favorite = saveFavoriteAs(owner);
            Assert.assertFalse("A favorite must not be readable anonymously",
                    permissionAPI.doesUserHavePermission(favorite, PermissionAPI.PERMISSION_READ,
                            APILocator.getUserAPI().getAnonymousUser(), true));
        } finally {

            if (null != favorite) {
                ContentletDataGen.destroy(favorite);
            }
            UserDataGen.remove(owner);
        }
    }

    /**
     * Method to test: {@link ContentTypeInitializer#init()}
     * Given Scenario: The favorite page content type already has both CMS Owner rows, so the
     * favorites' own rows are not reset, plus a READ row for CMS Anonymous its contentlets inherit.
     * A favorite on the System Host is indexed while that row is there, so an anonymous search
     * finds it.
     * ExpectedResult: The repair still queues the favorite for reindex, so once the queue drains
     * an anonymous search no longer finds it.
     */
    @Test
    public void test_init_reindexes_favorites_when_removing_rows_of_other_roles() throws Exception {

        final PermissionAPI permissionAPI = APILocator.getPermissionAPI();
        final Role cmsOwner = APILocator.getRoleAPI().loadCMSOwnerRole();
        final ContentType contentType = APILocator.getContentTypeAPI(APILocator.systemUser())
                .find(ContentTypeInitializer.FAVORITE_PAGE_VAR_NAME);
        permissionAPI.removePermissions(contentType);
        permissionAPI.assignPermissions(List.of(
                new Permission(contentType.getPermissionId(), cmsOwner.getId(), OWNER_BITS, true),
                new Permission(Contentlet.class.getCanonicalName(), contentType.getPermissionId(),
                        cmsOwner.getId(), OWNER_BITS, true),
                new Permission(Contentlet.class.getCanonicalName(), contentType.getPermissionId(),
                        APILocator.getRoleAPI().loadCMSAnonymousRole().getId(),
                        PermissionAPI.PERMISSION_READ, true)),
                contentType, APILocator.systemUser(), false);

        final Contentlet favorite = new ContentletDataGen(contentType).host(APILocator.systemHost())
                .setPolicy(IndexPolicy.WAIT_FOR)
                .setProperty("title", "favorite").setProperty("url", "/favorite-" + System.nanoTime())
                .nextPersistedAndPublish();
        try {

            dropOwnRows(favorite);
            final User anonymous = APILocator.getUserAPI().getAnonymousUser();
            final String query = "+contentType:" + ContentTypeInitializer.FAVORITE_PAGE_VAR_NAME
                    + " +identifier:" + favorite.getIdentifier();
            Assert.assertEquals("Before the repair the favorite must be indexed as anonymously readable",
                    1, APILocator.getContentletAPI().search(query, 10, 0, null, anonymous, true).size());

            new ContentTypeInitializer().init();

            final long deadline = System.currentTimeMillis() + 60_000;
            while (!APILocator.getContentletAPI().search(query, 10, 0, null, anonymous, true).isEmpty()
                    && System.currentTimeMillis() < deadline) {
                DateUtil.sleep(1000);
            }
            Assert.assertTrue("After the repair an anonymous search must not find the favorite; reindex queue holds "
                            + APILocator.getReindexQueueAPI().recordsInQueue() + " record(s): "
                            + describePermissions(favorite, "favorite"),
                    APILocator.getContentletAPI().search(query, 10, 0, null, anonymous, true).isEmpty());
        } finally {

            ContentletDataGen.destroy(favorite);
        }
    }

    /**
     * Method to test: {@link ContentTypeInitializer#init()}
     * Given Scenario: As in the test above, a favorite is indexed while the type passes a CMS
     * Anonymous READ row to its contentlets. The reindex thread is held while the repair runs, and
     * right after it the favorite's old permissions are put back in the permission cache, as a
     * lookup that read them before the repair committed and cached them after the cache was
     * cleared would. The reindex then runs and indexes those old permissions.
     * ExpectedResult: The repair clears the cache and queues the favorites for reindex again a
     * short time later, so an anonymous search stops finding the favorite.
     */
    @Test
    public void test_init_reindexes_favorites_again_after_old_permissions_are_cached() throws Exception {

        final PermissionAPI permissionAPI = APILocator.getPermissionAPI();
        final Role cmsOwner = APILocator.getRoleAPI().loadCMSOwnerRole();
        final ContentType contentType = APILocator.getContentTypeAPI(APILocator.systemUser())
                .find(ContentTypeInitializer.FAVORITE_PAGE_VAR_NAME);
        permissionAPI.removePermissions(contentType);
        permissionAPI.assignPermissions(List.of(
                new Permission(contentType.getPermissionId(), cmsOwner.getId(), OWNER_BITS, true),
                new Permission(Contentlet.class.getCanonicalName(), contentType.getPermissionId(),
                        cmsOwner.getId(), OWNER_BITS, true),
                new Permission(Contentlet.class.getCanonicalName(), contentType.getPermissionId(),
                        APILocator.getRoleAPI().loadCMSAnonymousRole().getId(),
                        PermissionAPI.PERMISSION_READ, true)),
                contentType, APILocator.systemUser(), false);

        final Contentlet favorite = new ContentletDataGen(contentType).host(APILocator.systemHost())
                .setPolicy(IndexPolicy.WAIT_FOR)
                .setProperty("title", "favorite").setProperty("url", "/favorite-" + System.nanoTime())
                .nextPersistedAndPublish();
        try {

            dropOwnRows(favorite);
            final User anonymous = APILocator.getUserAPI().getAnonymousUser();
            final String query = "+contentType:" + ContentTypeInitializer.FAVORITE_PAGE_VAR_NAME
                    + " +identifier:" + favorite.getIdentifier();
            Assert.assertEquals("Before the repair the favorite must be indexed as anonymously readable",
                    1, APILocator.getContentletAPI().search(query, 10, 0, null, anonymous, true).size());
            permissionAPI.getPermissions(favorite);
            final Method getCached = PermissionCache.class.getDeclaredMethod("getPermissionsFromCache", String.class);
            final Method putCached = PermissionCache.class.getDeclaredMethod("addToPermissionCache", String.class, List.class);
            getCached.setAccessible(true);
            putCached.setAccessible(true);
            final Object oldPermissions = getCached.invoke(CacheLocator.getPermissionCache(), favorite.getPermissionId());
            Assert.assertNotNull("Reading the favorite's permissions must cache them", oldPermissions);

            Config.setProperty("ALLOW_MANUAL_REINDEX_UNPAUSE", true);
            ReindexThread.pause();
            try {

                new ContentTypeInitializer().init();
                // the cache put is not public API, so a lookup's late put is made through reflection
                putCached.invoke(CacheLocator.getPermissionCache(), favorite.getPermissionId(), oldPermissions);
            } finally {

                ReindexThread.unpause();
                Config.setProperty("ALLOW_MANUAL_REINDEX_UNPAUSE", false);
            }

            final long deadline = System.currentTimeMillis() + 90_000;
            while (!APILocator.getContentletAPI().search(query, 10, 0, null, anonymous, true).isEmpty()
                    && System.currentTimeMillis() < deadline) {
                DateUtil.sleep(1000);
            }
            Assert.assertTrue("After the repair an anonymous search must not find the favorite; reindex queue holds "
                            + APILocator.getReindexQueueAPI().recordsInQueue() + " record(s): "
                            + describePermissions(favorite, "favorite"),
                    APILocator.getContentletAPI().search(query, 10, 0, null, anonymous, true).isEmpty());
        } finally {

            ContentletDataGen.destroy(favorite);
        }
    }

    /**
     * Method to test: {@link ContentTypeInitializer#init()}
     * Given Scenario: A favorite is indexed while the type passes a CMS Anonymous READ row to its
     * contentlets. That row is then deleted in the database without a reindex, so the type's rows
     * are correct and the index is stale, as when a repair committed and its node stopped before
     * the delayed cache clear and reindex ran. The pending cleanup key that repair wrote is still
     * there.
     * ExpectedResult: The next start finds the type correct and repairs nothing, but finishes the
     * pending cleanup: an anonymous search stops finding the favorite, and the key is deleted once
     * the delayed step has run.
     */
    @Test
    public void test_init_finishes_cleanup_left_pending_by_a_stopped_node() throws Exception {

        final PermissionAPI permissionAPI = APILocator.getPermissionAPI();
        final Role cmsOwner = APILocator.getRoleAPI().loadCMSOwnerRole();
        final Role anonymousRole = APILocator.getRoleAPI().loadCMSAnonymousRole();
        final ContentType contentType = APILocator.getContentTypeAPI(APILocator.systemUser())
                .find(ContentTypeInitializer.FAVORITE_PAGE_VAR_NAME);
        // a delayed step left by an earlier test would reindex the favorite on its own; wait for
        // the last one to delete the key first
        final long idleDeadline = System.currentTimeMillis() + 60_000;
        while (pendingCleanupKeyExists() && System.currentTimeMillis() < idleDeadline) {
            DateUtil.sleep(1000);
        }
        APILocator.getSystemAPI().getSystemTable()
                .set(ContentTypeInitializer.FAVORITE_PAGE_PERMISSIONS_RESET_KEY, "true");
        permissionAPI.removePermissions(contentType);
        permissionAPI.assignPermissions(List.of(
                new Permission(contentType.getPermissionId(), cmsOwner.getId(), OWNER_BITS, true),
                new Permission(Contentlet.class.getCanonicalName(), contentType.getPermissionId(),
                        cmsOwner.getId(), OWNER_BITS, true),
                new Permission(Contentlet.class.getCanonicalName(), contentType.getPermissionId(),
                        anonymousRole.getId(), PermissionAPI.PERMISSION_READ, true)),
                contentType, APILocator.systemUser(), false);

        final Contentlet favorite = new ContentletDataGen(contentType).host(APILocator.systemHost())
                .setPolicy(IndexPolicy.WAIT_FOR)
                .setProperty("title", "favorite").setProperty("url", "/favorite-" + System.nanoTime())
                .nextPersistedAndPublish();
        try {

            dropOwnRows(favorite);
            final User anonymous = APILocator.getUserAPI().getAnonymousUser();
            final String query = "+contentType:" + ContentTypeInitializer.FAVORITE_PAGE_VAR_NAME
                    + " +identifier:" + favorite.getIdentifier();
            Assert.assertEquals("Before the cleanup the favorite must be indexed as anonymously readable",
                    1, APILocator.getContentletAPI().search(query, 10, 0, null, anonymous, true).size());

            new DotConnect().executeUpdate("delete from permission where inode_id = ? and roleid = ?",
                    contentType.getPermissionId(), anonymousRole.getId());
            CacheLocator.getPermissionCache().clearCache();
            APILocator.getSystemAPI().getSystemTable()
                    .set(ContentTypeInitializer.FAVORITE_PAGE_PERMISSIONS_CLEANUP_PENDING_KEY, "true");
            Assert.assertEquals("The stale index must still let an anonymous search find the favorite",
                    1, APILocator.getContentletAPI().search(query, 10, 0, null, anonymous, true).size());

            new ContentTypeInitializer().init();

            final long deadline = System.currentTimeMillis() + 90_000;
            while ((!APILocator.getContentletAPI().search(query, 10, 0, null, anonymous, true).isEmpty()
                    || pendingCleanupKeyExists()) && System.currentTimeMillis() < deadline) {
                DateUtil.sleep(1000);
            }
            Assert.assertTrue("After the start an anonymous search must not find the favorite; reindex queue holds "
                            + APILocator.getReindexQueueAPI().recordsInQueue() + " record(s): "
                            + describePermissions(favorite, "favorite"),
                    APILocator.getContentletAPI().search(query, 10, 0, null, anonymous, true).isEmpty());
            Assert.assertFalse("The pending cleanup key must be deleted once the delayed step has run",
                    pendingCleanupKeyExists());
        } finally {

            ContentletDataGen.destroy(favorite);
        }
    }

    private static boolean pendingCleanupKeyExists() throws DotDataException {

        return new DotConnect().setSQL("select count(*) as total from system_table where key = ?")
                .addParam(ContentTypeInitializer.FAVORITE_PAGE_PERMISSIONS_CLEANUP_PENDING_KEY)
                .getInt("total") > 0;
    }

    private static String pendingCleanupValue() throws DotDataException {

        final List<Map<String, Object>> rows = new DotConnect()
                .setSQL("select value from system_table where key = ?")
                .addParam(ContentTypeInitializer.FAVORITE_PAGE_PERMISSIONS_CLEANUP_PENDING_KEY)
                .loadObjectResults();
        return rows.isEmpty() ? null : String.valueOf(rows.get(0).get("value"));
    }

    /**
     * Method to test: {@link ContentTypeInitializer#finishPermissionCleanup(ContentType, String)}
     * Given Scenario: A repair left the pending cleanup key, and the delayed step runs while
     * adding the favorites to the reindex queue fails.
     * ExpectedResult: The key stays, so the next start runs the step again. Once queuing works,
     * the step deletes it.
     */
    @Test
    public void test_delayed_cleanup_keeps_the_pending_key_when_the_favorites_cannot_be_queued() throws Exception {

        final ContentType contentType = APILocator.getContentTypeAPI(APILocator.systemUser())
                .find(ContentTypeInitializer.FAVORITE_PAGE_VAR_NAME);
        final String cleanupId = UUID.randomUUID().toString();
        try {

            APILocator.getSystemAPI().getSystemTable()
                    .set(ContentTypeInitializer.FAVORITE_PAGE_PERMISSIONS_CLEANUP_PENDING_KEY, cleanupId);
            final ReindexQueueAPI failingQueue = new ReindexQueueAPIImpl() {
                @Override
                public int addIdentifierReindex(final Collection<String> ids) throws DotDataException {
                    throw new DotDataException("queue unavailable");
                }
            };

            new ContentTypeInitializer(failingQueue).finishPermissionCleanup(contentType, cleanupId);
            Assert.assertEquals("The key must stay when the favorites could not be queued",
                    cleanupId, pendingCleanupValue());

            new ContentTypeInitializer().finishPermissionCleanup(contentType, cleanupId);
            Assert.assertNull("The key must be deleted once the favorites are queued", pendingCleanupValue());
        } finally {

            new DotConnect().executeUpdate("delete from system_table where key = ? and value = ?",
                    ContentTypeInitializer.FAVORITE_PAGE_PERMISSIONS_CLEANUP_PENDING_KEY, cleanupId);
        }
    }

    /**
     * Method to test: {@link ContentTypeInitializer#finishPermissionCleanup(ContentType, String)}
     * Given Scenario: The delayed step of an older repair runs after a newer repair has written
     * its own value to the pending cleanup key.
     * ExpectedResult: The older step leaves the newer value, and the newer repair's own step
     * deletes it.
     */
    @Test
    public void test_delayed_cleanup_of_an_older_repair_keeps_a_newer_pending_key() throws Exception {

        final ContentType contentType = APILocator.getContentTypeAPI(APILocator.systemUser())
                .find(ContentTypeInitializer.FAVORITE_PAGE_VAR_NAME);
        final String olderId = UUID.randomUUID().toString();
        final String newerId = UUID.randomUUID().toString();
        try {

            APILocator.getSystemAPI().getSystemTable()
                    .set(ContentTypeInitializer.FAVORITE_PAGE_PERMISSIONS_CLEANUP_PENDING_KEY, newerId);

            new ContentTypeInitializer().finishPermissionCleanup(contentType, olderId);
            Assert.assertEquals("An older repair's step must leave a newer repair's key",
                    newerId, pendingCleanupValue());

            new ContentTypeInitializer().finishPermissionCleanup(contentType, newerId);
            Assert.assertNull("The newer repair's step must delete its own key", pendingCleanupValue());
        } finally {

            new DotConnect().executeUpdate("delete from system_table where key = ? and value = ?",
                    ContentTypeInitializer.FAVORITE_PAGE_PERMISSIONS_CLEANUP_PENDING_KEY, newerId);
        }
    }

    /**
     * Method to test: {@link ContentTypeInitializer#init()}
     * Given Scenario: The favorite page content type already has its CMS Owner rows. A favorite is
     * given its own rows, sharing it with another back-end user, and the initializer runs again,
     * as on a later start.
     * ExpectedResult: The favorite keeps its own rows and the other user can still read it.
     */
    @Test
    public void test_init_keeps_own_rows_of_a_favorite_when_type_is_correct() throws Exception {

        new ContentTypeInitializer().init();
        assertSharedFavoriteSurvivesInit();
    }

    /**
     * Method to test: {@link ContentTypeInitializer#init()}
     * Given Scenario: The favorite page content type has both CMS Owner rows plus a READ row for
     * CMS Anonymous its contentlets inherit, and a favorite has its own rows sharing it with
     * another back-end user.
     * ExpectedResult: The initializer removes the anonymous row from the type but leaves the
     * favorite's own rows, so the other user can still read it.
     */
    @Test
    public void test_init_keeps_own_rows_of_a_favorite_when_repairing_type_rows() throws Exception {

        final PermissionAPI permissionAPI = APILocator.getPermissionAPI();
        final Role cmsOwner = APILocator.getRoleAPI().loadCMSOwnerRole();
        final Role anonymousRole = APILocator.getRoleAPI().loadCMSAnonymousRole();
        final ContentType contentType = APILocator.getContentTypeAPI(APILocator.systemUser())
                .find(ContentTypeInitializer.FAVORITE_PAGE_VAR_NAME);
        permissionAPI.removePermissions(contentType);
        permissionAPI.assignPermissions(List.of(
                new Permission(contentType.getPermissionId(), cmsOwner.getId(), OWNER_BITS, true),
                new Permission(Contentlet.class.getCanonicalName(), contentType.getPermissionId(),
                        cmsOwner.getId(), OWNER_BITS, true),
                new Permission(Contentlet.class.getCanonicalName(), contentType.getPermissionId(),
                        anonymousRole.getId(), PermissionAPI.PERMISSION_READ, true)),
                contentType, APILocator.systemUser(), false);

        assertSharedFavoriteSurvivesInit();

        final String anonymousRoleId = anonymousRole.getId();
        Assert.assertTrue("The favorite page content type must not pass CMS Anonymous to its contentlets",
                permissionAPI.getInheritablePermissions(contentType, true).stream()
                        .noneMatch(permission -> anonymousRoleId.equals(permission.getRoleId())));
    }

    /**
     * Method to test: {@link ContentTypeInitializer#init()}
     * Given Scenario: The favorite page content type is in the state the starter ships, with no
     * row its contentlets inherit, the favorites have not been reset yet, and an existing favorite
     * has its own rows granting CMS Anonymous READ, as favorites saved before the repair may have.
     * ExpectedResult: The first repair removes the favorite's own rows, so it inherits from the
     * type and cannot be read anonymously.
     */
    @Test
    public void test_first_init_resets_own_rows_of_existing_favorites() throws Exception {

        final ContentType contentType = APILocator.getContentTypeAPI(APILocator.systemUser())
                .find(ContentTypeInitializer.FAVORITE_PAGE_VAR_NAME);
        final Role cmsOwner = APILocator.getRoleAPI().loadCMSOwnerRole();
        assertFirstInitResetsOwnRowsOfFavorite(List.of(
                new Permission(contentType.getPermissionId(), cmsOwner.getId(), OWNER_BITS, true)));
    }

    /**
     * Method to test: {@link ContentTypeInitializer#init()}
     * Given Scenario: The favorite page content type already has both CMS Owner rows, as the
     * previous initializer wrote them, but the favorites have not been reset yet, and an existing
     * favorite has its own rows granting CMS Anonymous READ.
     * ExpectedResult: The first repair still removes the favorite's own rows, so it cannot be read
     * anonymously.
     */
    @Test
    public void test_first_init_resets_own_rows_of_existing_favorites_when_type_rows_are_correct() throws Exception {

        final ContentType contentType = APILocator.getContentTypeAPI(APILocator.systemUser())
                .find(ContentTypeInitializer.FAVORITE_PAGE_VAR_NAME);
        final Role cmsOwner = APILocator.getRoleAPI().loadCMSOwnerRole();
        assertFirstInitResetsOwnRowsOfFavorite(List.of(
                new Permission(contentType.getPermissionId(), cmsOwner.getId(), OWNER_BITS, true),
                new Permission(Contentlet.class.getCanonicalName(), contentType.getPermissionId(),
                        cmsOwner.getId(), OWNER_BITS, true)));
    }

    /**
     * Method to test: {@link ContentTypeInitializer#repairDefaultPermissions(ContentType)}
     * Given Scenario: The favorites have not been reset yet. The favorite page content type passes
     * CMS Anonymous READ to its contentlets, and a favorite on the System Host has its own row
     * sharing it with another role.
     * ExpectedResult: The repair returns, for the log, the rows it deletes as they were before the
     * delete, including the favorite's row for the other role and the type's row for CMS
     * Anonymous. A second repair has nothing to do and returns nothing to log.
     */
    @Test
    public void test_first_init_returns_the_permission_rows_it_deletes() throws Exception {

        final PermissionAPI permissionAPI = APILocator.getPermissionAPI();
        final Role cmsOwner = APILocator.getRoleAPI().loadCMSOwnerRole();
        final Role anonymousRole = APILocator.getRoleAPI().loadCMSAnonymousRole();
        final ContentType contentType = prepareFirstInit();
        permissionAPI.assignPermissions(List.of(
                new Permission(contentType.getPermissionId(), cmsOwner.getId(), OWNER_BITS, true),
                new Permission(Contentlet.class.getCanonicalName(), contentType.getPermissionId(),
                        cmsOwner.getId(), OWNER_BITS, true),
                new Permission(Contentlet.class.getCanonicalName(), contentType.getPermissionId(),
                        anonymousRole.getId(), PermissionAPI.PERMISSION_READ, true)),
                contentType, APILocator.systemUser(), false);
        final Role sharedRole = new RoleDataGen().nextPersisted();
        final Contentlet favorite = new ContentletDataGen(contentType).host(APILocator.systemHost())
                .setPolicy(IndexPolicy.WAIT_FOR)
                .setProperty("title", "favorite").setProperty("url", "/favorite-" + System.nanoTime())
                .nextPersisted();
        final ContentTypeInitializer initializer = new ContentTypeInitializer();
        try {

            permissionAPI.assignPermissions(List.of(
                    new Permission(favorite.getPermissionId(), cmsOwner.getId(), OWNER_BITS, true),
                    new Permission(favorite.getPermissionId(), sharedRole.getId(),
                            PermissionAPI.PERMISSION_READ, true)),
                    favorite, APILocator.systemUser(), false);

            final ContentTypeInitializer.Repair repair =
                    LocalTransaction.wrapReturn(() -> initializer.repairDefaultPermissions(contentType));

            Assert.assertNotNull("The first repair must run", repair);
            final List<Map<String, Object>> deleted = repair.deletedRows();
            Assert.assertTrue("The deleted rows must include the favorite's row for the shared role: " + deleted,
                    hasRow(deleted, favorite.getPermissionId(), sharedRole.getId(),
                            PermissionAPI.PERMISSION_READ, PermissionAPI.INDIVIDUAL_PERMISSION_TYPE));
            Assert.assertTrue("The deleted rows must include the type's row for CMS Anonymous: " + deleted,
                    hasRow(deleted, contentType.getPermissionId(), anonymousRole.getId(),
                            PermissionAPI.PERMISSION_READ, Contentlet.class.getCanonicalName()));
            Assert.assertTrue("The favorite's shared row must be gone: " + describePermissions(favorite, "favorite"),
                    new DotConnect().setSQL("select count(*) as total from permission where inode_id = ? and roleid = ?")
                            .addParam(favorite.getPermissionId()).addParam(sharedRole.getId()).getInt("total") == 0);
            Assert.assertNull("A second repair must have nothing to delete",
                    LocalTransaction.wrapReturn(() -> initializer.repairDefaultPermissions(contentType)));
        } finally {

            initializer.finishPermissionCleanup(contentType, pendingCleanupValue());
            ContentletDataGen.destroy(favorite);
            RoleDataGen.remove(sharedRole, true);
        }
    }

    /**
     * Tells whether the rows contain one with the given asset, role, permission bits and
     * permission type.
     */
    private static boolean hasRow(final List<Map<String, Object>> rows, final String inodeId, final String roleId,
                                  final int permission, final String permissionType) {

        return rows.stream().anyMatch(row -> inodeId.equals(row.get("inode_id"))
                && roleId.equals(row.get("roleid"))
                && String.valueOf(permission).equals(String.valueOf(row.get("permission")))
                && permissionType.equals(row.get("permission_type")));
    }

    /**
     * Method to test: {@link ContentTypeInitializer#init()}
     * Given Scenario: The favorites have not been reset yet, and a favorite saved on a site
     * through the API, not the dialog, has its own rows granting CMS Owner only. The site passes
     * CMS Anonymous READ to its contentlets, and a favorite on a site inherits from the site
     * rather than from the content type.
     * ExpectedResult: The first repair leaves the favorite with its own CMS Owner rows, so it does
     * not start inheriting from the site and cannot be read anonymously.
     */
    @Test
    public void test_first_init_keeps_a_favorite_on_a_site_readable_only_by_its_owner() throws Exception {

        final PermissionAPI permissionAPI = APILocator.getPermissionAPI();
        final Role cmsOwner = APILocator.getRoleAPI().loadCMSOwnerRole();
        final ContentType contentType = APILocator.getContentTypeAPI(APILocator.systemUser())
                .find(ContentTypeInitializer.FAVORITE_PAGE_VAR_NAME);
        permissionAPI.removePermissions(contentType);
        permissionAPI.assignPermissions(List.of(
                new Permission(contentType.getPermissionId(), cmsOwner.getId(), OWNER_BITS, true),
                new Permission(Contentlet.class.getCanonicalName(), contentType.getPermissionId(),
                        cmsOwner.getId(), OWNER_BITS, true)),
                contentType, APILocator.systemUser(), false);
        APILocator.getSystemAPI().getSystemTable().delete(ContentTypeInitializer.FAVORITE_PAGE_PERMISSIONS_RESET_KEY);

        final Host site = new SiteDataGen().nextPersisted();
        Contentlet favorite = null;
        try {

            permissionAPI.assignPermissions(List.of(
                    new Permission(Contentlet.class.getCanonicalName(), site.getPermissionId(),
                            APILocator.getRoleAPI().loadCMSAnonymousRole().getId(),
                            PermissionAPI.PERMISSION_READ, true)),
                    site, APILocator.systemUser(), false);
            favorite = moveToSite(new ContentletDataGen(contentType).setPolicy(IndexPolicy.WAIT_FOR)
                    .setProperty("title", "favorite").setProperty("url", "/favorite-" + System.nanoTime())
                    .nextPersisted(), site);
            permissionAPI.assignPermissions(List.of(
                    new Permission(favorite.getPermissionId(), cmsOwner.getId(), OWNER_BITS, true)),
                    favorite, APILocator.systemUser(), false);

            new ContentTypeInitializer().init();

            final String cmsOwnerId = cmsOwner.getId();
            Assert.assertTrue("A favorite on a site must keep its own CMS Owner rows: "
                            + describePermissions(favorite, "favorite"),
                    permissionAPI.getPermissions(favorite, true, true).stream()
                            .anyMatch(permission -> cmsOwnerId.equals(permission.getRoleId())));
            Assert.assertFalse("A favorite on a site must not be readable anonymously: "
                            + describePermissions(favorite, "favorite"),
                    permissionAPI.doesUserHavePermission(favorite, PermissionAPI.PERMISSION_READ,
                            APILocator.getUserAPI().getAnonymousUser(), true));
        } finally {

            if (null != favorite) {
                ContentletDataGen.destroy(favorite);
            }
            APILocator.getHostAPI().archive(site, APILocator.systemUser(), false);
            APILocator.getHostAPI().delete(site, APILocator.systemUser(), false);
        }
    }

    /**
     * Method to test: {@link ContentTypeInitializer#init()}
     * Given Scenario: The favorites have not been reset yet, a site gives a locked role READ on
     * its content, and a favorite is saved on that site.
     * ExpectedResult: The first repair gives the favorite its own CMS Owner rows and no row of the
     * locked role, so that role cannot read it.
     */
    @Test
    public void test_first_init_gives_a_favorite_on_a_site_no_rows_of_a_locked_role() throws Exception {

        final PermissionAPI permissionAPI = APILocator.getPermissionAPI();
        final ContentType contentType = prepareFirstInit();
        final Role lockedRole = new RoleDataGen().nextPersisted();
        final Host site = new SiteDataGen().nextPersisted();
        Contentlet favorite = null;
        try {

            permissionAPI.assignPermissions(List.of(
                    new Permission(Contentlet.class.getCanonicalName(), site.getPermissionId(),
                            lockedRole.getId(), PermissionAPI.PERMISSION_READ, true)),
                    site, APILocator.systemUser(), false);
            APILocator.getRoleAPI().lock(lockedRole);
            final Contentlet saved = new ContentletDataGen(contentType).setPolicy(IndexPolicy.WAIT_FOR)
                    .setProperty("title", "favorite").setProperty("url", "/favorite-" + System.nanoTime())
                    .nextPersisted();

            // moving the favorite queues it for reindex, and a reindex that reads its permissions
            // while it inherits from the site writes a reference to the site; one landing after
            // the repair deleted the references is covered by
            // test_permission_cleanup_deletes_a_late_reference_of_a_favorite_to_its_site, so keep
            // reindexing paused until the repair has committed
            Config.setProperty("ALLOW_MANUAL_REINDEX_UNPAUSE", true);
            ReindexThread.pause();
            try {

                favorite = moveToSite(saved, site);
                new ContentTypeInitializer().init();
            } finally {

                ReindexThread.unpause();
                Config.setProperty("ALLOW_MANUAL_REINDEX_UNPAUSE", false);
            }

            assertOnlyCMSOwnerRows(favorite);
            Assert.assertFalse("The locked role must not read the favorite: "
                            + describePermissions(favorite, "favorite"),
                    permissionAPI.doesRoleHavePermission(favorite, PermissionAPI.PERMISSION_READ, lockedRole));
        } finally {

            if (null != favorite) {
                ContentletDataGen.destroy(favorite);
            }
            APILocator.getHostAPI().archive(site, APILocator.systemUser(), false);
            APILocator.getHostAPI().delete(site, APILocator.systemUser(), false);
            APILocator.getRoleAPI().unLock(lockedRole);
            RoleDataGen.remove(lockedRole, true);
        }
    }

    /**
     * Method to test: {@link ContentTypeInitializer#finishPermissionCleanup(ContentType, String)}
     * Given Scenario: A site gives a locked role READ on its content and the first repair gave a
     * favorite on that site its own CMS Owner rows. A lookup that read the favorite while it still
     * inherited from the site then writes its reference to the site after the repair, as one that
     * started before the repair committed can.
     * ExpectedResult: The cleanup step deletes that reference, so the favorite has only its own
     * rows and the locked role cannot read it.
     */
    @Test
    public void test_permission_cleanup_deletes_a_late_reference_of_a_favorite_to_its_site() throws Exception {

        final PermissionAPI permissionAPI = APILocator.getPermissionAPI();
        final ContentType contentType = prepareFirstInit();
        final Role lockedRole = new RoleDataGen().nextPersisted();
        final Host site = new SiteDataGen().nextPersisted();
        Contentlet favorite = null;
        try {

            permissionAPI.assignPermissions(List.of(
                    new Permission(Contentlet.class.getCanonicalName(), site.getPermissionId(),
                            lockedRole.getId(), PermissionAPI.PERMISSION_READ, true)),
                    site, APILocator.systemUser(), false);
            APILocator.getRoleAPI().lock(lockedRole);
            final Contentlet saved = new ContentletDataGen(contentType).setPolicy(IndexPolicy.WAIT_FOR)
                    .setProperty("title", "favorite").setProperty("url", "/favorite-" + System.nanoTime())
                    .nextPersisted();
            // paused so the only reference to the site is the one written below
            Config.setProperty("ALLOW_MANUAL_REINDEX_UNPAUSE", true);
            ReindexThread.pause();
            try {

                favorite = moveToSite(saved, site);
                new ContentTypeInitializer().init();
            } finally {

                ReindexThread.unpause();
                Config.setProperty("ALLOW_MANUAL_REINDEX_UNPAUSE", false);
            }

            // what the late lookup leaves behind
            new DotConnect().executeUpdate("insert into permission_reference (id, asset_id, reference_id, permission_type)"
                            + " values (nextval('permission_reference_seq'), ?, ?, ?)",
                    favorite.getPermissionId(), site.getPermissionId(), Contentlet.class.getCanonicalName());
            CacheLocator.getPermissionCache().clearCache();
            Assert.assertTrue("The planted reference must give the locked role READ before the cleanup",
                    permissionAPI.doesRoleHavePermission(favorite, PermissionAPI.PERMISSION_READ, lockedRole));

            new ContentTypeInitializer().finishPermissionCleanup(contentType, "not-the-pending-value");

            Assert.assertEquals("The favorite must not reference its site: "
                            + describePermissions(favorite, "favorite"), 0,
                    new DotConnect().setSQL("select count(*) as total from permission_reference where asset_id = ?")
                            .addParam(favorite.getPermissionId()).getInt("total"));
            assertOnlyCMSOwnerRows(favorite);
            Assert.assertFalse("The locked role must not read the favorite: "
                            + describePermissions(favorite, "favorite"),
                    permissionAPI.doesRoleHavePermission(favorite, PermissionAPI.PERMISSION_READ, lockedRole));
        } finally {

            if (null != favorite) {
                ContentletDataGen.destroy(favorite);
            }
            APILocator.getHostAPI().archive(site, APILocator.systemUser(), false);
            APILocator.getHostAPI().delete(site, APILocator.systemUser(), false);
            APILocator.getRoleAPI().unLock(lockedRole);
            RoleDataGen.remove(lockedRole, true);
        }
    }

    /**
     * Method to test: {@link ContentTypeInitializer#finishPermissionCleanup(ContentType, String)}
     * Given Scenario: The type passes CMS Owner to its contentlets, and a favorite on the System
     * Host, with no rows of its own, references the System Host, which passes READ to a role, as a
     * reference computed while the type passed nothing down would.
     * ExpectedResult: The cleanup deletes that reference, so the favorite inherits from the type
     * again and the role cannot read it.
     */
    @Test
    public void test_permission_cleanup_deletes_a_late_reference_of_a_favorite_to_the_system_host() throws Exception {

        final PermissionAPI permissionAPI = APILocator.getPermissionAPI();
        final ContentType contentType = APILocator.getContentTypeAPI(APILocator.systemUser())
                .find(ContentTypeInitializer.FAVORITE_PAGE_VAR_NAME);
        new ContentTypeInitializer().init();
        final Role reader = new RoleDataGen().nextPersisted();
        Contentlet favorite = null;
        try {

            // inserted directly so the System Host's other rows are left as they are
            new DotConnect().executeUpdate("insert into permission (id, permission_type, inode_id, roleid, permission)"
                            + " values (nextval('permission_seq'), ?, ?, ?, ?)",
                    Contentlet.class.getCanonicalName(), Host.SYSTEM_HOST, reader.getId(), PermissionAPI.PERMISSION_READ);
            favorite = new ContentletDataGen(contentType).host(APILocator.systemHost()).setPolicy(IndexPolicy.WAIT_FOR)
                    .setProperty("title", "favorite").setProperty("url", "/favorite-" + System.nanoTime())
                    .nextPersisted();
            new DotConnect().executeUpdate("delete from permission_reference where asset_id = ?", favorite.getPermissionId());
            new DotConnect().executeUpdate("insert into permission_reference (id, asset_id, reference_id, permission_type)"
                            + " values (nextval('permission_reference_seq'), ?, ?, ?)",
                    favorite.getPermissionId(), Host.SYSTEM_HOST, Contentlet.class.getCanonicalName());
            CacheLocator.getPermissionCache().clearCache();
            Assert.assertTrue("The planted reference must give the role READ before the cleanup",
                    permissionAPI.doesRoleHavePermission(favorite, PermissionAPI.PERMISSION_READ, reader));

            new ContentTypeInitializer().finishPermissionCleanup(contentType, "not-the-pending-value");

            Assert.assertEquals("The favorite must not reference the System Host: "
                            + describePermissions(favorite, "favorite"), 0,
                    new DotConnect().setSQL("select count(*) as total from permission_reference where asset_id = ?"
                                    + " and reference_id = ?")
                            .addParam(favorite.getPermissionId()).addParam(Host.SYSTEM_HOST).getInt("total"));
            Assert.assertFalse("The role must not read the favorite: " + describePermissions(favorite, "favorite"),
                    permissionAPI.doesRoleHavePermission(favorite, PermissionAPI.PERMISSION_READ, reader));
        } finally {

            new DotConnect().executeUpdate("delete from permission where inode_id = ? and roleid = ?",
                    Host.SYSTEM_HOST, reader.getId());
            CacheLocator.getPermissionCache().clearCache();
            if (null != favorite) {
                ContentletDataGen.destroy(favorite);
            }
            RoleDataGen.remove(reader, true);
        }
    }

    /**
     * Method to test: {@link ContentTypeInitializer#init()}
     * Given Scenario: The favorites have not been reset yet. A favorite on a site, with no rows of
     * its own and no permission reference, inherits from the site, which passes READ to a role. The
     * permission reference writer is held, and a lookup of the favorite queues a reference to the
     * site behind it. The repair runs, another reference to the site is queued behind the repair's
     * first cleanup, and the delayed cleanup's time passes, all before the writer is released.
     * ExpectedResult: The delayed cleanup waits for the writer, so the pending key stays until it
     * is released. Both cleanups run on the writer after the late writes and delete them, so the
     * favorite keeps only its own CMS Owner rows and a user with the role can neither read it nor
     * find it in a content search.
     */
    @Test
    public void test_first_init_deletes_a_reference_queued_before_the_repair_and_written_after_it() throws Exception {

        final PermissionAPI permissionAPI = APILocator.getPermissionAPI();
        final ContentType contentType = prepareFirstInit();
        final Role reader = new RoleDataGen().nextPersisted();
        final User user = new UserDataGen().active(true).roles(reader).nextPersisted();
        final Host site = new SiteDataGen().nextPersisted();
        // the same name and settings PermissionBitFactoryImpl uses, so this is its submitter
        final DotSubmitter referenceWriter = DotConcurrentFactory.getInstance().getSubmitter("permissionreferences",
                new SubmitterConfigBuilder().poolSize(1).maxPoolSize(5).queueCapacity(10000).build());
        final CountDownLatch writerBusy = new CountDownLatch(1);
        final CountDownLatch releaseWriter = new CountDownLatch(1);
        // the test configuration writes references inline; the default is in the background
        final boolean referencesAsync = Config.getBooleanProperty("PERMISSION_REFERENCES_UPDATE_ASYNC", true);
        Contentlet favorite = null;
        try {

            permissionAPI.assignPermissions(List.of(new Permission(Contentlet.class.getCanonicalName(),
                    site.getPermissionId(), reader.getId(), PermissionAPI.PERMISSION_READ, true)),
                    site, APILocator.systemUser(), false);
            favorite = new ContentletDataGen(contentType).setPolicy(IndexPolicy.WAIT_FOR)
                    .setProperty("title", "favorite").setProperty("url", "/favorite-" + System.nanoTime())
                    .nextPersistedAndPublish();
            waitForPendingCleanupToFinish();
            Config.setProperty("ALLOW_MANUAL_REINDEX_UNPAUSE", true);
            ReindexThread.pause();
            try {

                favorite = moveToSite(favorite, site);
                Config.setProperty("PERMISSION_REFERENCES_UPDATE_ASYNC", true);
                referenceWriter.submit(() -> {
                    writerBusy.countDown();
                    Try.run(() -> releaseWriter.await(5, TimeUnit.MINUTES));
                });
                Assert.assertTrue("The permission reference writer did not start the blocking task",
                        writerBusy.await(1, TimeUnit.MINUTES));
                new DotConnect().executeUpdate("delete from permission_reference where asset_id = ?",
                        favorite.getPermissionId());
                CacheLocator.getPermissionCache().clearCache();
                // computes the site as the parent from the committed rows and queues the write
                permissionAPI.getPermissions(favorite);

                new ContentTypeInitializer().init();
            } finally {

                ReindexThread.unpause();
                Config.setProperty("ALLOW_MANUAL_REINDEX_UNPAUSE", false);
            }
            Assert.assertNotNull("The repair must have run", pendingCleanupValue());
            // a reference write queued after the repair committed, behind the first cleanup and
            // before the delayed step, from rows read before the commit
            final String favoriteId = favorite.getPermissionId();
            referenceWriter.submit(() -> Try.run(() -> new DotConnect().executeUpdate(
                    "insert into permission_reference (id, asset_id, reference_id, permission_type)"
                            + " values (nextval('permission_reference_seq'), ?, ?, ?)",
                    favoriteId, site.getPermissionId(), Contentlet.class.getCanonicalName())));
            // past the delayed step's 30 seconds, with the writer still held
            DateUtil.sleep(45_000);
            Assert.assertNotNull("The delayed cleanup must wait for the reference writes queued before it",
                    pendingCleanupValue());

            releaseWriter.countDown();
            waitForPendingCleanupToFinish();
            referenceWriter.submit(() -> { }).get(1, TimeUnit.MINUTES);
            CacheLocator.getPermissionCache().clearCache();

            Assert.assertEquals("The favorite must not reference its site: "
                            + describePermissions(favorite, "favorite"), 0,
                    new DotConnect().setSQL("select count(*) as total from permission_reference where asset_id = ?")
                            .addParam(favorite.getPermissionId()).getInt("total"));
            assertOnlyCMSOwnerRows(favorite);
            Assert.assertFalse("A user with the site's role must not read the favorite: "
                            + describePermissions(favorite, "favorite"),
                    permissionAPI.doesUserHavePermission(favorite, PermissionAPI.PERMISSION_READ, user, true));
            final String query = "+contentType:" + ContentTypeInitializer.FAVORITE_PAGE_VAR_NAME
                    + " +identifier:" + favorite.getIdentifier();
            final long deadline = System.currentTimeMillis() + 60_000;
            while (APILocator.getReindexQueueAPI().recordsInQueue() > 0 && System.currentTimeMillis() < deadline) {
                DateUtil.sleep(1000);
            }
            Assert.assertTrue("A user with the site's role must not find the favorite in a content search",
                    APILocator.getContentletAPI().search(query, 10, 0, null, user, true).isEmpty());
        } finally {

            releaseWriter.countDown();
            Config.setProperty("PERMISSION_REFERENCES_UPDATE_ASYNC", referencesAsync);
            if (null != favorite) {
                ContentletDataGen.destroy(favorite);
            }
            APILocator.getHostAPI().archive(site, APILocator.systemUser(), false);
            APILocator.getHostAPI().delete(site, APILocator.systemUser(), false);
            UserDataGen.remove(user);
            RoleDataGen.remove(reader, true);
        }
    }

    /**
     * Waits until no repair has a delayed cleanup left to run.
     */
    private static void waitForPendingCleanupToFinish() throws DotDataException {

        final long deadline = System.currentTimeMillis() + 120_000;
        while (null != pendingCleanupValue() && System.currentTimeMillis() < deadline) {
            DateUtil.sleep(1000);
        }
        Assert.assertNull("The delayed cleanup did not finish", pendingCleanupValue());
    }

    /**
     * Method to test: {@link ContentTypeInitializer#init()}
     * Given Scenario: The favorites have not been reset yet, and a favorite saved on a site has
     * versions only in a variant other than DEFAULT.
     * ExpectedResult: The first repair still gives the favorite its own CMS Owner rows.
     */
    @Test
    public void test_first_init_gives_owner_rows_to_a_favorite_only_in_another_variant() throws Exception {

        final ContentType contentType = prepareFirstInit();
        final Variant variant = new VariantDataGen().nextPersisted();
        final Host site = new SiteDataGen().nextPersisted();
        Contentlet favorite = null;
        try {

            favorite = moveToSite(new ContentletDataGen(contentType).variant(variant)
                    .setProperty("title", "favorite").setProperty("url", "/favorite-" + System.nanoTime())
                    .nextPersisted(), site);

            new ContentTypeInitializer().init();

            assertOnlyCMSOwnerRows(favorite);
        } finally {

            if (null != favorite) {
                final Contentlet saved = favorite;
                Try.run(() -> ContentletDataGen.destroy(saved));
            }
            APILocator.getHostAPI().archive(site, APILocator.systemUser(), false);
            APILocator.getHostAPI().delete(site, APILocator.systemUser(), false);
        }
    }

    /**
     * Method to test: {@link ContentTypeInitializer#init()}
     * Given Scenario: The favorites have not been reset yet, a site gives CMS Anonymous READ on its
     * content, a favorite is saved on that site, permission references are written in the
     * background as by default, and the worker that writes them is busy while the repair runs,
     * so anything the repair queues there is written only after it commits.
     * ExpectedResult: Once that worker has caught up, the favorite has no permission reference,
     * only its own CMS Owner rows, and cannot be read anonymously.
     */
    @Test
    public void test_first_init_leaves_a_favorite_on_a_site_no_reference_to_the_site() throws Exception {

        final PermissionAPI permissionAPI = APILocator.getPermissionAPI();
        final ContentType contentType = prepareFirstInit();
        final Host site = new SiteDataGen().nextPersisted();
        // the same name and settings PermissionBitFactoryImpl uses, so this is its submitter
        final DotSubmitter referenceWriter = DotConcurrentFactory.getInstance().getSubmitter("permissionreferences",
                new SubmitterConfigBuilder().poolSize(1).maxPoolSize(5).queueCapacity(10000).build());
        final CountDownLatch writerBusy = new CountDownLatch(1);
        final CountDownLatch releaseWriter = new CountDownLatch(1);
        // the test configuration writes references inline; the default is in the background
        final boolean referencesAsync = Config.getBooleanProperty("PERMISSION_REFERENCES_UPDATE_ASYNC", true);
        Contentlet favorite = null;
        try {

            permissionAPI.assignPermissions(List.of(
                    new Permission(Contentlet.class.getCanonicalName(), site.getPermissionId(),
                            APILocator.getRoleAPI().loadCMSAnonymousRole().getId(),
                            PermissionAPI.PERMISSION_READ, true)),
                    site, APILocator.systemUser(), false);
            favorite = new ContentletDataGen(contentType).setPolicy(IndexPolicy.WAIT_FOR)
                    .setProperty("title", "favorite").setProperty("url", "/favorite-" + System.nanoTime())
                    .nextPersisted();

            // moving the favorite queues it for reindex, and a reindex reads its permissions; a
            // read while it inherits from the site queues a reference to the site behind the
            // blocked writer, which is not something the repair does, so keep reindexing paused
            // until the repair has committed
            Config.setProperty("ALLOW_MANUAL_REINDEX_UNPAUSE", true);
            ReindexThread.pause();
            try {

                favorite = moveToSite(favorite, site);

                Config.setProperty("PERMISSION_REFERENCES_UPDATE_ASYNC", true);
                referenceWriter.submit(() -> {
                    writerBusy.countDown();
                    Try.run(() -> releaseWriter.await(2, TimeUnit.MINUTES));
                });
                Assert.assertTrue("The permission reference writer did not start the blocking task",
                        writerBusy.await(1, TimeUnit.MINUTES));

                new ContentTypeInitializer().init();
            } finally {

                ReindexThread.unpause();
                Config.setProperty("ALLOW_MANUAL_REINDEX_UNPAUSE", false);
            }

            releaseWriter.countDown();
            referenceWriter.submit(() -> { }).get(1, TimeUnit.MINUTES);
            CacheLocator.getPermissionCache().clearCache();

            Assert.assertEquals("The favorite must not reference a parent for its permissions: "
                            + describePermissions(favorite, "favorite"), 0,
                    new DotConnect().setSQL("select count(*) as total from permission_reference where asset_id = ?")
                            .addParam(favorite.getPermissionId()).getInt("total"));
            assertOnlyCMSOwnerRows(favorite);
            Assert.assertFalse("A favorite on a site must not be readable anonymously: "
                            + describePermissions(favorite, "favorite"),
                    permissionAPI.doesUserHavePermission(favorite, PermissionAPI.PERMISSION_READ,
                            APILocator.getUserAPI().getAnonymousUser(), true));
        } finally {

            releaseWriter.countDown();
            Config.setProperty("PERMISSION_REFERENCES_UPDATE_ASYNC", referencesAsync);
            if (null != favorite) {
                ContentletDataGen.destroy(favorite);
            }
            APILocator.getHostAPI().archive(site, APILocator.systemUser(), false);
            APILocator.getHostAPI().delete(site, APILocator.systemUser(), false);
        }
    }

    /**
     * Method to test: saving a favorite page through the contentlet API.
     * Given Scenario: The first repair has already run, a site gives CMS Anonymous READ on its
     * content, and a new favorite owned by a back-end user is saved on that site.
     * ExpectedResult: The favorite is kept on the System Host, so it inherits from its content
     * type: the owner can read and edit it, while another back-end user, a front-end user and an
     * anonymous reader can neither read it nor find it in a content search.
     */
    @Test
    public void test_favorite_saved_on_a_site_after_the_reset_is_readable_only_by_its_owner() throws Exception {

        final PermissionAPI permissionAPI = APILocator.getPermissionAPI();
        final ContentType contentType = prepareFirstInit();
        new ContentTypeInitializer().init();

        final Host site = new SiteDataGen().nextPersisted();
        final User owner = new UserDataGen().active(true)
                .roles(APILocator.getRoleAPI().loadBackEndUserRole()).nextPersisted();
        final User otherBackEndUser = new UserDataGen().active(true)
                .roles(APILocator.getRoleAPI().loadBackEndUserRole()).nextPersisted();
        final User frontEndUser = new UserDataGen().active(true)
                .roles(APILocator.getRoleAPI().loadFrontEndUserRole()).nextPersisted();
        Contentlet favorite = null;
        try {

            permissionAPI.assignPermissions(List.of(
                    new Permission(Contentlet.class.getCanonicalName(), site.getPermissionId(),
                            APILocator.getRoleAPI().loadCMSAnonymousRole().getId(),
                            PermissionAPI.PERMISSION_READ, true)),
                    site, APILocator.systemUser(), false);
            favorite = new ContentletDataGen(contentType).host(site).setPolicy(IndexPolicy.WAIT_FOR)
                    .setProperty("title", "favorite").setProperty("url", "/favorite-" + System.nanoTime())
                    .setProperty(Contentlet.OWNER_KEY, owner.getUserId())
                    .nextPersisted();

            Assert.assertTrue("The owner must read the favorite: " + describePermissions(favorite, "favorite"),
                    permissionAPI.doesUserHavePermission(favorite, PermissionAPI.PERMISSION_READ, owner, true));
            Assert.assertTrue("The owner must edit the favorite: " + describePermissions(favorite, "favorite"),
                    permissionAPI.doesUserHavePermission(favorite, PermissionAPI.PERMISSION_EDIT, owner, true));
            final String query = "+contentType:" + ContentTypeInitializer.FAVORITE_PAGE_VAR_NAME
                    + " +identifier:" + favorite.getIdentifier();
            for (final User reader : List.of(APILocator.getUserAPI().getAnonymousUser(), frontEndUser, otherBackEndUser)) {

                Assert.assertFalse(reader.getUserId() + " must not read a favorite owned by someone else: "
                                + describePermissions(favorite, "favorite"),
                        permissionAPI.doesUserHavePermission(favorite, PermissionAPI.PERMISSION_READ, reader, true));
                Assert.assertTrue(reader.getUserId() + " must not find a favorite owned by someone else",
                        APILocator.getContentletAPI().search(query, 10, 0, null, reader, true).isEmpty());
            }
        } finally {

            if (null != favorite) {
                ContentletDataGen.destroy(favorite);
            }
            APILocator.getHostAPI().archive(site, APILocator.systemUser(), false);
            APILocator.getHostAPI().delete(site, APILocator.systemUser(), false);
            UserDataGen.remove(owner);
            UserDataGen.remove(otherBackEndUser);
            UserDataGen.remove(frontEndUser);
        }
    }

    /**
     * Method to test: saving an existing favorite page through the contentlet API.
     * Given Scenario: The type passes CMS Owner to its contentlets. A favorite with no rows of its
     * own is on a site, as favorites could be saved before they were kept on the System Host, and
     * references the site, which passes READ on its content to a role. The favorite is edited.
     * ExpectedResult: The save puts the favorite at the System Host root and drops its reference
     * to the site, so it inherits from its content type and the role cannot read it.
     */
    @Test
    public void test_editing_a_favorite_on_a_site_drops_its_reference_to_the_site() throws Exception {

        final PermissionAPI permissionAPI = APILocator.getPermissionAPI();
        final ContentType contentType = prepareFirstInit();
        new ContentTypeInitializer().init();
        // the delayed cleanup deletes references of favorites to anything but the type
        waitForPendingCleanupToFinish();

        final Host site = new SiteDataGen().nextPersisted();
        final Role reader = new RoleDataGen().nextPersisted();
        Contentlet favorite = null;
        try {

            permissionAPI.assignPermissions(List.of(new Permission(Contentlet.class.getCanonicalName(),
                    site.getPermissionId(), reader.getId(), PermissionAPI.PERMISSION_READ, true)),
                    site, APILocator.systemUser(), false);
            favorite = moveToSite(new ContentletDataGen(contentType).setPolicy(IndexPolicy.WAIT_FOR)
                    .setProperty("title", "favorite").setProperty("url", "/favorite-" + System.nanoTime())
                    .nextPersisted(), site);
            Assert.assertTrue("Before the edit the favorite inherits from its site: "
                            + describePermissions(favorite, "favorite"),
                    permissionAPI.doesRoleHavePermission(favorite, PermissionAPI.PERMISSION_READ, reader));

            final Contentlet edit = APILocator.getContentletAPI()
                    .checkout(favorite.getInode(), APILocator.systemUser(), false);
            edit.setProperty("title", "edited");
            favorite = APILocator.getContentletAPI().checkin(edit, APILocator.systemUser(), false);

            Assert.assertEquals("The edit must put the favorite on the System Host", Host.SYSTEM_HOST,
                    APILocator.getIdentifierAPI().loadFromDb(favorite.getIdentifier()).getHostId());
            Assert.assertEquals("The favorite must not reference its old site: "
                            + describePermissions(favorite, "favorite"), 0,
                    new DotConnect().setSQL("select count(*) as total from permission_reference"
                                    + " where asset_id = ? and reference_id = ?")
                            .addParam(favorite.getPermissionId()).addParam(site.getPermissionId())
                            .getInt("total"));
            Assert.assertFalse("The site's role must not read the edited favorite: "
                            + describePermissions(favorite, "favorite"),
                    permissionAPI.doesRoleHavePermission(favorite, PermissionAPI.PERMISSION_READ, reader));
        } finally {

            if (null != favorite) {
                ContentletDataGen.destroy(favorite);
            }
            APILocator.getHostAPI().archive(site, APILocator.systemUser(), false);
            APILocator.getHostAPI().delete(site, APILocator.systemUser(), false);
            RoleDataGen.remove(reader, true);
        }
    }

    /**
     * Method to test: saving an existing favorite page through the contentlet API, with permission
     * references written in the background.
     * Given Scenario: The type passes CMS Owner to its contentlets. A favorite with no rows of its
     * own is on a site whose content one role may edit and another may read, and it has no cached
     * permissions and no permission reference. Its owner, who has the editing role, saves an edit
     * while the permission reference writer is busy, so the reference to the site that the save's
     * WRITE check computes is written only after the save has committed.
     * ExpectedResult: The favorite does not reference the site once the writer has caught up, so the
     * reading role cannot read it.
     */
    @Test
    public void test_saving_a_favorite_on_a_site_deletes_the_site_reference_its_write_check_queued()
            throws Exception {

        final PermissionAPI permissionAPI = APILocator.getPermissionAPI();
        final ContentType contentType = prepareFirstInit();
        new ContentTypeInitializer().init();
        waitForPendingCleanupToFinish();

        final Host site = new SiteDataGen().nextPersisted();
        final Role reader = new RoleDataGen().nextPersisted();
        final Role editor = new RoleDataGen().nextPersisted();
        final User owner = new UserDataGen().active(true).roles(editor).nextPersisted();
        // the same name and settings PermissionBitFactoryImpl uses, so this is its submitter
        final DotSubmitter referenceWriter = DotConcurrentFactory.getInstance().getSubmitter("permissionreferences",
                new SubmitterConfigBuilder().poolSize(1).maxPoolSize(5).queueCapacity(10000).build());
        final CountDownLatch writerBusy = new CountDownLatch(1);
        final CountDownLatch releaseWriter = new CountDownLatch(1);
        // the test configuration writes references inline; the default is in the background
        final boolean referencesAsync = Config.getBooleanProperty("PERMISSION_REFERENCES_UPDATE_ASYNC", true);
        Contentlet favorite = null;
        try {

            permissionAPI.assignPermissions(List.of(
                    new Permission(Contentlet.class.getCanonicalName(), site.getPermissionId(), reader.getId(),
                            PermissionAPI.PERMISSION_READ, true),
                    new Permission(Contentlet.class.getCanonicalName(), site.getPermissionId(), editor.getId(),
                            PermissionAPI.PERMISSION_READ | PermissionAPI.PERMISSION_WRITE, true)),
                    site, APILocator.systemUser(), false);
            favorite = moveToSite(new ContentletDataGen(contentType).setPolicy(IndexPolicy.WAIT_FOR)
                    .setProperty("title", "favorite").setProperty("url", "/favorite-" + System.nanoTime())
                    .setProperty(Contentlet.OWNER_KEY, owner.getUserId())
                    .nextPersisted(), site);
            final Contentlet edit = APILocator.getContentletAPI()
                    .checkout(favorite.getInode(), APILocator.systemUser(), false);
            edit.setProperty("title", "edited");
            APILocator.getContentletAPI().unlock(favorite, APILocator.systemUser(), false);

            Config.setProperty("PERMISSION_REFERENCES_UPDATE_ASYNC", true);
            referenceWriter.submit(() -> {
                writerBusy.countDown();
                Try.run(() -> releaseWriter.await(5, TimeUnit.MINUTES));
            });
            Assert.assertTrue("The permission reference writer did not start the blocking task",
                    writerBusy.await(1, TimeUnit.MINUTES));
            new DotConnect().executeUpdate("delete from permission_reference where asset_id = ?",
                    favorite.getPermissionId());
            CacheLocator.getPermissionCache().clearCache();
            // the save's reindex runs later from the queue, as it does outside the tests; run
            // inline it would read the new placement at once and queue a correct reference write
            // behind the one under test
            edit.setIndexPolicy(IndexPolicy.DEFER);
            Config.setProperty("ALLOW_MANUAL_REINDEX_UNPAUSE", true);
            ReindexThread.pause();
            try {

                favorite = APILocator.getContentletAPI().checkin(edit, owner, false);

                releaseWriter.countDown();
                referenceWriter.submit(() -> { }).get(1, TimeUnit.MINUTES);
                Config.setProperty("PERMISSION_REFERENCES_UPDATE_ASYNC", referencesAsync);

                Assert.assertEquals("The favorite must not reference its old site: "
                                + describePermissions(favorite, "favorite"), 0,
                        new DotConnect().setSQL("select count(*) as total from permission_reference"
                                        + " where asset_id = ? and reference_id = ?")
                                .addParam(favorite.getPermissionId()).addParam(site.getPermissionId())
                                .getInt("total"));
                CacheLocator.getPermissionCache().clearCache();
                Assert.assertFalse("The site's reading role must not read the saved favorite: "
                                + describePermissions(favorite, "favorite"),
                        permissionAPI.doesRoleHavePermission(favorite, PermissionAPI.PERMISSION_READ, reader));
            } finally {

                ReindexThread.unpause();
                Config.setProperty("ALLOW_MANUAL_REINDEX_UNPAUSE", false);
            }
        } finally {

            releaseWriter.countDown();
            Config.setProperty("PERMISSION_REFERENCES_UPDATE_ASYNC", referencesAsync);
            if (null != favorite) {
                ContentletDataGen.destroy(favorite);
            }
            APILocator.getHostAPI().archive(site, APILocator.systemUser(), false);
            APILocator.getHostAPI().delete(site, APILocator.systemUser(), false);
            UserDataGen.remove(owner);
            RoleDataGen.remove(reader, true);
            RoleDataGen.remove(editor, true);
        }
    }

    /**
     * Method to test: saving an existing favorite page through the contentlet API.
     * Given Scenario: The type passes CMS Owner to its contentlets. A published favorite with no
     * rows of its own is on a site whose content a role may read. A user with that role reads the
     * live version, which caches the decision. An edit of the favorite is then saved, which puts it
     * at the System Host root and leaves the live version as it was.
     * ExpectedResult: The same user asking again about the live version is refused, rather than
     * getting the decision cached while the favorite inherited from the site.
     */
    @Test
    public void test_saving_a_favorite_on_a_site_drops_cached_read_decisions_of_the_site() throws Exception {

        final PermissionAPI permissionAPI = APILocator.getPermissionAPI();
        final ContentType contentType = prepareFirstInit();
        new ContentTypeInitializer().init();
        waitForPendingCleanupToFinish();

        final Host site = new SiteDataGen().nextPersisted();
        final Role reader = new RoleDataGen().nextPersisted();
        final User readerUser = new UserDataGen().active(true).roles(reader).nextPersisted();
        Contentlet live = null;
        try {

            permissionAPI.assignPermissions(List.of(new Permission(Contentlet.class.getCanonicalName(),
                    site.getPermissionId(), reader.getId(), PermissionAPI.PERMISSION_READ, true)),
                    site, APILocator.systemUser(), false);
            live = moveToSite(new ContentletDataGen(contentType).setPolicy(IndexPolicy.WAIT_FOR)
                    .setProperty("title", "favorite").setProperty("url", "/favorite-" + System.nanoTime())
                    .nextPersistedAndPublish(), site);
            Assert.assertTrue("Before the save the reader reads the favorite through its site: "
                            + describePermissions(live, "favorite"),
                    permissionAPI.doesUserHavePermission(live, PermissionAPI.PERMISSION_READ, readerUser, true));

            final Contentlet edit = APILocator.getContentletAPI()
                    .checkout(live.getInode(), APILocator.systemUser(), false);
            edit.setProperty("title", "edited");
            final Contentlet working = APILocator.getContentletAPI().checkin(edit, APILocator.systemUser(), false);
            Assert.assertNotEquals("The save must leave the live version as it was", live.getInode(),
                    working.getInode());

            Assert.assertFalse("The reader must not read the live version once the favorite left its site: "
                            + describePermissions(live, "favorite"),
                    permissionAPI.doesUserHavePermission(live, PermissionAPI.PERMISSION_READ, readerUser, true));
        } finally {

            if (null != live) {
                ContentletDataGen.destroy(live);
            }
            APILocator.getHostAPI().archive(site, APILocator.systemUser(), false);
            APILocator.getHostAPI().delete(site, APILocator.systemUser(), false);
            UserDataGen.remove(readerUser);
            RoleDataGen.remove(reader, true);
        }
    }

    /**
     * Method to test: saving an existing favorite page through the contentlet API, then reading it
     * through {@link com.dotmarketing.portlets.contentlet.business.ContentletAPI#find},
     * {@link com.dotmarketing.portlets.contentlet.business.ContentletAPI#findContentletByIdentifier}
     * and a content search.
     * Given Scenario: The type passes CMS Owner to its contentlets. A published favorite with no
     * rows of its own is on a site whose content a role may read. A user with that role reads its
     * live version by inode and by identifier, so the contentlet cache holds that version with the
     * site as its host. An edit of the favorite is saved, which puts it at the System Host root and
     * leaves the live version as it was, and the favorite's reindex runs later from the queue, as
     * it does outside the tests.
     * ExpectedResult: Once the save's reference reset has run, the same user is refused the live
     * version by inode and by identifier, and does not find the favorite in a content search: no
     * lookup works out the favorite's parent from the cached copy that still names the site.
     */
    @Test
    public void test_saving_a_favorite_on_a_site_drops_cached_versions_that_name_the_site() throws Exception {

        final PermissionAPI permissionAPI = APILocator.getPermissionAPI();
        final ContentletAPI contentletAPI = APILocator.getContentletAPI();
        final ContentType contentType = prepareFirstInit();
        new ContentTypeInitializer().init();
        waitForPendingCleanupToFinish();

        final Host site = new SiteDataGen().nextPersisted();
        final Role reader = new RoleDataGen().nextPersisted();
        final User readerUser = new UserDataGen().active(true).roles(reader).nextPersisted();
        // the same name and settings PermissionBitFactoryImpl uses, so this is its submitter
        final DotSubmitter referenceWriter = DotConcurrentFactory.getInstance().getSubmitter("permissionreferences",
                new SubmitterConfigBuilder().poolSize(1).maxPoolSize(5).queueCapacity(10000).build());
        Contentlet live = null;
        try {

            permissionAPI.assignPermissions(List.of(new Permission(Contentlet.class.getCanonicalName(),
                    site.getPermissionId(), reader.getId(), PermissionAPI.PERMISSION_READ, true)),
                    site, APILocator.systemUser(), false);
            live = moveToSite(new ContentletDataGen(contentType).setPolicy(IndexPolicy.WAIT_FOR)
                    .setProperty("title", "favorite").setProperty("url", "/favorite-" + System.nanoTime())
                    .nextPersistedAndPublish(), site);
            final String liveInode = live.getInode();
            final String identifier = live.getIdentifier();
            final long languageId = live.getLanguageId();
            Assert.assertEquals("Before the save the reader reads the live version through its site",
                    liveInode, contentletAPI.find(liveInode, readerUser, true).getInode());
            Assert.assertEquals("Before the save the reader finds the live version through its site", liveInode,
                    contentletAPI.findContentletByIdentifier(identifier, true, languageId, readerUser, true)
                            .getInode());

            final Contentlet edit = contentletAPI.checkout(liveInode, APILocator.systemUser(), false);
            edit.setProperty("title", "edited");
            edit.setIndexPolicy(IndexPolicy.DEFER);
            Config.setProperty("ALLOW_MANUAL_REINDEX_UNPAUSE", true);
            ReindexThread.pause();
            try {

                final Contentlet working = contentletAPI.checkin(edit, APILocator.systemUser(), false);
                Assert.assertNotEquals("The save must leave the live version as it was", liveInode,
                        working.getInode());
                // the save's reference reset runs on the writer after the commit
                referenceWriter.submit(() -> { }).get(1, TimeUnit.MINUTES);

                // nothing here may look up permissions on the test's own copy of the live version,
                // which still names the site: with no reference, that lookup would write one to it
                final Try<Contentlet> byInode = Try.of(() -> contentletAPI.find(liveInode, readerUser, true));
                Assert.assertTrue("The reader must not read the live version by inode once the favorite left"
                                + " its site: " + describeRead(byInode),
                        byInode.isFailure() && byInode.getCause() instanceof DotSecurityException);
                final Try<Contentlet> byIdentifier = Try.of(() -> contentletAPI.findContentletByIdentifier(
                        identifier, true, languageId, readerUser, true));
                Assert.assertTrue("The reader must not find the live version by identifier once the favorite"
                                + " left its site: " + describeRead(byIdentifier),
                        byIdentifier.isFailure() && byIdentifier.getCause() instanceof DotSecurityException);
            } finally {

                ReindexThread.unpause();
                Config.setProperty("ALLOW_MANUAL_REINDEX_UNPAUSE", false);
            }
            final long deadline = System.currentTimeMillis() + 60_000;
            while (APILocator.getReindexQueueAPI().recordsInQueue() > 0 && System.currentTimeMillis() < deadline) {
                DateUtil.sleep(1000);
            }
            final boolean found = !contentletAPI.search("+contentType:" + ContentTypeInitializer.FAVORITE_PAGE_VAR_NAME
                    + " +identifier:" + identifier, 10, 0, null, readerUser, true).isEmpty();
            // built only after the failing read, so a failure explains itself
            Assert.assertFalse("The reader must not find the favorite in a content search; "
                    + (found ? describeIndexWindow(contentletAPI.find(liveInode, APILocator.systemUser(), false))
                    : ""), found);
        } finally {

            if (null != live) {
                ContentletDataGen.destroy(live);
            }
            APILocator.getHostAPI().archive(site, APILocator.systemUser(), false);
            APILocator.getHostAPI().delete(site, APILocator.systemUser(), false);
            UserDataGen.remove(readerUser);
            RoleDataGen.remove(reader, true);
        }
    }

    /**
     * Method to test: saving an existing favorite page through the contentlet API, whose queued
     * permission reference reset runs on the reference writer after the commit.
     * Given Scenario: The type passes CMS Owner to its contentlets, and a favorite with no rows of
     * its own is on a site. The writer is held while an edit is saved, so the rows the save itself
     * queued for the favorite in the reindex queue can be counted before the queued reset runs.
     * The writer is then released and runs the reset.
     * ExpectedResult: The queued task adds two rows for the favorite: the reset's own, queued
     * before the task drops the permissions cached for the favorite, and one more after that, since
     * the index reads permissions from the permission cache and an entry claimed in between could
     * have been mapped from grants cached from the old reference.
     */
    @Test
    public void test_queued_reset_of_a_saved_favorite_queues_a_reindex_after_dropping_cached_grants()
            throws Exception {

        final ContentletAPI contentletAPI = APILocator.getContentletAPI();
        final ContentType contentType = prepareFirstInit();
        new ContentTypeInitializer().init();
        waitForPendingCleanupToFinish();

        final Host site = new SiteDataGen().nextPersisted();
        // the same name and settings PermissionBitFactoryImpl uses, so this is its submitter
        final DotSubmitter referenceWriter = DotConcurrentFactory.getInstance().getSubmitter("permissionreferences",
                new SubmitterConfigBuilder().poolSize(1).maxPoolSize(5).queueCapacity(10000).build());
        final CountDownLatch writerBusy = new CountDownLatch(1);
        final CountDownLatch releaseWriter = new CountDownLatch(1);
        Contentlet live = null;
        try {

            live = moveToSite(new ContentletDataGen(contentType).setPolicy(IndexPolicy.WAIT_FOR)
                    .setProperty("title", "favorite").setProperty("url", "/favorite-" + System.nanoTime())
                    .nextPersistedAndPublish(), site);
            final String identifier = live.getIdentifier();
            final Contentlet edit = contentletAPI.checkout(live.getInode(), APILocator.systemUser(), false);
            edit.setProperty("title", "edited");
            edit.setIndexPolicy(IndexPolicy.DEFER);
            Config.setProperty("ALLOW_MANUAL_REINDEX_UNPAUSE", true);
            ReindexThread.pause();
            try {

                referenceWriter.submit(() -> {
                    writerBusy.countDown();
                    Try.run(() -> releaseWriter.await(5, TimeUnit.MINUTES));
                });
                Assert.assertTrue("The permission reference writer did not start the blocking task",
                        writerBusy.await(1, TimeUnit.MINUTES));
                contentletAPI.checkin(edit, APILocator.systemUser(), false);
                final int queuedBySave = queuedRowsFor(identifier);

                releaseWriter.countDown();
                referenceWriter.submit(() -> { }).get(1, TimeUnit.MINUTES);
                final int queuedByTask = queuedRowsFor(identifier) - queuedBySave;

                Assert.assertEquals("The queued reset must queue the favorite twice, the second time after it"
                        + " drops the cached permissions; the save had queued " + queuedBySave + " rows", 2,
                        queuedByTask);
            } finally {

                ReindexThread.unpause();
                Config.setProperty("ALLOW_MANUAL_REINDEX_UNPAUSE", false);
            }
        } finally {

            releaseWriter.countDown();
            Try.run(() -> referenceWriter.submit(() -> { }).get(1, TimeUnit.MINUTES));
            if (null != live) {
                ContentletDataGen.destroy(live);
            }
            APILocator.getHostAPI().archive(site, APILocator.systemUser(), false);
            APILocator.getHostAPI().delete(site, APILocator.systemUser(), false);
        }
    }

    /**
     * Counts the rows queued in the reindex queue for an identifier.
     */
    private static int queuedRowsFor(final String identifier) throws DotDataException {

        return new DotConnect().setSQL("select count(*) as total from dist_reindex_journal where ident_to_index = ?")
                .addParam(identifier).getInt("total");
    }

    /**
     * Method to test: saving a new language version of a favorite page through
     * {@link com.dotcms.content.elasticsearch.business.ESContentletAPIImpl#checkin}.
     * Given Scenario: The type passes CMS Owner to its contentlets. A favorite with no rows of its
     * own is on a site and references the site, which passes READ on its content to a role. A
     * translation of the favorite is saved in a second language, which the save treats as new
     * content because no working version exists in that language.
     * ExpectedResult: The save drops the identifier's reference to the site, so neither version
     * inherits from the site and the role cannot read them.
     */
    @Test
    public void test_translating_a_favorite_on_a_site_drops_its_reference_to_the_site() throws Exception {

        final PermissionAPI permissionAPI = APILocator.getPermissionAPI();
        final ContentType contentType = prepareFirstInit();
        new ContentTypeInitializer().init();
        // the delayed cleanup deletes references of favorites to anything but the type
        waitForPendingCleanupToFinish();

        final Host site = new SiteDataGen().nextPersisted();
        final Role reader = new RoleDataGen().nextPersisted();
        final Language secondLanguage = new LanguageDataGen().nextPersisted();
        Contentlet favorite = null;
        try {

            permissionAPI.assignPermissions(List.of(new Permission(Contentlet.class.getCanonicalName(),
                    site.getPermissionId(), reader.getId(), PermissionAPI.PERMISSION_READ, true)),
                    site, APILocator.systemUser(), false);
            favorite = moveToSite(new ContentletDataGen(contentType).setPolicy(IndexPolicy.WAIT_FOR)
                    .setProperty("title", "favorite").setProperty("url", "/favorite-" + System.nanoTime())
                    .nextPersisted(), site);
            // written directly so the reference exists when the translation is saved
            new DotConnect().executeUpdate("insert into permission_reference (id, asset_id, reference_id, permission_type)"
                            + " values (nextval('permission_reference_seq'), ?, ?, ?)",
                    favorite.getPermissionId(), site.getPermissionId(), Contentlet.class.getCanonicalName());
            CacheLocator.getPermissionCache().clearCache();
            Assert.assertTrue("Before the translation the favorite inherits from its site: "
                            + describePermissions(favorite, "favorite"),
                    permissionAPI.doesRoleHavePermission(favorite, PermissionAPI.PERMISSION_READ, reader));

            final Contentlet translation = APILocator.getContentletAPI()
                    .checkout(favorite.getInode(), APILocator.systemUser(), false);
            translation.setLanguageId(secondLanguage.getId());
            translation.setProperty("title", "translated");
            final Contentlet saved = APILocator.getContentletAPI()
                    .checkin(translation, APILocator.systemUser(), false);

            Assert.assertEquals("The translation must be saved in the second language",
                    secondLanguage.getId(), saved.getLanguageId());
            Assert.assertEquals("The translation must not reference the site: "
                            + describePermissions(saved, "translation"), 0,
                    new DotConnect().setSQL("select count(*) as total from permission_reference"
                                    + " where asset_id = ? and reference_id = ?")
                            .addParam(saved.getPermissionId()).addParam(site.getPermissionId())
                            .getInt("total"));
            Assert.assertFalse("The site's role must not read the translation: "
                            + describePermissions(saved, "translation"),
                    permissionAPI.doesRoleHavePermission(saved, PermissionAPI.PERMISSION_READ, reader));
            Assert.assertFalse("The site's role must not read the first version: "
                            + describePermissions(favorite, "favorite"),
                    permissionAPI.doesRoleHavePermission(favorite, PermissionAPI.PERMISSION_READ, reader));
        } finally {

            if (null != favorite) {
                ContentletDataGen.destroy(favorite);
            }
            APILocator.getHostAPI().archive(site, APILocator.systemUser(), false);
            APILocator.getHostAPI().delete(site, APILocator.systemUser(), false);
            RoleDataGen.remove(reader, true);
            Try.run(() -> LanguageDataGen.remove(secondLanguage));
        }
    }

    /**
     * Method to test: moving a favorite page through the contentlet API.
     * Given Scenario: The first repair has already run, a site gives CMS Anonymous READ on its
     * content, and a favorite saved on the System Host is moved to that site.
     * ExpectedResult: The move is refused, the favorite stays on the System Host and it cannot be
     * read anonymously.
     */
    @Test
    public void test_favorite_cannot_be_moved_off_the_system_host() throws Exception {

        final PermissionAPI permissionAPI = APILocator.getPermissionAPI();
        final ContentType contentType = prepareFirstInit();
        new ContentTypeInitializer().init();

        final Host site = new SiteDataGen().nextPersisted();
        final Contentlet favorite = new ContentletDataGen(contentType).setPolicy(IndexPolicy.WAIT_FOR)
                .setProperty("title", "favorite").setProperty("url", "/favorite-" + System.nanoTime())
                .nextPersisted();
        try {

            permissionAPI.assignPermissions(List.of(
                    new Permission(Contentlet.class.getCanonicalName(), site.getPermissionId(),
                            APILocator.getRoleAPI().loadCMSAnonymousRole().getId(),
                            PermissionAPI.PERMISSION_READ, true)),
                    site, APILocator.systemUser(), false);

            Assert.assertThrows(IllegalArgumentException.class, () -> APILocator.getContentletAPI()
                    .move(favorite, APILocator.systemUser(), "//" + site.getHostname() + "/", false));

            CacheLocator.getPermissionCache().clearCache();
            Assert.assertEquals("The favorite must stay on the System Host", Host.SYSTEM_HOST,
                    APILocator.getIdentifierAPI().loadFromDb(favorite.getIdentifier()).getHostId());
            Assert.assertFalse("A favorite must not be readable anonymously: "
                            + describePermissions(favorite, "favorite"),
                    permissionAPI.doesUserHavePermission(favorite, PermissionAPI.PERMISSION_READ,
                            APILocator.getUserAPI().getAnonymousUser(), true));
        } finally {

            ContentletDataGen.destroy(favorite);
            APILocator.getHostAPI().archive(site, APILocator.systemUser(), false);
            APILocator.getHostAPI().delete(site, APILocator.systemUser(), false);
        }
    }

    /**
     * Method to test: moving a favorite page by path through the contentlet API.
     * Given Scenario: A favorite saved at the System Host root is moved to a folder path on the
     * System Host that does not exist yet.
     * ExpectedResult: The move is refused before the folder is created, so no folder is left
     * behind and the favorite stays at the System Host root.
     */
    @Test
    public void test_favorite_cannot_be_moved_to_a_new_folder_on_the_system_host() throws Exception {

        final ContentType contentType = prepareFirstInit();
        new ContentTypeInitializer().init();

        final Host systemHost = APILocator.systemHost();
        final String folderPath = "/favorite-folder-" + System.nanoTime() + "/";
        final Contentlet favorite = new ContentletDataGen(contentType).setPolicy(IndexPolicy.WAIT_FOR)
                .setProperty("title", "favorite").setProperty("url", "/favorite-" + System.nanoTime())
                .nextPersisted();
        try {

            Assert.assertThrows(IllegalArgumentException.class, () -> APILocator.getContentletAPI()
                    .move(favorite, APILocator.systemUser(), systemHost, folderPath, false));

            final Folder folder = Try.of(() -> APILocator.getFolderAPI().findFolderByPath(
                    folderPath, systemHost, APILocator.systemUser(), false)).getOrNull();
            Assert.assertTrue("The refused move must not create the folder " + folderPath,
                    null == folder || !UtilMethods.isSet(folder.getInode()));
            Assert.assertEquals("The favorite must stay at the System Host root", "/",
                    APILocator.getIdentifierAPI().loadFromDb(favorite.getIdentifier()).getParentPath());
        } finally {

            ContentletDataGen.destroy(favorite);
        }
    }

    /**
     * Method to test: moving a favorite page into a folder through the contentlet API.
     * Given Scenario: A folder on the System Host gives CMS Anonymous READ on its content, and a
     * favorite saved at the System Host root is moved into it.
     * ExpectedResult: The move is refused, the favorite stays at the System Host root and it
     * cannot be read anonymously.
     */
    @Test
    public void test_favorite_cannot_be_moved_to_a_folder_on_the_system_host() throws Exception {

        final PermissionAPI permissionAPI = APILocator.getPermissionAPI();
        final ContentType contentType = prepareFirstInit();
        new ContentTypeInitializer().init();

        final Host systemHost = APILocator.systemHost();
        final Folder folder = new FolderDataGen().site(systemHost).nextPersisted();
        final Contentlet favorite = new ContentletDataGen(contentType).setPolicy(IndexPolicy.WAIT_FOR)
                .setProperty("title", "favorite").setProperty("url", "/favorite-" + System.nanoTime())
                .nextPersisted();
        try {

            permissionAPI.assignPermissions(List.of(
                    new Permission(Contentlet.class.getCanonicalName(), folder.getPermissionId(),
                            APILocator.getRoleAPI().loadCMSAnonymousRole().getId(),
                            PermissionAPI.PERMISSION_READ, true)),
                    folder, APILocator.systemUser(), false);

            Assert.assertThrows(IllegalArgumentException.class, () -> APILocator.getContentletAPI()
                    .move(favorite, APILocator.systemUser(), systemHost, folder, false));

            CacheLocator.getPermissionCache().clearCache();
            Assert.assertEquals("The favorite must stay at the System Host root", "/",
                    APILocator.getIdentifierAPI().loadFromDb(favorite.getIdentifier()).getParentPath());
            Assert.assertFalse("A favorite must not be readable anonymously: "
                            + describePermissions(favorite, "favorite"),
                    permissionAPI.doesUserHavePermission(favorite, PermissionAPI.PERMISSION_READ,
                            APILocator.getUserAPI().getAnonymousUser(), true));
        } finally {

            ContentletDataGen.destroy(favorite);
            FolderDataGen.remove(folder);
        }
    }

    /**
     * Method to test: saving a favorite page through the contentlet API as a back-end user.
     * Given Scenario: A back-end user with no permission on a site saves a new favorite that names
     * that site.
     * ExpectedResult: The save succeeds and the favorite lands at the System Host root, because
     * the site it names is never where it is saved, so it is not checked as a destination.
     */
    @Test
    public void test_back_end_user_saves_a_favorite_naming_a_site_they_cannot_add_to() throws Exception {

        final ContentType contentType = prepareFirstInit();
        new ContentTypeInitializer().init();

        final Host site = new SiteDataGen().nextPersisted();
        final User owner = new UserDataGen().active(true)
                .roles(APILocator.getRoleAPI().loadBackEndUserRole()).nextPersisted();
        Contentlet favorite = null;
        try {

            final Contentlet unsaved = new ContentletDataGen(contentType).host(site)
                    .setPolicy(IndexPolicy.WAIT_FOR).setProperty("title", "favorite")
                    .setProperty("url", "/favorite-" + System.nanoTime()).next();
            favorite = APILocator.getContentletAPI().checkin(unsaved, owner, false);

            Assert.assertEquals("The favorite must be saved on the System Host", Host.SYSTEM_HOST,
                    APILocator.getIdentifierAPI().loadFromDb(favorite.getIdentifier()).getHostId());
            Assert.assertEquals("The favorite must be owned by the user who saved it",
                    owner.getUserId(), favorite.getOwner());
        } finally {

            if (null != favorite) {
                ContentletDataGen.destroy(favorite);
            }
            APILocator.getHostAPI().archive(site, APILocator.systemUser(), false);
            APILocator.getHostAPI().delete(site, APILocator.systemUser(), false);
            UserDataGen.remove(owner);
        }
    }

    /**
     * Method to test: saving an existing favorite page through the contentlet API.
     * Given Scenario: A favorite has versions only in a variant other than DEFAULT, and its owner
     * saves an edit to it in that variant.
     * ExpectedResult: The save succeeds, because the stored favorite is found in that variant and
     * its owner has WRITE on it.
     */
    @Test
    public void test_owner_can_edit_a_favorite_only_in_another_variant() throws Exception {

        final ContentType contentType = prepareFirstInit();
        new ContentTypeInitializer().init();

        final Variant variant = new VariantDataGen().nextPersisted();
        final User owner = new UserDataGen().active(true)
                .roles(APILocator.getRoleAPI().loadBackEndUserRole()).nextPersisted();
        final Contentlet favorite = new ContentletDataGen(contentType).variant(variant)
                .setPolicy(IndexPolicy.WAIT_FOR)
                .setProperty("title", "favorite").setProperty("url", "/favorite-" + System.nanoTime())
                .setProperty(Contentlet.OWNER_KEY, owner.getUserId())
                .nextPersisted();
        try {

            final Contentlet edit = APILocator.getContentletAPI()
                    .checkout(favorite.getInode(), APILocator.systemUser(), false);
            edit.setVariantId(variant.name());
            edit.setProperty("title", "edited");
            // checkout locked it for the system user; unlock so only the permission check can refuse
            APILocator.getContentletAPI().unlock(favorite, APILocator.systemUser(), false);

            final Contentlet saved = APILocator.getContentletAPI().checkin(edit, owner, false);

            Assert.assertEquals("The owner's edit must be saved", "edited",
                    saved.getStringProperty("title"));
        } finally {

            Try.run(() -> ContentletDataGen.destroy(favorite));
            UserDataGen.remove(owner);
        }
    }

    /**
     * Method to test: saving an existing favorite page through the contentlet API.
     * Given Scenario: A favorite's DEFAULT version is owned by one user and its version in another
     * variant by a second user, and the second user saves an edit to the version they own.
     * ExpectedResult: The save succeeds, because the edited version is authorized against its own
     * stored version and owner, not against the DEFAULT version's owner.
     */
    @Test
    public void test_variant_owner_can_edit_their_version_of_a_favorite() throws Exception {

        final ContentType contentType = prepareFirstInit();
        new ContentTypeInitializer().init();

        final Variant variant = new VariantDataGen().nextPersisted();
        final User defaultOwner = new UserDataGen().active(true)
                .roles(APILocator.getRoleAPI().loadBackEndUserRole()).nextPersisted();
        final User variantOwner = new UserDataGen().active(true)
                .roles(APILocator.getRoleAPI().loadBackEndUserRole()).nextPersisted();
        final Contentlet favorite = new ContentletDataGen(contentType)
                .setPolicy(IndexPolicy.WAIT_FOR)
                .setProperty("title", "favorite").setProperty("url", "/favorite-" + System.nanoTime())
                .setProperty(Contentlet.OWNER_KEY, defaultOwner.getUserId())
                .nextPersisted();
        try {

            final Contentlet variantVersion = ContentletDataGen.createNewVersion(favorite, variant,
                    Map.of(Contentlet.OWNER_KEY, variantOwner.getUserId()));
            Assert.assertEquals("The variant version must be owned by the second user",
                    variantOwner.getUserId(), variantVersion.getOwner());

            final Contentlet edit = APILocator.getContentletAPI()
                    .checkout(variantVersion.getInode(), APILocator.systemUser(), false);
            edit.setVariantId(variant.name());
            edit.setProperty("title", "edited");
            // the checkouts locked it for the system user, and checkin reads the lock from the
            // DEFAULT version; unlock both so only the permission check can refuse
            APILocator.getContentletAPI().unlock(variantVersion, APILocator.systemUser(), false);
            APILocator.getContentletAPI().unlock(favorite, APILocator.systemUser(), false);

            final Contentlet saved = APILocator.getContentletAPI().checkin(edit, variantOwner, false);

            Assert.assertEquals("The variant owner's edit must be saved", "edited",
                    saved.getStringProperty("title"));
        } finally {

            Try.run(() -> ContentletDataGen.destroy(favorite));
            UserDataGen.remove(defaultOwner);
            UserDataGen.remove(variantOwner);
        }
    }

    /**
     * Method to test: saving an existing favorite page through the contentlet API.
     * Given Scenario: A favorite's only DEFAULT-variant version is in a second language and owned
     * by one user; its default-language version exists only in another variant and is owned by a
     * second user. The second user saves an edit to their version with no language set, which
     * checkin stores as the default-language version.
     * ExpectedResult: The save succeeds, because it is authorized against the default-language
     * version it will update, not against a version in another language found as a fallback.
     */
    @Test
    public void test_default_language_owner_can_edit_a_favorite_saved_without_a_language()
            throws Exception {

        final ContentType contentType = prepareFirstInit();
        new ContentTypeInitializer().init();

        final Language secondLanguage = new LanguageDataGen().nextPersisted();
        final Variant variant = new VariantDataGen().nextPersisted();
        final User secondLanguageOwner = new UserDataGen().active(true)
                .roles(APILocator.getRoleAPI().loadBackEndUserRole()).nextPersisted();
        final User defaultLanguageOwner = new UserDataGen().active(true)
                .roles(APILocator.getRoleAPI().loadBackEndUserRole()).nextPersisted();
        final Contentlet favorite = new ContentletDataGen(contentType)
                .languageId(secondLanguage.getId())
                .setPolicy(IndexPolicy.WAIT_FOR)
                .setProperty("title", "favorite").setProperty("url", "/favorite-" + System.nanoTime())
                .setProperty(Contentlet.OWNER_KEY, secondLanguageOwner.getUserId())
                .nextPersisted();
        try {

            final Contentlet defaultLanguageVersion = ContentletDataGen.createNewVersion(favorite,
                    variant, APILocator.getLanguageAPI().getDefaultLanguage(),
                    Map.of(Contentlet.OWNER_KEY, defaultLanguageOwner.getUserId()));
            Assert.assertEquals("The default-language version must be owned by the second user",
                    defaultLanguageOwner.getUserId(), defaultLanguageVersion.getOwner());

            final Contentlet edit = APILocator.getContentletAPI()
                    .checkout(defaultLanguageVersion.getInode(), APILocator.systemUser(), false);
            edit.setVariantId(variant.name());
            edit.setLanguageId(0);
            edit.setProperty("title", "edited");
            // the checkouts locked both versions for the system user; unlock them so only the
            // permission check can refuse
            APILocator.getContentletAPI().unlock(defaultLanguageVersion, APILocator.systemUser(), false);
            APILocator.getContentletAPI().unlock(favorite, APILocator.systemUser(), false);

            final Contentlet saved = APILocator.getContentletAPI()
                    .checkin(edit, defaultLanguageOwner, false);

            Assert.assertEquals("The edit must be saved to the default language",
                    APILocator.getLanguageAPI().getDefaultLanguage().getId(), saved.getLanguageId());
            Assert.assertEquals("The default-language owner's edit must be saved", "edited",
                    saved.getStringProperty("title"));
        } finally {

            Try.run(() -> ContentletDataGen.destroy(favorite));
            UserDataGen.remove(secondLanguageOwner);
            UserDataGen.remove(defaultLanguageOwner);
            Try.run(() -> LanguageDataGen.remove(secondLanguage));
        }
    }

    /**
     * Method to test: saving an existing favorite page through the contentlet API.
     * Given Scenario: Another back-end user may edit all content of a site but has no permission on
     * a favorite at the System Host root. With no cached permissions and no permission reference
     * for the favorite, that user saves it naming the site.
     * ExpectedResult: The save is refused, because the favorite is authorized where it is stored,
     * not where the save names, and the stored favorite is left as it was.
     */
    @Test
    public void test_other_user_cannot_edit_a_favorite_by_naming_a_site_they_can_edit() throws Exception {

        final ContentType contentType = prepareFirstInit();
        new ContentTypeInitializer().init();

        final Host site = new SiteDataGen().nextPersisted();
        final Role siteEditors = new RoleDataGen().nextPersisted();
        final User owner = new UserDataGen().active(true)
                .roles(APILocator.getRoleAPI().loadBackEndUserRole()).nextPersisted();
        final User editor = new UserDataGen().active(true)
                .roles(APILocator.getRoleAPI().loadBackEndUserRole(), siteEditors).nextPersisted();
        final Contentlet favorite = new ContentletDataGen(contentType).setPolicy(IndexPolicy.WAIT_FOR)
                .setProperty("title", "favorite").setProperty("url", "/favorite-" + System.nanoTime())
                .setProperty(Contentlet.OWNER_KEY, owner.getUserId())
                .nextPersisted();
        try {

            APILocator.getPermissionAPI().assignPermissions(List.of(
                    new Permission(Contentlet.class.getCanonicalName(), site.getPermissionId(),
                            siteEditors.getId(),
                            PermissionAPI.PERMISSION_READ | PermissionAPI.PERMISSION_WRITE, true)),
                    site, APILocator.systemUser(), false);

            final Contentlet edit = APILocator.getContentletAPI()
                    .checkout(favorite.getInode(), APILocator.systemUser(), false);
            edit.setHost(site.getIdentifier());
            edit.setProperty("title", "edited");
            // checkout locked it for the system user; unlock so only the permission check can refuse
            APILocator.getContentletAPI().unlock(favorite, APILocator.systemUser(), false);
            APILocator.getPermissionAPI().resetPermissionReferences(favorite);
            CacheLocator.getPermissionCache().clearCache();

            final DotSecurityException refused = Assert.assertThrows(DotSecurityException.class,
                    () -> APILocator.getContentletAPI().checkin(edit, editor, false));
            Assert.assertTrue("The save must be refused for lack of WRITE on the favorite: "
                            + refused.getMessage(),
                    refused.getMessage().contains("doesn't have write permissions"));

            final Contentlet stored = APILocator.getContentletAPI()
                    .findContentletByIdentifierAnyLanguage(favorite.getIdentifier());
            Assert.assertEquals("The stored favorite must keep its title", "favorite",
                    stored.getStringProperty("title"));
            Assert.assertEquals("The favorite must stay on the System Host", Host.SYSTEM_HOST,
                    APILocator.getIdentifierAPI().loadFromDb(favorite.getIdentifier()).getHostId());
        } finally {

            ContentletDataGen.destroy(favorite);
            APILocator.getHostAPI().archive(site, APILocator.systemUser(), false);
            APILocator.getHostAPI().delete(site, APILocator.systemUser(), false);
            UserDataGen.remove(owner);
            UserDataGen.remove(editor);
        }
    }

    /**
     * Method to test: saving an existing favorite page in place, without a new version.
     * Given Scenario: Two back-end users each own a favorite. The second user saves their own
     * favorite in place, then saves it in place again carrying the inode of the first user's
     * favorite.
     * ExpectedResult: The first save succeeds; the second is refused, because an in-place save
     * overwrites the version with the given inode and is authorized against that version, and the
     * first user's favorite is left as it was.
     */
    @Test
    public void test_in_place_favorite_save_is_authorized_against_the_inode_it_updates()
            throws Exception {

        final ContentType contentType = prepareFirstInit();
        new ContentTypeInitializer().init();

        final User owner = new UserDataGen().active(true)
                .roles(APILocator.getRoleAPI().loadBackEndUserRole()).nextPersisted();
        final User other = new UserDataGen().active(true)
                .roles(APILocator.getRoleAPI().loadBackEndUserRole()).nextPersisted();
        final Contentlet ownersFavorite = new ContentletDataGen(contentType)
                .setPolicy(IndexPolicy.WAIT_FOR)
                .setProperty("title", "favorite").setProperty("url", "/favorite-" + System.nanoTime())
                .setProperty(Contentlet.OWNER_KEY, owner.getUserId())
                .nextPersisted();
        final Contentlet othersFavorite = new ContentletDataGen(contentType)
                .setPolicy(IndexPolicy.WAIT_FOR)
                .setProperty("title", "other").setProperty("url", "/favorite-" + System.nanoTime())
                .setProperty(Contentlet.OWNER_KEY, other.getUserId())
                .nextPersisted();
        try {

            final Contentlet ownEdit = APILocator.getContentletAPI()
                    .checkout(othersFavorite.getInode(), APILocator.systemUser(), false);
            ownEdit.setInode(othersFavorite.getInode());
            ownEdit.setProperty("title", "own edit");
            // checkout locked it for the system user; unlock so only the permission check can refuse
            APILocator.getContentletAPI().unlock(othersFavorite, APILocator.systemUser(), false);
            final Contentlet saved = APILocator.getContentletAPI().checkinWithoutVersioning(
                    ownEdit, (ContentletRelationships) null, null, null, other, false);
            Assert.assertEquals("The owner's in-place save must be applied", "own edit",
                    saved.getStringProperty("title"));

            final Contentlet edit = APILocator.getContentletAPI()
                    .checkout(othersFavorite.getInode(), APILocator.systemUser(), false);
            edit.setInode(ownersFavorite.getInode());
            edit.setProperty("title", "edited");
            APILocator.getContentletAPI().unlock(othersFavorite, APILocator.systemUser(), false);

            final DotSecurityException refused = Assert.assertThrows(DotSecurityException.class,
                    () -> APILocator.getContentletAPI().checkinWithoutVersioning(
                            edit, (ContentletRelationships) null, null, null, other, false));
            Assert.assertTrue("The save must be refused for lack of WRITE on the favorite: "
                            + refused.getMessage(),
                    refused.getMessage().contains("doesn't have write permissions"));

            final Contentlet stored = APILocator.getContentletAPI()
                    .find(ownersFavorite.getInode(), APILocator.systemUser(), false);
            Assert.assertEquals("The first user's favorite must keep its title", "favorite",
                    stored.getStringProperty("title"));
            Assert.assertEquals("The first user's favorite must keep its identifier",
                    ownersFavorite.getIdentifier(), stored.getIdentifier());
        } finally {

            Try.run(() -> ContentletDataGen.destroy(ownersFavorite));
            Try.run(() -> ContentletDataGen.destroy(othersFavorite));
            UserDataGen.remove(owner);
            UserDataGen.remove(other);
        }
    }

    /**
     * Method to test: saving an existing favorite page in place, without a new version.
     * Given Scenario: A favorite's DEFAULT version is owned by one user and its version in another
     * variant by a second user. The second user saves their version in place while naming the
     * DEFAULT variant.
     * ExpectedResult: The save is refused, because an in-place save rewrites the row's variant and
     * makes it the working version there, so it must keep the stored version's variant; the
     * DEFAULT working version stays the first user's.
     */
    @Test
    public void test_in_place_favorite_save_cannot_move_a_version_to_another_variant()
            throws Exception {

        final ContentType contentType = prepareFirstInit();
        new ContentTypeInitializer().init();

        final Variant variant = new VariantDataGen().nextPersisted();
        final User defaultOwner = new UserDataGen().active(true)
                .roles(APILocator.getRoleAPI().loadBackEndUserRole()).nextPersisted();
        final User variantOwner = new UserDataGen().active(true)
                .roles(APILocator.getRoleAPI().loadBackEndUserRole()).nextPersisted();
        final Contentlet favorite = new ContentletDataGen(contentType)
                .setPolicy(IndexPolicy.WAIT_FOR)
                .setProperty("title", "favorite").setProperty("url", "/favorite-" + System.nanoTime())
                .setProperty(Contentlet.OWNER_KEY, defaultOwner.getUserId())
                .nextPersisted();
        try {

            final Contentlet variantVersion = ContentletDataGen.createNewVersion(favorite, variant,
                    Map.of(Contentlet.OWNER_KEY, variantOwner.getUserId()));

            final Contentlet edit = APILocator.getContentletAPI()
                    .checkout(variantVersion.getInode(), APILocator.systemUser(), false);
            edit.setInode(variantVersion.getInode());
            edit.setVariantId(VariantAPI.DEFAULT_VARIANT.name());
            edit.setProperty("title", "edited");
            // the checkouts locked both versions for the system user; unlock them so only the
            // permission check can refuse
            APILocator.getContentletAPI().unlock(variantVersion, APILocator.systemUser(), false);
            APILocator.getContentletAPI().unlock(favorite, APILocator.systemUser(), false);

            Assert.assertThrows(DotSecurityException.class,
                    () -> APILocator.getContentletAPI().checkinWithoutVersioning(
                            edit, (ContentletRelationships) null, null, null, variantOwner, false));

            final ContentletVersionInfo defaultInfo = APILocator.getVersionableAPI()
                    .getContentletVersionInfo(favorite.getIdentifier(), favorite.getLanguageId(),
                            VariantAPI.DEFAULT_VARIANT.name()).orElseThrow();
            Assert.assertEquals("The DEFAULT working version must stay the first user's",
                    favorite.getInode(), defaultInfo.getWorkingInode());
            final Contentlet stored = APILocator.getContentletAPI()
                    .find(variantVersion.getInode(), APILocator.systemUser(), false);
            Assert.assertEquals("The variant version must keep its variant", variant.name(),
                    stored.getVariantId());
        } finally {

            Try.run(() -> ContentletDataGen.destroy(favorite));
            UserDataGen.remove(defaultOwner);
            UserDataGen.remove(variantOwner);
        }
    }

    /**
     * Method to test: saving an existing favorite page in place, without a new version.
     * Given Scenario: A favorite's first version is owned by one user and its newer, working
     * version in the same language and variant by a second user. The first user saves their
     * older version in place.
     * ExpectedResult: The save is refused, because an in-place save makes the saved version the
     * working one, so it needs WRITE on the working version it replaces; the working version
     * stays the second user's.
     */
    @Test
    public void test_in_place_favorite_save_cannot_replace_a_working_version_of_another_owner()
            throws Exception {

        final ContentType contentType = prepareFirstInit();
        new ContentTypeInitializer().init();

        final User firstOwner = new UserDataGen().active(true)
                .roles(APILocator.getRoleAPI().loadBackEndUserRole()).nextPersisted();
        final User workingOwner = new UserDataGen().active(true)
                .roles(APILocator.getRoleAPI().loadBackEndUserRole()).nextPersisted();
        final Contentlet favorite = new ContentletDataGen(contentType)
                .setPolicy(IndexPolicy.WAIT_FOR)
                .setProperty("title", "favorite").setProperty("url", "/favorite-" + System.nanoTime())
                .setProperty(Contentlet.OWNER_KEY, firstOwner.getUserId())
                .nextPersisted();
        try {

            final Contentlet workingVersion = ContentletDataGen.createNewVersion(favorite,
                    VariantAPI.DEFAULT_VARIANT,
                    Map.of(Contentlet.OWNER_KEY, workingOwner.getUserId()));
            Assert.assertEquals("The working version must be owned by the second user",
                    workingOwner.getUserId(), workingVersion.getOwner());

            final Contentlet edit = APILocator.getContentletAPI()
                    .checkout(favorite.getInode(), APILocator.systemUser(), false);
            edit.setInode(favorite.getInode());
            edit.setProperty("title", "edited");
            // the checkouts locked the favorite for the system user; unlock it so only the
            // permission check can refuse
            APILocator.getContentletAPI().unlock(workingVersion, APILocator.systemUser(), false);

            Assert.assertThrows(DotSecurityException.class,
                    () -> APILocator.getContentletAPI().checkinWithoutVersioning(
                            edit, (ContentletRelationships) null, null, null, firstOwner, false));

            final ContentletVersionInfo info = APILocator.getVersionableAPI()
                    .getContentletVersionInfo(favorite.getIdentifier(), favorite.getLanguageId(),
                            VariantAPI.DEFAULT_VARIANT.name()).orElseThrow();
            Assert.assertEquals("The working version must stay the second user's",
                    workingVersion.getInode(), info.getWorkingInode());
        } finally {

            Try.run(() -> ContentletDataGen.destroy(favorite));
            UserDataGen.remove(firstOwner);
            UserDataGen.remove(workingOwner);
        }
    }

    /**
     * Method to test: saving a new version of a favorite page through the contentlet API.
     * Given Scenario: A back-end user has WRITE on an ordinary contentlet of another content type
     * and saves a favorite page that carries that contentlet's identifier.
     * ExpectedResult: The save is refused, and the identifier's working version is still the
     * ordinary contentlet, because a favorite save is authorized only against a stored favorite.
     */
    @Test
    public void test_favorite_save_cannot_replace_a_contentlet_of_another_type() throws Exception {

        final ContentType contentType = prepareFirstInit();
        new ContentTypeInitializer().init();

        final User user = new UserDataGen().active(true)
                .roles(APILocator.getRoleAPI().loadBackEndUserRole()).nextPersisted();
        final Field textField = new FieldDataGen().type(TextField.class).next();
        final ContentType otherType = new ContentTypeDataGen().field(textField).nextPersisted();
        final Contentlet other = new ContentletDataGen(otherType).setPolicy(IndexPolicy.WAIT_FOR)
                .setProperty(textField.variable(), "ordinary").nextPersisted();
        try {

            APILocator.getPermissionAPI().assignPermissions(List.of(new Permission(
                            other.getPermissionId(), APILocator.getRoleAPI().getUserRole(user).getId(),
                            PermissionAPI.PERMISSION_READ | PermissionAPI.PERMISSION_WRITE, true)),
                    other, APILocator.systemUser(), false);
            Assert.assertTrue("Precondition: the user must have WRITE on the ordinary contentlet",
                    APILocator.getPermissionAPI().doesUserHavePermission(other,
                            PermissionAPI.PERMISSION_WRITE, user, false));

            final Contentlet favorite = new Contentlet();
            favorite.setContentTypeId(contentType.id());
            favorite.setIdentifier(other.getIdentifier());
            favorite.setLanguageId(other.getLanguageId());
            favorite.setProperty("title", "favorite");
            favorite.setProperty("url", "/favorite-" + System.nanoTime());
            favorite.setProperty("order", 1);
            favorite.setIndexPolicy(IndexPolicy.WAIT_FOR);

            final DotSecurityException refused = Assert.assertThrows(DotSecurityException.class,
                    () -> APILocator.getContentletAPI().checkin(favorite, user, false));
            Assert.assertTrue("The save must be refused for lack of WRITE on a stored favorite: "
                            + refused.getMessage(),
                    refused.getMessage().contains("doesn't have write permissions"));

            final Contentlet working = APILocator.getContentletAPI().findContentletByIdentifier(
                    other.getIdentifier(), false, other.getLanguageId(), APILocator.systemUser(),
                    false);
            Assert.assertEquals("The working version must stay the ordinary contentlet",
                    other.getInode(), working.getInode());
            Assert.assertEquals("The working version must keep its content type",
                    otherType.id(), working.getContentTypeId());
        } finally {

            Try.run(() -> ContentletDataGen.destroy(other));
            Try.run(() -> ContentTypeDataGen.remove(otherType));
            UserDataGen.remove(user);
        }
    }

    /**
     * Method to test: saving a new version of an existing favorite page through the contentlet
     * API.
     * Given Scenario: A favorite's DEFAULT version is owned by one user and its version in another
     * variant by a second user. The second user adds a translation of their version, in a second
     * language and the same variant.
     * ExpectedResult: The save succeeds, because a new translation is authorized against the
     * version in the variant it is added to, not against the DEFAULT version's owner.
     */
    @Test
    public void test_variant_owner_can_add_a_translation_of_their_version_of_a_favorite()
            throws Exception {

        final ContentType contentType = prepareFirstInit();
        new ContentTypeInitializer().init();

        final Language secondLanguage = new LanguageDataGen().nextPersisted();
        final Variant variant = new VariantDataGen().nextPersisted();
        final User defaultOwner = new UserDataGen().active(true)
                .roles(APILocator.getRoleAPI().loadBackEndUserRole()).nextPersisted();
        final User variantOwner = new UserDataGen().active(true)
                .roles(APILocator.getRoleAPI().loadBackEndUserRole()).nextPersisted();
        final Contentlet favorite = new ContentletDataGen(contentType)
                .setPolicy(IndexPolicy.WAIT_FOR)
                .setProperty("title", "favorite").setProperty("url", "/favorite-" + System.nanoTime())
                .setProperty(Contentlet.OWNER_KEY, defaultOwner.getUserId())
                .nextPersisted();
        try {

            final Contentlet variantVersion = ContentletDataGen.createNewVersion(favorite, variant,
                    Map.of(Contentlet.OWNER_KEY, variantOwner.getUserId()));

            final Contentlet translation = APILocator.getContentletAPI()
                    .checkout(variantVersion.getInode(), APILocator.systemUser(), false);
            translation.setVariantId(variant.name());
            translation.setLanguageId(secondLanguage.getId());
            translation.setProperty("title", "translated");
            // the checkouts locked both versions for the system user; unlock them so only the
            // permission check can refuse
            APILocator.getContentletAPI().unlock(variantVersion, APILocator.systemUser(), false);
            APILocator.getContentletAPI().unlock(favorite, APILocator.systemUser(), false);

            final Contentlet saved = APILocator.getContentletAPI()
                    .checkin(translation, variantOwner, false);

            Assert.assertEquals("The translation must be saved in the second language",
                    secondLanguage.getId(), saved.getLanguageId());
            Assert.assertEquals("The translation must be saved in the variant", variant.name(),
                    saved.getVariantId());
        } finally {

            Try.run(() -> ContentletDataGen.destroy(favorite));
            UserDataGen.remove(defaultOwner);
            UserDataGen.remove(variantOwner);
            Try.run(() -> LanguageDataGen.remove(secondLanguage));
        }
    }

    /**
     * Method to test: saving a new variant version of a favorite page through the contentlet API.
     * Given Scenario: A favorite's default-language DEFAULT-variant version is owned by one user. A
     * second user owns its version in a variant and a second language. The second user saves the
     * favorite in that variant and the default language, where it has no version yet, so the save
     * starts from the default-language DEFAULT-variant version of the first user.
     * ExpectedResult: The save is refused, because it is authorized against the version it starts
     * from, not against the second user's version in another language.
     */
    @Test
    public void test_user_cannot_save_a_variant_of_a_version_owned_by_someone_else() throws Exception {

        final ContentType contentType = prepareFirstInit();
        new ContentTypeInitializer().init();

        final Language secondLanguage = new LanguageDataGen().nextPersisted();
        final Variant variant = new VariantDataGen().nextPersisted();
        final User defaultOwner = new UserDataGen().active(true)
                .roles(APILocator.getRoleAPI().loadBackEndUserRole()).nextPersisted();
        final User variantOwner = new UserDataGen().active(true)
                .roles(APILocator.getRoleAPI().loadBackEndUserRole()).nextPersisted();
        final Contentlet favorite = new ContentletDataGen(contentType)
                .setPolicy(IndexPolicy.WAIT_FOR)
                .setProperty("title", "favorite").setProperty("url", "/favorite-" + System.nanoTime())
                .setProperty(Contentlet.OWNER_KEY, defaultOwner.getUserId())
                .nextPersisted();
        try {

            final Contentlet variantVersion = ContentletDataGen.createNewVersion(favorite, variant,
                    secondLanguage, Map.of(Contentlet.OWNER_KEY, variantOwner.getUserId()));

            final Contentlet edit = APILocator.getContentletAPI()
                    .checkout(variantVersion.getInode(), APILocator.systemUser(), false);
            edit.setVariantId(variant.name());
            edit.setLanguageId(APILocator.getLanguageAPI().getDefaultLanguage().getId());
            edit.setProperty("title", "taken");
            // the checkouts locked both versions for the system user; unlock them so only the
            // permission check can refuse
            APILocator.getContentletAPI().unlock(variantVersion, APILocator.systemUser(), false);
            APILocator.getContentletAPI().unlock(favorite, APILocator.systemUser(), false);

            try {

                final Contentlet saved = APILocator.getContentletAPI().checkin(edit, variantOwner, false);
                Assert.fail("The variant owner must not save a version started from the default owner's version: "
                        + saved.getInode());
            } catch (final DotSecurityException e) {
                // expected
            }
        } finally {

            Try.run(() -> ContentletDataGen.destroy(favorite));
            UserDataGen.remove(defaultOwner);
            UserDataGen.remove(variantOwner);
            Try.run(() -> LanguageDataGen.remove(secondLanguage));
        }
    }

    /**
     * Method to test: saving a new language version of a favorite page through the contentlet API.
     * Given Scenario: A favorite's first version, in the default language, is owned by another
     * user; its second-language version is owned by the user adding a translation. Neither version
     * is in the third language being added.
     * ExpectedResult: The owner of the second-language version can add the third language, whatever
     * order the versions are read in, and a user who owns no version of the favorite cannot.
     */
    @Test
    public void test_owner_of_a_version_can_add_a_translation_when_another_version_is_not_theirs()
            throws Exception {

        final ContentType contentType = prepareFirstInit();
        new ContentTypeInitializer().init();

        final Language secondLanguage = new LanguageDataGen().nextPersisted();
        final Language thirdLanguage = new LanguageDataGen().nextPersisted();
        final User firstOwner = new UserDataGen().active(true)
                .roles(APILocator.getRoleAPI().loadBackEndUserRole()).nextPersisted();
        final User translator = new UserDataGen().active(true)
                .roles(APILocator.getRoleAPI().loadBackEndUserRole()).nextPersisted();
        final User stranger = new UserDataGen().active(true)
                .roles(APILocator.getRoleAPI().loadBackEndUserRole()).nextPersisted();
        final Contentlet favorite = new ContentletDataGen(contentType)
                .setPolicy(IndexPolicy.WAIT_FOR)
                .setProperty("title", "favorite").setProperty("url", "/favorite-" + System.nanoTime())
                .setProperty(Contentlet.OWNER_KEY, firstOwner.getUserId())
                .nextPersisted();
        try {

            final Contentlet translatorVersion = ContentletDataGen.createNewVersion(favorite,
                    VariantAPI.DEFAULT_VARIANT, secondLanguage,
                    Map.of(Contentlet.OWNER_KEY, translator.getUserId()));
            APILocator.getContentletAPI().unlock(translatorVersion, APILocator.systemUser(), false);
            APILocator.getContentletAPI().unlock(favorite, APILocator.systemUser(), false);

            final Contentlet byStranger = APILocator.getContentletAPI()
                    .checkout(translatorVersion.getInode(), APILocator.systemUser(), false);
            byStranger.setLanguageId(thirdLanguage.getId());
            byStranger.setProperty(Contentlet.OWNER_KEY, stranger.getUserId());
            APILocator.getContentletAPI().unlock(translatorVersion, APILocator.systemUser(), false);
            try {

                final Contentlet saved = APILocator.getContentletAPI().checkin(byStranger, stranger, false);
                Assert.fail("A user who owns no version must not add a translation: " + saved.getInode());
            } catch (final DotSecurityException e) {
                // expected
            }

            final Contentlet translation = APILocator.getContentletAPI()
                    .checkout(translatorVersion.getInode(), APILocator.systemUser(), false);
            translation.setLanguageId(thirdLanguage.getId());
            translation.setProperty("title", "translated");
            APILocator.getContentletAPI().unlock(translatorVersion, APILocator.systemUser(), false);

            final Contentlet saved = APILocator.getContentletAPI().checkin(translation, translator, false);

            Assert.assertEquals("The translation must be saved in the third language",
                    thirdLanguage.getId(), saved.getLanguageId());
        } finally {

            Try.run(() -> ContentletDataGen.destroy(favorite));
            UserDataGen.remove(firstOwner);
            UserDataGen.remove(translator);
            UserDataGen.remove(stranger);
            Try.run(() -> LanguageDataGen.remove(secondLanguage));
            Try.run(() -> LanguageDataGen.remove(thirdLanguage));
        }
    }

    /**
     * Method to test: {@link ContentTypeInitializer#init()}
     * Given Scenario: The favorites were already reset by an earlier repair, the row the favorite
     * page contentlets inherit is missing one CMS Owner bit, and a favorite has its own rows
     * sharing it with another back-end user.
     * ExpectedResult: The initializer repairs the type rows but leaves the favorite's own rows, so
     * the other user can still read it.
     */
    @Test
    public void test_init_keeps_own_rows_of_a_favorite_when_an_owner_bit_is_missing() throws Exception {

        final PermissionAPI permissionAPI = APILocator.getPermissionAPI();
        final Role cmsOwner = APILocator.getRoleAPI().loadCMSOwnerRole();
        final ContentType contentType = APILocator.getContentTypeAPI(APILocator.systemUser())
                .find(ContentTypeInitializer.FAVORITE_PAGE_VAR_NAME);
        permissionAPI.removePermissions(contentType);
        permissionAPI.assignPermissions(List.of(
                new Permission(contentType.getPermissionId(), cmsOwner.getId(), OWNER_BITS, true),
                new Permission(Contentlet.class.getCanonicalName(), contentType.getPermissionId(),
                        cmsOwner.getId(), OWNER_BITS & ~PermissionAPI.PERMISSION_EDIT_PERMISSIONS, true)),
                contentType, APILocator.systemUser(), false);

        assertSharedFavoriteSurvivesInit();

        final String cmsOwnerId = cmsOwner.getId();
        Assert.assertTrue("The favorite page content type must pass every CMS Owner bit to its contentlets",
                permissionAPI.getInheritablePermissions(contentType, true).stream().anyMatch(permission ->
                        Contentlet.class.getCanonicalName().equals(permission.getType())
                                && cmsOwnerId.equals(permission.getRoleId())
                                && (permission.getPermission() & OWNER_BITS) == OWNER_BITS));
    }

    /**
     * Gives the favorite page content type its correct CMS Owner rows and marks the favorites as
     * not reset yet, as on the first start after upgrading, and returns the type.
     */
    private static ContentType prepareFirstInit() throws Exception {

        final PermissionAPI permissionAPI = APILocator.getPermissionAPI();
        final Role cmsOwner = APILocator.getRoleAPI().loadCMSOwnerRole();
        final ContentType contentType = APILocator.getContentTypeAPI(APILocator.systemUser())
                .find(ContentTypeInitializer.FAVORITE_PAGE_VAR_NAME);
        permissionAPI.removePermissions(contentType);
        permissionAPI.assignPermissions(List.of(
                new Permission(contentType.getPermissionId(), cmsOwner.getId(), OWNER_BITS, true),
                new Permission(Contentlet.class.getCanonicalName(), contentType.getPermissionId(),
                        cmsOwner.getId(), OWNER_BITS, true)),
                contentType, APILocator.systemUser(), false);
        APILocator.getSystemAPI().getSystemTable().delete(ContentTypeInitializer.FAVORITE_PAGE_PERMISSIONS_RESET_KEY);
        return contentType;
    }

    /**
     * Checks in the database that a favorite has its own CMS Owner row and no row of another role.
     */
    private static void assertOnlyCMSOwnerRows(final Contentlet favorite) throws DotDataException {

        final String cmsOwnerId = APILocator.getRoleAPI().loadCMSOwnerRole().getId();
        final List<Map<String, Object>> rows = new DotConnect()
                .setSQL("select roleid from permission where inode_id = ?")
                .addParam(favorite.getPermissionId()).loadObjectResults();
        Assert.assertFalse("The favorite must have its own CMS Owner rows: "
                + describePermissions(favorite, "favorite"), rows.isEmpty());
        Assert.assertTrue("The favorite must have no row of another role: "
                        + describePermissions(favorite, "favorite"),
                rows.stream().allMatch(row -> cmsOwnerId.equals(row.get("roleid"))));
    }

    /**
     * Checks in the database that a favorite has its own CMS Owner row granting READ, WRITE and
     * PUBLISH, no row of another role, and no permission reference to another asset.
     */
    private static void assertOwnsOwnerRow(final Contentlet favorite) throws DotDataException {

        assertOnlyCMSOwnerRows(favorite);
        final String cmsOwnerId = APILocator.getRoleAPI().loadCMSOwnerRole().getId();
        final int granted = new DotConnect().setSQL("select permission from permission where inode_id = ?"
                        + " and roleid = ?").addParam(favorite.getPermissionId()).addParam(cmsOwnerId)
                .loadObjectResults().stream().mapToInt(row -> ((Number) row.get("permission")).intValue())
                .reduce(0, (a, b) -> a | b);
        final int required = PermissionAPI.PERMISSION_READ | PermissionAPI.PERMISSION_WRITE
                | PermissionAPI.PERMISSION_PUBLISH;
        Assert.assertEquals("The favorite's CMS Owner row must grant READ, WRITE and PUBLISH: "
                + describePermissions(favorite, "favorite"), required, granted & required);
        Assert.assertTrue("The favorite must not inherit from another asset: "
                        + describePermissions(favorite, "favorite"),
                new DotConnect().setSQL("select count(*) as total from permission_reference where asset_id = ?")
                        .addParam(favorite.getPermissionId()).getInt("total") == 0);
    }

    /**
     * Puts a favorite on a site the way favorites could be saved before they were kept on the
     * System Host: its identifier is moved to the site in the database, its cached copies are
     * dropped and its permission reference is reset, so it inherits from the site. Returns the
     * favorite as loaded again.
     */
    private static Contentlet moveToSite(final Contentlet favorite, final Host site) throws Exception {

        new DotConnect().executeUpdate("update identifier set host_inode = ? where id = ?",
                site.getIdentifier(), favorite.getIdentifier());
        CacheLocator.getIdentifierCache().removeFromCacheByIdentifier(favorite.getIdentifier());
        CacheLocator.getContentletCache().remove(favorite.getInode());
        final Contentlet moved = APILocator.getContentletAPI().find(favorite.getInode(), APILocator.systemUser(), false);
        Assert.assertEquals("The favorite must now be on the site", site.getIdentifier(), moved.getHost());
        APILocator.getPermissionAPI().resetPermissionReferences(moved);
        CacheLocator.getPermissionCache().clearCache();
        return moved;
    }

    /**
     * Gives the favorite page content type the given rows, marks the favorites as not reset yet,
     * saves a favorite on the System Host with its own rows granting CMS Anonymous READ, runs the
     * initializer and checks the favorite's own rows are gone and it cannot be read anonymously.
     */
    private static void assertFirstInitResetsOwnRowsOfFavorite(final List<Permission> typeRows) throws Exception {

        final PermissionAPI permissionAPI = APILocator.getPermissionAPI();
        final Role cmsOwner = APILocator.getRoleAPI().loadCMSOwnerRole();
        final ContentType contentType = APILocator.getContentTypeAPI(APILocator.systemUser())
                .find(ContentTypeInitializer.FAVORITE_PAGE_VAR_NAME);
        permissionAPI.removePermissions(contentType);
        permissionAPI.assignPermissions(typeRows, contentType, APILocator.systemUser(), false);
        APILocator.getSystemAPI().getSystemTable().delete(ContentTypeInitializer.FAVORITE_PAGE_PERMISSIONS_RESET_KEY);

        // on the System Host, where the dialog saves favorites, so it inherits from the type;
        // on a site it would inherit from the site instead
        final Contentlet favorite = new ContentletDataGen(contentType).host(APILocator.systemHost())
                .setPolicy(IndexPolicy.WAIT_FOR)
                .setProperty("title", "favorite").setProperty("url", "/favorite-" + System.nanoTime())
                .nextPersisted();
        try {

            permissionAPI.assignPermissions(List.of(
                    new Permission(favorite.getPermissionId(), cmsOwner.getId(), OWNER_BITS, true),
                    new Permission(favorite.getPermissionId(),
                            APILocator.getRoleAPI().loadCMSAnonymousRole().getId(),
                            PermissionAPI.PERMISSION_READ, true)),
                    favorite, APILocator.systemUser(), false);

            new ContentTypeInitializer().init();

            Assert.assertTrue("The first repair must remove the favorite's own rows: "
                            + describePermissions(favorite, "favorite"),
                    permissionAPI.getPermissions(favorite, true, true).isEmpty());
            Assert.assertFalse("A favorite must not be readable anonymously",
                    permissionAPI.doesUserHavePermission(favorite, PermissionAPI.PERMISSION_READ,
                            APILocator.getUserAPI().getAnonymousUser(), true));
            Assert.assertTrue("The repair must record that the favorites were reset",
                    APILocator.getSystemAPI().getSystemTable()
                            .get(ContentTypeInitializer.FAVORITE_PAGE_PERMISSIONS_RESET_KEY).isPresent());
        } finally {

            ContentletDataGen.destroy(favorite);
        }
    }

    /**
     * Marks the favorites as already reset, as on any start after the first repair, saves a
     * favorite, gives it its own rows sharing it with another back-end user, runs the initializer
     * and checks the rows and the shared read survive.
     */
    private static void assertSharedFavoriteSurvivesInit() throws Exception {

        final PermissionAPI permissionAPI = APILocator.getPermissionAPI();
        final Role cmsOwner = APILocator.getRoleAPI().loadCMSOwnerRole();
        final ContentType contentType = APILocator.getContentTypeAPI(APILocator.systemUser())
                .find(ContentTypeInitializer.FAVORITE_PAGE_VAR_NAME);
        APILocator.getSystemAPI().getSystemTable().set(ContentTypeInitializer.FAVORITE_PAGE_PERMISSIONS_RESET_KEY, "true");
        final User sharedWith = new UserDataGen().active(true)
                .roles(APILocator.getRoleAPI().loadBackEndUserRole()).nextPersisted();
        final Contentlet favorite = new ContentletDataGen(contentType).setPolicy(IndexPolicy.WAIT_FOR)
                .setProperty("title", "favorite").setProperty("url", "/favorite-" + System.nanoTime())
                .nextPersisted();
        try {

            final String sharedRoleId = APILocator.getRoleAPI().getUserRole(sharedWith).getId();
            permissionAPI.assignPermissions(List.of(
                    new Permission(favorite.getPermissionId(), cmsOwner.getId(), OWNER_BITS, true),
                    new Permission(favorite.getPermissionId(), sharedRoleId, PermissionAPI.PERMISSION_READ, true)),
                    favorite, APILocator.systemUser(), false);

            new ContentTypeInitializer().init();

            Assert.assertTrue("The favorite must keep the row sharing it: " + describePermissions(favorite, "favorite"),
                    permissionAPI.getPermissions(favorite, true, true).stream()
                            .anyMatch(permission -> sharedRoleId.equals(permission.getRoleId())));
            Assert.assertTrue("The user the favorite is shared with must read it",
                    permissionAPI.doesUserHavePermission(favorite, PermissionAPI.PERMISSION_READ, sharedWith, true));
        } finally {

            ContentletDataGen.destroy(favorite);
            UserDataGen.remove(sharedWith);
        }
    }

    /**
     * Turns a favorite just saved into one stored before saves gave favorites their own CMS Owner
     * row when the type passes another role: deletes its own rows, resets its permission reference
     * and reindexes it, so it inherits from its content type and is indexed that way.
     */
    private static void dropOwnRows(final Contentlet favorite) throws DotDataException {

        new DotConnect().executeUpdate("delete from permission where inode_id = ?", favorite.getPermissionId());
        APILocator.getPermissionAPI().resetPermissionReferences(favorite);
        CacheLocator.getPermissionCache().clearCache();
        favorite.setIndexPolicy(IndexPolicy.WAIT_FOR);
        APILocator.getContentletAPI().refresh(favorite);
    }

    /**
     * Describes the outcome of a read, for a failure message: the exception it ended with, or the
     * version it returned, the host that version names and where its permissions come from.
     */
    private static String describeRead(final Try<Contentlet> read) throws DotDataException {

        return read.isFailure() ? "refused with " + read.getCause()
                : "read " + read.get().getInode() + " on host " + read.get().getHost() + ", "
                        + describePermissions(read.get(), "favorite");
    }

    /**
     * Describes what decides whether a content search finds a favorite for a user: its own
     * permission rows, the references it has, the permissions cached for it, the rows queued for
     * its identifier in the reindex queue, and how many rows the queue holds in all.
     */
    private static String describeIndexWindow(final Contentlet favorite) throws DotDataException {

        return describePermissions(favorite, "favorite")
                + ", queued rows for it=" + new DotConnect().setSQL("select inode_to_index, priority, dist_action,"
                        + " time_entered from dist_reindex_journal where ident_to_index = ?")
                        .addParam(favorite.getIdentifier()).loadObjectResults()
                + ", queue size=" + new DotConnect().setSQL("select count(*) as total from dist_reindex_journal")
                        .getInt("total");
    }

    /**
     * Describes where a favorite's permissions come from, for a failure message: the favorite, the
     * permissions it resolves to, its own rows and its permission reference in the database.
     */
    private static String describePermissions(final Contentlet favorite, final String label)
            throws DotDataException {

        final PermissionAPI permissionAPI = APILocator.getPermissionAPI();
        return label + " " + favorite.getIdentifier()
                + ", resolved=" + permissionAPI.getPermissions(favorite)
                + ", own rows=" + new DotConnect().setSQL("select roleid, permission, permission_type from permission"
                        + " where inode_id = ?").addParam(favorite.getPermissionId()).loadObjectResults()
                + ", reference=" + new DotConnect().setSQL("select reference_id, permission_type from"
                        + " permission_reference where asset_id = ?").addParam(favorite.getPermissionId())
                        .loadObjectResults()
                + ", parent=" + Try.of(() -> favorite.getParentPermissionable().getPermissionId()).getOrNull();
    }

    /**
     * Publishes a new favorite page through {@link WorkflowResource#fireActionDefaultSinglePart}
     * with an API token for the given user and the fields the Favorite Page dialog sends, without
     * a permission list, and returns the saved contentlet.
     */
    private static Contentlet saveFavoriteAs(final User user) throws Exception {

        return fireFavoriteAction(user, SystemAction.PUBLISH, null, Map.of(
                "contentType", ContentTypeInitializer.FAVORITE_PAGE_VAR_NAME,
                "title", "favorite",
                "url", "/favorite-" + System.nanoTime() + "?language_id=1",
                "order", 1));
    }

    /**
     * Fires a default workflow action on a favorite page through
     * {@link WorkflowResource#fireActionDefaultSinglePart} with an API token for the given user, as
     * the Favorite Page dialog does: the inode, when given, as a query parameter and the fields
     * without a permission list. Asserts the call succeeds and returns the contentlet it saved as
     * found again, or {@code null} when it saved none, as after a DESTROY.
     */
    @SuppressWarnings("unchecked")
    private static Contentlet fireFavoriteAction(final User user, final SystemAction action, final String inode,
            final Map<String, Object> fields) throws Exception {

        final MockHeaderRequest request = new MockHeaderRequest(new MockSessionRequest(
                new MockAttributeRequest(new MockHttpRequestIntegrationTest("localhost", "/").request())
                        .request()).request());
        request.setHeader("Authorization", TOKEN_UTILS.bearerHeader(user));
        final HttpServletRequest previousRequest = HttpServletRequestThreadLocal.INSTANCE.getRequest();
        HttpServletRequestThreadLocal.INSTANCE.setRequest(request);
        try {

            final FireActionForm form = new FireActionForm(new FireActionForm.Builder().contentlet(fields));
            final Response response = new WorkflowResource().fireActionDefaultSinglePart(request,
                    new EmptyHttpResponse(), inode, null, "WAIT_FOR",
                    String.valueOf(APILocator.getLanguageAPI().getDefaultLanguage().getId()),
                    "DEFAULT", action, form);
            Assert.assertEquals(action + " must succeed", Response.Status.OK.getStatusCode(), response.getStatus());
            if (SystemAction.DESTROY == action) {
                return null;
            }
            final Map<String, Object> saved =
                    (Map<String, Object>) ((ResponseEntityView<?>) response.getEntity()).getEntity();
            return APILocator.getContentletAPI().find(String.valueOf(saved.get("inode")),
                    APILocator.systemUser(), false);
        } finally {

            HttpServletRequestThreadLocal.INSTANCE.setRequest(previousRequest);
        }
    }

    private static void checkPermissionsOnContentlet(final ContentType contentType) throws DotDataException {
        final Role backendRole = APILocator.getRoleAPI().loadCMSOwnerRole();
        final List<Permission> permissions = APILocator.getPermissionAPI().getPermissions(contentType);
        Assert.assertTrue(permissions.stream().anyMatch(p->p.getPermission()==PermissionAPI.PERMISSION_USE && p.getRoleId().equals(backendRole.getId())));
        Assert.assertTrue(permissions.stream().anyMatch(p->p.getPermission()==PermissionAPI.PERMISSION_EDIT  && p.getRoleId().equals(backendRole.getId())));
        Assert.assertTrue(permissions.stream().anyMatch(p->p.getPermission()==PermissionAPI.PERMISSION_PUBLISH  && p.getRoleId().equals(backendRole.getId())));
        Assert.assertTrue(permissions.stream().anyMatch(p->p.getPermission()==PermissionAPI.PERMISSION_EDIT_PERMISSIONS && p.getRoleId().equals(backendRole.getId())));
    }
}
