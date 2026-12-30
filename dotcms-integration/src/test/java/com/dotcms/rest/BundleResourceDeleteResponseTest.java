package com.dotcms.rest;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;

import com.dotcms.api.system.event.SystemEventType;
import com.dotcms.concurrent.DotConcurrentFactory;
import com.dotcms.concurrent.DotConcurrentFactory.SubmitterConfigBuilder;
import com.dotcms.datagen.TestUserUtils;
import com.dotcms.datagen.UserDataGen;
import com.dotcms.mock.request.MockAttributeRequest;
import com.dotcms.mock.request.MockHeaderRequest;
import com.dotcms.mock.request.MockHttpRequestIntegrationTest;
import com.dotcms.mock.request.MockSessionRequest;
import com.dotcms.publisher.bundle.bean.Bundle;
import com.dotcms.publisher.business.PublishAuditStatus;
import com.dotcms.publisher.business.PublishAuditHistory;
import com.dotcms.test.util.ApiTokenTestUtils;
import com.dotcms.util.IntegrationTestInitService;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.util.UUIDGenerator;
import com.liferay.portal.model.User;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.stream.Collectors;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.ws.rs.core.Response;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.ClassRule;
import org.junit.Test;

/**
 * Tests the synchronous response of {@link BundleResource#deleteBundlesByIdentifiers}, whose
 * actual delete is submitted to a background thread pool.
 */
public class BundleResourceDeleteResponseTest {

    @ClassRule
    public static final ApiTokenTestUtils TOKEN_UTILS = new ApiTokenTestUtils();

    private static final List<String> createdBundleIds = new ArrayList<>();

    @BeforeClass
    public static void prepare() throws Exception {
        IntegrationTestInitService.getInstance().init();
    }

    @AfterClass
    public static void cleanup() throws Exception {
        restoreBundlePool();
        for (final String bundleId : createdBundleIds) {
            try {
                APILocator.getBundleAPI().deleteBundleAndDependencies(bundleId, APILocator.systemUser());
            } catch (Exception e) {
                // already removed by the delete under test
            }
        }
        createdBundleIds.clear();
    }

    /**
     * Method to Test: {@link BundleResource#deleteBundlesByIdentifiers(HttpServletRequest, HttpServletResponse, DeleteBundlesByIdentifierForm)}
     * Given: several existing bundles and one identifier that never existed
     * When:  they are deleted in one request
     * Should: report the existing bundles as being removed and only the unknown identifier as
     *         not existing, even when the delete has already finished by the time the response
     *         is built. The bundle pool is reduced to one busy thread with a caller-runs policy,
     *         so the delete runs on the request thread before the endpoint returns.
     */
    @Test
    public void test_deleteBundlesByIdentifiers_responseReflectsStateBeforeDelete() throws Exception {
        final List<String> existingIds = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            existingIds.add(insertBundle());
        }
        final String unknownId = UUIDGenerator.generateUuid();
        final List<String> identifiers = new ArrayList<>(existingIds);
        identifiers.add(unknownId);

        final CountDownLatch release = new CountDownLatch(1);
        final Response response;
        try {
            occupyBundlePool(release);
            response = new BundleResource().deleteBundlesByIdentifiers(
                    getAdminRequest(), mock(HttpServletResponse.class),
                    new DeleteBundlesByIdentifierForm.Builder().identifiers(identifiers).build());
        } finally {
            release.countDown();
        }

