package com.dotmarketing.startup.runalways;

import static com.dotmarketing.util.PortletID.DOT_CDN;
import static com.dotmarketing.util.PortletID.MAINTENANCE;

import com.dotmarketing.business.CacheLocator;
import com.dotmarketing.common.db.DotConnect;
import com.dotmarketing.db.LocalTransaction;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotRuntimeException;
import com.dotmarketing.startup.StartupTask;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.UUIDUtil;
import java.util.List;
import java.util.Map;

/**
 * Adds dotCDN beside Maintenance only when no layout already contains it.
 * Runs on every startup so starter database versions cannot skip menu registration.
 */
public class Task00060AddDotCDNPortletToMenu implements StartupTask {

    private static final String SQL_COUNT_CDN =
            "SELECT COUNT(portlet_id) AS count FROM cms_layouts_portlets WHERE portlet_id = ?";
    private static final String SQL_FIND_LAYOUT =
            "SELECT layout_id FROM cms_layouts_portlets WHERE portlet_id = ? ORDER BY layout_id";
    private static final String SQL_LOCK_LAYOUT =
            "SELECT id FROM cms_layout WHERE id = ? FOR UPDATE";
    private static final String SQL_LAST_ORDER =
            "SELECT COALESCE(MAX(portlet_order), 0) AS portlet_order "
                    + "FROM cms_layouts_portlets WHERE layout_id = ?";
    private static final String SQL_INSERT =
            "INSERT INTO cms_layouts_portlets(id, layout_id, portlet_id, portlet_order) "
                    + "VALUES (?, ?, ?, ?)";

    @Override
    public boolean forceRun() {
        try {
            return !hasCdnPortlet();
        } catch (final DotDataException e) {
            throw new DotRuntimeException("Unable to check dotCDN menu registration", e);
        }
    }

    @Override
    public void executeUpgrade() throws DotDataException {
        try {
            if (LocalTransaction.wrapReturn(this::addPortlet)) {
                CacheLocator.getLayoutCache().clearCache();
            }
        } catch (final DotDataException e) {
            throw e;
        } catch (final Exception e) {
            throw new DotDataException("Unable to add dotCDN to the Maintenance layout", e);
        }
    }

    private boolean hasCdnPortlet() throws DotDataException {
        return new DotConnect().setSQL(SQL_COUNT_CDN)
                .addParam(DOT_CDN.toString()).getInt("count") > 0;
    }

    private boolean addPortlet() throws DotDataException {
        if (hasCdnPortlet()) {
            return false;
        }

        final List<Map<String, Object>> layouts = new DotConnect().setSQL(SQL_FIND_LAYOUT)
                .addParam(MAINTENANCE.toString()).setMaxRows(1).loadObjectResults();
        if (layouts.isEmpty()) {
            Logger.warn(this, "No layout contains Maintenance; add dotCDN manually via Tools");
            return false;
        }

        final String layoutId = layouts.get(0).get("layout_id").toString();

        // Serialize clustered startup on the same deterministic layout, then recheck globally.
        new DotConnect().setSQL(SQL_LOCK_LAYOUT).addParam(layoutId).loadObjectResults();
        if (hasCdnPortlet()) {
            return false;
        }

        final int nextOrder = new DotConnect().setSQL(SQL_LAST_ORDER)
                .addParam(layoutId).getInt("portlet_order") + 1;
        new DotConnect().setSQL(SQL_INSERT)
                .addParam(UUIDUtil.uuid()).addParam(layoutId)
                .addParam(DOT_CDN.toString()).addParam(nextOrder).loadResult();

        Logger.info(this, "Added dotCDN to Maintenance layout: " + layoutId);
        return true;
    }
}
