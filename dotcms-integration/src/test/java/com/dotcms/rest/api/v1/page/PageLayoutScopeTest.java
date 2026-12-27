package com.dotcms.rest.api.v1.page;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.dotcms.datagen.ContainerDataGen;
import com.dotcms.datagen.ContentTypeDataGen;
import com.dotcms.datagen.ContentletDataGen;
import com.dotcms.datagen.HTMLPageDataGen;
import com.dotcms.datagen.LanguageDataGen;
import com.dotcms.datagen.MultiTreeDataGen;
import com.dotcms.datagen.PersonaDataGen;
import com.dotcms.datagen.RoleDataGen;
import com.dotcms.datagen.SiteDataGen;
import com.dotcms.datagen.TemplateDataGen;
import com.dotcms.datagen.TemplateLayoutDataGen;
import com.dotcms.datagen.TestUserUtils;
import com.dotcms.datagen.UserDataGen;
import com.dotcms.datagen.VariantDataGen;
import com.dotcms.rendering.velocity.viewtools.DotTemplateTool;
import com.dotcms.rest.exception.BadRequestException;
import com.dotcms.rest.exception.ConflictException;
import com.dotcms.util.IntegrationTestInitService;
import com.dotcms.variant.VariantAPI;
import com.dotcms.variant.model.Variant;
import com.dotmarketing.beans.Host;
import com.dotmarketing.beans.MultiTree;
import com.dotmarketing.beans.Permission;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.Permissionable;
import com.dotmarketing.business.PermissionAPI;
import com.dotmarketing.business.Role;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.portlets.containers.model.Container;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.portlets.htmlpageasset.business.HTMLPageAssetAPI;
import com.dotmarketing.portlets.htmlpageasset.model.HTMLPageAsset;
import com.dotmarketing.portlets.languagesmanager.model.Language;
import com.dotmarketing.portlets.personas.model.Persona;
import com.dotmarketing.portlets.templates.design.bean.TemplateLayout;
import com.dotmarketing.portlets.templates.model.Template;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.liferay.portal.model.User;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;

/**
 * Saving a page's layout for that page alone, or for every page that uses its template.
 * <p>
 * Every test starts from one published template with a single row holding one Container, instance 1.
 * The layout change adds a new row with a second instance of that Container on top, so the content of
 * instance 1 has to end up in instance 2. If it stays in instance 1, it is shown in the wrong row.
 */
public class PageLayoutScopeTest {

    private static final String BEFORE = "1";
    private static final String AFTER = "2";
    private static final int READ_EDIT_PUBLISH = PermissionAPI.PERMISSION_READ | PermissionAPI.PERMISSION_EDIT
            | PermissionAPI.PERMISSION_PUBLISH;

    private static User systemUser;

    private Host site;
    private Container container;
    private Template template;
    private HTMLPageAsset page;
    private Contentlet content;

    @BeforeClass
    public static void prepare() throws Exception {
        IntegrationTestInitService.getInstance().init();
        systemUser = APILocator.systemUser();
    }

    @Before
    public void createTemplateAndPage() {
        site = new SiteDataGen().nextPersisted();
        container = new ContainerDataGen().site(site).nextPersisted();
        template = new TemplateDataGen().host(site).drawed(true).drawedBody(oneRow()).nextPersisted();
        page = newPage(template);
        content = addContent(page, VariantAPI.DEFAULT_VARIANT, MultiTree.DOT_PERSONALIZATION_DEFAULT);
    }

    /**
     * When: the layout is saved without saying which scope it is for, as clients do today
     * Should: give the page its own layout and leave the template and the other pages alone
     */
    @Test
    public void withoutScope_onlyThisPageChanges() throws Exception {
        final HTMLPageAsset otherPage = newPage(template);
        final Contentlet otherContent = addContent(otherPage);

        final HTMLPageAsset saved = save(page, "{}", systemUser);

        assertNotEquals("The page has its own layout", template.getIdentifier(), saved.getTemplateId());
        assertEquals(1, rowsOf(working(template)));
        assertEquals(AFTER, instanceOf(page, content));
        assertEquals(BEFORE, instanceOf(otherPage, otherContent));
    }