        for (final String id : existingIds) {
            assertNull("the delete should have run before the response was returned: " + id,
                    APILocator.getBundleAPI().getBundleById(id));
        }
        assertEquals(200, response.getStatus());
        final String message = ((ResponseEntityView<?>) response.getEntity()).getEntity().toString();
        assertTrue(message, message.startsWith("Removing the follow bundles in a separated process, "
                + "the result of the operation will be notified: " + String.join(", ", existingIds)));
        assertTrue(message, message.endsWith(
                "The following bundles were not deleted because they don't exist: " + unknownId));
    }

    /**
     * Method to Test: {@link BundleResource#deleteBundlesByIdentifiers(HttpServletRequest, HttpServletResponse, DeleteBundlesByIdentifierForm)},
     *                 the Publishing Queue's bulk Delete
     * Given: a selection that mixes a New bundle, never sent and with no audit row, and a bundle
     *        that failed to publish
     * When:  both are deleted in one request
     * Should: remove both, and the failed bundle's audit row with it.
     */
    @Test
    public void test_deleteBundlesByIdentifiers_mixedSelection_removesNewAndSentBundles() throws Exception {
        final String newBundleId = insertBundle(APILocator.systemUser(), null);
        final String failedBundleId = insertBundle(APILocator.systemUser(), new Date());
        final PublishAuditStatus audit = new PublishAuditStatus(failedBundleId);
        audit.setStatusPojo(new PublishAuditHistory());
        APILocator.getPublishAuditAPI().insertPublishAuditStatus(audit);
        APILocator.getPublishAuditAPI().updatePublishAuditStatus(failedBundleId,
                PublishAuditStatus.Status.FAILED_TO_PUBLISH, new PublishAuditHistory());

        final CountDownLatch release = new CountDownLatch(1);
        final Response response;
        try {
            occupyBundlePool(release);
            response = new BundleResource().deleteBundlesByIdentifiers(
                    getAdminRequest(), mock(HttpServletResponse.class),
                    new DeleteBundlesByIdentifierForm.Builder()
                            .identifiers(List.of(newBundleId, failedBundleId)).build());
        } finally {
            release.countDown();
        }

        assertEquals(200, response.getStatus());
        assertNull("the New bundle", APILocator.getBundleAPI().getBundleById(newBundleId));
        assertNull("the failed bundle", APILocator.getBundleAPI().getBundleById(failedBundleId));
        assertNull("the failed bundle's audit row",
                APILocator.getPublishAuditAPI().getPublishAuditStatus(failedBundleId));
    }

    /**
     * Method to Test: {@link BundleResource#deleteBundlesByIdentifiers(HttpServletRequest, HttpServletResponse, DeleteBundlesByIdentifierForm)}
     * Given: a back-end user who is not an admin, one bundle they own and one owned by someone else
     * When:  both are deleted in one request
     * Should: delete only their own bundle, and list the other one in the response as not deleted
     *         because they do not own it
     */
    @Test
    public void test_deleteBundlesByIdentifiers_nonOwner_listsBundlesNotOwned() throws Exception {
        final User owner = new UserDataGen().roles(TestUserUtils.getBackendRole()).nextPersisted();
        final String ownBundleId = insertBundle(owner);
        final String otherBundleId = insertBundle(APILocator.systemUser());

        final CountDownLatch release = new CountDownLatch(1);
        final Response response;
        try {
            occupyBundlePool(release);
            response = new BundleResource().deleteBundlesByIdentifiers(
                    getRequest(TOKEN_UTILS.bearerHeader(owner)), mock(HttpServletResponse.class),
                    new DeleteBundlesByIdentifierForm.Builder()
                            .identifiers(List.of(ownBundleId, otherBundleId)).build());
        } finally {
            release.countDown();
        }

        assertNull("the caller's own bundle should be deleted",
                APILocator.getBundleAPI().getBundleById(ownBundleId));
        assertNotNull("a bundle the caller does not own must be kept",
                APILocator.getBundleAPI().getBundleById(otherBundleId));
        assertEquals(200, response.getStatus());
        final String message = ((ResponseEntityView<?>) response.getEntity()).getEntity().toString();
        assertTrue(message, message.startsWith("Removing the follow bundles in a separated process, "
                + "the result of the operation will be notified: " + ownBundleId + ", "));
        assertTrue(message, message.endsWith(
                "The following bundles were not deleted because you do not own them: " + otherBundleId));
    }

    /**
     * Method to Test: {@link BundleResource#deleteBundlesByIdentifiers(HttpServletRequest, HttpServletResponse, DeleteBundlesByIdentifierForm)}
     * Given: a back-end user who is not an admin, one bundle they own and one owned by someone else
     * When:  both are deleted in one request
     * Should: notify the user, as before, that one bundle was deleted and one failed, since the
     *         UI only shows that notification
     */
    @Test
    public void test_deleteBundlesByIdentifiers_nonOwner_notifiesBundleNotDeletedAsFailed() throws Exception {
        final User owner = new UserDataGen().roles(TestUserUtils.getBackendRole()).nextPersisted();
        final String ownBundleId = insertBundle(owner);
        final String otherBundleId = insertBundle(APILocator.systemUser());
        final long since = System.currentTimeMillis();

        deleteWithBusyPool(owner, List.of(ownBundleId, otherBundleId));

        assertEquals(List.of("1 Bundles successfully deleted, Deletion failed for 1 Bundle(s)"),
                deleteBundleMessagesFor(owner, since));
    }

    /**
     * Method to Test: {@link BundleResource#deleteBundlesByIdentifiers(HttpServletRequest, HttpServletResponse, DeleteBundlesByIdentifierForm)}
     * Given: a back-end user who is not an admin and a bundle owned by someone else
     * When:  only that bundle is deleted
     * Should: still notify the user that the delete failed for it
     */
    @Test
    public void test_deleteBundlesByIdentifiers_nonOwnerOfEveryBundle_stillNotifies() throws Exception {
        final User owner = new UserDataGen().roles(TestUserUtils.getBackendRole()).nextPersisted();
        final String otherBundleId = insertBundle(APILocator.systemUser());
        final long since = System.currentTimeMillis();

        deleteWithBusyPool(owner, List.of(otherBundleId));

        assertNotNull("a bundle the caller does not own must be kept",
                APILocator.getBundleAPI().getBundleById(otherBundleId));
        assertEquals(List.of("0 Bundles successfully deleted, Deletion failed for 1 Bundle(s)"),
                deleteBundleMessagesFor(owner, since));
    }

    /**
     * Deletes the given bundles as the given user while the bundle pool runs the delete on the
     * request thread, so it has finished when this returns.
     */
    private static Response deleteWithBusyPool(final User user, final List<String> bundleIds) throws Exception {
        final CountDownLatch release = new CountDownLatch(1);
        try {
            occupyBundlePool(release);
            return new BundleResource().deleteBundlesByIdentifiers(
                    getRequest(TOKEN_UTILS.bearerHeader(user)), mock(HttpServletResponse.class),
                    new DeleteBundlesByIdentifierForm.Builder().identifiers(bundleIds).build());
        } finally {
            release.countDown();
        }
    }

    /**
     * The messages of the delete-bundle notifications sent to the given user since the given time.
     */
    private static List<String> deleteBundleMessagesFor(final User user, final long since) throws DotDataException {
        return APILocator.getSystemEventsAPI().getEventsSince(since).stream()
                .filter(event -> event.getEventType() == SystemEventType.DELETE_BUNDLE)
                .filter(event -> user.getUserId().equals(event.getPayload().getVisibilityValue()))
                .map(event -> String.valueOf(event.getPayload().getData()))
                .collect(Collectors.toList());
    }

    /**
     * Replaces the bundle pool with a single thread that has no queue and runs rejected tasks on
     * the caller's thread, then keeps that thread busy until {@code release} is counted down.
     */
    private static void occupyBundlePool(final CountDownLatch release) {
        final DotConcurrentFactory factory = DotConcurrentFactory.getInstance();
        factory.shutdown(BundleResource.BUNDLE_THREAD_POOL_SUBMITTER_NAME);
        factory.getSubmitter(BundleResource.BUNDLE_THREAD_POOL_SUBMITTER_NAME,
                new SubmitterConfigBuilder().poolSize(1).maxPoolSize(1).queueCapacity(0).build())
                .execute(() -> {
                    try {
                        release.await();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                });
    }

    /**
     * Drops the pool and the creator registered by {@link #occupyBundlePool(CountDownLatch)} so
     * that other tests in the same JVM get the default bundle pool again. The factory has no API
     * to unregister a creator.
     */
    private static void restoreBundlePool() throws Exception {
        final DotConcurrentFactory factory = DotConcurrentFactory.getInstance();
        factory.shutdown(BundleResource.BUNDLE_THREAD_POOL_SUBMITTER_NAME);
        final Field creators = DotConcurrentFactory.class.getDeclaredField("submitterConfigCreatorMap");
        creators.setAccessible(true);
        ((Map<?, ?>) creators.get(factory)).remove(BundleResource.BUNDLE_THREAD_POOL_SUBMITTER_NAME);
    }

    private static HttpServletRequest getAdminRequest() {
        return getRequest(TOKEN_UTILS.adminBearerHeader());
    }

    /**
     * Builds a request authenticated with the given {@code Authorization} header value.
     */
    private static HttpServletRequest getRequest(final String authorizationHeader) {
        final MockHeaderRequest request = new MockHeaderRequest(
                new MockSessionRequest(
                        new MockAttributeRequest(new MockHttpRequestIntegrationTest("localhost", "/").request())
                                .request())
                        .request());
        request.setHeader("Authorization", authorizationHeader);
        return request;
    }

    private static String insertBundle() throws DotDataException {
        return insertBundle(APILocator.systemUser());
    }

    /**
     * Saves a sent bundle owned by the given {@link User} and adds it to the cleanup list.
     */
    private static String insertBundle(final User owner) throws DotDataException {
        return insertBundle(owner, new Date());
    }

    /**
     * Saves a bundle owned by the given {@link User} and adds it to the cleanup list.
     *
     * @param publishDate when it was sent, or {@code null} for a New bundle that never was
     * @return its id
     */
    private static String insertBundle(final User owner, final Date publishDate) throws DotDataException {
        final Bundle bundle = new Bundle();
        bundle.setId(UUIDGenerator.generateUuid());
        bundle.setName("deleteResponseTestBundle" + System.currentTimeMillis());
        bundle.setForcePush(false);
        bundle.setOwner(owner.getUserId());
        bundle.setPublishDate(publishDate);
        APILocator.getBundleAPI().saveBundle(bundle);
        createdBundleIds.add(bundle.getId());
        return bundle.getId();
    }
}
