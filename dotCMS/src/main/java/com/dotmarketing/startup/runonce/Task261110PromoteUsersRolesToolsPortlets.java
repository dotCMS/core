package com.dotmarketing.startup.runonce;

import static com.dotmarketing.util.PortletID.ROLES;
import static com.dotmarketing.util.PortletID.TOOLS;
import static com.dotmarketing.util.PortletID.USERS;

import com.dotcms.exception.ExceptionUtil;
import com.dotmarketing.business.CacheLocator;
import com.dotmarketing.common.db.DotConnect;
import com.dotmarketing.db.LocalTransaction;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotRuntimeException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.startup.StartupTask;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.UUIDUtil;
import com.dotmarketing.util.UtilMethods;
import com.google.common.annotations.VisibleForTesting;
import com.google.common.collect.ImmutableMap;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Moves the admin menu onto the promoted Angular Users, Roles and Tools portlets.
 * <ol>
 *     <li>Rows that still point at a retired id become the portlet that replaced it, keeping
 *     their position: the {@code users-beta}, {@code roles-beta} and {@code tools-beta} beta
 *     portlets, and the removed {@code users-legacy} and {@code roles-legacy} screens, become
 *     {@code users}, {@code roles} and {@code tools}. Where the layout already holds the
 *     replacement, the retired row is deleted instead, since {@code cms_layouts_portlets} allows a
 *     portlet only once per layout. A layout whose {@code roles-legacy} row became {@code roles}
 *     then gets Tools after it in the next step, as the old Roles &amp; Tools screen had a Tools
 *     tab; a layout with only {@code users-legacy} gets {@code users} and no Tools.</li>
 *     <li>Every layout that has Roles but no Tools gets Tools right after Roles; the rows below
 *     Roles move down one place. Legacy Tools was a tab inside Roles, so no layout has a Tools row
 *     until this task adds it.</li>
 * </ol>
 * Rows that already point at {@code users} or {@code roles} are never touched: those ids now
 * name the Angular portlets, so every existing menu shows them with no data change.
 * <p>
 * This is registered as a <b>run-always</b> task, not a version-gated run-once upgrade, for the
 * same reason as {@link Task260420AddDotAuthPortletToMenu}: the bundled starter records a
 * {@code db_version} newer than this task while its layouts have no Tools row, so a run-once task
 * would never fire on a fresh install. The same holds for a custom starter exported from an
 * instance whose menu still listed a retired id. {@link #forceRun()} is two cheap counts that return
 * {@code false} once everything is reconciled. It also means that removing Tools from a section
 * that still has Roles re-adds it on the next restart.
 * <p>
 * Rollback: the Tools insert is additive and older versions skip portlet ids they do not know.
 * The conversion of retired rows is one-way: after a rollback, a section that had opted into a
 * beta portlet or a legacy screen keeps {@code users} / {@code roles}, which older versions
 * still declare.
 *
 * @since Nov 10th, 2026
 */
public class Task261110PromoteUsersRolesToolsPortlets implements StartupTask {

    /**
     * Each retired id and the promoted id that replaces it: the beta portlets the Angular screens
     * were trialled under, and the legacy screens removed after they took over.
     * <p>
     * The order is fixed on purpose. Run-always tasks are not serialized across nodes, so two nodes
     * can convert at the same time; walking the ids in the same order makes them lock the rows in
     * the same order, and the second node waits for the first instead of deadlocking.
     */
    private static final Map<String, String> RETIRED_TO_PROMOTED = ImmutableMap.of(
            "users-beta", USERS.toString(),
            "roles-beta", ROLES.toString(),
            "tools-beta", TOOLS.toString(),
            "users-legacy", USERS.toString(),
            "roles-legacy", ROLES.toString());

    private static final String SQL_COUNT_RETIRED_ROWS =
            "SELECT COUNT(*) AS count FROM cms_layouts_portlets WHERE portlet_id IN ("
            + String.join(", ", Collections.nCopies(RETIRED_TO_PROMOTED.size(), "?")) + ")";

    private static final String SQL_COUNT_ROLES_WITHOUT_TOOLS =
            "SELECT COUNT(DISTINCT roles.layout_id) AS count "
            + "FROM cms_layouts_portlets roles "
            + "WHERE roles.portlet_id = ? "
            + "AND NOT EXISTS ("
            + "  SELECT 1 FROM cms_layouts_portlets existing"
            + "  WHERE existing.layout_id = roles.layout_id"
            + "  AND existing.portlet_id = ?)";

    private static final String SQL_RENAME_RETIRED =
            "UPDATE cms_layouts_portlets SET portlet_id = ? "
            + "WHERE portlet_id = ? "
            + "AND layout_id NOT IN ("
            + "  SELECT layout_id FROM cms_layouts_portlets WHERE portlet_id = ?)";

    private static final String SQL_DELETE_RETIRED =
            "DELETE FROM cms_layouts_portlets WHERE portlet_id = ?";

    private static final String SQL_FIND_ROLES_WITHOUT_TOOLS =
            "SELECT roles.layout_id, roles.portlet_order "
            + "FROM cms_layouts_portlets roles "
            + "WHERE roles.portlet_id = ? "
            + "AND NOT EXISTS ("
            + "  SELECT 1 FROM cms_layouts_portlets existing"
            + "  WHERE existing.layout_id = roles.layout_id"
            + "  AND existing.portlet_id = ?) "
            + "ORDER BY roles.layout_id";

    // the inserted row itself stays where it is
    private static final String SQL_SHIFT_ORDER =
            "UPDATE cms_layouts_portlets SET portlet_order = portlet_order + 1 "
            + "WHERE layout_id = ? AND portlet_order >= ? AND id <> ?";

    // another node may have added the row since the layout was read
    private static final String SQL_INSERT =
            "INSERT INTO cms_layouts_portlets(id, layout_id, portlet_id, portlet_order) "
            + "VALUES (?, ?, ?, ?) ON CONFLICT (layout_id, portlet_id) DO NOTHING";

    /**
     * Tells whether a retired row is left anywhere, or a layout has Roles but no Tools.
     *
     * @return {@code true} when there is something to convert or insert
     * @throws DotRuntimeException if the counts cannot be read; swallowing the error would record
     *                             the task as done and the menu would silently never change
     */
    @Override
    public boolean forceRun() {
        try {
            final DotConnect countRetired = new DotConnect().setSQL(SQL_COUNT_RETIRED_ROWS);
            RETIRED_TO_PROMOTED.keySet().forEach(countRetired::addParam);
            if (countRetired.getInt("count") > 0) {
                return true;
            }
            final int rolesWithoutTools = new DotConnect()
                    .setSQL(SQL_COUNT_ROLES_WITHOUT_TOOLS)
                    .addParam(ROLES.toString())
                    .addParam(TOOLS.toString())
                    .getInt("count");
            return rolesWithoutTools > 0;
        } catch (final Exception e) {
            throw new DotRuntimeException(String.format(
                    "An error occurred when checking the Users, Roles and Tools menu rows: %s",
                    ExceptionUtil.getErrorMessage(e)), e);
        }
    }

    /**
     * Converts the retired rows, then inserts Tools after Roles where it is missing, and clears the
     * layout cache so open sessions pick up the new menu.
     *
     * @throws DotDataException if a row cannot be read or written
     */
    @Override
    public void executeUpgrade() throws DotDataException {
        Logger.info(this, "Moving the admin menu onto the promoted Users, Roles and Tools portlets");
        convertRetiredRows();
        final int inserted = insertToolsAfterRoles();
        CacheLocator.getLayoutCache().clearCache();
        Logger.info(this, String.format(
                "The Users, Roles and Tools menu task finished: Tools inserted into %d layout(s).", inserted));
    }

    /**
     * Turns every retired row into its promoted id, or deletes it where the layout already holds that
     * id. Runs in one transaction, so a failure leaves no half-converted menu.
     *
     * @throws DotDataException if the rows cannot be written
     */
    private void convertRetiredRows() throws DotDataException {
        try {
            LocalTransaction.wrap(() -> {
                for (final Map.Entry<String, String> entry : RETIRED_TO_PROMOTED.entrySet()) {
                    final String retiredId = entry.getKey();
                    final String promotedId = entry.getValue();
                    new DotConnect()
                            .setSQL(SQL_RENAME_RETIRED)
                            .addParam(promotedId)
                            .addParam(retiredId)
                            .addParam(promotedId)
                            .loadResult();
                    // what is left sits in a layout that already holds the promoted id
                    new DotConnect()
                            .setSQL(SQL_DELETE_RETIRED)
                            .addParam(retiredId)
                            .loadResult();
                }
            });
        } catch (final DotSecurityException e) {
            throw new DotDataException(e.getMessage(), e);
        }
    }

    /**
     * Inserts Tools right after Roles in every layout that has Roles but no Tools, moving the rows
     * below Roles down one place. Layouts are visited in {@code layout_id} order, so nodes that
     * start at the same time lock them in the same order.
     *
     * @return how many layouts received Tools
     * @throws DotDataException if a layout cannot be read or written
     */
    private int insertToolsAfterRoles() throws DotDataException {
        final List<Map<String, Object>> rolesLayouts = new DotConnect()
                .setSQL(SQL_FIND_ROLES_WITHOUT_TOOLS)
                .addParam(ROLES.toString())
                .addParam(TOOLS.toString())
                .loadObjectResults();

        int inserted = 0;
        for (final Map<String, Object> row : rolesLayouts) {
            // getOrDefault doesn't help here: the columns can be present but null
            final String layoutId = Objects.toString(row.get("layout_id"), "");
            if (!UtilMethods.isSet(layoutId)) {
                continue;
            }
            final int rolesOrder = Integer.parseInt(Objects.toString(row.get("portlet_order"), "0"));
            if (addToolsAfterRoles(layoutId, rolesOrder)) {
                inserted++;
            }
        }
        return inserted;
    }

    /**
     * Inserts Tools right after Roles in one layout, moving the rows below Roles down one place.
     * Called on its own it uses its own transaction; at startup it joins the startup executor's
     * transaction, so every layout commits together when the task ends.
     * <p>
     * Run-always tasks are not serialized across nodes, so another node starting at the same time
     * may add Tools to this layout after it was read. The insert then does nothing and the other
     * rows are left alone, instead of failing on the one-portlet-per-layout constraint, which would
     * stop this node's startup.
     *
     * @param layoutId   the layout that receives Tools
     * @param rolesOrder the position of Roles in that layout
     * @return {@code true} when Tools was inserted, {@code false} when the layout already had it
     * @throws DotDataException if the layout cannot be written
     */
    @VisibleForTesting
    boolean addToolsAfterRoles(final String layoutId, final int rolesOrder) throws DotDataException {
        final int toolsOrder = rolesOrder + 1;
        final String rowId = UUIDUtil.uuid();
        final boolean inserted;
        try {
            inserted = LocalTransaction.wrapReturn(() -> {
                final DotConnect dotConnect = new DotConnect();
                if (dotConnect.executeUpdate(SQL_INSERT, rowId, layoutId, TOOLS.toString(), toolsOrder) == 0) {
                    return false;
                }
                dotConnect.executeUpdate(SQL_SHIFT_ORDER, layoutId, toolsOrder, rowId);
                return true;
            });
        } catch (final DotDataException e) {
            throw e;
        } catch (final Exception e) {
            throw new DotDataException(e.getMessage(), e);
        }
        if (inserted) {
            Logger.info(this, "Added the 'tools' portlet at position " + toolsOrder + " in layout: " + layoutId);
        } else {
            Logger.info(this, "Layout " + layoutId + " already has the 'tools' portlet; left as is");
        }
        return inserted;
    }
}
