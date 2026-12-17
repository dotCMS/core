package com.dotcms.rest.api.v1.asset;

import com.dotcms.test.util.ApiTokenTestUtils;
import org.junit.ClassRule;

import com.dotcms.contenttype.business.ContentTypeAPI;
import com.dotcms.contenttype.exception.NotFoundInDbException;
import com.dotcms.contenttype.model.type.ContentType;
import com.dotcms.datagen.ContentletDataGen;
import com.dotcms.datagen.FileAssetDataGen;
import com.dotcms.datagen.FolderDataGen;
import com.dotcms.datagen.LanguageDataGen;
import com.dotcms.datagen.SiteDataGen;
import com.dotcms.datagen.TestUserUtils;
import com.dotcms.datagen.VariantDataGen;
import com.dotcms.mock.request.MockAttributeRequest;
import com.dotcms.mock.request.MockHeaderRequest;
import com.dotcms.mock.request.MockHttpRequestIntegrationTest;
import com.dotcms.mock.request.MockSessionRequest;
import com.dotcms.rest.api.v1.asset.view.AssetVersionsView;
import com.dotcms.rest.api.v1.asset.view.AssetView;
import com.dotcms.rest.api.v1.asset.view.FolderView;
import com.dotcms.rest.api.v1.asset.view.WebAssetView;
import com.dotcms.rest.exception.BadRequestException;
import com.dotcms.rest.exception.ConflictException;
import com.dotcms.util.IntegrationTestInitService;
import com.dotcms.variant.model.Variant;
import com.dotmarketing.beans.Host;
import com.dotmarketing.beans.Identifier;
import com.dotmarketing.beans.Permission;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.PermissionAPI;
import com.dotmarketing.common.db.DotConnect;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.portlets.contentlet.business.ContentletAPI;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.portlets.fileassets.business.FileAsset;
import com.dotmarketing.portlets.fileassets.business.FileAssetAPI;
import com.dotmarketing.portlets.folders.model.Folder;
import com.dotmarketing.portlets.languagesmanager.model.Language;
import com.dotmarketing.portlets.workflows.business.WorkflowAPI;
import com.dotmarketing.portlets.workflows.model.WorkflowScheme;
import com.dotmarketing.portlets.workflows.model.WorkflowStep;
import com.dotmarketing.portlets.workflows.model.WorkflowTask;
import com.dotmarketing.util.FileUtil;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.UUIDGenerator;
import com.liferay.portal.model.User;
import com.liferay.portal.util.WebKeys;
import io.vavr.control.Try;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import javax.servlet.http.HttpServletRequest;
import org.apache.commons.lang3.RandomStringUtils;
import org.glassfish.jersey.media.multipart.FormDataContentDisposition;
import org.jetbrains.annotations.NotNull;
import org.junit.Assert;
import org.junit.BeforeClass;
import org.junit.Test;

public class WebAssetHelperIntegrationTest {

    @ClassRule
    public static final ApiTokenTestUtils TOKEN_UTILS = new ApiTokenTestUtils();

    public static final String ASSET_PATH_TEMPLATE = "//%s/%s/%s/%s";
    static Host host;
    static File testFile;
    static File empty;

    static Folder foo;
    static Folder bar;

    static Language language;
    static Language defaultLanguage;

    @BeforeClass
    public static void prepare() throws Exception {
        IntegrationTestInitService.getInstance().init();

        defaultLanguage = APILocator.getLanguageAPI().getDefaultLanguage();
        language = new LanguageDataGen().nextPersisted();

        host = new SiteDataGen().nextPersisted(true);
        foo = new FolderDataGen().site(host).name("foo").nextPersisted();
        bar = new FolderDataGen().parent(foo).name("bar").nextPersisted();

        testFile = FileUtil.createTemporaryFile("lol", ".txt", RandomStringUtils.random(1000));
        empty = FileUtil.createTemporaryFile("empty", ".txt");

        final Contentlet contentlet = new FileAssetDataGen(bar, testFile).languageId(
                defaultLanguage.getId()).nextPersisted();

        final Variant variant = new VariantDataGen().nextPersisted();

        FileAssetDataGen.createNewVersion(contentlet, variant, language, Map.of());

    }

    String assetPath(){
        return String.format(ASSET_PATH_TEMPLATE, host.getHostname(), foo.getName(),
                bar.getName(), testFile.getName());
    }

    String emptyFilePath(){
        return String.format(ASSET_PATH_TEMPLATE, host.getHostname(), foo.getName(),
                bar.getName(), empty.getName());
    }

    String parentFolderPath(){
        return String.format(ASSET_PATH_TEMPLATE, host.getHostname(), foo.getName(),
                bar.getName(), "");
    }

    String nonExistingFolderPath(){
        return String.format(ASSET_PATH_TEMPLATE, host.getHostname(), foo.getName(),
                "/lol", "");
    }

    String rootFolderPath(){
        return String.format("//%s/", host.getHostname());
    }

    /**
     *  Method to test :  {@link WebAssetHelper#getAssetInfo(String, User)}
     *  Given Scenario: We submit a valid path to an assets file in two versions each in a different language
     *  Expected Result: We get the asset info
     * @throws DotDataException
     * @throws DotSecurityException
     */
    @Test
    public void TestGetFolderInfo() throws DotDataException, DotSecurityException {
        final String folderPath = parentFolderPath();
        Logger.info(this, "TestGetFolderInfo  ::  " +folderPath );
        WebAssetHelper webAssetHelper = WebAssetHelper.newInstance();
        final WebAssetView assetInfo = webAssetHelper.getAssetInfo(folderPath,
                APILocator.systemUser());
        Assert.assertNotNull(assetInfo);
        Assert.assertTrue(assetInfo instanceof FolderView);
        FolderView folderView = (FolderView) assetInfo;
        Assert.assertEquals(bar.getName(), folderView.name());

        final String langString1 = defaultLanguage.toString();

        Assert.assertNotNull(folderView.assets().versions());

        final long count = folderView.assets().versions().stream()
                .filter(version -> langString1.equalsIgnoreCase(version.lang()))
                .filter(version -> testFile.getName().equalsIgnoreCase(version.name())).count();

        Assert.assertEquals(1,count);

    }


    /**
     * Method to test :  {@link WebAssetHelper#getAssetInfo(String, User)}
     * Given Scenario: We submit an invalid path
     * Expected Result: 404 Not Found in the form of a NotFoundInDbException
     * @throws DotDataException
     * @throws DotSecurityException
     */
    @Test(expected = NotFoundInDbException.class)
    public void TestGetNonExistingFolderInfo() throws DotDataException, DotSecurityException {
        String folderPath = nonExistingFolderPath();
        Logger.info(this, "TestGetFolderInfo  ::  " +folderPath );
        WebAssetHelper webAssetHelper = WebAssetHelper.newInstance();
        final WebAssetView assetInfo = webAssetHelper.getAssetInfo(folderPath,
                APILocator.systemUser());
    }

    /**
     * Method to test :  {@link WebAssetHelper#getAssetInfo(String, User)}
     * Given Scenario: We submit a valid path using a limited user
     * Expected Result: We should not get the asset info back but a Security Exception
     * @throws DotDataException
     * @throws DotSecurityException
     */
    @Test
    public void TestGetFolderInfoWithLimitedUser() throws DotDataException, DotSecurityException {
        final User chrisPublisherUser = TestUserUtils.getChrisPublisherUser(host);

        //Give him access to the site and parent folder
        final Permission siteReadPermissions = new Permission(host.getPermissionId(),
                APILocator.getRoleAPI().getUserRole(chrisPublisherUser).getId(), PermissionAPI.PERMISSION_READ );
        APILocator.getPermissionAPI().save(siteReadPermissions, host, APILocator.systemUser(), false);

        final Folder sub = new FolderDataGen().parent(bar).name("restricted-folder-1").nextPersisted();
        final Folder folder = new FolderDataGen().site(host).parent(sub)
                .name("restricted-sub-folder-1").nextPersisted();
        String folderPath = parentFolderPath() + sub.getName() + "/" + folder.getName() + "/";
        WebAssetHelper webAssetHelper = WebAssetHelper.newInstance();
        Exception exception = null;
        try {
            webAssetHelper.getAssetInfo(folderPath, chrisPublisherUser);
        }catch (Exception e){
            exception = e;
        }
        Assert.assertNotNull(exception);
        Assert.assertTrue(exception instanceof DotSecurityException);
    }


