package com.dotcms.rest.annotation;

import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.DotValidationException;
import com.dotmarketing.business.PermissionAPI;
import com.dotmarketing.business.PermissionLevel;
import com.dotmarketing.business.Permissionable;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.util.Logger;
import com.liferay.portal.model.User;
import java.util.ArrayList;
import java.util.List;

public class PermissionsUtil {

    private final PermissionAPI permissionAPI = APILocator.getPermissionAPI();

    private static class SingletonHolder {
        private static final PermissionsUtil INSTANCE = new PermissionsUtil();
    }

    public static PermissionsUtil getInstance() {
        return PermissionsUtil.SingletonHolder.INSTANCE;
    }

    /** The levels reported to the client, in the order they are listed. */
    private static final List<PermissionLevel> REPORTED_LEVELS = List.of(PermissionLevel.READ,
            PermissionLevel.WRITE, PermissionLevel.PUBLISH, PermissionLevel.EDIT_PERMISSIONS);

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
     * Lists what a user can do with an asset. Each level is checked on its own, because having one
     * doesn't imply the ones below it: the permissions API can give a role {@code PUBLISH} without
     * {@code WRITE}. A user with no permission at all gets {@code [NONE]}.
     *
     * @param permissionable       the {@link Permissionable} asset to check
     * @param user                 the {@link User} whose permissions are listed
     * @param respectFrontendRoles whether permissions given to anonymous users also count for this user
     * @return the names of the {@link PermissionLevel}s the user has on the asset
     * @throws DotDataException if the permissions can't be read
     */
    public String[] getPermissionsArray(final Permissionable permissionable, final User user,
                                        final boolean respectFrontendRoles) throws DotDataException {

        final List<String> permissions = new ArrayList<>();
        for (final PermissionLevel level : REPORTED_LEVELS) {
            if (this.hasPermission(permissionable, level, user, respectFrontendRoles)) {
                permissions.add(level.name());
            }
        }

        return permissions.isEmpty()
                ? new String[] {PermissionLevel.NONE.name()}
                : permissions.toArray(String[]::new);
    }

    /**
     * Tells whether a user has one permission level on an asset. When a content has a category
     * field with {@code secondaryPermissionCheck} and the user can't access the selected
     * categories, {@link PermissionAPI} throws for any level above {@code READ} instead of
     * answering no. Here nobody is trying to edit the content, only asking, so that counts as no.
     *
     * @param permissionable       the {@link Permissionable} asset to check
     * @param level                the {@link PermissionLevel} to look for
     * @param user                 the {@link User} to check
     * @param respectFrontendRoles whether permissions given to anonymous users also count for this user
     * @return true if the user has that level on the asset
     * @throws DotDataException if the permissions can't be read
     */
    private boolean hasPermission(final Permissionable permissionable, final PermissionLevel level,
                                  final User user, final boolean respectFrontendRoles) throws DotDataException {

        try {
            return this.permissionAPI.doesUserHavePermission(
                    permissionable, level.getType(), user, respectFrontendRoles);
        } catch (final DotValidationException e) {
            Logger.debug(this, () -> "Permission " + level + " refused: " + e.getMessage());
            return false;
        }
    }
}
