package com.dotcms.publisher.business;

import static java.lang.String.valueOf;
import static org.junit.Assert.assertEquals;

import com.dotcms.datagen.BundleDataGen;
import com.dotcms.publishing.FilterDescriptor;
import com.dotcms.datagen.SiteDataGen;
import com.dotcms.datagen.FolderDataGen;
import com.dotcms.datagen.HTMLPageDataGen;
import com.dotcms.datagen.StaticPublishingEndPointDataGen;
import com.dotcms.datagen.TestUserUtils;
import com.dotcms.enterprise.publishing.staticpublishing.StaticPublisher;
import com.dotcms.enterprise.publishing.staticpublishing.StaticPublisherIntegrationTestHelper;
import com.dotcms.enterprise.publishing.PublishDateUpdater;
import com.dotcms.publisher.bundle.bean.Bundle;
import com.dotcms.publisher.bundle.business.BundleAPI;
import com.dotcms.publisher.endpoint.bean.PublishingEndPoint;
import com.dotcms.publisher.endpoint.bean.factory.PublishingEndPointFactory;
import com.dotcms.publisher.endpoint.business.PublishingEndPointAPI;
import com.dotcms.publisher.environment.bean.Environment;
import com.dotcms.publisher.environment.business.EnvironmentAPI;
import com.dotcms.publisher.pusher.PushPublisher;
import com.dotcms.publisher.pusher.PushPublisherConfig;
import com.dotcms.publisher.pusher.PushUtils;
import com.dotcms.publisher.util.PublisherUtil;
import com.dotcms.publisher.util.PusheableAsset;
import com.dotcms.publishing.BundlerStatus;
import com.dotcms.publishing.BundlerUtil;
import com.dotcms.publishing.DotBundleException;
import com.dotcms.publishing.DotPublishingException;
import com.dotcms.publishing.IBundler;
import com.dotcms.publishing.PublishStatus;
import com.dotcms.publishing.IPublisher;
import com.dotcms.publishing.Publisher;
import com.dotcms.publishing.PublisherConfig;
import com.dotcms.publishing.output.DirectoryBundleOutput;
import com.dotmarketing.beans.Host;
import com.dotmarketing.beans.Permission;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.PermissionAPI;
import com.dotmarketing.cms.factories.PublicEncryptionFactory;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.portlets.contentlet.model.IndexPolicy;
import com.dotmarketing.portlets.folders.model.Folder;
import com.dotmarketing.portlets.htmlpageasset.model.HTMLPageAsset;
import com.dotmarketing.portlets.templates.model.Template;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.UUIDGenerator;
import com.liferay.portal.model.User;
import com.liferay.util.Encryptor;
import com.liferay.util.EncryptorException;
import java.io.File;
import java.io.IOException;
import java.security.Key;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;


public class PublisherTestUtil {

    private final static String PROTOCOL = "http";
    public static final String FILE = "file";

    /**
     * Creates a generic TestEnvironment
     *
     * @param user
     * @return
     * @throws DotDataException
     * @throws DotSecurityException
     */
    public static Environment createEnvironment(final User user)
            throws DotDataException, DotSecurityException {
        return createEnvironment(user, false);
    }

    /**
     * Creates a generic TestEnvironment.
     *
     * @param user       the user that gets the use permission on the environment
     * @param pushToAll  true to create it with "Push to All Endpoints", so every enabled endpoint of
     *                   the environment receives the bundle
     * @return the saved environment
     */
    public static Environment createEnvironment(final User user, final boolean pushToAll)
            throws DotDataException, DotSecurityException {

        final EnvironmentAPI environmentAPI = APILocator.getEnvironmentAPI();
        final Environment environment1 = new Environment();
        final List<Permission> permissions1 = new ArrayList<>();
        permissions1.add(new Permission(environment1.getId(),
                APILocator.getRoleAPI().loadRoleByKey(user.getUserId()).getId(),
                PermissionAPI.PERMISSION_USE));

        environment1.setName("TestEnvironment_" + valueOf(new Date().getTime()));
        environment1.setPushToAll(pushToAll);
        environmentAPI.saveEnvironment(environment1, permissions1);

        return environment1;
    } // createEnvironment