    /**
     * Method to test :  {@link WebAssetHelper#getAssetInfo(String, User)}
     * Given Scenario: We submit a valid path using a limited user
     * Expected Result: We should not get the asset info back but a Security Exception
     * @throws DotDataException
     * @throws DotSecurityException
     */
    @Test
    public void TestGetSiteInfoLimitedUser() throws DotDataException, DotSecurityException {
        final Folder subBar = new FolderDataGen().parent(bar).name("bar2").nextPersisted();
        new FolderDataGen().site(host).parent(subBar).name("bar2-1").nextPersisted();
        final String folderPath = parentFolderPath() +  subBar.getName() + "/";
        final User chrisPublisherUser = TestUserUtils.getChrisPublisherUser(host);
        Logger.info(this, "TestGetFolderInfo  ::  " +folderPath );
        WebAssetHelper webAssetHelper = WebAssetHelper.newInstance();
        final WebAssetView assetInfo = webAssetHelper.getAssetInfo(folderPath, APILocator.systemUser());
        Assert.assertNotNull(assetInfo);

        final Permission siteReadPermissions = new Permission(host.getPermissionId(),
                APILocator.getRoleAPI().getUserRole(chrisPublisherUser).getId(), PermissionAPI.PERMISSION_READ );
        APILocator.getPermissionAPI().save(siteReadPermissions, host, APILocator.systemUser(), false);

        Exception exception = null;
        try {
            webAssetHelper.getAssetInfo(folderPath, chrisPublisherUser);
        }catch (Exception e){
            exception = e;
        }
        Assert.assertNotNull(exception);
        Assert.assertTrue(exception instanceof DotSecurityException);
    }

    /**
     * Method to test :  {@link WebAssetHelper#getAssetInfo(String, User)}
     * Given Scenario: Assuming a limited user has no access to sub-folders we want to test that they can't access them.
     * So we give our limited user Chris read access to a parent folder of this test's own, but not to its sub-folder,
     * then we feed our helper method getAssetInfo with the parent folder path.
     * The parent folder is not the shared {@code bar}: other methods in this class give Chris read access to
     * sub-folders of {@code bar}, and the permission check caches that decision for up to a minute
     * ({@code cache.permissionshortlived.seconds}), so {@code resetPermissionsUnder(bar)} would not hide them yet.
     * Expected Result: We should get access to the parent folder but not to the sub-folders
     * @throws DotDataException
     * @throws DotSecurityException
     */
    @Test
    public void TestLimitedUserHasNoAccessToSubFolders() throws DotDataException, DotSecurityException {
        //Create a parent folder only this test uses, with a sub-folder and a sub-sub-folder
        final Folder parent = new FolderDataGen().site(host)
                .name(String.format("limited-%s", RandomStringUtils.randomAlphabetic(5))).nextPersisted();
        final String folderName = String.format("bar-%s", RandomStringUtils.randomAlphabetic(5));
        final Folder subBar = new FolderDataGen().parent(parent).name(folderName).nextPersisted();
        final String subFolderName = String.format("sub-bar-%s", RandomStringUtils.randomAlphabetic(5));
        new FolderDataGen().site(host).parent(subBar).name(subFolderName).nextPersisted();
        final String folderPath = String.format("//%s/%s/", host.getHostname(), parent.getName());
        //Bring in our limited user
        final User chrisPublisherUser = TestUserUtils.getChrisPublisherUser(host);
        //Give him access to the parent folder
        final Permission siteReadPermissions = new Permission(host.getPermissionId(),
                APILocator.getRoleAPI().getUserRole(chrisPublisherUser).getId(), PermissionAPI.PERMISSION_READ );
        final PermissionAPI permissionAPI = APILocator.getPermissionAPI();
        permissionAPI.save(siteReadPermissions, host, APILocator.systemUser(), false);

        final Permission fooReadPermissions = new Permission(parent.getPermissionId(),
                APILocator.getRoleAPI().getUserRole(chrisPublisherUser).getId(), PermissionAPI.PERMISSION_READ );
        permissionAPI.save(fooReadPermissions, parent, APILocator.systemUser(), false);
        //Here we break the chain by not giving him access to the sub-folder
        permissionAPI.resetPermissionsUnder(parent);

        Logger.info(this, "TestGetFolderInfo  ::  " +folderPath );
        WebAssetHelper webAssetHelper = WebAssetHelper.newInstance();

        //Test we can access the parent folder
        final ResolvedAssetAndPath assetAndPath = AssetPathResolver.newInstance()
                .resolve(folderPath, chrisPublisherUser);

        //We should be able to access the parent folder
        //Now request the asset info
        final WebAssetView assetInfo = webAssetHelper.getAssetInfo(assetAndPath,false, chrisPublisherUser);
        // We should get the asset info back
        Assert.assertNotNull(assetInfo);
        Assert.assertTrue(assetInfo instanceof FolderView);
        FolderView folderView = (FolderView) assetInfo;
        //But no sub-folders should be returned
        Assert.assertNotNull(folderView.subFolders());
        Assert.assertTrue("sub-folders the limited user should not see: " + folderView.subFolders(),
                folderView.subFolders().isEmpty());
    }

    /**
     * Method to test : {@link WebAssetHelper#saveUpdateAsset(HttpServletRequest, FileUploadData, User)}
     * Given Scenario: The requested asset path ends in a name that the temp file layer would
     * rewrite, here one that starts with a period.
     * Expected Result: The asset is stored under the requested name, so a later request for the
     * same path finds it; the temp file's on-disk name is an internal detail.
     */
    @Test
    public void Test_Upload_Keeps_Requested_Asset_Name() throws DotDataException, DotSecurityException, IOException {
        final MockHeaderRequest request = getMockHeaderRequest();
        final File newTestFile = FileUtil.createTemporaryFile("lol", ".txt", RandomStringUtils.random(1000));
        final String requestedName = ".marker-" + RandomStringUtils.randomAlphanumeric(8) + ".txt";
        final String path = parentFolderPath() + requestedName;
        final FileUploadDetail detail = new FileUploadDetail(path, language.toString(), true);
        try (final InputStream inputStream = Files.newInputStream(newTestFile.toPath())) {
            final WebAssetHelper webAssetHelper = WebAssetHelper.newInstance();
            final FileUploadData form = new FileUploadData();
            form.setFileInputStream(inputStream);
            form.setContentDisposition(getFormDataContentDisposition(newTestFile));
            form.setAssetPath(path);
            form.setDetail(detail);
            final WebAssetView assetInfo = webAssetHelper.saveUpdateAsset(request, form, APILocator.systemUser());
            Assert.assertTrue(assetInfo instanceof AssetView);
            Assert.assertEquals(requestedName, ((AssetView) assetInfo).name());
        }
    }

    /**
     * Method to test : {@link WebAssetHelper#saveUpdateAsset(HttpServletRequest, FileUploadData, User)}
     * Given Scenario: We submit a valid path and a file
     * Expected Result: We get the asset info back as proof of success
     * @throws DotDataException
     * @throws DotSecurityException
     * @throws IOException
     */
    @Test
    public void TestUploadFile() throws DotDataException, DotSecurityException, IOException {

        final MockHeaderRequest request = getMockHeaderRequest();

        File newTestFile = FileUtil.createTemporaryFile("lol", ".txt", RandomStringUtils.random(1000));

        final FormDataContentDisposition formDataContentDisposition = getFormDataContentDisposition(
                newTestFile);

        final String path = parentFolderPath() + newTestFile.getName();

        final FileUploadDetail detail = new FileUploadDetail(path, language.toString(), true);

        final String langString2 = language.toString();

        try(final InputStream inputStream = Files.newInputStream(newTestFile.toPath())){
            WebAssetHelper webAssetHelper = WebAssetHelper.newInstance();
            FileUploadData form = new FileUploadData();
            form.setFileInputStream(inputStream);
            form.setContentDisposition(formDataContentDisposition);
            form.setAssetPath(path);
            form.setDetail(detail);

            final WebAssetView assetInfo = webAssetHelper.saveUpdateAsset(request, form, APILocator.systemUser());
            Assert.assertNotNull(assetInfo);
            Assert.assertTrue(assetInfo instanceof AssetView);
            AssetView assetView = (AssetView) assetInfo;
            Assert.assertTrue(assetView.lang().equalsIgnoreCase(langString2));
            Assert.assertEquals(newTestFile.getName(), assetView.name());
            Assert.assertTrue(assetView.live());
        }

    }

    /**
     * Method to test : {@link WebAssetHelper#saveUpdateAsset(HttpServletRequest, FileUploadData, User)}
     * Given Scenario: We submit a valid path using a limited user with view permission
     * Expected Result: We should get the asset info back
     * @throws DotDataException
     * @throws DotSecurityException
     * @throws IOException
     */
    @Test
    public void TestGetFolderInfoOnLimitedUserWithViewPermission() throws DotDataException, DotSecurityException, IOException {

        final User chrisPublisherUser = TestUserUtils.getChrisPublisherUser(host);

        //Give him access to the site and parent folder
        final Permission siteReadPermissions = new Permission(host.getPermissionId(),
                APILocator.getRoleAPI().getUserRole(chrisPublisherUser).getId(), PermissionAPI.PERMISSION_READ );
        APILocator.getPermissionAPI().save(siteReadPermissions, host, APILocator.systemUser(), false);

        //We need to assign Chris Publisher view permissions to the parent folder.  But that's it.
        // He should not be able to create new folders
        final String subFolderName = String.format("sub-bar-%s", RandomStringUtils.randomAlphabetic(5));
        final Folder subBar = new FolderDataGen().parent(bar).name(subFolderName).nextPersisted();

        final Permission viewPermission = new Permission(subBar.getPermissionId(),
                APILocator.getRoleAPI().getUserRole(chrisPublisherUser).getId(), PermissionAPI.PERMISSION_READ );
        APILocator.getPermissionAPI().save(viewPermission, subBar, APILocator.systemUser(), false);

        final MockHeaderRequest request = getMockHeaderRequest();
        File newTestFile = FileUtil.createTemporaryFile("lol", ".txt", RandomStringUtils.random(1000));
        final FormDataContentDisposition formDataContentDisposition = getFormDataContentDisposition(newTestFile);
        //We feed the component with a non-existing path. it can create it when instructed to do so. But this can open a security hole if not properly handled

        final String path = parentFolderPath() + subBar.getName() + "/";
        final FileUploadDetail detail = new FileUploadDetail(path, language.toString(), true);
        WebAssetHelper webAssetHelper = WebAssetHelper.newInstance();
        FileUploadData form = new FileUploadData();
        // No file input stream means the request only contains a folder path and no file
        form.setFileInputStream(null);
        form.setContentDisposition(formDataContentDisposition);
        form.setAssetPath(path);
        form.setDetail(detail);

        final WebAssetView assetInfo = webAssetHelper.saveUpdateAsset(request, form, chrisPublisherUser);
        Assert.assertNotNull(assetInfo);
    }

