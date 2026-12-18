package com.dotcms.rendering.velocity.viewtools;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.dotcms.contenttype.model.field.ConstantField;
import com.dotcms.contenttype.model.field.TextAreaField;
import com.dotcms.contenttype.model.type.ContentType;
import com.dotcms.datagen.ContainerDataGen;
import com.dotcms.featureflag.FeatureFlagName;
import com.dotcms.datagen.ContentTypeDataGen;
import com.dotcms.datagen.ContentletDataGen;
import com.dotcms.datagen.FieldDataGen;
import com.dotcms.datagen.FileAssetDataGen;
import com.dotcms.datagen.FolderDataGen;
import com.dotcms.datagen.RoleDataGen;
import com.dotcms.datagen.UserDataGen;
import com.dotcms.mock.request.MockAttributeRequest;
import com.dotcms.mock.request.MockHttpRequestIntegrationTest;
import com.dotcms.mock.request.MockSessionRequest;
import com.dotcms.mock.response.MockHttpResponse;
import com.dotcms.util.IntegrationTestInitService;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.PermissionAPI;
import com.dotmarketing.business.Role;
import com.dotmarketing.beans.Permission;
import com.dotmarketing.portlets.containers.model.Container;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.portlets.contentlet.model.IndexPolicy;
import com.dotmarketing.portlets.contentlet.transform.strategy.RenderFieldStrategy;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.UUIDGenerator;
import com.liferay.util.FileUtil;
import java.io.File;
import java.nio.file.Path;
import java.nio.file.Paths;
import com.liferay.portal.util.WebKeys;
import com.liferay.portal.model.User;
import java.util.ArrayList;
import java.util.List;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

/**
 * Integration tests for the view tools available when content fields are rendered through
 * {@link RenderFieldStrategy} (e.g. GraphQL {@code _map(render:true)}).
 */
public class RestrictedViewToolAccessTest {

    private static final String ALLOWED_PROPERTY = "VELOCITY_PUBLIC_RENDER_TEST_VALUE";
    private static final String ALLOWED_VALUE = "allowed-" + System.currentTimeMillis();
    private static final String OTHER_PROPERTY = "DOT_RENDER_TEST_OTHER";
    private static final String OTHER_VALUE = "other-" + System.currentTimeMillis();

    /**
     * A: allowed property through {@code $config}; B: other property through {@code $config};
     * C and D: the same two through {@code $webapi.getConfigVar}; E: the WEB-INF folder;
     * F: whether {@code $macro} is available at all; G: a default-list property.
     */
    private static final String FIELD_CODE = "[A:$!config.getStringProperty(\"" + ALLOWED_PROPERTY + "\")]"
            + "[B:$!config.getStringProperty(\"" + OTHER_PROPERTY + "\")]"
            + "[C:$!webapi.getConfigVar(\"" + ALLOWED_PROPERTY + "\")]"
            + "[D:$!webapi.getConfigVar(\"" + OTHER_PROPERTY + "\")]"
            + "[E:#foreach($f in $macro.getFileSystemFolder(\"/WEB-INF\"))$f.name#end]"
            + "[F:#if($macro)macro#end]"
            + "[G:$!config.getStringProperty(\"DEFAULT_TEMPLATE_NAME\", \"default\")]";

    private static User admin;
    private static User limitedUser;
    private static final List<User> users = new ArrayList<>();
    private static final List<Role> roles = new ArrayList<>();
    private static final List<ContentType> contentTypes = new ArrayList<>();
    private static final List<Container> containers = new ArrayList<>();
    private static final List<Contentlet> files = new ArrayList<>();

    @BeforeClass
    public static void prepare() throws Exception {
        IntegrationTestInitService.getInstance().init();
        Config.setProperty(ALLOWED_PROPERTY, ALLOWED_VALUE);
        Config.setProperty(OTHER_PROPERTY, OTHER_VALUE);
        admin = APILocator.getUserAPI().loadByUserByEmail("admin@dotcms.com",
                APILocator.systemUser(), false);
        limitedUser = user(new UserDataGen().nextPersisted());
    }

