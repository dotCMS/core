package com.dotmarketing.startup.runonce;

import com.dotmarketing.business.CacheLocator;
import com.dotmarketing.common.db.DotConnect;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotRuntimeException;
import com.dotmarketing.startup.StartupTask;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.PortletID;
import java.util.Map;

/**
 * Replaces the retired legacy Users ({@code users-legacy}) and Roles &amp; Tools
 * ({@code roles-legacy}) screens with the Users ({@code users}) and Roles ({@code roles}) portlets
 * in every layout that still lists them.
 *
 * <p>The two legacy portlets are no longer declared in {@code portlet.xml}. A layout that still
 * lists one keeps a menu entry that cannot be opened, and the Tools editor refuses to save that
 * section because every tool id it sends must be a registered portlet. Neither id is in a default
 * layout or the starter, so the rows only exist where an admin added them by hand.</p>
 *
 * <p>Each legacy row becomes its replacement, keeping its position, so the users of that layout
 * keep the access the legacy screen gave them. Where the layout already lists the replacement the
 * legacy row is deleted, since a layout may list a portlet only once. The old Roles &amp; Tools
 * screen also held the Tools tab, so {@link Task261110PromoteUsersRolesToolsPortlets} runs right
 * after the change and puts Tools after Roles in any layout that lacks it.</p>
 *
 * @author hassandotcms
 * @since December 3rd, 2026
 */
public class Task261203ReplaceLegacyUsersAndRolesPortletsInLayouts implements StartupTask {

    static final String USERS_LEGACY_PORTLET_ID = "users-legacy";
    static final String ROLES_LEGACY_PORTLET_ID = "roles-legacy";

    /** Each retired legacy id and the portlet that replaces it. */
    private static final Map<String, String> LEGACY_TO_REPLACEMENT = Map.of(
            USERS_LEGACY_PORTLET_ID, PortletID.USERS.toString(),
            ROLES_LEGACY_PORTLET_ID, PortletID.ROLES.toString());

    /** Turns a legacy row into its replacement unless its layout already lists the replacement. */
    private static final String REPLACE_SQL = "update cms_layouts_portlets set portlet_id = ? where portlet_id = ? and layout_id not in (select layout_id from cms_layouts_portlets where portlet_id = ?)";

    private static final String DELETE_SQL = "delete from cms_layouts_portlets where portlet_id = ?";

    /**
     * Tells whether any layout still lists one of the legacy portlets. When the check itself fails
     * the error is logged and the task runs anyway: answering {@code false} would mark the task as
     * done and leave the rows in place for good, while running it surfaces a database problem as a
     * failed upgrade.
     *
     * @return {@code true} when at least one layout row references them, or when that cannot be told
     */
    @Override
    public boolean forceRun() {
        try {
            return new DotConnect()
                    .setSQL("select count(portlet_id) as count from cms_layouts_portlets where portlet_id in (?, ?)")
                    .addParam(USERS_LEGACY_PORTLET_ID)
                    .addParam(ROLES_LEGACY_PORTLET_ID)
                    .getInt("count") > 0;
        } catch (final Exception e) {
            Logger.error(this, "Could not check whether any layout still lists the '" + USERS_LEGACY_PORTLET_ID
                    + "' or '" + ROLES_LEGACY_PORTLET_ID + "' portlet, running the task anyway: " + e.getMessage(), e);
            return true;
        }
    }

    /**
     * Turns each legacy row into its replacement where the layout does not list the replacement
     * yet, deletes the legacy rows left, adds Tools after Roles where it is missing, and clears the
     * layout cache so the menu picks up the change. Running it again finds nothing to change.
     *
     * @throws DotDataException    if the rows cannot be read, updated or deleted
     * @throws DotRuntimeException if the layout cache cannot be cleared
     */
    @Override
    public void executeUpgrade() throws DotDataException, DotRuntimeException {
        for (final Map.Entry<String, String> entry : LEGACY_TO_REPLACEMENT.entrySet()) {
            final String legacyId = entry.getKey();
            final String replacementId = entry.getValue();
            new DotConnect()
                    .setSQL(REPLACE_SQL)
                    .addParam(replacementId)
                    .addParam(legacyId)
                    .addParam(replacementId)
                    .loadResult();
            new DotConnect()
                    .setSQL(DELETE_SQL)
                    .addParam(legacyId)
                    .loadResult();
        }

        final Task261110PromoteUsersRolesToolsPortlets toolsTask = new Task261110PromoteUsersRolesToolsPortlets();
        if (toolsTask.forceRun()) {
            toolsTask.executeUpgrade();
        }

        CacheLocator.getLayoutCache().clearCache();
    }
}