    /**
     * Method to test : {@link WebAssetHelper#saveUpdateAsset(HttpServletRequest, FileUploadData, User)}
     * Given Scenario: We submit a valid path using a limited user with view permission
     * Expected Result: We should get a security exception since the user has no permission to create new folders
     * @throws DotDataException
     * @throws DotSecurityException
     * @throws IOException
     */
    @Test
    public void TestUploadFileWithUserWithViewPermission() throws DotDataException, DotSecurityException, IOException {

        final User chrisPublisherUser = TestUserUtils.getChrisPublisherUser(host);

        //Give him access to the site and parent folder
        final Permission siteReadPermissions = new Permission(host.getPermissionId(),
                APILocator.getRoleAPI().getUserRole(chrisPublisherUser).getId(), PermissionAPI.PERMISSION_READ );
        APILocator.getPermissionAPI().save(siteReadPermissions, host, APILocator.systemUser(), false);

        //We need to assign Chris Publisher view permissions to the parent folder.  But that's it.
        // He should not be able to create new folders
        final String subFolderName = String.format("sub-bar-%s", RandomStringUtils.randomAlphabetic(5));
        final Folder subBar = new FolderDataGen().parent(bar).name(subFolderName).nextPersisted();

        final Permission viewPermission = new Permission(subBar.getPermissionId(),
                APILocator.getRoleAPI().getUserRole(chrisPublisherUser).getId(), PermissionAPI.PERMISSION_PUBLISH );
        APILocator.getPermissionAPI().save(viewPermission, subBar, APILocator.systemUser(), false);

        final MockHeaderRequest request = getMockHeaderRequest();
        File newTestFile = FileUtil.createTemporaryFile("lol", ".txt", RandomStringUtils.random(1000));
        final FormDataContentDisposition formDataContentDisposition = getFormDataContentDisposition(newTestFile);
        //We feed the component with a non-existing path. it can create it when instructed to do so. But this can open a security hole if not properly handled

        final String path = parentFolderPath() + subBar.getName() + "/" ;
        final FileUploadDetail detail = new FileUploadDetail(path, language.toString(), true);

        try(final InputStream inputStream = Files.newInputStream(newTestFile.toPath())){
            final WebAssetHelper webAssetHelper = WebAssetHelper.newInstance();
            final FileUploadData form = new FileUploadData();
            form.setFileInputStream(inputStream);
            form.setContentDisposition(formDataContentDisposition);
            form.setAssetPath(path);
            form.setDetail(detail);
            Exception exception = null;
            try {
                 webAssetHelper.saveUpdateAsset(request, form, chrisPublisherUser);
            }catch (Exception e){
                exception = e;
            }
            Assert.assertNotNull(exception);
            Assert.assertTrue(exception instanceof DotSecurityException);
        }

    }


    /**
     * We're testing that even when no System Workflow is assigned to FileAsset we can still save content
     * Given scenario:  We remove system wf from FileAsset then we create a new file using WebAssetHelper
     * Expected Results: Even when no system-workflow is available we should be able to save content
     * @throws DotDataException
     * @throws DotSecurityException
     * @throws IOException
     */
    @Test
    public void Test_Save_FilAsset_No_System_Workflow() throws DotDataException, DotSecurityException, IOException {
        final User user = APILocator.systemUser();
        final ContentTypeAPI contentTypeAPI = APILocator.getContentTypeAPI(user);
        ContentType fileAssetContentType = contentTypeAPI.find("FileAsset");
        final WorkflowAPI workflowAPI = APILocator.getWorkflowAPI();
        final List<WorkflowScheme> schemesForContentType = workflowAPI.findSchemesForContentType(fileAssetContentType);

        try {
            workflowAPI.saveSchemeIdsForContentType(fileAssetContentType, Set.of());
            WebAssetHelper webAssetHelper = WebAssetHelper.newInstance();

            final File newTestFile = FileUtil.createTemporaryFile("lol", ".txt",
                    RandomStringUtils.random(1000));
            final Folder folder = new FolderDataGen().site(host).nextPersisted();
            final Language lang = new LanguageDataGen().nextPersisted();

            final Contentlet contentlet = webAssetHelper.makeFileAsset(newTestFile, host, folder, user, lang);
            final Contentlet savedAsset = webAssetHelper.checkinOrPublish(contentlet, user, true);
            Assert.assertTrue(savedAsset.isLive());
        }finally {
            workflowAPI.saveSchemeIdsForContentType(fileAssetContentType,
                    schemesForContentType.stream().map(WorkflowScheme::getId).collect(Collectors.toSet())
            );
        }
    }

        /**
         * Helper method to create a FormDataContentDisposition object
         * @param newTestFile
         * @return
         */
    private static FormDataContentDisposition getFormDataContentDisposition(File newTestFile) {
        return FormDataContentDisposition
                .name(newTestFile.getName())
                .fileName(newTestFile.getName())
                .size(newTestFile.length())
                .build();
    }

    /**
     * Helper method to create a MockHeaderRequest object
     * @return
     */
    @NotNull
    /**
     * Builds an admin request authenticated with a Bearer API token.
     *
     * @return the request
     */
    private static MockHeaderRequest getMockHeaderRequest() {
        final MockHeaderRequest request = new MockHeaderRequest(
                (
                        new MockSessionRequest(new MockAttributeRequest(new MockHttpRequestIntegrationTest("localhost", "/").request()).request())
                ).request()
        );

        request.setHeader("Authorization", TOKEN_UTILS.adminBearerHeader());
        request.setHeader("User-Agent", "Fake-Agent");
        request.setHeader("Host", "localhost");
        request.setHeader("Origin", "localhost");
        request.setAttribute(WebKeys.USER, APILocator.systemUser());
        return request;
    }


    /**
     * Scenario  We had a bug where stuff sent to live under site's root folder would end up in the system folder
     * Expected Result: We send a file to live under the root folder, and it ends up there and not in the system folder.
     * We validate checking the info saved on the identifier table verifying the host_inode is the same host inode and never SYSTEM_HOST
     * Method to test : {@link WebAssetHelper#saveUpdateAsset(HttpServletRequest, FileUploadData, User)}
     * @throws DotDataException
     * @throws DotSecurityException
     * @throws IOException
     */
     @Test
     public void Test_Upload_File_Under_Root() throws DotDataException, DotSecurityException, IOException {
        final MockHeaderRequest request = getMockHeaderRequest();
        final File newTestFile = FileUtil.createTemporaryFile("robots", ".txt", RandomStringUtils.random(1000));
        final FormDataContentDisposition formDataContentDisposition = getFormDataContentDisposition(newTestFile);
        final String path = rootFolderPath() + newTestFile.getName();

        final FileUploadDetail detail = new FileUploadDetail(path, language.toString(), true);

        try(final InputStream inputStream = Files.newInputStream(newTestFile.toPath())){
            final WebAssetHelper webAssetHelper = WebAssetHelper.newInstance();
            final FileUploadData form = new FileUploadData();
            form.setFileInputStream(inputStream);
            form.setContentDisposition(formDataContentDisposition);
            form.setAssetPath(path);
            form.setDetail(detail);

            final WebAssetView assetInfo = webAssetHelper.saveUpdateAsset(request, form, APILocator.systemUser());
            Assert.assertNotNull(assetInfo);
            Assert.assertTrue(assetInfo instanceof AssetView);
            AssetView assetView = (AssetView) assetInfo;
            Assert.assertTrue(assetView.live());

            @SuppressWarnings("unchecked")
            final List<Map<String,String>> results = new DotConnect().setSQL(
                        "select * from identifier i where i.id = ?"
                    ).addParam(assetView.identifier())
                    .loadResults();

            Assert.assertEquals(1, results.size());
            final Map<String, String> map = results.get(0);
            Assert.assertEquals(newTestFile.getName(), map.get("asset_name"));
            Assert.assertEquals(host.getIdentifier(), map.get("host_inode"));
        }
     }

