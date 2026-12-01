package com.dotmarketing.startup.runonce;

import static com.dotmarketing.startup.runonce.Task261202ReplaceLanguagesPortletWithLocalesInLayouts.LANGUAGES_PORTLET_ID;
import static com.dotmarketing.startup.runonce.Task261202ReplaceLanguagesPortletWithLocalesInLayouts.LOCALES_PORTLET_ID;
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
 * Integration test for {@link Task261202ReplaceLanguagesPortletWithLocalesInLayouts}: a layout
 * listing the retired Languages portlet gets Locales in its place, a layout that already lists
 * Locales just loses the Languages row, and a second run is harmless.
 *
 * @author hassandotcms
 */
public class Task261202ReplaceLanguagesPortletWithLocalesInLayoutsTest {

    private static final String LAYOUT_ID = "task261202-layout";
    private static final String OTHER_LAYOUT_ID = "task261202-layout-with-locales";

    @BeforeClass
    public static void prepare() throws Exception {
        IntegrationTestInitService.getInstance().init();
    }

    @Before
    public void createLayouts() throws DotDataException {
        for (final String layoutId : List.of(LAYOUT_ID, OTHER_LAYOUT_ID)) {
            new DotConnect()
                    .setSQL("insert into cms_layout (id, layout_name, description, tab_order) values (?, ?, ?, ?)")
                    .addParam(layoutId)
                    .addParam("Task261202 " + layoutId)
                    .addParam("Layout used by Task261202ReplaceLanguagesPortletWithLocalesInLayoutsTest")
                    .addParam(0)
                    .loadResult();
        }
    }

    @After
    public void cleanUp() throws DotDataException {
        for (final String layoutId : List.of(LAYOUT_ID, OTHER_LAYOUT_ID)) {
            new DotConnect()
                    .setSQL("delete from cms_layouts_portlets where layout_id = ?")
                    .addParam(layoutId)
                    .loadResult();
            new DotConnect()
                    .setSQL("delete from cms_layout where id = ?")
                    .addParam(layoutId)
                    .loadResult();
        }
    }

    /**
     * Method to test: {@link Task261202ReplaceLanguagesPortletWithLocalesInLayouts#forceRun()}
     * Given Scenario: a layout lists the Languages portlet, then only Locales
     * ExpectedResult: the task needs to run in the first case and not in the second
     */
    @Test
    public void forceRunIsTrueOnlyWhileALayoutListsLanguages() throws DotDataException {
        final Task261202ReplaceLanguagesPortletWithLocalesInLayouts task =
                new Task261202ReplaceLanguagesPortletWithLocalesInLayouts();

        insert(LAYOUT_ID, LANGUAGES_PORTLET_ID, 1);
        assertTrue(task.forceRun());

        delete(LAYOUT_ID, LANGUAGES_PORTLET_ID);
        insert(LAYOUT_ID, LOCALES_PORTLET_ID, 1);
        assertFalse(task.forceRun());
    }

    /**
     * Method to test: {@link Task261202ReplaceLanguagesPortletWithLocalesInLayouts#executeUpgrade()}
     * Given Scenario: one layout lists Languages without Locales, another lists both
     * ExpectedResult: the first gets Locales at the position Languages had, the second keeps its
     * single Locales row, no Languages row is left, and running the task again changes nothing
     */
    @Test
    public void executeUpgradeReplacesLanguagesWithLocales() throws Exception {
        insert(LAYOUT_ID, "content", 1);
        insert(LAYOUT_ID, LANGUAGES_PORTLET_ID, 2);
        insert(OTHER_LAYOUT_ID, LANGUAGES_PORTLET_ID, 1);
        insert(OTHER_LAYOUT_ID, LOCALES_PORTLET_ID, 2);

        final Task261202ReplaceLanguagesPortletWithLocalesInLayouts task =
                new Task261202ReplaceLanguagesPortletWithLocalesInLayouts();
        task.executeUpgrade();
        task.executeUpgrade();

        assertEquals(0, count(LAYOUT_ID, LANGUAGES_PORTLET_ID));
        assertEquals(1, count(LAYOUT_ID, LOCALES_PORTLET_ID));
        assertEquals(2, order(LAYOUT_ID, LOCALES_PORTLET_ID));
        assertEquals(1, count(LAYOUT_ID, "content"));

        assertEquals(0, count(OTHER_LAYOUT_ID, LANGUAGES_PORTLET_ID));
        assertEquals(1, count(OTHER_LAYOUT_ID, LOCALES_PORTLET_ID));
        assertFalse(task.forceRun());
    }

    private static void insert(final String layoutId, final String portletId, final int order)
            throws DotDataException {
        new DotConnect()
                .setSQL("insert into cms_layouts_portlets (id, layout_id, portlet_id, portlet_order) values (?, ?, ?, ?)")
                .addParam(UUIDUtil.uuid())
                .addParam(layoutId)
                .addParam(portletId)
                .addParam(order)
                .loadResult();
    }

    private static void delete(final String layoutId, final String portletId) throws DotDataException {
        new DotConnect()
                .setSQL("delete from cms_layouts_portlets where layout_id = ? and portlet_id = ?")
                .addParam(layoutId)
                .addParam(portletId)
                .loadResult();
    }

    private static int count(final String layoutId, final String portletId) throws DotDataException {
        return new DotConnect()
                .setSQL("select count(*) as count from cms_layouts_portlets where layout_id = ? and portlet_id = ?")
                .addParam(layoutId)
                .addParam(portletId)
                .getInt("count");
    }

    private static int order(final String layoutId, final String portletId) throws DotDataException {
        return new DotConnect()
                .setSQL("select portlet_order from cms_layouts_portlets where layout_id = ? and portlet_id = ?")
                .addParam(layoutId)
                .addParam(portletId)
                .getInt("portlet_order");
    }
}
