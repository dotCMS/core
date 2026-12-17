package com.dotmarketing.business.ajax;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.mockito.AdditionalMatchers.and;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.util.SecurityLogger;
import com.liferay.portal.model.User;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import javax.servlet.http.HttpServletRequest;
import org.junit.Test;
import org.junit.function.ThrowingRunnable;
import org.mockito.MockedStatic;

/**
 * Unit tests for {@link RoleAjax}: the methods moved to REST are not published through DWR, and
 * non-admin callers cannot save role permissions, even when they hold the roles-portlet permission.
 */
public class RoleAjaxTest {

    /**
     * Creating, editing, deleting, locking and unlocking roles, assigning users to roles, and
     * managing layouts are served by the /v1/roles and /v1/layouts REST endpoints. DWR publishes
     * every public method of the class, so none of these may remain on it.
     */
    @Test
    public void roleAndLayoutWritesAreNotPublishedThroughDwr() {
        final Set<String> published = Arrays.stream(RoleAjax.class.getMethods())
                .map(Method::getName)
                .collect(Collectors.toSet());
        for (final String moved : List.of("addNewRole", "updateRole", "deleteRole", "lockRole",
                "unlockRole", "addNewLayout", "getUsersByRole", "addUserToRole", "removeUsersFromRole",
                "getAllLayouts", "loadRoleLayouts", "saveRoleLayouts", "getAllAvailablePortletInfoList",
                "updateLayout", "deleteLayout")) {
            assertFalse(moved + " is still published by RoleAjax", published.contains(moved));
        }
    }

    @Test
    public void saveRolePermission_rejectsNonAdmin() {
        assertNonAdminRejectedAndLogged(() -> new RoleAjax().saveRolePermission(
                "some-role", "some-site", Map.of("individual", "1"), false));
    }

    /**
     * Runs {@code call} as a non-admin who passes the roles-portlet check and
     * asserts it is refused with {@link DotSecurityException} and recorded as a
     * warning in the security log, with the user and remote address.
     */
    private void assertNonAdminRejectedAndLogged(final ThrowingRunnable call) {
        final User nonAdmin = mock(User.class);
        when(nonAdmin.isAdmin()).thenReturn(false);
        when(nonAdmin.getUserId()).thenReturn("non-admin-user");

        final HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getRemoteHost()).thenReturn("10.0.0.7");

        try (MockedStatic<DwrUtil> dwrUtil = mockStatic(DwrUtil.class);
                MockedStatic<SecurityLogger> securityLogger = mockStatic(SecurityLogger.class)) {
            // validateRolesPortletPermissions passes (portlet access alone must not
            // be enough) — the admin gate must still reject.
            dwrUtil.when(DwrUtil::getLoggedInUser).thenReturn(nonAdmin);
            dwrUtil.when(DwrUtil::getHttpServletRequest).thenReturn(request);

            assertThrows(DotSecurityException.class, call);
            securityLogger.verify(() -> SecurityLogger.logWarn(eq(RoleAjax.class),
                    and(contains("non-admin-user"), contains("10.0.0.7"))));
        }
    }
}