    /**
     * Method to test : {@link WebAssetHelper#saveUpdateAsset(HttpServletRequest, FileUploadData, User)}
     * Given Scenario: We submit a valid path and a file in two different languages
     * Expected Result: We get the asset info back as proof of success and no exception should arise
     * @throws DotDataException
     * @throws DotSecurityException
     * @throws IOException
     */
    @Test
    public void Test_Upload_File_In_Multiple_Languages() throws DotDataException, DotSecurityException, IOException {

        final Language secondLang = new LanguageDataGen().nextPersisted();
        final File newTestFile = FileUtil.createTemporaryFile("multi-lang-example", ".txt", RandomStringUtils.random(1000));
        final String path = rootFolderPath() + newTestFile.getName();
        final boolean live = true;

        pushFileForLanguageThenValidate(newTestFile, path, language.toString(), live);
        pushFileForLanguageThenValidate(newTestFile, path, secondLang.toString(), live);
    }

    /**
     * Method to test : {@link WebAssetHelper#saveUpdateAsset(HttpServletRequest, FileUploadData, User)}
     * Given Scenario: We submit a valid path and a file then we archive it
     * Expected Result: We get the asset info back as proof of success and the asset should be unarchived
     * @throws DotDataException
     * @throws DotSecurityException
     * @throws IOException
     */
    @Test
    public void Test_Upload_File_Archive_Then_Update() throws DotDataException, DotSecurityException, IOException {

        final File newTestFile = FileUtil.createTemporaryFile("archive-me", ".txt", RandomStringUtils.random(1000));
        final String path = rootFolderPath() + newTestFile.getName();
        final boolean live = true;

        pushFileForLanguageThenValidate(newTestFile, path, language.toString(), live);

        final WebAssetHelper webAssetHelper = WebAssetHelper.newInstance();
        final WebAssetView assetInfo = webAssetHelper.getAssetInfo(path, APILocator.systemUser());

        Assert.assertTrue(assetInfo instanceof AssetVersionsView);
        final AssetVersionsView assetVersionsView = (AssetVersionsView) assetInfo;
        AssetView assetView = assetVersionsView.versions().get(0);

        final ContentletAPI contentletAPI = APILocator.getContentletAPI();

        final Contentlet fileAsset = contentletAPI.findContentletByIdentifierAnyLanguage(assetView.identifier()) ;
        contentletAPI.archive(fileAsset, APILocator.systemUser(), false);

        //Pushing again should unarchive. The identifier is passed so a failure diagnostic can read
        //the archived asset's workflow state, which a lookup by path cannot find while it is archived.
        pushFileForLanguageThenValidate(newTestFile, path, language.toString(), live, assetView.identifier());

        final Contentlet unarchived = contentletAPI.findContentletByIdentifierAnyLanguage(
                assetView.identifier());
        Assert.assertFalse(unarchived.isArchived());

    }

    /**
     * Method to test : {@link WebAssetHelper#saveUpdateAsset(HttpServletRequest, FileUploadData, User)}
     * Given Scenario: This should emulate the scenario where a file is uploaded and then published several times
     * What we intend to create is several versions of the same asset and then archive it then publish it again
     * Expected Result: We get the asset info back as proof of success and the asset should be unarchived. No version should remain archived
     * @throws DotDataException
     * @throws DotSecurityException
     * @throws IOException
     */
    @Test
    public void Test_Upload_File_Archive_Then_Publish_Several_Times() throws DotDataException, DotSecurityException, IOException {

        final WebAssetHelper webAssetHelper = WebAssetHelper.newInstance();
        final ContentletAPI contentletAPI = APILocator.getContentletAPI();
        final File newTestFile = FileUtil.createTemporaryFile("also-archive-me", ".txt", RandomStringUtils.random(1000));
        final String path = rootFolderPath() + newTestFile.getName();

        final Contentlet contentlet = new FileAssetDataGen(newTestFile).title("lol")
                .languageId(language.getId()).host(host).nextPersisted();

        final WebAssetView assetInfo = webAssetHelper.getAssetInfo(path, APILocator.systemUser());
        Assert.assertTrue(assetInfo instanceof AssetVersionsView);
        final AssetVersionsView assetVersionsView = (AssetVersionsView) assetInfo;
        AssetView assetView = assetVersionsView.versions().get(0);
        Assert.assertEquals(contentlet.getIdentifier(), assetView.identifier());

        pushFileForLanguageThenValidate(newTestFile, path, language.toString(), false, contentlet.getIdentifier());
        pushFileForLanguageThenValidate(newTestFile, path, language.toString(), true, contentlet.getIdentifier());

        contentletAPI.archive(contentlet, APILocator.systemUser(), false);

        final List<Contentlet> allVersions = contentletAPI.findAllVersions(
                new Identifier(contentlet.getIdentifier()), APILocator.systemUser(), false);

        //Not all versions here are live or working old versions are neither live nor working, but they all should be archived
        Assert.assertTrue(allVersions.stream().allMatch(c-> Try.of(c::isArchived).getOrElse(false)));
        //Test at least one version is neither live nor working. This is an obvious scenario since we have several version of the same asset
        Assert.assertTrue(allVersions.stream().anyMatch(c-> Try.of(()->!c.isWorking() && !c.isLive()).getOrElse(false)));
        //Now this should generate a new version (obviously unarchived) and should succeed
        pushFileForLanguageThenValidate(newTestFile, path, language.toString(), true, contentlet.getIdentifier());
        //Test nothing remains archived
        //We can still use the same collection of versions since the archive method is calculated on the fly
        Assert.assertTrue(allVersions.stream().noneMatch(c-> Try.of(c::isArchived).getOrElse(false)));
    }



    /**
     * Helper method to Send a file in a given language and validate the result
     * @param newTestFile
     * @param path
     * @param langString
     * @throws IOException
     * @throws DotDataException
     * @throws DotSecurityException
     */
    private static void pushFileForLanguageThenValidate(final File newTestFile, final String path, final String langString, final boolean live) throws IOException, DotDataException, DotSecurityException {
        pushFileForLanguageThenValidate(newTestFile, path, langString, live, null);
    }

    /**
     * Same as {@link #pushFileForLanguageThenValidate(File, String, String, boolean)}, but when the
     * save fails the failure message looks the asset up by the given identifier. A path lookup does
     * not find an asset that is archived, which is the state the save leaves behind in the archive
     * then update test.
     *
     * @param identifier the identifier of the asset, or null to look it up by path
     */
    private static void pushFileForLanguageThenValidate(final File newTestFile, final String path, final String langString, final boolean live, final String identifier) throws IOException, DotDataException, DotSecurityException {
        final FormDataContentDisposition formDataContentDisposition = getFormDataContentDisposition(newTestFile);
        try(final InputStream inputStream = Files.newInputStream(newTestFile.toPath())){
            final WebAssetHelper webAssetHelper = WebAssetHelper.newInstance();
            final MockHeaderRequest request = getMockHeaderRequest();
            final FileUploadData form = new FileUploadData();
            form.setFileInputStream(inputStream);
            form.setContentDisposition(formDataContentDisposition);
            form.setAssetPath(path);
            form.setDetail(new FileUploadDetail(path, langString, live));

            final WebAssetView assetInfo;
            try {
                assetInfo = webAssetHelper.saveUpdateAsset(request, form, APILocator.systemUser());
            } catch (RuntimeException e) {
                throw new AssertionError(describeWorkflowState(path, identifier, e), e);
            }
            Assert.assertNotNull(assetInfo);
            Assert.assertTrue(assetInfo instanceof AssetView);
            AssetView assetView = (AssetView) assetInfo;
            Assert.assertEquals(live, assetView.live());
        }
    }

    /**
     * Builds the failure message used when saving an asset fails, so a rare workflow failure such as
     * "The Workflow Action [...] is not available in the Workflow Step the content is currently in"
     * explains itself. For every language of the asset it reports the versions' flags, the workflow
     * task row read straight from the database, the task and steps the workflow API returns for the
     * content (which come from caches), and the actions each of those steps offers. A disagreement
     * between the database row and the cached values means a stale workflow cache; the schemes of
     * the FileAsset content type show whether another test left a scheme or step assigned to it.
     * It is only called once the save has already failed.
     *
     * @param path       the path of the asset that was being saved
     * @param identifier the identifier of the asset, or null to look it up by path (which cannot
     *                   find an archived asset)
     * @param failure    the exception thrown by the save
     * @return the failure message
     */
    private static String describeWorkflowState(final String path, final String identifier,
            final RuntimeException failure) {

        final StringBuilder message = new StringBuilder("Saving the asset at [").append(path)
                .append("] failed with: ").append(failure);
        try {
            final User systemUser = APILocator.systemUser();
            final WorkflowAPI workflowAPI = APILocator.getWorkflowAPI();
            message.append("; FileAsset schemes: ").append(workflowAPI.findSchemesForContentType(
                    APILocator.getContentTypeAPI(systemUser).find("FileAsset")).stream()
                    .map(scheme -> scheme.getName() + "/" + scheme.getId())
                    .collect(Collectors.toList()));

            final String assetIdentifier = null != identifier ? identifier
                    : ((AssetVersionsView) WebAssetHelper.newInstance().getAssetInfo(path, systemUser))
                            .versions().get(0).identifier();
            final Set<Long> languagesSeen = new HashSet<>();
            for (final Contentlet version : APILocator.getContentletAPI()
                    .findAllVersions(new Identifier(assetIdentifier), systemUser, false)) {

                message.append("; version inode=").append(version.getInode())
                        .append(" languageId=").append(version.getLanguageId())
                        .append(" working=").append(Try.of(version::isWorking).getOrNull())
                        .append(" live=").append(Try.of(version::isLive).getOrNull())
                        .append(" archived=").append(Try.of(version::isArchived).getOrNull());
                if (languagesSeen.add(version.getLanguageId())) {
                    describeWorkflowStateOfLanguage(message, workflowAPI, systemUser, version);
                }
            }
        } catch (Exception e) {
            message.append("; could not collect the workflow state: ").append(e);
        }
        return message.toString();
    }