    @AfterClass
    public static void cleanUp() {
        Config.setProperty(ALLOWED_PROPERTY, null);
        Config.setProperty(OTHER_PROPERTY, null);
        contentTypes.forEach(contentType -> ContentTypeDataGen.remove(contentType, true));
        users.forEach(user -> UserDataGen.remove(user, true));
        roles.forEach(role -> RoleDataGen.remove(role, true));
        containers.forEach(ContainerDataGen::remove);
        files.forEach(file -> ContentletDataGen.destroy(file));
    }

    private static User user(final User user) {
        users.add(user);
        return user;
    }

    private static Role role(final Role role) {
        roles.add(role);
        return role;
    }

    private static HttpServletRequest request(final User user) {
        final HttpServletRequest request = new MockSessionRequest(new MockAttributeRequest(
                new MockHttpRequestIntegrationTest("localhost", "/").request()).request()).request();
        if (null != user) {
            request.setAttribute(WebKeys.USER, user);
        }
        return request;
    }

    private static String render(final HttpServletRequest request, final Contentlet contentlet) {
        final HttpServletResponse response = new MockHttpResponse().response();
        return String.valueOf(RenderFieldStrategy.renderFieldValue(request, response, FIELD_CODE,
                contentlet, "code"));
    }

    private static Contentlet notPersistedContent(final User author) {
        final Contentlet contentlet = new Contentlet();
        contentlet.setInode(UUIDGenerator.generateUuid());
        contentlet.setModUser(author.getUserId());
        return contentlet;
    }

    /**
     * Method to test: {@link RenderFieldStrategy#renderFieldValue}
     * When: a content field's Velocity runs
     * Should: find on the request the user that last modified that content, and leave nothing
     * behind once the render is over.
     *
     * <p>The restricted view tools read that value to decide whether they may run, so the whole
     * control rests on this strategy putting it there. The field's own code reads it back, which
     * is the only way to see what was on the request while that code ran.
     */
    @Test
    public void renderFieldValue_announcesTheContentAuthorAndThenClearsIt() {
        final User author = user(new UserDataGen().nextPersisted());
        final HttpServletRequest request = request(null);

        final String rendered = String.valueOf(RenderFieldStrategy.renderFieldValue(request,
                new MockHttpResponse().response(),
                "$request.getAttribute('" + RestrictedViewToolAccess.RENDERING_AUTHOR_ID + "')",
                notPersistedContent(author), "code"));

        assertTrue("The field's code did not see its author on the request, so the view tools "
                + "cannot either. Rendered: " + rendered, rendered.contains(author.getUserId()));
        assertNull("The announcement outlived the render, so the next thing rendered on this "
                        + "request would be judged on the wrong author",
                request.getAttribute(RestrictedViewToolAccess.RENDERING_AUTHOR_ID));
    }

    /**
     * Method to test: {@link RestrictedViewToolAccess#authorOfRenderedResource(String)}
     * When: the renderer is about to run a container's own Velocity
     * Should: answer with the user that last saved that container, and with nothing at all when
     * the path names something that does not resolve.
     *
     * <p>This is what {@code DotDirective} announces while a container renders, so a wrong
     * answer here would judge that code on the wrong author.
     */
    @Test
    public void authorOfRenderedResource_resolvesTheContainerAuthor() {
        // The API records the saving user as the modifier, and saving a container needs
        // permissions, so the admin stands in as the author here. Which user it is does not
        // matter: what is under test is that the author is read off the container the path
        // resolves to, not that this particular user may use the tools.
        final Container container = new ContainerDataGen().owner(admin).modUser(admin)
                .nextPersisted();
        containers.add(container);

        assertEquals(admin.getUserId(), RestrictedViewToolAccess.authorOfRenderedResource(
                "/WORKING/" + container.getIdentifier() + "/1.container"));
        assertNull("A path that resolves to nothing must not name an author",
                RestrictedViewToolAccess.authorOfRenderedResource(
                        "/WORKING/" + UUIDGenerator.generateUuid() + "/1.container"));
    }