    /**
     * Creates a generic TestEndpoint
     *
     * @param environment
     * @return
     * @throws DotDataException
     */
    public static PublishingEndPoint createEndpoint(final Environment environment)
            throws DotDataException {

        final PublishingEndPointAPI publisherEndPointAPI = APILocator.getPublisherEndPointAPI();
        final PublishingEndPointFactory factory = new PublishingEndPointFactory();
        final PublishingEndPoint endpoint1 = factory.getPublishingEndPoint(PROTOCOL);
        endpoint1.setServerName(new StringBuilder("TestEndPoint" + System.nanoTime()));
        endpoint1.setAddress("127.0.0.1");
        endpoint1.setPort("999");
        endpoint1.setProtocol(PROTOCOL);
        endpoint1.setAuthKey(new StringBuilder(PublicEncryptionFactory.encryptString("1111")));
        endpoint1.setEnabled(true);
        endpoint1.setSending(false);
        endpoint1.setGroupId(environment.getId());

        publisherEndPointAPI.saveEndPoint(endpoint1);

        return endpoint1;
    } // createEndpoint

    /**
     * Creates a generic TestEndpoint
     *
     * @param environment
     * @return
     * @throws DotDataException
     */
    public static PublishingEndPoint createEndpoint(final Environment environment, final Key newKey,
            final String seedText)
            throws DotDataException, EncryptorException {

        final PublishingEndPointAPI publisherEndPointAPI = APILocator.getPublisherEndPointAPI();
        final PublishingEndPointFactory factory = new PublishingEndPointFactory();
        final PublishingEndPoint endpoint1 = factory.getPublishingEndPoint(PROTOCOL);
        endpoint1.setServerName(new StringBuilder("TestEndPoint" + valueOf(new Date().getTime())));
        endpoint1.setAddress("127.0.0.1");
        endpoint1.setPort("999");
        endpoint1.setProtocol(PROTOCOL);

        final String encryptedKey = Encryptor.encrypt(newKey, seedText);
        endpoint1.setAuthKey(new StringBuilder(encryptedKey));
        endpoint1.setEnabled(true);
        endpoint1.setSending(false);
        endpoint1.setGroupId(environment.getId());

        publisherEndPointAPI.saveEndPoint(endpoint1);

        return endpoint1;
    } // createEnd

    /**
     * Deletes the bundle, endpoint and environment, specially util at the end of a PP process for
     * testing
     *
     * @param bundle1
     * @param endpoint1
     * @param environment1
     */
    public static void cleanBundleEndpointEnv(final Bundle bundle1,
            final PublishingEndPoint endpoint1,
            final Environment environment1) {

        final BundleAPI bundleAPI = APILocator.getBundleAPI();
        final PublishingEndPointAPI publisherEndPointAPI = APILocator.getPublisherEndPointAPI();
        final EnvironmentAPI environmentAPI = APILocator.getEnvironmentAPI();

        try {
            if (null != bundle1) {

                bundleAPI.deleteBundle(bundle1.getId());
            }

        } catch (Exception e) {
            e.printStackTrace();
        } finally {

            try {
                if (null != endpoint1) {

                    publisherEndPointAPI.deleteEndPointById(endpoint1.getId());
                }

            } catch (Exception e) {
                e.printStackTrace();
            } finally {

                if (null != environment1) {
                    try {
                        environmentAPI.deleteEnvironment(environment1.getId());
                    } catch (DotDataException e) {
                        e.printStackTrace();
                    }
                }
            }
        }
    } // cleanBundleEndpointEnv.

    /**
     * Everything a test needs to publish one bundle to an environment that has an unreachable
     * {@code http} endpoint and a {@code static} endpoint. Call {@link #cleanUp()} in the test's
     * {@code finally} or {@code @After}.
     */
    public static class MixedEndpointEnvironment {

        public final Environment environment;
        public final PublishingEndPoint httpEndpoint;
        public final PublishingEndPoint staticEndpoint;
        public final Bundle bundle;
        public final Contentlet page;
        public final PushPublisherConfig config;

        MixedEndpointEnvironment(final Environment environment, final PublishingEndPoint httpEndpoint,
                final PublishingEndPoint staticEndpoint, final Bundle bundle, final Contentlet page,
                final PushPublisherConfig config) {
            this.environment = environment;
            this.httpEndpoint = httpEndpoint;
            this.staticEndpoint = staticEndpoint;
            this.bundle = bundle;
            this.page = page;
            this.config = config;
        }