    /**
     * Appends the workflow state of one language of an asset to the failure message built by
     * {@link #describeWorkflowState(String, String, RuntimeException)}: the task row in the database, the
     * task and steps returned by the workflow API, and the actions of the steps involved.
     *
     * @param message     the message being built
     * @param workflowAPI the workflow API
     * @param systemUser  the user used to look up actions
     * @param version     any version of the asset in the language to describe
     * @throws Exception if the state cannot be read
     */
    private static void describeWorkflowStateOfLanguage(final StringBuilder message,
            final WorkflowAPI workflowAPI, final User systemUser, final Contentlet version)
            throws Exception {

        final List<Map<String, Object>> taskRows = new DotConnect().setSQL(
                        "select wt.status, ws.name as step_name, ws.scheme_id, wt.mod_date "
                                + "from workflow_task wt left join workflow_step ws on ws.id = wt.status "
                                + "where wt.webasset = ? and wt.language_id = ?")
                .addParam(version.getIdentifier()).addParam(version.getLanguageId())
                .loadObjectResults();
        message.append("; languageId=").append(version.getLanguageId())
                .append(" task row in the database=").append(taskRows);

        final WorkflowTask cachedTask = workflowAPI.findTaskByContentlet(version);
        message.append(" task from the workflow API=")
                .append(null == cachedTask ? "none" : cachedTask.getStatus());

        final Set<String> stepIds = new HashSet<>();
        taskRows.forEach(row -> stepIds.add(String.valueOf(row.get("status"))));
        if (null != cachedTask) {
            stepIds.add(cachedTask.getStatus());
        }
        final List<WorkflowStep> steps = workflowAPI.findStepsByContentlet(version, false);
        steps.forEach(step -> stepIds.add(step.getId()));
        message.append(" steps from the workflow API=")
                .append(steps.stream().map(WorkflowStep::getName).collect(Collectors.toList()));

        for (final String stepId : stepIds) {
            final WorkflowStep step = Try.of(() -> workflowAPI.findStep(stepId)).getOrNull();
            if (null != step) {
                message.append(" actions of step ").append(step.getName()).append("/")
                        .append(stepId).append("=")
                        .append(workflowAPI.findActions(step, systemUser).stream()
                                .map(action -> action.getName() + "/" + action.getId())
                                .collect(Collectors.toList()));
            }
        }
    }

    /**
     * Method to test : {@link WebAssetHelper#saveUpdateAsset(HttpServletRequest, FileUploadData, User)}
     * Given Scenario: We submit a valid path and an empty file
     * Expected Result: We get the asset info back as proof of success. We should be able to upload empty files
     * @throws DotDataException
     * @throws DotSecurityException
     * @throws IOException
     */
    @Test
    public void TestUploadEmptyFile() throws DotDataException, DotSecurityException, IOException {

        final MockHeaderRequest request = getMockHeaderRequest();

        File newTestFile = FileUtil.createTemporaryFile("lol", ".txt");

        Assert.assertEquals(0, newTestFile.length());

        final FormDataContentDisposition formDataContentDisposition = getFormDataContentDisposition(
                newTestFile);

        final String path = parentFolderPath() + newTestFile.getName();

        final FileUploadDetail detail = new FileUploadDetail(path, language.toString(), true);

        final String langString2 = language.toString();

        try(final InputStream inputStream = Files.newInputStream(newTestFile.toPath())){
            WebAssetHelper webAssetHelper = WebAssetHelper.newInstance();
            FileUploadData form = new FileUploadData();
            form.setFileInputStream(inputStream);
            form.setContentDisposition(formDataContentDisposition);
            form.setAssetPath(path);
            form.setDetail(detail);

            final WebAssetView assetInfo = webAssetHelper.saveUpdateAsset(request, form, APILocator.systemUser());
            Assert.assertNotNull(assetInfo);
            Assert.assertTrue(assetInfo instanceof AssetView);
            AssetView assetView = (AssetView) assetInfo;
            Assert.assertTrue(assetView.lang().equalsIgnoreCase(langString2));
            Assert.assertEquals(newTestFile.getName(), assetView.name());
            Assert.assertTrue(assetView.live());
            final long size = (long)assetView.metadata().get("size");
            Assert.assertEquals(0L, size);

        }

    }

    /**
     * Method to test : {@link WebAssetHelper#getAsset(AssetsRequestForm, User)}
     * Given Scenario: We submit a valid path to retrieve a file
     * Expected Result: We get the asset content back as proof of success
     * @throws DotDataException
     * @throws DotSecurityException
     * @throws IOException
     */
    @Test
    public void TestDownloadFile() throws DotDataException, DotSecurityException {
        final AssetsRequestForm form = AssetsRequestForm.builder()
                .assetPath(assetPath()).language(defaultLanguage.toString()).live(false)
                .build();
        WebAssetHelper webAssetHelper = WebAssetHelper.newInstance();
        final FileAsset asset = webAssetHelper.getAsset(form, APILocator.systemUser());
        Assert.assertNotNull(asset);
        Assert.assertTrue(asset.getFileAsset().exists());
        Assert.assertEquals(testFile.length(), asset.getFileAsset().length());
    }

    /**
     * Method to test : {@link WebAssetHelper#getAsset(AssetsRequestForm, User)}
     * Given Scenario: We submit a valid path to retrieve a file
     * Expected Result: We get the asset content back as proof of success
     * @throws DotDataException
     * @throws DotSecurityException
     * @throws IOException
     */
    @Test(expected = NotFoundInDbException.class)
    public void TestDownloadFileDifferentLang() throws DotDataException, DotSecurityException {

        final Language anyLang = new LanguageDataGen().nextPersisted();

        final AssetsRequestForm form = AssetsRequestForm.builder()
                .assetPath(assetPath()).language(anyLang.toString()).live(false)
                .build();
        WebAssetHelper webAssetHelper = WebAssetHelper.newInstance();
        final FileAsset assetContent = webAssetHelper.getAsset(form, APILocator.systemUser());
        Assert.assertNotNull(assetContent);
        Assert.assertTrue(assetContent.getFileAsset().exists());
        Assert.assertEquals(testFile.length(), assetContent.getFileAsset().length());
    }

    /**
     * Method to test : {@link WebAssetHelper#getAsset(AssetsRequestForm, User)}
     * Given Scenario: We submit a valid path for file but using an invalid language
     * Expected Result: We should get BadRequestException
     * @throws DotDataException
     * @throws DotSecurityException
     * @throws IOException
     */
    @Test(expected = IllegalArgumentException.class)
    public void TestDownloadFileInvalidLanguage() throws DotDataException, DotSecurityException {
        final AssetsRequestForm form = AssetsRequestForm.builder()
                .assetPath(assetPath()).language("nonExisting_lang").live(false)
                .build();
        WebAssetHelper webAssetHelper = WebAssetHelper.newInstance();
        webAssetHelper.getAsset(form, APILocator.systemUser());
    }

    /**
     * Method to test : {@link WebAssetHelper#parseLang(String, boolean)}
     * Given Scenario: We're testing various scenarios here,
     *       First we test sending an invalid lang expect a default lang
     *       Send an empty lang and expect an empty optional
     *       Send a valid lang with no country and expect the same lang back
     * Expected Results: When defaultLangFallback is true, we should get the default lang back
     *                   When defaultLangFallback is false, we should get an empty optional
     *                   When we send a valid lang with no country, we should get the same lang back
     *                   When we send a valid lang with a country, we should get the same lang back
     */
    @Test
    public void Test_Parse_Language(){

        final WebAssetHelper webAssetHelper = WebAssetHelper.newInstance();

        //Upon invalid language when defaultLangFallback is true, we should get the default language back
        final Optional<Language> def = webAssetHelper.parseLang("",true);
        Assert.assertFalse(def.isEmpty());
        Assert.assertEquals(def.get(), defaultLanguage);

        //Upon invalid language when defaultLangFallback is false, we should get an empty optional
        final Optional<Language> empty1 = webAssetHelper.parseLang("",false);
        Assert.assertTrue(empty1.isEmpty());

        final Language countryLessLang = new LanguageDataGen().languageCode("lol").languageName("lol").countryCode("").country("").nextPersisted();
        final Language language1 = new LanguageDataGen().nextPersisted();
        try {
            //Test upon passing a language lacking country code nothing breaks
            final Optional<Language> countryLess = webAssetHelper.parseLang(
                    countryLessLang.getLanguageCode(), false);
            Assert.assertFalse(countryLess.isEmpty());
            Assert.assertEquals(countryLess.get(), countryLessLang);

            //Test that upon passing a valid language with country  we get the same language back
            final Optional<Language> fullLang = webAssetHelper.parseLang(language1.toString(), false);
            Assert.assertEquals(fullLang.get(), language1);

        }finally {
            LanguageDataGen.remove(countryLessLang);
            LanguageDataGen.remove(language1);
        }

    }