    /**
     * When: the layout is saved for this page
     * Should: give the page its own layout and leave the template and the other pages alone
     */
    @Test
    public void pageScope_onlyThisPageChanges() throws Exception {
        final HTMLPageAsset otherPage = newPage(template);
        final Contentlet otherContent = addContent(otherPage);

        final HTMLPageAsset saved = save(page, "{\"scope\":\"PAGE\"}", systemUser);

        assertNotEquals("The page has its own layout", template.getIdentifier(), saved.getTemplateId());
        assertEquals(1, rowsOf(working(template)));
        assertEquals(AFTER, instanceOf(page, content));
        assertEquals(BEFORE, instanceOf(otherPage, otherContent));
    }

    /**
     * When: a page has its own layout, and an experiment variant of it still shares that layout
     * Should: change the layout of the variant alone
     */
    @Test
    public void pageScope_inAVariant_leavesTheOriginalAlone() throws Exception {
        final Template own = new TemplateDataGen().host(site).title(Template.ANONYMOUS_PREFIX + "own")
                .drawed(true).drawedBody(oneRow()).nextPersisted();
        final HTMLPageAsset original = newPage(own);
        final Contentlet originalContent = addContent(original);
        final HTMLPageAsset variantPage = APILocator.getHTMLPageAssetAPI().fromContentlet(
                ContentletDataGen.createNewVersion(original, new VariantDataGen().nextPersisted(), null));

        final HTMLPageAsset saved = save(variantPage, "{\"scope\":\"PAGE\"}", systemUser);

        assertNotEquals("The variant has its own template now", own.getIdentifier(), saved.getTemplateId());
        assertEquals("The original's layout is unchanged", 1, rowsOf(working(own)));
        assertEquals(BEFORE, instanceOf(original, originalContent));
    }

    /**
     * When: an experiment variant shares the page's own layout, and the request names no scope
     * Should: change the layout they share, as clients that do not know about scopes expect
     */
    @Test
    public void withoutScope_inAVariant_changesTheSharedLayout() throws Exception {
        final Template own = new TemplateDataGen().host(site).title(Template.ANONYMOUS_PREFIX + "own")
                .drawed(true).drawedBody(oneRow()).nextPersisted();
        final HTMLPageAsset variantPage = APILocator.getHTMLPageAssetAPI().fromContentlet(
                ContentletDataGen.createNewVersion(newPage(own), new VariantDataGen().nextPersisted(), null));

        final HTMLPageAsset saved = save(variantPage, "{}", systemUser);

        assertEquals(own.getIdentifier(), saved.getTemplateId());
        assertEquals(2, rowsOf(working(own)));
    }

    /**
     * When: the layout is saved for every page
     * Should: change the template itself, publish it in the same step, and keep the page on it
     */
    @Test
    public void templateScope_changesAndPublishesTheTemplate() throws Exception {
        final HTMLPageAsset saved = save(page, templateScope(), systemUser);

        assertEquals("The page still follows the template", template.getIdentifier(), saved.getTemplateId());
        assertEquals("Its title is unchanged", template.getTitle(), working(template).getTitle());
        assertEquals("Its theme is unchanged", template.getTheme(), working(template).getTheme());
        assertEquals(2, rowsOf(working(template)));
        assertEquals("Visitors get the new layout", 2, rowsOf(live(template)));
        assertEquals(working(template).getInode(), live(template).getInode());
    }

    /**
     * When: the layout is saved for every page, and other pages use the template
     * Should: move the content of every one of them along with its Container
     */
    @Test
    public void templateScope_keepsContentInItsContainerOnEveryPage() throws Exception {
        final HTMLPageAsset secondPage = newPage(template);
        final Contentlet secondContent = addContent(secondPage);
        final HTMLPageAsset thirdPage = newPage(template);
        final Contentlet thirdContent = addContent(thirdPage);

        save(page, templateScope(), systemUser);

        assertEquals(AFTER, instanceOf(page, content));
        assertEquals(AFTER, instanceOf(secondPage, secondContent));
        assertEquals(AFTER, instanceOf(thirdPage, thirdContent));
    }

    /**
     * When: a page that uses the template exists only in a language other than the default one
     * Should: move its content too
     */
    @Test
    public void templateScope_includesPagesInOtherLanguages() throws Exception {
        final Language language = new LanguageDataGen().nextPersisted();
        final HTMLPageAsset translatedPage = new HTMLPageDataGen(site, template)
                .languageId(language.getId()).nextPersisted();
        final Contentlet translatedContent = addContent(translatedPage);

        save(page, templateScope(), systemUser);

        assertEquals(AFTER, instanceOf(translatedPage, translatedContent));
    }

