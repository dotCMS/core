package com.dotcms.rest.api.v1.index;

import com.dotcms.content.index.MigrationIndexVisibility;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.Role;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.UtilMethods;
import com.liferay.portal.model.User;
import io.vavr.control.Try;

/**
 * The access rule shared by the internal ES→OpenSearch migration endpoints (the readiness report
 * and the VTL audit): only a CMS administrator who <strong>also</strong> holds the migration support
 * role may use them. Keeping the rule in one place means the endpoints cannot drift apart.
 */
public final class MigrationSupportAccess {

    private MigrationSupportAccess() {
    }

    /**
     * Whether {@code user} may use the migration support endpoints: a CMS administrator who also
     * holds the role whose key is configured in {@link MigrationIndexVisibility#VISIBILITY_ROLE_KEY}
     * (default {@link MigrationIndexVisibility#DEFAULT_VISIBILITY_ROLE_KEY}). Both are required; a
     * plain administrator is not enough, so regular users never learn a migration is running.
     * Any failure while checking counts as "not allowed".
     *
     * @param user the {@link User} making the request; {@code null} is never allowed
     * @return {@code true} only when both conditions hold
     */
    public static boolean isMigrationSupportUser(final User user) {
        if (user == null) {
            return false;
        }
        return Try.of(() -> {
            if (!APILocator.getUserAPI().isCMSAdmin(user)) {
                return false;
            }
            final String roleKey = Config.getStringProperty(
                    MigrationIndexVisibility.VISIBILITY_ROLE_KEY,
                    MigrationIndexVisibility.DEFAULT_VISIBILITY_ROLE_KEY);
            if (!UtilMethods.isSet(roleKey)) {
                return false;
            }
            final Role role = APILocator.getRoleAPI().loadRoleByKey(roleKey);
            return role != null && APILocator.getRoleAPI().doesUserHaveRole(user, role);
        }).getOrElse(false);
    }
}