    /**
     * Method to test : {@link WebAssetHelper#archiveAsset(String, User)}
     * Given Scenario: We submit a valid path to delete a file
     * Expected Result: We get the asset content back as proof of success
     * @throws DotDataException
     * @throws DotSecurityException
     */
    @Test
    public void Test_Archive_File() throws DotDataException, DotSecurityException {
        final WebAssetHelper webAssetHelper = WebAssetHelper.newInstance();

        Folder foo2 = new FolderDataGen().site(host).name("foo2").nextPersisted();
        Folder bar2 = new FolderDataGen().parent(foo2).name("bar2").nextPersisted();

        new FileAssetDataGen(bar2, testFile).languageId(defaultLanguage.getId()).nextPersisted();

        String assetPath = String.format(ASSET_PATH_TEMPLATE, host.getHostname(), foo2.getName(),
                bar2.getName(), testFile.getName());

        webAssetHelper.archiveAsset(assetPath, APILocator.systemUser());

    }


    /**
     * Method to test : {@link WebAssetHelper#deleteAsset(String, User)}
     * Given Scenario: We submit a valid path to delete a file
     * Expected Result: We get the asset content back as proof of success
     * @throws DotDataException
     * @throws DotSecurityException
     */
    @Test
    public void Test_Delete_File_Then_Delete_Folder() throws DotDataException, DotSecurityException {
        final WebAssetHelper webAssetHelper = WebAssetHelper.newInstance();

        Folder foo3 = new FolderDataGen().site(host).name("foo3").nextPersisted();
        Folder bar3 = new FolderDataGen().parent(foo3).name("bar3").nextPersisted();

        new FileAssetDataGen(bar3, testFile).languageId(defaultLanguage.getId()).nextPersisted();

        String assetPath = String.format(ASSET_PATH_TEMPLATE, host.getHostname(), foo3.getName(),
                bar3.getName(), testFile.getName());


        webAssetHelper.deleteAsset(assetPath, APILocator.systemUser());

        final String folderPath = assetPath.replaceFirst(testFile.getName(), "");
        webAssetHelper.deleteFolder(folderPath, APILocator.systemUser());

    }


    /**
     * Method to test : {@link WebAssetHelper#getAssetInfo(String, User)}
     * Given Scenario: First we create a file asset then we publish it making it be live and working at the same time.
     * Expected Result: We should one single version of the asset with the same inode for both working and live.
     * Once more versions get added we should see the inode change for the working version but not for the live version.
     * @throws DotDataException
     * @throws DotSecurityException
     * @throws IOException
     */
    @Test
    public void Test_Retrieve_All_Versions()
            throws DotDataException, DotSecurityException, IOException {

        final File testFile2 = FileUtil.createTemporaryFile("lol", ".txt", RandomStringUtils.random(1000));
        final String path = String.format(ASSET_PATH_TEMPLATE, host.getHostname(), foo.getName(),
                bar.getName(), testFile2.getName());

        final Contentlet contentlet = new FileAssetDataGen(bar, testFile2).languageId(
                defaultLanguage.getId()).nextPersisted();

        ContentletDataGen.publish(contentlet);

        final WebAssetHelper webAssetHelper = WebAssetHelper.newInstance();
        final AssetVersionsView assetInfo = (AssetVersionsView) webAssetHelper.getAssetInfo(path, APILocator.systemUser());

        //At this point both working in and live are the same  inode therefore we should get back only 1 version
        Assert.assertEquals(1, assetInfo.versions().size());
        final AssetView singleVersionedAsset = assetInfo.versions().get(0);
        Assert.assertTrue(singleVersionedAsset.live());
        Assert.assertTrue(singleVersionedAsset.working());

        //Now we create a new version with a brand-new file different from the previous one
        final File testFile3 = FileUtil.createTemporaryFile("new-lol", ".txt", RandomStringUtils.random(1000));
        final Contentlet checkout = ContentletDataGen.checkout(contentlet);
        checkout.getMap().put(Contentlet.TITTLE_KEY, "new title");
        checkout.getMap().put(FileAssetAPI.BINARY_FIELD,testFile3);

        final String newInode = UUIDGenerator.generateUuid();
        checkout.setInode(newInode);
        final Contentlet checkin = ContentletDataGen.checkin(checkout);
        System.out.println(checkin);

        final AssetVersionsView withMultipleVersions = (AssetVersionsView) webAssetHelper.getAssetInfo(path, APILocator.systemUser());
        Assert.assertEquals(2, withMultipleVersions.versions().size());

        Assert.assertEquals(1,
                withMultipleVersions.versions().stream().filter(AssetView::live).count());

        Assert.assertEquals(1,
                withMultipleVersions.versions().stream().filter(assetView -> !assetView.live()).count());

        //Now validate the working state
        Assert.assertEquals(1,
                withMultipleVersions.versions().stream().filter(AssetView::working).count());

        Assert.assertEquals(1,
                withMultipleVersions.versions().stream().filter(assetView -> !assetView.working()).count());

    }

    /**
     * Method to test: {@link WebAssetHelper#normalize(String)}
     * Given Scenario: Test the normalize method with various input patterns
     * Expected Result: The method should properly normalize paths according to the rules:
     * - Remove whitespace and trailing dots
     * - Replace multiple slashes with single slash
     * - Ensure path starts with //
     * - Ensure path ends with /
     */
    @Test
    public void Test_Normalize_Path() {
        // Test basic normalization
        Assert.assertEquals("//site/folder/", WebAssetHelper.normalize("site/folder"));
        Assert.assertEquals("//site/folder/", WebAssetHelper.normalize("/site/folder"));
        Assert.assertEquals("//site/folder/", WebAssetHelper.normalize("//site/folder"));
        Assert.assertEquals("//site/folder/", WebAssetHelper.normalize("//site/folder/"));
        
        // Test whitespace removal
        Assert.assertEquals("//site/folder/", WebAssetHelper.normalize(" site / folder "));
        Assert.assertEquals("//site/folder/", WebAssetHelper.normalize("\t site \n / \t folder \n"));
        
        // Test multiple slash replacement
        Assert.assertEquals("//site/folder/", WebAssetHelper.normalize("///site////folder///"));
        Assert.assertEquals("//site/folder/", WebAssetHelper.normalize("//site//folder//"));
        
        // Test trailing dots removal
        Assert.assertEquals("//site/folder/", WebAssetHelper.normalize("site/folder..."));

        // Test complex cases
        Assert.assertEquals("//", WebAssetHelper.normalize(""));
        Assert.assertEquals("//", WebAssetHelper.normalize("/"));
        Assert.assertEquals("//", WebAssetHelper.normalize("//"));
        Assert.assertEquals("//", WebAssetHelper.normalize("   "));
        
        // Test edge cases
        Assert.assertEquals("//a/", WebAssetHelper.normalize("a"));
        Assert.assertEquals("//a/b/c/", WebAssetHelper.normalize("a/b/c"));
    }

    /**
     * Method to test: {@link WebAssetHelper#saveNewFolder(String, AbstractFolderDetail, User)}
     * Given Scenario: Create a new folder with valid path and folder details
     * Expected Result: Folder should be created successfully and return a FolderView
     * @throws DotDataException
     * @throws DotSecurityException
     */
    @Test
    public void Test_Save_New_Folder_Success() throws DotDataException, DotSecurityException {
        final WebAssetHelper webAssetHelper = WebAssetHelper.newInstance();
        final String folderName = "new-test-folder-" + RandomStringUtils.randomAlphabetic(5);
        final String folderPath = String.format("//%s/%s/", host.getHostname(), folderName);
        
        final FolderDetail folderDetail = FolderDetail.builder()
                .title("Test Folder Title")
                .showOnMenu(true)
                .sortOrder(100)
                .fileMasks(List.of("*.jpg", "*.png"))
                .defaultAssetType("FileAsset")
                .build();

        final FolderView result = webAssetHelper.saveNewFolder(folderPath, folderDetail, APILocator.systemUser());

        Assert.assertNotNull(result);
        Assert.assertEquals(folderName, result.name());
        Assert.assertEquals("Test Folder Title", result.title());
        Assert.assertEquals(true, result.showOnMenu());
        Assert.assertNotNull("Sort Order must not be null ",result.sortOrder());
        Assert.assertEquals(100, (int)result.sortOrder());
        Assert.assertEquals("*.jpg,*.png", result.filesMasks());
    }

    /**
     * Method to test: {@link WebAssetHelper#saveNewFolder(String, AbstractFolderDetail, User)}
     * Given Scenario: Try to create a folder with a path that already exists
     * Expected Result: Should throw ConflictException
     * @throws DotDataException
     * @throws DotSecurityException
     */
    @Test(expected = ConflictException.class)
    public void Test_Save_New_Folder_Conflict() throws DotDataException, DotSecurityException {
        final WebAssetHelper webAssetHelper = WebAssetHelper.newInstance();
        final String existingFolderPath = String.format("//%s/%s/", host.getHostname(), foo.getName());
        
        final FolderDetail folderDetail = FolderDetail.builder()
                .title("Should Not Be Created")
                .build();

        webAssetHelper.saveNewFolder(existingFolderPath, folderDetail, APILocator.systemUser());
    }

