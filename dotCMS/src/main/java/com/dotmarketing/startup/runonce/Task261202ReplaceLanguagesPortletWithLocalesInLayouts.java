package com.dotmarketing.startup.runonce;

import com.dotmarketing.business.CacheLocator;
import com.dotmarketing.common.db.DotConnect;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotRuntimeException;
import com.dotmarketing.startup.StartupTask;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.UUIDUtil;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Replaces the retired Languages screen ({@code languages}) with the Locales portlet
 * ({@code locales}) in every layout that still lists it.
 *
 * <p>The Languages portlet is no longer declared in {@code portlet.xml}. A layout that still lists
 * it keeps a menu entry that cannot be opened, and the Tools editor refuses to save that section
 * because every tool id it sends must be a registered portlet. {@code
 * Task241015ReplaceLanguagesWithLocalesPortlet} moved layouts to Locales in 2024, but it was
 * skipped on instances that already listed Locales somewhere, and an admin may have added
 * Languages back since.</p>
 *
 * <p>In a layout without Locales the row becomes Locales, keeping its position, so the users of
 * that layout keep a way to manage languages. The Languages screen was also where they edited
 * language keys, so such a layout also gets the Language Variables tool after its last tool, as
 * {@code Task241016AddCustomLanguageVariablesPortletToLayout} did for the layouts that had Locales
 * in 2024. The tool is never created here: if the system has none, the layout gets only Locales.
 * In a layout that already lists Locales the Languages row is deleted.</p>
 *
 * @author hassandotcms
 * @since December 2nd, 2026
 */
public class Task261202ReplaceLanguagesPortletWithLocalesInLayouts implements StartupTask {

    static final String LANGUAGES_PORTLET_ID = "languages";
    static final String LOCALES_PORTLET_ID = "locales";

    /** Layouts that list Languages but not Locales: the ones whose Languages row becomes Locales. */
    private static final String LAYOUTS_WITHOUT_LOCALES_SQL = "select distinct layout_id from cms_layouts_portlets where portlet_id = ? and layout_id not in (select layout_id from cms_layouts_portlets where portlet_id = ?)";

    /**
     * Turns a Languages row into Locales unless its layout already lists Locales.
     * <p>
     * The layout ids are read from a nested select, not straight from
     * {@code cms_layouts_portlets}. MySQL and MariaDB reject an {@code UPDATE} whose subquery
     * reads the table it updates ({@code You can't specify target table for update in FROM
     * clause}), and {@link com.dotmarketing.startup.StartupTasksExecutor} stops the server when an
     * upgrade task throws. The extra select is materialized, so the same statement runs on
     * MySQL, MariaDB, PostgreSQL, Oracle and SQL Server.
     */
    private static final String REPLACE_LANGUAGES_SQL = "update cms_layouts_portlets set portlet_id = ? where portlet_id = ? and layout_id not in (select layout_id from (select layout_id from cms_layouts_portlets where portlet_id = ?) layouts_with_locales)";

    /** Same lookup as {@code Task241016}: the shipped id, or a custom tool named Language Variables. */
    private static final String LANGUAGE_VARIABLES_PORTLET_SQL = "select portletid from portlet where portletid = ? or lower(defaultpreferences) like '%<value>language variables</value>%'";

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
     * Turns each Languages row into Locales where its layout has no Locales row yet, adds the
     * Language Variables tool to those layouts when they lack it, deletes the Languages rows left,
     * and clears the layout cache so the menu picks up the change. Running it again finds nothing
     * to change.
     *
     * @throws DotDataException    if the rows cannot be read, updated or deleted
     * @throws DotRuntimeException if the layout cache cannot be cleared
     */
    @Override
    public void executeUpgrade() throws DotDataException, DotRuntimeException {
        final List<String> layoutsGettingLocales = new DotConnect()
                .setSQL(LAYOUTS_WITHOUT_LOCALES_SQL)
                .addParam(LANGUAGES_PORTLET_ID)
                .addParam(LOCALES_PORTLET_ID)
                .loadObjectResults().stream()
                .map(row -> String.valueOf(row.get("layout_id")))
                .collect(Collectors.toList());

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

        if (!layoutsGettingLocales.isEmpty()) {
            final Optional<String> languageVariablesPortletId = findLanguageVariablesPortletId();
            if (languageVariablesPortletId.isPresent()) {
                for (final String layoutId : layoutsGettingLocales) {
                    addToLayoutIfMissing(layoutId, languageVariablesPortletId.get());
                }
            } else {
                Logger.warn(this, "No Language Variables tool exists, so it was not added to the layouts that "
                        + "got Locales in place of Languages: " + layoutsGettingLocales);
            }
        }

        CacheLocator.getLayoutCache().clearCache();
    }

    /**
     * Finds the Language Variables tool the same way {@code Task241016} does.
     *
     * @return its portlet id, or empty when the system has none
     * @throws DotDataException if the portlet table cannot be read
     */
    private Optional<String> findLanguageVariablesPortletId() throws DotDataException {
        final List<Map<String, Object>> rows = new DotConnect()
                .setSQL(LANGUAGE_VARIABLES_PORTLET_SQL)
                .addParam(Task241016AddCustomLanguageVariablesPortletToLayout.LANGUAGE_VARIABLES_PORTLET_ID)
                .loadObjectResults();
        return rows.isEmpty() || rows.get(0).get("portletid") == null
                ? Optional.empty()
                : Optional.of(rows.get(0).get("portletid").toString());
    }

    /**
     * Adds a tool after the last one of a layout, unless the layout already lists it.
     *
     * @param layoutId  the layout to add the tool to
     * @param portletId the tool to add
     * @throws DotDataException if the layout rows cannot be read or written
     */
    private void addToLayoutIfMissing(final String layoutId, final String portletId) throws DotDataException {
        final int existing = new DotConnect()
                .setSQL("select count(portlet_id) as count from cms_layouts_portlets where layout_id = ? and portlet_id = ?")
                .addParam(layoutId)
                .addParam(portletId)
                .getInt("count");
        if (existing > 0) {
            return;
        }
        final int lastOrder = new DotConnect()
                .setSQL("select max(portlet_order) as portlet_order from cms_layouts_portlets where layout_id = ?")
                .addParam(layoutId)
                .getInt("portlet_order");
        new DotConnect()
                .setSQL("insert into cms_layouts_portlets (id, layout_id, portlet_id, portlet_order) values (?, ?, ?, ?)")
                .addParam(UUIDUtil.uuid())
                .addParam(layoutId)
                .addParam(portletId)
                .addParam(lastOrder + 1)
                .loadResult();
    }
}