        /**
         * Removes what the fixture created: the audit row, the bundle, both endpoints and the
         * environment. Never throws, so it is safe in a {@code finally}.
         */
        public void cleanUp() {
            try {
                PublisherAPI.getInstance().deleteElementsFromPublishQueueTable(bundle.getId());
            } catch (Exception e) {
                Logger.warn(PublisherTestUtil.class, "Could not clean the publish queue: " + e);
            }
            try {
                PublishAuditAPI.getInstance().deletePublishAuditStatus(bundle.getId());
            } catch (Exception e) {
                Logger.warn(PublisherTestUtil.class, "Could not clean the audit: " + e);
            }
            try {
                APILocator.getPublisherEndPointAPI().deleteEndPointById(staticEndpoint.getId());
            } catch (Exception e) {
                Logger.warn(PublisherTestUtil.class, "Could not delete the static endpoint: " + e);
            }
            cleanBundleEndpointEnv(bundle, httpEndpoint, environment);
        }
    }

    /**
     * Creates a mixed-endpoint environment: "Push to All Endpoints", one enabled {@code http}
     * endpoint that points at an address with no listener (it always fails), one enabled
     * {@code static} endpoint, a live page, a bundle holding that page with its
     * {@code publishing_queue_audit} row, and a {@link PushPublisherConfig} whose publisher list is
     * the one passed in, set the same way {@code PublisherQueueJob} does with
     * {@link PublisherConfig#setPublishers(List)}. The caller chooses the publisher order.
     *
     * @param publishers the publishers to run, in the order they should run
     * @param forcePush  true to mark the bundle as "Force Push"
     * @return the fixture; call {@link MixedEndpointEnvironment#cleanUp()} when done
     */
    public static MixedEndpointEnvironment createMixedEndpointEnvironment(
            final List<Class<? extends Publisher>> publishers, final boolean forcePush)
            throws Exception {

        final User user = TestUserUtils.getAdminUser();
        final Environment environment = createEnvironment(user, true);
        final PublishingEndPoint httpEndpoint = createEndpoint(environment);

        final PublishingEndPoint staticEndpoint = new StaticPublishingEndPointDataGen()
                .environment(environment)
                .protocol(StaticPublisher.PROTOCOL_STATIC)
                .nextPersisted();

        final Contentlet page = StaticPublisherIntegrationTestHelper.createLivePage();

        final PushPublisherConfig config = new PushPublisherConfig();
        config.setPublishers(new ArrayList<>(publishers));
        config.setLanguages(java.util.Collections.singleton(
                String.valueOf(page.getLanguageId())));

        final Bundle bundle = new BundleDataGen()
                .pushPublisherConfig(config)
                .forcePush(forcePush)
                .addAssets(java.util.Collections.singletonList(page))
                .nextPersisted();
        APILocator.getBundleAPI().saveBundleEnvironment(bundle, environment);

        final PublishAuditStatus status = new PublishAuditStatus(bundle.getId());
        final PublishAuditHistory history = new PublishAuditHistory();
        history.setAssets(java.util.Collections.singletonMap(page.getIdentifier(),
                PusheableAsset.CONTENTLET.getType()));
        status.setStatusPojo(history);
        PublishAuditAPI.getInstance().insertPublishAuditStatus(status);

        return new MixedEndpointEnvironment(environment, httpEndpoint, staticEndpoint, bundle,
                page, config);
    }

    /**
     * Creates a folder generic based on a given name
     *
     * @param testfolder
     * @return
     * @throws DotDataException
     * @throws DotSecurityException
     */
    public static Folder createFolder(final String testfolder)
            throws DotDataException, DotSecurityException {

        final User sysuser = APILocator.getUserAPI().getSystemUser();
        final Host host = APILocator.getHostAPI().findDefaultHost(sysuser, false);

        return APILocator.getFolderAPI().createFolders(
                testfolder + UUIDGenerator.generateUuid().replaceAll("-", "_"), host, sysuser,
                false);

    }

    /**
     * Creates and saves bundle
     *
     * @param bundleName
     * @param user
     * @return
     * @throws DotDataException
     */
    public static Bundle createBundle(final String bundleName, final User user,
            final Environment environment)
            throws DotDataException {

        final BundleAPI bundleAPI = APILocator.getBundleAPI();
        final Bundle bundle1 = new Bundle(bundleName, null, null, user.getUserId());

        bundleAPI.saveBundle(bundle1);
        bundleAPI.saveBundleEnvironment(bundle1, environment);
        return bundle1;
    }

