package com.dotmarketing.startup.runonce;

import com.dotmarketing.business.CacheLocator;
import com.dotmarketing.common.db.DotConnect;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotRuntimeException;
import com.dotmarketing.startup.StartupTask;
import com.dotmarketing.util.Logger;

/**
 * Replaces the retired Languages screen ({@code languages}) with the Locales portlet
 * ({@code locales}) in every layout that still lists it.
 *
 * <p>The Languages portlet is no longer declared in {@code portlet.xml}. A layout that still lists
 * it keeps a menu entry that cannot be opened, and the Tools editor refuses to save that section
 * because every tool id it sends must be a registered portlet. {@code
 * Task241015ReplaceLanguagesWithLocalesPortlet} already moved layouts to Locales in 2024, so this
 * only acts where an admin added Languages back by hand afterwards.</p>
 *
 * <p>In a layout without Locales the row becomes Locales, keeping its position, so the users of
 * that layout keep a way to manage languages. In a layout that already lists Locales the row is
 * deleted.</p>
 *
 * @author hassandotcms
 * @since December 2nd, 2026
 */
public class Task261202ReplaceLanguagesPortletWithLocalesInLayouts implements StartupTask {

    static final String LANGUAGES_PORTLET_ID = "languages";
    static final String LOCALES_PORTLET_ID = "locales";

    /** Turns a Languages row into Locales unless its layout already lists Locales. */
    private static final String REPLACE_LANGUAGES_SQL = "update cms_layouts_portlets set portlet_id = ? where portlet_id = ? and layout_id not in (select layout_id from cms_layouts_portlets where portlet_id = ?)";

    /**
     * Tells whether any layout still lists the Languages portlet. When the check itself fails the
     * error is logged and the task runs anyway: answering {@code false} would mark the task as done
     * and leave the rows in place for good, while running it surfaces a database problem as a
     * failed upgrade.
     *
     * @return {@code true} when at least one layout row references it, or when that cannot be told
     */
    @Override
    public boolean forceRun() {
        try {
            return new DotConnect()
                    .setSQL("select count(portlet_id) as count from cms_layouts_portlets where portlet_id = ?")
                    .addParam(LANGUAGES_PORTLET_ID)
                    .getInt("count") > 0;
        } catch (final Exception e) {
            Logger.error(this, "Could not check whether any layout still lists the '" + LANGUAGES_PORTLET_ID
                    + "' portlet, running the task anyway: " + e.getMessage(), e);
            return true;
        }
    }

    /**
     * Turns each Languages row into Locales where its layout has no Locales row yet, deletes the
     * Languages rows left, and clears the layout cache so the menu picks up the change. Running it
     * again finds nothing to change.
     *
     * @throws DotDataException    if the rows cannot be updated or deleted
     * @throws DotRuntimeException if the layout cache cannot be cleared
     */
    @Override
    public void executeUpgrade() throws DotDataException, DotRuntimeException {
        new DotConnect()
                .setSQL(REPLACE_LANGUAGES_SQL)
                .addParam(LOCALES_PORTLET_ID)
                .addParam(LANGUAGES_PORTLET_ID)
                .addParam(LOCALES_PORTLET_ID)
                .loadResult();
        new DotConnect()
                .setSQL("delete from cms_layouts_portlets where portlet_id = ?")
                .addParam(LANGUAGES_PORTLET_ID)
                .loadResult();

        CacheLocator.getLayoutCache().clearCache();
    }
}