    /**
     * Method to test: {@link WebAssetHelper#saveNewFolder(String, AbstractFolderDetail, User)}
     * Given Scenario: Try to create a folder using a UUID as path
     * Expected Result: Should throw BadRequestException
     * @throws DotDataException
     * @throws DotSecurityException
     */
    @Test(expected = BadRequestException.class)
    public void Test_Save_New_Folder_With_UUID_Path() throws DotDataException, DotSecurityException {
        final WebAssetHelper webAssetHelper = WebAssetHelper.newInstance();
        final String uuidPath = UUIDGenerator.generateUuid();
        
        final FolderDetail folderDetail = FolderDetail.builder()
                .title("Should Not Be Created")
                .build();

        webAssetHelper.saveNewFolder(uuidPath, folderDetail, APILocator.systemUser());
    }

    /**
     * Method to test: {@link WebAssetHelper#saveNewFolder(String, AbstractFolderDetail, User)}
     * Given Scenario: Create a nested folder structure
     * Expected Result: Should create the folder structure and return the deepest folder view
     * @throws DotDataException
     * @throws DotSecurityException
     */
    @Test
    public void Test_Save_New_Nested_Folder() throws DotDataException, DotSecurityException {
        final WebAssetHelper webAssetHelper = WebAssetHelper.newInstance();
        final String parentFolderName = "parent-" + RandomStringUtils.randomAlphabetic(5);
        final String childFolderName = "child-" + RandomStringUtils.randomAlphabetic(5);
        final String nestedPath = String.format("//%s/%s/%s/", host.getHostname(), parentFolderName, childFolderName);
        
        final FolderDetail folderDetail = FolderDetail.builder()
                .title("Nested Test Folder")
                .showOnMenu(false)
                .build();

        final FolderView result = webAssetHelper.saveNewFolder(nestedPath, folderDetail, APILocator.systemUser());

        Assert.assertNotNull(result);
        Assert.assertEquals(childFolderName, result.name());
        Assert.assertEquals("Nested Test Folder", result.title());
        Assert.assertEquals(false, result.showOnMenu());
        Assert.assertTrue(result.path().contains(parentFolderName));
        Assert.assertTrue(result.path().contains(childFolderName));
    }

    /**
     * Method to test: {@link WebAssetHelper#updateFolder(String, AbstractUpdateFolderDetail, User)}
     * Given Scenario: Update an existing folder using its path
     * Expected Result: Folder should be updated successfully
     * @throws DotDataException
     * @throws DotSecurityException
     */
    @Test
    public void Test_Update_Folder_By_Path() throws DotDataException, DotSecurityException {
        final WebAssetHelper webAssetHelper = WebAssetHelper.newInstance();
        
        // First create a folder to update
        final String folderName = "update-test-" + RandomStringUtils.randomAlphabetic(5);
        final String folderPath = String.format("//%s/%s/", host.getHostname(), folderName);
        
        final FolderDetail createDetail = FolderDetail.builder()
                .title("Original Title")
                .showOnMenu(false)
                .sortOrder(0)
                .build();

        final FolderView createdFolder = webAssetHelper.saveNewFolder(folderPath, createDetail, APILocator.systemUser());
        Assert.assertNotNull(createdFolder);

        // Now update the folder
        final UpdateFolderDetail updateDetail = UpdateFolderDetail.builder()
                .title("Updated Title")
                .showOnMenu(true)
                .sortOrder(200)
                .fileMasks(List.of("*.pdf", "*.docx"))
                .build();

        final FolderView updatedFolder = webAssetHelper.updateFolder(folderPath, updateDetail, APILocator.systemUser());

        Assert.assertNotNull(updatedFolder);
        Assert.assertEquals(folderName, updatedFolder.name());
        Assert.assertEquals("Updated Title", updatedFolder.title());
        Assert.assertEquals(true, updatedFolder.showOnMenu());
        Assert.assertNotNull("Sort Order must not be null ",updatedFolder.sortOrder());
        Assert.assertEquals(200, (int)updatedFolder.sortOrder());
        Assert.assertEquals("*.pdf,*.docx", updatedFolder.filesMasks());
        Assert.assertEquals(createdFolder.inode(), updatedFolder.inode()); // Same folder, same inode
    }

    /**
     * Method to test: {@link WebAssetHelper#updateFolder(String, AbstractUpdateFolderDetail, User)}
     * Given Scenario: Update an existing folder using its inode
     * Expected Result: Folder should be updated successfully
     * @throws DotDataException
     * @throws DotSecurityException
     */
    @Test
    public void Test_Update_Folder_By_Inode() throws DotDataException, DotSecurityException {
        final WebAssetHelper webAssetHelper = WebAssetHelper.newInstance();
        
        // First create a folder to update
        final String folderName = "update-inode-test-" + RandomStringUtils.randomAlphabetic(5);
        final String folderPath = String.format("//%s/%s/", host.getHostname(), folderName);
        
        final FolderDetail createDetail = FolderDetail.builder()
                .title("Original Title")
                .build();

        final FolderView createdFolder = webAssetHelper.saveNewFolder(folderPath, createDetail, APILocator.systemUser());
        Assert.assertNotNull(createdFolder);

        // Update using the inode
        final UpdateFolderDetail updateDetail = UpdateFolderDetail.builder()
                .title("Updated via Inode")
                .showOnMenu(true)
                .build();

        final FolderView updatedFolder = webAssetHelper.updateFolder(createdFolder.inode(), updateDetail, APILocator.systemUser());

        Assert.assertNotNull(updatedFolder);
        Assert.assertEquals("Updated via Inode", updatedFolder.title());
        Assert.assertEquals(true, updatedFolder.showOnMenu());
        Assert.assertEquals(createdFolder.inode(), updatedFolder.inode());
    }

    /**
     * Method to test: {@link WebAssetHelper#updateFolder(String, AbstractUpdateFolderDetail, User)}
     * Given Scenario: Try to rename a folder to a name that already exists
     * Expected Result: Should throw ConflictException
     * @throws DotDataException
     * @throws DotSecurityException
     */
    @Test(expected = ConflictException.class)
    public void Test_Update_Folder_Name_Conflict() throws DotDataException, DotSecurityException {
        final WebAssetHelper webAssetHelper = WebAssetHelper.newInstance();
        
        // Create first folder
        final String folder1Name = "conflict-test1-" + RandomStringUtils.randomAlphabetic(5);
        final String folder1Path = String.format("//%s/%s/", host.getHostname(), folder1Name);
        final FolderDetail folder1Detail = FolderDetail.builder().title("Folder 1").build();
        webAssetHelper.saveNewFolder(folder1Path, folder1Detail, APILocator.systemUser());

        // Create second folder
        final String folder2Name = "conflict-test2-" + RandomStringUtils.randomAlphabetic(5);
        final String folder2Path = String.format("//%s/%s/", host.getHostname(), folder2Name);
        final FolderDetail folder2Detail = FolderDetail.builder().title("Folder 2").build();
        webAssetHelper.saveNewFolder(folder2Path, folder2Detail, APILocator.systemUser());

        // Try to rename folder2 to folder1's name - should fail
        final UpdateFolderDetail conflictUpdate = UpdateFolderDetail.builder()
                .name(folder1Name)
                .build();

        webAssetHelper.updateFolder(folder2Path, conflictUpdate, APILocator.systemUser());
    }

    /**
     * Method to test: {@link WebAssetHelper#updateFolder(String, AbstractUpdateFolderDetail, User)}
     * Given Scenario: Try to update a folder that doesn't exist
     * Expected Result: Should throw IllegalArgumentException which on upper layer translates to a BadRequest
     * @throws DotDataException
     * @throws DotSecurityException
     */
    @Test(expected = NotFoundInDbException.class)
    public void Test_Update_Non_Existing_Folder() throws DotDataException, DotSecurityException {
        final WebAssetHelper webAssetHelper = WebAssetHelper.newInstance();
        final String nonExistentPath = String.format("//%s/non-existent-%s/", 
                host.getHostname(), RandomStringUtils.randomAlphabetic(10));
        
        final UpdateFolderDetail updateDetail = UpdateFolderDetail.builder()
                .title("Should Not Work")
                .build();

        webAssetHelper.updateFolder(nonExistentPath, updateDetail, APILocator.systemUser());
    }

