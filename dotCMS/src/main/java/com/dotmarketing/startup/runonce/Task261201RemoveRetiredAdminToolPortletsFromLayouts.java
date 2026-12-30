package com.dotmarketing.startup.runonce;

import com.dotmarketing.business.CacheLocator;
import com.dotmarketing.common.db.DotConnect;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotRuntimeException;
import com.dotmarketing.startup.StartupTask;
import com.dotmarketing.util.Logger;
import java.util.List;

/**
 * Removes the retired Dojo/JSP admin screens from every layout: the legacy Tag Manager
 * ({@code tags-legacy}), Plugins ({@code plugins-legacy}), Velocity Playground
 * ({@code velocity_playground-legacy}) and dotAI ({@code dotai-legacy}) screens, and the HTML Pages
 * manager ({@code html-pages}), whose Struts action no longer existed.
 *
 * <p>None of these portlets is declared in {@code portlet.xml} anymore, so a layout that still lists
 * one would keep a menu entry that cannot be opened. They ship in no default layout, so this only
 * affects an instance where an admin added one by hand. The Angular {@code tags}, {@code plugins},
 * {@code velocity_playground} and {@code dotai} portlets are not touched.
 *
 * @author hassandotcms
 * @since December 1st, 2026
 */
public class Task261201RemoveRetiredAdminToolPortletsFromLayouts implements StartupTask {

    static final List<String> RETIRED_PORTLET_IDS = List.of(
            "tags-legacy",
            "plugins-legacy",
            "velocity_playground-legacy",
            "dotai-legacy",
            "html-pages");

    /** One placeholder per entry of {@link #RETIRED_PORTLET_IDS}. */
    private static final String COUNT_SQL =
            "select count(portlet_id) as count from cms_layouts_portlets where portlet_id in (?, ?, ?, ?, ?)";

    /** One placeholder per entry of {@link #RETIRED_PORTLET_IDS}. */
    private static final String DELETE_SQL =
            "delete from cms_layouts_portlets where portlet_id in (?, ?, ?, ?, ?)";

    /**
     * Tells whether any layout still lists one of the retired portlets. When the check itself
     * fails the error is logged and the task runs anyway: answering {@code false} would mark the
     * task as done and leave the rows in place for good, while running it surfaces a database
     * problem as a failed upgrade.
     *
     * @return {@code true} when at least one layout row references a retired portlet, or when that
     * cannot be told
     */
    @Override
    public boolean forceRun() {
        try {
            final DotConnect dotConnect = new DotConnect().setSQL(COUNT_SQL);
            RETIRED_PORTLET_IDS.forEach(dotConnect::addParam);
            return dotConnect.getInt("count") > 0;
        } catch (final Exception e) {
            Logger.error(this, "Could not check whether any layout still lists a retired admin tool portlet, "
                    + "running the task anyway: " + e.getMessage(), e);
            return true;
        }
    }

    /**
     * Deletes the retired portlets from all layouts and clears the layout cache so the menu stops
     * listing them. Running it again finds nothing to delete.
     *
     * @throws DotDataException    if the rows cannot be deleted
     * @throws DotRuntimeException if the layout cache cannot be cleared
     */
    @Override
    public void executeUpgrade() throws DotDataException, DotRuntimeException {
        final DotConnect dotConnect = new DotConnect().setSQL(DELETE_SQL);
        RETIRED_PORTLET_IDS.forEach(dotConnect::addParam);
        dotConnect.loadResult();

        CacheLocator.getLayoutCache().clearCache();
    }
}
