package com.dotcms.rest.annotation;

import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.PermissionAPI;
import com.dotmarketing.business.PermissionLevel;
import com.dotmarketing.business.Permissionable;
import com.dotmarketing.exception.DotDataException;
import com.liferay.portal.model.User;

public class PermissionsUtil {

    private final PermissionAPI permissionAPI = APILocator.getPermissionAPI();

    private static class SingletonHolder {
        private static final PermissionsUtil INSTANCE = new PermissionsUtil();
    }

    public static PermissionsUtil getInstance() {
        return PermissionsUtil.SingletonHolder.INSTANCE;
    }

    private final static String [] FULL_PERMISSIONS =
            new String[] { PermissionLevel.READ.name(), PermissionLevel.WRITE.name(), PermissionLevel.PUBLISH.name(),PermissionLevel.EDIT_PERMISSIONS.name()};

    private final static String [] PUBLISH_PERMISSIONS =
            new String[] { PermissionLevel.READ.name(), PermissionLevel.WRITE.name(), PermissionLevel.PUBLISH.name()};

    private final static String [] WRITE_PERMISSIONS =
            new String[] { PermissionLevel.READ.name(), PermissionLevel.WRITE.name()};

    private final static String [] READ_PERMISSIONS =
            new String[] { PermissionLevel.READ.name()};

    /**
     * Lists what a user can do with an asset, taking the permissions given to anonymous users into
     * account. Same as calling {@link #getPermissionsArray(Permissionable, User, boolean)} with
     * {@code true}.
     *
     * @param permissionable the {@link Permissionable} asset to check
     * @param user           the {@link User} whose permissions are listed
     * @return the names of the {@link PermissionLevel}s the user has on the asset
     * @throws DotDataException if the permissions can't be read
     */
    public String[] getPermissionsArray (final Permissionable permissionable, final User user) throws DotDataException {

        return this.getPermissionsArray(permissionable, user, true);
    }

    /**
     * Lists what a user can do with an asset. Levels are cumulative: the highest one the user has
     * brings the ones below it, so a user who can edit permissions gets
     * {@code [READ, WRITE, PUBLISH, EDIT_PERMISSIONS]}. A user with no permission at all gets
     * {@code [NONE]}.
     *
     * @param permissionable       the {@link Permissionable} asset to check
     * @param user                 the {@link User} whose permissions are listed
     * @param respectFrontendRoles whether permissions given to anonymous users also count for this user
     * @return the names of the {@link PermissionLevel}s the user has on the asset
     * @throws DotDataException if the permissions can't be read
     */
    public String[] getPermissionsArray(final Permissionable permissionable, final User user,
                                        final boolean respectFrontendRoles) throws DotDataException {

        if (this.permissionAPI.doesUserHavePermission(
                permissionable, PermissionAPI.PERMISSION_EDIT_PERMISSIONS, user, respectFrontendRoles)) {
            return FULL_PERMISSIONS.clone();
        }
        if (this.permissionAPI.doesUserHavePermission(
                permissionable, PermissionAPI.PERMISSION_PUBLISH, user, respectFrontendRoles)) {
            return PUBLISH_PERMISSIONS.clone();
        }
        if (this.permissionAPI.doesUserHavePermission(
                permissionable, PermissionAPI.PERMISSION_WRITE, user, respectFrontendRoles)) {
            return WRITE_PERMISSIONS.clone();
        }
        if (this.permissionAPI.doesUserHavePermission(
                permissionable, PermissionAPI.PERMISSION_READ, user, respectFrontendRoles)) {
            return READ_PERMISSIONS.clone();
        }

        return new String[] {PermissionLevel.NONE.name()};
    }
}
