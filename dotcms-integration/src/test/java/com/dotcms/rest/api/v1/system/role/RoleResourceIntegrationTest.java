package com.dotcms.rest.api.v1.system.role;

import com.dotcms.test.util.ApiTokenTestUtils;
import org.junit.ClassRule;

import com.dotmarketing.exception.DoesNotExistException;
import com.dotcms.datagen.LayoutDataGen;
import com.dotcms.datagen.RoleDataGen;
import com.dotcms.datagen.SiteDataGen;
import com.dotcms.datagen.TestUserUtils;
import com.dotcms.datagen.WorkflowActionDataGen;
import com.dotcms.datagen.WorkflowDataGen;
import com.dotcms.datagen.WorkflowStepDataGen;
import com.dotcms.mock.request.MockAttributeRequest;
import com.dotcms.mock.request.MockHeaderRequest;
import com.dotcms.mock.request.MockHttpRequestIntegrationTest;
import com.dotcms.mock.request.MockSessionRequest;
import com.dotcms.mock.response.MockHttpResponse;
import com.dotcms.rest.exception.BadRequestException;
import com.dotcms.rest.exception.ConflictException;
import com.dotcms.rest.exception.ForbiddenException;
import com.dotcms.rest.exception.mapper.DotConflictExceptionMapper;
import com.dotcms.util.IntegrationTestInitService;
import com.dotmarketing.beans.Host;
import com.dotmarketing.beans.Permission;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.CacheLocator;
import com.dotmarketing.business.Layout;
import com.dotmarketing.business.PermissionAPI;
import com.dotmarketing.business.Role;
import com.dotmarketing.business.RoleAPI;
import com.dotmarketing.db.DbConnectionFactory;
import com.dotmarketing.db.LocalTransaction;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.portlets.workflows.model.WorkflowAction;
import com.dotmarketing.portlets.workflows.model.WorkflowScheme;
import com.dotmarketing.portlets.workflows.model.WorkflowStep;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.UtilMethods;
import com.liferay.portal.ejb.UserTestUtil;
import com.liferay.portal.model.User;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.ws.rs.core.Response;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Integration tests for the {@link RoleResource} role-mutation endpoints introduced for the
 * Angular Roles &amp; Tools portlet migration (epic #36909).
 *
 * Covered here:
 * - PUT /api/v1/roles/{roleId} (update role + reparent) — issue #36936
 * - DELETE /api/v1/roles/{roleId} (delete role, cascading) — issue #36939
 * - POST /api/v1/roles/{roleId}/users/{userId} (grant user to role) — issue #36937
 * - DELETE /api/v1/roles/{roleId}/users (bulk remove members) — issue #36938
 *
 * These tests invoke the resource directly with mock authenticated requests, following the
 * pattern established by {@code PermissionResourceIntegrationTest}.
 *
 * @author hassandotcms
 */
public class RoleResourceIntegrationTest {

    @ClassRule
    public static final ApiTokenTestUtils TOKEN_UTILS = new ApiTokenTestUtils();

    private static RoleResource resource;
    private static RoleAPI roleAPI;
    private static Host testHost;
    private static User limitedUser;

    /*
     * What the tests below register here is removed in cleanup(). Older tests in this class
     * do not register what they create yet.
     */
    private static final List<Role> createdRoles = new ArrayList<>();
    private static final List<User> createdUsers = new ArrayList<>();
    private static final List<Layout> createdLayouts = new ArrayList<>();
    private static final List<Host> createdSites = new ArrayList<>();

    @BeforeClass
    public static void prepare() throws Exception {
        IntegrationTestInitService.getInstance().init();

        resource = new RoleResource();
        roleAPI = APILocator.getRoleAPI();
        testHost = new SiteDataGen().nextPersisted();

        // Backend user WITHOUT roles-portlet access and WITHOUT the CMS admin role,
        // for authorization tests
        limitedUser = UserTestUtil.getUser("limiteduser", false, true);
        final Role backendRole = roleAPI.loadBackEndUserRole();
        if (!roleAPI.doesUserHaveRole(limitedUser, backendRole)) {
            roleAPI.addRoleToUser(backendRole, limitedUser);
        }
    }

    /**
     * Removes the roles, users, tools and sites the tests registered. Roles go newest first so a
     * child is deleted before its parent; deleting a role also drops its user grants,
     * permissions and tool links. A deleted user's references go to the admin user, because
     * the system user has no user role to take them over.
     */
    @AfterClass
    public static void cleanup() {
        final List<Role> roles = new ArrayList<>(createdRoles);
        Collections.reverse(roles);
        roles.forEach(role -> RoleDataGen.remove(role, true));
        for (final User user : createdUsers) {
            try {
                APILocator.getUserAPI().delete(user, TestUserUtils.getAdminUser(),
                        APILocator.systemUser(), false);
            } catch (final Exception e) {
                Logger.warn(RoleResourceIntegrationTest.class, "Could not remove test user: " + e.getMessage());
            }
        }
        for (final Layout layout : createdLayouts) {
            try {
                APILocator.getLayoutAPI().removeLayout(layout);
            } catch (final Exception e) {
                Logger.warn(RoleResourceIntegrationTest.class, "Could not remove test tool: " + e.getMessage());
            }
        }
        for (final Host site : createdSites) {
            try {
                APILocator.getHostAPI().archive(site, APILocator.systemUser(), false);
                APILocator.getHostAPI().delete(site, APILocator.systemUser(), false);
            } catch (final Exception e) {
                Logger.warn(RoleResourceIntegrationTest.class, "Could not remove test site: " + e.getMessage());
            }
        }
    }

    private static Role trackRole(final Role role) {
        createdRoles.add(role);
        return role;
    }

    private static User trackUser(final User user) {
        createdUsers.add(user);
        return user;
    }

    /** Persists a new role and registers it for cleanup. */
    private static Role newRole() {
        return trackRole(new RoleDataGen().nextPersisted());
    }

    // ==================== Helpers ====================

    /**
     * Builds an admin request authenticated with a Bearer API token.
     *
     * @return the request
     */
    private static HttpServletRequest adminRequest() {
        final MockHeaderRequest request = new MockHeaderRequest(
                new MockSessionRequest(
                        new MockAttributeRequest(
                                new MockHttpRequestIntegrationTest(testHost.getHostname(), "/").request())
                                .request())
                        .request());

        request.setHeader("Authorization",
                TOKEN_UTILS.adminBearerHeader());
        return request;
    }

    private static HttpServletRequest requestFor(final User user) {
        final MockHeaderRequest request = new MockHeaderRequest(
                new MockSessionRequest(
                        new MockAttributeRequest(
                                new MockHttpRequestIntegrationTest(testHost.getHostname(), "/").request())
                                .request())
                        .request());

        request.getSession().setAttribute(com.liferay.portal.util.WebKeys.USER_ID, user.getUserId());
        request.getSession().setAttribute(com.liferay.portal.util.WebKeys.USER, user);
        return request;
    }

    private static HttpServletRequest anonymousRequest() {
        return new MockHeaderRequest(
                new MockSessionRequest(
                        new MockAttributeRequest(
                                new MockHttpRequestIntegrationTest(testHost.getHostname(), "/").request())
                                .request())
                        .request());
    }

    private static RoleForm.Builder formFrom(final Role role) {
        return new RoleForm.Builder()
                .roleName(role.getName())
                .roleKey(role.getRoleKey())
                .description(role.getDescription())
                .canEditUsers(role.isEditUsers())
                .canEditPermissions(role.isEditPermissions())
                .canEditLayouts(role.isEditLayouts());
    }

    private static String uniq() {
        return Long.toString(System.nanoTime());
    }

    // ==================== PUT /v1/roles/{roleId} — #36936 ====================

    /**
     * Method to test: {@link RoleResource#updateRole(HttpServletRequest, HttpServletResponse, String, RoleForm)}
     * Given Scenario: An admin updates every editable field of an existing role.
     * Expected Result: 200; the response carries the updated role map and the changes are persisted.
     */
    @Test
    public void testUpdateRole_success_updatesAllFields() throws Exception {
        final Role role = new RoleDataGen().nextPersisted();

        final String newName = "updated-name-" + uniq();
        final String newKey = "updated-key-" + uniq();
        final String newDescription = "updated description";

        final RoleForm form = new RoleForm.Builder()
                .roleName(newName)
                .roleKey(newKey)
                .description(newDescription)
                .canEditUsers(false)
                .canEditPermissions(false)
                .canEditLayouts(false)
                .build();

        final ResponseEntityRoleDetailView view = resource.updateRole(
                adminRequest(), new MockHttpResponse().response(), role.getId(), form);

        final RoleView entity = view.getEntity();
        assertNotNull(entity);
        assertEquals(newName, entity.getName());
        assertEquals(newKey, entity.getRoleKey());
        assertFalse(entity.isEditUsers());

        final Role reloaded = roleAPI.loadRoleById(role.getId());
        assertEquals(newName, reloaded.getName());
        assertEquals(newKey, reloaded.getRoleKey());
        assertEquals(newDescription, reloaded.getDescription());
        assertFalse(reloaded.isEditUsers());
        assertFalse(reloaded.isEditPermissions());
        assertFalse(reloaded.isEditLayouts());
    }

    /**
     * Given Scenario: A child role is reparented under a different role.
     * Expected Result: 200; the persisted role's parent is the new parent's id.
     */
    @Test
    public void testUpdateRole_reparent_toAnotherRole() throws Exception {
        final Role oldParent = new RoleDataGen().nextPersisted();
        final Role newParent = new RoleDataGen().nextPersisted();
        final Role child = new RoleDataGen().parent(oldParent.getId()).nextPersisted();

        final RoleForm form = formFrom(child).parentRoleId(newParent.getId()).build();

        final ResponseEntityRoleDetailView view = resource.updateRole(
                adminRequest(), new MockHttpResponse().response(), child.getId(), form);

        assertEquals(newParent.getId(), view.getEntity().getParent());
        assertEquals(newParent.getId(), roleAPI.loadRoleById(child.getId()).getParent());
    }

    /**
     * Given Scenario: A child role is updated with a null parentRoleId.
     * Expected Result: 200; the role becomes a root role (parent == own id), matching legacy
     * DWR behavior (RoleAjax#updateRole).
     */
    @Test
    public void testUpdateRole_reparent_toRoot_whenParentNull() throws Exception {
        final Role parent = new RoleDataGen().nextPersisted();
        final Role child = new RoleDataGen().parent(parent.getId()).nextPersisted();

        final RoleForm form = formFrom(child).parentRoleId(null).build();

        final ResponseEntityRoleDetailView view = resource.updateRole(
                adminRequest(), new MockHttpResponse().response(), child.getId(), form);

        assertEquals(child.getId(), view.getEntity().getParent());
        assertEquals(child.getId(), roleAPI.loadRoleById(child.getId()).getParent());
    }

    /**
     * Method to test: {@link RoleResource#updateRole(HttpServletRequest, HttpServletResponse, String, RoleForm)}
     * Given Scenario: A role with exactly one child is reparented under another role (#37303).
     * Expected Result: the response reports the child exactly once and childCount == 1 —
     * matching what a fresh load returns — instead of the 4x-duplicated list.
     */
    @Test
    public void testUpdateRole_reparent_responseChildrenNotDuplicated() throws Exception {
        final Role target = new RoleDataGen().nextPersisted();
        final Role parent = new RoleDataGen().nextPersisted();
        final Role child = new RoleDataGen().parent(parent.getId()).nextPersisted();

        final RoleForm form = formFrom(parent).parentRoleId(target.getId()).build();

        final ResponseEntityRoleDetailView view = resource.updateRole(
                adminRequest(), new MockHttpResponse().response(), parent.getId(), form);

        final RoleView entity = view.getEntity();
        assertNotNull(entity.getRoleChildren());
        assertEquals("PUT response must carry each child exactly once (#37303)",
                1, entity.getRoleChildren().size());
        assertEquals(child.getId(), entity.getRoleChildren().get(0).getId());
        assertEquals("childCount must equal the number of distinct children (#37303)",
                1, entity.getChildCount());

        final Role reloaded = roleAPI.loadRoleById(parent.getId());
        assertNotNull(reloaded.getRoleChildren());
        assertEquals("PUT response must match what a subsequent load reports (#37303)",
                1, reloaded.getRoleChildren().size());
    }

    /**
     * Method to test: {@link RoleResource#updateRole(HttpServletRequest, HttpServletResponse, String, RoleForm)}
     * Given Scenario: A plain field update (no reparent — the role is and stays a root role)
     * on a role with one child (#37303).
     * Expected Result: the response reports the child exactly once and childCount == 1.
     */
    @Test
    public void testUpdateRole_plainFieldUpdate_responseChildrenNotDuplicated() throws Exception {
        final Role parent = new RoleDataGen().nextPersisted();
        final Role child = new RoleDataGen().parent(parent.getId()).nextPersisted();

        // no parentRoleId in the form → the role remains a root role; only the description changes
        final RoleForm form = formFrom(parent).description("updated-" + uniq()).build();

        final ResponseEntityRoleDetailView view = resource.updateRole(
                adminRequest(), new MockHttpResponse().response(), parent.getId(), form);

        final RoleView entity = view.getEntity();
        assertEquals(parent.getId(), entity.getParent());
        assertNotNull(entity.getRoleChildren());
        assertEquals("plain update must carry each child exactly once (#37303)",
                1, entity.getRoleChildren().size());
        assertEquals(child.getId(), entity.getRoleChildren().get(0).getId());
        assertEquals(1, entity.getChildCount());
    }

    /**
     * Method to test: {@link RoleResource#updateRole(HttpServletRequest, HttpServletResponse, String, RoleForm)}
     * Given Scenario: A role with one child is moved to root (parentRoleId: null) (#37303).
     * Expected Result: the role becomes a root role and the response reports the child exactly
     * once with childCount == 1.
     */
    @Test
    public void testUpdateRole_moveToRoot_responseChildrenNotDuplicated() throws Exception {
        final Role oldParent = new RoleDataGen().nextPersisted();
        final Role role = new RoleDataGen().parent(oldParent.getId()).nextPersisted();
        final Role child = new RoleDataGen().parent(role.getId()).nextPersisted();

        final RoleForm form = formFrom(role).parentRoleId(null).build();

        final ResponseEntityRoleDetailView view = resource.updateRole(
                adminRequest(), new MockHttpResponse().response(), role.getId(), form);

        final RoleView entity = view.getEntity();
        assertEquals(role.getId(), entity.getParent());
        assertNotNull(entity.getRoleChildren());
        assertEquals("move-to-root must carry each child exactly once (#37303)",
                1, entity.getRoleChildren().size());
        assertEquals(child.getId(), entity.getRoleChildren().get(0).getId());
        assertEquals(1, entity.getChildCount());
    }

    /**
     * Given Scenario: A parent role is reparented under its own descendant (cycle).
     * Expected Result: 400 BadRequestException and the hierarchy is unchanged. This guard is
     * net-new vs legacy (the Dojo tree simply never offered the bad drop target).
     */
    @Test
    public void testUpdateRole_reparent_cycle_badRequest() throws Exception {
        final Role parent = new RoleDataGen().nextPersisted();
        final Role child = new RoleDataGen().parent(parent.getId()).nextPersisted();
        // pre-warm the role cache OUTSIDE the update's transaction — models production, where
        // the edited role is already cached; entries created inside the failing transaction
        // are rollback-evicted (CommitListenerCacheWrapper.put) and would mask the poisoning
        roleAPI.loadRoleById(parent.getId());

        final String originalParentOfParent = parent.getParent();
        final String originalName = parent.getName();
        final String originalKey = parent.getRoleKey();
        final String originalDescription = parent.getDescription();

        // the form also renames, so the post-rejection assertions can detect any partial mutation
        final RoleForm form = formFrom(parent)
                .roleName("cycle-rename-" + uniq())
                .parentRoleId(child.getId())
                .build();

        try {
            resource.updateRole(adminRequest(), new MockHttpResponse().response(), parent.getId(), form);
            fail("Should have thrown BadRequestException for a hierarchy cycle");
        } catch (final BadRequestException e) {
            // expected
        }

        final Role reloaded = roleAPI.loadRoleById(parent.getId());
        assertEquals(originalName, reloaded.getName());
        assertEquals(originalKey, reloaded.getRoleKey());
        assertEquals(originalDescription, reloaded.getDescription());
        assertEquals(originalParentOfParent, reloaded.getParent());
        assertEquals(parent.getId(), roleAPI.loadRoleById(child.getId()).getParent());
    }

    /**
     * Given Scenario: A role is reparented under itself.
     * Expected Result: 400 BadRequestException.
     */
    @Test(expected = BadRequestException.class)
    public void testUpdateRole_reparent_toSelf_badRequest() throws Exception {
        final Role role = new RoleDataGen().nextPersisted();

        final RoleForm form = formFrom(role).parentRoleId(role.getId()).build();

        resource.updateRole(adminRequest(), new MockHttpResponse().response(), role.getId(), form);
    }

    /**
     * Given Scenario: An admin attempts to update a system role.
     * Expected Result: DotSecurityException (403). Legacy RoleAPIImpl.save blocks locked/system
     * roles; the endpoint surfaces it as a clean 403 instead of a 500.
     */
    @Test(expected = DotSecurityException.class)
    public void testUpdateRole_systemRole_forbidden() throws Exception {
        // a user's individual role is flagged system=true on creation (RoleFactoryImpl#addUserRole)
        final Role systemRole = roleAPI.getUserRole(limitedUser);
        assertTrue(systemRole.isSystem());

        final RoleForm form = formFrom(systemRole).roleName("renamed-" + uniq()).build();

        resource.updateRole(adminRequest(), new MockHttpResponse().response(), systemRole.getId(), form);
    }

    /**
     * Given Scenario: An admin attempts to update a locked role.
     * Expected Result: DotSecurityException (403).
     */
    @Test(expected = DotSecurityException.class)
    public void testUpdateRole_lockedRole_forbidden() throws Exception {
        final Role role = new RoleDataGen().nextPersisted();
        roleAPI.lock(role);

        try {
            final RoleForm form = formFrom(role).roleName("renamed-" + uniq()).build();
            resource.updateRole(adminRequest(), new MockHttpResponse().response(), role.getId(), form);
        } finally {
            roleAPI.unLock(role);
        }
    }

    /**
     * Given Scenario: A role is updated to use another role's roleKey.
     * Expected Result: 409 ConflictException (DuplicateRoleKeyException from RoleAPIImpl.save).
     */
    @Test
    public void testUpdateRole_duplicateKey_conflict() throws Exception {
        final Role roleA = new RoleDataGen().key("key-a-" + uniq()).nextPersisted();
        final Role roleB = new RoleDataGen().key("key-b-" + uniq()).nextPersisted();

        // pre-warm the role cache OUTSIDE the update's transaction — models production, where
        // the edited role is already cached; entries created inside the failing transaction
        // are rollback-evicted (CommitListenerCacheWrapper.put) and would mask the poisoning
        roleAPI.loadRoleById(roleB.getId());

        final String originalName = roleB.getName();
        final String originalKey = roleB.getRoleKey();
        final String originalDescription = roleB.getDescription();

        final RoleForm form = formFrom(roleB)
                .roleName("dup-key-rename-" + uniq())
                .roleKey(roleA.getRoleKey())
                .build();

        try {
            resource.updateRole(adminRequest(), new MockHttpResponse().response(), roleB.getId(), form);
            fail("Should have thrown ConflictException for a duplicate role key");
        } catch (final ConflictException e) {
            // expected
        }

        // a rejected update must leave no trace — not in the DB and not in the role cache
        final Role reloaded = roleAPI.loadRoleById(roleB.getId());
        assertEquals(originalName, reloaded.getName());
        assertEquals(originalKey, reloaded.getRoleKey());
        assertEquals(originalDescription, reloaded.getDescription());
    }

    /**
     * Given Scenario: Two sibling roles under the same parent; one is renamed to the other's name.
     * Expected Result: 409 ConflictException (DuplicateRoleException from RoleAPIImpl.save).
     */
    @Test
    public void testUpdateRole_duplicateNameUnderSameParent_conflict() throws Exception {
        final Role parent = new RoleDataGen().nextPersisted();
        final Role roleA = new RoleDataGen().parent(parent.getId()).nextPersisted();
        final Role roleB = new RoleDataGen().parent(parent.getId()).nextPersisted();

        // pre-warm the role cache OUTSIDE the update's transaction — models production, where
        // the edited role is already cached; entries created inside the failing transaction
        // are rollback-evicted (CommitListenerCacheWrapper.put) and would mask the poisoning
        roleAPI.loadRoleById(roleB.getId());

        final String originalName = roleB.getName();
        final String originalKey = roleB.getRoleKey();
        final String originalDescription = roleB.getDescription();

        final RoleForm form = formFrom(roleB)
                .roleName(roleA.getName())
                .parentRoleId(parent.getId())
                .build();

        try {
            resource.updateRole(adminRequest(), new MockHttpResponse().response(), roleB.getId(), form);
            fail("Should have thrown ConflictException for a duplicate role name");
        } catch (final ConflictException e) {
            // expected
        }

        final Role reloaded = roleAPI.loadRoleById(roleB.getId());
        assertEquals(originalName, reloaded.getName());
        assertEquals(originalKey, reloaded.getRoleKey());
        assertEquals(originalDescription, reloaded.getDescription());
    }

    /**
     * Given Scenario: A role is renamed to an invalid name (over the 100-char limit enforced by
     * RoleAPIImpl.save's RoleNameException).
     * Expected Result: 400 BadRequestException — a validation error, not a conflict.
     */
    @Test
    public void testUpdateRole_invalidName_badRequest() throws Exception {
        final Role role = new RoleDataGen().nextPersisted();

        final StringBuilder longName = new StringBuilder();
        for (int i = 0; i <= 100; i++) {
            longName.append('a');
        }
        // pre-warm the role cache OUTSIDE the update's transaction — models production, where
        // the edited role is already cached; entries created inside the failing transaction
        // are rollback-evicted (CommitListenerCacheWrapper.put) and would mask the poisoning
        roleAPI.loadRoleById(role.getId());

        final String originalName = role.getName();
        final String originalKey = role.getRoleKey();
        final String originalDescription = role.getDescription();

        final RoleForm form = formFrom(role).roleName(longName.toString()).build();

        try {
            resource.updateRole(adminRequest(), new MockHttpResponse().response(), role.getId(), form);
            fail("Should have thrown BadRequestException for an invalid role name");
        } catch (final BadRequestException e) {
            // expected
        }

        final Role reloaded = roleAPI.loadRoleById(role.getId());
        assertEquals(originalName, reloaded.getName());
        assertEquals(originalKey, reloaded.getRoleKey());
        assertEquals(originalDescription, reloaded.getDescription());
    }

    /**
     * Given Scenario: The roleId path parameter does not match any role.
     * Expected Result: 404 DoesNotExistException.
     */
    @Test(expected = DoesNotExistException.class)
    public void testUpdateRole_missingRole_notFound() throws Exception {
        final RoleForm form = new RoleForm.Builder().roleName("whatever-" + uniq()).build();

        resource.updateRole(adminRequest(), new MockHttpResponse().response(),
                UUID.randomUUID().toString(), form);
    }

    /**
     * Given Scenario: The parentRoleId in the form does not match any role.
     * Expected Result: 404 DoesNotExistException; the role is not modified.
     */
    @Test
    public void testUpdateRole_missingParent_notFound() throws Exception {
        final Role role = new RoleDataGen().nextPersisted();

        // pre-warm the role cache OUTSIDE the update's transaction — models production, where
        // the edited role is already cached; entries created inside the failing transaction
        // are rollback-evicted (CommitListenerCacheWrapper.put) and would mask the poisoning
        roleAPI.loadRoleById(role.getId());

        final String originalName = role.getName();
        final String originalKey = role.getRoleKey();
        final String originalDescription = role.getDescription();
        final String originalParent = role.getParent();

        final RoleForm form = formFrom(role)
                .roleName("missing-parent-rename-" + uniq())
                .parentRoleId(UUID.randomUUID().toString())
                .build();

        try {
            resource.updateRole(adminRequest(), new MockHttpResponse().response(), role.getId(), form);
            fail("Should have thrown DoesNotExistException for a missing parent role");
        } catch (final DoesNotExistException e) {
            // expected
        }

        final Role reloaded = roleAPI.loadRoleById(role.getId());
        assertEquals(originalName, reloaded.getName());
        assertEquals(originalKey, reloaded.getRoleKey());
        assertEquals(originalDescription, reloaded.getDescription());
        assertEquals(originalParent, reloaded.getParent());
    }

    /**
     * Given Scenario: A backend user without the roles portlet and without the CMS admin role
     * calls the endpoint.
     * Expected Result: rejected with a security exception (403); the role is not modified.
     */
    @Test
    public void testUpdateRole_nonAdmin_forbidden() throws Exception {
        final Role role = new RoleDataGen().nextPersisted();
        final String originalName = role.getName();

        final RoleForm form = formFrom(role).roleName("hacked-" + uniq()).build();

        try {
            resource.updateRole(requestFor(limitedUser),
                    new MockHttpResponse().response(), role.getId(), form);
            fail("Should have thrown a security exception");
        } catch (final DotSecurityException | com.dotcms.rest.exception.SecurityException e) {
            // expected: the InitBuilder portlet gate throws the REST SecurityException (→ 403),
            // the CMS-admin check throws DotSecurityException (→ 403)
        }

        assertEquals(originalName, roleAPI.loadRoleById(role.getId()).getName());
    }

    /**
     * Given Scenario: A backend user WITH access to the roles portlet but WITHOUT the CMS admin
     * role calls the endpoint. This exercises the CMS-admin gate specifically, as opposed to the
     * portlet gate covered by {@link #testUpdateRole_nonAdmin_forbidden()}.
     * Expected Result: rejected with a security exception (403); the role is not modified.
     */
    @Test
    public void testUpdateRole_rolesPortletUserWithoutAdmin_forbidden() throws Exception {
        final com.dotmarketing.business.Layout rolesLayout =
                new com.dotcms.datagen.LayoutDataGen().portletIds("roles").nextPersisted();
        final Role portletRole = new RoleDataGen().layout(rolesLayout).nextPersisted();
        final User portletUser = UserTestUtil.getUser("rolesportletuser" + uniq(), false, true);
        roleAPI.addRoleToUser(roleAPI.loadBackEndUserRole(), portletUser);
        roleAPI.addRoleToUser(portletRole, portletUser);

        final Role role = new RoleDataGen().nextPersisted();
        final String originalName = role.getName();
        final RoleForm form = formFrom(role).roleName("hacked-" + uniq()).build();

        try {
            resource.updateRole(requestFor(portletUser),
                    new MockHttpResponse().response(), role.getId(), form);
            fail("Should have thrown a security exception for a non-admin caller");
        } catch (final DotSecurityException | com.dotcms.rest.exception.SecurityException e) {
            // expected: the CMS-admin check
        }

        assertEquals(originalName, roleAPI.loadRoleById(role.getId()).getName());
    }

    /**
     * Given Scenario: PUT is a full replace — a minimal form (only the required roleName) is
     * sent for a role that has key, description, can-grant flags, and a parent.
     * Expected Result: every omitted field is overwritten: flags reset to false, roleKey and
     * description become null, and the role is reparented to root. This pins the documented
     * full-replace contract (clients must send the complete role representation) so any future
     * drift to merge/PATCH semantics is a deliberate, test-breaking change.
     */
    @Test
    public void testUpdateRole_fullReplace_omittedFieldsAreReset() throws Exception {
        final Role parent = new RoleDataGen().nextPersisted();
        final Role role = new RoleDataGen()
                .parent(parent.getId())
                .key("full-replace-key-" + uniq())
                .description("full replace description")
                .editUsers(true)
                .editPermissions(true)
                .editLayouts(true)
                .nextPersisted();

        final RoleForm minimalForm = new RoleForm.Builder()
                .roleName(role.getName())
                .build();

        resource.updateRole(adminRequest(), new MockHttpResponse().response(), role.getId(), minimalForm);

        final Role reloaded = roleAPI.loadRoleById(role.getId());
        assertFalse(reloaded.isEditUsers());
        assertFalse(reloaded.isEditPermissions());
        assertFalse(reloaded.isEditLayouts());
        // the persistence layer normalizes omitted (null) values to empty strings
        assertFalse(UtilMethods.isSet(reloaded.getRoleKey()));
        assertFalse(UtilMethods.isSet(reloaded.getDescription()));
        assertEquals(role.getId(), reloaded.getParent());
    }

    /**
     * Given Scenario: Regression guard — PR #36936 extracts the shared auth gate out of
     * {@link RoleResource#addNewRole}. Creating a role through POST must keep working unchanged.
     * Expected Result: 200; the role is persisted with the submitted fields.
     */
    @Test
    public void testAddNewRole_regression_createStillWorks() throws Exception {
        final String name = "created-role-" + uniq();

        final RoleForm form = new RoleForm.Builder()
                .roleName(name)
                .roleKey("created-key-" + uniq())
                .description("created by regression test")
                .canEditUsers(true)
                .canEditPermissions(true)
                .canEditLayouts(true)
                .build();

        final Response restResponse = resource.addNewRole(
                adminRequest(), new MockHttpResponse().response(), form);

        assertEquals(200, restResponse.getStatus());
        final Map<String, Object> entity =
                ((RoleResponseEntityView) restResponse.getEntity()).getEntity();
        assertNotNull(entity.get("id"));
        assertEquals(name, roleAPI.loadRoleById((String) entity.get("id")).getName());
    }

    // ==================== DELETE /v1/roles/{roleId} — #36939 ====================

    /**
     * Method to test: {@link RoleResource#deleteRole(HttpServletRequest, HttpServletResponse, String)}
     * Given Scenario: An admin deletes a leaf role with no users, permissions, layouts, children,
     * or workflow-action references.
     * Expected Result: 200 with {deleted: true, roleId, usersAffected: 0}; the role no longer exists.
     */
    @Test
    public void testDeleteRole_success_leafRole() throws Exception {
        final Role role = new RoleDataGen().nextPersisted();

        final ResponseEntityRoleDeletionView view = resource.deleteRole(
                adminRequest(), new MockHttpResponse().response(), role.getId());

        final RoleDeletionView entity = view.getEntity();
        assertNotNull(entity);
        assertTrue(entity.deleted());
        assertEquals(role.getId(), entity.roleId());
        assertEquals(0, entity.usersAffected());

        final Role reloaded = roleAPI.loadRoleById(role.getId());
        assertTrue(null == reloaded || !UtilMethods.isSet(reloaded.getId()));
    }

    /**
     * Given Scenario: The role being deleted is assigned to a user, grants a permission on a host,
     * and has a layout attached. This mirrors what legacy RoleAPIImpl.delete has always done: it
     * CASCADES — removes the role from every user, strips its permissions, detaches its layouts,
     * then deletes.
     * Expected Result: 200 (NOT 409 — deleting a role means revoking that access, legacy parity),
     * usersAffected reports the blast radius, and every dependent row is gone.
     *
     * ⚠️ This test intentionally pins the cascade. If it starts failing because the endpoint began
     * blocking on assigned users, that is removed functionality, not a fix — see #36939 decisions.
     */
    @Test
    public void testDeleteRole_withUsersAssigned_cascades() throws Exception {
        final Role role = new RoleDataGen().nextPersisted();

        final User member = UserTestUtil.getUser("cascadeuser" + uniq(), false, true);
        roleAPI.addRoleToUser(role, member);
        assertTrue(roleAPI.doesUserHaveRole(member, role));

        final PermissionAPI permissionAPI = APILocator.getPermissionAPI();
        permissionAPI.save(
                new Permission(testHost.getPermissionId(), role.getId(), PermissionAPI.PERMISSION_READ, true),
                testHost, APILocator.systemUser(), false);
        assertFalse(permissionAPI.getPermissionsByRole(role, false).isEmpty());

        final Layout layout = new LayoutDataGen().nextPersisted();
        roleAPI.addLayoutToRole(layout, role);
        assertFalse(APILocator.getLayoutAPI().loadLayoutsForRole(role).isEmpty());

        final ResponseEntityRoleDeletionView view = resource.deleteRole(
                adminRequest(), new MockHttpResponse().response(), role.getId());

        final RoleDeletionView entity = view.getEntity();
        assertTrue(entity.deleted());
        assertEquals(1, entity.usersAffected());

        final Role reloaded = roleAPI.loadRoleById(role.getId());
        assertTrue(null == reloaded || !UtilMethods.isSet(reloaded.getId()));
        assertFalse(roleAPI.doesUserHaveRole(member, role.getId()));
        assertTrue(permissionAPI.getPermissionsByRole(role, false).isEmpty());
        assertTrue(APILocator.getLayoutAPI().loadLayoutsForRole(role).isEmpty());
    }

    /**
     * Given Scenario: The role has a child role.
     * Expected Result: 409 ConflictException reporting the child count; neither role is modified.
     * Legacy parity: DWR RoleAjax#deleteRole silently returns false for roles with children —
     * the pre-flight surfaces the same block as a structured conflict.
     */
    @Test
    public void testDeleteRole_withChildren_conflict() throws Exception {
        final Role parent = new RoleDataGen().nextPersisted();
        final Role child = new RoleDataGen().parent(parent.getId()).nextPersisted();

        try {
            resource.deleteRole(adminRequest(), new MockHttpResponse().response(), parent.getId());
            fail("Should have thrown ConflictException for a role with children");
        } catch (final ConflictException e) {
            assertTrue("message should mention children: " + e.getMessage(),
                    e.getMessage().toLowerCase().contains("child"));
        }

        assertNotNull(roleAPI.loadRoleById(parent.getId()));
        assertEquals(parent.getId(), roleAPI.loadRoleById(child.getId()).getParent());
    }

    /**
     * Given Scenario: A workflow action's "Assign To" (nextAssign) references the role.
     * Expected Result: 409 ConflictException naming the workflow scheme and action; the role
     * still exists. This dependency is enforced by RoleAPIImpl#findDependentWorkflowActions, but
     * that check runs inside delete()'s catch(Exception) which re-wraps it into a generic
     * DotDataException — the endpoint must pre-check it to produce this structured 409.
     */
    @Test
    public void testDeleteRole_referencedByWorkflowAction_conflict() throws Exception {
        final Role role = new RoleDataGen().nextPersisted();

        final WorkflowScheme scheme = new WorkflowDataGen()
                .name("delete-role-scheme-" + uniq()).nextPersisted();
        final WorkflowStep step = new WorkflowStepDataGen(scheme.getId()).nextPersisted();
        final WorkflowAction action = new WorkflowActionDataGen(scheme.getId(), step.getId())
                .nextAssign(role.getId())
                .nextPersisted();

        try {
            resource.deleteRole(adminRequest(), new MockHttpResponse().response(), role.getId());
            fail("Should have thrown ConflictException for a role referenced by a workflow action");
        } catch (final ConflictException e) {
            assertTrue("message should name the scheme: " + e.getMessage(),
                    e.getMessage().contains(scheme.getName()));
            assertTrue("message should name the action: " + e.getMessage(),
                    e.getMessage().contains(action.getName()));
        }

        assertNotNull(roleAPI.loadRoleById(role.getId()));
    }

    /**
     * Given Scenario: An admin attempts to delete a system role (a user's individual role is
     * flagged system=true on creation).
     * Expected Result: DotSecurityException (403); the role still exists.
     */
    @Test
    public void testDeleteRole_systemRole_forbidden() throws Exception {
        final Role systemRole = roleAPI.getUserRole(limitedUser);
        assertTrue(systemRole.isSystem());

        try {
            resource.deleteRole(adminRequest(), new MockHttpResponse().response(), systemRole.getId());
            fail("Should have thrown DotSecurityException for a system role");
        } catch (final DotSecurityException e) {
            // expected
        }

        assertNotNull(roleAPI.loadRoleById(systemRole.getId()));
    }

    /**
     * Given Scenario: An admin attempts to delete a locked role.
     * Expected Result: DotSecurityException (403); the role still exists. Legacy
     * RoleAPIImpl.delete blocks locked roles with a DotStateException (~500); the pre-flight
     * surfaces it as a clean 403.
     */
    @Test
    public void testDeleteRole_lockedRole_forbidden() throws Exception {
        final Role role = new RoleDataGen().nextPersisted();
        roleAPI.lock(role);

        try {
            resource.deleteRole(adminRequest(), new MockHttpResponse().response(), role.getId());
            fail("Should have thrown DotSecurityException for a locked role");
        } catch (final DotSecurityException e) {
            // expected
        } finally {
            roleAPI.unLock(role);
        }

        assertNotNull(roleAPI.loadRoleById(role.getId()));
    }

    /**
     * Given Scenario: The roleId path parameter does not match any role.
     * Expected Result: 404 DoesNotExistException (resource-wide convention).
     */
    @Test(expected = DoesNotExistException.class)
    public void testDeleteRole_missingRole_notFound() throws Exception {
        resource.deleteRole(adminRequest(), new MockHttpResponse().response(),
                UUID.randomUUID().toString());
    }

    /**
     * Given Scenario: An anonymous caller (no session user, no Authorization header) calls the
     * endpoint.
     * Expected Result: rejected by the InitBuilder's rejectWhenNoUser gate (401); the role
     * still exists.
     */
    @Test
    public void testDeleteRole_anonymous_unauthorized() throws Exception {
        final Role role = new RoleDataGen().nextPersisted();

        try {
            resource.deleteRole(anonymousRequest(),
                    new MockHttpResponse().response(), role.getId());
            fail("Should have thrown a security exception for an anonymous caller");
        } catch (final com.dotcms.rest.exception.SecurityException e) {
            // expected: rejectWhenNoUser → 401
        }

        assertNotNull(roleAPI.loadRoleById(role.getId()));
    }

    /**
     * Given Scenario: A backend user without the roles portlet and without the CMS admin role
     * calls the endpoint.
     * Expected Result: rejected with a security exception (403); the role still exists.
     */
    @Test
    public void testDeleteRole_nonAdmin_forbidden() throws Exception {
        final Role role = new RoleDataGen().nextPersisted();

        try {
            resource.deleteRole(requestFor(limitedUser),
                    new MockHttpResponse().response(), role.getId());
            fail("Should have thrown a security exception");
        } catch (final DotSecurityException | com.dotcms.rest.exception.SecurityException e) {
            // expected: the InitBuilder portlet gate throws the REST SecurityException (→ 403),
            // the CMS-admin check throws DotSecurityException (→ 403)
        }

        assertNotNull(roleAPI.loadRoleById(role.getId()));
    }

    /**
     * Given Scenario: A backend user WITH access to the roles portlet but WITHOUT the CMS admin
     * role calls the endpoint — exercises the CMS-admin gate specifically.
     * Expected Result: rejected with a security exception (403); the role still exists.
     */
    @Test
    public void testDeleteRole_rolesPortletUserWithoutAdmin_forbidden() throws Exception {
        final Layout rolesLayout = new LayoutDataGen().portletIds("roles").nextPersisted();
        final Role portletRole = new RoleDataGen().layout(rolesLayout).nextPersisted();
        final User portletUser = UserTestUtil.getUser("rolesdeleteuser" + uniq(), false, true);
        roleAPI.addRoleToUser(roleAPI.loadBackEndUserRole(), portletUser);
        roleAPI.addRoleToUser(portletRole, portletUser);

        final Role role = new RoleDataGen().nextPersisted();

        try {
            resource.deleteRole(requestFor(portletUser),
                    new MockHttpResponse().response(), role.getId());
            fail("Should have thrown a security exception for a non-admin caller");
        } catch (final DotSecurityException | com.dotcms.rest.exception.SecurityException e) {
            // expected: the CMS-admin check
        }

        assertNotNull(roleAPI.loadRoleById(role.getId()));
    }

    // ==================== PUT /v1/roles/{roleId}/_lock and /_unlock ====================

    /**
     * Builds a backend user whose only tool is the given portlet, without the CMS admin role.
     */
    private static User backendUserWithOnlyPortlet(final String portletId) throws Exception {
        final Layout layout = new LayoutDataGen().portletIds(portletId).nextPersisted();
        createdLayouts.add(layout);
        final Role portletRole = trackRole(new RoleDataGen().layout(layout).nextPersisted());
        final User user = trackUser(UserTestUtil.getUser(portletId + "only" + uniq(), false, true));
        roleAPI.addRoleToUser(roleAPI.loadBackEndUserRole(), user);
        roleAPI.addRoleToUser(portletRole, user);
        return user;
    }

    /**
     * Method to test: {@link RoleResource#lockRole(HttpServletRequest, HttpServletResponse, String)}
     * and {@link RoleResource#unlockRole(HttpServletRequest, HttpServletResponse, String)}
     * Given Scenario: An admin locks an unlocked role, then unlocks it.
     * Expected Result: each call returns the role with the new state, and the state is stored.
     */
    @Test
    public void testLockAndUnlockRole_admin_changesLockedState() throws Exception {
        final Role role = newRole();
        assertFalse(role.isLocked());

        final ResponseEntityRoleDetailView locked = resource.lockRole(
                adminRequest(), new MockHttpResponse().response(), role.getId());
        assertTrue(locked.getEntity().isLocked());
        assertTrue(roleAPI.loadRoleById(role.getId()).isLocked());

        final ResponseEntityRoleDetailView unlocked = resource.unlockRole(
                adminRequest(), new MockHttpResponse().response(), role.getId());
        assertFalse(unlocked.getEntity().isLocked());
        assertFalse(roleAPI.loadRoleById(role.getId()).isLocked());
    }

    /**
     * Given Scenario: Backend users without the CMS admin role (one with only the Users tool, one
     * with only the Roles tool) and an anonymous caller try to lock and unlock roles.
     * Expected Result: every call is refused and the locked state does not change.
     */
    @Test
    public void testLockAndUnlockRole_nonAdmin_refused() throws Exception {
        final Role unlockedRole = newRole();
        final Role lockedRole = newRole();
        roleAPI.lock(lockedRole);

        try {
            final List<HttpServletRequest> callers = List.of(
                    requestFor(backendUserWithOnlyPortlet("users")),
                    requestFor(backendUserWithOnlyPortlet("roles")),
                    requestFor(limitedUser),
                    anonymousRequest());
            for (final HttpServletRequest caller : callers) {
                try {
                    resource.lockRole(caller, new MockHttpResponse().response(), unlockedRole.getId());
                    fail("lock should have been refused");
                } catch (final DotSecurityException | com.dotcms.rest.exception.SecurityException e) {
                    // expected
                }
                try {
                    resource.unlockRole(caller, new MockHttpResponse().response(), lockedRole.getId());
                    fail("unlock should have been refused");
                } catch (final DotSecurityException | com.dotcms.rest.exception.SecurityException e) {
                    // expected
                }
            }

            assertFalse(roleAPI.loadRoleById(unlockedRole.getId()).isLocked());
            assertTrue(roleAPI.loadRoleById(lockedRole.getId()).isLocked());
        } finally {
            roleAPI.unLock(lockedRole);
        }
    }

    /**
     * Given Scenario: An admin locks a role id that does not exist.
     * Expected Result: DoesNotExistException (404).
     */
    @Test(expected = DoesNotExistException.class)
    public void testLockRole_missingRole_notFound() throws Exception {
        resource.lockRole(adminRequest(), new MockHttpResponse().response(),
                "missing-role-" + UUID.randomUUID());
    }

    // ==================== role inheritance after a save ====================

    /**
     * Given Scenario: A user holds role P and has already had its roles resolved (and cached).
     * An admin moves an unrelated root role C under P.
     * Expected Result: the user holds C through P right away, without waiting for the cached
     * role list to expire.
     */
    @Test
    public void testUpdateRole_moveUnderHeldRole_userInheritsImmediately() throws Exception {
        final Role parent = newRole();
        final Role child = newRole();
        final User user = trackUser(UserTestUtil.getUser("inheritmove" + uniq(), false, true));
        roleAPI.addRoleToUser(parent, user);
        assertFalse(roleAPI.doesUserHaveRole(user, child));

        resource.updateRole(adminRequest(), new MockHttpResponse().response(), child.getId(),
                formFrom(child).parentRoleId(parent.getId()).build());

        assertTrue(roleAPI.doesUserHaveRole(user, roleAPI.loadRoleById(child.getId())));

        // and moving it back to root takes the inherited role away right away too
        resource.updateRole(adminRequest(), new MockHttpResponse().response(), child.getId(),
                formFrom(roleAPI.loadRoleById(child.getId())).parentRoleId(null).build());

        assertFalse(roleAPI.doesUserHaveRole(user, roleAPI.loadRoleById(child.getId())));
    }

    /**
     * Given Scenario: A user holds role P and reads a site through a permission granted to C, a
     * child of P; the permission decision is cached. An admin moves C to the root.
     * Expected Result: the user loses the permission right away; the cached decision is dropped.
     */
    @Test
    public void testUpdateRole_moveToRoot_dropsCachedPermissionDecisions() throws Exception {
        final int originalShortLivedSize = Config.getIntProperty("cache.permissionshortlived.size", 0);
        // the short-lived permission cache must be on for the cached decision to exist
        Config.setProperty("cache.permissionshortlived.size", 1000);
        CacheLocator.getPermissionCache().clearCache();
        try {
            final PermissionAPI permissionAPI = APILocator.getPermissionAPI();
            final User systemUser = APILocator.getUserAPI().getSystemUser();
            final Host site = new SiteDataGen().nextPersisted();
            createdSites.add(site);
            permissionAPI.permissionIndividually(site.getParentPermissionable(), site, systemUser);

            final Role parent = newRole();
            final Role child = trackRole(new RoleDataGen().parent(parent.getId()).nextPersisted());
            final User user = trackUser(UserTestUtil.getUser("inheritperm" + uniq(), false, true));
            roleAPI.addRoleToUser(parent, user);

            final Permission read = new Permission();
            read.setPermission(PermissionAPI.PERMISSION_READ);
            read.setRoleId(child.getId());
            read.setInode(site.getIdentifier());
            permissionAPI.save(read, site, systemUser, false);

            assertTrue(permissionAPI.doesUserHavePermission(site, PermissionAPI.PERMISSION_READ, user, false));

            resource.updateRole(adminRequest(), new MockHttpResponse().response(), child.getId(),
                    formFrom(roleAPI.loadRoleById(child.getId())).parentRoleId(null).build());

            assertFalse(permissionAPI.doesUserHavePermission(site, PermissionAPI.PERMISSION_READ, user, false));
        } finally {
            Config.setProperty("cache.permissionshortlived.size", originalShortLivedSize);
            CacheLocator.getPermissionCache().clearCache();
        }
    }

    /**
     * Given Scenario: A user holds role P and reads a site through a permission granted to C, a
     * child of P. An admin moves C to the root; before that transaction commits, another request
     * resolves the user's roles and the read permission from the committed (old) tree, caching
     * P with C still among its children, the user's role list and the permission decision.
     * Commit listeners run on a background thread, as they do by default outside tests.
     * Expected Result: as soon as the move returns, the user no longer holds C and cannot read
     * the site; what was cached from the old tree is dropped before the caller goes on.
     */
    @Test
    public void testUpdateRole_moveWhileOldTreeIsCached_newTreeReadRightAfterCommit() throws Exception {
        final int originalShortLivedSize = Config.getIntProperty("cache.permissionshortlived.size", 0);
        // production default: ordinary commit listeners, including the cache wrapper's repeated
        // removes, run on a background thread (the test config turns this off)
        final boolean originalAsyncListeners = Config.getBooleanProperty("ASYNC_COMMIT_LISTENERS", true);
        Config.setProperty("ASYNC_COMMIT_LISTENERS", true);
        Config.setProperty("cache.permissionshortlived.size", 1000);
        CacheLocator.getPermissionCache().clearCache();
        try {
            final PermissionAPI permissionAPI = APILocator.getPermissionAPI();
            final User systemUser = APILocator.getUserAPI().getSystemUser();
            final Host site = new SiteDataGen().nextPersisted();
            createdSites.add(site);
            permissionAPI.permissionIndividually(site.getParentPermissionable(), site, systemUser);

            final Role parent = newRole();
            final Role child = trackRole(new RoleDataGen().parent(parent.getId()).nextPersisted());
            final User user = trackUser(UserTestUtil.getUser("inheritrace" + uniq(), false, true));
            roleAPI.addRoleToUser(parent, user);

            final Permission read = new Permission();
            read.setPermission(PermissionAPI.PERMISSION_READ);
            read.setRoleId(child.getId());
            read.setInode(site.getIdentifier());
            permissionAPI.save(read, site, systemUser, false);
            assertTrue(roleAPI.doesUserHaveRole(user, child));

            final AtomicReference<Throwable> otherRequestFailure = new AtomicReference<>();
            LocalTransaction.wrapReturn(() -> {
                resource.updateRole(adminRequest(), new MockHttpResponse().response(), child.getId(),
                        formFrom(roleAPI.loadRoleById(child.getId())).parentRoleId(null).build());
                // another request, on its own connection, still sees the committed old tree
                final Thread otherRequest = new Thread(() -> {
                    try {
                        assertTrue(roleAPI.doesUserHaveRole(user, child));
                        assertTrue(permissionAPI.doesUserHavePermission(
                                site, PermissionAPI.PERMISSION_READ, user, false));
                    } catch (final Throwable e) {
                        otherRequestFailure.set(e);
                    } finally {
                        DbConnectionFactory.closeSilently();
                    }
                });
                otherRequest.start();
                otherRequest.join();
                return null;
            });
            if (otherRequestFailure.get() != null) {
                throw new AssertionError("the other request did not read the old tree",
                        otherRequestFailure.get());
            }

            assertFalse(roleAPI.doesUserHaveRole(user, roleAPI.loadRoleById(child.getId())));
            assertFalse(permissionAPI.doesUserHavePermission(site, PermissionAPI.PERMISSION_READ, user, false));
        } finally {
            Config.setProperty("ASYNC_COMMIT_LISTENERS", originalAsyncListeners);
            Config.setProperty("cache.permissionshortlived.size", originalShortLivedSize);
            CacheLocator.getPermissionCache().clearCache();
        }
    }

    /**
     * Given Scenario: A user holds role P and has already had its roles resolved (and cached).
     * An admin creates a new role under P.
     * Expected Result: the user holds the new role through P right away.
     */
    @Test
    public void testAddNewRole_underHeldRole_userInheritsImmediately() throws Exception {
        final Role parent = newRole();
        final User user = trackUser(UserTestUtil.getUser("inheritnew" + uniq(), false, true));
        roleAPI.addRoleToUser(parent, user);
        assertTrue(roleAPI.doesUserHaveRole(user, parent));

        final RoleForm form = new RoleForm.Builder()
                .roleName("inherited-role-" + uniq())
                .roleKey("inherited-key-" + uniq())
                .parentRoleId(parent.getId())
                .build();
        final Response restResponse = resource.addNewRole(
                adminRequest(), new MockHttpResponse().response(), form);
        final String newRoleId = (String) ((RoleResponseEntityView) restResponse.getEntity())
                .getEntity().get("id");
        trackRole(roleAPI.loadRoleById(newRoleId));

        assertTrue(roleAPI.doesUserHaveRole(user, roleAPI.loadRoleById(newRoleId)));
    }

    // ==================== create, update and delete: refused callers and duplicates ====================

    /**
     * Callers without the CMS admin role: a backend user with only the Users tool, one with only
     * the Roles tool, one with neither, and an anonymous caller.
     */
    private static List<HttpServletRequest> callersWithoutAdmin() throws Exception {
        return List.of(
                requestFor(backendUserWithOnlyPortlet("users")),
                requestFor(backendUserWithOnlyPortlet("roles")),
                requestFor(limitedUser),
                anonymousRequest());
    }

    /** Fails if a role with the key exists; a missing key loads as null or as an empty role. */
    private static void assertNoRoleWithKey(final String key) throws Exception {
        final Role found = roleAPI.loadRoleByKey(key);
        assertTrue("no role should have key " + key, found == null || !UtilMethods.isSet(found.getId()));
    }

    /**
     * Method to test: {@link RoleResource#addNewRole(HttpServletRequest, HttpServletResponse, RoleForm)}
     * Given Scenario: Each caller without the CMS admin role tries to create a role.
     * Expected Result: every call is refused and no role with the submitted key exists.
     */
    @Test
    public void testAddNewRole_callersWithoutAdmin_refused() throws Exception {
        for (final HttpServletRequest caller : callersWithoutAdmin()) {
            final String key = "refused-create-key-" + uniq();
            final RoleForm form = new RoleForm.Builder()
                    .roleName("refused-create-" + uniq())
                    .roleKey(key)
                    .build();
            try {
                resource.addNewRole(caller, new MockHttpResponse().response(), form);
                fail("create should have been refused");
            } catch (final DotSecurityException | com.dotcms.rest.exception.SecurityException e) {
                // expected
            }
            assertNoRoleWithKey(key);
        }
    }

    /**
     * Method to test: {@link RoleResource#updateRole(HttpServletRequest, HttpServletResponse, String, RoleForm)}
     * Given Scenario: Each caller without the CMS admin role tries to rename a role and move it
     * under another parent.
     * Expected Result: every call is refused; the role keeps its name and its parent.
     */
    @Test
    public void testUpdateRole_callersWithoutAdmin_refused() throws Exception {
        final Role role = newRole();
        final Role otherParent = newRole();
        final String originalName = role.getName();
        final String originalParent = roleAPI.loadRoleById(role.getId()).getParent();

        for (final HttpServletRequest caller : callersWithoutAdmin()) {
            final RoleForm form = formFrom(role)
                    .roleName("refused-update-" + uniq())
                    .parentRoleId(otherParent.getId())
                    .build();
            try {
                resource.updateRole(caller, new MockHttpResponse().response(), role.getId(), form);
                fail("update should have been refused");
            } catch (final DotSecurityException | com.dotcms.rest.exception.SecurityException e) {
                // expected
            }
            final Role reloaded = roleAPI.loadRoleById(role.getId());
            assertEquals(originalName, reloaded.getName());
            assertEquals(originalParent, reloaded.getParent());
        }
    }

    /**
     * Method to test: {@link RoleResource#deleteRole(HttpServletRequest, HttpServletResponse, String)}
     * Given Scenario: Each caller without the CMS admin role tries to delete a role.
     * Expected Result: every call is refused and the role still exists.
     */
    @Test
    public void testDeleteRole_callersWithoutAdmin_refused() throws Exception {
        final Role role = newRole();

        for (final HttpServletRequest caller : callersWithoutAdmin()) {
            try {
                resource.deleteRole(caller, new MockHttpResponse().response(), role.getId());
                fail("delete should have been refused");
            } catch (final DotSecurityException | com.dotcms.rest.exception.SecurityException e) {
                // expected
            }
            assertNotNull(roleAPI.loadRoleById(role.getId()));
        }
    }

    /**
     * Method to test: {@link RoleResource#addNewRole(HttpServletRequest, HttpServletResponse, RoleForm)}
     * Given Scenario: An admin creates a role with a key another role already uses.
     * Expected Result: 409 with the same message an update gives; the key still belongs to the
     * existing role.
     */
    @Test
    public void testAddNewRole_duplicateKey_conflict() throws Exception {
        final Role existing = trackRole(new RoleDataGen().key("taken-key-" + uniq()).nextPersisted());
        final RoleForm form = new RoleForm.Builder()
                .roleName("dup-key-create-" + uniq())
                .roleKey(existing.getRoleKey())
                .build();

        try {
            resource.addNewRole(adminRequest(), new MockHttpResponse().response(), form);
            fail("Should have thrown ConflictException for a duplicate role key");
        } catch (final ConflictException e) {
            assertEquals(409, new DotConflictExceptionMapper().toResponse(e).getStatus());
            assertEquals("A role with key '" + existing.getRoleKey() + "' already exists", e.getMessage());
        }
        assertEquals(existing.getId(), roleAPI.loadRoleByKey(existing.getRoleKey()).getId());
    }

    /**
     * Method to test: {@link RoleResource#addNewRole(HttpServletRequest, HttpServletResponse, RoleForm)}
     * Given Scenario: An admin creates a role under a parent that already has a child of that name.
     * Expected Result: 409 with the same message an update gives; no role with the new key exists.
     */
    @Test
    public void testAddNewRole_duplicateNameUnderSameParent_conflict() throws Exception {
        final Role parent = newRole();
        final Role existing = trackRole(new RoleDataGen().parent(parent.getId()).nextPersisted());
        final String key = "dup-name-create-key-" + uniq();
        final RoleForm form = new RoleForm.Builder()
                .roleName(existing.getName())
                .roleKey(key)
                .parentRoleId(parent.getId())
                .build();

        try {
            resource.addNewRole(adminRequest(), new MockHttpResponse().response(), form);
            fail("Should have thrown ConflictException for a duplicate role name");
        } catch (final ConflictException e) {
            assertEquals(409, new DotConflictExceptionMapper().toResponse(e).getStatus());
            assertEquals("A role named '" + existing.getName() + "' already exists under the same parent",
                    e.getMessage());
        }
        assertNoRoleWithKey(key);
    }

    // ==================== POST /v1/roles/{roleId}/users/{userId} — #36937 ====================

    private static boolean isDirectMember(final Role role, final User user) throws Exception {
        return roleAPI.findUsersForRole(role, false).stream()
                .anyMatch(u -> u.getUserId().equals(user.getUserId()));
    }

    /**
     * Method to test: {@link RoleResource#addUserToRole(HttpServletRequest, HttpServletResponse, String, String)}
     * Given Scenario: An admin grants a grantable role (editUsers=true) to a user who does not
     * hold it.
     * Expected Result: 200 with {granted: true, roleId, user: {userId, email, fullName}}; the
     * user becomes a DIRECT member of the role.
     */
    @Test
    public void testAddUserToRole_success_grantsDirectMembership() throws Exception {
        final Role role = new RoleDataGen().nextPersisted();
        final User target = UserTestUtil.getUser("grantuser" + uniq(), false, true);

        final ResponseEntityRoleUserGrantView view = resource.addUserToRole(
                adminRequest(), new MockHttpResponse().response(), role.getId(), target.getUserId());

        final RoleUserGrantView entity = view.getEntity();
        assertNotNull(entity);
        assertTrue(entity.granted());
        assertEquals(role.getId(), entity.roleId());
        assertEquals(target.getUserId(), entity.user().userId());
        assertEquals(target.getEmailAddress(), entity.user().email());
        assertEquals(target.getFullName(), entity.user().fullName());

        assertTrue("user must be a DIRECT member after grant", isDirectMember(role, target));
    }

    /**
     * Given Scenario: The same grant is issued twice (user is already a direct member).
     * Expected Result: 200 both times — the endpoint is idempotent (legacy
     * RoleAPIImpl.addRoleToUser silently no-ops when doesUserHaveRole is true). No duplicate
     * membership row is created.
     */
    @Test
    public void testAddUserToRole_alreadyDirectMember_idempotent() throws Exception {
        final Role role = new RoleDataGen().nextPersisted();
        final User target = UserTestUtil.getUser("regrantuser" + uniq(), false, true);

        resource.addUserToRole(
                adminRequest(), new MockHttpResponse().response(), role.getId(), target.getUserId());
        final ResponseEntityRoleUserGrantView view = resource.addUserToRole(
                adminRequest(), new MockHttpResponse().response(), role.getId(), target.getUserId());

        assertTrue(view.getEntity().granted());

        final long memberships = roleAPI.findUsersForRole(role, false).stream()
                .filter(u -> u.getUserId().equals(target.getUserId()))
                .count();
        assertEquals("grant must not create a duplicate membership row", 1, memberships);
    }

    /**
     * Given Scenario: The user holds a PARENT role, which makes every CHILD role an implicit
     * (inherited) role for that user — dotCMS role inheritance flows DOWN the tree
     * (RoleFactoryImpl#loadRolesForUser expands getRoleChildren()). An admin grants the CHILD
     * role to that user.
     * Expected Result: 200 — but NO direct membership is created, because legacy
     * addRoleToUser's doesUserHaveRole check counts inherited roles and silently no-ops.
     * This test PINS the quirk (documented in the OpenAPI description): the user will NOT
     * appear in the child role's direct-users list after this call.
     */
    @Test
    public void testAddUserToRole_inheritedMembership_noOpButOk() throws Exception {
        final Role parent = new RoleDataGen().nextPersisted();
        final Role child = new RoleDataGen().parent(parent.getId()).nextPersisted();
        final User target = UserTestUtil.getUser("inherituser" + uniq(), false, true);

        roleAPI.addRoleToUser(parent, target);
        assertTrue("precondition: the child role must be inherited via the parent",
                roleAPI.doesUserHaveRole(target, child));
        assertFalse("precondition: the child role must not be direct", isDirectMember(child, target));

        final ResponseEntityRoleUserGrantView view = resource.addUserToRole(
                adminRequest(), new MockHttpResponse().response(), child.getId(), target.getUserId());

        assertTrue(view.getEntity().granted());
        assertFalse("granting an inherited role must remain a no-op (legacy parity)",
                isDirectMember(child, target));
    }

    /**
     * Given Scenario: The user already holds the role, and the role's editUsers flag is later
     * turned off (membership frozen). The same grant is issued again.
     * Expected Result: 200 — legacy RoleAPIImpl.addRoleToUser checks doesUserHaveRole BEFORE
     * the editUsers gate, so a re-grant of an already-held role is a silent no-op regardless
     * of the flag. This pins the documented "retries are safe" idempotency for frozen roles.
     */
    @Test
    public void testAddUserToRole_alreadyHeldOnEditUsersFalseRole_idempotent() throws Exception {
        final Role role = new RoleDataGen().editUsers(true).nextPersisted();
        final User target = UserTestUtil.getUser("regrantfrozen" + uniq(), false, true);
        roleAPI.addRoleToUser(role, target);
        assertTrue(isDirectMember(role, target));

        role.setEditUsers(false);
        roleAPI.save(role);

        final ResponseEntityRoleUserGrantView view = resource.addUserToRole(
                adminRequest(), new MockHttpResponse().response(), role.getId(), target.getUserId());

        assertTrue(view.getEntity().granted());
        assertTrue("membership must be unchanged", isDirectMember(role, target));
    }

    /**
     * Given Scenario: The role has editUsers=false — the single gate legacy has on grants
     * (RoleAPIImpl.addRoleToUser throws DotStateException "Cannot alter users on this role").
     * Workflow/system roles are non-grantable precisely because this flag is false on them.
     * Expected Result: DotSecurityException (403); the user is not granted the role.
     */
    @Test
    public void testAddUserToRole_editUsersFalse_forbidden() throws Exception {
        final Role role = new RoleDataGen().editUsers(false).nextPersisted();
        final User target = UserTestUtil.getUser("nogrmuseruser" + uniq(), false, true);

        try {
            resource.addUserToRole(
                    adminRequest(), new MockHttpResponse().response(), role.getId(), target.getUserId());
            fail("Should have thrown DotSecurityException for an editUsers=false role");
        } catch (final DotSecurityException e) {
            // expected
        }

        assertFalse(roleAPI.doesUserHaveRole(target, role));
    }

    /**
     * Given Scenario: The roleId path parameter does not match any role.
     * Expected Result: 404 DoesNotExistException (resource-wide convention).
     */
    @Test(expected = DoesNotExistException.class)
    public void testAddUserToRole_missingRole_notFound() throws Exception {
        final User target = UserTestUtil.getUser("missingroleuser" + uniq(), false, true);

        resource.addUserToRole(adminRequest(), new MockHttpResponse().response(),
                UUID.randomUUID().toString(), target.getUserId());
    }

    /**
     * Given Scenario: The userId path parameter does not match any user.
     * Expected Result: 404 DoesNotExistException (NoSuchUserException mapped to the same
     * resource-wide convention).
     */
    @Test(expected = DoesNotExistException.class)
    public void testAddUserToRole_missingUser_notFound() throws Exception {
        final Role role = new RoleDataGen().nextPersisted();

        resource.addUserToRole(adminRequest(), new MockHttpResponse().response(),
                role.getId(), "no-such-user-" + uniq());
    }

    /**
     * Given Scenario: An anonymous caller (no session user, no Authorization header).
     * Expected Result: rejected by the InitBuilder's rejectWhenNoUser gate (401).
     */
    @Test
    public void testAddUserToRole_anonymous_unauthorized() throws Exception {
        final Role role = new RoleDataGen().nextPersisted();
        final User target = UserTestUtil.getUser("anongrantuser" + uniq(), false, true);

        try {
            resource.addUserToRole(anonymousRequest(),
                    new MockHttpResponse().response(), role.getId(), target.getUserId());
            fail("Should have thrown a security exception for an anonymous caller");
        } catch (final com.dotcms.rest.exception.SecurityException e) {
            // expected: rejectWhenNoUser → 401
        }

        assertFalse(roleAPI.doesUserHaveRole(target, role));
    }

    /**
     * Given Scenario: A backend user without the roles portlet and without the CMS admin role
     * calls the endpoint.
     * Expected Result: rejected with a security exception (403); no membership is created.
     */
    @Test
    public void testAddUserToRole_nonAdmin_forbidden() throws Exception {
        final Role role = new RoleDataGen().nextPersisted();
        final User target = UserTestUtil.getUser("nonadmingrant" + uniq(), false, true);

        try {
            resource.addUserToRole(requestFor(limitedUser),
                    new MockHttpResponse().response(), role.getId(), target.getUserId());
            fail("Should have thrown a security exception");
        } catch (final DotSecurityException | com.dotcms.rest.exception.SecurityException e) {
            // expected: the InitBuilder portlet gate throws the REST SecurityException (→ 403),
            // the CMS-admin check throws DotSecurityException (→ 403)
        }

        assertFalse(roleAPI.doesUserHaveRole(target, role));
    }

    /**
     * Given Scenario: A backend user WITH access to the roles portlet but WITHOUT the CMS admin
     * role calls the endpoint — exercises the CMS-admin gate specifically.
     * Expected Result: rejected with a security exception (403); no membership is created.
     */
    @Test
    public void testAddUserToRole_rolesPortletUserWithoutAdmin_forbidden() throws Exception {
        final Layout rolesLayout = new LayoutDataGen().portletIds("roles").nextPersisted();
        final Role portletRole = new RoleDataGen().layout(rolesLayout).nextPersisted();
        final User portletUser = UserTestUtil.getUser("rolesgrantuser" + uniq(), false, true);
        roleAPI.addRoleToUser(roleAPI.loadBackEndUserRole(), portletUser);
        roleAPI.addRoleToUser(portletRole, portletUser);

        final Role role = new RoleDataGen().nextPersisted();
        final User target = UserTestUtil.getUser("portletgrant" + uniq(), false, true);

        try {
            resource.addUserToRole(requestFor(portletUser),
                    new MockHttpResponse().response(), role.getId(), target.getUserId());
            fail("Should have thrown a security exception for a non-admin caller");
        } catch (final DotSecurityException | com.dotcms.rest.exception.SecurityException e) {
            // expected: the CMS-admin check
        }

        assertFalse(roleAPI.doesUserHaveRole(target, role));
    }

    // ==================== DELETE /v1/roles/{roleId}/users — #36938 ====================

    /**
     * Method to test: {@link RoleResource#removeUsersFromRole(HttpServletRequest, HttpServletResponse, String, RoleUsersForm)}
     * Given Scenario: An admin removes a single direct member from a role.
     * Expected Result: 200 with removedUserIds=[userId], skipped empty; the membership row
     * is gone.
     */
    @Test
    public void testRemoveUsersFromRole_singleUser_removed() throws Exception {
        final Role role = new RoleDataGen().nextPersisted();
        final User member = UserTestUtil.getUser("removeuser" + uniq(), false, true);
        roleAPI.addRoleToUser(role, member);
        assertTrue(isDirectMember(role, member));

        final ResponseEntityRoleUsersRemovalView view = resource.removeUsersFromRole(
                adminRequest(), new MockHttpResponse().response(), role.getId(),
                new RoleUsersForm(Set.of(member.getUserId())));

        final RoleUsersRemovalView entity = view.getEntity();
        assertNotNull(entity);
        assertEquals(List.of(member.getUserId()), entity.removedUserIds());
        assertTrue(entity.skipped().isEmpty());

        assertFalse("membership row must be gone", isDirectMember(role, member));
        assertFalse(roleAPI.doesUserHaveRole(member, role));
    }

    /**
     * Given Scenario: An admin bulk-removes three direct members in one call (bulk is legacy
     * functionality — DWR RoleAjax#removeUsersFromRole takes an array).
     * Expected Result: 200; all three userIds in removedUserIds, all three memberships gone.
     */
    @Test
    public void testRemoveUsersFromRole_bulk_allRemoved() throws Exception {
        final Role role = new RoleDataGen().nextPersisted();
        final User memberA = UserTestUtil.getUser("bulkusera" + uniq(), false, true);
        final User memberB = UserTestUtil.getUser("bulkuserb" + uniq(), false, true);
        final User memberC = UserTestUtil.getUser("bulkuserc" + uniq(), false, true);
        roleAPI.addRoleToUser(role, memberA);
        roleAPI.addRoleToUser(role, memberB);
        roleAPI.addRoleToUser(role, memberC);

        final ResponseEntityRoleUsersRemovalView view = resource.removeUsersFromRole(
                adminRequest(), new MockHttpResponse().response(), role.getId(),
                new RoleUsersForm(Set.of(
                        memberA.getUserId(), memberB.getUserId(), memberC.getUserId())));

        final RoleUsersRemovalView entity = view.getEntity();
        assertEquals(Set.of(memberA.getUserId(), memberB.getUserId(), memberC.getUserId()),
                Set.copyOf(entity.removedUserIds()));
        assertTrue(entity.skipped().isEmpty());
        assertTrue(roleAPI.findUsersForRole(role, false).isEmpty());
    }

    /**
     * Given Scenario: A mixed batch — one valid direct member, one nonexistent userId, and one
     * user whose membership is inherited-only (holds the PARENT role; the target role is a child).
     * Expected Result: 200 with PARTIAL SUCCESS — this is the pin for the batch contract:
     * removedUserIds contains only the valid member (who IS actually removed), skipped reports
     * the nonexistent id with reason "not_found" and the inherited-only user with reason
     * "inherited". The batch never fails as a whole (improvement over legacy DWR's fail-fast
     * mid-loop with partial effects — same outcomes, but reported).
     */
    @Test
    public void testRemoveUsersFromRole_mixedBatch_partialSuccess() throws Exception {
        final Role parent = new RoleDataGen().nextPersisted();
        final Role role = new RoleDataGen().parent(parent.getId()).nextPersisted();

        final User directMember = UserTestUtil.getUser("mixdirect" + uniq(), false, true);
        roleAPI.addRoleToUser(role, directMember);

        final User inheritedOnly = UserTestUtil.getUser("mixinherit" + uniq(), false, true);
        roleAPI.addRoleToUser(parent, inheritedOnly);
        assertTrue(roleAPI.doesUserHaveRole(inheritedOnly, role));
        assertFalse(isDirectMember(role, inheritedOnly));

        final String missingUserId = "no-such-user-" + uniq();

        final ResponseEntityRoleUsersRemovalView view = resource.removeUsersFromRole(
                adminRequest(), new MockHttpResponse().response(), role.getId(),
                new RoleUsersForm(Set.of(
                        directMember.getUserId(), missingUserId, inheritedOnly.getUserId())));

        final RoleUsersRemovalView entity = view.getEntity();
        assertEquals(List.of(directMember.getUserId()), entity.removedUserIds());

        final Map<String, String> skippedByUser = entity.skipped().stream()
                .collect(Collectors.toMap(SkippedUserView::userId, SkippedUserView::reason));
        assertEquals(2, skippedByUser.size());
        assertEquals("not_found", skippedByUser.get(missingUserId));
        assertEquals("inherited", skippedByUser.get(inheritedOnly.getUserId()));

        assertFalse("the valid member must actually be removed", isDirectMember(role, directMember));
        assertTrue("the inherited membership must be intact",
                roleAPI.doesUserHaveRole(inheritedOnly, role));
    }

    /**
     * Given Scenario: The only requested removal is for a user whose membership is
     * inherited-only. Legacy silently no-ops here (the raw DELETE matches 0 rows,
     * RoleFactoryImpl#removeRoleFromUser); this endpoint does the same thing but REPORTS it.
     * Expected Result: 200 with removedUserIds empty and the user skipped with reason
     * "inherited"; the inherited membership (via the parent role) is intact.
     */
    @Test
    public void testRemoveUsersFromRole_inheritedOnly_skippedAndIntact() throws Exception {
        final Role parent = new RoleDataGen().nextPersisted();
        final Role child = new RoleDataGen().parent(parent.getId()).nextPersisted();
        final User target = UserTestUtil.getUser("inheritonly" + uniq(), false, true);
        roleAPI.addRoleToUser(parent, target);
        assertTrue(roleAPI.doesUserHaveRole(target, child));

        final ResponseEntityRoleUsersRemovalView view = resource.removeUsersFromRole(
                adminRequest(), new MockHttpResponse().response(), child.getId(),
                new RoleUsersForm(Set.of(target.getUserId())));

        final RoleUsersRemovalView entity = view.getEntity();
        assertTrue(entity.removedUserIds().isEmpty());
        assertEquals(1, entity.skipped().size());
        assertEquals(target.getUserId(), entity.skipped().get(0).userId());
        assertEquals("inherited", entity.skipped().get(0).reason());

        assertTrue("inheritance must be intact", roleAPI.doesUserHaveRole(target, child));
        assertTrue("direct parent membership must be intact", isDirectMember(parent, target));
    }

    /**
     * Given Scenario: The request body carries an empty userIds set.
     * Expected Result: 400 BadRequestException.
     */
    @Test(expected = BadRequestException.class)
    public void testRemoveUsersFromRole_emptyUserIds_badRequest() throws Exception {
        final Role role = new RoleDataGen().nextPersisted();

        resource.removeUsersFromRole(adminRequest(), new MockHttpResponse().response(),
                role.getId(), new RoleUsersForm(Set.of()));
    }

    /**
     * Given Scenario: The request body contains a null element inside userIds (Jackson accepts
     * null elements in a JSON array bound to Set&lt;String&gt;).
     * Expected Result: 400 BadRequestException — NOT an NPE-shaped 500 mid-batch, which would
     * break the partial-success contract after earlier removals already committed.
     */
    @Test(expected = BadRequestException.class)
    public void testRemoveUsersFromRole_nullEntry_badRequest() throws Exception {
        final Role role = new RoleDataGen().nextPersisted();

        resource.removeUsersFromRole(adminRequest(), new MockHttpResponse().response(),
                role.getId(), new RoleUsersForm(new HashSet<>(Arrays.asList("some-id", null))));
    }

    /**
     * Given Scenario: The request body contains a blank (whitespace-only) userId entry.
     * Expected Result: 400 BadRequestException — a trivially-invalid input must be rejected up
     * front, not misreported as a per-user "error" (which is documented as a server failure).
     */
    @Test(expected = BadRequestException.class)
    public void testRemoveUsersFromRole_blankEntry_badRequest() throws Exception {
        final Role role = new RoleDataGen().nextPersisted();

        resource.removeUsersFromRole(adminRequest(), new MockHttpResponse().response(),
                role.getId(), new RoleUsersForm(Set.of("  ")));
    }

    /**
     * Given Scenario: The DELETE request carries no body at all (form is null).
     * Expected Result: 400 BadRequestException — not an NPE-shaped 500.
     */
    @Test(expected = BadRequestException.class)
    public void testRemoveUsersFromRole_missingBody_badRequest() throws Exception {
        final Role role = new RoleDataGen().nextPersisted();

        resource.removeUsersFromRole(adminRequest(), new MockHttpResponse().response(),
                role.getId(), null);
    }

    /**
     * Given Scenario: The roleId path parameter does not match any role.
     * Expected Result: 404 DoesNotExistException (resource-wide convention).
     */
    @Test(expected = DoesNotExistException.class)
    public void testRemoveUsersFromRole_missingRole_notFound() throws Exception {
        final User member = UserTestUtil.getUser("missingrolerm" + uniq(), false, true);

        resource.removeUsersFromRole(adminRequest(), new MockHttpResponse().response(),
                UUID.randomUUID().toString(), new RoleUsersForm(Set.of(member.getUserId())));
    }

    /**
     * Given Scenario: The role's editUsers flag is false — its memberships are system-managed
     * (a user's individual role, system roles). The legacy Roles portlet never allowed this
     * removal (it renders no selection checkboxes and hides the Remove button for such roles),
     * and the grant endpoint already rejects these roles with 403. See #37109.
     * Expected Result: DotSecurityException (403) for the whole request, mirroring the grant
     * endpoint; the membership is intact.
     */
    @Test
    public void testRemoveUsersFromRole_editUsersFalse_forbidden() throws Exception {
        final Role role = new RoleDataGen().editUsers(true).nextPersisted();
        final User member = UserTestUtil.getUser("frozenrm" + uniq(), false, true);
        roleAPI.addRoleToUser(role, member);
        assertTrue(isDirectMember(role, member));

        role.setEditUsers(false);
        roleAPI.save(role);

        try {
            resource.removeUsersFromRole(adminRequest(), new MockHttpResponse().response(),
                    role.getId(), new RoleUsersForm(Set.of(member.getUserId())));
            fail("Should have thrown DotSecurityException for an editUsers=false role");
        } catch (final DotSecurityException e) {
            // expected
        }

        assertTrue("membership must be intact", isDirectMember(role, member));
    }

    /**
     * Given Scenario: An anonymous caller (no session user, no Authorization header).
     * Expected Result: rejected by the InitBuilder's rejectWhenNoUser gate (401); the
     * membership is intact.
     */
    @Test
    public void testRemoveUsersFromRole_anonymous_unauthorized() throws Exception {
        final Role role = new RoleDataGen().nextPersisted();
        final User member = UserTestUtil.getUser("anonremove" + uniq(), false, true);
        roleAPI.addRoleToUser(role, member);

        try {
            resource.removeUsersFromRole(anonymousRequest(), new MockHttpResponse().response(),
                    role.getId(), new RoleUsersForm(Set.of(member.getUserId())));
            fail("Should have thrown a security exception for an anonymous caller");
        } catch (final com.dotcms.rest.exception.SecurityException e) {
            // expected: rejectWhenNoUser → 401
        }

        assertTrue(isDirectMember(role, member));
    }

    /**
     * Given Scenario: A backend user without the roles portlet and without the CMS admin role
     * calls the endpoint.
     * Expected Result: rejected with a security exception (403); the membership is intact.
     */
    @Test
    public void testRemoveUsersFromRole_nonAdmin_forbidden() throws Exception {
        final Role role = new RoleDataGen().nextPersisted();
        final User member = UserTestUtil.getUser("nonadminrm" + uniq(), false, true);
        roleAPI.addRoleToUser(role, member);

        try {
            resource.removeUsersFromRole(requestFor(limitedUser), new MockHttpResponse().response(),
                    role.getId(), new RoleUsersForm(Set.of(member.getUserId())));
            fail("Should have thrown a security exception");
        } catch (final DotSecurityException | com.dotcms.rest.exception.SecurityException e) {
            // expected: the InitBuilder portlet gate throws the REST SecurityException (→ 403),
            // the CMS-admin check throws DotSecurityException (→ 403)
        }

        assertTrue(isDirectMember(role, member));
    }

    /**
     * Given Scenario: A backend user WITH access to the roles portlet but WITHOUT the CMS admin
     * role calls the endpoint — exercises the CMS-admin gate specifically.
     * Expected Result: rejected with a security exception (403); the membership is intact.
     */
    @Test
    public void testRemoveUsersFromRole_rolesPortletUserWithoutAdmin_forbidden() throws Exception {
        final Layout rolesLayout = new LayoutDataGen().portletIds("roles").nextPersisted();
        final Role portletRole = new RoleDataGen().layout(rolesLayout).nextPersisted();
        final User portletUser = UserTestUtil.getUser("rolesrmuser" + uniq(), false, true);
        roleAPI.addRoleToUser(roleAPI.loadBackEndUserRole(), portletUser);
        roleAPI.addRoleToUser(portletRole, portletUser);

        final Role role = new RoleDataGen().nextPersisted();
        final User member = UserTestUtil.getUser("portletrm" + uniq(), false, true);
        roleAPI.addRoleToUser(role, member);

        try {
            resource.removeUsersFromRole(requestFor(portletUser), new MockHttpResponse().response(),
                    role.getId(), new RoleUsersForm(Set.of(member.getUserId())));
            fail("Should have thrown a security exception for a non-admin caller");
        } catch (final DotSecurityException | com.dotcms.rest.exception.SecurityException e) {
            // expected: the CMS-admin check
        }

        assertTrue(isDirectMember(role, member));
    }

    // ==================== GET /v1/roles/layouts ====================

    /**
     * Given Scenario: An anonymous caller (no session, no credentials) requests the layout
     * catalog. Before #37259 this endpoint had no authentication gate and answered 200 to anyone.
     * Expected Result: rejected by the InitBuilder gate with the REST SecurityException (401);
     * no layout data is returned.
     */
    @Test
    public void testGetAllLayouts_anonymous_unauthorized() throws Exception {
        try {
            resource.getAllLayouts(anonymousRequest(), new MockHttpResponse().response());
            fail("Anonymous caller should have been rejected");
        } catch (final com.dotcms.rest.exception.SecurityException e) {
            assertEquals(Response.Status.UNAUTHORIZED.getStatusCode(), e.getResponse().getStatus());
        }
    }

    /**
     * Given Scenario: An authenticated backend user WITHOUT access to the roles portlet and
     * WITHOUT the CMS admin role requests the layout catalog.
     * Expected Result: rejected by the portlet gate with the REST SecurityException, exactly as
     * every sibling endpoint on this resource behaves; no layout data is returned.
     */
    @Test
    public void testGetAllLayouts_backendUserWithoutRolesPortlet_rejected() throws Exception {
        try {
            resource.getAllLayouts(requestFor(limitedUser), new MockHttpResponse().response());
            fail("Backend user without the roles portlet should have been rejected");
        } catch (final com.dotcms.rest.exception.SecurityException e) {
            assertEquals(Response.Status.UNAUTHORIZED.getStatusCode(), e.getResponse().getStatus());
        }
    }

    /**
     * Given Scenario: A non-admin backend user WITH access to the roles portlet requests the
     * layout catalog — the Roles portlet (legacy and Angular) runs in this context.
     * Expected Result: 200; the payload keeps its shape — every layout in the system, each with a
     * {@code portletTitles} list parallel to its {@code portletIds} — and includes the layout
     * just created for this user.
     */
    @Test
    public void testGetAllLayouts_rolesPortletUser_ok() throws Exception {
        final Layout rolesLayout = new LayoutDataGen().portletIds("roles").nextPersisted();
        final Role portletRole = new RoleDataGen().layout(rolesLayout).nextPersisted();
        final User portletUser = UserTestUtil.getUser("layoutsportletuser" + uniq(), false, true);
        roleAPI.addRoleToUser(roleAPI.loadBackEndUserRole(), portletUser);
        roleAPI.addRoleToUser(portletRole, portletUser);

        final Response response = resource.getAllLayouts(requestFor(portletUser),
                new MockHttpResponse().response());

        assertEquals(Response.Status.OK.getStatusCode(), response.getStatus());
        final List<Map<String, Object>> layouts = layoutsFrom(response);
        assertFalse(layouts.isEmpty());
        assertEquals(APILocator.getLayoutAPI().findAllLayouts().size(), layouts.size());
        assertLayoutsShape(layouts);
        assertTrue("Freshly created layout must be in the catalog",
                layouts.stream().anyMatch(l -> rolesLayout.getId().equals(l.get("id"))));
    }

    /**
     * Given Scenario: The admin user (Basic auth, as the Postman DotFavoritePage collection does)
     * requests the layout catalog.
     * Expected Result: 200 with the unchanged payload shape — the existing consumers keep working.
     */
    @Test
    public void testGetAllLayouts_admin_ok() throws Exception {
        final Response response = resource.getAllLayouts(adminRequest(),
                new MockHttpResponse().response());

        assertEquals(Response.Status.OK.getStatusCode(), response.getStatus());
        final List<Map<String, Object>> layouts = layoutsFrom(response);
        assertFalse(layouts.isEmpty());
        assertEquals(APILocator.getLayoutAPI().findAllLayouts().size(), layouts.size());
        assertLayoutsShape(layouts);
    }

    private static List<Map<String, Object>> layoutsFrom(final Response response) {
        final LayoutMapResponseEntityView view = (LayoutMapResponseEntityView) response.getEntity();
        assertNotNull(view);
        return view.getEntity();
    }

    @SuppressWarnings("unchecked")
    private static void assertLayoutsShape(final List<Map<String, Object>> layouts) {
        for (final Map<String, Object> layout : layouts) {
            assertNotNull("id", layout.get("id"));
            assertNotNull("name", layout.get("name"));
            assertTrue("portletIds must be a list", layout.get("portletIds") instanceof List);
            assertTrue("portletTitles must be a list", layout.get("portletTitles") instanceof List);
            assertEquals("one title per portlet id",
                    ((List<String>) layout.get("portletIds")).size(),
                    ((List<String>) layout.get("portletTitles")).size());
        }
    }

    // ==================== Reading roles: GET /v1/roles, /{roleId}, /_search, /api/role/load* ====================

    /**
     * Given Scenario: A back-end user whose only tool is Content (no Roles or Users portlet, not
     * an administrator) reads roles through every role-reading endpoint, naming no asset.
     * Expected Result: each call is refused with 403.
     */
    @Test
    public void testReadRoles_userWithoutRolesOrUsersPortlet_refused() throws Exception {
        final User contentUser = backendUserWithOnlyPortlet("content");
        final Role role = newRole();
        final com.dotcms.rest.RoleResource legacyResource = new com.dotcms.rest.RoleResource();

        final List<Runnable> calls = List.of(
                () -> call(() -> resource.loadRootRoles(requestFor(contentUser),
                        new MockHttpResponse().response(), true, false, null)),
                () -> call(() -> resource.loadRootRoles(requestFor(contentUser),
                        new MockHttpResponse().response(), true, true, null)),
                () -> call(() -> resource.loadRoleByRoleId(requestFor(contentUser),
                        new MockHttpResponse().response(), role.getId(), false, null)),
                () -> call(() -> resource.searchRoles(requestFor(contentUser),
                        new MockHttpResponse().response(), "", "", "", 0, 20, true, false)),
                () -> call(() -> legacyResource.loadChildren(requestFor(contentUser),
                        new MockHttpResponse().response(), "")),
                () -> call(() -> legacyResource.loadById(requestFor(contentUser),
                        new MockHttpResponse().response(), "id/" + role.getId())),
                () -> call(() -> legacyResource.loadByName(requestFor(contentUser),
                        new MockHttpResponse().response(), "name/" + role.getName())));

        for (int i = 0; i < calls.size(); i++) {
            try {
                calls.get(i).run();
                fail("Call " + i + " should have been refused");
            } catch (final ForbiddenException e) {
                // expected
            }
        }
    }

    /**
     * Given Scenario: A back-end user whose only tool is the Users portlet, and one whose only
     * tool is the Roles portlet, read the role tree and a role.
     * Expected Result: both are served; picking roles is part of both screens.
     */
    @Test
    public void testReadRoles_usersOrRolesPortlet_allowed() throws Exception {
        final Role role = newRole();
        for (final String portletId : List.of("users", "roles")) {
            final User user = backendUserWithOnlyPortlet(portletId);

            final Response roots = resource.loadRootRoles(requestFor(user),
                    new MockHttpResponse().response(), true, false, null);
            assertEquals(portletId, Response.Status.OK.getStatusCode(), roots.getStatus());

            final Response single = resource.loadRoleByRoleId(requestFor(user),
                    new MockHttpResponse().response(), role.getId(), false, null);
            assertEquals(portletId, Response.Status.OK.getStatusCode(), single.getStatus());

            final Response legacy = new com.dotcms.rest.RoleResource().loadById(requestFor(user),
                    new MockHttpResponse().response(), "id/" + role.getId());
            assertEquals(portletId, Response.Status.OK.getStatusCode(), legacy.getStatus());
        }
    }

    /**
     * Given Scenario: A back-end user with only the Content tool holds EDIT_PERMISSIONS on a
     * folder, a content type, a contentlet, a menu link and a site, as an editor using the
     * Permissions tab does. They read the role tree naming each of those, then naming a folder
     * they may only read, and they search roles.
     * Expected Result: served for every asset they may edit permissions on; refused for the
     * read-only folder; the role search is refused, since it takes the Roles or Users portlet.
     */
    @Test
    public void testReadRoles_namingAssetWithEditPermissions_allowedOnlyForThatAsset() throws Exception {
        final PermissionAPI permissionAPI = APILocator.getPermissionAPI();
        final User systemUser = APILocator.systemUser();
        final User editor = backendUserWithOnlyPortlet("content");
        final Role editorRole = roleAPI.getUserRole(editor);
        final int editPermissions = PermissionAPI.PERMISSION_READ | PermissionAPI.PERMISSION_EDIT_PERMISSIONS;

        final Host site = new SiteDataGen().nextPersisted();
        createdSites.add(site);
        final Host editableSite = new SiteDataGen().nextPersisted();
        createdSites.add(editableSite);
        final com.dotmarketing.portlets.folders.model.Folder editable =
                new com.dotcms.datagen.FolderDataGen().site(site).nextPersisted();
        final com.dotmarketing.portlets.folders.model.Folder readOnly =
                new com.dotcms.datagen.FolderDataGen().site(site).nextPersisted();
        final com.dotcms.contenttype.model.type.ContentType contentType =
                new com.dotcms.datagen.ContentTypeDataGen().host(site).nextPersistedWithSampleFields();
        final com.dotmarketing.portlets.contentlet.model.Contentlet contentlet =
                new com.dotcms.datagen.ContentletDataGen(contentType).host(site)
                        .nextPersistedWithSampleTextValues();
        final com.dotmarketing.portlets.links.model.Link link =
                new com.dotcms.datagen.LinkDataGen(editable).hostId(site.getIdentifier())
                        .nextPersisted();
        try {
            final List<com.dotmarketing.business.Permissionable> editableAssets =
                    List.of(editable, contentType, contentlet, link, editableSite);
            for (final com.dotmarketing.business.Permissionable asset : editableAssets) {
                permissionAPI.save(new Permission(asset.getPermissionId(), editorRole.getId(),
                        editPermissions, true), asset, systemUser, false);
            }
            permissionAPI.save(new Permission(readOnly.getPermissionId(), editorRole.getId(),
                    PermissionAPI.PERMISSION_READ, true), readOnly, systemUser, false);

            for (final com.dotmarketing.business.Permissionable asset : editableAssets) {
                final Response roots = resource.loadRootRoles(requestFor(editor),
                        new MockHttpResponse().response(), true, true, asset.getPermissionId());
                assertEquals(asset.getClass().getSimpleName(),
                        Response.Status.OK.getStatusCode(), roots.getStatus());
            }

            try {
                resource.loadRootRoles(requestFor(editor), new MockHttpResponse().response(),
                        true, true, readOnly.getPermissionId());
                fail("A folder the user may only read does not open the roles");
            } catch (final ForbiddenException e) {
                // expected
            }

            try {
                resource.searchRoles(requestFor(editor), new MockHttpResponse().response(),
                        "", "", "", 0, 20, true, false);
                fail("Searching roles takes the Roles or Users portlet");
            } catch (final ForbiddenException e) {
                // expected
            }
        } finally {
            com.dotcms.datagen.ContentletDataGen.remove(contentlet);
            com.dotcms.datagen.ContentTypeDataGen.remove(contentType);
        }
    }

    /**
     * Given Scenario: A root role with a child that has its own child. An administrator reads the
     * root roles with fullHierarchy, and with the default two levels.
     * Expected Result: fullHierarchy nests the grandchild under the child under the root; the
     * default view stops at the child, whose children are not loaded.
     */
    @Test
    public void testLoadRootRoles_fullHierarchy_nestsEveryLevel() throws Exception {
        final Role root = newRole();
        final Role child = trackRole(new RoleDataGen().parent(root.getId()).nextPersisted());
        final Role grandchild = trackRole(new RoleDataGen().parent(child.getId()).nextPersisted());

        final RoleView fullRoot = findView(rootViews(true), root.getId());
        final RoleView fullChild = findView(fullRoot.getRoleChildren(), child.getId());
        assertNotNull("grandchild nested under child",
                findView(fullChild.getRoleChildren(), grandchild.getId()));

        final RoleView defaultRoot = findView(rootViews(false), root.getId());
        assertTrue("default view does not load the child's children",
                findView(defaultRoot.getRoleChildren(), child.getId()).getRoleChildren().isEmpty());
    }

    /**
     * Given Scenario: A back-end user with only the Content tool holds EDIT_PERMISSIONS on a
     * folder. Naming that folder, they load the role tree the Permissions tab loads
     * (fullHierarchy), then by id the root of the personal roles and another user's personal role.
     * A user with the Users portlet loads the same personal role.
     * Expected Result: the tree is served and holds no personal roles (the tab adds a single user
     * through its user selector instead); the two reads by id are refused with 403, since the
     * folder's permissions do not open the list of users; the Users portlet user is served.
     */
    @Test
    public void testReadRoles_assetPermissionEditor_refusedPersonalRoles() throws Exception {
        final User editor = backendUserWithOnlyPortlet("content");
        final String folderId = folderEditableBy(editor).getPermissionId();
        final User other = trackUser(UserTestUtil.getUser("personal" + uniq(), false, true));
        final String otherRoleId = roleAPI.getUserRole(other).getId();
        final Role usersRoot = roleAPI.loadRoleByKey(RoleAPI.USERS_ROOT_ROLE_KEY);

        final Response tree = resource.loadRootRoles(requestFor(editor),
                new MockHttpResponse().response(), true, true, folderId);
        assertTrue("the picker tree has no personal roles branch",
                ((ResponseEntityRoleViewListView) tree.getEntity()).getEntity().stream()
                        .noneMatch(view -> usersRoot.getId().equals(view.getId())));

        for (final String roleId : List.of(usersRoot.getId(), otherRoleId)) {
            try {
                resource.loadRoleByRoleId(requestFor(editor), new MockHttpResponse().response(),
                        roleId, true, folderId);
                fail("Role " + roleId + " should have been refused");
            } catch (final ForbiddenException e) {
                // expected
            }
        }

        final Response asUsersPortlet = resource.loadRoleByRoleId(
                requestFor(backendUserWithOnlyPortlet("users")),
                new MockHttpResponse().response(), otherRoleId, false, null);
        assertEquals(Response.Status.OK.getStatusCode(), asUsersPortlet.getStatus());
    }

    /**
     * Given Scenario: A role with one member. A back-end user with only the Content tool, who
     * holds EDIT_PERMISSIONS on a folder, reads that role by id and in the picker tree, naming the
     * folder. An administrator reads the same role.
     * Expected Result: the editor gets a user count of 0 in both, since how many users hold a
     * role is role membership, which the asset's permissions do not open; the administrator
     * gets 1.
     */
    @Test
    public void testReadRoles_assetPermissionEditor_getsNoUserCounts() throws Exception {
        final User editor = backendUserWithOnlyPortlet("content");
        final String folderId = folderEditableBy(editor).getPermissionId();
        final Role role = newRole();
        roleAPI.addRoleToUser(role, trackUser(UserTestUtil.getUser("member" + uniq(), false, true)));

        final Response asAdmin = resource.loadRoleByRoleId(adminRequest(),
                new MockHttpResponse().response(), role.getId(), false, null);
        assertEquals("administrator sees the member count", 1,
                ((ResponseEntityRoleDetailView) asAdmin.getEntity()).getEntity().getUserCount());

        final Response single = resource.loadRoleByRoleId(requestFor(editor),
                new MockHttpResponse().response(), role.getId(), false, folderId);
        assertEquals("no member count by id", 0,
                ((ResponseEntityRoleDetailView) single.getEntity()).getEntity().getUserCount());

        final Response tree = resource.loadRootRoles(requestFor(editor),
                new MockHttpResponse().response(), true, true, folderId);
        assertEquals("no member count in the tree", 0, findView(
                ((ResponseEntityRoleViewListView) tree.getEntity()).getEntity(), role.getId())
                .getUserCount());
    }

    /** A folder on a new site, on which the user holds READ and EDIT_PERMISSIONS. */
    private static com.dotmarketing.portlets.folders.model.Folder folderEditableBy(final User user)
            throws Exception {
        final Host site = new SiteDataGen().nextPersisted();
        createdSites.add(site);
        final com.dotmarketing.portlets.folders.model.Folder folder =
                new com.dotcms.datagen.FolderDataGen().site(site).nextPersisted();
        APILocator.getPermissionAPI().save(new Permission(folder.getPermissionId(),
                roleAPI.getUserRole(user).getId(),
                PermissionAPI.PERMISSION_READ | PermissionAPI.PERMISSION_EDIT_PERMISSIONS, true),
                folder, APILocator.systemUser(), false);
        return folder;
    }

    private static List<RoleView> rootViews(final boolean fullHierarchy) throws Exception {
        final Response response = resource.loadRootRoles(adminRequest(),
                new MockHttpResponse().response(), true, fullHierarchy, null);
        return ((ResponseEntityRoleViewListView) response.getEntity()).getEntity();
    }

    private static RoleView findView(final List<RoleView> views, final String roleId) {
        final RoleView view = views.stream().filter(v -> roleId.equals(v.getId()))
                .findFirst().orElse(null);
        assertNotNull("role " + roleId + " in the views", view);
        return view;
    }

    /** A resource call that may throw a checked exception, rethrown unchecked. */
    private interface ResourceCall {
        Object run() throws Exception;
    }

    private static void call(final ResourceCall call) {
        try {
            call.run();
        } catch (final RuntimeException e) {
            throw e;
        } catch (final Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