    /**
     * Method to test: {@link RestrictedViewToolAccess#authorOfRenderedResource(String)}
     * When: the renderer is about to run the Velocity held in a file asset, which is what
     * {@code #dotParse} does for themes, headers, footers and everything under
     * {@code /application/vtl}
     * Should: answer with the user that last saved that file.
     *
     * <p>{@code #dotParse} hands over the file's own location on disk rather than a
     * mode-prefixed resource name, so without this every such include would run with no author
     * and the restricted tools would refuse inside all of them.
     */
    @Test
    public void authorOfRenderedResource_resolvesTheAuthorOfAParsedVtlFile() throws Exception {
        final File vtl = File.createTempFile("render-field-strategy-include", ".vtl");
        FileUtil.write(vtl, "nothing to render");
        final Contentlet file = new FileAssetDataGen(new FolderDataGen().nextPersisted(), vtl)
                .user(limitedUser).nextPersisted();
        files.add(file);

        final String onDisk = APILocator.getFileAssetAPI().fromContentlet(file)
                .getFileAsset().getAbsolutePath();
        // whoever the data generator recorded as the last editor: what is under test is that the
        // author is read off the file the path resolves to, not which user that happens to be
        final String lastEditor = APILocator.getContentletAPI()
                .find(file.getInode(), APILocator.systemUser(), false).getModUser();

        assertNotNull("The file must have a last editor for this case to mean anything", lastEditor);
        assertEquals(lastEditor, RestrictedViewToolAccess.authorOfRenderedResource(onDisk));
    }

    /**
     * Method to test: {@link RestrictedViewToolAccess#authorOfRenderedResource(String)}
     * When: the path names one file's folder and then walks out of it to a second file, which
     * is what a {@code #parse} argument can be made to do, since the argument is written by
     * whoever wrote the calling Velocity
     * Should: answer with the author of the file that is actually read, not the one the text
     * mentions first.
     *
     * <p>The loader opens the path by canonical location, so the {@code ..} segments decide
     * which file runs. Reading the inode out of the text instead would let any author borrow
     * the standing of a file they merely named.
     */
    @Test
    public void authorOfRenderedResource_answersForTheFileTheParseArgumentResolvesTo()
            throws Exception {
        final Contentlet named = fileAsset("restricted-named", "the file the path mentions first");
        // the data generator always saves as the system user, so the second file is saved again
        // by someone else: what matters is only that the two files have different last editors
        final Contentlet reached = savedAgainBy(
                fileAsset("restricted-reached", "the file the path resolves to"), admin);

        final Path namedOnDisk = onDisk(named);
        final Path reachedOnDisk = onDisk(reached);
        // starts inside the first file's folder, then climbs out of it and down to the second
        final String crafted = namedOnDisk.getParent() + "/"
                + namedOnDisk.getParent().relativize(reachedOnDisk);

        final String namedAuthor = lastEditorOf(named);
        final String reachedAuthor = lastEditorOf(reached);
        assertNotNull("The reached file must have a last editor", reachedAuthor);
        assertFalse("The two files must have different authors for this case to mean anything",
                reachedAuthor.equals(namedAuthor));
        assertTrue("The crafted path must mention the first file's inode before the second's",
                crafted.indexOf(named.getInode()) < crafted.indexOf(reached.getInode()));

        assertEquals(reachedAuthor, RestrictedViewToolAccess.authorOfRenderedResource(crafted));
    }

    /**
     * A persisted file asset holding the given text, registered for cleanup.
     *
     * @param prefix what to call the temporary file
     * @param text   what to put in it; the content is never rendered, only located
     *
     * @return the persisted file asset
     */
    private static Contentlet fileAsset(final String prefix, final String text) throws Exception {
        final File vtl = File.createTempFile(prefix, ".vtl");
        FileUtil.write(vtl, text);
        final Contentlet file = new FileAssetDataGen(new FolderDataGen().nextPersisted(), vtl)
                .nextPersisted();
        files.add(file);
        return file;
    }

