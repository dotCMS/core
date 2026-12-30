package com.dotcms.rest.api.v1.page;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.dotcms.datagen.ContainerDataGen;
import com.dotcms.datagen.ContentletDataGen;
import com.dotcms.datagen.HTMLPageDataGen;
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
 * What the editor is told before it saves a layout: which template the page takes its layout from,
 * how many pages use it, and which scopes are available and why not.
 */
public class PageLayoutReferenceTest {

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
    public void reference_countsPagesTheUserCannotSee() throws Exception {
        hide(newPage());
        hide(newPage());

        final LayoutReferenceView reference = reference(page, editor);

        assertEquals(3, reference.pageCount());
        assertEquals(template.getIdentifier(), reference.templateId());
        assertEquals(template.getTitle(), reference.templateTitle());
        assertEquals(template.getInode(), reference.templateInode());
        assertFalse(reference.templateHasDraft());
        assertTrue(reference.page().available());
        assertTrue(reference.everyPage().available());
    }

    /**
     * When: a page has several versions and an experiment variant on the same template
     * Should: count it once
     */
    @Test
    public void reference_countsAPageOnce() throws Exception {
        final Variant variant = new VariantDataGen().nextPersisted();
        ContentletDataGen.publish(page);
        ContentletDataGen.createNewVersion(page, variant, null);

        assertEquals(1, reference(page, editor).pageCount());
    }

    /**
     * When: the template has changes that are not published yet
     * Should: say so, because "every page" publishes them too
     */
    @Test
    public void reference_reportsAnUnpublishedDraft() throws Exception {
        final Template draft = APILocator.getTemplateAPI()
                .findWorkingTemplate(template.getIdentifier(), systemUser, false);
        draft.setInode(null);
        TemplateDataGen.save(draft, site);

        assertTrue(reference(page, editor).templateHasDraft());
    }

    /**
     * When: the user may edit the template but not publish it
     * Should: offer only this page, with the reason
     */
    @Test
    public void reference_withoutPublishPermission_offersOnlyThisPage() throws Exception {
        grant(template, role, PermissionAPI.PERMISSION_READ | PermissionAPI.PERMISSION_EDIT);

        assertOnlyThisPage("NO_TEMPLATE_PERMISSION", reference(page, editor));
    }

    /**
     * When: the page is seen in an experiment variant
     * Should: offer only this page, with the reason
     */
    @Test
    public void reference_inAVariant_offersOnlyThisPage() throws Exception {
        final HTMLPageAsset variantPage = APILocator.getHTMLPageAssetAPI().fromContentlet(
                ContentletDataGen.createNewVersion(page, new VariantDataGen().nextPersisted(), null));

        assertOnlyThisPage("VARIANT", reference(variantPage, systemUser));
    }

    /**
     * When: the page already has its own layout
     * Should: offer only this page, with the reason
     */
    @Test
    public void reference_onAPageWithItsOwnLayout_offersOnlyThisPage() throws Exception {
        final HTMLPageAsset detached = PageResourceHelper.getInstance().saveTemplate(systemUser, page,
                new PageForm.Builder().hostId(site.getIdentifier()).layout(new TemplateLayoutDataGen()
                        .addRow().addColumn(100).withContainer(container.getIdentifier(), "1").next()).build());

        assertOnlyThisPage("OWN_LAYOUT", reference(detached, systemUser));
    }

    /**
     * When: the user may not edit the page
     * Should: refuse, so page counts are not given to people who cannot use them
     */
    @Test
    public void reference_withoutEditPermissionOnThePage_isRefused() throws Exception {
        grant(page, role, PermissionAPI.PERMISSION_READ);

        try {
            reference(page, editor);
            fail("A user who cannot edit the page must not get its layout reference");
        } catch (final DotSecurityException e) {
            assertTrue(e.getMessage().contains(editor.getUserId()));
        }
    }

    /**
     * When: the page has an unpublished version, and the user last looked at the live page
     * Should: change the unpublished version, as the layout reference describes it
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

    private static LayoutReferenceView reference(final HTMLPageAsset of, final User user) throws Exception {
        return PageResourceHelper.getInstance().getLayoutReference(of, user);
    }

    private static void assertOnlyThisPage(final String reason, final LayoutReferenceView reference) {
        assertTrue(reference.page().available());
        assertFalse(reference.everyPage().available());
        assertEquals(reason, reference.everyPage().reason().name());
    }

    private HTMLPageAsset newPage() {
        return new HTMLPageDataGen(site, template).nextPersisted();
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