    /**
     * Method to test: {@link WebAssetHelper#updateFolder(String, AbstractUpdateFolderDetail, User)}
     * Given Scenario: Update folder with minimal data (only name change)
     * Expected Result: Should update only the name while preserving other properties
     * @throws DotDataException
     * @throws DotSecurityException
     */
    @Test
    public void Test_Update_Folder_Name_Only() throws DotDataException, DotSecurityException {
        final WebAssetHelper webAssetHelper = WebAssetHelper.newInstance();
        
        // Create folder with full details
        final String originalName = "rename-test-" + RandomStringUtils.randomAlphabetic(5);
        final String originalPath = String.format("//%s/%s/", host.getHostname(), originalName);
        
        final FolderDetail createDetail = FolderDetail.builder()
                .title("Original Title")
                .showOnMenu(true)
                .sortOrder(150)
                .fileMasks(List.of("*.txt"))
                .build();

        final FolderView originalFolder = webAssetHelper.saveNewFolder(originalPath, createDetail, APILocator.systemUser());

        // Update only the name
        final String newName = "renamed-" + RandomStringUtils.randomAlphabetic(5);
        final UpdateFolderDetail updateDetail = UpdateFolderDetail.builder()
                .name(newName)
                .build();

        final FolderView renamedFolder = webAssetHelper.updateFolder(originalPath, updateDetail, APILocator.systemUser());

        Assert.assertNotNull(renamedFolder);
        Assert.assertTrue("Folder name should be the same, despite casing",newName.equalsIgnoreCase(renamedFolder.name()));
        Assert.assertEquals("Original Title", renamedFolder.title()); // Should preserve the original title
        Assert.assertEquals(true, renamedFolder.showOnMenu()); // Should preserve original showOnMenu
        Assert.assertNotNull("Sort Order must not be null ",renamedFolder.sortOrder());
        Assert.assertEquals(150, (int)renamedFolder.sortOrder()); // Should preserve original sortOrder
        Assert.assertEquals("*.txt", renamedFolder.filesMasks()); // Should preserve original fileMasks
    }

    /**
     * Method to test: {@link WebAssetHelper#saveNewFolder(String, AbstractFolderDetail, User)} with limited user
     * Given Scenario: Try to create folder with a user that has no permissions
     * Expected Result: Should throw DotSecurityException
     * @throws DotDataException
     * @throws DotSecurityException
     */
    @Test(expected = DotSecurityException.class)
    public void Test_Save_New_Folder_Limited_User() throws DotDataException, DotSecurityException {
        final User limitedUser = TestUserUtils.getChrisPublisherUser(host);
        final WebAssetHelper webAssetHelper = WebAssetHelper.newInstance();
        
        final String folderName = "restricted-" + RandomStringUtils.randomAlphabetic(5);
        final String folderPath = String.format("//%s/%s/", host.getHostname(), folderName);
        
        final FolderDetail folderDetail = FolderDetail.builder()
                .title("Should Not Be Created")
                .build();

        // This should fail due to lack of permissions
        webAssetHelper.saveNewFolder(folderPath, folderDetail, limitedUser);
    }

    /**
     * Method to test: {@link WebAssetHelper#saveNewFolder(String, AbstractFolderDetail, User)} and
     * {@link WebAssetHelper#getAssetInfo(String, User)}
     * Given Scenario: Create a folder with defaultBaseType = DOTASSET
     * Expected Result: The value is stored canonically and exposed on both the create response and
     * the retrieval path
     */
    @Test
    public void Test_Save_New_Folder_With_DefaultBaseType() throws DotDataException, DotSecurityException {
        final WebAssetHelper webAssetHelper = WebAssetHelper.newInstance();
        final String folderName = "dbt-create-" + RandomStringUtils.randomAlphabetic(5);
        final String folderPath = String.format("//%s/%s/", host.getHostname(), folderName);

        final FolderDetail folderDetail = FolderDetail.builder()
                .title("Base Type Folder")
                .defaultBaseType("DOTASSET")
                .build();

        final FolderView created = webAssetHelper.saveNewFolder(folderPath, folderDetail, APILocator.systemUser());
        Assert.assertEquals("DOTASSET", created.defaultBaseType());

        // Retrieval path exposes it too
        final WebAssetView assetInfo = webAssetHelper.getAssetInfo(folderPath, APILocator.systemUser());
        Assert.assertTrue(assetInfo instanceof FolderView);
        Assert.assertEquals("DOTASSET", ((FolderView) assetInfo).defaultBaseType());
    }

    /**
     * Method to test: {@link WebAssetHelper#saveNewFolder(String, AbstractFolderDetail, User)}
     * Given Scenario: Create folders with a lowercase name and an alternate BaseContentType name
     * Expected Result: The value is normalized to the canonical uppercase enum name
     */
    @Test
    public void Test_Save_New_Folder_DefaultBaseType_Normalizes() throws DotDataException, DotSecurityException {
        final WebAssetHelper webAssetHelper = WebAssetHelper.newInstance();

        // lowercase canonical name
        final String lowerName = "dbt-lower-" + RandomStringUtils.randomAlphabetic(5);
        final String lowerPath = String.format("//%s/%s/", host.getHostname(), lowerName);
        final FolderView lower = webAssetHelper.saveNewFolder(lowerPath,
                FolderDetail.builder().title("lower").defaultBaseType("dotasset").build(),
                APILocator.systemUser());
        Assert.assertEquals("DOTASSET", lower.defaultBaseType());

        // alternate name for FILEASSET
        final String altName = "dbt-alt-" + RandomStringUtils.randomAlphabetic(5);
        final String altPath = String.format("//%s/%s/", host.getHostname(), altName);
        final FolderView alt = webAssetHelper.saveNewFolder(altPath,
                FolderDetail.builder().title("alt").defaultBaseType("File").build(),
                APILocator.systemUser());
        Assert.assertEquals("FILEASSET", alt.defaultBaseType());
    }

    /**
     * Method to test: {@link WebAssetHelper#saveNewFolder(String, AbstractFolderDetail, User)}
     * Given Scenario: Create a folder without defaultBaseType
     * Expected Result: The folder has no preference (null)
     */
    @Test
    public void Test_Save_New_Folder_Without_DefaultBaseType_Is_Null() throws DotDataException, DotSecurityException {
        final WebAssetHelper webAssetHelper = WebAssetHelper.newInstance();
        final String folderName = "dbt-none-" + RandomStringUtils.randomAlphabetic(5);
        final String folderPath = String.format("//%s/%s/", host.getHostname(), folderName);

        final FolderView created = webAssetHelper.saveNewFolder(folderPath,
                FolderDetail.builder().title("no preference").build(), APILocator.systemUser());
        Assert.assertNull(created.defaultBaseType());

        final WebAssetView assetInfo = webAssetHelper.getAssetInfo(folderPath, APILocator.systemUser());
        Assert.assertNull(((FolderView) assetInfo).defaultBaseType());
    }

    /**
     * Method to test: {@link WebAssetHelper#saveNewFolder(String, AbstractFolderDetail, User)}
     * Given Scenario: Create a folder with a base type that is neither DOTASSET nor FILEASSET
     * Expected Result: Should throw IllegalArgumentException (translated to 400 by the resource layer)
     */
    @Test(expected = IllegalArgumentException.class)
    public void Test_Save_New_Folder_Invalid_DefaultBaseType() throws DotDataException, DotSecurityException {
        final WebAssetHelper webAssetHelper = WebAssetHelper.newInstance();
        final String folderName = "dbt-bad-" + RandomStringUtils.randomAlphabetic(5);
        final String folderPath = String.format("//%s/%s/", host.getHostname(), folderName);

        webAssetHelper.saveNewFolder(folderPath,
                FolderDetail.builder().title("bad").defaultBaseType("WIDGET").build(),
                APILocator.systemUser());
    }

    /**
     * Method to test: {@link WebAssetHelper#updateFolder(String, AbstractUpdateFolderDetail, User)}
     * Given Scenario: Create a folder with DOTASSET, update it to FILEASSET, then run an update
     * that omits defaultBaseType (equivalent to the client sending null for "ask each time")
     * Expected Result: A present value changes the preference; an absent/null value clears it back
     * to "ask each time". Jackson can't tell an omitted field from an explicit null here, and the
     * client always sends this field, so both must clear the preference (see issue #35577 QA
     * follow-up: clearing the preference via null was silently ignored before this fix).
     */
    @Test
    public void Test_Update_Folder_DefaultBaseType_Change_And_Clear() throws DotDataException, DotSecurityException {
        final WebAssetHelper webAssetHelper = WebAssetHelper.newInstance();
        final String folderName = "dbt-update-" + RandomStringUtils.randomAlphabetic(5);
        final String folderPath = String.format("//%s/%s/", host.getHostname(), folderName);

        webAssetHelper.saveNewFolder(folderPath,
                FolderDetail.builder().title("Original").defaultBaseType("DOTASSET").build(),
                APILocator.systemUser());

        // A present value changes the preference
        final FolderView changed = webAssetHelper.updateFolder(folderPath,
                UpdateFolderDetail.builder().defaultBaseType("FILEASSET").build(),
                APILocator.systemUser());
        Assert.assertEquals("FILEASSET", changed.defaultBaseType());

        // Omitting defaultBaseType (i.e. null) clears the preference back to "ask each time"
        final FolderView cleared = webAssetHelper.updateFolder(folderPath,
                UpdateFolderDetail.builder().title("Renamed title").build(),
                APILocator.systemUser());
        Assert.assertNull(cleared.defaultBaseType());

        // Confirm on the retrieval path
        final WebAssetView assetInfo = webAssetHelper.getAssetInfo(folderPath, APILocator.systemUser());
        Assert.assertNull(((FolderView) assetInfo).defaultBaseType());
    }

}