    /**
     * When: another page on the template has content for one persona
     * Should: move it too
     */
    @Test
    public void templateScope_includesPersonalizedContent() throws Exception {
        final Persona persona = new PersonaDataGen().keyTag("persona" + System.currentTimeMillis())
                .hostFolder(site.getIdentifier()).nextPersisted();
        final HTMLPageAsset otherPage = newPage(template);
        final Contentlet personalized = addContent(otherPage, VariantAPI.DEFAULT_VARIANT,
                Persona.DOT_PERSONA_PREFIX_SCHEME + ":" + persona.getKeyTag());

        save(page, templateScope(), systemUser);

        assertEquals(AFTER, instanceOf(otherPage, personalized));
    }

    /**
     * When: an experiment variant of another page uses the same template
     * Should: move the variant's content too, because the variant shows the new layout
     */
    @Test
    public void templateScope_includesVariantsThatUseTheTemplate() throws Exception {
        final Variant variant = new VariantDataGen().nextPersisted();
        final HTMLPageAsset otherPage = newPage(template);
        ContentletDataGen.createNewVersion(otherPage, variant, null);
        final Contentlet variantContent = addContent(otherPage, variant, MultiTree.DOT_PERSONALIZATION_DEFAULT);

        save(page, templateScope(), systemUser);

        assertEquals(AFTER, instanceOf(otherPage, variantContent, variant));
    }

    /**
     * When: an experiment variant of a page was moved to another template
     * Should: leave the variant's content where it is, because its layout did not change
     */
    @Test
    public void templateScope_leavesVariantsWithAnotherTemplateAlone() throws Exception {
        final Template ownTemplate = new TemplateDataGen().host(site).drawed(true).drawedBody(oneRow())
                .nextPersisted();
        final Variant variant = new VariantDataGen().nextPersisted();
        ContentletDataGen.createNewVersion(page, variant,
                Map.of(HTMLPageAssetAPI.TEMPLATE_FIELD, ownTemplate.getIdentifier()));
        final Contentlet variantContent = addContent(page, variant, MultiTree.DOT_PERSONALIZATION_DEFAULT);

        save(page, templateScope(), systemUser);

        assertEquals("The template did change", 2, rowsOf(working(template)));
        assertEquals(AFTER, instanceOf(page, content));
        assertEquals(BEFORE, instanceOf(page, variantContent, variant));
    }

    /**
     * When: a page that uses another template exists
     * Should: leave it alone
     */
    @Test
    public void templateScope_leavesPagesOnOtherTemplatesAlone() throws Exception {
        final Template otherTemplate = new TemplateDataGen().host(site).drawed(true).drawedBody(oneRow())
                .nextPersisted();
        final HTMLPageAsset otherPage = newPage(otherTemplate);
        final Contentlet otherContent = addContent(otherPage);

        save(page, templateScope(), systemUser);

        assertEquals("The template did change", 2, rowsOf(working(template)));
        assertEquals(BEFORE, instanceOf(otherPage, otherContent));
    }

    /**
     * When: the draft of a page was moved to another template, but visitors still see it on this one
     * Should: move its content, so the live page stays right
     */
    @Test
    public void templateScope_includesPagesWhoseLiveVersionUsesTheTemplate() throws Exception {
        final Template draftTemplate = new TemplateDataGen().host(site).drawed(true).drawedBody(oneRow())
                .nextPersisted();
        final HTMLPageAsset otherPage = newPage(template);
        ContentletDataGen.publish(otherPage);
        ContentletDataGen.createNewVersion(otherPage, VariantAPI.DEFAULT_VARIANT,
                Map.of(HTMLPageAssetAPI.TEMPLATE_FIELD, draftTemplate.getIdentifier()));
        final Contentlet otherContent = addContent(otherPage);

        save(page, templateScope(), systemUser);

        assertEquals(AFTER, instanceOf(otherPage, otherContent));
    }

    /**
     * When: the user may edit and publish the template, but cannot see one of the pages that use it
     * Should: save, and move the content of that page as well
     */
    @Test
    public void templateScope_includesPagesTheUserCannotSee() throws Exception {
        final HTMLPageAsset hiddenPage = newPage(template);
        final Contentlet hiddenContent = addContent(hiddenPage);
        final Role role = new RoleDataGen().nextPersisted();
        final User editor = editor(role);
        grant(template, role, READ_EDIT_PUBLISH);
        grant(hiddenPage, new RoleDataGen().nextPersisted(), PermissionAPI.PERMISSION_READ);

        save(page, templateScope(), editor);

        assertEquals(AFTER, instanceOf(hiddenPage, hiddenContent));
    }

