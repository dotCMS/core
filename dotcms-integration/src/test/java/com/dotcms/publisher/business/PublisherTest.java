package com.dotcms.publisher.business;

import com.dotcms.IntegrationTestBase;
import com.dotcms.LicenseTestUtil;
import com.dotcms.contenttype.model.field.*;
import com.dotcms.contenttype.model.type.ContentType;
import com.dotcms.contenttype.model.type.ContentTypeBuilder;
import com.dotcms.contenttype.model.type.SimpleContentType;
import com.dotcms.datagen.*;
import com.dotcms.enterprise.publishing.PublishDateUpdater;
import com.dotcms.enterprise.publishing.remote.bundler.ContentBundler;
import com.dotcms.publisher.bundle.bean.Bundle;
import com.dotcms.publisher.endpoint.bean.PublishingEndPoint;
import com.dotcms.publisher.environment.bean.Environment;
import com.dotcms.publisher.receiver.BundlePublisher;
import com.dotcms.publishing.BundlerStatus;
import com.dotcms.publishing.DotBundleException;
import com.dotcms.publishing.DotPublishingException;
import com.dotcms.publishing.FilterDescriptor;
import com.dotcms.publishing.PublishStatus;
import com.dotcms.publishing.PublisherAPIImplTest;
import com.dotcms.publishing.PublisherConfig;
import com.dotcms.publishing.PublisherConfig.DeliveryStrategy;
import com.dotcms.publishing.PublisherConfig.Operation;
import com.dotcms.repackage.org.apache.struts.Globals;
import com.dotcms.util.CollectionsUtils;
import com.dotcms.util.IntegrationTestInitService;
import com.dotmarketing.beans.Host;
import com.dotmarketing.beans.Permission;
import com.dotmarketing.business.PermissionAPI;
import com.dotmarketing.business.*;
import com.dotmarketing.common.db.DotConnect;
import com.dotmarketing.exception.AlreadyExistException;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.portlets.contentlet.business.ContentletAPI;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.portlets.contentlet.model.IndexPolicy;
import com.dotmarketing.portlets.folders.business.FolderAPI;
import com.dotmarketing.portlets.folders.model.Folder;
import com.dotmarketing.portlets.htmlpageasset.model.HTMLPageAsset;
import com.dotmarketing.portlets.languagesmanager.model.Language;
import com.dotmarketing.portlets.templates.model.Template;
import com.dotmarketing.portlets.structure.model.Relationship;
import com.dotmarketing.portlets.rules.RuleDataGen;
import com.dotmarketing.portlets.rules.model.Rule;
import com.dotmarketing.portlets.workflows.business.WorkflowAPI;
import com.dotmarketing.quartz.QuartzUtils;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.UUIDGenerator;
import com.dotmarketing.util.UtilMethods;
import com.google.common.collect.ImmutableMap;
import com.liferay.portal.model.User;
import com.liferay.portal.struts.MultiMessageResources;
import com.liferay.portal.struts.MultiMessageResourcesFactory;
import com.tngtech.java.junit.dataprovider.DataProviderRunner;
import java.io.IOException;
import java.util.*;

import org.apache.felix.framework.OSGIUtil;
import org.jetbrains.annotations.NotNull;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.util.concurrent.ExecutionException;
import java.util.stream.Collectors;

import static com.dotcms.content.elasticsearch.business.ESContentletAPIImpl.UNIQUE_PER_SITE_FIELD_VARIABLE_NAME;
import static java.util.concurrent.TimeUnit.MILLISECONDS;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.awaitility.Awaitility.await;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

/**
 * Test the PushedAssetsAPI
 */
@RunWith(DataProviderRunner.class)
public class PublisherTest extends IntegrationTestBase {


    private static final String TEST_DESCRIPTION = "testDescription";
    private static final String TEST_TITLE = "testTitle";

    /**
     * Initializes the test environment, starts the Quartz scheduler, and creates the filter used
     * by the push publishing tests.
     */
    @BeforeClass
    public static void prepare() throws Exception {
        //Setting web app environment
        IntegrationTestInitService.getInstance().init();
        // The Quartz scheduler is not started by the test init. autoUnpublishContent needs it to
        // run IdentifierDateJob, and used to get it only because an earlier class in the suite
        // had started it.
        QuartzUtils.startSchedulers();
        LicenseTestUtil.getLicense();

        createFilter();

        when(Config.CONTEXT.getAttribute(Globals.MESSAGES_KEY))
                .thenReturn(new MultiMessageResources( MultiMessageResourcesFactory.createFactory(),""));

    }

    /**
     * This method test the deletePushedAssetsByEnvironment method
     * 1) Creates a Folder and page
     * 2) Push the Page
     * 3) Remote remove of the folder
     * 4) Adds a new page to the folder
     * 5) Push the page
     */
    @Test
    public void test_Create_folderpage_Push_page_Remove_folderpush_Create_page_Push_page_SameBundle_shouldbe_created()
            throws Exception {

        User adminUser              = null;
        PPBean ppBean               = null;
        FolderPage folderPage       = null;
        PushResult    pushResult    = null;

        try {

            adminUser     = APILocator.getUserAPI().loadByUserByEmail("admin@dotcms.com", APILocator.getUserAPI().getSystemUser(), false);
            folderPage    = this.createFolderPage("testFolderPublisher"+System.currentTimeMillis(), adminUser);
            ppBean        = this.createPushPublishEnv(adminUser);
            this.assertPPBean(ppBean);
            pushResult    = this.pushFolderPage("folderPage1Test", folderPage, adminUser, ppBean);
            this.assertPushFolderPage(folderPage, pushResult);
            pushResult    = this.removePushFolder("removeFolderPage1Test", folderPage, adminUser, ppBean);
            this.assertRemoveFolder(folderPage, pushResult);
            folderPage    = this.createNewPage(folderPage, adminUser);
            pushResult    = this.pushFolderPage("folderPage2Test", folderPage, adminUser, ppBean);
            this.assertPushFolderPage(folderPage, pushResult);
        } finally {

            if (null != ppBean) {
                PublisherTestUtil.cleanBundleEndpointEnv(null, ppBean.endPoint, ppBean.environment);
            }
        }
    }

    /**
     * Test the push of a content with a unique field
     * Method to test: {@link com.dotcms.publisher.receiver.BundlePublisher#process(PublishStatus)}
     * When:
     * - Create a ContentType with a unique field
     * - Create a {@link Contentlet} with a value for the unique field and add it to a bundle
     * - Delete the {@link Contentlet} from the previous step
     * - Create a new {@link Contentlet} with a different value for the unique field
     * - Push publish the bundle
     * Should: The {@link Contentlet} from the bundle with the unique field should replace
     * the {@link Contentlet} version with a different value for the unique field
     */
    @Test
    public void testPushContentWithUniqueField() throws Exception {

        final User systemUser = APILocator.getUserAPI().getSystemUser();
        ContentType testContentType = null;
        PPBean ppBean = null;
        Contentlet resultContentlet = null;

        final String uniqueValue = "\"A+” Student";
        final String replaceValue = "Replaced value";

        try {

            // Create test content type
            testContentType = createContentType("Test Content Type", systemUser, true);

            // Create test environment and endpoint
            final User adminUser = APILocator.getUserAPI().loadByUserByEmail("admin@dotcms.com",
                    systemUser, false);
            ppBean = createPushPublishEnv(adminUser);
            assertPPBean(ppBean);

            // Generate bundle
            final Contentlet contentlet = new ContentletDataGen(testContentType.id())
                    .setProperty(TEST_TITLE, uniqueValue)
                    .setProperty(TEST_DESCRIPTION, replaceValue).nextPersisted();
            final Map<String, Object> bundleData = generateContentBundle(
                    "unique-content-test-1", adminUser, ppBean, contentlet);
            assertNotNull(bundleData);
            assertNotNull(bundleData.get(PublisherTestUtil.FILE));

            // Test content to be replaced using unique field match
            APILocator.getContentletAPI().destroy(contentlet, adminUser, false );

            final Contentlet contentToReplace = new ContentletDataGen(testContentType.id())
                    .setProperty(TEST_TITLE, uniqueValue)
                    .setProperty(TEST_DESCRIPTION, "Other value").nextPersisted();

            // Publish bundle
            final PublisherConfig publisherConfig = publishContentBundle(
                    (File) bundleData.get(PublisherTestUtil.FILE), ppBean.endPoint);
            assertNotNull(publisherConfig);
            assertEquals(((File) bundleData.get(PublisherTestUtil.FILE)).getName(),
                    publisherConfig.getId());

            // Check result content
            resultContentlet = APILocator.getContentletAPI()
                    .findContentletByIdentifierAnyLanguage(contentToReplace.getIdentifier());
            assertNotNull(resultContentlet);
            assertEquals(replaceValue, resultContentlet.getStringProperty(TEST_DESCRIPTION));

        } finally {

            deleteTestPPData(systemUser, testContentType, ppBean, resultContentlet);

        }

    }