    /**
     * Creates a bundle owned by the given user that targets the given environment and holds a new
     * folder, and publishes it, so its tar.gz and manifest are on disk; no element of it is left in
     * the queue. The caller sets the bundle's audit status and deletes the bundle.
     *
     * @param bundleName  the bundle's name, also used for its filter descriptor
     * @param owner       the bundle's owner
     * @param environment the environment the bundle targets
     * @return the published bundle
     * @throws Exception when the bundle cannot be created or published
     */
    public static Bundle publishedFolderBundle(final String bundleName, final User owner,
            final Environment environment) throws Exception {
        // Folders are simpler to bundle than contentlets
        final Folder folder = new FolderDataGen().site(new SiteDataGen().nextPersisted())
                .nextPersisted();
        return publishedBundle(bundleName, owner, environment, folder.getInode(),
                PusheableAsset.FOLDER);
    }

    /**
     * Like {@link #publishedFolderBundle(String, User, Environment)}, but publishes the given
     * asset, as it is queued (a user is {@code user_<userId>}), so that the bundle has a manifest
     * and can be retried.
     */
    public static Bundle publishedBundle(final String bundleName, final User owner,
            final Environment environment, final String assetId, final PusheableAsset assetType)
            throws Exception {
        final Bundle bundle = createBundle(bundleName, owner, environment);
        final String bundleId = bundle.getId();

        // Audit history, required before publishing
        final PublishAuditHistory historyPojo = new PublishAuditHistory();
        final Map<String, String> assetsAsMap = new HashMap<>();
        assetsAsMap.put(assetId, assetType.getType());
        historyPojo.setAssets(assetsAsMap);
        final PublishAuditStatus auditStatus = new PublishAuditStatus(bundleId);
        auditStatus.setStatusPojo(historyPojo);
        PublishAuditAPI.getInstance().insertPublishAuditStatus(auditStatus);

        final PublishQueueElement queueElement = new PublishQueueElement();
        queueElement.setId(1);
        queueElement.setOperation(1);
        queueElement.setAsset(assetId);
        queueElement.setEnteredDate(new Date());
        queueElement.setPublishDate(new Date());
        queueElement.setBundleId(bundleId);
        queueElement.setType(assetType.getType());

        final PushPublisherConfig publisherConfig = new PushPublisherConfig();
        publisherConfig.setId(bundleId);
        publisherConfig.setOperation(PublisherConfig.Operation.PUBLISH);
        publisherConfig.setLanguage(APILocator.getLanguageAPI().getDefaultLanguage().getId());
        publisherConfig.setAssets(new ArrayList<>(List.of(queueElement)));
        publisherConfig.setLuceneQueries(new ArrayList<>());
        publisherConfig.setUser(APILocator.getUserAPI().getSystemUser());
        publisherConfig.setStartDate(new Date());
        publisherConfig.setPublishers(new ArrayList<>(List.of(PushPublisher.class)));

        // A default filter descriptor, required by DependencyBundler
        APILocator.getPublisherAPI().addFilterDescriptor(
                new FilterDescriptor(bundleName + "-filter.yml", bundleName + " Filter",
                        Map.<String, Object>of("dependencies", true, "relationships", true),
                        true, "DOTCMS_BACK_END_USER"));

        // Writes the tar.gz and its manifest
        APILocator.getPublisherAPI().publish(publisherConfig);

        // Nothing left in the queue, so a retry is not refused as already queued
        PublisherAPI.getInstance().deleteElementsFromPublishQueueTable(bundleId);
        return bundle;
    }