    /**
     * When: the user may edit the page but not the template
     * Should: refuse, and change nothing
     */
    @Test
    public void templateScope_withoutEditPermissionOnTheTemplate_isRefused() throws Exception {
        final Role role = new RoleDataGen().nextPersisted();
        final User editor = editor(role);
        grant(template, role, PermissionAPI.PERMISSION_READ);

        assertRefused(DotSecurityException.class, page, templateScope(), editor);
    }

    /**
     * When: the user may edit the template but not publish it
     * Should: refuse, and change nothing, because the change would go live
     */
    @Test
    public void templateScope_withoutPublishPermissionOnTheTemplate_isRefused() throws Exception {
        final Role role = new RoleDataGen().nextPersisted();
        final User editor = editor(role);
        grant(template, role, PermissionAPI.PERMISSION_READ | PermissionAPI.PERMISSION_EDIT);

        assertRefused(DotSecurityException.class, page, templateScope(), editor);
    }

    /**
     * When: someone else saved the template after the editor loaded the page
     * Should: refuse, and keep the other person's version
     */
    @Test
    public void templateScope_whenTheTemplateChangedMeanwhile_isRefused() throws Exception {
        final String scopeWithLoadedInode = templateScope();
        final Template changedByOther = working(template);
        changedByOther.setInode(null);
        changedByOther.setTitle("Changed by someone else " + System.currentTimeMillis());
        TemplateDataGen.save(changedByOther, site);

        assertRefused(ConflictException.class, page, scopeWithLoadedInode, systemUser);
        assertEquals(changedByOther.getTitle(), working(template).getTitle());
    }

    /**
     * When: the request does not say which version of the template was loaded
     * Should: refuse, because a change by someone else could not be noticed
     */
    @Test
    public void templateScope_withoutTheLoadedVersion_isRefused() throws Exception {
        assertRefused(BadRequestException.class, page, "{\"scope\":\"TEMPLATE\"}", systemUser);
    }

    /**
     * When: "every page" is asked from an experiment variant
     * Should: refuse, because a variant must not change the original page or other variants
     */
    @Test
    public void templateScope_fromAVariant_isRefused() throws Exception {
        final Variant variant = new VariantDataGen().nextPersisted();
        final HTMLPageAsset variantPage = APILocator.getHTMLPageAssetAPI()
                .fromContentlet(ContentletDataGen.createNewVersion(page, variant, null));

        assertRefused(BadRequestException.class, variantPage, templateScope(), systemUser);
    }

    /**
     * When: "every page" is asked for a page that already has its own layout
     * Should: refuse, because there are no other pages to change
     */
    @Test
    public void templateScope_onAPageWithItsOwnLayout_isRefused() throws Exception {
        final HTMLPageAsset detached = save(page, "{}", systemUser);
        final Template own = APILocator.getTemplateAPI()
                .findWorkingTemplate(detached.getTemplateId(), systemUser, false);

        try {
            save(detached, templateScope(own), systemUser);
            fail("A page with its own layout has no other pages to change");
        } catch (final Exception e) {
            assertCause(BadRequestException.class, e);
        }
    }

    private TemplateLayout oneRow() {
        return new TemplateLayoutDataGen()
                .addRow().addColumn(100).withContainer(container.getIdentifier(), "1")
                .next();
    }

    /** The layout the editor sends after adding a row on top: a new instance first, then the old one. */
    private TemplateLayout rowAddedOnTop() {
        return new TemplateLayoutDataGen()
                .addRow().addColumn(100).withContainer(container.getIdentifier(), "-1")
                .addRow().addColumn(100).withContainer(container.getIdentifier(), "1")
                .next();
    }

    private HTMLPageAsset newPage(final Template pageTemplate) {
        return new HTMLPageDataGen(site, pageTemplate).nextPersisted();
    }

    private Contentlet addContent(final HTMLPageAsset toPage) {
        return addContent(toPage, VariantAPI.DEFAULT_VARIANT, MultiTree.DOT_PERSONALIZATION_DEFAULT);
    }