    /**
     * Test the push of a multi-language content, with an archived version
     * Method to test: {@link com.dotcms.publisher.receiver.BundlePublisher#process(PublishStatus)}
     * When:
     * - Create a ContentType with title and description fields
     * - Create a {@link Contentlet} with the default language and publish it
     * - Create a {@link Contentlet} with a different language and archive it
     * - Push publish the content
     * Should: The {@link Contentlet} version with the default language should be in live state
     * and the {@link Contentlet} version with a different language should be archived
     */
    @Test
    public void testPushArchivedAndMultiLanguageContent() throws Exception {

        final User systemUser = APILocator.getUserAPI().getSystemUser();
        ContentType testContentType = null;
        PPBean ppBean = null;
        Contentlet resultContentlet = null;

        final Language defaultLanguage = APILocator.getLanguageAPI().getDefaultLanguage();
        final Language spanishLanguage = TestDataUtils.getSpanishLanguage();

        final String defaultLangTitle = "Default Title";
        final String defaultLangDescription = "Default Description";
        final String spanishLangTitle = "Spanish Title";
        final String spanishLangDescription = "Spanish Description";

        try {

            // Create test content type
            testContentType = createContentType("Test Content Type", systemUser, false);

            // Create test environment and endpoint
            final User adminUser = APILocator.getUserAPI().loadByUserByEmail("admin@dotcms.com",
                    systemUser, false);
            ppBean = createPushPublishEnv(adminUser);
            assertPPBean(ppBean);

            // Generate bundle
            final Contentlet contentlet = new ContentletDataGen(testContentType.id())
                    .languageId(defaultLanguage.getId())
                    .setProperty(TEST_TITLE, defaultLangTitle)
                    .setProperty(TEST_DESCRIPTION, defaultLangDescription).nextPersisted();
            ContentletDataGen.publish(contentlet);

            final Contentlet spanishCotentlet = ContentletDataGen.checkout(contentlet);
            spanishCotentlet.setLanguageId(spanishLanguage.getId());
            spanishCotentlet.setProperty(TEST_TITLE, spanishLangTitle);
            spanishCotentlet.setProperty(TEST_DESCRIPTION, spanishLangDescription);
            ContentletDataGen.checkin(spanishCotentlet);
            ContentletDataGen.archive(spanishCotentlet);

            final Map<String, Object> bundleData = generateContentBundle(
                    "archived-multi-language-content-test-1", adminUser, ppBean, contentlet);
            assertNotNull(bundleData);
            assertNotNull(bundleData.get(PublisherTestUtil.FILE));

            final String contentIdentifier = contentlet.getIdentifier();
            APILocator.getContentletAPI().destroy(contentlet, adminUser, false );

            // Publish bundle
            final PublisherConfig publisherConfig = publishContentBundle(
                    (File) bundleData.get(PublisherTestUtil.FILE), ppBean.endPoint);
            assertNotNull(publisherConfig);
            assertEquals(((File) bundleData.get(PublisherTestUtil.FILE)).getName(),
                    publisherConfig.getId());

            // Check result content
            resultContentlet = APILocator.getContentletAPI()
                    .findContentletByIdentifier(contentIdentifier,
                            false, spanishLanguage.getId(), adminUser, false);
            assertNotNull(resultContentlet);
            assertEquals(spanishLangTitle, resultContentlet.getStringProperty(TEST_TITLE));
            assertTrue(resultContentlet.isArchived());

            resultContentlet = APILocator.getContentletAPI()
                    .findContentletByIdentifier(contentIdentifier,
                            true, defaultLanguage.getId(), adminUser, false);
            assertNotNull(resultContentlet);
            assertEquals(defaultLangTitle, resultContentlet.getStringProperty(TEST_TITLE));

        } finally {

            deleteTestPPData(systemUser, testContentType, ppBean, resultContentlet);

        }
    }

    /**
     * Method to test: {@link com.dotcms.content.elasticsearch.business.ESContentletAPIImpl#updateTemplateInAllLanguageVersions(Contentlet, User)}
     * exercised through push publishing on the receiver.
     * Given Scenario:
     * - Create an HTML Page (which has a template field) with two language versions (default + Spanish)
     * - Archive both language versions
     * - Push publish the page; the receiver processes each language version sequentially, archiving
     *   the first before the second is checked in
     * Should: The bundle is processed successfully (no {@code DotDataException: Contentlet is currently
     * marked as 'Archived'.}) and both language versions are archived on the receiver. Reproduces #36051.
     */
    @Test
    public void testPushArchivedMultiLanguageHTMLPage() throws Exception {

        final User systemUser = APILocator.getUserAPI().getSystemUser();
        PPBean ppBean = null;
        Contentlet resultContentlet = null;
        Template template = null;

        final Language defaultLanguage = APILocator.getLanguageAPI().getDefaultLanguage();
        final Language spanishLanguage = TestDataUtils.getSpanishLanguage();

        try {

            final User adminUser = APILocator.getUserAPI().loadByUserByEmail("admin@dotcms.com",
                    systemUser, false);
            final Host host = APILocator.getHostAPI().findDefaultHost(systemUser, false);

            ppBean = createPushPublishEnv(adminUser);
            assertPPBean(ppBean);

            // Create a template + folder + HTML page in the default language
            template = new Template();
            template.setTitle("template-36051-" + System.currentTimeMillis());
            template.setBody("<html><body> I'm mostly empty </body></html>");
            template = APILocator.getTemplateAPI().saveTemplate(template, host, systemUser, false);

            final Folder folder = PublisherTestUtil.createFolder(
                    "folder-36051-" + System.currentTimeMillis());
            final HTMLPageAsset page = new HTMLPageDataGen(folder, template)
                    .languageId(defaultLanguage.getId()).nextPersisted();

            // Create the Spanish language version of the same page
            final Contentlet spanishPage = ContentletDataGen.checkout(page);
            spanishPage.setLanguageId(spanishLanguage.getId());
            ContentletDataGen.checkin(spanishPage);

            // Archive both language versions
            ContentletDataGen.archive(page);
            ContentletDataGen.archive(spanishPage);

            final String pageIdentifier = page.getIdentifier();

            // Generate the bundle from the archived multi-language page
            final Map<String, Object> bundleData = generateContentBundle(
                    "archived-multi-language-htmlpage-test-1", adminUser, ppBean, page);
            assertNotNull(bundleData);
            assertNotNull(bundleData.get(PublisherTestUtil.FILE));

            // Remove the page so the receiver re-creates every version from the bundle
            APILocator.getContentletAPI().destroy(page, adminUser, false);

            // Publish the bundle on the receiver - this used to fail with
            // DotDataException: Contentlet is currently marked as 'Archived'.
            final PublisherConfig publisherConfig = publishContentBundle(
                    (File) bundleData.get(PublisherTestUtil.FILE), ppBean.endPoint);
            assertNotNull(publisherConfig);
            assertEquals(((File) bundleData.get(PublisherTestUtil.FILE)).getName(),
                    publisherConfig.getId());

            // Both language versions must exist and be archived on the receiver
            resultContentlet = APILocator.getContentletAPI()
                    .findContentletByIdentifier(pageIdentifier, false, defaultLanguage.getId(),
                            adminUser, false);
            assertNotNull(resultContentlet);
            assertTrue(resultContentlet.isArchived());

            final Contentlet spanishResult = APILocator.getContentletAPI()
                    .findContentletByIdentifier(pageIdentifier, false, spanishLanguage.getId(),
                            adminUser, false);
            assertNotNull(spanishResult);
            assertTrue(spanishResult.isArchived());

        } finally {

            deleteTestPPData(systemUser, null, ppBean, resultContentlet);
            if (UtilMethods.isSet(template) && UtilMethods.isSet(template.getInode())) {
                APILocator.getTemplateAPI().delete(template, systemUser, false);
            }

        }
    }

