package com.dotcms.rest.api.v1.page;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.dotcms.datagen.ContainerDataGen;
import com.dotcms.datagen.ContentTypeDataGen;
import com.dotcms.datagen.ContentletDataGen;
import com.dotcms.datagen.HTMLPageDataGen;
import com.dotcms.datagen.MultiTreeDataGen;
import com.dotcms.datagen.RoleDataGen;
import com.dotcms.datagen.SiteDataGen;
import com.dotcms.datagen.TemplateDataGen;
import com.dotcms.datagen.TemplateLayoutDataGen;
import com.dotcms.datagen.TestUserUtils;
import com.dotcms.datagen.UserDataGen;
import com.dotcms.datagen.VariantDataGen;
import com.dotcms.mock.request.FakeHttpRequest;
import com.dotcms.mock.request.MockAttributeRequest;
import com.dotcms.mock.request.MockSessionRequest;
import com.dotcms.util.IntegrationTestInitService;
import com.dotcms.variant.model.Variant;
import com.dotmarketing.beans.Host;
import com.dotmarketing.beans.Permission;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.PermissionAPI;
import com.dotmarketing.business.Permissionable;
import com.dotmarketing.business.Role;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.portlets.containers.model.Container;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.portlets.htmlpageasset.model.HTMLPageAsset;
import com.dotmarketing.portlets.templates.model.Template;
import com.dotmarketing.util.PageMode;
import com.liferay.portal.model.User;
import com.liferay.portal.util.WebKeys;
import java.util.List;
import javax.servlet.http.HttpServletRequest;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;

/**
 * What the editor is told before it saves a layout: which scopes are available and why not, how many
 * pages "every page" means, and how much content a delete takes away.
 */
public class PageLayoutScopeInfoTest {

    private static User systemUser;

    private Host site;
    private Container container;
    private Template template;
    private HTMLPageAsset page;
    private Role role;
    private User editor;

    @BeforeClass
    public static void prepare() throws Exception {
        IntegrationTestInitService.getInstance().init();
        systemUser = APILocator.systemUser();
    }

    /** One published template with one Container, used by one page that the editor may edit. */
    @Before
    public void createTemplateAndPage() throws Exception {
        site = new SiteDataGen().nextPersisted();
        container = new ContainerDataGen().site(site).nextPersisted();
        template = new TemplateDataGen().host(site).drawed(true).drawedBody(new TemplateLayoutDataGen()
                .addRow().addColumn(100).withContainer(container.getIdentifier(), "1").next()).nextPersisted();
        page = newPage();
        role = new RoleDataGen().nextPersisted();
        editor = new UserDataGen().roles(role, TestUserUtils.getBackendRole()).nextPersisted();
        grant(site, role, PermissionAPI.PERMISSION_READ);
        grant(page, role, PermissionAPI.PERMISSION_READ | PermissionAPI.PERMISSION_EDIT);
        grant(template, role, PermissionAPI.PERMISSION_READ | PermissionAPI.PERMISSION_EDIT
                | PermissionAPI.PERMISSION_PUBLISH);
    }

    /**
     * When: three pages use the template and the user can see only one
     * Should: count all three, and describe the version of the template the editor has to send back
     */
    @Test
    public void scope_countsPagesTheUserCannotSee() throws Exception {
        hide(newPage());
        hide(newPage());

        final LayoutScopeView scope = scope(page, editor);

        assertEquals(3, scope.pageCount());
        assertEquals(template.getIdentifier(), scope.templateId());
        assertEquals(template.getTitle(), scope.templateTitle());
        assertEquals(template.getInode(), scope.templateInode());
        assertFalse(scope.templateHasDraft());
        assertTrue(scope.page().available());
        assertTrue(scope.everyPage().available());
    }

    /**
     * When: a page has several versions and an experiment variant on the same template
     * Should: count it once
     */
    @Test
    public void scope_countsAPageOnce() throws Exception {
        final Variant variant = new VariantDataGen().nextPersisted();
        ContentletDataGen.publish(page);
        ContentletDataGen.createNewVersion(page, variant, null);

        assertEquals(1, scope(page, editor).pageCount());
    }

    /**
     * When: the template has changes that are not published yet
     * Should: say so, because "every page" publishes them too
     */
    @Test
    public void scope_reportsAnUnpublishedDraft() throws Exception {
        final Template draft = APILocator.getTemplateAPI()
                .findWorkingTemplate(template.getIdentifier(), systemUser, false);
        draft.setInode(null);
        TemplateDataGen.save(draft, site);

        assertTrue(scope(page, editor).templateHasDraft());
    }

    /**
     * When: the user may edit the template but not publish it
     * Should: offer only this page, with the reason
     */
    @Test
    public void scope_withoutPublishPermission_offersOnlyThisPage() throws Exception {
        grant(template, role, PermissionAPI.PERMISSION_READ | PermissionAPI.PERMISSION_EDIT);

        assertOnlyThisPage("NO_TEMPLATE_PERMISSION", scope(page, editor));
    }