    /**
     * Creates a template, and a generic page based on it, saving the info in a given folder.
     *
     * @param folder
     * @return
     * @throws DotDataException
     * @throws DotSecurityException
     */
    public static HTMLPageAsset createPage(final Folder folder, final User user)
            throws DotDataException, DotSecurityException {

        final User sysuser = APILocator.getUserAPI().getSystemUser();
        final Host host = APILocator.getHostAPI().findDefaultHost(sysuser, false);
        Template template = new Template();
        template.setTitle("a template " + UUIDGenerator.generateUuid());
        template.setBody("<html><body> I'm mostly empty </body></html>");
        template = APILocator.getTemplateAPI().saveTemplate(template, host, sysuser, false);

        final HTMLPageAsset page = new HTMLPageDataGen(folder, template).languageId(1)
                .nextPersisted();

        final HTMLPageAsset pageAsset = (HTMLPageAsset) APILocator.getHTMLPageAssetAPI()
                .findPage(page.getInode(), sysuser, false);

        pageAsset.setIndexPolicy(IndexPolicy.WAIT_FOR);
        pageAsset.setIndexPolicyDependencies(IndexPolicy.WAIT_FOR);
        pageAsset.setBoolProperty(Contentlet.IS_TEST_MODE, true);

        APILocator.getContentletAPI().publish(pageAsset, user, false);

        // Use WAIT_FOR policy to block until ES refresh completes and document is searchable.
        // This fixes the race condition where FORCE would trigger a refresh but return before
        // completion, causing flaky tests under CI load (see issue #34544).
        // In a single-node test environment with no replicas, WAIT_FOR should be very fast.
        pageAsset.setIndexPolicy(IndexPolicy.WAIT_FOR);
        pageAsset.setIndexPolicyDependencies(IndexPolicy.WAIT_FOR);
        pageAsset.setBoolProperty(Contentlet.IS_TEST_MODE, true);

        final long startTime = System.currentTimeMillis();
        APILocator.getContentletIndexAPI().addContentToIndex(pageAsset);
        final long waitTime = System.currentTimeMillis() - startTime;
        Logger.info(PublisherTestUtil.class,
                "IndexPolicy.WAIT_FOR completed in " + waitTime + "ms for page inode: "
                        + pageAsset.getInode());

        assertEquals(1, APILocator.getContentletAPI()
                .indexCount("+inode:" + pageAsset.getInode() + " " + UUIDGenerator.ulid(), user,
                        false));

        return pageAsset;
    }

    /**
     * Get the assets to push based on a set of contentlet
     *
     * @param bundle
     * @param contentlets
     * @return
     */
    public static List<PublishQueueElement> getAssets(final Bundle bundle,
            final Contentlet... contentlets) {

        final List<PublishQueueElement> queueElements = new ArrayList<>();

        for (final Contentlet contentlet : contentlets) {

            queueElements.add(getAsset(bundle, contentlet));
        }

        return queueElements;
    }

    /**
     * Get the assets to push based on a set of folders
     *
     * @param bundle
     * @param folders
     * @return
     */
    public static List<PublishQueueElement> getAssets(final Bundle bundle,
            final Folder... folders) {

        final List<PublishQueueElement> queueElements = new ArrayList<>();

        for (final Folder folder : folders) {

            queueElements.add(getAsset(bundle, folder));
        }

        return queueElements;
    }

    /**
     * Push a list of assets into a bundle
     *
     * @param assets
     * @param bundle
     * @throws DotPublisherException
     * @throws DotDataException
     */
    public static PublishStatus push(final List<PublishQueueElement> assets, final Bundle bundle,
            final User user)
            throws DotPublisherException, DotDataException, IllegalAccessException, InstantiationException, DotSecurityException {

        final PublishAuditStatus status = new PublishAuditStatus(bundle.getId());
        final PublisherConfig pushPublisherConfig = new PushPublisherConfig();
        final PublishAuditHistory historyPojo = new PublishAuditHistory();
        final PublisherConfig.DeliveryStrategy deliveryStrategy =
                PublisherConfig.DeliveryStrategy.ALL_ENDPOINTS;

        PublishDateUpdater.updatePublishExpireDates(new Date());
        pushPublisherConfig.setAssets(assets);

        audit(assets, status, historyPojo);
        return pushPublish(
                preparePushConfiguration(assets, bundle, pushPublisherConfig, deliveryStrategy,
                        PushPublisherConfig.Operation.PUBLISH), historyPojo);
    }