    /**
     * Saves a file asset again as another user, which is what records that user as its last
     * editor. The new version has an inode of its own, so the caller must use what comes back.
     *
     * @param file the file asset to save again
     * @param user the user to save it as
     *
     * @return the new version
     */
    private static Contentlet savedAgainBy(final Contentlet file, final User user)
            throws Exception {
        final Contentlet checkout = APILocator.getContentletAPI()
                .checkout(file.getInode(), APILocator.systemUser(), false);
        checkout.setIndexPolicy(IndexPolicy.WAIT_FOR);
        final Contentlet saved = APILocator.getContentletAPI().checkin(checkout, user, false);
        files.add(saved);
        return saved;
    }

    /**
     * @param file a persisted file asset
     *
     * @return where that file sits on disk
     */
    private static Path onDisk(final Contentlet file) throws Exception {
        return Paths.get(APILocator.getFileAssetAPI().fromContentlet(file)
                .getFileAsset().getAbsolutePath());
    }

    /**
     * @param file a persisted file asset
     *
     * @return the ID of the user recorded as having last saved it
     */
    private static String lastEditorOf(final Contentlet file) throws Exception {
        return APILocator.getContentletAPI()
                .find(file.getInode(), APILocator.systemUser(), false).getModUser();
    }

    /**
     * Method to test: {@link RestrictedViewToolAccess#announceRenderingAuthorOf(HttpServletRequest, String)}
     * When: a directive names the resource it is about to render instead of handing over an
     * author it has already worked out
     * Should: reach the same verdict as naming the author directly, and refuse when the
     * resource resolves to nothing.
     *
     * <p>Naming the resource is what keeps the author lookup off the render path of the pages
     * that never call a restricted tool, so the verdict has to survive the change of form.
     */
    @Test
    public void announceRenderingAuthorOf_decidesAsNamingTheAuthorDoes() {
        // saving a container needs permissions, so the admin stands in as the author; which
        // user it is does not matter, only that both forms of the announcement agree on them
        final Container container = new ContainerDataGen().owner(admin).modUser(admin)
                .nextPersisted();
        containers.add(container);
        final String path = "/WORKING/" + container.getIdentifier() + "/1.container";

        final HttpServletRequest byAuthor = request(null);
        RestrictedViewToolAccess.announceRenderingAuthor(byAuthor,
                RestrictedViewToolAccess.authorOfRenderedResource(path));

        final HttpServletRequest byResource = request(null);
        RestrictedViewToolAccess.announceRenderingAuthorOf(byResource, path);

        assertEquals("Naming the resource must decide exactly as naming the author does",
                RestrictedViewToolAccess.renderingAuthorHasAccess(byAuthor),
                RestrictedViewToolAccess.renderingAuthorHasAccess(byResource));

        final HttpServletRequest unresolvable = request(null);
        RestrictedViewToolAccess.announceRenderingAuthorOf(unresolvable,
                "/WORKING/" + UUIDGenerator.generateUuid() + "/1.container");
        assertFalse("A resource that resolves to nothing names no author, so it is refused",
                RestrictedViewToolAccess.renderingAuthorHasAccess(unresolvable));
    }

