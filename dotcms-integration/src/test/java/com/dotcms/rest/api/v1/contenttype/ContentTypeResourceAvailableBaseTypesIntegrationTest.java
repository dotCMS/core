package com.dotcms.rest.api.v1.contenttype;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import com.dotcms.contenttype.model.type.BaseContentType;
import com.dotcms.contenttype.model.type.ContentType;
import com.dotcms.datagen.ContentTypeDataGen;
import com.dotcms.datagen.TestUserUtils;
import com.dotcms.datagen.UserDataGen;
import com.dotcms.mock.request.MockAttributeRequest;
import com.dotcms.mock.request.MockHttpRequestIntegrationTest;
import com.dotcms.mock.request.MockSessionRequest;
import com.dotcms.rest.EmptyHttpResponse;
import com.dotcms.rest.exception.SecurityException;
import com.dotcms.util.IntegrationTestInitService;
import com.dotmarketing.beans.Permission;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.PermissionAPI;
import com.dotmarketing.business.Permissionable;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.WebKeys;
import com.liferay.portal.model.User;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import javax.servlet.http.HttpServletRequest;
import javax.ws.rs.core.Response;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

/**
 * Integration tests for {@code GET /api/v1/contenttype/basetypes/_available} (#38089): the base
 * types that have at least one non-system content type the current user can read. Content Drive's
 * New menu offers only these, so a user never opens a picker with nothing in it.
 *
 * <p>The permission cases ask {@link ContentTypeHelper#getAvailableBaseTypes(User)} for a user with
 * no roles at all, so the only content types they can read are the ones a test grants. A back-end
 * user would also read whatever the starter data grants that role, and the exact answer would then
 * depend on the starter.
 */
public class ContentTypeResourceAvailableBaseTypesIntegrationTest {

    private static ContentTypeResource resource;
    private static ContentTypeHelper helper;

    /** Every content type a test creates, removed once the class has run. */
    private static final List<ContentType> created = new ArrayList<>();

    /** Every user a test creates, removed once the class has run. */
    private static final List<User> users = new ArrayList<>();

    @BeforeClass
    public static void prepare() throws Exception {
        IntegrationTestInitService.getInstance().init();
        resource = new ContentTypeResource();
        helper = ContentTypeHelper.getInstance();
    }

    /**
     * Removes the content types and users the tests created, so none of them stays in the shared
     * database. Each removal is attempted on its own: one failure does not skip the rest.
     */
    @AfterClass
    public static void cleanUp() {
        for (final ContentType type : created) {
            try {
                ContentTypeDataGen.remove(type);
            } catch (final Exception e) {
                Logger.error(ContentTypeResourceAvailableBaseTypesIntegrationTest.class,
                        "Unable to remove content type " + type.variable(), e);
            }
        }
        users.forEach(UserDataGen::removeReplacingWithAdmin);
    }

    /**
     * Given scenario: a user with no roles may read one new Content type and one new Page type.
     * Expected result: exactly Content and Page, in the order the server lists base types.
     */
    @Test
    public void test_lists_only_the_base_types_of_types_the_user_can_read() throws Exception {
        final ContentType content = persist(BaseContentType.CONTENT, false);
        final ContentType page = persist(BaseContentType.HTMLPAGE, false);
        final User user = persistUser();
        addPermission(content, user, PermissionAPI.PERMISSION_READ);
        addPermission(page, user, PermissionAPI.PERMISSION_READ);

        assertEquals(List.of(BaseContentType.CONTENT.name(), BaseContentType.HTMLPAGE.name()),
                helper.getAvailableBaseTypes(user));
    }

    /**
     * Given scenario: a user with no roles and no permission on any content type.
     * Expected result: an empty list.
     */
    @Test
    public void test_empty_when_the_user_can_read_no_content_type() throws Exception {
        persist(BaseContentType.WIDGET, false);
        final User user = persistUser();

        assertEquals(List.of(), helper.getAvailableBaseTypes(user));
    }

