package com.dotmarketing.startup.runonce;

import static com.dotmarketing.startup.runonce.Task261203ReplaceLegacyUsersAndRolesPortletsInLayouts.ROLES_LEGACY_PORTLET_ID;
import static com.dotmarketing.startup.runonce.Task261203ReplaceLegacyUsersAndRolesPortletsInLayouts.USERS_LEGACY_PORTLET_ID;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.dotcms.util.IntegrationTestInitService;
import com.dotmarketing.common.db.DotConnect;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.util.PortletID;
import com.dotmarketing.util.UUIDUtil;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;

/**
 * Integration test for {@link Task261203ReplaceLegacyUsersAndRolesPortletsInLayouts}: a layout
 * listing the retired legacy Users or Roles &amp; Tools portlet gets Users or Roles in its place,
 * plus Tools after Roles; a layout that already lists the replacements just loses the legacy rows;
 * and a second run is harmless.
 *
 * <p>The task acts on every layout in the database, so any legacy row another test left behind is
 * set aside before each test and put back afterwards.</p>
 *
 * @author hassandotcms
 */
public class Task261203ReplaceLegacyUsersAndRolesPortletsInLayoutsTest {

    private static final String LAYOUT_ID = "task261203-layout";
    private static final String OTHER_LAYOUT_ID = "task261203-layout-with-replacements";

    private static final String USERS = PortletID.USERS.toString();
    private static final String ROLES = PortletID.ROLES.toString();
    private static final String TOOLS = PortletID.TOOLS.toString();

    /** Legacy rows outside this test's layouts, set aside while each test runs. */
    private final List<Map<String, Object>> setAsideLegacyRows = new ArrayList<>();

    @BeforeClass
    public static void prepare() throws Exception {
        IntegrationTestInitService.getInstance().init();
    }

    @Before
    public void createLayouts() throws DotDataException {
        setAsideLegacyRows.addAll(new DotConnect()
                .setSQL("select id, layout_id, portlet_id, portlet_order from cms_layouts_portlets where portlet_id in (?, ?)")
                .addParam(USERS_LEGACY_PORTLET_ID)
                .addParam(ROLES_LEGACY_PORTLET_ID)
                .loadObjectResults());
        new DotConnect()
                .setSQL("delete from cms_layouts_portlets where portlet_id in (?, ?)")
                .addParam(USERS_LEGACY_PORTLET_ID)
                .addParam(ROLES_LEGACY_PORTLET_ID)
                .loadResult();

        for (final String layoutId : List.of(LAYOUT_ID, OTHER_LAYOUT_ID)) {
            new DotConnect()
                    .setSQL("insert into cms_layout (id, layout_name, description, tab_order) values (?, ?, ?, ?)")
                    .addParam(layoutId)
                    .addParam("Task261203 " + layoutId)
                    .addParam("Layout used by Task261203ReplaceLegacyUsersAndRolesPortletsInLayoutsTest")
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
        for (final Map<String, Object> row : setAsideLegacyRows) {
            new DotConnect()
                    .setSQL("insert into cms_layouts_portlets (id, layout_id, portlet_id, portlet_order) values (?, ?, ?, ?)")
                    .addParam(row.get("id"))
                    .addParam(row.get("layout_id"))
                    .addParam(row.get("portlet_id"))
                    .addParam(Integer.parseInt(String.valueOf(row.get("portlet_order"))))
                    .loadResult();
        }
        setAsideLegacyRows.clear();
    }

    /**
     * Method to test: {@link Task261203ReplaceLegacyUsersAndRolesPortletsInLayouts#forceRun()}
     * Given Scenario: a layout lists the legacy Users portlet, then the legacy Roles portlet, then
     * neither
     * ExpectedResult: the task needs to run in the first two cases and not in the last
     */
    @Test
    public void forceRunIsTrueOnlyWhileALayoutListsALegacyPortlet() throws DotDataException {
        final Task261203ReplaceLegacyUsersAndRolesPortletsInLayouts task =
                new Task261203ReplaceLegacyUsersAndRolesPortletsInLayouts();

        insert(LAYOUT_ID, USERS_LEGACY_PORTLET_ID, 1);
        assertTrue(task.forceRun());

        delete(LAYOUT_ID, USERS_LEGACY_PORTLET_ID);
        insert(LAYOUT_ID, ROLES_LEGACY_PORTLET_ID, 1);
        assertTrue(task.forceRun());

        delete(LAYOUT_ID, ROLES_LEGACY_PORTLET_ID);
        insert(LAYOUT_ID, USERS, 1);
        assertFalse(task.forceRun());
    }

    /**
     * Method to test: {@link Task261203ReplaceLegacyUsersAndRolesPortletsInLayouts#executeUpgrade()}
     * Given Scenario: one layout lists both legacy portlets and neither replacement, another lists
     * each legacy portlet next to its replacement and Tools
     * ExpectedResult: the first gets Users and Roles at the positions the legacy rows had and Tools
     * right after Roles; the second keeps a single Users, Roles and Tools row; no legacy row is
     * left; and running the task again changes nothing
     */
    @Test
    public void executeUpgradeReplacesLegacyPortlets() throws Exception {
        insert(LAYOUT_ID, "content", 1);
        insert(LAYOUT_ID, USERS_LEGACY_PORTLET_ID, 2);
        insert(LAYOUT_ID, ROLES_LEGACY_PORTLET_ID, 3);

        insert(OTHER_LAYOUT_ID, USERS_LEGACY_PORTLET_ID, 1);
        insert(OTHER_LAYOUT_ID, USERS, 2);
        insert(OTHER_LAYOUT_ID, ROLES_LEGACY_PORTLET_ID, 3);
        insert(OTHER_LAYOUT_ID, ROLES, 4);
        insert(OTHER_LAYOUT_ID, TOOLS, 5);

        final Task261203ReplaceLegacyUsersAndRolesPortletsInLayouts task =
                new Task261203ReplaceLegacyUsersAndRolesPortletsInLayouts();
        task.executeUpgrade();
        task.executeUpgrade();

        assertEquals(0, count(LAYOUT_ID, USERS_LEGACY_PORTLET_ID));
        assertEquals(0, count(LAYOUT_ID, ROLES_LEGACY_PORTLET_ID));
        assertEquals(1, order(LAYOUT_ID, "content"));
        assertEquals(2, order(LAYOUT_ID, USERS));
        assertEquals(3, order(LAYOUT_ID, ROLES));
        assertEquals(1, count(LAYOUT_ID, TOOLS));
        assertEquals(4, order(LAYOUT_ID, TOOLS));

        assertEquals(0, count(OTHER_LAYOUT_ID, USERS_LEGACY_PORTLET_ID));
        assertEquals(0, count(OTHER_LAYOUT_ID, ROLES_LEGACY_PORTLET_ID));
        assertEquals(1, count(OTHER_LAYOUT_ID, USERS));
        assertEquals(1, count(OTHER_LAYOUT_ID, ROLES));
        assertEquals(1, count(OTHER_LAYOUT_ID, TOOLS));
        assertEquals(5, order(OTHER_LAYOUT_ID, TOOLS));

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