    /**
     * Method to test: {@link RestrictedViewToolAccess#announceFieldPreviewAuthor}
     * When: the Content Editor renders a Custom Field as a preview
     * Should: name the user it is being rendered for only when that user may change the Content
     * Type the field belongs to, so what runs is code that user could have written themselves
     */
    @Test
    public void announceFieldPreviewAuthor_namesTheUserOnlyWhenTheyMayChangeTheContentType()
            throws Exception {
        final ContentType contentType = previewedContentType();
        final User typeEditor = developer();
        final User otherDeveloper = developer();
        letUserChangeContentType(typeEditor, contentType);

        assertTrue("precondition: the editor of the type may change it",
                APILocator.getPermissionAPI().doesUserHavePermission(contentType,
                        PermissionAPI.PERMISSION_EDIT_PERMISSIONS, typeEditor, false));
        assertFalse("precondition: the other developer may not",
                APILocator.getPermissionAPI().doesUserHavePermission(contentType,
                        PermissionAPI.PERMISSION_EDIT_PERMISSIONS, otherDeveloper, false));

        final HttpServletRequest forTypeEditor = request(typeEditor);
        RestrictedViewToolAccess.announceFieldPreviewAuthor(forTypeEditor, contentType,
                typeEditor);
        assertTrue("A user who holds the role and may change the type sees the output",
                RestrictedViewToolAccess.renderingAuthorHasAccess(forTypeEditor));

        final HttpServletRequest forOtherDeveloper = request(otherDeveloper);
        RestrictedViewToolAccess.announceFieldPreviewAuthor(forOtherDeveloper, contentType,
                otherDeveloper);
        assertFalse("Holding the role is not enough while the user may not change the type",
                RestrictedViewToolAccess.renderingAuthorHasAccess(forOtherDeveloper));
        assertNotNull("but the preview still announces itself, so the refusal can say why it "
                        + "refused rather than read as a render that forgot to announce",
                forOtherDeveloper.getAttribute(RestrictedViewToolAccess.RENDERING_AUTHOR_ID));

        letUserChangeContentType(limitedUser, contentType);
        final HttpServletRequest forLimitedUser = request(limitedUser);
        RestrictedViewToolAccess.announceFieldPreviewAuthor(forLimitedUser, contentType,
                limitedUser);
        assertFalse("and being able to change the type is not enough without the role",
                RestrictedViewToolAccess.renderingAuthorHasAccess(forLimitedUser));

        final HttpServletRequest nobody = request(typeEditor);
        RestrictedViewToolAccess.announceFieldPreviewAuthor(nobody, contentType, null);
        assertFalse("A preview that names nobody is refused",
                RestrictedViewToolAccess.renderingAuthorHasAccess(nobody));
    }

    /**
     * Method to test: {@link RestrictedViewToolAccess#announceFieldPreviewAuthor}
     * When: the preview nests inside another render, and when the feature flag is turned off
     * Should: leave the surrounding render deciding again once the preview is over, and name
     * nobody at all while the flag is off
     */
    @Test
    public void announceFieldPreviewAuthor_restoresTheRenderAroundItAndObeysTheFlag()
            throws Exception {
        final ContentType contentType = previewedContentType();
        final User typeEditor = developer();
        letUserChangeContentType(typeEditor, contentType);

        final HttpServletRequest nested = request(typeEditor);
        final Object outerRender = RestrictedViewToolAccess.announceRenderingAuthor(nested,
                limitedUser.getUserId());
        final Object beforePreview = RestrictedViewToolAccess.announceFieldPreviewAuthor(nested,
                contentType, typeEditor);
        assertTrue("The preview decides while it is the innermost render",
                RestrictedViewToolAccess.renderingAuthorHasAccess(nested));
        RestrictedViewToolAccess.restoreRenderingAuthor(nested, beforePreview);
        assertFalse("and the render around it decides again once the preview is over",
                RestrictedViewToolAccess.renderingAuthorHasAccess(nested));
        RestrictedViewToolAccess.restoreRenderingAuthor(nested, outerRender);

        Config.setProperty(FeatureFlagName.FEATURE_FLAG_CUSTOM_FIELD_VIEW_TOOL_PREVIEW_ENABLED,
                false);
        try {
            final HttpServletRequest switchedOff = request(typeEditor);
            final Object previous = RestrictedViewToolAccess.announceFieldPreviewAuthor(
                    switchedOff, contentType, typeEditor);
            assertNull("The preview names nobody while the flag is off",
                    switchedOff.getAttribute(RestrictedViewToolAccess.RENDERING_AUTHOR_ID));
            assertFalse("so the tools are refused",
                    RestrictedViewToolAccess.renderingAuthorHasAccess(switchedOff));
            RestrictedViewToolAccess.restoreRenderingAuthor(switchedOff, previous);
            assertNull("and it leaves nothing behind once it is over",
                    switchedOff.getAttribute(RestrictedViewToolAccess.RENDERING_AUTHOR_ID));
        } finally {
            Config.setProperty(
                    FeatureFlagName.FEATURE_FLAG_CUSTOM_FIELD_VIEW_TOOL_PREVIEW_ENABLED, null);
        }
    }