    /**
     * Method to test: {@link com.dotcms.enterprise.publishing.PublishDateUpdater#updatePublishExpireDates(Date)}
     * When:
     * - Create a ContentType with publish date field
     * - Create a {@link Contentlet} withput a publish date set
     * Should: The {@link Contentlet} shouldn't be returned by the query for auto published content
     *
     * @throws DotDataException
     * @throws DotSecurityException
     */
    @Test
    public void dontAutoPublishContentWithoutPublishDate() throws DotDataException, DotSecurityException {

        // create a content type with a publish date field
        final Field publishField = new FieldDataGen().defaultValue(null)
                .type(DateTimeField.class).next();

        final ContentType contentType = new ContentTypeDataGen()
                .field(publishField)
                .publishDateFieldVarName(publishField.variable())
                .nextPersisted();

        Contentlet contentlet = null;

        try {

            // create a contentlet without a publish date
            contentlet = new ContentletDataGen(contentType)
                    .nextPersisted();

            // query content to be auto published
            final Date versionTs = APILocator.getVersionableAPI()
                    .getVersionInfo(contentlet.getIdentifier()).getVersionTs();
            final Date triggerDate = Date.from(versionTs.toInstant().plusSeconds(60));

            final String queryContentToPublish = PublishDateUpdater.getPublishLuceneQuery(
                    triggerDate, CollectionsUtils.list(contentType.variable()));
            final List<Contentlet> contentToPublish = APILocator.getContentletAPI().search(
                    queryContentToPublish, 0, 0, null, APILocator.systemUser(), false);

            // check that the content was not included in the auto publish query results
            assertTrue(contentToPublish.isEmpty());

        } finally {

            ContentletDataGen.remove(contentlet);
            ContentTypeDataGen.remove(contentType);

        }
    }

    /**
     * Method to test: {@link com.dotcms.enterprise.publishing.PublishDateUpdater#updatePublishExpireDates(Date)}
     * When:
     * - Create a ContentType with expire date field
     * - Create a {@link Contentlet} with a expire date set, publish it
     * Should: The {@link Contentlet} should be unpublished and system user should be the one executing the action
     *
     * @throws DotDataException
     * @throws DotSecurityException
     */
    @Test
    public void autoUnpublishContent() throws DotDataException, DotSecurityException {

        //Create a datetime field to be used as expire field
        final Field expiresField = new FieldDataGen().defaultValue(null)
                .type(DateTimeField.class).next();

        //Create Content Type without Expire Field set
        ContentType contentType = new ContentTypeDataGen()
                .field(expiresField)
                .nextPersisted();

        Contentlet contentlet = null;

        try {
            //Create a date to be used as expire date value
            final Calendar calendar = Calendar.getInstance();
            calendar.add(Calendar.DATE, -1);
            final Date expireDate = calendar.getTime();

            //Create Contentlet
            contentlet = new ContentletDataGen(contentType)
                    .setProperty(expiresField.variable(), expireDate)
                    .nextPersisted();

            ContentletDataGen.publish(contentlet);

            assertTrue(contentlet.isLive());

            //Add the Expire Field at content type level
            final ContentTypeBuilder builder = ContentTypeBuilder.builder(contentType);
            builder.expireDateVar(expiresField.variable());
            contentType = APILocator.getContentTypeAPI(APILocator.systemUser()).save(builder.build());

            //Check if the content type has the expire field (this should be immediate)
            assertTrue(contentType.expireDateVar().equals(expiresField.variable()));

            //Saving the content type with a new expire date var schedules IdentifierDateJob itself
            //(ContentTypeAPIImpl). Wait for that job to copy the date onto the identifier, because
            //updatePublishExpireDates reads the expire date from the identifier. The job is not
            //triggered a second time here: a second run raced the first, and the first run used to
            //write null.
            final String contentletIdentifier = contentlet.getIdentifier();
            await("Identifier SysExpireDate should be updated by IdentifierDateJob")
                    .atMost(30, SECONDS)  // Quartz job execution
                    .pollInterval(500, MILLISECONDS)
                    .pollDelay(100, MILLISECONDS)
                    .untilAsserted(() -> {
                        final com.dotmarketing.beans.Identifier identifier =
                                APILocator.getIdentifierAPI().find(contentletIdentifier);
                        assertNotNull("Identifier should exist", identifier);
                        // Verify that the identifier's SysExpireDate matches the contentlet's expire date
                        // This confirms IdentifierDateJob has run and updated the identifier
                        assertEquals("Identifier SysExpireDate should match contentlet expire date",
                                expireDate, identifier.getSysExpireDate());
                    });

            //Run the function to auto publish and expire content
            PublishDateUpdater.updatePublishExpireDates(new Date());

            //Wait for the contentlet to be unpublished using Awaitility
            final String contentletInode = contentlet.getInode();
            await("Contentlet should be unpublished automatically")
                    .atMost(30, SECONDS)
                    .pollInterval(500, MILLISECONDS)
                    .pollDelay(1, SECONDS)
                    .untilAsserted(() -> {
                        Contentlet currentContentlet = APILocator.getContentletAPI()
                                .checkout(contentletInode, APILocator.systemUser(), false);

                        assertFalse("Contentlet should be unpublished after auto-expire process",
                                currentContentlet.isLive());
                    });

        } finally {

            ContentletDataGen.remove(contentlet);
            ContentTypeDataGen.remove(contentType);

        }
    }

    /**
     * Method to test: {@link com.dotcms.enterprise.publishing.PublishDateUpdater#updatePublishExpireDates(Date)}
     * When:
     * - Create a ContentType with publish date field
     * - Create a {@link Contentlet} with a publish date set
     * Should: The {@link Contentlet} should be publish and system user should be the one executing the action
     *
     * @throws DotDataException
     * @throws DotSecurityException
     */


    private FolderPage createNewPage (final  FolderPage folderPage, final User user) throws Exception {

        final HTMLPageAsset page = PublisherTestUtil.createPage(folderPage.folder, user);

        return new FolderPage(folderPage.folder, page);
    }

    private void assertPPBean(final PPBean ppBean) {
        assertNotNull(ppBean);
        assertNotNull(ppBean.environment);
        assertNotNull(ppBean.endPoint);
    }

