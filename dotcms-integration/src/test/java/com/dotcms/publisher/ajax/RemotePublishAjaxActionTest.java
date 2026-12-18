package com.dotcms.publisher.ajax;

import com.dotcms.contenttype.model.type.ContentType;
import com.dotcms.datagen.ContentTypeDataGen;
import com.dotcms.datagen.ContentletDataGen;
import com.dotcms.datagen.FolderDataGen;
import com.dotcms.datagen.SiteDataGen;
import com.dotcms.datagen.TestUserUtils;
import com.dotcms.datagen.UserDataGen;
import com.dotcms.publisher.bundle.bean.Bundle;
import com.dotcms.publisher.business.PublishAuditAPI;
import com.dotcms.publisher.business.PublishAuditHistory;
import com.dotcms.publisher.business.PublishAuditStatus;
import com.dotcms.publisher.business.PublishAuditStatus.Status;
import com.dotcms.publisher.business.PublishQueueElement;
import com.dotcms.publisher.business.PublisherAPI;
import com.dotcms.publisher.business.PublisherTestUtil;
import com.dotcms.publisher.endpoint.bean.PublishingEndPoint;
import com.dotcms.publisher.environment.bean.Environment;
import com.dotcms.publisher.pusher.PushPublisher;
import com.dotcms.publisher.pusher.PushPublisherConfig;
import com.dotcms.publisher.util.PusheableAsset;
import com.dotcms.publishing.BundlerUtil;
import com.dotcms.publishing.FilterDescriptor;
import com.dotcms.publishing.PublisherConfig;
import com.dotcms.publishing.PublisherConfig.Operation;
import com.dotcms.util.IntegrationTestInitService;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.common.db.DotConnect;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.Lists;
import com.liferay.portal.model.User;
import org.apache.commons.io.FileUtils;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.HttpSession;
import java.io.File;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Integration tests for the legacy push paths of {@link RemotePublishAjaxAction}, driven in-process
 * with mocked requests: the push dialog, the push of an existing bundle and the retry of a push or
 * static bundle record the acting user as the one who pushed the bundle, and adding content to a
 * bundle does not (#38074).
 */
public class RemotePublishAjaxActionTest {

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    private static User owner;
    private static User pusher;
    private static Environment environment;
    private static PublishingEndPoint endpoint;
    private static ContentType contentType;
    private static String filterKey;
    private static final List<String> createdBundleIds = new ArrayList<>();
    private static final List<File> createdFolders = new ArrayList<>();

    @BeforeClass
    public static void prepare() throws Exception {
        IntegrationTestInitService.getInstance().init();
        owner = TestUserUtils.getAdminUser();
        pusher = new UserDataGen()
                .roles(APILocator.getRoleAPI().loadCMSAdminRole(), APILocator.getRoleAPI().loadBackEndUserRole())
                .nextPersisted();
        environment = PublisherTestUtil.createEnvironment(owner);
        endpoint = PublisherTestUtil.createEndpoint(environment);
        contentType = new ContentTypeDataGen().nextPersisted();
        filterKey = "remote-publish-ajax-" + System.nanoTime() + ".yml";
        APILocator.getPublisherAPI().addFilterDescriptor(new FilterDescriptor(filterKey, filterKey,
                ImmutableMap.of("dependencies", true, "relationships", true), false, "DOTCMS_BACK_END_USER"));
    }

    @AfterClass
    public static void cleanup() throws Exception {
        // Cleared after use: the runner may call this more than once.
        for (final String bundleId : createdBundleIds) {
            PublishAuditAPI.getInstance().deletePublishAuditStatus(bundleId);
            APILocator.getBundleAPI().deleteBundleAndDependencies(bundleId, APILocator.systemUser());
        }
        createdBundleIds.clear();
        createdFolders.forEach(FileUtils::deleteQuietly);
        createdFolders.clear();
        if (endpoint != null) {
            APILocator.getPublisherEndPointAPI().deleteEndPointById(endpoint.getId());
            endpoint = null;
        }
        if (environment != null) {
            APILocator.getEnvironmentAPI().deleteEnvironment(environment.getId());
            environment = null;
        }
        if (contentType != null) {
            ContentTypeDataGen.remove(contentType);
            contentType = null;
        }
        if (pusher != null) {
            UserDataGen.remove(pusher, Boolean.TRUE);
            pusher = null;
        }
    }

    /**
     * Method to Test: {@link RemotePublishAjaxAction#publish(HttpServletRequest, HttpServletResponse)}
     * Given: a contentlet sent from the push dialog with "publish and expire"
     * When:  a user pushes it
     * Should: save both bundles with that user as the pusher.
     */
    @Test
    public void test_publish_recordsPusherOnEveryBundle() throws Exception {
        final Contentlet contentlet = new ContentletDataGen(contentType).nextPersisted();
        final HttpServletRequest request = request();
        when(request.getParameter("assetIdentifier")).thenReturn(contentlet.getIdentifier());
        whenPushDialog(request, RemotePublishAjaxAction.DIALOG_ACTION_PUBLISH_AND_EXPIRE);

        action(pusher).publish(request, response());

        final List<Map<String, Object>> bundles = bundlesOwnedBy(pusher);
        assertEquals("one bundle to publish and one to expire", 2, bundles.size());
        bundles.forEach(row -> assertEquals(pusher.getUserId(), row.get("pushed_by")));
    }

    /**
     * Method to Test: {@link RemotePublishAjaxAction#pushBundle(HttpServletRequest, HttpServletResponse)}
     * Given: an unsent bundle created by one admin
     * When:  another admin pushes it
     * Should: record the second admin as the pusher.
     */
    @Test
    public void test_pushBundle_recordsPusher() throws Exception {
        final Bundle bundle = PublisherTestUtil.createBundle("ajax-push-bundle-" + System.nanoTime(), owner, environment);
        createdBundleIds.add(bundle.getId());
        final HttpServletRequest request = request();
        when(request.getParameter("assetIdentifier")).thenReturn(bundle.getId());
        whenPushDialog(request, RemotePublishAjaxAction.DIALOG_ACTION_PUBLISH);

        action(pusher).pushBundle(request, response());

        assertEquals(pusher.getUserId(), storedPushedBy(bundle.getId()));
    }

    /**
     * Method to Test: {@link RemotePublishAjaxAction#retry(HttpServletRequest, HttpServletResponse)}
     * Given: a push bundle that failed, pushed by one admin
     * When:  another admin retries it
     * Should: replace the pusher with the retrying admin.
     */
    @Test
    public void test_retry_pushBundle_replacesPusher() throws Exception {
        final Bundle bundle = PublisherTestUtil.createBundle("ajax-retry-bundle-" + System.nanoTime(), owner, environment);
        createdBundleIds.add(bundle.getId());
        setPushedBy(bundle.getId(), owner.getUserId());
        publishFolderBundle(bundle.getId());
        PublishAuditAPI.getInstance().updatePublishAuditStatus(bundle.getId(), Status.FAILED_TO_PUBLISH,
                new PublishAuditHistory());

        final HttpServletRequest request = request();
        when(request.getParameter("bundlesIds")).thenReturn(bundle.getId());
        when(request.getParameter("deliveryStrategy")).thenReturn("1");
        action(pusher).retry(request, response());

        assertEquals(pusher.getUserId(), storedPushedBy(bundle.getId()));
    }

    /**
     * Method to Test: {@link RemotePublishAjaxAction#retry(HttpServletRequest, HttpServletResponse)}
     * Given: a static bundle that failed, pushed by one admin
     * When:  another admin retries it
     * Should: replace the pusher with the retrying admin. The pusher is recorded when the retry is
     *         accepted, whatever the static target then answers.
     */
    @Test
    public void test_retry_staticBundle_replacesPusher() throws Exception {
        final Bundle bundle = PublisherTestUtil.createBundle("ajax-retry-static-" + System.nanoTime(), owner, environment);
        createdBundleIds.add(bundle.getId());
        setPushedBy(bundle.getId(), owner.getUserId());

        // What a static push leaves on disk: the bundle's "-static" folder with its bundle.xml.
        final PublisherConfig staticConfig = new PublisherConfig();
        staticConfig.setId(bundle.getId());
        staticConfig.setOperation(Operation.PUBLISH);
        final File staticRoot = new File(BundlerUtil.getBundleRoot(bundle.getId(), false).getAbsolutePath()
                + PublisherConfig.STATIC_SUFFIX);
        createdFolders.add(staticRoot);
        BundlerUtil.objectToXML(staticConfig, new File(staticRoot, "bundle.xml"));
        final PublishAuditStatus auditStatus = new PublishAuditStatus(bundle.getId());
        auditStatus.setStatusPojo(new PublishAuditHistory());
        PublishAuditAPI.getInstance().insertPublishAuditStatus(auditStatus);
        PublishAuditAPI.getInstance().updatePublishAuditStatus(bundle.getId(), Status.FAILED_TO_PUBLISH,
                new PublishAuditHistory());

        final HttpServletRequest request = request();
        when(request.getParameter("bundlesIds")).thenReturn(bundle.getId());
        when(request.getParameter("deliveryStrategy")).thenReturn("1");
        try {
            action(pusher).retry(request, response());
        } catch (final RuntimeException e) {
            // The test environment's endpoint is no static target; only who retried matters here.
        }

        assertEquals(pusher.getUserId(), storedPushedBy(bundle.getId()));
    }

    /**
     * Method to Test: {@link RemotePublishAjaxAction#addToBundle(HttpServletRequest, HttpServletResponse)}
     * Given: a contentlet added to a new bundle
     * When:  the bundle is created
     * Should: record no pusher, because nothing was pushed yet.
     */
    @Test
    public void test_addToBundle_recordsNoPusher() throws Exception {
        final Contentlet contentlet = new ContentletDataGen(contentType).nextPersisted();
        final String bundleName = "ajax-add-to-bundle-" + System.nanoTime();
        final HttpServletRequest request = request();
        when(request.getParameter("assetIdentifier")).thenReturn(contentlet.getIdentifier());
        when(request.getParameter("bundleName")).thenReturn(bundleName);

        action(pusher).addToBundle(request, response());

        final List<Map<String, Object>> rows = new DotConnect()
                .setSQL("SELECT id, pushed_by FROM publishing_bundle WHERE name = ?")
                .addParam(bundleName)
                .loadObjectResults();
        rows.forEach(row -> createdBundleIds.add(String.valueOf(row.get("id"))));
        assertFalse("the bundle was created", rows.isEmpty());
        assertNull(rows.get(0).get("pushed_by"));
    }

    /**
     * The action, acting as the given user.
     *
     * @param user the user
     * @return the action
     */
    private static RemotePublishAjaxAction action(final User user) {
        final RemotePublishAjaxAction action = new RemotePublishAjaxAction();
        action.setUser(user);
        return action;
    }

    /**
     * A request with a session, from a host that is none of the test endpoints.
     *
     * @return the request
     */
    private static HttpServletRequest request() {
        final HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getSession()).thenReturn(mock(HttpSession.class));
        when(request.getRemoteHost()).thenReturn("10.0.0.99");
        when(request.getRemoteAddr()).thenReturn("10.0.0.99");
        when(request.getLocalPort()).thenReturn(8080);
        return request;
    }

    /**
     * Fills the push dialog's fields: this test's environment and filter, publishing tomorrow and
     * expiring the day after.
     *
     * @param request  the request
     * @param iWantTo  what to do: publish, expire or both
     */
    private static void whenPushDialog(final HttpServletRequest request, final String iWantTo) {
        final LocalDateTime tomorrow = LocalDateTime.now().plusDays(1);
        final LocalDateTime later = tomorrow.plusDays(1);
        when(request.getParameter("remotePublishDate")).thenReturn(tomorrow.format(DATE));
        when(request.getParameter("remotePublishTime")).thenReturn(tomorrow.getHour() + "-" + tomorrow.getMinute());
        when(request.getParameter("remotePublishExpireDate")).thenReturn(later.format(DATE));
        when(request.getParameter("remotePublishExpireTime")).thenReturn(later.getHour() + "-" + later.getMinute());
        when(request.getParameter("iWantTo")).thenReturn(iWantTo);
        when(request.getParameter("whoToSend")).thenReturn(environment.getId());
        when(request.getParameter("filterKey")).thenReturn(filterKey);
    }

    /**
     * A response that accepts output.
     *
     * @return the response
     */
    private static HttpServletResponse response() throws Exception {
        final HttpServletResponse response = mock(HttpServletResponse.class);
        when(response.getWriter()).thenReturn(new PrintWriter(new StringWriter()));
        return response;
    }

    /**
     * The bundles a user owns, with their stored pusher; they are removed after the class runs.
     *
     * @param user the owner
     * @return each bundle's id and {@code pushed_by}
     */
    private static List<Map<String, Object>> bundlesOwnedBy(final User user) throws DotDataException {
        final List<Map<String, Object>> rows = new DotConnect()
                .setSQL("SELECT id, pushed_by FROM publishing_bundle WHERE owner = ?")
                .addParam(user.getUserId())
                .loadObjectResults();
        rows.forEach(row -> createdBundleIds.add(String.valueOf(row.get("id"))));
        return rows;
    }

    /**
     * The pusher stored on a bundle, read from the table.
     *
     * @param bundleId the bundle
     * @return the stored user id, or {@code null}
     */
    private static String storedPushedBy(final String bundleId) throws DotDataException {
        final Object pushedBy = new DotConnect()
                .setSQL("SELECT pushed_by FROM publishing_bundle WHERE id = ?")
                .addParam(bundleId)
                .loadObjectResults().get(0).get("pushed_by");
        return pushedBy == null ? null : pushedBy.toString();
    }

    /**
     * Records who pushed a bundle, as the push paths do.
     *
     * @param bundleId the bundle
     * @param userId   the pusher's id
     */
    private static void setPushedBy(final String bundleId, final String userId) throws DotDataException {
        final Bundle bundle = APILocator.getBundleAPI().getBundleById(bundleId);
        bundle.setPushedBy(userId);
        APILocator.getBundleAPI().updateBundle(bundle);
    }

    /**
     * Publishes a bundle holding one folder, so it has an archive on disk a retry can resend, and
     * leaves the publish queue empty.
     *
     * @param bundleId the bundle
     */
    private static void publishFolderBundle(final String bundleId) throws Exception {
        final var folder = new FolderDataGen().site(new SiteDataGen().nextPersisted()).nextPersisted();
        final PublishAuditHistory historyPojo = new PublishAuditHistory();
        historyPojo.setAssets(new HashMap<>(Map.of(folder.getInode(), PusheableAsset.FOLDER.getType())));
        final PublishAuditStatus auditStatus = new PublishAuditStatus(bundleId);
        auditStatus.setStatusPojo(historyPojo);
        PublishAuditAPI.getInstance().insertPublishAuditStatus(auditStatus);

        final PublishQueueElement queueElement = new PublishQueueElement();
        queueElement.setId(1);
        queueElement.setOperation(1);
        queueElement.setAsset(folder.getInode());
        queueElement.setEnteredDate(new Date());
        queueElement.setPublishDate(new Date());
        queueElement.setBundleId(bundleId);
        queueElement.setType(PusheableAsset.FOLDER.getType());

        final PushPublisherConfig publisherConfig = new PushPublisherConfig();
        publisherConfig.setId(bundleId);
        publisherConfig.setOperation(Operation.PUBLISH);
        publisherConfig.setLanguage(APILocator.getLanguageAPI().getDefaultLanguage().getId());
        publisherConfig.setAssets(Lists.newArrayList(queueElement));
        publisherConfig.setLuceneQueries(Lists.newArrayList());
        publisherConfig.setUser(APILocator.getUserAPI().getSystemUser());
        publisherConfig.setStartDate(new Date());
        publisherConfig.setPublishers(Lists.newArrayList(PushPublisher.class));

        // The dependency bundler needs a default filter.
        final String defaultFilterKey = "remote-publish-ajax-default-" + System.nanoTime() + ".yml";
        APILocator.getPublisherAPI().addFilterDescriptor(new FilterDescriptor(defaultFilterKey, defaultFilterKey,
                ImmutableMap.of("dependencies", true, "relationships", true), true, "DOTCMS_BACK_END_USER"));

        APILocator.getPublisherAPI().publish(publisherConfig);
        PublisherAPI.getInstance().deleteElementsFromPublishQueueTable(bundleId);
    }
}
