package com.dotmarketing.startup.runonce;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.dotcms.util.IntegrationTestInitService;
import com.dotmarketing.common.db.DotConnect;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.util.UUIDUtil;
import java.util.List;
import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;

/**
 * Integration test for {@link Task261201RemoveRetiredAdminToolPortletsFromLayouts}: every retired
 * admin tool portlet is removed from layouts, the Angular portlets that replaced them are left
 * alone, and a second run is harmless.
 *
 * @author hassandotcms
 */
public class Task261201RemoveRetiredAdminToolPortletsFromLayoutsTest {

    private static final String LAYOUT_ID = "task261201-layout";
    private static final List<String> ANGULAR_PORTLET_IDS =
            List.of("tags", "plugins", "velocity_playground", "dotai");

    @BeforeClass
    public static void prepare() throws Exception {
        IntegrationTestInitService.getInstance().init();
    }

    @Before
    public void createLayout() throws DotDataException {
        new DotConnect()
                .setSQL("insert into cms_layout (id, layout_name, description, tab_order) values (?, ?, ?, ?)")
                .addParam(LAYOUT_ID)
                .addParam("Task261201 test layout")
                .addParam("Layout used by Task261201RemoveRetiredAdminToolPortletsFromLayoutsTest")
                .addParam(0)
                .loadResult();
    }

    @After
    public void cleanUp() throws DotDataException {
        new DotConnect()
                .setSQL("delete from cms_layouts_portlets where layout_id = ?")
                .addParam(LAYOUT_ID)
                .loadResult();
        new DotConnect()
                .setSQL("delete from cms_layout where id = ?")
                .addParam(LAYOUT_ID)
                .loadResult();
    }

    /**
     * Method to test: {@link Task261201RemoveRetiredAdminToolPortletsFromLayouts#forceRun()}
     * Given Scenario: a layout lists one retired portlet at a time
     * ExpectedResult: the task needs to run for each of them
     */
    @Test
    public void forceRunIsTrueForEachRetiredPortlet() throws DotDataException {
        final Task261201RemoveRetiredAdminToolPortletsFromLayouts task =
                new Task261201RemoveRetiredAdminToolPortletsFromLayouts();
        for (final String portletId : Task261201RemoveRetiredAdminToolPortletsFromLayouts.RETIRED_PORTLET_IDS) {
            insert(portletId);
            assertTrue("forceRun should be true when a layout lists " + portletId, task.forceRun());
            delete(portletId);
        }
    }

    /**
     * Method to test: {@link Task261201RemoveRetiredAdminToolPortletsFromLayouts#forceRun()}
     * Given Scenario: a layout lists only the Angular portlets
     * ExpectedResult: the task has nothing to do
     */
    @Test
    public void forceRunIsFalseWhenOnlyAngularPortletsAreListed() throws DotDataException {
        for (final String portletId : ANGULAR_PORTLET_IDS) {
            insert(portletId);
        }

        assertFalse(new Task261201RemoveRetiredAdminToolPortletsFromLayouts().forceRun());
    }

    /**
     * Method to test: {@link Task261201RemoveRetiredAdminToolPortletsFromLayouts#executeUpgrade()}
     * Given Scenario: a layout lists every retired portlet and every Angular portlet
     * ExpectedResult: only the retired rows are deleted, and running the task again changes nothing
     */
    @Test
    public void executeUpgradeRemovesOnlyTheRetiredPortlets() throws Exception {
        for (final String portletId : Task261201RemoveRetiredAdminToolPortletsFromLayouts.RETIRED_PORTLET_IDS) {
            insert(portletId);
        }
        for (final String portletId : ANGULAR_PORTLET_IDS) {
            insert(portletId);
        }

        final Task261201RemoveRetiredAdminToolPortletsFromLayouts task =
                new Task261201RemoveRetiredAdminToolPortletsFromLayouts();
        task.executeUpgrade();
        task.executeUpgrade();

        for (final String portletId : Task261201RemoveRetiredAdminToolPortletsFromLayouts.RETIRED_PORTLET_IDS) {
            assertEquals(portletId + " should be removed", 0, count(portletId));
        }
        for (final String portletId : ANGULAR_PORTLET_IDS) {
            assertEquals(portletId + " should be kept", 1, count(portletId));
        }
        assertFalse(task.forceRun());
    }

    private static void insert(final String portletId) throws DotDataException {
        new DotConnect()
                .setSQL("insert into cms_layouts_portlets (id, layout_id, portlet_id, portlet_order) values (?, ?, ?, ?)")
                .addParam(UUIDUtil.uuid())
                .addParam(LAYOUT_ID)
                .addParam(portletId)
                .addParam(1)
                .loadResult();
    }

    private static void delete(final String portletId) throws DotDataException {
        new DotConnect()
                .setSQL("delete from cms_layouts_portlets where layout_id = ? and portlet_id = ?")
                .addParam(LAYOUT_ID)
                .addParam(portletId)
                .loadResult();
    }

    private static int count(final String portletId) throws DotDataException {
        return new DotConnect()
                .setSQL("select count(*) as count from cms_layouts_portlets where layout_id = ? and portlet_id = ?")
                .addParam(LAYOUT_ID)
                .addParam(portletId)
                .getInt("count");
    }
}
