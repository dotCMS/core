package com.dotmarketing.startup.runonce;

import static com.dotmarketing.portlets.workflows.business.SystemWorkflowConstants.WORKFLOW_SAVE_ACTION_ID;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import com.dotcms.cdn.workflow.DotCDNInvalidateActionlet;
import com.dotcms.util.IntegrationTestInitService;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.common.db.DotConnect;
import com.dotmarketing.db.LocalTransaction;
import com.dotmarketing.portlets.workflows.business.WorkflowSQL;
import com.dotmarketing.util.TaskLocatorUtil;
import com.dotmarketing.util.UUIDGenerator;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

public class Task261215MigrateDotCDNActionletsTest {

    private static final String PLUGIN_CLASS = "com.dotcms.cloud.cdn.workflow.DotCDNInvalidateActionlet";
    private static final String STEP_ID = UUIDGenerator.generateUuid();
    private static final String PARAM_ID = UUIDGenerator.generateUuid();
    private static final String PURGE_KEY = "purgeUrl";
    private static final String PURGE_URL = "/products";
    private static final int STEP_ORDER = 7;

    /** Recreate a saved step without installing the old OSGi bundle. */
    @BeforeClass
    public static void prepare() throws Exception {
        IntegrationTestInitService.getInstance().init();
        final DotConnect db = new DotConnect();
        db.executeUpdate(WorkflowSQL.INSERT_ACTION_CLASS, STEP_ID, WORKFLOW_SAVE_ACTION_ID,
                "dotCDN Purge", STEP_ORDER, PLUGIN_CLASS);
        db.executeUpdate(WorkflowSQL.INSERT_ACTION_CLASS_PARAM, PARAM_ID, STEP_ID, PURGE_KEY, PURGE_URL);
    }

    /** Remove only the rows created by this test. */
    @AfterClass
    public static void cleanup() throws Exception {
        final DotConnect db = new DotConnect();
        db.executeUpdate(WorkflowSQL.DELETE_ACTION_CLASS_PARAM_BY_ID, PARAM_ID);
        db.executeUpdate(WorkflowSQL.DELETE_ACTION_CLASS, STEP_ID);
    }

    /** The core actionlet must inherit the existing workflow step and its parameters. */
    @Test
    public void preservesSavedPurgeStep() throws Exception {
        final var task = new Task261215MigrateDotCDNActionlets();
        assertTrue(TaskLocatorUtil.getStartupRunOnceTaskClasses().contains(task.getClass()));
        assertTrue(task.forceRun());
        LocalTransaction.wrap(task::executeUpgrade);

        final var workflows = APILocator.getWorkflowAPI();
        final var step = workflows.findActionClass(STEP_ID);
        assertNotNull(step);
        assertEquals(DotCDNInvalidateActionlet.class.getCanonicalName(), step.getClazz());
        assertEquals(WORKFLOW_SAVE_ACTION_ID, step.getActionId());
        assertEquals(STEP_ORDER, step.getOrder());

        final var parameter = workflows.findParamsForActionClass(step).get(PURGE_KEY);
        assertNotNull(parameter);
        assertEquals(PARAM_ID, parameter.getId());
        assertEquals(PURGE_URL, parameter.getValue());
    }
}