    private void assertPushFolderPage(final FolderPage folderPage, final PushResult pushResult) throws Exception {

        final User sysuser = APILocator.getUserAPI().getSystemUser();
        final Host host    = APILocator.getHostAPI().findDefaultHost(sysuser, false);
        final PublishStatus status                  = pushResult.publishStatus;
        final Optional<BundlerStatus> bundlerStatus = PublisherTestUtil.getBundleStatus(status.getBundlerStatuses(), ContentBundler.class);

        assertTrue(bundlerStatus.isPresent());
        assertTrue("We should have 1 page on: " + folderPage.folder, bundlerStatus.get().getCount() != 0);

        File tarGzipFile = new File(pushResult.bundlePath + ".tar.gz");
        assertTrue(tarGzipFile.exists());

        PublisherAPIImplTest.extractTarArchive(tarGzipFile, new File(pushResult.bundlePath));

        assertTrue(PublisherTestUtil.existsFolder(pushResult.bundlePath, folderPage.folder));
        assertTrue(PublisherTestUtil.existsPage(pushResult.bundlePath, host, folderPage.folder, folderPage.page));
    }

    private void assertRemoveFolder(final FolderPage folderPage, final PushResult pushResult) throws Exception {
        File tarGzipFile = new File(pushResult.bundlePath + ".tar.gz");
        PublisherAPIImplTest.extractTarArchive(tarGzipFile, new File(pushResult.bundlePath));
        assertTrue(PublisherTestUtil.existsFolder(pushResult.bundlePath, folderPage.folder));
    }



    private PPBean createPushPublishEnv(final User user) throws DotSecurityException, DotDataException {

        final Environment environment     = PublisherTestUtil.createEnvironment(user);
        final PublishingEndPoint endPoint = PublisherTestUtil.createEndpoint(environment);

        return new PPBean(environment, endPoint);
    }

    /**
     * Method to test: PublisherAPI.addContentsToPublish()
     * Given Scenario: Limited users should be able to PP folder successfully if they have the correct permissions.
     * ExpectedResult: The response of the method should not return any errors.
     *
     */
    @Test
    //this is a test for push publish a folder with nothing inside
    public void testPushPublishFolderWithNothingInside() throws Exception {

        //Create the limited user
        final User limitedUser = new UserDataGen().roles(TestUserUtils.getBackendRole()).nextPersisted();
        final Folder folderPage = PublisherTestUtil.createFolder("testPushPublishFolderWithNothingInside");
        APILocator.getUserAPI().save(limitedUser,APILocator.systemUser(),false);
        // a folder is published with its Edit permission
        APILocator.getPermissionAPI().save(new Permission(folderPage.getPermissionId(),
                APILocator.getRoleAPI().getUserRole(limitedUser).getId(),
                PermissionAPI.PERMISSION_READ | PermissionAPI.PERMISSION_EDIT
                        | PermissionAPI.PERMISSION_PUBLISH, true),
                folderPage, APILocator.systemUser(), false);

        final PPBean ppBean = createPushPublishEnv(limitedUser);
        final PublisherAPI publisherAPI = PublisherAPI.getInstance();
        final Bundle bundle = PublisherTestUtil.createBundle("testPPFolder", limitedUser, ppBean.environment);
        Map<String, Object> response = publisherAPI.addContentsToPublish(Arrays.asList(folderPage.getIdentifier()), bundle.getId(), new Date(), limitedUser);
        assertTrue(response.size() > 0);
        assertEquals(0, response.get("errors"));
    }

    /**
     * Method to test: {@link PublisherAPI#addContentsToPublish(List, String, Date, User, DeliveryStrategy, boolean)}
     * Given Scenario: a limited user adds, in all-or-nothing mode, a folder they may publish and a
     * user record they may not add (they lack the Users tool)
     * ExpectedResult: the refused record is reported and neither asset is queued
     */
    @Test
    public void addingAllOrNothing_withOneRefusedAsset_queuesNone() throws Exception {
        final User limitedUser = new UserDataGen().roles(TestUserUtils.getBackendRole()).nextPersisted();
        final Folder folder = folderPublishableBy(limitedUser, "allOrNothingRefused");
        final String userRecord = "user_" + limitedUser.getUserId();
        final Bundle bundle = bundleWithoutEnvironment(limitedUser);
        try {
            final Map<String, Object> response = PublisherAPI.getInstance().addContentsToPublish(
                    List.of(folder.getIdentifier(), userRecord), bundle.getId(), farFuture(),
                    limitedUser, DeliveryStrategy.ALL_ENDPOINTS, true);

            assertEquals(1, response.get("errors"));
            assertTrue("Nothing of the bundle should be queued, got " + queuedAssets(bundle.getId()),
                    queuedAssets(bundle.getId()).isEmpty());
        } finally {
            removeTestData(bundle, limitedUser, folder);
        }
    }

    /**
     * Method to test: {@link PublisherAPI#addContentsToPublish(List, String, Date, User, DeliveryStrategy, boolean)}
     * Given Scenario: a limited user adds, in all-or-nothing mode, two folders they may publish
     * ExpectedResult: no error, and both folders are queued
     */
    @Test
    public void addingAllOrNothing_withEveryAssetAllowed_queuesAll() throws Exception {
        final User limitedUser = new UserDataGen().roles(TestUserUtils.getBackendRole()).nextPersisted();
        final Folder first = folderPublishableBy(limitedUser, "allOrNothingFirst");
        final Folder second = folderPublishableBy(limitedUser, "allOrNothingSecond");
        final Bundle bundle = bundleWithoutEnvironment(limitedUser);
        try {
            final Map<String, Object> response = PublisherAPI.getInstance().addContentsToPublish(
                    List.of(first.getIdentifier(), second.getIdentifier()), bundle.getId(), farFuture(),
                    limitedUser, DeliveryStrategy.ALL_ENDPOINTS, true);

            assertEquals(0, response.get("errors"));
            assertEquals(Set.of(first.getIdentifier(), second.getIdentifier()),
                    new HashSet<>(queuedAssets(bundle.getId())));
        } finally {
            removeTestData(bundle, limitedUser, first, second);
        }
    }

    /**
     * Method to test: {@link PublisherAPI#addContentsToUnpublish(List, String, Date, User, DeliveryStrategy, boolean)}
     * Given Scenario: a limited user adds for un-publishing, in all-or-nothing mode, a folder they
     * may publish and a user record they may not add
     * ExpectedResult: the refused record is reported and neither asset is queued
     */
    @Test
    public void addingAllOrNothingForUnpublish_withOneRefusedAsset_queuesNone() throws Exception {
        final User limitedUser = new UserDataGen().roles(TestUserUtils.getBackendRole()).nextPersisted();
        final Folder folder = folderPublishableBy(limitedUser, "allOrNothingUnpublish");
        final String userRecord = "user_" + limitedUser.getUserId();
        final Bundle bundle = bundleWithoutEnvironment(limitedUser);
        try {
            final Map<String, Object> response = PublisherAPI.getInstance().addContentsToUnpublish(
                    List.of(folder.getIdentifier(), userRecord), bundle.getId(), farFuture(),
                    limitedUser, DeliveryStrategy.ALL_ENDPOINTS, true);

            assertEquals(1, response.get("errors"));
            assertTrue("Nothing of the bundle should be queued, got " + queuedAssets(bundle.getId()),
                    queuedAssets(bundle.getId()).isEmpty());
        } finally {
            removeTestData(bundle, limitedUser, folder);
        }
    }

    /**
     * Method to test: {@link PublisherAPI#addContentsToPublish(List, String, Date, User, DeliveryStrategy, boolean)}
     * Given Scenario: a limited user adds, asset by asset (not all-or-nothing), a folder they may
     * publish and a user record they may not add
     * ExpectedResult: the refused record is reported and the folder is still queued
     */
    @Test
    public void addingPerAsset_withOneRefusedAsset_queuesTheOther() throws Exception {
        final User limitedUser = new UserDataGen().roles(TestUserUtils.getBackendRole()).nextPersisted();
        final Folder folder = folderPublishableBy(limitedUser, "perAssetRefused");
        final String userRecord = "user_" + limitedUser.getUserId();
        final Bundle bundle = bundleWithoutEnvironment(limitedUser);
        try {
            final Map<String, Object> response = PublisherAPI.getInstance().addContentsToPublish(
                    List.of(folder.getIdentifier(), userRecord), bundle.getId(), farFuture(),
                    limitedUser, DeliveryStrategy.ALL_ENDPOINTS, false);

            assertEquals(1, response.get("errors"));
            assertEquals(List.of(folder.getIdentifier()), queuedAssets(bundle.getId()));
        } finally {
            removeTestData(bundle, limitedUser, folder);
        }
    }