    /**
     * Push a remote remove
     *
     * @param assets
     * @param bundle
     * @param user
     * @return
     */
    public static PublishStatus remoteRemove(final List<PublishQueueElement> assets,
            final Bundle bundle, final User user)
            throws DotPublisherException, DotDataException, IllegalAccessException, InstantiationException, DotSecurityException {

        final PublishAuditStatus status = new PublishAuditStatus(bundle.getId());
        final PublisherConfig pushPublisherConfig = new PushPublisherConfig();
        final PublishAuditHistory historyPojo = new PublishAuditHistory();
        final PublisherConfig.DeliveryStrategy deliveryStrategy =
                PublisherConfig.DeliveryStrategy.ALL_ENDPOINTS;

        PublishDateUpdater.updatePublishExpireDates(new Date());
        pushPublisherConfig.setAssets(assets);

        audit(assets, status, historyPojo);
        return pushPublish(
                preparePushConfiguration(assets, bundle, pushPublisherConfig, deliveryStrategy,
                        PushPublisherConfig.Operation.UNPUBLISH), historyPojo);
    }

    private static PublishQueueElement getAsset(final Bundle bundle, final Contentlet contentlet) {

        final PublishQueueElement element = new PublishQueueElement();

        element.setId((int) System.currentTimeMillis());
        element.setAsset(contentlet.getIdentifier());
        element.setBundleId(bundle.getId());
        element.setEnteredDate(new Date());
        element.setPublishDate(new Date());
        element.setType(PusheableAsset.CONTENTLET.getType());

        return element;
    }

    private static PublishQueueElement getAsset(final Bundle bundle, final Folder folder) {

        final PublishQueueElement element = new PublishQueueElement();

        element.setId((int) System.currentTimeMillis());
        element.setAsset(folder.getIdentifier());
        element.setBundleId(bundle.getId());
        element.setEnteredDate(new Date());
        element.setPublishDate(new Date());
        element.setType(PusheableAsset.FOLDER.getType());

        return element;
    }


    private static PublishStatus pushPublish(final PublisherConfig publisherConfig,
            final PublishAuditHistory historyPojo) throws DotPublisherException {

        final PublishAuditAPI publishAuditAPI = PublishAuditAPI.getInstance();
        final PublisherAPI publisherAPI = PublisherAPI.getInstance();
        PublishStatus publishStatus = null;

        try {
            publishStatus = APILocator.getPublisherAPI().publish(publisherConfig);
        } catch (DotPublishingException e) {

            publishAuditAPI.updatePublishAuditStatus(publisherConfig.getId(),
                    PublishAuditStatus.Status.FAILED_TO_BUNDLE, historyPojo);
            publisherAPI.deleteElementsFromPublishQueueTable(publisherConfig.getId());
        }

        return publishStatus;
    }

    private static PublisherConfig preparePushConfiguration(final List<PublishQueueElement> assets,
            final Bundle bundle,
            final PublisherConfig publisherConfig,
            final PublisherConfig.DeliveryStrategy deliveryStrategy,
            final PublisherConfig.Operation operation)
            throws DotDataException, InstantiationException, IllegalAccessException {

        publisherConfig.setLuceneQueries(PublisherUtil.prepareQueries(assets));
        publisherConfig.setId(bundle.getId());
        publisherConfig.setUser(APILocator.getUserAPI().getSystemUser());
        publisherConfig.setStartDate(new Date());
        publisherConfig.runNow();
        publisherConfig.setPublishers(Arrays.asList(
                TestPushPublisher.class)); // we use our test PP, since we do not really do a http request
        publisherConfig.setDeliveryStrategy(deliveryStrategy);
        publisherConfig.setOperation(operation);

        return setUpConfigForPublisher(publisherConfig);
    }

    private static PublisherConfig setUpConfigForPublisher(PublisherConfig pconf)
            throws IllegalAccessException, InstantiationException {

        final List<Class<? extends IPublisher>> publishers = pconf.getPublishers();
        for (final Class<? extends IPublisher> publisher : publishers) {
            pconf = publisher.newInstance().setUpConfig(pconf);
        }

        return pconf;
    }

    private static void audit(final List<PublishQueueElement> assets,
            final PublishAuditStatus status, final PublishAuditHistory historyPojo)
            throws DotPublisherException {

        final PublishAuditAPI publishAuditAPI = PublishAuditAPI.getInstance();

        historyPojo.setAssets(assets.stream()
                .collect(Collectors.toMap(asset -> asset.getAsset(), asset -> asset.getType())));
        status.setStatusPojo(historyPojo);

        //Insert in Audit table
        publishAuditAPI.insertPublishAuditStatus(status);
    }