    /**
     * Method to test: {@link RestrictedViewToolAccess#withRenderingAuthor} and
     * {@link RestrictedViewToolAccess#withFieldPreviewAuthorReturn}
     * When: the body of a bracketed render throws
     * Should: still put back the announcement the surrounding render had, and let the exception
     * through unchanged
     *
     * <p>This is the reason the bracket exists: written by hand, the restore sits in a
     * {@code finally} a call site can leave out, and the only symptom is that whatever the
     * surrounding render does next is judged on the inner author.
     */
    @Test
    public void bracketedRenderRestoresTheSurroundingAuthorEvenWhenTheBodyThrows()
            throws Exception {
        final User author = developer();
        final HttpServletRequest request = request(author);
        final Object outerRender =
                RestrictedViewToolAccess.announceRenderingAuthor(request, author.getUserId());
        assertTrue("precondition: the surrounding render names an author with access",
                RestrictedViewToolAccess.renderingAuthorHasAccess(request));

        try {
            RestrictedViewToolAccess.withRenderingAuthor(request, limitedUser.getUserId(), () -> {
                assertFalse("The body runs under its own author",
                        RestrictedViewToolAccess.renderingAuthorHasAccess(request));
                throw new IllegalStateException("the render blew up");
            });
            fail("The bracket swallowed the body's exception");
        } catch (final IllegalStateException expected) {
            assertEquals("the render blew up", expected.getMessage());
        }
        assertTrue("The surrounding render must decide again once the body is over, however it "
                        + "ended",
                RestrictedViewToolAccess.renderingAuthorHasAccess(request));

        final ContentType contentType = previewedContentType();
        letUserChangeContentType(author, contentType);
        assertEquals("The returning form hands back what the body produced", "rendered",
                RestrictedViewToolAccess.withFieldPreviewAuthorReturn(request, contentType, author,
                        () -> {
                            assertTrue("and the preview decides while it runs",
                                    RestrictedViewToolAccess.renderingAuthorHasAccess(request));
                            return "rendered";
                        }));
        assertTrue("and the surrounding render decides again afterwards",
                RestrictedViewToolAccess.renderingAuthorHasAccess(request));

        RestrictedViewToolAccess.restoreRenderingAuthor(request, outerRender);
    }

    /**
     * A Content Type holding one Custom Field, cleaned up with the class.
     */
    private static ContentType previewedContentType() {
        final ContentType contentType = new ContentTypeDataGen()
                .fields(List.of(new FieldDataGen().type(TextAreaField.class)
                        .velocityVarName("code").next()))
                .nextPersisted();
        contentTypes.add(contentType);
        return contentType;
    }

    /**
     * A user who holds the Scripting Developer role.
     */
    private static User developer() throws Exception {
        final Role scripting = APILocator.getRoleAPI().loadRoleByKey(Role.SCRIPTING_DEVELOPER);
        return user(new UserDataGen().roles(scripting).nextPersisted());
    }

    /**
     * Grants the user the permission the Content Type API requires to save the type, through a
     * role of their own, so that the grant reaches nobody else.
     */
    private static void letUserChangeContentType(final User user, final ContentType contentType)
            throws Exception {
        final Role own = role(new RoleDataGen().nextPersisted());
        APILocator.getRoleAPI().addRoleToUser(own, user);
        APILocator.getPermissionAPI().save(
                new Permission(contentType.getPermissionId(), own.getId(),
                        PermissionAPI.PERMISSION_READ | PermissionAPI.PERMISSION_EDIT_PERMISSIONS),
                contentType, APILocator.systemUser(), false);
    }

    /**
     * Renders a field value the way content is rendered over REST.
     *
     * @param request the request of whoever views the content
     * @param code    the field's Velocity
     * @param author  the user recorded as the content's last editor
     *
     * @return the rendered field, trimmed
     */
    private static String renderField(final HttpServletRequest request, final String code,
            final User author) {
        return String.valueOf(RenderFieldStrategy.renderFieldValue(request,
                new MockHttpResponse().response(), code, notPersistedContent(author), "code")).trim();
    }