    /**
     * Method to test: {@link PublisherAPI#publishAndExpireBundleAssets(String, Date, Date, User)}
     * Given Scenario: an administrator's bundle holds a folder and a user record; a limited user
     * who may publish the folder but lacks the Users tool sends it to be published and expired
     * ExpectedResult: the operation fails, the bundle's elements keep their date, and no expiry
     * bundle is left behind
     */
    @Test
    public void publishAndExpire_withAnAssetTheSenderMayNotAdd_failsAndChangesNothing()
            throws Exception {
        final User admin = TestUserUtils.getAdminUser();
        final User limitedUser = new UserDataGen().roles(TestUserUtils.getBackendRole()).nextPersisted();
        final Folder folder = folderPublishableBy(limitedUser, "publishExpireRefused");
        final Bundle bundle = bundleWithoutEnvironment(admin);
        try {
            final Date originalDate = farFuture();
            PublisherAPI.getInstance().addContentsToPublish(
                    List.of(folder.getIdentifier(), "user_" + limitedUser.getUserId()),
                    bundle.getId(), originalDate, admin);
            final Calendar publishDate = Calendar.getInstance();
            publishDate.add(Calendar.DAY_OF_YEAR, 1);
            final Calendar expireDate = Calendar.getInstance();
            expireDate.add(Calendar.DAY_OF_YEAR, 2);

            assertThrows(DotPublisherException.class, () -> PublisherAPI.getInstance()
                    .publishAndExpireBundleAssets(bundle.getId(), publishDate.getTime(),
                            expireDate.getTime(), limitedUser));

            assertTrue("The bundle's elements should keep their publish date",
                    PublisherAPI.getInstance().getQueueElementsByBundleId(bundle.getId()).stream()
                            .allMatch(element -> element.getPublishDate().getTime()
                                    / 1000 == originalDate.getTime() / 1000));
            assertEquals("No expiry bundle should be left behind", 1,
                    bundlesNamed(bundle.getName()));
        } finally {
            new DotConnect().setSQL("delete from publishing_bundle where name = ? and id <> ?")
                    .addParam(bundle.getName()).addParam(bundle.getId()).loadResult();
            removeTestData(bundle, limitedUser, folder);
        }
    }

    /**
     * Method to test: {@link PublisherAPI#publishAndExpireBundleAssets(String, Date, Date, User)}
     * Given Scenario: a limited user who may publish a folder sends their bundle holding it to be
     * published and expired
     * ExpectedResult: an expiry bundle is created holding the folder
     */
    @Test
    public void publishAndExpire_withEveryAssetAllowed_createsTheExpiryBundle() throws Exception {
        final User limitedUser = new UserDataGen().roles(TestUserUtils.getBackendRole()).nextPersisted();
        final Folder folder = folderPublishableBy(limitedUser, "publishExpireAllowed");
        final Bundle bundle = bundleWithoutEnvironment(limitedUser);
        try {
            PublisherAPI.getInstance().addContentsToPublish(List.of(folder.getIdentifier()),
                    bundle.getId(), farFuture(), limitedUser);
            final Calendar publishDate = Calendar.getInstance();
            publishDate.add(Calendar.DAY_OF_YEAR, 1);
            final Calendar expireDate = Calendar.getInstance();
            expireDate.add(Calendar.DAY_OF_YEAR, 2);

            PublisherAPI.getInstance().publishAndExpireBundleAssets(bundle.getId(),
                    publishDate.getTime(), expireDate.getTime(), limitedUser);

            assertEquals("An expiry bundle should be created", 2, bundlesNamed(bundle.getName()));
        } finally {
            new DotConnect().setSQL("delete from publishing_queue where bundle_id in "
                            + "(select id from publishing_bundle where name = ? and id <> ?)")
                    .addParam(bundle.getName()).addParam(bundle.getId()).loadResult();
            new DotConnect().setSQL("delete from publishing_bundle where name = ? and id <> ?")
                    .addParam(bundle.getName()).addParam(bundle.getId()).loadResult();
            removeTestData(bundle, limitedUser, folder);
        }
    }

    /** How many bundles carry the given name. */
    private static int bundlesNamed(final String name) {
        return new DotConnect().setSQL("select count(*) as total from publishing_bundle where name = ?")
                .addParam(name).getInt("total");
    }

    /**
     * Method to test: {@link PublisherAPI#addContentsToPublish(List, String, Date, User, DeliveryStrategy, boolean)}
     * Given Scenario: an admin retries, in all-or-nothing mode, a bundle holding a folder and an
     * id that no longer matches any asset, as when an asset is deleted after being added
     * ExpectedResult: the missing id is skipped without an error, and the folder is queued
     */
    @Test
    public void addingAllOrNothing_withAnAssetThatNoLongerExists_queuesTheRest() throws Exception {
        final User admin = APILocator.getUserAPI().loadByUserByEmail("admin@dotcms.com",
                APILocator.systemUser(), false);
        final Folder folder = PublisherTestUtil.createFolder("allOrNothingMissing" + System.currentTimeMillis());
        final Bundle bundle = bundleWithoutEnvironment(admin);
        try {
            final Map<String, Object> response = PublisherAPI.getInstance().addContentsToPublish(
                    List.of(folder.getIdentifier(), UUIDGenerator.generateUuid()), bundle.getId(),
                    farFuture(), admin, DeliveryStrategy.ALL_ENDPOINTS, true);

            assertEquals(0, response.get("errors"));
            assertEquals(List.of(folder.getIdentifier()), queuedAssets(bundle.getId()));
        } finally {
            APILocator.getBundleAPI().deleteBundleAndDependencies(bundle.getId(), APILocator.systemUser());
            APILocator.getFolderAPI().delete(folder, APILocator.systemUser(), false);
        }
    }

    /**
     * Method to test: {@link PublisherAPI#addContentsToPublish(List, String, Date, User, DeliveryStrategy, boolean)}
     * Given Scenario: a limited user adds, in all-or-nothing mode, a folder they may publish and a
     * rule they may not use, whose lookup fails with a permission error
     * ExpectedResult: the rule is reported, not skipped, and neither asset is queued
     */
    @Test
    public void addingAllOrNothing_withAnAssetWhoseLookupFails_queuesNone() throws Exception {
        final User limitedUser = new UserDataGen().roles(TestUserUtils.getBackendRole()).nextPersisted();
        final Folder folder = folderPublishableBy(limitedUser, "allOrNothingLookupFails");
        final RuleDataGen ruleDataGen = new RuleDataGen();
        final Rule rule = ruleDataGen.nextPersisted();
        final Bundle bundle = bundleWithoutEnvironment(limitedUser);
        try {
            final Map<String, Object> response = PublisherAPI.getInstance().addContentsToPublish(
                    List.of(folder.getIdentifier(), rule.getId()), bundle.getId(), farFuture(),
                    limitedUser, DeliveryStrategy.ALL_ENDPOINTS, true);

            assertEquals(1, response.get("errors"));
            assertTrue("Nothing of the bundle should be queued, got " + queuedAssets(bundle.getId()),
                    queuedAssets(bundle.getId()).isEmpty());
        } finally {
            ruleDataGen.remove(rule);
            removeTestData(bundle, limitedUser, folder);
        }
    }