    public static Optional<BundlerStatus> getBundleStatus(final List<BundlerStatus> bundlerStatuses,
            final Class<? extends IBundler> contentBundlerClass) {

        return bundlerStatuses.stream()
                .filter(status -> status.getBundlerClass().equals(contentBundlerClass.getName()))
                .findFirst();
    }

    public static boolean existsFolder(final String bundlePath, final Folder folder) {

        final File folderTestPath = new File(bundlePath, "/ROOT/" + folder.getName());
        final File folderIdTestPath = new File(bundlePath,
                "/ROOT/" + folder.getIdentifier() + ".folder.xml");

        return folderTestPath.exists() && folderIdTestPath.exists();
    }

    public static boolean existsPage(final String bundlePath, final Host host,
            final Folder folder, final HTMLPageAsset page) {

        boolean exists = false;

        final String testPageName = page.getPageUrl() + ".content.xml";
        final File pageParentPath = new File(bundlePath,
                "/live/" + host.getHostname() + "/" + page.getLanguageId() + "/" +
                        folder.getName());

        if (pageParentPath.exists()) {

            //Getting the content of the parent folder
            final String[] testPages = pageParentPath.list();
            if (null != testPages) {

                for (final String testPage : testPages) {

                    //Verify if we found the page
                    if (testPage.endsWith(testPageName)) {
                        exists = true;
                    }
                }
            }
        }

        return exists;
    }

    public static Map<String, Object> generateBundle(final String bundleId,
            final PushPublisherConfig.Operation operation)
            throws DotPublisherException, DotDataException, DotPublishingException, IllegalAccessException, InstantiationException, DotBundleException, IOException {

        final PushPublisherConfig pconf = new PushPublisherConfig();
        final PublisherAPI pubAPI = PublisherAPI.getInstance();

        final List<PublishQueueElement> tempBundleContents = pubAPI.getQueueElementsByBundleId(
                bundleId);
        final List<PublishQueueElement> assetsToPublish = new ArrayList<>();

        for (final PublishQueueElement queueElement : tempBundleContents) {
            assetsToPublish.add(queueElement);
        }

        pconf.setDownloading(true);
        pconf.setOperation(operation);

        pconf.setAssets(assetsToPublish);
        //Queries creation
        pconf.setLuceneQueries(PublisherUtil.prepareQueries(tempBundleContents));
        pconf.setId(bundleId);
        pconf.setUser(APILocator.getUserAPI().getSystemUser());

        //BUNDLERS

        final List<Class<IBundler>> bundlers = new ArrayList<>();
        final List<IBundler> confBundlers = new ArrayList<>();

        final Publisher publisher = new PushPublisher();
        publisher.init(pconf);
        //Add the bundles for this publisher
        for (final Class<IBundler> clazz : publisher.getBundlers()) {
            if (!bundlers.contains(clazz)) {
                bundlers.add(clazz);
            }
        }

        final File bundleRoot = BundlerUtil.getBundleRoot(pconf);
        final DirectoryBundleOutput directoryBundleOutput = new DirectoryBundleOutput(pconf);

        // Run bundlers
        BundlerUtil.writeBundleXML(pconf, directoryBundleOutput);
        for (final Class<IBundler> aClass : bundlers) {

            final IBundler bundler = aClass.newInstance();
            confBundlers.add(bundler);
            bundler.setConfig(pconf);
            bundler.setPublisher(publisher);
            final BundlerStatus bundlerStatus = new BundlerStatus(bundler.getClass().getName());

            //Generate the bundler
            Logger.info(PublisherTestUtil.class, "Start of Bundler: " + aClass.getSimpleName());
            bundler.generate(directoryBundleOutput, bundlerStatus);
            Logger.info(PublisherTestUtil.class, "End of Bundler: " + aClass.getSimpleName());
        }

        pconf.setBundlers(confBundlers);

        //Compressing bundle
        final List<File> list = new ArrayList<>();
        list.add(bundleRoot);
        final File bundle = new File(
                bundleRoot + File.separator + ".." + File.separator + pconf.getId() + ".tar.gz");

        final Map<String, Object> bundleData = new HashMap<>();
        bundleData.put("id", bundleId);
        bundleData.put(FILE, PushUtils.compressFiles(list, bundle, bundleRoot.getAbsolutePath()));
        return bundleData;
    }


}