    /** Puts a new contentlet in instance 1 of the Container. */
    private Contentlet addContent(final HTMLPageAsset toPage, final Variant variant, final String personalization) {
        final Contentlet contentlet = new ContentletDataGen(new ContentTypeDataGen().nextPersisted()).nextPersisted();
        new MultiTreeDataGen().setPage(toPage).setContainer(container).setInstanceID(BEFORE)
                .setContentlet(contentlet).setVariant(variant).setPersonalization(personalization)
                .nextPersisted();
        return contentlet;
    }

    private String templateScope() throws Exception {
        return templateScope(working(template));
    }

    private static String templateScope(final Template loaded) {
        return "{\"scope\":\"TEMPLATE\",\"templateInode\":\"" + loaded.getInode() + "\"}";
    }

    /**
     * Saves the changed layout with the given properties, as the endpoint does. Unknown properties are
     * ignored so that, without scope support, these tests fail on what happened and not on parsing.
     */
    private HTMLPageAsset save(final HTMLPageAsset pageToSave, final String properties, final User user)
            throws Exception {
        final PageForm form = new ObjectMapper()
                .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
                .readValue(properties, PageForm.Builder.class)
                .hostId(site.getIdentifier())
                .layout(rowAddedOnTop())
                .build();
        return PageResourceHelper.getInstance().saveTemplate(user, pageToSave, form);
    }

    private void assertRefused(final Class<? extends Exception> expected, final HTMLPageAsset pageToSave,
            final String properties, final User user) throws Exception {
        try {
            save(pageToSave, properties, user);
        } catch (final Exception e) {
            assertCause(expected, e);
            assertEquals("The template is unchanged", 1, rowsOf(working(template)));
            assertEquals("The live template is unchanged", 1, rowsOf(live(template)));
            assertEquals("The content did not move", BEFORE, instanceOf(page, content));
            return;
        }
        fail("Expected the save to be refused with " + expected.getSimpleName());
    }

    private static void assertCause(final Class<? extends Exception> expected, final Throwable thrown) {
        final List<String> chain = new ArrayList<>();
        for (Throwable cause = thrown; cause != null; cause = cause.getCause()) {
            if (expected.isInstance(cause)) {
                return;
            }
            chain.add(cause.toString());
        }
        fail("Expected " + expected.getSimpleName() + " but got " + chain);
    }

    private static Template working(final Template of) throws DotDataException, DotSecurityException {
        return APILocator.getTemplateAPI().findWorkingTemplate(of.getIdentifier(), systemUser, false);
    }

    private static Template live(final Template of) throws DotDataException, DotSecurityException {
        return APILocator.getTemplateAPI().findLiveTemplate(of.getIdentifier(), systemUser, false);
    }

    private static int rowsOf(final Template of) {
        return DotTemplateTool.getTemplateLayout(of.getDrawedBody()).getBody().getRows().size();
    }

    private static String instanceOf(final HTMLPageAsset onPage, final Contentlet contentlet)
            throws DotDataException {
        return instanceOf(onPage, contentlet, VariantAPI.DEFAULT_VARIANT);
    }

    /** The Container instance the contentlet is in, or null when it is no longer on the page. */
    private static String instanceOf(final HTMLPageAsset onPage, final Contentlet contentlet, final Variant variant)
            throws DotDataException {
        final List<String> instances = APILocator.getMultiTreeAPI()
                .getMultiTreesByVariant(onPage.getIdentifier(), variant.name()).stream()
                .filter(multiTree -> contentlet.getIdentifier().equals(multiTree.getContentlet()))
                .map(MultiTree::getRelationType)
                .collect(Collectors.toList());
        assertTrue("The content is on the page at most once: " + instances, instances.size() <= 1);
        return instances.isEmpty() ? null : instances.get(0);
    }

    /** A back-end user who may edit the page, and see its site. */
    private User editor(final Role role) throws DotDataException, DotSecurityException {
        final User editor = new UserDataGen().roles(role, TestUserUtils.getBackendRole()).nextPersisted();
        grant(site, role, PermissionAPI.PERMISSION_READ);
        grant(page, role, PermissionAPI.PERMISSION_READ | PermissionAPI.PERMISSION_EDIT);
        return editor;
    }

    private static void grant(final Permissionable asset, final Role role, final int permission)
            throws DotDataException, DotSecurityException {
        APILocator.getPermissionAPI().assignPermissions(
                List.of(new Permission(asset.getPermissionId(), role.getId(), permission, true)),
                asset, systemUser, false);
    }
}