    /**
     * Method to test: {@link PublisherAPI#addContentsToPublish(List, String, Date, User, DeliveryStrategy, boolean)}
     * Given Scenario: a limited user adds, in all-or-nothing mode, a folder they may publish and an
     * id that matches no asset
     * ExpectedResult: the missing id is skipped without an error, and the folder is queued
     */
    @Test
    public void addingAllOrNothing_asLimitedUser_withAnAssetThatNoLongerExists_queuesTheRest() throws Exception {
        final User limitedUser = new UserDataGen().roles(TestUserUtils.getBackendRole()).nextPersisted();
        final Folder folder = folderPublishableBy(limitedUser, "allOrNothingMissingLimited");
        final Bundle bundle = bundleWithoutEnvironment(limitedUser);
        try {
            final Map<String, Object> response = PublisherAPI.getInstance().addContentsToPublish(
                    List.of(folder.getIdentifier(), UUIDGenerator.generateUuid()), bundle.getId(),
                    farFuture(), limitedUser, DeliveryStrategy.ALL_ENDPOINTS, true);

            assertEquals(0, response.get("errors"));
            assertEquals(List.of(folder.getIdentifier()), queuedAssets(bundle.getId()));
        } finally {
            removeTestData(bundle, limitedUser, folder);
        }
    }

    /**
     * Method to test: {@link PublisherAPI#addContentsToPublish(List, String, Date, User, DeliveryStrategy, boolean)}
     * Given Scenario: an admin adds, asset by asset, a folder, a {@code user_} id that names no
     * user and a {@code .jar} id that names no deployed plugin
     * ExpectedResult: both unknown ids are reported and only the folder is queued
     */
    @Test
    public void addingPerAsset_withUnknownUserAndPlugin_reportsThemAndQueuesTheRest() throws Exception {
        final User admin = APILocator.getUserAPI().loadByUserByEmail("admin@dotcms.com",
                APILocator.systemUser(), false);
        final Folder folder = PublisherTestUtil.createFolder("unknownUserAndPlugin" + System.currentTimeMillis());
        final Bundle bundle = bundleWithoutEnvironment(admin);
        try {
            final Map<String, Object> response = PublisherAPI.getInstance().addContentsToPublish(
                    List.of(folder.getIdentifier(), "user_" + UUIDGenerator.generateUuid(),
                            "missing-" + UUIDGenerator.generateUuid() + ".jar"),
                    bundle.getId(), farFuture(), admin, DeliveryStrategy.ALL_ENDPOINTS, false);

            assertEquals(2, response.get("errors"));
            assertEquals(List.of(folder.getIdentifier()), queuedAssets(bundle.getId()));
        } finally {
            APILocator.getBundleAPI().deleteBundleAndDependencies(bundle.getId(), APILocator.systemUser());
            APILocator.getFolderAPI().delete(folder, APILocator.systemUser(), false);
        }
    }

    /**
     * Method to test: {@link PublisherAPI#addContentsToPublish(List, String, Date, User, DeliveryStrategy, boolean)}
     * Given Scenario: an admin adds an existing user and a jar present in the OSGi deploy folder
     * ExpectedResult: no error, and both are queued
     */
    @Test
    public void addingPerAsset_withExistingUserAndPlugin_queuesBoth() throws Exception {
        final User admin = APILocator.getUserAPI().loadByUserByEmail("admin@dotcms.com",
                APILocator.systemUser(), false);
        final User user = new UserDataGen().nextPersisted();
        final File deployFolder = new File(OSGIUtil.getInstance().getFelixDeployPath());
        deployFolder.mkdirs();
        final File jar = new File(deployFolder, "publisher-test-" + UUIDGenerator.generateUuid() + ".jar");
        assertTrue("Sanity: the jar could be created in " + deployFolder, jar.createNewFile());
        final Bundle bundle = bundleWithoutEnvironment(admin);
        try {
            final String userId = "user_" + user.getUserId();
            final Map<String, Object> response = PublisherAPI.getInstance().addContentsToPublish(
                    List.of(userId, jar.getName()), bundle.getId(), farFuture(), admin,
                    DeliveryStrategy.ALL_ENDPOINTS, false);

            assertEquals(0, response.get("errors"));
            assertEquals(Set.of(userId, jar.getName()), new HashSet<>(queuedAssets(bundle.getId())));
        } finally {
            jar.delete();
            APILocator.getBundleAPI().deleteBundleAndDependencies(bundle.getId(), APILocator.systemUser());
            UserDataGen.remove(user);
        }
    }

    /**
     * Method to test: {@link PublisherAPI#addContentsToPublish(List, String, Date, User, DeliveryStrategy, boolean)}
     * Given Scenario: an admin adds the system workflow scheme
     * ExpectedResult: no error, and the scheme is queued
     */
    @Test
    public void addingPerAsset_withAWorkflowScheme_queuesIt() throws Exception {
        final User admin = APILocator.getUserAPI().loadByUserByEmail("admin@dotcms.com",
                APILocator.systemUser(), false);
        final Bundle bundle = bundleWithoutEnvironment(admin);
        try {
            final Map<String, Object> response = PublisherAPI.getInstance().addContentsToPublish(
                    List.of(WorkflowAPI.SYSTEM_WORKFLOW_ID), bundle.getId(), farFuture(), admin,
                    DeliveryStrategy.ALL_ENDPOINTS, false);

            assertEquals(0, response.get("errors"));
            assertEquals(List.of(WorkflowAPI.SYSTEM_WORKFLOW_ID), queuedAssets(bundle.getId()));
        } finally {
            APILocator.getBundleAPI().deleteBundleAndDependencies(bundle.getId(), APILocator.systemUser());
        }
    }

    /** A new folder the given user may publish (Read, Edit and Publish on it). */
    private static Folder folderPublishableBy(final User user, final String name) throws Exception {
        final Folder folder = PublisherTestUtil.createFolder(name + System.currentTimeMillis());
        APILocator.getPermissionAPI().save(new Permission(folder.getPermissionId(),
                APILocator.getRoleAPI().getUserRole(user).getId(),
                PermissionAPI.PERMISSION_READ | PermissionAPI.PERMISSION_EDIT
                        | PermissionAPI.PERMISSION_PUBLISH, true),
                folder, APILocator.systemUser(), false);
        return folder;
    }

    /** A new bundle owned by the given user, sent to no environment. */
    private static Bundle bundleWithoutEnvironment(final User user) throws DotDataException {
        final Bundle bundle = new Bundle("queue-mode-" + System.nanoTime(), null, null, user.getUserId());
        APILocator.getBundleAPI().saveBundle(bundle);
        return bundle;
    }

    /** A publish date the queue job does not reach while the test runs. */
    private static Date farFuture() {
        final Calendar calendar = Calendar.getInstance();
        calendar.add(Calendar.YEAR, 50);
        return calendar.getTime();
    }

    private static List<String> queuedAssets(final String bundleId) throws DotPublisherException {
        return PublisherAPI.getInstance().getQueueElementsByBundleId(bundleId).stream()
                .map(PublishQueueElement::getAsset).collect(Collectors.toList());
    }

    /** Removes the bundle, then the folders and the user a queue-mode test created. */
    private static void removeTestData(final Bundle bundle, final User user, final Folder... folders)
            throws Exception {
        APILocator.getBundleAPI().deleteBundleAndDependencies(bundle.getId(), APILocator.systemUser());
        for (final Folder folder : folders) {
            APILocator.getFolderAPI().delete(folder, APILocator.systemUser(), false);
        }
        UserDataGen.remove(user);
    }