    /**
     * Method to test: {@code $crypt.decrypt} through {@link RenderFieldStrategy#renderFieldValue}
     * When: a field encrypts a text and decrypts it again; it was saved once by a Scripting
     * Developer and once by a user without the role, and the latter is viewed by an anonymous
     * visitor and by a Scripting Developer
     * Should: give the text back only for the Scripting Developer's field, whoever views it.
     */
    @Test
    public void cryptDecryptInAFieldFollowsTheAuthorNotTheViewer() throws Exception {
        final User developer = user(new UserDataGen()
                .roles(APILocator.getRoleAPI().loadRoleByKey(Role.SCRIPTING_DEVELOPER))
                .nextPersisted());
        final String code = "[$!crypt.decrypt($crypt.crypt(\"x\"))]";

        assertEquals("[x]", renderField(request(null), code, developer));
        assertEquals("[]", renderField(request(null), code, limitedUser));
        assertEquals("[]", renderField(request(developer), code, limitedUser));
    }

    /**
     * Method to test: {@code $crypt.decrypt} through {@link RenderFieldStrategy#renderFieldValue}
     * When: content of a type that holds the same Velocity in a constant field, which is stored on
     * the type, and in a field of its own, was saved by a Scripting Developer
     * Should: give the text back only for the content's own field; the constant field's code was
     * not written by whoever saved the content, so it runs without the restricted view tools and
     * with nobody named as its author.
     */
    @Test
    public void cryptDecryptInAConstantFieldGivesNothingWhoeverSavedTheContent() throws Exception {
        final User developer = user(new UserDataGen()
                .roles(APILocator.getRoleAPI().loadRoleByKey(Role.SCRIPTING_DEVELOPER))
                .nextPersisted());
        final String code = "[$!crypt.decrypt($crypt.crypt(\"x\"))]";
        final ContentType contentType = new ContentTypeDataGen()
                .fields(List.of(
                        new FieldDataGen().type(TextAreaField.class).velocityVarName("code").next(),
                        new FieldDataGen().type(ConstantField.class).velocityVarName("typeCode")
                                .values(code).next()))
                .nextPersisted();
        contentTypes.add(contentType);
        final Contentlet contentlet = notPersistedContent(developer);
        contentlet.setContentTypeId(contentType.id());
        contentlet.setProperty("code", code);
        final HttpServletResponse response = new MockHttpResponse().response();

        assertEquals("[x]", String.valueOf(RenderFieldStrategy.renderFieldValue(request(null),
                response, code, contentlet, "code")).trim());
        assertEquals("[]", String.valueOf(RenderFieldStrategy.renderFieldValue(request(null),
                response, code, contentlet, "typeCode")).trim());
        final String announced = String.valueOf(RenderFieldStrategy.renderFieldValue(
                request(null), response,
                "$request.getAttribute('" + RestrictedViewToolAccess.RENDERING_AUTHOR_ID + "')",
                contentlet, "typeCode"));
        assertFalse("The constant field's code ran with the user who saved the content named "
                + "as its author. Rendered: " + announced, announced.contains(developer.getUserId()));
    }

    /**
     * The parts of the output that do not depend on who wrote or who reads the content.
     */
    private static void assertCommonRules(final String result) {
        assertTrue(result, result.contains("[A:" + ALLOWED_VALUE + "]"));
        assertTrue(result, result.contains("[C:" + ALLOWED_VALUE + "]"));
        assertFalse(result, result.contains(OTHER_VALUE));
        assertTrue(result, result.contains("[B:]"));
        assertTrue(result, result.contains("[D:]"));
        assertTrue(result, result.contains("[E:]"));
        assertFalse(result, result.contains("[G:]"));
    }

