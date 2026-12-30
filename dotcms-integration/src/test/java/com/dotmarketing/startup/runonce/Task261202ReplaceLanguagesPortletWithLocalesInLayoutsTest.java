package com.dotmarketing.startup.runonce;

import static com.dotmarketing.startup.runonce.Task261202ReplaceLanguagesPortletWithLocalesInLayouts.LANGUAGES_PORTLET_ID;
import static com.dotmarketing.startup.runonce.Task261202ReplaceLanguagesPortletWithLocalesInLayouts.LOCALES_PORTLET_ID;
import static com.dotmarketing.startup.runonce.Task241016AddCustomLanguageVariablesPortletToLayout.LANGUAGE_VARIABLES_CT_VAR_NAME;
import static com.dotmarketing.startup.runonce.Task241016AddCustomLanguageVariablesPortletToLayout.LANGUAGE_VARIABLES_PORTLET_ID;
import static com.dotmarketing.startup.runonce.Task241016AddCustomLanguageVariablesPortletToLayout.LANGUAGE_VARIABLES_PORTLET_NAME;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.dotcms.util.IntegrationTestInitService;
import com.dotmarketing.business.FactoryLocator;
import com.dotmarketing.common.db.DotConnect;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.util.UUIDUtil;
import com.liferay.portal.model.Portlet;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.After;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;

/**
 * Integration test for {@link Task261202ReplaceLanguagesPortletWithLocalesInLayouts}: a layout
 * listing the retired Languages portlet gets Locales in its place, a layout that already lists
 * Locales just loses the Languages row, a layout that gets Locales also gets Language Variables
 * once, and a second run is harmless.
 *
 * <p>The task acts on every layout in the database, so any Languages row another test or the
 * starter left behind is set aside before each test and put back afterwards.</p>
 *
 * @author hassandotcms
 */
public class Task261202ReplaceLanguagesPortletWithLocalesInLayoutsTest {

    private static final String LAYOUT_ID = "task261202-layout";
    private static final String OTHER_LAYOUT_ID = "task261202-layout-with-locales";

    /** Languages rows outside this test's layouts, set aside while each test runs. */
    private final List<Map<String, Object>> setAsideLanguagesRows = new ArrayList<>();

    /** Whether this test created the Language Variables tool, so it removes it afterwards. */
    private static boolean createdLanguageVariablesPortlet;

    @BeforeClass
    public static void prepare() throws Exception {
        IntegrationTestInitService.getInstance().init();
        final int stored = new DotConnect()
                .setSQL("select count(*) as count from portlet where portletid = ?")
                .addParam(LANGUAGE_VARIABLES_PORTLET_ID)
                .getInt("count");
        if (stored == 0) {
            FactoryLocator.getPortletFactory().insertPortlet(new Portlet(LANGUAGE_VARIABLES_PORTLET_ID,
                    "SHARED_KEY", "com.liferay.portlet.StrutsPortlet", Map.of(
                            "name", LANGUAGE_VARIABLES_PORTLET_NAME,
                            "baseTypes", "",
                            "dataViewMode", "list",
                            "view-action", "/ext/contentlet/view_contentlets",
                            "portletSource", "db",
                            "contentTypes", LANGUAGE_VARIABLES_CT_VAR_NAME)));
            createdLanguageVariablesPortlet = true;
        }
    }

    @AfterClass
    public static void removeCreatedPortlet() throws DotDataException {
        if (createdLanguageVariablesPortlet) {
            FactoryLocator.getPortletFactory().deletePortlet(LANGUAGE_VARIABLES_PORTLET_ID);
        }
    }

    @Before
    public void createLayouts() throws DotDataException {
        setAsideLanguagesRows.addAll(new DotConnect()
                .setSQL("select id, layout_id, portlet_order from cms_layouts_portlets where portlet_id = ?")
                .addParam(LANGUAGES_PORTLET_ID)
                .loadObjectResults());
        new DotConnect()
                .setSQL("delete from cms_layouts_portlets where portlet_id = ?")
                .addParam(LANGUAGES_PORTLET_ID)
                .loadResult();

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
        for (final Map<String, Object> row : setAsideLanguagesRows) {
            new DotConnect()
                    .setSQL("insert into cms_layouts_portlets (id, layout_id, portlet_id, portlet_order) values (?, ?, ?, ?)")
                    .addParam(row.get("id"))
                    .addParam(row.get("layout_id"))
                    .addParam(LANGUAGES_PORTLET_ID)
                    .addParam(Integer.parseInt(String.valueOf(row.get("portlet_order"))))
                    .loadResult();
        }
        setAsideLanguagesRows.clear();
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
     * ExpectedResult: the first gets Locales at the position Languages had and Language Variables
     * after its last tool, the second keeps its single Locales row and gets no Language Variables,
     * no Languages row is left, and running the task again changes nothing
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
        assertEquals(1, count(LAYOUT_ID, LANGUAGE_VARIABLES_PORTLET_ID));
        assertEquals(3, order(LAYOUT_ID, LANGUAGE_VARIABLES_PORTLET_ID));

        assertEquals(0, count(OTHER_LAYOUT_ID, LANGUAGES_PORTLET_ID));
        assertEquals(1, count(OTHER_LAYOUT_ID, LOCALES_PORTLET_ID));
        assertEquals(0, count(OTHER_LAYOUT_ID, LANGUAGE_VARIABLES_PORTLET_ID));
        assertFalse(task.forceRun());
    }

    /**
     * Method to test: {@link Task261202ReplaceLanguagesPortletWithLocalesInLayouts#executeUpgrade()}
     * Given Scenario: a layout lists Languages and already lists Language Variables
     * ExpectedResult: Languages becomes Locales and Language Variables is not added a second time,
     * so the upgrade does not break the one-row-per-portlet rule of the layout
     */
    @Test
    public void executeUpgradeKeepsAnExistingLanguageVariablesRow() throws Exception {
        insert(LAYOUT_ID, LANGUAGES_PORTLET_ID, 1);
        insert(LAYOUT_ID, LANGUAGE_VARIABLES_PORTLET_ID, 2);

        new Task261202ReplaceLanguagesPortletWithLocalesInLayouts().executeUpgrade();

        assertEquals(0, count(LAYOUT_ID, LANGUAGES_PORTLET_ID));
        assertEquals(1, order(LAYOUT_ID, LOCALES_PORTLET_ID));
        assertEquals(1, count(LAYOUT_ID, LANGUAGE_VARIABLES_PORTLET_ID));
        assertEquals(2, order(LAYOUT_ID, LANGUAGE_VARIABLES_PORTLET_ID));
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