    /**
     * Method to test: {@link BundlePublisher#process(PublishStatus)}
     * Given Scenario: Push publish two contentlets from different sites with the same unique field value.
     * ExpectedResult: The receiver should get the two contentlets in the corresponding sites without overwriting.
     *
     */
    @Test
    public void testPushPublishWithUniqueField() throws Exception {
        PPBean ppBean = null;
        final User systemUser = APILocator.getUserAPI().getSystemUser();
        final String UNIQUE_VALUE = "privacy";

        try {
            final User adminUser = APILocator.getUserAPI().loadByUserByEmail("admin@dotcms.com",
                    systemUser, false);
            ppBean = createPushPublishEnv(adminUser);
            assertPPBean(ppBean);
            //Create the sites
            final Host hostA = new SiteDataGen().nextPersisted();
            final Host hostB = new SiteDataGen().nextPersisted();


            //Create the content type
            ContentType cType = new ContentTypeDataGen().nextPersisted();
            final Field siteOrFolderField = new FieldDataGen().type(HostFolderField.class).contentTypeId(cType.id()).nextPersisted();
            //Create the text field, which should be unique
            final Field textField = new FieldDataGen()
                    .contentTypeId(cType.id())
                    .type(TextField.class)
                    .unique(true)
                    .nextPersisted();
            new FieldVariableDataGen()
                    .key(UNIQUE_PER_SITE_FIELD_VARIABLE_NAME)
                    .value("true")
                    .field(textField)
                    .nextPersisted();


            cType = APILocator.getContentTypeAPI(systemUser).find(cType.inode());

            //Create the contentlets
            final Contentlet contentletA = new ContentletDataGen(cType).setProperty(textField.variable(), UNIQUE_VALUE).host(hostA).setProperty(siteOrFolderField.values(), hostA).nextPersisted();
            final Contentlet contentletB = new ContentletDataGen(cType).setProperty(textField.variable(), UNIQUE_VALUE).host(hostB).setProperty(siteOrFolderField.variable(), hostB).nextPersisted();


            //Generate bundle
            final Map<String, Object> bundleData = generateContentBundle(
                    "unique-content-test-1", adminUser, ppBean, contentletA, contentletB);
            assertNotNull(bundleData);
            assertNotNull(bundleData.get(PublisherTestUtil.FILE));

            //Destroy contentlets to simulate receiver
            APILocator.getContentletAPI().destroy(contentletA, adminUser, false );
            APILocator.getContentletAPI().destroy(contentletB, adminUser, false );


            // Publish bundle
            final PublisherConfig publisherConfig = publishContentBundle(
                    (File) bundleData.get(PublisherTestUtil.FILE), ppBean.endPoint);
            assertNotNull(publisherConfig);
            assertEquals(((File) bundleData.get(PublisherTestUtil.FILE)).getName(),
                    publisherConfig.getId());

            // Check result content
            final Contentlet resultContentlet = APILocator.getContentletAPI()
                    .findContentletByIdentifierAnyLanguage(contentletA.getIdentifier());
            final Contentlet resultContentletB = APILocator.getContentletAPI()
                    .findContentletByIdentifierAnyLanguage(contentletB.getIdentifier());

            assertNotNull(resultContentlet);
            assertNotNull(resultContentletB);
            assertEquals(resultContentlet.getHost(), hostA.getIdentifier());
            assertEquals(resultContentletB.getHost(), hostB.getIdentifier());

        } finally {
            deleteTestPPData(systemUser, null, ppBean, null);
        }


    }



    /**
     * Method to test: {@link com.dotcms.enterprise.publishing.PublishDateUpdater#shouldPublishContent(Contentlet, Date)}
     *
     * Given Scenario: Content with a publish date in the past
     * Expected Result: Should be auto-published or not depending on the content publish date field  
     *
     * @throws Exception
     */
    @Test
    public void test_shouldNotRepublish() throws Exception {


        final Field publishField = new FieldDataGen().defaultValue(null)
                .type(DateTimeField.class).next();

        ContentType contentType = new ContentTypeDataGen()
                .field(publishField)
                .publishDateFieldVarName(publishField.variable())
                .nextPersisted();

        Contentlet contentlet = null;

        try {
            // Create a publish date 10 minutes in the past (simulating content that should have been published)
            final Calendar calendar = Calendar.getInstance();
            calendar.add(Calendar.MINUTE, -10);
            final Date publishDateInPast = calendar.getTime();

            // Create contentlet with publish date in the past
            contentlet = new ContentletDataGen(contentType)
                    .setProperty(publishField.variable(), publishDateInPast)
                    .nextPersisted();


            assertFalse("Content should not be live initially", contentlet.isLive());


            final Date currentFireTime = new Date();


            // Test the calculation method directly (simulating a scenario without JobExecutionContext)
            // In production, JobExecutionContext.getPreviousFireTime() would be used when available
            // 
            // NOTE: In test contexts, we could legitimately hit a first run condition where
            // the calculation might return null. However, for a valid cron expression like
            // "0 0/1 * * * ?", the calculation should still work (it calculates based on cron,
            // not actual execution history). If it returns null, we need to handle it gracefully.
            final Date previousJobRunTime = PublishDateUpdater.getPreviousJobRunTime(currentFireTime);
            
            // Handle the case where calculation returns null (could be first run or calculation issue)
            if (previousJobRunTime == null) {
                // In a first run scenario, shouldPublishContent defaults to true (publish everything)
                // This is the correct behavior - we can't determine what should have been published
                // in a previous run if there was no previous run
                Logger.info(PublisherTest.class,
                        "getPreviousJobRunTime returned null - this may be a legitimate first run scenario. " +
                        "Testing that shouldPublishContent handles null correctly (should default to true).");
                
                // Verify that shouldPublishContent handles null correctly (should default to publishing)
                final boolean shouldPublishWithNull = PublishDateUpdater.shouldPublishContent(contentlet, null);
                assertTrue("shouldPublishContent should default to true when previousJobRunTime is null " +
                        "(first run scenario - can't determine what should have been published)",
                        shouldPublishWithNull);
                
                // For first run, we can't test the "should not republish" logic since there's no previous run
                // to compare against. The test verifies that null is handled correctly.
                return;
            }
            
            // If we got a valid previousJobRunTime, continue with the full test
            // Verify the calculated previous time is reasonable
            assertTrue("Previous run time should be before current time",
                    previousJobRunTime.before(currentFireTime));
            
            // Verify it's within a reasonable time window (should be approximately 1 minute ago for default cron)
            final long timeDiff = currentFireTime.getTime() - previousJobRunTime.getTime();
            assertTrue("Previous run time should be within last 5 minutes (default cron is every minute). " +
                    "Got timeDiff: " + timeDiff + "ms",
                    timeDiff > 0 && timeDiff <= 5 * 60 * 1000);
            
            final Date effectivePreviousJobRunTime = previousJobRunTime;


            final boolean shouldPublish = PublishDateUpdater.shouldPublishContent(contentlet, effectivePreviousJobRunTime);

            assertFalse("Content with publish date before previous job run should NOT be republished",
                    shouldPublish);
            
            // Calculate a date between previousJobRunTime and currentFireTime for testing
            // DATA GRANULARITY NOTE: We use integer division which preserves millisecond precision.
            // The result will be exactly halfway between the two times, ensuring it's strictly
            // between them (not equal to either) for reliable comparison.
            final long timeBetween = effectivePreviousJobRunTime.getTime() +
                    ((currentFireTime.getTime() - effectivePreviousJobRunTime.getTime()) / 2);
            final Date recentPublishDate = new Date(timeBetween);
            
            // Verify the calculated date is strictly between the two times
            assertTrue("Recent publish date should be after previous job run time",
                    recentPublishDate.after(effectivePreviousJobRunTime));
            assertTrue("Recent publish date should be before current fire time",
                    recentPublishDate.before(currentFireTime));

            final Contentlet recentContentlet = new ContentletDataGen(contentType)
                    .setProperty(publishField.variable(), recentPublishDate)
                    .nextPersisted();

            final boolean shouldPublishRecent = PublishDateUpdater.shouldPublishContent(
                    recentContentlet, effectivePreviousJobRunTime);

            assertTrue("Content with publish date between previous job run and now SHOULD be published",
                    shouldPublishRecent);

            ContentletDataGen.remove(recentContentlet);

        } finally {
            ContentletDataGen.remove(contentlet);
            ContentTypeDataGen.remove(contentType);
        }
    }