    /**
     * When: the page is seen in an experiment variant
     * Should: offer only this page, with the reason
     */
    @Test
    public void scope_inAVariant_offersOnlyThisPage() throws Exception {
        final HTMLPageAsset variantPage = APILocator.getHTMLPageAssetAPI().fromContentlet(
                ContentletDataGen.createNewVersion(page, new VariantDataGen().nextPersisted(), null));

        assertOnlyThisPage("VARIANT", scope(variantPage, systemUser));
    }

    /**
     * When: the page already has its own layout
     * Should: offer only this page, with the reason
     */
    @Test
    public void scope_onAPageWithItsOwnLayout_offersOnlyThisPage() throws Exception {
        final HTMLPageAsset detached = PageResourceHelper.getInstance().saveTemplate(systemUser, page,
                new PageForm.Builder().hostId(site.getIdentifier()).layout(new TemplateLayoutDataGen()
                        .addRow().addColumn(100).withContainer(container.getIdentifier(), "1").next()).build());

        assertOnlyThisPage("OWN_LAYOUT", scope(detached, systemUser));
    }

    /**
     * When: the user may not edit the page
     * Should: refuse, so page counts are not given to people who cannot use them
     */
    @Test
    public void scope_withoutEditPermissionOnThePage_isRefused() throws Exception {
        grant(page, role, PermissionAPI.PERMISSION_READ);

        try {
            scope(page, editor);
            fail("A user who cannot edit the page must not get its scope information");
        } catch (final DotSecurityException e) {
            assertTrue(e.getMessage().contains(editor.getUserId()));
        }
    }

    /**
     * When: two pages have content in a Container that is about to be removed, one of them hidden from the
     * user, and a third page has none
     * Should: count the content and pages of both for "every page", and of one for "this page"
     */
    @Test
    public void impact_countsContentAndPagesForEachScope() throws Exception {
        final HTMLPageAsset hidden = newPage();
        hide(hidden);
        newPage();
        addContent(page, "1");
        addContent(page, "1");
        addContent(hidden, "1");
        addContent(page, "2");

        final LayoutImpactView everyPage = impact(LayoutScope.TEMPLATE);
        final LayoutImpactView thisPage = impact(LayoutScope.PAGE);

        assertEquals(2, everyPage.pages());
        assertEquals(3, everyPage.contents());
        assertEquals(1, thisPage.pages());
        assertEquals(2, thisPage.contents());
    }

    /**
     * When: the page has an unpublished version, and the user last looked at the live page
     * Should: change the unpublished version, as the scope information describes it
     */
    @Test
    public void pageToEdit_afterLookingAtTheLivePage_isTheWorkingVersion() throws Exception {
        ContentletDataGen.publish(page);
        final String liveInode = page.getInode();
        final String draftInode = ContentletDataGen.checkin(ContentletDataGen.checkout(page)).getInode();
        assertNotEquals(liveInode, draftInode);
        final HttpServletRequest request = new MockAttributeRequest(
                new MockSessionRequest(new FakeHttpRequest("localhost", "/").request()).request()).request();
        request.setAttribute(WebKeys.USER, editor);
        request.getSession().setAttribute(com.dotmarketing.util.WebKeys.PAGE_MODE_SESSION, PageMode.LIVE);
        assertEquals("The request is in live mode", PageMode.LIVE, PageMode.get(request));

        final PageResourceHelper helper = PageResourceHelper.getInstance();

        assertEquals(draftInode, helper.getPageToEdit(editor, page.getIdentifier(), request).getInode());
        assertEquals(draftInode, helper.findPageToRead(editor, page.getIdentifier(), request).getInode());
    }

    private static LayoutScopeView scope(final HTMLPageAsset of, final User user) throws Exception {
        return PageResourceHelper.getInstance().getLayoutScope(of, user);
    }

    /** What removing instance 1 of the Container takes away. */
    private LayoutImpactView impact(final LayoutScope scope) throws Exception {
        final LayoutImpactForm form = new LayoutImpactForm(scope,
                List.of(new LayoutImpactForm.ContainerInstance(container.getIdentifier(), "1")));
        return PageResourceHelper.getInstance().getLayoutImpact(page, form, editor);
    }

    private static void assertOnlyThisPage(final String reason, final LayoutScopeView scope) {
        assertTrue(scope.page().available());
        assertFalse(scope.everyPage().available());
        assertEquals(reason, scope.everyPage().reason().name());
    }

    private HTMLPageAsset newPage() {
        return new HTMLPageDataGen(site, template).nextPersisted();
    }

    private void addContent(final HTMLPageAsset toPage, final String instance) {
        final Contentlet contentlet = new ContentletDataGen(new ContentTypeDataGen().nextPersisted()).nextPersisted();
        new MultiTreeDataGen().setPage(toPage).setContainer(container).setInstanceID(instance)
                .setContentlet(contentlet).nextPersisted();
    }

    /** Gives the page permissions of its own that leave the editor out. */
    private static void hide(final HTMLPageAsset toHide) throws Exception {
        grant(toHide, new RoleDataGen().nextPersisted(), PermissionAPI.PERMISSION_READ);
    }

    private static void grant(final Permissionable asset, final Role toRole, final int permission)
            throws Exception {
        APILocator.getPermissionAPI().assignPermissions(
                List.of(new Permission(asset.getPermissionId(), toRole.getId(), permission, true)),
                asset, systemUser, false);
    }
}
