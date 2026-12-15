package com.dotmarketing.startup.runonce;

import com.dotcms.cdn.workflow.DotCDNInvalidateActionlet;
import com.dotmarketing.business.CacheLocator;
import com.dotmarketing.common.db.DotConnect;
import com.dotmarketing.db.HibernateUtil;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.startup.StartupTask;

/** Move saved purge steps to core before OSGi cleanup deletes the plugin's action classes. */
public class Task261215MigrateDotCDNActionlets implements StartupTask {

    private static final String PLUGIN_CLASS = "com.dotcms.cloud.cdn.workflow.DotCDNInvalidateActionlet";

    /** The startup executor checks the database version; the update skips unrelated steps. */
    @Override
    public boolean forceRun() {
        return true;
    }

    /** Keep each step's ID so its existing parameters stay attached. */
    @Override
    public void executeUpgrade() throws DotDataException {
        final int migrated = new DotConnect().executeUpdate(
                "UPDATE workflow_action_class SET clazz = ? WHERE clazz = ?",
                DotCDNInvalidateActionlet.class.getCanonicalName(), PLUGIN_CLASS);

        if (migrated > 0) {
            HibernateUtil.addSyncCommitListener(() -> CacheLocator.getWorkFlowCache().clearCache());
        }
    }
}
