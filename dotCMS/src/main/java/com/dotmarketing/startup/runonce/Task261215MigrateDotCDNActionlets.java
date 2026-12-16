package com.dotmarketing.startup.runonce;

import com.dotcms.cdn.workflow.DotCDNInvalidateActionlet;
import com.dotmarketing.business.CacheLocator;
import com.dotmarketing.common.db.DotConnect;
import com.dotmarketing.db.HibernateUtil;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.startup.StartupTask;
import com.dotmarketing.util.PortletID;

/** Transfer the plugin's saved purge steps and Tools entry to core without OSGi cleanup. */
public class Task261215MigrateDotCDNActionlets implements StartupTask {

    private static final String PLUGIN_CLASS = "com.dotcms.cloud.cdn.workflow.DotCDNInvalidateActionlet";

    /** The startup executor checks the database version; the update skips unrelated steps. */
    @Override
    public boolean forceRun() {
        return true;
    }

    /** Keep step IDs and portlet assignments so existing settings stay attached. */
    @Override
    public void executeUpgrade() throws DotDataException {
        final int migrated = new DotConnect().executeUpdate(
                "UPDATE workflow_action_class SET clazz = ? WHERE clazz = ?",
                DotCDNInvalidateActionlet.class.getCanonicalName(), PLUGIN_CLASS);

        if (migrated > 0) {
            HibernateUtil.addSyncCommitListener(() -> CacheLocator.getWorkFlowCache().clearCache());
        }

        // Only remove the JSP override. PortletAPI.deletePortlet also deletes layouts and preferences.
        final int removed = new DotConnect().executeUpdate(
                "DELETE FROM portlet WHERE portletid = ? AND defaultpreferences LIKE ?",
                PortletID.DOT_CDN.toString(), "%<value>/ext/dotcdn.jsp</value>%");
        if (removed > 0) {
            HibernateUtil.addSyncCommitListener(() -> CacheLocator.getPortletCache().clearCache());
        }
    }
}