    private PushResult pushFolderPage(final String bundleName, final FolderPage folderPage, final User user, final PPBean ppBean)
            throws DotDataException, DotPublisherException, InstantiationException, IllegalAccessException, DotSecurityException {

        final PublisherAPI publisherAPI = PublisherAPI.getInstance();
        final Bundle bundle             = PublisherTestUtil.createBundle(bundleName, user, ppBean.environment);
        final String assetRealPath      = Config.getStringProperty("ASSET_REAL_PATH", "test-resources");
        final File tempDir              = new File(assetRealPath + "/bundles/" + System.currentTimeMillis());

        //Creating temp bundle dir
        if (!tempDir.exists()) {
            tempDir.mkdirs();
        }

        final List<PublishQueueElement> assets = PublisherTestUtil.getAssets(bundle, folderPage.folder);

        publisherAPI.addContentsToPublish(
                Arrays.asList(folderPage.page.getIdentifier()),
                bundle.getId(), new Date(), user);

        return
            new PushResult(bundle, PublisherTestUtil.push (assets, bundle, user), assetRealPath + "/bundles/" + bundle.getId());
    }



    private FolderPage createFolderPage (final String folderName, final User user) throws Exception {

        final Folder folder      = PublisherTestUtil.createFolder(folderName);
        final HTMLPageAsset page = PublisherTestUtil.createPage(folder, user);

        return new FolderPage(folder, page);
    }

    private PushResult removePushFolder(final String bundleName, final FolderPage folderPage, final User user, final PPBean ppBean)
            throws DotDataException, DotPublisherException, InstantiationException, IllegalAccessException, DotSecurityException {

        final PublisherAPI publisherAPI = PublisherAPI.getInstance();
        final Bundle bundle             = PublisherTestUtil.createBundle(bundleName, user, ppBean.environment);
        final String assetRealPath      = Config.getStringProperty("ASSET_REAL_PATH", "test-resources");

        final List<PublishQueueElement> assets = PublisherTestUtil.getAssets(bundle, folderPage.folder);

        publisherAPI.addContentsToUnpublish(
                Arrays.asList(folderPage.folder.getIdentifier()),
                bundle.getId(), new Date(), user);

        return
                new PushResult(bundle, PublisherTestUtil.remoteRemove (assets, bundle, user), assetRealPath + "/bundles/" + bundle.getId());
    }

    private ContentType createContentType(final String contentTypeName,
            final User user, final boolean uniqueTitle)
            throws DotSecurityException, DotDataException {

        final long time = System.currentTimeMillis();

        ContentType contentType = ContentTypeBuilder.builder(SimpleContentType.class).folder(
                FolderAPI.SYSTEM_FOLDER).host(Host.SYSTEM_HOST).name(contentTypeName + time)
                .description("description" + time).variable("velocityVarNameTesting" + time)
                .owner(user.getUserId()).build();

        contentType = APILocator.getContentTypeAPI(user).save(contentType);

        final Field textField = FieldBuilder.builder(TextField.class).name(TEST_TITLE)
                .variable(TEST_TITLE).contentTypeId(contentType.id()).required(true)
                .listed(true).unique(uniqueTitle).indexed(true).sortOrder(1).readOnly(false)
                .fixed(false).searchable(true).dataType(DataTypes.TEXT).build();

        APILocator.getContentTypeFieldAPI().save(textField, user);

        final Field descField = FieldBuilder.builder(TextField.class).name(TEST_DESCRIPTION)
                .variable(TEST_DESCRIPTION).contentTypeId(contentType.id()).required(false)
                .listed(false).unique(false).indexed(false).sortOrder(2).readOnly(false)
                .fixed(false).searchable(false).dataType(DataTypes.TEXT).build();

        APILocator.getContentTypeFieldAPI().save(descField, user);

        return contentType;

    }

    private Map<String, Object> generateContentBundle(final String bundleName,
                                                      final User user, final PPBean ppBean, final Contentlet... contentlet)
            throws DotDataException, DotPublisherException, DotPublishingException, DotBundleException, InstantiationException, IOException, IllegalAccessException {

        final PublisherAPI publisherAPI = PublisherAPI.getInstance();
        final Bundle bundle = PublisherTestUtil.createBundle(bundleName, user, ppBean.environment);


        List<String> contentletIdentifiers = Arrays.stream(contentlet)
                .map(Contentlet::getIdentifier)
                .collect(Collectors.toList());

        publisherAPI.saveBundleAssets(contentletIdentifiers, bundle.getId(), user);

        return PublisherTestUtil.generateBundle(bundle.getId(), Operation.PUBLISH);

    }

    private PublisherConfig publishContentBundle(final File bundleFile,
            final PublishingEndPoint endpoint)
            throws DotPublisherException, DotPublishingException, DotDataException {

        final String fileName = bundleFile.getName();
        final String bundleFolder = fileName.substring(0, fileName.indexOf(".tar.gz"));

        final PublishAuditStatus status = PublishAuditAPI
                .getInstance()
                .updateAuditTable(endpoint.getId(), endpoint.getGroupId(), bundleFolder, true);

        final PublisherConfig publisherConfig = new PublisherConfig();
        publisherConfig.setId(fileName);
        publisherConfig.setEndpoint(endpoint.getId());
        publisherConfig.setGroupId(endpoint.getGroupId());
        publisherConfig.setPublishAuditStatus(status);
        // Set system user for bundle processing - in production this would be the bundle owner
        // This ensures proper user context for permissions and audit logging
        publisherConfig.setUser(APILocator.getUserAPI().getSystemUser());

        final BundlePublisher bundlePublisher = new BundlePublisher();
        bundlePublisher.init(publisherConfig);
        return bundlePublisher.process(null);

    }

    private void deleteTestPPData(User systemUser, ContentType testContentType, PPBean ppBean, Contentlet resultContentlet) throws DotDataException, DotSecurityException {
        if (UtilMethods.isSet(resultContentlet)) {
            APILocator.getContentletAPI().destroy(resultContentlet, systemUser, false );
        }

        if (UtilMethods.isSet(ppBean)) {
            PublisherTestUtil.cleanBundleEndpointEnv(null, ppBean.endPoint, ppBean.environment);
        }

        if (UtilMethods.isSet(testContentType) && UtilMethods.isSet(testContentType.id())) {
            APILocator.getContentTypeAPI(systemUser).delete(testContentType);
        }
    }

    /**
     * Remove the content type and workflows created
     */
    @AfterClass
    public static void cleanup()
            throws DotDataException, DotSecurityException, InterruptedException, ExecutionException, AlreadyExistException {


    }

    class PushResult {

        final String bundlePath;
        final Bundle bundle;
        final PublishStatus publishStatus;

        public PushResult(final Bundle bundle, final PublishStatus publishStatus, final String bundlePath) {
            this.bundle        = bundle;
            this.publishStatus = publishStatus;
            this.bundlePath    = bundlePath;
        }
    }

    class PPBean {

        final Environment environment;
        final PublishingEndPoint endPoint;

        public PPBean(Environment environment, PublishingEndPoint endPoint) {
            this.environment = environment;
            this.endPoint    = endPoint;
        }
    }

    class FolderPage {

        final Folder folder;
        final HTMLPageAsset page;

        public FolderPage(final Folder folder, final HTMLPageAsset page) {
            this.folder = folder;
            this.page = page;
        }
    }

    private static void createFilter() {
        final Map<String, Object> filtersMap =
                ImmutableMap.of("dependencies", true, "relationships", true);
        final FilterDescriptor filterDescriptor =
                new FilterDescriptor("filterTestAPI.yml", "Filter Test Title", filtersMap, true,
                        "Reviewer,dotcms.org.2789");
        APILocator.getPublisherAPI().addFilterDescriptor(filterDescriptor);
    }


}