    /**
     * Given scenario: a user with no roles may read only a system content type.
     * Expected result: an empty list; system types are never offered for creation.
     */
    @Test
    public void test_system_types_do_not_count() throws Exception {
        final ContentType system = persist(BaseContentType.KEY_VALUE, true);
        final User user = persistUser();
        addPermission(system, user, PermissionAPI.PERMISSION_READ);

        assertEquals(List.of(), helper.getAvailableBaseTypes(user));
    }

    /**
     * Given scenario: an admin asks the endpoint, with a non-system Widget type in the system.
     * Expected result: Content and Widget are listed; every name is one the server offers, in the
     * order it lists them.
     */
    @Test
    public void test_admin_gets_every_offered_base_type_with_a_type() throws Exception {
        persist(BaseContentType.WIDGET, false);

        final List<String> available = resource.getAvailableBaseTypes(adminRequest(),
                new EmptyHttpResponse()).getEntity();

        assertTrue(available.contains(BaseContentType.CONTENT.name()));
        assertTrue(available.contains(BaseContentType.WIDGET.name()));
        final List<String> offered = new ArrayList<>(
                helper.getBaseContentTypeNames(Locale.getDefault()).keySet());
        assertTrue("Only offered base types: " + available, offered.containsAll(available));
        final List<String> inOfferedOrder = new ArrayList<>(offered);
        inOfferedOrder.retainAll(available);
        assertEquals(inOfferedOrder, available);
    }

    /**
     * Given scenario: the endpoint is called with no signed-in user.
     * Expected result: it is refused as unauthorized.
     */
    @Test
    public void test_rejects_an_anonymous_request() {
        final HttpServletRequest anonymous = new MockAttributeRequest(
                new MockHttpRequestIntegrationTest("localhost", "/").request()).request();

        final SecurityException exception = assertThrows(SecurityException.class,
                () -> resource.getAvailableBaseTypes(anonymous, new EmptyHttpResponse()));
        assertEquals(Response.Status.UNAUTHORIZED.getStatusCode(),
                exception.getResponse().getStatus());
    }

    /**
     * Creates a user with no roles and records it for removal once the class has run.
     *
     * @return the persisted user
     */
    private static User persistUser() {
        final User user = new UserDataGen().nextPersisted();
        users.add(user);
        return user;
    }

    /**
     * Creates a content type of the given base type, remembered for removal after the class.
     */
    private static ContentType persist(final BaseContentType baseType, final boolean system) {
        final ContentType type = new ContentTypeDataGen()
                .baseContentType(baseType)
                .system(system)
                .name("AvailableBaseTypes" + baseType.name() + System.nanoTime())
                .nextPersisted();
        created.add(type);
        return type;
    }

    /**
     * A request signed in as the admin user through the session, the way a logged-in back-end user
     * is.
     *
     * @return a request whose session holds the admin {@link User}
     */
    private static HttpServletRequest adminRequest() throws DotDataException {
        final User admin = TestUserUtils.getAdminUser();
        final HttpServletRequest request = new MockSessionRequest(
                new MockAttributeRequest(
                        new MockHttpRequestIntegrationTest("localhost", "/").request()
                ).request()
        ).request();
        request.setAttribute(WebKeys.CMS_USER, admin);
        request.getSession().setAttribute(WebKeys.CMS_USER, admin);
        request.setAttribute(com.liferay.portal.util.WebKeys.USER_ID, admin.getUserId());
        return request;
    }

    /**
     * Grants a user's individual role the given permissions on a permissionable.
     */
    private static void addPermission(final Permissionable permissionable, final User user,
            final int... permissions) throws Exception {
        int bits = 0;
        for (final int permission : permissions) {
            bits |= permission;
        }
        final Permission permission = new Permission(PermissionAPI.INDIVIDUAL_PERMISSION_TYPE,
                permissionable.getPermissionId(),
                APILocator.getRoleAPI().loadRoleByKey(user.getUserId()).getId(), bits, true);
        APILocator.getPermissionAPI().save(permission, permissionable, APILocator.systemUser(),
                false);
    }
}