    /**
     * Method to test: {@link RenderFieldStrategy#renderFieldValue}
     * When: content written by a user without the Scripting Developer role is rendered for an
     * anonymous visitor
     * Should: expose only the allowed configuration properties and not make {@code $macro}
     * available
     */
    @Test
    public void limitedAuthor_anonymousCaller_cannotUseRestrictedTools() {
        final String result = render(request(null), notPersistedContent(limitedUser));

        assertCommonRules(result);
        assertTrue(result, result.contains("[F:]"));
    }

    /**
     * Method to test: {@link RenderFieldStrategy#renderFieldValue}
     * When: the same content is rendered for a CMS Administrator
     * Should: behave exactly as for the anonymous visitor; the reader does not change what the
     * author's code can do
     */
    @Test
    public void adminCaller_limitedAuthor_rendersAsAnonymous() {
        final String result = render(request(admin), notPersistedContent(limitedUser));

        assertCommonRules(result);
        assertTrue(result, result.contains("[F:]"));
    }

    /**
     * Method to test: {@link RenderFieldStrategy#renderFieldValue}
     * When: content written by a CMS Administrator is rendered for an anonymous visitor
     * Should: keep {@code $macro} available while still exposing only the allowed configuration
     * properties
     */
    @Test
    public void adminAuthor_anonymousCaller_keepsTools() throws Exception {
        final ContentType contentType = new ContentTypeDataGen()
                .fields(List.of(new FieldDataGen().type(TextAreaField.class)
                        .velocityVarName("code").next()))
                .nextPersisted();
        contentTypes.add(contentType);
        final Contentlet draft = new ContentletDataGen(contentType.id())
                .setProperty("code", "text")
                .next();
        draft.setIndexPolicy(IndexPolicy.WAIT_FOR);
        final Contentlet contentlet = APILocator.getContentletAPI().checkin(draft, admin, false);
        assertEquals(admin.getUserId(), contentlet.getModUser());

        final String result = render(request(null), contentlet);

        assertCommonRules(result);
        assertTrue(result, result.contains("[F:macro]"));
    }

    /**
     * Method to test: {@link RestrictedViewToolAccess#hasAccess(User)}
     * When: the user is anonymous, has no special role, has the Scripting Developer role or is a
     * CMS Administrator
     * Should: only grant access to the last two
     */
    @Test
    public void hasAccess_checksRoles() throws Exception {
        assertFalse(RestrictedViewToolAccess.hasAccess((User) null));
        assertFalse(RestrictedViewToolAccess.hasAccess(APILocator.getUserAPI().getAnonymousUser()));
        assertFalse(RestrictedViewToolAccess.hasAccess(limitedUser));
        assertFalse(RestrictedViewToolAccess.hasAccess(APILocator.systemUser()));
        assertTrue(RestrictedViewToolAccess.hasAccess(admin));

        final Role scripting = APILocator.getRoleAPI().loadRoleByKey(Role.SCRIPTING_DEVELOPER);
        final User developer = user(new UserDataGen().roles(scripting).nextPersisted());
        assertTrue(RestrictedViewToolAccess.hasAccess(developer));
        assertTrue(RestrictedViewToolAccess.userIdHasAccess(developer.getUserId()));
        assertFalse(RestrictedViewToolAccess.userIdHasAccess(limitedUser.getUserId()));
        assertFalse(RestrictedViewToolAccess.hasAccess(user(new UserDataGen()
                .roles(role(new RoleDataGen().nextPersisted())).nextPersisted())));
    }

    /**
     * Method to test: {@link DotCMSMacroWebAPI#getFileSystemFolder(String)}
     * When: the folder is WEB-INF, META-INF or outside the web application
     * Should: return an empty list
     */
    @Test
    public void macro_getFileSystemFolder_rejectsProtectedFolders() {
        final DotCMSMacroWebAPI macro = new DotCMSMacroWebAPI();
        for (final String folder : List.of("/WEB-INF", "/web-inf", "WEB-INF/classes", "/META-INF",
                "/..", "/html/../WEB-INF", "/html/../../", "..\\WEB-INF")) {
            assertTrue(folder, macro.getFileSystemFolder(folder).isEmpty());
        }
        assertEquals(null, DotCMSMacroWebAPI.resolveWebAppFolder("/../.."));
    }
}
