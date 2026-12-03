package com.dotcms.publisher.business;

import static com.dotcms.util.CollectionsUtils.list;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.dotcms.contenttype.model.type.ContentType;
import com.dotcms.datagen.BundleDataGen;
import com.dotcms.datagen.ContentTypeDataGen;
import com.dotcms.datagen.ContentletDataGen;
import com.dotcms.datagen.SiteDataGen;
import com.dotcms.datagen.StaticPublishingEndPointDataGen;
import com.dotcms.datagen.TestUserUtils;
import com.dotcms.publisher.bundle.bean.Bundle;
import com.dotcms.publisher.business.PublishAuditStatus.Status;
import com.dotcms.publisher.endpoint.bean.PublishingEndPoint;
import com.dotcms.publisher.environment.bean.Environment;
import com.dotcms.publisher.environment.business.EnvironmentAPI;
import com.dotcms.enterprise.publishing.staticpublishing.AWSS3Publisher;
import com.dotcms.enterprise.publishing.staticpublishing.StaticPublisher;
import com.dotcms.publisher.pusher.PushPublisher;
import com.dotcms.publisher.pusher.PushPublishClientFactory;
import com.dotcms.publisher.pusher.PushPublisherConfig;
import com.dotcms.publishing.PublisherConfig.DeliveryStrategy;
import com.dotcms.util.IntegrationTestInitService;
import com.dotmarketing.beans.Host;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.cms.factories.PublicEncryptionFactory;
import com.dotmarketing.common.db.DotConnect;
import com.dotmarketing.db.DbConnectionFactory;
import com.dotmarketing.db.HibernateUtil;
import com.dotcms.publisher.assets.bean.PushedAsset;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.portlets.languagesmanager.business.UniqueLanguageDataGen;
import com.dotmarketing.portlets.languagesmanager.model.Language;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.UtilMethods;
import com.liferay.portal.model.User;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import javax.ws.rs.client.Client;
import org.glassfish.jersey.client.ClientProperties;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.BeforeClass;
import org.junit.Test;
import org.mockito.AdditionalAnswers;
import org.mockito.Mockito;
import org.quartz.JobDataMap;
import org.quartz.JobExecutionContext;

/**
 * Integration tests for {@link PublisherQueueJob}.
 */
public class PublisherQueueJobTest {

    @BeforeClass
    public static void prepare() throws Exception {
        IntegrationTestInitService.getInstance().init();
    }

    private boolean isBundleQueued(final String bundleId) throws DotPublisherException {
        return PublisherAPI.getInstance().getQueueBundleIdsToProcess().stream()
                .anyMatch(b -> bundleId.equals(b.get("bundle_id").toString()));
    }

    private Status statusOf(final String bundleId) throws DotPublisherException {
        return APILocator.getPublishAuditAPI().getPublishAuditStatus(bundleId).getStatus();
    }

    /**
     * Method to test: {@link PublisherQueueJob} audit-status update (its private
     * {@code updateAuditStatus(List)} method, invoked here via reflection).
     * <p>
     * Given scenario: A bundle stuck in {@link Status#FAILED_TO_SEND_TO_ALL_GROUPS} whose number of
     * re-publish tries already exceeds {@link PublisherQueueJob#MAX_NUM_TRIES} + 1. This simulates a
     * receiver endpoint that was unreachable (e.g. {@code UnknownHostException}) on every retry, so
     * the bundle could never be confirmed as published.
     * <p>
     * Expected result: The bundle is moved to the terminal {@link Status#FAILED_TO_PUBLISH} status
     * and removed from the {@code publishing_queue}, so it can no longer be retried indefinitely.
     */
    @Test
    public void test_updateAuditStatus_finalizesBundle_whenMaxTriesExceeded() throws Exception {
        final ContentType contentType = new ContentTypeDataGen().nextPersisted();
        final Contentlet contentlet = new ContentletDataGen(contentType).nextPersisted();

        final PushPublisherConfig config = new PushPublisherConfig();
        final Bundle bundle = new BundleDataGen()
                .pushPublisherConfig(config)
                .setSavePublishQueueElements(true)
                .addAssets(list(contentlet))
                .nextPersisted();

        // Put the bundle assets into the publishing queue. This schedules a new push, which starts
        // the attempts from zero, so it comes before the audit is seeded.
        PublisherAPI.getInstance().publishBundleAssets(bundle.getId(), new Date());

        // Simulate a bundle that has already been retried more than MAX_NUM_TRIES + 1 times against
        // an unreachable endpoint, leaving it stuck in FAILED_TO_SEND_TO_ALL_GROUPS.
        final PublishAuditHistory history = new PublishAuditHistory();
        history.setNumTries(PublisherQueueJob.MAX_NUM_TRIES + 2);

        final PublishAuditStatus auditStatus = new PublishAuditStatus(bundle.getId());
        auditStatus.setStatusPojo(history);
        auditStatus.setStatus(Status.FAILED_TO_SEND_TO_ALL_GROUPS);
        // insertPublishAuditStatus is a no-op when the bundle already has an audit record (e.g.
        // left over from a previous test run with the same name). Explicitly update afterwards so
        // the desired status/numTries are always in place regardless of prior state.
        APILocator.getPublishAuditAPI().insertPublishAuditStatus(auditStatus);
        APILocator.getPublishAuditAPI().updatePublishAuditStatus(
                bundle.getId(), Status.FAILED_TO_SEND_TO_ALL_GROUPS, history);

        // Sanity check: while in FAILED_TO_SEND_TO_ALL_GROUPS the bundle is still picked up for processing.
        assertTrue("Bundle should initially be in the publishing queue", isBundleQueued(bundle.getId()));

        // Drive the audit-status pass directly. With numTries beyond MAX_NUM_TRIES + 1 it must take
        // the terminal branch without contacting any remote endpoint.
        invokeUpdateAuditStatus();

        // The bundle must now be in a terminal failed state...
        assertEquals("Bundle should reach the terminal FAILED_TO_PUBLISH status",
                Status.FAILED_TO_PUBLISH, statusOf(bundle.getId()));

        // ...and must no longer be retried (removed from the publishing queue).
        assertFalse("Bundle should have been removed from the publishing queue",
                isBundleQueued(bundle.getId()));
    }

    /**
     * Method to test: the full {@link PublisherQueueJob} retry lifecycle for a push that fails
     * because the receiver endpoint is unreachable.
     * <p>
     * Given scenario: A real bundle is pushed (via {@link TestPushPublisher} in its opt-in
     * unreachable-endpoint failure mode) to an endpoint that cannot be reached. The send fails and
     * the bundle lands in {@link Status#FAILED_TO_SEND_TO_ALL_GROUPS}. The audit/retry pass then
     * polls that same unreachable endpoint on every cycle — the call that, before the fix, threw an
     * unhandled {@code ProcessingException} and aborted the whole job.
     * <p>
     * Expected result: Each retry is counted instead of aborting the job, and once the attempts are
     * exhausted the bundle reaches the terminal {@link Status#FAILED_TO_PUBLISH} status and is
     * removed from the {@code publishing_queue} — it no longer loops forever.
     */
    @Test
    public void test_unreachableEndpoint_bundleReachesTerminalState_endToEnd() throws Exception {
        // createEnvironment saves permissions — system user's role is locked, use admin instead.
        final User user = APILocator.getUserAPI().loadByUserByEmail(
                "admin@dotcms.com", APILocator.getUserAPI().getSystemUser(), false);

        final Host host = new SiteDataGen().nextPersisted();
        final Language language = new UniqueLanguageDataGen().nextPersisted();
        final ContentType contentType = new ContentTypeDataGen().host(host).nextPersisted();
        final Contentlet contentlet = new ContentletDataGen(contentType.id())
                .languageId(language.getId()).host(host).nextPersisted();

        final Environment environment = PublisherTestUtil.createEnvironment(user);
        // createEndpoint points at 127.0.0.1:999 — effectively unreachable.
        final PublishingEndPoint endpoint = PublisherTestUtil.createEndpoint(environment);
        final Bundle bundle = PublisherTestUtil.createBundle("bundle-" + System.nanoTime(), user, environment);

        try {
            // Enqueue the asset so the bundle is in publishing_queue with a due publish date.
            PublisherAPI.getInstance().addContentsToPublish(
                    list(contentlet.getIdentifier()), bundle.getId(), new Date(), user);

            // Each send attempt fails because the endpoint is unreachable (simulated by
            // TestPushPublisher). PushPublisher advances numTries on every attempt, exactly as the
            // real send/retry loop does. Push MAX_NUM_TRIES times to exhaust the retry budget.
            final List<PublishQueueElement> assets = PublisherTestUtil.getAssets(bundle, contentlet);
            Config.setProperty(TestPushPublisher.SIMULATE_UNREACHABLE_ENDPOINT, true);
            try {
                for (int i = 0; i < PublisherQueueJob.MAX_NUM_TRIES; i++) {
                    PublisherTestUtil.push(assets, bundle, user);
                }
            } finally {
                Config.setProperty(TestPushPublisher.SIMULATE_UNREACHABLE_ENDPOINT, false);
            }

            // After exhausting the retries the bundle failed to all groups and is still queued.
            assertEquals("Repeated pushes to an unreachable endpoint should fail to all groups",
                    Status.FAILED_TO_SEND_TO_ALL_GROUPS, statusOf(bundle.getId()));
            assertTrue("Bundle should still be in the publishing queue before the audit pass",
                    isBundleQueued(bundle.getId()));

            // One audit pass: polling the unreachable endpoint throws (now handled per-bundle instead
            // of aborting the job), and since the retries are exhausted the bundle is finalized.
            invokeUpdateAuditStatus();

            assertEquals("Bundle should reach the terminal FAILED_TO_PUBLISH status",
                    Status.FAILED_TO_PUBLISH, statusOf(bundle.getId()));
            assertFalse("Bundle should have been removed from the publishing queue",
                    isBundleQueued(bundle.getId()));
        } finally {
            PublisherTestUtil.cleanBundleEndpointEnv(bundle, endpoint, environment);
        }
    }

    /**
     * Method to test: {@link PublisherQueueJob} audit-status pass for a bundle whose receiver refused
     * the push token (issue #35764).
     * <p>
     * Given scenario: the state a 401 on send leaves behind. {@code PushPublisher} marked the endpoint
     * {@link Status#INVALID_TOKEN}, set the bundle to {@link Status#FAILED_TO_SEND_TO_ALL_GROUPS} after
     * one attempt, and removed it from the {@code publishing_queue}, so it is never sent again. The
     * receiver also answers 401 to the audit poll, so every poll fails.
     * <p>
     * Expected result: after {@link PublisherQueueJob#MAX_NUM_TRIES} audit passes the bundle reaches
     * the terminal {@link Status#FAILED_TO_PUBLISH} status. Before the fix each failed poll was only
     * logged: nothing counted it, the bundle kept its one attempt, and it stayed pending forever.
     */
    @Test
    public void test_refusedTokenOnPoll_bundleReachesFailedToPublish() throws Exception {
        try (AuditStub stub = AuditStub.unauthorized()) {
            final User user = TestUserUtils.getAdminUser();
            final Environment environment = PublisherTestUtil.createEnvironment(user, true);
            final PublishingEndPoint http = PublisherTestUtil.createEndpoint(environment);
            http.setPort(String.valueOf(stub.port()));
            APILocator.getPublisherEndPointAPI().updateEndPoint(http);
            final Bundle bundle = PublisherTestUtil.createBundle("bundle-" + System.nanoTime(), user, environment);
            try {
                seedAudit(bundle, environment, Map.of(http.getId(), Status.INVALID_TOKEN));
                APILocator.getPublishAuditAPI().updatePublishAuditStatus(bundle.getId(),
                        Status.FAILED_TO_SEND_TO_ALL_GROUPS,
                        APILocator.getPublishAuditAPI().getPublishAuditStatus(bundle.getId()).getStatusPojo());
                assertFalse("A refused push is no longer queued", isBundleQueued(bundle.getId()));

                for (int pass = 0; pass < PublisherQueueJob.MAX_NUM_TRIES; pass++) {
                    invokeUpdateAuditStatus();
                }

                assertEquals("A bundle whose every poll fails must end as FAILED_TO_PUBLISH",
                        Status.FAILED_TO_PUBLISH, statusOf(bundle.getId()));
            } finally {
                cleanUpAudit(bundle);
                PublisherTestUtil.cleanBundleEndpointEnv(bundle, http, environment);
            }
        }
    }

    /**
     * Method to test: {@link PublisherQueueJob} audit-status pass for a refused bundle that was
     * scheduled again for later (issue #35764).
     * <p>
     * Given scenario: a receiver refused the bundle's token, so its audit still says
     * {@link Status#INVALID_TOKEN} after one attempt. The owner then added assets back and pushed it
     * again for tomorrow: its queue rows exist but are not due yet, so they are not in the list of
     * bundles to process. Every poll of the receiver fails.
     * <p>
     * Expected result: the bundle is not given up and its scheduled rows are kept. Before the fix
     * the failed polls were counted because the bundle was missing from the due list, and
     * finalizing it deleted the scheduled push.
     */
    @Test
    public void test_refusedBundleScheduledAgain_keepsItsScheduledRows() throws Exception {
        try (AuditStub stub = AuditStub.unauthorized()) {
            final User user = TestUserUtils.getAdminUser();
            final Contentlet contentlet = new ContentletDataGen(new ContentTypeDataGen().nextPersisted())
                    .nextPersisted();
            final Environment environment = PublisherTestUtil.createEnvironment(user, true);
            final PublishingEndPoint http = PublisherTestUtil.createEndpoint(environment);
            http.setPort(String.valueOf(stub.port()));
            APILocator.getPublisherEndPointAPI().updateEndPoint(http);
            final Bundle bundle = PublisherTestUtil.createBundle("bundle-" + System.nanoTime(), user, environment);
            try {
                seedAudit(bundle, environment, Map.of(http.getId(), Status.INVALID_TOKEN));
                APILocator.getPublishAuditAPI().updatePublishAuditStatus(bundle.getId(),
                        Status.FAILED_TO_SEND_TO_ALL_GROUPS,
                        APILocator.getPublishAuditAPI().getPublishAuditStatus(bundle.getId()).getStatusPojo());
                final Date tomorrow = new Date(System.currentTimeMillis() + 24L * 60 * 60 * 1000);
                PublisherAPI.getInstance().addContentsToPublish(
                        list(contentlet.getIdentifier()), bundle.getId(), tomorrow, user);
                assertFalse("A push scheduled for tomorrow is not due yet", isBundleQueued(bundle.getId()));

                for (int pass = 0; pass < PublisherQueueJob.MAX_NUM_TRIES; pass++) {
                    invokeUpdateAuditStatus(PublisherAPI.getInstance().getQueueBundleIdsToProcess());
                }

                assertEquals("A refused bundle scheduled again must not be given up",
                        Status.FAILED_TO_SEND_TO_ALL_GROUPS, statusOf(bundle.getId()));
                assertFalse("The scheduled push must be kept",
                        PublisherAPI.getInstance().getQueueElementsByBundleId(bundle.getId()).isEmpty());
            } finally {
                PublisherAPI.getInstance().deleteElementsFromPublishQueueTable(bundle.getId());
                cleanUpAudit(bundle);
                PublisherTestUtil.cleanBundleEndpointEnv(bundle, http, environment);
            }
        }
    }

    /**
     * Method to test: {@link PublisherQueueJob} audit-status pass for a refused bundle that was
     * scheduled again for later, when its endpoint has no usable key.
     * <p>
     * Given scenario: as in {@link #test_refusedBundleScheduledAgain_keepsItsScheduledRows()}, but the
     * endpoint's stored key is only spaces, so the poll is skipped instead of failing.
     * <p>
     * Expected result: the bundle is not given up and its scheduled rows are kept. Before the fix the
     * skipped poll went on to the status update, which counted an attempt on every pass because no
     * bundle was due, and finalizing the bundle deleted the scheduled push.
     */
    @Test
    public void test_refusedBundleScheduledAgain_endpointWithoutUsableKey_keepsItsScheduledRows() throws Exception {
        try (AuditStub stub = AuditStub.unauthorized()) {
            final User user = TestUserUtils.getAdminUser();
            final Contentlet contentlet = new ContentletDataGen(new ContentTypeDataGen().nextPersisted())
                    .nextPersisted();
            final Environment environment = PublisherTestUtil.createEnvironment(user, true);
            final PublishingEndPoint keyless = PublisherTestUtil.createEndpoint(environment);
            keyless.setPort(String.valueOf(stub.port()));
            keyless.setAuthKey(new StringBuilder(PublicEncryptionFactory.encryptString("   ")));
            APILocator.getPublisherEndPointAPI().updateEndPoint(keyless);
            final Bundle bundle = PublisherTestUtil.createBundle("bundle-" + System.nanoTime(), user, environment);
            try {
                seedAudit(bundle, environment, Map.of(keyless.getId(), Status.INVALID_TOKEN));
                APILocator.getPublishAuditAPI().updatePublishAuditStatus(bundle.getId(),
                        Status.FAILED_TO_SEND_TO_ALL_GROUPS,
                        APILocator.getPublishAuditAPI().getPublishAuditStatus(bundle.getId()).getStatusPojo());
                final Date tomorrow = new Date(System.currentTimeMillis() + 24L * 60 * 60 * 1000);
                PublisherAPI.getInstance().addContentsToPublish(
                        list(contentlet.getIdentifier()), bundle.getId(), tomorrow, user);
                assertFalse("A push scheduled for tomorrow is not due yet", isBundleQueued(bundle.getId()));

                for (int pass = 0; pass < PublisherQueueJob.MAX_NUM_TRIES; pass++) {
                    invokeUpdateAuditStatus(PublisherAPI.getInstance().getQueueBundleIdsToProcess());
                }

                assertEquals("A refused bundle scheduled again must not be given up",
                        Status.FAILED_TO_SEND_TO_ALL_GROUPS, statusOf(bundle.getId()));
                assertFalse("The scheduled push must be kept",
                        PublisherAPI.getInstance().getQueueElementsByBundleId(bundle.getId()).isEmpty());
                assertEquals("An endpoint with no usable key must not be asked", 0, stub.requests());
            } finally {
                PublisherAPI.getInstance().deleteElementsFromPublishQueueTable(bundle.getId());
                cleanUpAudit(bundle);
                PublisherTestUtil.cleanBundleEndpointEnv(bundle, keyless, environment);
            }
        }
    }

    /**
     * Method to test: {@link PublisherQueueJob} audit-status pass for a refused bundle that was
     * retried while another receiver was still installing it.
     * <p>
     * Given scenario: one endpoint has no usable key and refused the bundle; the other accepted it.
     * The owner retried the bundle, so its queue rows are due now, but the retry found the other
     * receiver still installing and left the bundle in {@link Status#WAITING_FOR_PUBLISHING}, which
     * the list of bundles to process leaves out. That receiver has now installed it.
     * <p>
     * Expected result: the pass aggregates the answers, the bundle leaves
     * {@link Status#WAITING_FOR_PUBLISHING} and is due again. Before the fix the pass took the bundle
     * for one scheduled later, kept its status, and the retry was never sent.
     */
    @Test
    public void test_refusedBundleRetriedWhilePeerInstalled_isDueAgain() throws Exception {
        final PublishAuditHistory remote = new PublishAuditHistory();
        remote.addOrUpdateEndpoint("127.0.0.1", "127.0.0.1", endpointDetail(Status.SUCCESS, "installed"));

        try (AuditStub healthyStub = new AuditStub(list(remote.getSerialized()));
                AuditStub refusingStub = AuditStub.unauthorized()) {
            final User user = TestUserUtils.getAdminUser();
            final Contentlet contentlet = new ContentletDataGen(new ContentTypeDataGen().nextPersisted())
                    .nextPersisted();
            final Environment environment = PublisherTestUtil.createEnvironment(user, true);
            final PublishingEndPoint healthy = PublisherTestUtil.createEndpoint(environment);
            healthy.setPort(String.valueOf(healthyStub.port()));
            APILocator.getPublisherEndPointAPI().updateEndPoint(healthy);
            final PublishingEndPoint keyless = PublisherTestUtil.createEndpoint(environment);
            keyless.setPort(String.valueOf(refusingStub.port()));
            keyless.setAuthKey(new StringBuilder(PublicEncryptionFactory.encryptString("   ")));
            APILocator.getPublisherEndPointAPI().updateEndPoint(keyless);
            final Bundle bundle = PublisherTestUtil.createBundle("bundle-" + System.nanoTime(), user, environment);
            try {
                seedAudit(bundle, environment, Map.of(
                        healthy.getId(), Status.PUBLISHING_BUNDLE,
                        keyless.getId(), Status.INVALID_TOKEN));
                APILocator.getPublishAuditAPI().updatePublishAuditStatus(bundle.getId(),
                        Status.WAITING_FOR_PUBLISHING,
                        APILocator.getPublishAuditAPI().getPublishAuditStatus(bundle.getId()).getStatusPojo());
                PublisherAPI.getInstance().addContentsToPublish(
                        list(contentlet.getIdentifier()), bundle.getId(), new Date(), user);
                assertFalse("A bundle waiting for publishing is not in the list to process",
                        isBundleQueued(bundle.getId()));

                invokeUpdateAuditStatus(PublisherAPI.getInstance().getQueueBundleIdsToProcess());

                assertEquals("The retry must be aggregated once the peer has installed it",
                        Status.FAILED_TO_SEND_TO_SOME_GROUPS, statusOf(bundle.getId()));
                assertTrue("The retry must be due again", isBundleQueued(bundle.getId()));
            } finally {
                PublisherAPI.getInstance().deleteElementsFromPublishQueueTable(bundle.getId());
                cleanUpAudit(bundle);
                APILocator.getPublisherEndPointAPI().deleteEndPointById(keyless.getId());
                PublisherTestUtil.cleanBundleEndpointEnv(bundle, healthy, environment);
            }
        }
    }

    /**
     * Method to test: {@link PublisherQueueJob} audit-status pass for a refused bundle whose endpoint
     * has no usable key, while other bundles are due.
     * <p>
     * Given scenario: a receiver refused the bundle and it was taken out of the queue, so nothing
     * sends it again. Its endpoint has no usable key, so the poll is skipped. On every pass some
     * unrelated bundle is due.
     * <p>
     * Expected result: each pass still counts an attempt, and after
     * {@link PublisherQueueJob#MAX_NUM_TRIES} passes the bundle is {@link Status#FAILED_TO_PUBLISH}.
     * Before the fix the attempt was only counted when no bundle at all was due, so on a busy queue
     * the bundle stayed pending.
     */
    @Test
    public void test_refusedDequeuedBundle_withOtherBundlesDue_reachesFailedToPublish() throws Exception {
        try (AuditStub stub = AuditStub.unauthorized()) {
            final User user = TestUserUtils.getAdminUser();
            final Environment environment = PublisherTestUtil.createEnvironment(user, true);
            final PublishingEndPoint keyless = PublisherTestUtil.createEndpoint(environment);
            keyless.setPort(String.valueOf(stub.port()));
            keyless.setAuthKey(new StringBuilder(PublicEncryptionFactory.encryptString("   ")));
            APILocator.getPublisherEndPointAPI().updateEndPoint(keyless);
            final Bundle bundle = PublisherTestUtil.createBundle("bundle-" + System.nanoTime(), user, environment);
            try {
                seedAudit(bundle, environment, Map.of(keyless.getId(), Status.INVALID_TOKEN));
                APILocator.getPublishAuditAPI().updatePublishAuditStatus(bundle.getId(),
                        Status.FAILED_TO_SEND_TO_ALL_GROUPS,
                        APILocator.getPublishAuditAPI().getPublishAuditStatus(bundle.getId()).getStatusPojo());
                final List<Map<String, Object>> otherBundleDue =
                        List.of(Map.of("bundle_id", "other-bundle-" + System.nanoTime()));

                for (int pass = 0; pass < PublisherQueueJob.MAX_NUM_TRIES; pass++) {
                    invokeUpdateAuditStatus(otherBundleDue);
                }

                assertEquals("A refused bundle nothing will send again must run out of attempts",
                        Status.FAILED_TO_PUBLISH, statusOf(bundle.getId()));
                assertEquals("An endpoint with no usable key must not be asked", 0, stub.requests());
            } finally {
                cleanUpAudit(bundle);
                PublisherTestUtil.cleanBundleEndpointEnv(bundle, keyless, environment);
            }
        }
    }

    /**
     * Method to test: {@link PublisherQueueJob} audit-status pass for a bundle in flight whose only
     * endpoint has no usable key, while other bundles are due.
     * <p>
     * Given scenario: the bundle was sent and is waiting for its receiver's answer, but it has no
     * queue rows left (for example a static endpoint of the same environment removed them when it
     * saved the bundle), so nothing sends it again. Its endpoint's key cannot be loaded, so the poll
     * records the endpoint as failed instead of asking it. On every pass some unrelated bundle is due.
     * <p>
     * Expected result: each pass counts an attempt, and after {@link PublisherQueueJob#MAX_NUM_TRIES}
     * passes the bundle is {@link Status#FAILED_TO_PUBLISH}. Before the fix the attempt was only
     * counted when no bundle at all was due, so on a busy queue the bundle stayed failed to all
     * groups, never retried and never finalized.
     */
    @Test
    public void test_inFlightDequeuedBundle_endpointWithoutUsableKey_withOtherBundlesDue_reachesFailedToPublish()
            throws Exception {
        try (AuditStub stub = AuditStub.unauthorized()) {
            final User user = TestUserUtils.getAdminUser();
            final Environment environment = PublisherTestUtil.createEnvironment(user, true);
            final PublishingEndPoint keyless = PublisherTestUtil.createEndpoint(environment);
            keyless.setPort(String.valueOf(stub.port()));
            keyless.setAuthKey(new StringBuilder(PublicEncryptionFactory.encryptString("   ")));
            APILocator.getPublisherEndPointAPI().updateEndPoint(keyless);
            final Bundle bundle = PublisherTestUtil.createBundle("bundle-" + System.nanoTime(), user, environment);
            try {
                seedAudit(bundle, environment, Map.of(keyless.getId(), Status.BUNDLE_SENT_SUCCESSFULLY));
                assertTrue("The bundle must have no queue rows",
                        PublisherAPI.getInstance().getQueueElementsByBundleId(bundle.getId()).isEmpty());
                final List<Map<String, Object>> otherBundleDue =
                        List.of(Map.of("bundle_id", "other-bundle-" + System.nanoTime()));

                for (int pass = 0; pass < PublisherQueueJob.MAX_NUM_TRIES; pass++) {
                    invokeUpdateAuditStatus(otherBundleDue);
                }

                final PublishAuditStatus audit = APILocator.getPublishAuditAPI()
                        .getPublishAuditStatus(bundle.getId());
                assertEquals("A bundle nothing will send again must run out of attempts on a busy queue"
                                + " (attempts: " + audit.getStatusPojo().getNumTries() + ")",
                        Status.FAILED_TO_PUBLISH, audit.getStatus());
                assertEquals("An endpoint with no usable key must not be asked", 0, stub.requests());
            } finally {
                cleanUpAudit(bundle);
                PublisherTestUtil.cleanBundleEndpointEnv(bundle, keyless, environment);
            }
        }
    }

    /**
     * Method to test: {@link PublisherQueueJob} audit-status pass for a bundle that is no longer in the
     * {@code publishing_queue} but whose receiver accepted it (issue #35764).
     * <p>
     * Given scenario: the bundle was sent successfully, so its endpoint is
     * {@link Status#BUNDLE_SENT_SUCCESSFULLY}, and nothing will send it again (a static endpoint of the
     * same environment, for example, removes the queue rows as soon as it saves). The receiver is
     * briefly unreachable, so every poll fails.
     * <p>
     * Expected result: the failed polls do not give the bundle up. Only a receiver that refused the
     * bundle makes waiting pointless; one that accepted it may still install it, so after
     * {@link PublisherQueueJob#MAX_NUM_TRIES} audit passes the bundle keeps its status.
     */
    @Test
    public void test_failedPollOfAcceptedDequeuedBundle_doesNotGiveItUp() throws Exception {
        final User user = TestUserUtils.getAdminUser();
        final Environment environment = PublisherTestUtil.createEnvironment(user, true);
        // createEndpoint points at 127.0.0.1:999, which refuses the connection.
        final PublishingEndPoint endpoint = PublisherTestUtil.createEndpoint(environment);
        final Bundle bundle = PublisherTestUtil.createBundle("bundle-" + System.nanoTime(), user, environment);
        try {
            seedAudit(bundle, environment, Map.of(endpoint.getId(), Status.BUNDLE_SENT_SUCCESSFULLY));
            assertFalse("The bundle is no longer queued", isBundleQueued(bundle.getId()));

            for (int pass = 0; pass < PublisherQueueJob.MAX_NUM_TRIES; pass++) {
                invokeUpdateAuditStatus();
            }

            assertEquals("Failed polls must not give up a bundle its receiver accepted",
                    Status.BUNDLE_SENT_SUCCESSFULLY, statusOf(bundle.getId()));
        } finally {
            cleanUpAudit(bundle);
            PublisherTestUtil.cleanBundleEndpointEnv(bundle, endpoint, environment);
        }
    }

    /**
     * Method to test: {@link PublisherQueueJob} audit-status pass for a bundle that is still in the
     * {@code publishing_queue} while its receiver cannot be polled (issue #35764).
     * <p>
     * Given scenario: one send to an unreachable endpoint failed, so the bundle is
     * {@link Status#FAILED_TO_SEND_TO_ALL_GROUPS} after one attempt and stays queued to be sent again.
     * Polling the same endpoint fails on every audit pass.
     * <p>
     * Expected result: the failed polls do not use up the bundle's attempts. Only its sends count, so
     * after {@link PublisherQueueJob#MAX_NUM_TRIES} audit passes the bundle is still queued and has not
     * been given up as {@link Status#FAILED_TO_PUBLISH}.
     */
    @Test
    public void test_failedPollOfQueuedBundle_doesNotUseUpItsAttempts() throws Exception {
        final User user = TestUserUtils.getAdminUser();
        final Contentlet contentlet = new ContentletDataGen(new ContentTypeDataGen().nextPersisted())
                .nextPersisted();
        final Environment environment = PublisherTestUtil.createEnvironment(user, true);
        // createEndpoint points at 127.0.0.1:999, which refuses the connection.
        final PublishingEndPoint endpoint = PublisherTestUtil.createEndpoint(environment);
        final Bundle bundle = PublisherTestUtil.createBundle("bundle-" + System.nanoTime(), user, environment);
        try {
            PublisherAPI.getInstance().addContentsToPublish(
                    list(contentlet.getIdentifier()), bundle.getId(), new Date(), user);
            seedAudit(bundle, environment, Map.of(endpoint.getId(), Status.FAILED_TO_SENT));
            APILocator.getPublishAuditAPI().updatePublishAuditStatus(bundle.getId(),
                    Status.FAILED_TO_SEND_TO_ALL_GROUPS,
                    APILocator.getPublishAuditAPI().getPublishAuditStatus(bundle.getId()).getStatusPojo());
            assertTrue("The bundle must be queued to be sent again", isBundleQueued(bundle.getId()));

            for (int pass = 0; pass < PublisherQueueJob.MAX_NUM_TRIES; pass++) {
                invokeUpdateAuditStatus(PublisherAPI.getInstance().getQueueBundleIdsToProcess());
            }

            assertEquals("Failed polls must not give up a bundle that is still being sent",
                    Status.FAILED_TO_SEND_TO_ALL_GROUPS, statusOf(bundle.getId()));
            assertTrue("The bundle must still be queued", isBundleQueued(bundle.getId()));
        } finally {
            PublisherAPI.getInstance().deleteElementsFromPublishQueueTable(bundle.getId());
            cleanUpAudit(bundle);
            PublisherTestUtil.cleanBundleEndpointEnv(bundle, endpoint, environment);
        }
    }

    /**
     * Method to test: {@link PublisherQueueJob} audit-status pass when no endpoint of the bundle can
     * be polled (issue #36343).
     * <p>
     * Given scenario: a bundle queued for an environment whose endpoint was deleted after the bundle
     * was enqueued, so the audit tracks an endpoint that no longer exists and the remote status
     * collection returns an empty tracking map without throwing.
     * <p>
     * Expected result: the bundle does not move to {@link Status#PUBLISHING_BUNDLE}, which would drop
     * it from the retry queue for good, and the pass counts one attempt so the bundle keeps moving
     * towards {@link PublisherQueueJob#MAX_NUM_TRIES}.
     */
    @Test
    public void test_emptyTrackingMap_deletedEndpoint_countsAnAttemptAndIsNotStalled() throws Exception {
        final User user = TestUserUtils.getAdminUser();
        final Environment environment = PublisherTestUtil.createEnvironment(user, true);
        final PublishingEndPoint endpoint = PublisherTestUtil.createEndpoint(environment);
        final Bundle bundle = PublisherTestUtil.createBundle("bundle-" + System.nanoTime(), user, environment);
        try {
            seedAudit(bundle, environment, Map.of(endpoint.getId(), Status.FAILED_TO_SENT));
            final PublishAuditHistory seeded = APILocator.getPublishAuditAPI()
                    .getPublishAuditStatus(bundle.getId()).getStatusPojo();
            APILocator.getPublishAuditAPI().updatePublishAuditStatus(bundle.getId(),
                    Status.FAILED_TO_SEND_TO_ALL_GROUPS, seeded);
            final int triesBefore = seeded.getNumTries();
            APILocator.getPublisherEndPointAPI().deleteEndPointById(endpoint.getId());

            invokeUpdateAuditStatus();

            assertFalse("A bundle with nothing to poll must not be parked as PUBLISHING_BUNDLE",
                    Status.PUBLISHING_BUNDLE == statusOf(bundle.getId()));
            assertEquals("The pass must count one attempt", triesBefore + 1,
                    APILocator.getPublishAuditAPI().getPublishAuditStatus(bundle.getId())
                            .getStatusPojo().getNumTries());
        } finally {
            cleanUpAudit(bundle);
            PublisherTestUtil.cleanBundleEndpointEnv(bundle, endpoint, environment);
        }
    }

    /**
     * Method to test: {@link PublisherQueueJob} audit-status pass when no endpoint of the bundle can
     * be polled (issue #36343).
     * <p>
     * Given scenario: same as above, with the bundle's assets still in the publishing queue, and the
     * audit pass run {@link PublisherQueueJob#MAX_NUM_TRIES} times.
     * <p>
     * Expected result: the bundle reaches the terminal {@link Status#FAILED_TO_PUBLISH} status and is
     * removed from the {@code publishing_queue}, so a deleted environment cannot stall it forever.
     */
    @Test
    public void test_emptyTrackingMap_deletedEndpoint_reachesFailedToPublish() throws Exception {
        final User user = TestUserUtils.getAdminUser();
        final Contentlet contentlet = new ContentletDataGen(new ContentTypeDataGen().nextPersisted())
                .nextPersisted();
        final Environment environment = PublisherTestUtil.createEnvironment(user, true);
        final PublishingEndPoint endpoint = PublisherTestUtil.createEndpoint(environment);
        final Bundle bundle = PublisherTestUtil.createBundle("bundle-" + System.nanoTime(), user, environment);
        try {
            PublisherAPI.getInstance().addContentsToPublish(
                    list(contentlet.getIdentifier()), bundle.getId(), new Date(), user);
            seedAudit(bundle, environment, Map.of(endpoint.getId(), Status.FAILED_TO_SENT));
            APILocator.getPublishAuditAPI().updatePublishAuditStatus(bundle.getId(),
                    Status.FAILED_TO_SEND_TO_ALL_GROUPS,
                    APILocator.getPublishAuditAPI().getPublishAuditStatus(bundle.getId()).getStatusPojo());
            APILocator.getPublisherEndPointAPI().deleteEndPointById(endpoint.getId());

            for (int pass = 0; pass < PublisherQueueJob.MAX_NUM_TRIES; pass++) {
                invokeUpdateAuditStatus(PublisherAPI.getInstance().getQueueBundleIdsToProcess());
            }

            assertEquals("A bundle with nothing to poll must end as FAILED_TO_PUBLISH",
                    Status.FAILED_TO_PUBLISH, statusOf(bundle.getId()));
            assertFalse("The bundle must be removed from the publishing queue", isBundleQueued(bundle.getId()));
        } finally {
            PublisherAPI.getInstance().deleteElementsFromPublishQueueTable(bundle.getId());
            cleanUpAudit(bundle);
            PublisherTestUtil.cleanBundleEndpointEnv(bundle, endpoint, environment);
        }
    }

    /**
     * Method to test: {@link PublisherQueueJob} audit-status pass when the only endpoint of the bundle
     * is a sending ("Receive from") endpoint (issue #36343).
     * <p>
     * Given scenario: the audit tracks an endpoint that still exists but is flagged as sending, which
     * the job never polls, so the tracking map is empty.
     * <p>
     * Expected result: the bundle is not parked as {@link Status#PUBLISHING_BUNDLE}, and the pass
     * counts one attempt.
     */
    @Test
    public void test_emptyTrackingMap_sendingEndpoint_countsAnAttemptAndIsNotStalled() throws Exception {
        final User user = TestUserUtils.getAdminUser();
        final Environment environment = PublisherTestUtil.createEnvironment(user, true);
        final PublishingEndPoint endpoint = PublisherTestUtil.createEndpoint(environment);
        final Bundle bundle = PublisherTestUtil.createBundle("bundle-" + System.nanoTime(), user, environment);
        try {
            endpoint.setSending(true);
            APILocator.getPublisherEndPointAPI().updateEndPoint(endpoint);
            seedAudit(bundle, environment, Map.of(endpoint.getId(), Status.FAILED_TO_SENT));
            final PublishAuditHistory seeded = APILocator.getPublishAuditAPI()
                    .getPublishAuditStatus(bundle.getId()).getStatusPojo();
            APILocator.getPublishAuditAPI().updatePublishAuditStatus(bundle.getId(),
                    Status.FAILED_TO_SEND_TO_ALL_GROUPS, seeded);
            final int triesBefore = seeded.getNumTries();

            invokeUpdateAuditStatus();

            assertFalse("A bundle with nothing to poll must not be parked as PUBLISHING_BUNDLE",
                    Status.PUBLISHING_BUNDLE == statusOf(bundle.getId()));
            assertEquals("The pass must count one attempt", triesBefore + 1,
                    APILocator.getPublishAuditAPI().getPublishAuditStatus(bundle.getId())
                            .getStatusPojo().getNumTries());
        } finally {
            cleanUpAudit(bundle);
            PublisherTestUtil.cleanBundleEndpointEnv(bundle, endpoint, environment);
        }
    }

    /**
     * Method to test: {@link PublisherQueueJob} audit-status pass over an audit created by a
     * receiving server (issue #36343 review).
     * <p>
     * Given scenario: a server that is importing a bundle keeps an audit whose environment and
     * endpoint keys are both the sender's address, and whose status is
     * {@link Status#RECEIVED_BUNDLE}. That audit is pending, but the address is not an endpoint of
     * this server, so the remote status collection returns an empty tracking map.
     * <p>
     * Expected result: the import is not treated as a failed push. It is not marked
     * {@link Status#FAILED_TO_PUBLISH} and no attempt is counted, however many passes run.
     */
    @Test
    public void test_emptyTrackingMap_receiverSideAudit_isLeftAlone() throws Exception {
        final Bundle bundle = new BundleDataGen().pushPublisherConfig(new PushPublisherConfig()).nextPersisted();
        try {
            final String senderAddress = "10.9.8.7";
            final PublishAuditHistory history = new PublishAuditHistory();
            history.setNumTries(1);
            history.addOrUpdateEndpoint(senderAddress, senderAddress,
                    endpointDetail(Status.RECEIVED_BUNDLE, "Received bundle"));
            final PublishAuditStatus audit = new PublishAuditStatus(bundle.getId());
            audit.setStatusPojo(history);
            APILocator.getPublishAuditAPI().insertPublishAuditStatus(audit);
            APILocator.getPublishAuditAPI().updatePublishAuditStatus(bundle.getId(),
                    Status.RECEIVED_BUNDLE, history);

            for (int pass = 0; pass < PublisherQueueJob.MAX_NUM_TRIES; pass++) {
                invokeUpdateAuditStatus();
            }

            assertFalse("An import in progress must not be failed by the empty-map handling",
                    Status.FAILED_TO_PUBLISH == statusOf(bundle.getId()));
            assertEquals("No attempt may be counted for a receiver-side audit", 1,
                    APILocator.getPublishAuditAPI().getPublishAuditStatus(bundle.getId())
                            .getStatusPojo().getNumTries());
        } finally {
            cleanUpAudit(bundle);
            try {
                APILocator.getBundleAPI().deleteBundle(bundle.getId());
            } catch (final Exception e) {
                // best-effort cleanup
            }
        }
    }

    /**
     * Method to test: {@link PublisherQueueJob} audit-status pass when no endpoint of the bundle can
     * be polled and the bundle is scheduled for later (issue #36343 review).
     * <p>
     * Given scenario: a bundle whose audit only tracks a deleted endpoint, pushed again for
     * tomorrow. Its queue rows are not due yet.
     * <p>
     * Expected result: the scheduled push is kept. After {@link PublisherQueueJob#MAX_NUM_TRIES}
     * passes the bundle is not {@link Status#FAILED_TO_PUBLISH}, no attempt is counted, and its queue
     * rows are still there.
     */
    @Test
    public void test_emptyTrackingMap_futureScheduledBundle_keepsItsScheduledRows() throws Exception {
        final User user = TestUserUtils.getAdminUser();
        final Contentlet contentlet = new ContentletDataGen(new ContentTypeDataGen().nextPersisted())
                .nextPersisted();
        final Environment environment = PublisherTestUtil.createEnvironment(user, true);
        final PublishingEndPoint endpoint = PublisherTestUtil.createEndpoint(environment);
        final Bundle bundle = PublisherTestUtil.createBundle("bundle-" + System.nanoTime(), user, environment);
        try {
            final Date tomorrow = new Date(System.currentTimeMillis() + 24L * 60 * 60 * 1000);
            PublisherAPI.getInstance().addContentsToPublish(
                    list(contentlet.getIdentifier()), bundle.getId(), tomorrow, user);
            seedAudit(bundle, environment, Map.of(endpoint.getId(), Status.FAILED_TO_SENT));
            APILocator.getPublishAuditAPI().updatePublishAuditStatus(bundle.getId(),
                    Status.FAILED_TO_SEND_TO_ALL_GROUPS,
                    APILocator.getPublishAuditAPI().getPublishAuditStatus(bundle.getId()).getStatusPojo());
            APILocator.getPublisherEndPointAPI().deleteEndPointById(endpoint.getId());
            assertFalse("A push scheduled for tomorrow is not due yet", isBundleQueued(bundle.getId()));

            for (int pass = 0; pass < PublisherQueueJob.MAX_NUM_TRIES; pass++) {
                invokeUpdateAuditStatus(PublisherAPI.getInstance().getQueueBundleIdsToProcess());
            }

            assertFalse("A bundle scheduled for later must not be failed",
                    Status.FAILED_TO_PUBLISH == statusOf(bundle.getId()));
            assertEquals("No attempt may be counted before the scheduled date", 1,
                    APILocator.getPublishAuditAPI().getPublishAuditStatus(bundle.getId())
                            .getStatusPojo().getNumTries());
            assertFalse("The scheduled queue rows must be kept",
                    PublisherAPI.getInstance().getQueueElementsByBundleId(bundle.getId()).isEmpty());
        } finally {
            PublisherAPI.getInstance().deleteElementsFromPublishQueueTable(bundle.getId());
            cleanUpAudit(bundle);
            PublisherTestUtil.cleanBundleEndpointEnv(bundle, endpoint, environment);
        }
    }

    /**
     * Method to test: {@link PublisherQueueJob} audit-status pass when a bundle's assets were saved
     * without a publish date (issue #36343 review).
     * <p>
     * Given scenario: a failed bundle whose endpoint was deleted had its assets saved again with
     * {@link PublisherAPI#saveBundleAssets}, which stores them with a {@code null} publish date, so
     * they are never due.
     * <p>
     * Expected result: the audit pass leaves the bundle alone and keeps the saved queue rows, instead
     * of counting attempts and deleting them.
     */
    @Test
    public void test_emptyTrackingMap_unscheduledSavedAssets_areKept() throws Exception {
        final User user = TestUserUtils.getAdminUser();
        final Contentlet contentlet = new ContentletDataGen(new ContentTypeDataGen().nextPersisted())
                .nextPersisted();
        final Environment environment = PublisherTestUtil.createEnvironment(user, true);
        final PublishingEndPoint endpoint = PublisherTestUtil.createEndpoint(environment);
        final Bundle bundle = PublisherTestUtil.createBundle("bundle-" + System.nanoTime(), user, environment);
        try {
            PublisherAPI.getInstance().saveBundleAssets(list(contentlet.getIdentifier()), bundle.getId(), user);
            seedAudit(bundle, environment, Map.of(endpoint.getId(), Status.FAILED_TO_SENT));
            APILocator.getPublishAuditAPI().updatePublishAuditStatus(bundle.getId(),
                    Status.FAILED_TO_SEND_TO_ALL_GROUPS,
                    APILocator.getPublishAuditAPI().getPublishAuditStatus(bundle.getId()).getStatusPojo());
            APILocator.getPublisherEndPointAPI().deleteEndPointById(endpoint.getId());

            for (int pass = 0; pass < PublisherQueueJob.MAX_NUM_TRIES; pass++) {
                invokeUpdateAuditStatus(PublisherAPI.getInstance().getQueueBundleIdsToProcess());
            }

            assertFalse("A bundle that was only saved must not be failed",
                    Status.FAILED_TO_PUBLISH == statusOf(bundle.getId()));
            assertFalse("The saved queue rows must be kept",
                    PublisherAPI.getInstance().getQueueElementsByBundleId(bundle.getId()).isEmpty());
        } finally {
            PublisherAPI.getInstance().deleteElementsFromPublishQueueTable(bundle.getId());
            cleanUpAudit(bundle);
            PublisherTestUtil.cleanBundleEndpointEnv(bundle, endpoint, environment);
        }
    }

    /**
     * Method to test: {@link PublisherQueueJob} audit-status pass when it finalizes a bundle with no
     * endpoint to poll (issue #36343 review).
     * <p>
     * Given scenario: the bundle recorded a pushed asset for its environment, its endpoint was
     * deleted, and the audit pass ran {@link PublisherQueueJob#MAX_NUM_TRIES} times.
     * <p>
     * Expected result: the bundle ends as {@link Status#FAILED_TO_PUBLISH} and its pushed-asset
     * record is removed, as on the normal failure path, so a later bundle does not leave out
     * dependencies that were never delivered.
     */
    @Test
    public void test_emptyTrackingMap_finalizedBundle_clearsItsPushedAssets() throws Exception {
        final User user = TestUserUtils.getAdminUser();
        final Contentlet contentlet = new ContentletDataGen(new ContentTypeDataGen().nextPersisted())
                .nextPersisted();
        final Environment environment = PublisherTestUtil.createEnvironment(user, true);
        final PublishingEndPoint endpoint = PublisherTestUtil.createEndpoint(environment);
        final Bundle bundle = PublisherTestUtil.createBundle("bundle-" + System.nanoTime(), user, environment);
        try {
            PublisherAPI.getInstance().addContentsToPublish(
                    list(contentlet.getIdentifier()), bundle.getId(), new Date(), user);
            APILocator.getPushedAssetsAPI().savePushedAsset(new PushedAsset(bundle.getId(),
                    contentlet.getIdentifier(), "contentlet", new Date(), environment.getId(),
                    endpoint.getId(), user.getUserId()));
            seedAudit(bundle, environment, Map.of(endpoint.getId(), Status.FAILED_TO_SENT));
            APILocator.getPublishAuditAPI().updatePublishAuditStatus(bundle.getId(),
                    Status.FAILED_TO_SEND_TO_ALL_GROUPS,
                    APILocator.getPublishAuditAPI().getPublishAuditStatus(bundle.getId()).getStatusPojo());
            APILocator.getPublisherEndPointAPI().deleteEndPointById(endpoint.getId());
            assertFalse("Precondition: the pushed asset is recorded", APILocator.getPushedAssetsAPI()
                    .getPushedAssetsByBundleIdAndEnvironmentId(bundle.getId(), environment.getId()).isEmpty());

            for (int pass = 0; pass < PublisherQueueJob.MAX_NUM_TRIES; pass++) {
                invokeUpdateAuditStatus(PublisherAPI.getInstance().getQueueBundleIdsToProcess());
            }

            assertEquals(Status.FAILED_TO_PUBLISH, statusOf(bundle.getId()));
            assertTrue("The pushed-asset record of a failed bundle must be removed",
                    APILocator.getPushedAssetsAPI().getPushedAssetsByBundleIdAndEnvironmentId(
                            bundle.getId(), environment.getId()).isEmpty());
        } finally {
            APILocator.getPushedAssetsAPI().deletePushedAssetsByBundleId(bundle.getId());
            PublisherAPI.getInstance().deleteElementsFromPublishQueueTable(bundle.getId());
            cleanUpAudit(bundle);
            PublisherTestUtil.cleanBundleEndpointEnv(bundle, endpoint, environment);
        }
    }

    /**
     * Method to test: {@link PublisherQueueJob} audit-status pass when the audit only tracks deleted
     * endpoints but the bundle has a live target now (issue #36343 review).
     * <p>
     * Given scenario: a failed bundle with one attempt left was pushed again to a new environment with
     * an enabled endpoint, and it is due. Its audit still tracks the endpoint of the old, deleted
     * environment, so the tracking map is empty. The send loop, which runs right after the audit pass
     * and counts its own attempt, will send it to the new endpoint.
     * <p>
     * Expected result: the audit pass counts nothing and finalizes nothing, so the last send is not
     * used up before it happens, and the queue rows are kept.
     */
    @Test
    public void test_emptyTrackingMap_dueBundleWithLiveTarget_keepsItsLastSendAttempt() throws Exception {
        final User user = TestUserUtils.getAdminUser();
        final Contentlet contentlet = new ContentletDataGen(new ContentTypeDataGen().nextPersisted())
                .nextPersisted();
        final Environment oldEnvironment = PublisherTestUtil.createEnvironment(user, true);
        final PublishingEndPoint oldEndpoint = PublisherTestUtil.createEndpoint(oldEnvironment);
        final Environment newEnvironment = PublisherTestUtil.createEnvironment(user, true);
        final PublishingEndPoint newEndpoint = PublisherTestUtil.createEndpoint(newEnvironment);
        final Bundle bundle = PublisherTestUtil.createBundle("bundle-" + System.nanoTime(), user, newEnvironment);
        try {
            PublisherAPI.getInstance().addContentsToPublish(
                    list(contentlet.getIdentifier()), bundle.getId(), new Date(), user);
            seedAudit(bundle, oldEnvironment, Map.of(oldEndpoint.getId(), Status.FAILED_TO_SENT));
            final PublishAuditHistory history = APILocator.getPublishAuditAPI()
                    .getPublishAuditStatus(bundle.getId()).getStatusPojo();
            history.setNumTries(PublisherQueueJob.MAX_NUM_TRIES - 1);
            APILocator.getPublishAuditAPI().updatePublishAuditStatus(bundle.getId(),
                    Status.FAILED_TO_SEND_TO_ALL_GROUPS, history);
            PublisherTestUtil.cleanBundleEndpointEnv(null, oldEndpoint, oldEnvironment);
            assertTrue("The bundle must be due", isBundleQueued(bundle.getId()));

            invokeUpdateAuditStatus(PublisherAPI.getInstance().getQueueBundleIdsToProcess());

            assertFalse("The last send attempt must be left to the send loop",
                    Status.FAILED_TO_PUBLISH == statusOf(bundle.getId()));
            assertEquals("The audit pass must not count an attempt the send will count",
                    PublisherQueueJob.MAX_NUM_TRIES - 1,
                    APILocator.getPublishAuditAPI().getPublishAuditStatus(bundle.getId())
                            .getStatusPojo().getNumTries());
            assertFalse("The queue rows must be kept",
                    PublisherAPI.getInstance().getQueueElementsByBundleId(bundle.getId()).isEmpty());
        } finally {
            PublisherAPI.getInstance().deleteElementsFromPublishQueueTable(bundle.getId());
            cleanUpAudit(bundle);
            PublisherTestUtil.cleanBundleEndpointEnv(bundle, newEndpoint, newEnvironment);
        }
    }

    /**
     * Method to test: {@link PublisherQueueJob} audit-status pass when the bundle's only enabled
     * endpoint speaks a protocol that no publisher handles (issue #36343 review).
     * <p>
     * Given scenario: a due bundle with one attempt left, whose audit tracks only a deleted endpoint,
     * and which now points at an enabled endpoint with an unsupported protocol. The send loop picks
     * its publishers by protocol, so it finds none and never counts an attempt.
     * <p>
     * Expected result: the audit pass is the only place that counts, so it counts the last attempt
     * and finalizes the bundle as {@link Status#FAILED_TO_PUBLISH} instead of leaving it for a send
     * that will never happen.
     */
    @Test
    public void test_emptyTrackingMap_dueBundleWithUnsupportedProtocol_isStillFinalized() throws Exception {
        final User user = TestUserUtils.getAdminUser();
        final Contentlet contentlet = new ContentletDataGen(new ContentTypeDataGen().nextPersisted())
                .nextPersisted();
        final Environment oldEnvironment = PublisherTestUtil.createEnvironment(user, true);
        final PublishingEndPoint oldEndpoint = PublisherTestUtil.createEndpoint(oldEnvironment);
        final Environment newEnvironment = PublisherTestUtil.createEnvironment(user, true);
        final PublishingEndPoint newEndpoint = PublisherTestUtil.createEndpoint(newEnvironment);
        final Bundle bundle = PublisherTestUtil.createBundle("bundle-" + System.nanoTime(), user, newEnvironment);
        try {
            newEndpoint.setProtocol("ftp");
            APILocator.getPublisherEndPointAPI().updateEndPoint(newEndpoint);
            PublisherAPI.getInstance().addContentsToPublish(
                    list(contentlet.getIdentifier()), bundle.getId(), new Date(), user);
            seedAudit(bundle, oldEnvironment, Map.of(oldEndpoint.getId(), Status.FAILED_TO_SENT));
            final PublishAuditHistory history = APILocator.getPublishAuditAPI()
                    .getPublishAuditStatus(bundle.getId()).getStatusPojo();
            history.setNumTries(PublisherQueueJob.MAX_NUM_TRIES - 1);
            APILocator.getPublishAuditAPI().updatePublishAuditStatus(bundle.getId(),
                    Status.FAILED_TO_SEND_TO_ALL_GROUPS, history);
            PublisherTestUtil.cleanBundleEndpointEnv(null, oldEndpoint, oldEnvironment);
            assertTrue("The bundle must be due", isBundleQueued(bundle.getId()));

            invokeUpdateAuditStatus(PublisherAPI.getInstance().getQueueBundleIdsToProcess());

            assertEquals("No publisher can send it, so the audit pass must finalize it",
                    Status.FAILED_TO_PUBLISH, statusOf(bundle.getId()));
            assertFalse("The bundle must be removed from the publishing queue", isBundleQueued(bundle.getId()));
        } finally {
            PublisherAPI.getInstance().deleteElementsFromPublishQueueTable(bundle.getId());
            cleanUpAudit(bundle);
            PublisherTestUtil.cleanBundleEndpointEnv(bundle, newEndpoint, newEnvironment);
        }
    }

    /**
     * Method to test: {@link PublisherQueueJob} audit-status pass when the publishers of a due bundle
     * cannot be looked up (issue #36343 review).
     * <p>
     * Given scenario: a due bundle with one attempt left, whose audit tracks only a deleted endpoint,
     * and which does have an enabled endpoint, but the environment lookup fails with a database error.
     * <p>
     * Expected result: a failed lookup says nothing about whether the bundle can be sent, so nothing is
     * counted or finalized and the queue rows are kept, instead of deleting a bundle that may be fine.
     */
    @Test
    public void test_emptyTrackingMap_dueBundleWhenPublisherLookupFails_isLeftAlone() throws Exception {
        final User user = TestUserUtils.getAdminUser();
        final Contentlet contentlet = new ContentletDataGen(new ContentTypeDataGen().nextPersisted())
                .nextPersisted();
        final Environment oldEnvironment = PublisherTestUtil.createEnvironment(user, true);
        final PublishingEndPoint oldEndpoint = PublisherTestUtil.createEndpoint(oldEnvironment);
        final Environment newEnvironment = PublisherTestUtil.createEnvironment(user, true);
        final PublishingEndPoint newEndpoint = PublisherTestUtil.createEndpoint(newEnvironment);
        final Bundle bundle = PublisherTestUtil.createBundle("bundle-" + System.nanoTime(), user, newEnvironment);
        try {
            PublisherAPI.getInstance().addContentsToPublish(
                    list(contentlet.getIdentifier()), bundle.getId(), new Date(), user);
            seedAudit(bundle, oldEnvironment, Map.of(oldEndpoint.getId(), Status.FAILED_TO_SENT));
            final PublishAuditHistory history = APILocator.getPublishAuditAPI()
                    .getPublishAuditStatus(bundle.getId()).getStatusPojo();
            history.setNumTries(PublisherQueueJob.MAX_NUM_TRIES - 1);
            APILocator.getPublishAuditAPI().updatePublishAuditStatus(bundle.getId(),
                    Status.FAILED_TO_SEND_TO_ALL_GROUPS, history);
            PublisherTestUtil.cleanBundleEndpointEnv(null, oldEndpoint, oldEnvironment);
            assertTrue("The bundle must be due", isBundleQueued(bundle.getId()));

            final PublisherQueueJob job = new PublisherQueueJob();
            final EnvironmentAPI failingEnvironmentAPI = Mockito.mock(EnvironmentAPI.class);
            Mockito.when(failingEnvironmentAPI.findEnvironmentsByBundleId(Mockito.anyString()))
                    .thenThrow(new DotDataException("simulated lookup failure"));
            final Field environmentAPI = PublisherQueueJob.class.getDeclaredField("environmentAPI");
            environmentAPI.setAccessible(true);
            environmentAPI.set(job, failingEnvironmentAPI);

            invokeUpdateAuditStatus(job, PublisherAPI.getInstance().getQueueBundleIdsToProcess());

            assertFalse("A failed lookup must not finalize the bundle",
                    Status.FAILED_TO_PUBLISH == statusOf(bundle.getId()));
            assertEquals("A failed lookup must not count an attempt",
                    PublisherQueueJob.MAX_NUM_TRIES - 1,
                    APILocator.getPublishAuditAPI().getPublishAuditStatus(bundle.getId())
                            .getStatusPojo().getNumTries());
            assertFalse("The queue rows must be kept",
                    PublisherAPI.getInstance().getQueueElementsByBundleId(bundle.getId()).isEmpty());
        } finally {
            PublisherAPI.getInstance().deleteElementsFromPublishQueueTable(bundle.getId());
            cleanUpAudit(bundle);
            PublisherTestUtil.cleanBundleEndpointEnv(bundle, newEndpoint, newEnvironment);
        }
    }

    /**
     * Method to test: {@link PublisherQueueJob} audit-status pass for a bundle parked as
     * {@link Status#PUBLISHING_BUNDLE} before this fix, whose audit tracks only deleted endpoints
     * (issue #36343 review).
     * <p>
     * Given scenario: the same bundle as above, but parked in {@code PUBLISHING_BUNDLE}, so it is
     * excluded from the due list and the send loop never sends it.
     * <p>
     * Expected result: the audit pass is its only way forward, so it counts the attempt and finalizes
     * the bundle as {@link Status#FAILED_TO_PUBLISH}, and a bundle left stuck by the old behaviour recovers.
     */
    @Test
    public void test_emptyTrackingMap_parkedBundleWithLiveTarget_isStillFinalized() throws Exception {
        final User user = TestUserUtils.getAdminUser();
        final Contentlet contentlet = new ContentletDataGen(new ContentTypeDataGen().nextPersisted())
                .nextPersisted();
        final Environment oldEnvironment = PublisherTestUtil.createEnvironment(user, true);
        final PublishingEndPoint oldEndpoint = PublisherTestUtil.createEndpoint(oldEnvironment);
        final Environment newEnvironment = PublisherTestUtil.createEnvironment(user, true);
        final PublishingEndPoint newEndpoint = PublisherTestUtil.createEndpoint(newEnvironment);
        final Bundle bundle = PublisherTestUtil.createBundle("bundle-" + System.nanoTime(), user, newEnvironment);
        try {
            PublisherAPI.getInstance().addContentsToPublish(
                    list(contentlet.getIdentifier()), bundle.getId(), new Date(), user);
            seedAudit(bundle, oldEnvironment, Map.of(oldEndpoint.getId(), Status.FAILED_TO_SENT));
            final PublishAuditHistory history = APILocator.getPublishAuditAPI()
                    .getPublishAuditStatus(bundle.getId()).getStatusPojo();
            history.setNumTries(PublisherQueueJob.MAX_NUM_TRIES - 1);
            APILocator.getPublishAuditAPI().updatePublishAuditStatus(bundle.getId(),
                    Status.PUBLISHING_BUNDLE, history);
            PublisherTestUtil.cleanBundleEndpointEnv(null, oldEndpoint, oldEnvironment);
            assertFalse("A parked bundle is not in the due list", isBundleQueued(bundle.getId()));

            invokeUpdateAuditStatus(PublisherAPI.getInstance().getQueueBundleIdsToProcess());

            assertEquals("A bundle parked by the old behaviour must be finalized",
                    Status.FAILED_TO_PUBLISH, statusOf(bundle.getId()));
        } finally {
            PublisherAPI.getInstance().deleteElementsFromPublishQueueTable(bundle.getId());
            cleanUpAudit(bundle);
            PublisherTestUtil.cleanBundleEndpointEnv(bundle, newEndpoint, newEnvironment);
        }
    }

    /**
     * Method to test: the stale-bundle guard at the top of the send loop in
     * {@link PublisherQueueJob#execute}.
     * <p>
     * Given scenario: A bundle that {@code updateAuditStatus()} finalized and removed from the
     * {@code publishing_queue} in the current tick is still present in the {@code bundles} list —
     * because that list was captured via {@code getQueueBundleIdsToProcess()} <em>before</em>
     * {@code updateAuditStatus()} ran. Without the guard, the send loop would hand the stale entry
     * to {@link com.dotcms.publisher.pusher.PushPublisher#process PushPublisher.process()}, which
     * would increment {@code numTries} and flip the status back to
     * {@link Status#FAILED_TO_SEND_TO_ALL_GROUPS}.
     * <p>
     * Expected result: After the queue rows are deleted (simulating mid-tick finalization),
     * {@link PublisherAPI#getQueueElementsByBundleId} returns an empty result. This is exactly the
     * condition the guard evaluates, and a {@code continue} skips the bundle so it cannot be
     * resurrected.
     */
    @Test
    public void test_staleBundleGuard_skipsDequeuedBundle() throws Exception {
        final ContentType contentType = new ContentTypeDataGen().nextPersisted();
        final Contentlet contentlet = new ContentletDataGen(contentType).nextPersisted();

        final PushPublisherConfig config = new PushPublisherConfig();
        final Bundle bundle = new BundleDataGen()
                .pushPublisherConfig(config)
                .setSavePublishQueueElements(true)
                .addAssets(list(contentlet))
                .nextPersisted();

        // Put assets into the queue — this is what makes the bundle visible in the stale 'bundles'
        // list that execute() captures before updateAuditStatus() runs.
        PublisherAPI.getInstance().publishBundleAssets(bundle.getId(), new Date());
        assertTrue("Bundle must have queue elements before finalization",
                UtilMethods.isSet(PublisherAPI.getInstance().getQueueElementsByBundleId(bundle.getId())));

        // Simulate mid-tick finalization: finalizeFailedBundle() calls
        // deleteElementsFromPublishQueueTable(), removing the queue rows for this bundle.
        PublisherAPI.getInstance().deleteElementsFromPublishQueueTable(bundle.getId());

        // The guard evaluates getQueueElementsByBundleId() at the top of the send loop. It must
        // now return empty so the guard fires and skips this stale bundle — preventing resurrection.
        assertFalse(
                "After finalization getQueueElementsByBundleId() must return empty: " +
                "this is the condition the stale-bundle guard checks before entering the send loop",
                UtilMethods.isSet(PublisherAPI.getInstance().getQueueElementsByBundleId(bundle.getId())));

        assertFalse("Bundle must no longer appear in the processing queue after finalization",
                isBundleQueued(bundle.getId()));
    }

    /**
     * Invokes the package-private-by-reflection {@code PublisherQueueJob#updateAuditStatus(List)}
     * with an empty in-queue list (the parameter is irrelevant to the branches under test).
     */
    /**
     * Method to test: {@code PushPublishClientFactory.newClient()}, the single place that builds the
     * REST client used by {@link com.dotcms.publisher.pusher.PushPublisher} to upload bundles and by
     * {@link PublisherQueueJob} to poll bundle status on the receivers.
     * <p>
     * Given scenario: {@code PUSH_PUBLISH_CONNECT_TIMEOUT_MS} is set, unset, and set to zero.
     * <p>
     * Expected result: The client carries the configured value as Jersey's
     * {@link ClientProperties#CONNECT_TIMEOUT}; with no property the default is 10000 ms; with zero
     * no bound is applied (Jersey's "wait forever", today's behavior). Before the fix the factory
     * does not exist and the client built by {@code RestClientBuilder} has no connect timeout at all,
     * which is what let one unreachable endpoint block the publisher for minutes per attempt.
     */
    @Test
    public void test_clientFactory_appliesConfiguredConnectTimeout() throws Exception {
        final String key = "PUSH_PUBLISH_CONNECT_TIMEOUT_MS";
        final String original = Config.getStringProperty(key, null);
        try {
            Config.setProperty(key, 2500);
            assertEquals("Configured value must be applied as the Jersey connect timeout",
                    2500, newPublishClient().getConfiguration().getProperty(ClientProperties.CONNECT_TIMEOUT));

            Config.setProperty(key, null);
            assertEquals("Default connect timeout must be 10 seconds",
                    10000, newPublishClient().getConfiguration().getProperty(ClientProperties.CONNECT_TIMEOUT));

            Config.setProperty(key, 0);
            final Object unbounded = newPublishClient().getConfiguration().getProperty(ClientProperties.CONNECT_TIMEOUT);
            assertTrue("Zero must leave the connect wait unbounded (property absent or 0)",
                    unbounded == null || Integer.valueOf(0).equals(unbounded));

            // The shared builder used by the integrity checker, announcements loader and API-token
            // code must stay untouched: the timeout belongs to the push-publish clients only.
            Config.setProperty(key, 2500);
            assertNull("RestClientBuilder.newClient() must not carry the push-publish connect timeout",
                    com.dotcms.rest.RestClientBuilder.newClient().getConfiguration()
                            .getProperty(ClientProperties.CONNECT_TIMEOUT));
        } finally {
            Config.setProperty(key, original);
        }
    }

    private static Client newPublishClient() {
        return PushPublishClientFactory.newClient();
    }

    /**
     * Method to test: the per-bundle fault isolation in {@link PublisherQueueJob#execute}.
     * <p>
     * Given scenario: Two bundles are due in the publishing queue. The first one carries a queue row
     * whose {@code operation} column is NULL, which makes the send loop throw a
     * {@code NullPointerException} while reading it. Before the fix, only
     * {@code DotPublishingException} was caught per bundle: any other throwable escaped to the
     * outer catch, the run ended, and the second bundle was never looked at. On the next tick the
     * broken bundle sorted first again and the run died again.
     * <p>
     * Expected result: The broken bundle is finalized as {@link Status#FAILED_TO_PUBLISH} with the
     * error recorded and its queue rows removed, and the second bundle is still processed in the same
     * run (it gets an audit row; its send to the unreachable endpoint fails on its own merits).
     */
    @Test
    public void test_unexpectedErrorInOneBundle_finalizesItAndContinues() throws Exception {
        final User user = APILocator.getUserAPI().loadByUserByEmail(
                "admin@dotcms.com", APILocator.getUserAPI().getSystemUser(), false);

        final Host host = new SiteDataGen().nextPersisted();
        final Language language = new UniqueLanguageDataGen().nextPersisted();
        final ContentType contentType = new ContentTypeDataGen().host(host).nextPersisted();
        final Contentlet contentA = new ContentletDataGen(contentType.id())
                .languageId(language.getId()).host(host).nextPersisted();
        final Contentlet contentB = new ContentletDataGen(contentType.id())
                .languageId(language.getId()).host(host).nextPersisted();

        final Environment environment = PublisherTestUtil.createEnvironment(user);
        // 127.0.0.1:999 — refused immediately, so bundle B fails fast on its own.
        final PublishingEndPoint endpoint = PublisherTestUtil.createEndpoint(environment);
        final Bundle bundleA = PublisherTestUtil.createBundle("broken-" + System.nanoTime(), user, environment);
        final Bundle bundleB = PublisherTestUtil.createBundle("behind-" + System.nanoTime(), user, environment);

        try {
            final long now = System.currentTimeMillis();
            // A is due first, B right after it, so A is processed first in the loop.
            PublisherAPI.getInstance().addContentsToPublish(
                    list(contentA.getIdentifier()), bundleA.getId(), new Date(now - 120_000L), user);
            PublisherAPI.getInstance().addContentsToPublish(
                    list(contentB.getIdentifier()), bundleB.getId(), new Date(now - 60_000L), user);

            // Corrupt A: a NULL operation makes Integer.parseInt(bundle.get("operation").toString())
            // in the send loop throw a NullPointerException.
            new DotConnect()
                    .setSQL("update publishing_queue set operation = null where bundle_id = ?")
                    .addParam(bundleA.getId())
                    .loadResult();

            runJobOnce();

            final PublishAuditStatus auditA = APILocator.getPublishAuditAPI()
                    .getPublishAuditStatus(bundleA.getId());
            assertTrue("The broken bundle must have an audit row after the run", auditA != null);
            assertEquals("The broken bundle must be finalized as FAILED_TO_PUBLISH",
                    Status.FAILED_TO_PUBLISH, auditA.getStatus());
            assertFalse("The broken bundle must be removed from the publishing queue",
                    isBundleQueued(bundleA.getId()));
            assertTrue("The broken bundle must record the error in its endpoint detail",
                    APILocator.getPublishAuditAPI().getPublishAuditStatus(bundleA.getId())
                            .getStatusPojo().getEndpointsMap().values().stream()
                            .flatMap(group -> group.values().stream())
                            .anyMatch(detail -> UtilMethods.isSet(detail.getInfo())));

            final PublishAuditStatus auditB = APILocator.getPublishAuditAPI()
                    .getPublishAuditStatus(bundleB.getId());
            assertTrue("The bundle behind the broken one must still be processed in the same run",
                    auditB != null);
            assertEquals("The bundle behind the broken one fails on its own merits (endpoint refused)",
                    Status.FAILED_TO_SEND_TO_ALL_GROUPS, auditB.getStatus());
        } finally {
            PublisherTestUtil.cleanBundleEndpointEnv(bundleA, endpoint, environment);
            try {
                APILocator.getPublishAuditAPI().deletePublishAuditStatus(bundleB.getId());
                PublisherAPI.getInstance().deleteElementsFromPublishQueueTable(bundleB.getId());
                APILocator.getBundleAPI().deleteBundleAndDependencies(bundleB.getId(), user);
            } catch (Exception e) {
                // best-effort cleanup
            }
        }
    }

    // ---- Per-endpoint status evaluation (issue #34434) ----

    /**
     * Method to test: {@link PublisherQueueJob} audit pass, bundle status for an environment with two
     * static endpoints.
     * <p>
     * Given scenario: one endpoint is SUCCESS and the other FAILED_TO_PUBLISH, in the same environment.
     * <p>
     * Expected result: {@link Status#FAILED_TO_SEND_TO_SOME_GROUPS}. Today the job counts the
     * environment once, so it reads as failed to every group, and an environment whose endpoints
     * mix results can never be told apart from one that failed entirely.
     */
    @Test
    public void test_status_oneSuccessOneFailedEndpoint_isFailedToSendToSome() throws Exception {
        assertStatusForTwoStaticEndpoints(Status.SUCCESS, Status.FAILED_TO_PUBLISH,
                Status.FAILED_TO_SEND_TO_SOME_GROUPS);
    }

    /**
     * Method to test: same as above.
     * <p>
     * Given scenario: one endpoint is BUNDLE_SAVED_SUCCESSFULLY and the other FAILED_TO_PUBLISH.
     * <p>
     * Expected result: {@link Status#FAILED_TO_SEND_TO_SOME_GROUPS}, never
     * {@link Status#BUNDLE_SAVED_SUCCESSFULLY} (AC-003: a failed endpoint is never hidden).
     */
    @Test
    public void test_status_oneSavedOneFailedEndpoint_isNotSaved() throws Exception {
        assertStatusForTwoStaticEndpoints(Status.BUNDLE_SAVED_SUCCESSFULLY, Status.FAILED_TO_PUBLISH,
                Status.FAILED_TO_SEND_TO_SOME_GROUPS);
    }

    /**
     * Method to test: {@link PublisherQueueJob} audit pass, an endpoint whose send failed.
     * <p>
     * Given scenario: {@code PushPublisher} records a send that could not reach its endpoint as
     * {@link Status#FAILED_TO_SENT}, not as {@link Status#FAILED_TO_PUBLISH}. One endpoint of the
     * environment holds a saved static bundle and the other holds that failed send; the audit pass
     * then runs, as it does when the receiver is reachable again and has no record of the bundle.
     * <p>
     * Expected result: {@link Status#FAILED_TO_SEND_TO_SOME_GROUPS}. Today the job does not count a
     * failed send as a failure, sees only the saved bundle, and rewrites the status to
     * {@link Status#BUNDLE_SAVED_SUCCESSFULLY}, which hides the endpoint that never got the bundle
     * (#34434). With a single endpoint the status must be {@link Status#FAILED_TO_SEND_TO_ALL_GROUPS}.
     */
    @Test
    public void test_status_failedSendIsAFailedEndpoint() throws Exception {
        assertStatusForTwoStaticEndpoints(Status.BUNDLE_SAVED_SUCCESSFULLY, Status.FAILED_TO_SENT,
                Status.FAILED_TO_SEND_TO_SOME_GROUPS);
        assertStatusForOneStaticEndpoint(Status.FAILED_TO_SENT, Status.FAILED_TO_SEND_TO_ALL_GROUPS);
    }

    /**
     * Method to test: {@link PublisherQueueJob} audit pass, endpoints the receiver refused.
     * <p>
     * Given scenario: {@code PushPublisher} records a wrong token as {@link Status#INVALID_TOKEN} and a
     * 403 answer as {@link Status#LICENSE_REQUIRED} on the endpoint. One endpoint holds a saved static
     * bundle and the other holds one of those refusals.
     * <p>
     * Expected result: {@link Status#FAILED_TO_SEND_TO_SOME_GROUPS}, and with a single endpoint
     * {@link Status#FAILED_TO_SEND_TO_ALL_GROUPS}. Today the job ignores both codes, sees only the saved
     * bundle and reports it as {@link Status#BUNDLE_SAVED_SUCCESSFULLY}, hiding the endpoint that
     * refused the bundle (#34434).
     */
    @Test
    public void test_status_refusedEndpointIsAFailedEndpoint() throws Exception {
        assertStatusForTwoStaticEndpoints(Status.BUNDLE_SAVED_SUCCESSFULLY, Status.INVALID_TOKEN,
                Status.FAILED_TO_SEND_TO_SOME_GROUPS);
        assertStatusForTwoStaticEndpoints(Status.BUNDLE_SAVED_SUCCESSFULLY, Status.LICENSE_REQUIRED,
                Status.FAILED_TO_SEND_TO_SOME_GROUPS);
        assertStatusForOneStaticEndpoint(Status.INVALID_TOKEN, Status.FAILED_TO_SEND_TO_ALL_GROUPS);
        assertStatusForOneStaticEndpoint(Status.LICENSE_REQUIRED, Status.FAILED_TO_SEND_TO_ALL_GROUPS);
    }

    /**
     * Method to test: {@link PublisherQueueJob} audit pass, an endpoint that has not finished.
     * <p>
     * Given scenario: one endpoint holds a saved static bundle and the other has not reached a final
     * result: the receiver is still installing it ({@link Status#PUBLISHING_BUNDLE}) or the bundle was
     * only sent and the receiver has not answered yet ({@link Status#BUNDLE_SENT_SUCCESSFULLY}).
     * <p>
     * Expected result: {@link Status#WAITING_FOR_PUBLISHING}, a status the job keeps polling. Today the
     * saved endpoint makes the whole bundle {@link Status#BUNDLE_SAVED_SUCCESSFULLY}, which is never
     * polled again, so a later failure of the unfinished endpoint is never seen (#34434).
     */
    @Test
    public void test_status_unfinishedEndpointKeepsTheBundlePending() throws Exception {
        assertStatusForTwoStaticEndpoints(Status.BUNDLE_SAVED_SUCCESSFULLY, Status.PUBLISHING_BUNDLE,
                Status.WAITING_FOR_PUBLISHING);
        assertStatusForTwoStaticEndpoints(Status.BUNDLE_SAVED_SUCCESSFULLY, Status.BUNDLE_SENT_SUCCESSFULLY,
                Status.WAITING_FOR_PUBLISHING);
    }

    /**
     * Method to test: same as above, single-endpoint environments (regression guard, AC-002).
     * <p>
     * Expected result: the final status is the one the job always produced for one endpoint.
     */
    @Test
    public void test_status_singleEndpoint_keepsItsStatus() throws Exception {
        assertStatusForOneStaticEndpoint(Status.SUCCESS, Status.SUCCESS);
        assertStatusForOneStaticEndpoint(Status.FAILED_TO_PUBLISH, Status.FAILED_TO_SEND_TO_ALL_GROUPS);
        assertStatusForOneStaticEndpoint(Status.PUBLISHING_BUNDLE, Status.PUBLISHING_BUNDLE);
        assertStatusForOneStaticEndpoint(Status.BUNDLE_SAVED_SUCCESSFULLY, Status.BUNDLE_SAVED_SUCCESSFULLY);
    }

    /**
     * Method to test: {@link PublisherQueueJob} merging of a polled remote history.
     * <p>
     * Given scenario: the local audit lists a static endpoint (BUNDLE_SAVED_SUCCESSFULLY) and an
     * {@code http} endpoint (BUNDLE_SENT_SUCCESSFULLY); the receiver answers with its own history,
     * keyed by the receiver's address, saying SUCCESS.
     * <p>
     * Expected result: the static endpoint keeps its entry and the {@code http} endpoint's entry
     * becomes SUCCESS; no entry is replaced by the other protocol's.
     */
    @Test
    public void test_merge_remoteHistory_updatesOnlyTheHttpEndpoint() throws Exception {
        final PublishAuditHistory remote = new PublishAuditHistory();
        remote.addOrUpdateEndpoint("127.0.0.1", "127.0.0.1", endpointDetail(Status.SUCCESS, "installed"));

        try (AuditStub stub = new AuditStub(list(remote.getSerialized()))) {
            final User user = TestUserUtils.getAdminUser();
            final Environment environment = PublisherTestUtil.createEnvironment(user, true);
            final PublishingEndPoint http = PublisherTestUtil.createEndpoint(environment);
            http.setPort(String.valueOf(stub.port()));
            APILocator.getPublisherEndPointAPI().updateEndPoint(http);
            final PublishingEndPoint staticEndpoint = new StaticPublishingEndPointDataGen()
                    .environment(environment).protocol(StaticPublisher.PROTOCOL_STATIC).nextPersisted();
            final Bundle bundle = PublisherTestUtil.createBundle("bundle-" + System.nanoTime(), user, environment);
            try {
                seedAudit(bundle, environment, Map.of(
                        staticEndpoint.getId(), Status.BUNDLE_SAVED_SUCCESSFULLY,
                        http.getId(), Status.BUNDLE_SENT_SUCCESSFULLY));

                invokeUpdateAuditStatus();

                final Map<String, EndpointDetail> endpoints = endpointsOf(bundle, environment);
                assertEquals(Status.BUNDLE_SAVED_SUCCESSFULLY.getCode(),
                        endpoints.get(staticEndpoint.getId()).getStatus());
                assertEquals(Status.SUCCESS.getCode(), endpoints.get(http.getId()).getStatus());
                assertFalse("A merged success must not read as a failure: " + statusOf(bundle.getId()),
                        statusOf(bundle.getId()) == Status.FAILED_TO_SEND_TO_ALL_GROUPS
                                || statusOf(bundle.getId()) == Status.FAILED_TO_SEND_TO_SOME_GROUPS);
            } finally {
                cleanUpAudit(bundle);
                APILocator.getPublisherEndPointAPI().deleteEndPointById(staticEndpoint.getId());
                PublisherTestUtil.cleanBundleEndpointEnv(bundle, http, environment);
            }
        }
    }

    /**
     * Method to test: {@link PublisherQueueJob} handling of a remote answer it cannot process.
     * <p>
     * Given scenario: the receiver answers with a history that has no endpoints map, so merging it
     * fails.
     * <p>
     * Expected result: the failure is recorded as FAILED_TO_PUBLISH on the {@code http} endpoint's
     * own id, and no {@code failed-remote-group-<timestamp>} key is left in the audit.
     */
    @Test
    public void test_merge_unprocessableRemoteHistory_failsTheEndpointByName() throws Exception {
        try (AuditStub stub = new AuditStub(list("<com.dotcms.publisher.business.PublishAuditHistory/>"))) {
            final User user = TestUserUtils.getAdminUser();
            final Environment environment = PublisherTestUtil.createEnvironment(user, true);
            final PublishingEndPoint http = PublisherTestUtil.createEndpoint(environment);
            http.setPort(String.valueOf(stub.port()));
            APILocator.getPublisherEndPointAPI().updateEndPoint(http);
            final Bundle bundle = PublisherTestUtil.createBundle("bundle-" + System.nanoTime(), user, environment);
            try {
                seedAudit(bundle, environment, Map.of(http.getId(), Status.BUNDLE_SENT_SUCCESSFULLY));

                invokeUpdateAuditStatus();

                final Map<String, Map<String, EndpointDetail>> all = APILocator.getPublishAuditAPI()
                        .getPublishAuditStatus(bundle.getId()).getStatusPojo().getEndpointsMap();
                assertEquals(Status.FAILED_TO_PUBLISH.getCode(),
                        all.get(environment.getId()).get(http.getId()).getStatus());
                assertTrue("No synthetic failed-remote-group key may be left: " + all.keySet(),
                        all.keySet().stream().noneMatch(key -> key.startsWith("failed-remote-group")));
            } finally {
                cleanUpAudit(bundle);
                PublisherTestUtil.cleanBundleEndpointEnv(bundle, http, environment);
            }
        }
    }

    /**
     * Method to test: {@link PublisherQueueJob} merging of a polled remote history.
     * <p>
     * Given scenario: an {@code http} endpoint is moved to another environment while its bundle is
     * publishing, so the audit tracks it under the old environment and the endpoint now belongs to
     * the new one; the receiver answers SUCCESS.
     * <p>
     * Expected result: the answer is merged under the environment the audit tracks the endpoint
     * under, so the tracked entry becomes SUCCESS and no entry appears under the new environment
     * (issue #34434, review of PR 38578). Before the fix the answer was written under the new
     * environment while the old entry kept being counted.
     */
    @Test
    public void test_merge_endpointMovedWhilePublishing_resultStaysUnderTrackedEnvironment() throws Exception {
        final PublishAuditHistory remote = new PublishAuditHistory();
        remote.addOrUpdateEndpoint("127.0.0.1", "127.0.0.1", endpointDetail(Status.SUCCESS, "installed"));

        try (AuditStub stub = new AuditStub(list(remote.getSerialized()))) {
            final User user = TestUserUtils.getAdminUser();
            final Environment environment = PublisherTestUtil.createEnvironment(user, true);
            final Environment newEnvironment = PublisherTestUtil.createEnvironment(user, true);
            final PublishingEndPoint http = PublisherTestUtil.createEndpoint(environment);
            http.setPort(String.valueOf(stub.port()));
            APILocator.getPublisherEndPointAPI().updateEndPoint(http);
            final Bundle bundle = PublisherTestUtil.createBundle("bundle-" + System.nanoTime(), user, environment);
            try {
                seedAudit(bundle, environment, Map.of(http.getId(), Status.BUNDLE_SENT_SUCCESSFULLY));
                http.setGroupId(newEnvironment.getId());
                APILocator.getPublisherEndPointAPI().updateEndPoint(http);

                invokeUpdateAuditStatus();

                final Map<String, Map<String, EndpointDetail>> all = APILocator.getPublishAuditAPI()
                        .getPublishAuditStatus(bundle.getId()).getStatusPojo().getEndpointsMap();
                assertEquals(Status.SUCCESS.getCode(),
                        all.get(environment.getId()).get(http.getId()).getStatus());
                assertFalse("The result must not be written under the new environment: " + all.keySet(),
                        all.containsKey(newEnvironment.getId()));
            } finally {
                cleanUpAudit(bundle);
                PublisherTestUtil.cleanBundleEndpointEnv(bundle, http, environment);
                APILocator.getEnvironmentAPI().deleteEnvironment(newEnvironment.getId());
            }
        }
    }

    /**
     * Method to test: {@link PublisherQueueJob} merging of a polled remote history.
     * <p>
     * Given scenario: an {@code http} endpoint was moved and its bundle retried, so the audit holds
     * an entry for it under the old environment and another under the new one; the receiver
     * answers SUCCESS.
     * <p>
     * Expected result: both entries become SUCCESS. Before the fix polling was keyed by endpoint
     * id alone, so only one entry was updated and the other kept blocking a successful result
     * (issue #34434, review of PR 38578).
     */
    @Test
    public void test_merge_endpointTrackedUnderTwoEnvironments_bothEntriesAreUpdated() throws Exception {
        final PublishAuditHistory remote = new PublishAuditHistory();
        remote.addOrUpdateEndpoint("127.0.0.1", "127.0.0.1", endpointDetail(Status.SUCCESS, "installed"));

        try (AuditStub stub = new AuditStub(list(remote.getSerialized()))) {
            final User user = TestUserUtils.getAdminUser();
            final Environment environment = PublisherTestUtil.createEnvironment(user, true);
            final Environment newEnvironment = PublisherTestUtil.createEnvironment(user, true);
            final PublishingEndPoint http = PublisherTestUtil.createEndpoint(environment);
            http.setPort(String.valueOf(stub.port()));
            APILocator.getPublisherEndPointAPI().updateEndPoint(http);
            final Bundle bundle = PublisherTestUtil.createBundle("bundle-" + System.nanoTime(), user, environment);
            try {
                seedAudit(bundle, environment, Map.of(http.getId(), Status.BUNDLE_SENT_SUCCESSFULLY));
                final PublishAuditHistory seeded = APILocator.getPublishAuditAPI()
                        .getPublishAuditStatus(bundle.getId()).getStatusPojo();
                seeded.addOrUpdateEndpoint(newEnvironment.getId(), http.getId(),
                        endpointDetail(Status.BUNDLE_SENT_SUCCESSFULLY, "seeded"));
                APILocator.getPublishAuditAPI().updatePublishAuditStatus(bundle.getId(),
                        Status.BUNDLE_SENT_SUCCESSFULLY, seeded);
                http.setGroupId(newEnvironment.getId());
                APILocator.getPublisherEndPointAPI().updateEndPoint(http);

                invokeUpdateAuditStatus();

                final Map<String, Map<String, EndpointDetail>> all = APILocator.getPublishAuditAPI()
                        .getPublishAuditStatus(bundle.getId()).getStatusPojo().getEndpointsMap();
                assertEquals(Status.SUCCESS.getCode(),
                        all.get(environment.getId()).get(http.getId()).getStatus());
                assertEquals(Status.SUCCESS.getCode(),
                        all.get(newEnvironment.getId()).get(http.getId()).getStatus());
            } finally {
                cleanUpAudit(bundle);
                PublisherTestUtil.cleanBundleEndpointEnv(bundle, http, environment);
                APILocator.getEnvironmentAPI().deleteEnvironment(newEnvironment.getId());
            }
        }
    }

    /**
     * Method to test: {@link PublisherQueueJob} polling of the receivers of a bundle.
     * <p>
     * Given scenario: a bundle went to three {@code http} endpoints. One has a key and its receiver
     * answers SUCCESS; the other two have a stored key that is only spaces, so they have no usable
     * key, and their receiver refuses every request with a plain-text 401. Of those two, one still
     * shows the bundle as sent and the other already has a final SUCCESS.
     * <p>
     * Expected result: neither endpoint without a usable key is asked. The one still in flight is
     * recorded as FAILED_TO_PUBLISH, so the bundle counts a try instead of waiting forever for an
     * answer that cannot come; the one with a final result keeps it. The healthy endpoint's answer
     * is merged. Before the fix the keyless endpoint was asked with an empty {@code Authorization}
     * header, its 401 body could not be read as a list, and the exception stopped the whole pass,
     * so the healthy endpoint's answer was lost too.
     */
    @Test
    public void test_poll_endpointWithoutUsableKey_isSkippedAndPeersAreMerged() throws Exception {
        final PublishAuditHistory remote = new PublishAuditHistory();
        remote.addOrUpdateEndpoint("127.0.0.1", "127.0.0.1", endpointDetail(Status.SUCCESS, "installed"));

        try (AuditStub healthyStub = new AuditStub(list(remote.getSerialized()));
                AuditStub refusingStub = new AuditStub(401, "Unauthorized")) {
            final User user = TestUserUtils.getAdminUser();
            final Environment environment = PublisherTestUtil.createEnvironment(user, true);
            final PublishingEndPoint healthy = PublisherTestUtil.createEndpoint(environment);
            healthy.setPort(String.valueOf(healthyStub.port()));
            APILocator.getPublisherEndPointAPI().updateEndPoint(healthy);
            final PublishingEndPoint keyless = PublisherTestUtil.createEndpoint(environment);
            keyless.setPort(String.valueOf(refusingStub.port()));
            keyless.setAuthKey(new StringBuilder(PublicEncryptionFactory.encryptString("   ")));
            APILocator.getPublisherEndPointAPI().updateEndPoint(keyless);
            final PublishingEndPoint keylessDone = PublisherTestUtil.createEndpoint(environment);
            keylessDone.setPort(String.valueOf(refusingStub.port()));
            keylessDone.setAuthKey(new StringBuilder(PublicEncryptionFactory.encryptString("   ")));
            APILocator.getPublisherEndPointAPI().updateEndPoint(keylessDone);
            final Bundle bundle = PublisherTestUtil.createBundle("bundle-" + System.nanoTime(), user, environment);
            try {
                seedAudit(bundle, environment, Map.of(
                        healthy.getId(), Status.BUNDLE_SENT_SUCCESSFULLY,
                        keyless.getId(), Status.BUNDLE_SENT_SUCCESSFULLY,
                        keylessDone.getId(), Status.SUCCESS));

                invokeUpdateAuditStatus();

                final Map<String, EndpointDetail> endpoints = endpointsOf(bundle, environment);
                assertEquals("The healthy endpoint's answer must be merged",
                        Status.SUCCESS.getCode(), endpoints.get(healthy.getId()).getStatus());
                assertEquals("An in-flight endpoint with no usable key must be recorded as failed",
                        Status.FAILED_TO_PUBLISH.getCode(), endpoints.get(keyless.getId()).getStatus());
                assertEquals("An endpoint with no usable key must keep a final result",
                        Status.SUCCESS.getCode(), endpoints.get(keylessDone.getId()).getStatus());
                assertEquals("Endpoints with no usable key must not be asked",
                        0, refusingStub.requests());
            } finally {
                cleanUpAudit(bundle);
                APILocator.getPublisherEndPointAPI().deleteEndPointById(keyless.getId());
                APILocator.getPublisherEndPointAPI().deleteEndPointById(keylessDone.getId());
                PublisherTestUtil.cleanBundleEndpointEnv(bundle, healthy, environment);
            }
        }
    }

    /**
     * Method to test: {@link PublisherQueueJob#execute}, across two runs.
     * <p>
     * Given scenario: a bundle was sent to one endpoint. In the first run the endpoint's key cannot
     * be loaded, so the poll records the endpoint as failed and the bundle as failed to all groups,
     * which leaves it in the list of bundles to send. Then the key is restored, and in the next full
     * run the receiver answers that it is still installing the bundle.
     * <p>
     * Expected result: the job reads its list of bundles before it polls, but checks the status
     * again after the poll, so the bundle is not uploaded a second time while the receiver is still
     * installing it. The bundle and the endpoint show {@link Status#PUBLISHING_BUNDLE}.
     */
    @Test
    public void test_execute_keyRestoredWhileReceiverInstalls_bundleIsNotSentAgain() throws Exception {
        final PublishAuditHistory remote = new PublishAuditHistory();
        remote.addOrUpdateEndpoint("127.0.0.1", "127.0.0.1", endpointDetail(Status.PUBLISHING_BUNDLE, "installing"));

        try (AuditStub receiver = new AuditStub(list(remote.getSerialized()))) {
            final User user = TestUserUtils.getAdminUser();
            final Contentlet contentlet = new ContentletDataGen(new ContentTypeDataGen().nextPersisted())
                    .nextPersisted();
            final Environment environment = PublisherTestUtil.createEnvironment(user, true);
            final PublishingEndPoint endpoint = PublisherTestUtil.createEndpoint(environment);
            final StringBuilder workingKey = endpoint.getAuthKey();
            endpoint.setPort(String.valueOf(receiver.port()));
            endpoint.setAuthKey(new StringBuilder(PublicEncryptionFactory.encryptString("   ")));
            APILocator.getPublisherEndPointAPI().updateEndPoint(endpoint);
            final Bundle bundle = PublisherTestUtil.createBundle("bundle-" + System.nanoTime(), user, environment);
            try {
                PublisherAPI.getInstance().addContentsToPublish(
                        list(contentlet.getIdentifier()), bundle.getId(), new Date(), user);
                seedAudit(bundle, environment, Map.of(endpoint.getId(), Status.BUNDLE_SENT_SUCCESSFULLY));

                // Run N: the key cannot be loaded, so the endpoint is not asked and is failed
                invokeUpdateAuditStatus();
                assertEquals(Status.FAILED_TO_SEND_TO_ALL_GROUPS, statusOf(bundle.getId()));
                assertTrue("The failed bundle must be in the list of bundles to send",
                        isBundleQueued(bundle.getId()));

                // The key is back, and the receiver is still installing the first copy
                endpoint.setAuthKey(workingKey);
                APILocator.getPublisherEndPointAPI().updateEndPoint(endpoint);

                // Run N+1: the full job, which reads its bundle list before polling
                runJobOnce();

                assertEquals("The receiver must be asked for the bundle status", 1, receiver.requests());
                assertEquals("A bundle the receiver is still installing must not be sent again",
                        0, receiver.uploads());
                assertEquals(Status.PUBLISHING_BUNDLE, statusOf(bundle.getId()));
                assertEquals(Status.PUBLISHING_BUNDLE.getCode(),
                        endpointsOf(bundle, environment).get(endpoint.getId()).getStatus());
            } finally {
                cleanUpAudit(bundle);
                PublisherAPI.getInstance().deleteElementsFromPublishQueueTable(bundle.getId());
                PublisherTestUtil.cleanBundleEndpointEnv(bundle, endpoint, environment);
            }
        }
    }

    /**
     * Method to test: {@link PublisherQueueJob#execute}
     * <p>
     * Given scenario: a bundle failed to reach the only endpoint its audit tracks. That endpoint was
     * then deleted and a replacement added to the same environment, so the poll has no endpoint
     * left to ask.
     * <p>
     * Expected result: with nothing to aggregate the bundle is marked failed, instead of reading
     * as "publishing on all endpoints", so the re-check after the poll does not skip the bundle and
     * the retry goes to the replacement endpoint.
     */
    @Test
    public void test_execute_trackedEndpointDeleted_retryGoesToReplacement() throws Exception {
        try (AuditStub receiver = new AuditStub(List.of())) {
            final User user = TestUserUtils.getAdminUser();
            final Contentlet contentlet = new ContentletDataGen(new ContentTypeDataGen().nextPersisted())
                    .nextPersisted();
            final Environment environment = PublisherTestUtil.createEnvironment(user, true);
            final PublishingEndPoint replacement = PublisherTestUtil.createEndpoint(environment);
            replacement.setPort(String.valueOf(receiver.port()));
            APILocator.getPublisherEndPointAPI().updateEndPoint(replacement);
            final Bundle bundle = PublisherTestUtil.createBundle("bundle-" + System.nanoTime(), user, environment);
            try {
                PublisherAPI.getInstance().addContentsToPublish(
                        list(contentlet.getIdentifier()), bundle.getId(), new Date(), user);
                // The audit tracks an endpoint that no longer exists
                seedAudit(bundle, environment, Map.of(java.util.UUID.randomUUID().toString(), Status.FAILED_TO_SENT));
                final PublishAuditHistory history = APILocator.getPublishAuditAPI()
                        .getPublishAuditStatus(bundle.getId()).getStatusPojo();
                APILocator.getPublishAuditAPI().updatePublishAuditStatus(bundle.getId(),
                        Status.FAILED_TO_SEND_TO_ALL_GROUPS, history);
                assertTrue("The failed bundle must be in the list of bundles to send",
                        isBundleQueued(bundle.getId()));

                runJobOnce();

                assertEquals("The retry must be sent to the replacement endpoint", 1, receiver.uploads());
            } finally {
                cleanUpAudit(bundle);
                PublisherAPI.getInstance().deleteElementsFromPublishQueueTable(bundle.getId());
                PublisherTestUtil.cleanBundleEndpointEnv(bundle, replacement, environment);
            }
        }
    }

    /**
     * Method to test: {@link PublisherQueueJob#execute}
     * <p>
     * Given scenario: a bundle was sent to the only endpoint its audit tracks and is waiting for
     * that endpoint's answer. The endpoint was then deleted and a replacement added to the same
     * environment, so the poll has no endpoint left to ask.
     * <p>
     * Expected result: the audit pass marks the bundle failed, since its in-flight status keeps it
     * out of the list of bundles to send, and the same run, which reads that list again after the
     * pass, sends the retry to the replacement.
     */
    @Test
    public void test_execute_inFlightTrackedEndpointDeleted_retryGoesToReplacement() throws Exception {
        try (AuditStub receiver = new AuditStub(List.of())) {
            final User user = TestUserUtils.getAdminUser();
            final Contentlet contentlet = new ContentletDataGen(new ContentTypeDataGen().nextPersisted())
                    .nextPersisted();
            final Environment environment = PublisherTestUtil.createEnvironment(user, true);
            final PublishingEndPoint replacement = PublisherTestUtil.createEndpoint(environment);
            replacement.setPort(String.valueOf(receiver.port()));
            APILocator.getPublisherEndPointAPI().updateEndPoint(replacement);
            final Bundle bundle = PublisherTestUtil.createBundle("bundle-" + System.nanoTime(), user, environment);
            try {
                PublisherAPI.getInstance().addContentsToPublish(
                        list(contentlet.getIdentifier()), bundle.getId(), new Date(), user);
                // The audit tracks an endpoint that no longer exists, still waiting for its answer
                seedAudit(bundle, environment,
                        Map.of(java.util.UUID.randomUUID().toString(), Status.BUNDLE_SENT_SUCCESSFULLY));
                final PublishAuditHistory history = APILocator.getPublishAuditAPI()
                        .getPublishAuditStatus(bundle.getId()).getStatusPojo();
                APILocator.getPublishAuditAPI().updatePublishAuditStatus(bundle.getId(),
                        Status.BUNDLE_SENT_SUCCESSFULLY, history);
                assertFalse("An in-flight bundle must not be in the list of bundles to send",
                        isBundleQueued(bundle.getId()));

                runJobOnce();

                assertEquals("The retry must be sent to the replacement endpoint", 1, receiver.uploads());
                assertEquals("The pass and the send each count an attempt", 3,
                        APILocator.getPublishAuditAPI().getPublishAuditStatus(bundle.getId())
                                .getStatusPojo().getNumTries());
            } finally {
                cleanUpAudit(bundle);
                PublisherAPI.getInstance().deleteElementsFromPublishQueueTable(bundle.getId());
                PublisherTestUtil.cleanBundleEndpointEnv(bundle, replacement, environment);
            }
        }
    }

    /**
     * Method to test: {@link PublisherQueueJob} audit-status pass on a receiver.
     * <p>
     * Given scenario: this server received a bundle that is still being imported. Its audit tracks
     * the server that sent it, which this server holds as a sending endpoint, so the pass has no
     * receiving endpoint to ask. A received bundle has no publishing-queue rows here.
     * <p>
     * Expected result: the bundle keeps {@link Status#RECEIVED_BUNDLE}. Marking it failed is only
     * for a bundle this server sends, whose endpoints were all deleted or switched to sending.
     */
    @Test
    public void test_updateAuditStatus_receivedBundle_keepsItsStatus() throws Exception {
        final User user = TestUserUtils.getAdminUser();
        final Environment environment = PublisherTestUtil.createEnvironment(user, true);
        final PublishingEndPoint sender = PublisherTestUtil.createEndpoint(environment);
        sender.setSending(true);
        APILocator.getPublisherEndPointAPI().updateEndPoint(sender);
        final Bundle bundle = PublisherTestUtil.createBundle("bundle-" + System.nanoTime(), user, environment);
        try {
            seedAudit(bundle, environment, Map.of(sender.getId(), Status.RECEIVED_BUNDLE));
            APILocator.getPublishAuditAPI().updatePublishAuditStatus(bundle.getId(),
                    Status.RECEIVED_BUNDLE,
                    APILocator.getPublishAuditAPI().getPublishAuditStatus(bundle.getId()).getStatusPojo());

            invokeUpdateAuditStatus();

            assertEquals("A bundle this server is importing must keep its status",
                    Status.RECEIVED_BUNDLE, statusOf(bundle.getId()));
        } finally {
            cleanUpAudit(bundle);
            PublisherTestUtil.cleanBundleEndpointEnv(bundle, sender, environment);
        }
    }

    /**
     * Method to test: {@link PublisherQueueJob#execute} for a bundle pushed again after it used up
     * its attempts.
     * <p>
     * Given scenario: the bundle failed to reach its endpoint and its audit already counts
     * {@link PublisherQueueJob#MAX_NUM_TRIES} attempts. It still has queue rows, scheduled for
     * later, and the owner pushes it again for now through
     * {@link PublisherAPI#publishBundleAssets(String, Date)}, so its rows are due.
     * <p>
     * Expected result: the new push starts with fresh attempts, so the run sends the bundle to the
     * endpoint instead of giving it up and deleting the rows.
     */
    @Test
    public void test_execute_exhaustedBundlePushedAgain_isSent() throws Exception {
        try (AuditStub receiver = new AuditStub(List.of())) {
            final User user = TestUserUtils.getAdminUser();
            final Contentlet contentlet = new ContentletDataGen(new ContentTypeDataGen().nextPersisted())
                    .nextPersisted();
            final Environment environment = PublisherTestUtil.createEnvironment(user, true);
            final PublishingEndPoint http = PublisherTestUtil.createEndpoint(environment);
            http.setPort(String.valueOf(receiver.port()));
            APILocator.getPublisherEndPointAPI().updateEndPoint(http);
            final Bundle bundle = PublisherTestUtil.createBundle("bundle-" + System.nanoTime(), user, environment);
            try {
                final Date tomorrow = new Date(System.currentTimeMillis() + 24L * 60 * 60 * 1000);
                PublisherAPI.getInstance().addContentsToPublish(
                        list(contentlet.getIdentifier()), bundle.getId(), tomorrow, user);
                seedAudit(bundle, environment, Map.of(http.getId(), Status.FAILED_TO_SENT));
                final PublishAuditHistory history = APILocator.getPublishAuditAPI()
                        .getPublishAuditStatus(bundle.getId()).getStatusPojo();
                history.setNumTries(PublisherQueueJob.MAX_NUM_TRIES);
                APILocator.getPublishAuditAPI().updatePublishAuditStatus(bundle.getId(),
                        Status.FAILED_TO_SEND_TO_ALL_GROUPS, history);

                PublisherAPI.getInstance().publishBundleAssets(bundle.getId(),
                        new Date(System.currentTimeMillis() - 1000));
                assertTrue("The push scheduled again must be due", isBundleQueued(bundle.getId()));

                runJobOnce();

                assertEquals("The bundle pushed again must be sent", 1, receiver.uploads());
                assertNotEquals("The bundle pushed again must not be given up",
                        Status.FAILED_TO_PUBLISH, statusOf(bundle.getId()));
            } finally {
                cleanUpAudit(bundle);
                PublisherAPI.getInstance().deleteElementsFromPublishQueueTable(bundle.getId());
                PublisherTestUtil.cleanBundleEndpointEnv(bundle, http, environment);
            }
        }
    }

    /**
     * Method to test: {@link PublisherQueueJob} audit-status pass for a bundle that failed to send
     * and was scheduled again for later.
     * <p>
     * Given scenario: the endpoint's key file could not be read, so the send was recorded as
     * {@link Status#FAILED_TO_SENT} (not a receiver refusal) after one attempt. The bundle's queue
     * rows are all scheduled for tomorrow, the key is still unusable, and no bundle is due.
     * <p>
     * Expected result: the passes neither count attempts nor give the bundle up, and its scheduled
     * rows are kept, so the push runs when it is due.
     */
    @Test
    public void test_failedSendScheduledAgain_keepsItsRowsAndAttempts() throws Exception {
        try (AuditStub stub = AuditStub.unauthorized()) {
            final User user = TestUserUtils.getAdminUser();
            final Contentlet contentlet = new ContentletDataGen(new ContentTypeDataGen().nextPersisted())
                    .nextPersisted();
            final Environment environment = PublisherTestUtil.createEnvironment(user, true);
            final PublishingEndPoint keyless = PublisherTestUtil.createEndpoint(environment);
            keyless.setPort(String.valueOf(stub.port()));
            keyless.setAuthKey(new StringBuilder(PublicEncryptionFactory.encryptString("   ")));
            APILocator.getPublisherEndPointAPI().updateEndPoint(keyless);
            final Bundle bundle = PublisherTestUtil.createBundle("bundle-" + System.nanoTime(), user, environment);
            try {
                seedAudit(bundle, environment, Map.of(keyless.getId(), Status.FAILED_TO_SENT));
                APILocator.getPublishAuditAPI().updatePublishAuditStatus(bundle.getId(),
                        Status.FAILED_TO_SEND_TO_ALL_GROUPS,
                        APILocator.getPublishAuditAPI().getPublishAuditStatus(bundle.getId()).getStatusPojo());
                final Date tomorrow = new Date(System.currentTimeMillis() + 24L * 60 * 60 * 1000);
                PublisherAPI.getInstance().addContentsToPublish(
                        list(contentlet.getIdentifier()), bundle.getId(), tomorrow, user);

                for (int pass = 0; pass < PublisherQueueJob.MAX_NUM_TRIES; pass++) {
                    invokeUpdateAuditStatus();
                }

                final PublishAuditStatus audit = APILocator.getPublishAuditAPI()
                        .getPublishAuditStatus(bundle.getId());
                assertEquals("A bundle scheduled again must not be given up",
                        Status.FAILED_TO_SEND_TO_ALL_GROUPS, audit.getStatus());
                assertEquals("Passes before the push is due must not count attempts",
                        1, audit.getStatusPojo().getNumTries());
                assertFalse("The scheduled push must be kept",
                        PublisherAPI.getInstance().getQueueElementsByBundleId(bundle.getId()).isEmpty());
            } finally {
                PublisherAPI.getInstance().deleteElementsFromPublishQueueTable(bundle.getId());
                cleanUpAudit(bundle);
                PublisherTestUtil.cleanBundleEndpointEnv(bundle, keyless, environment);
            }
        }
    }

    /**
     * Method to test: {@link PublisherQueueJob#execute}, across several runs.
     * <p>
     * Given scenario: a bundle is sent and is in flight. While it is, the owner pushes the same
     * bundle again for tomorrow, the way both push endpoints do ({@link PublisherAPI#publishBundleAssets},
     * which re-dates the bundle's queue rows). The receiver then reports the first push installed.
     * Later the scheduled date arrives.
     * <p>
     * Expected result: the success of the first push does not remove the scheduled rows, neither
     * before nor after they come due, and the scheduled push is sent once it is due. Once that
     * second push is confirmed, its rows are removed as usual. Before the fix the success was only
     * aggregated once the rows were due, and the success branch then deleted them, so the scheduled
     * push was never sent.
     */
    @Test
    public void test_execute_bundlePushedAgainWhileInFlight_scheduledPushIsSent() throws Exception {
        final PublishAuditHistory remote = new PublishAuditHistory();
        remote.addOrUpdateEndpoint("127.0.0.1", "127.0.0.1", endpointDetail(Status.SUCCESS, "installed"));

        try (AuditStub receiver = new AuditStub(list(remote.getSerialized()))) {
            final User user = TestUserUtils.getAdminUser();
            final Contentlet contentlet = new ContentletDataGen(new ContentTypeDataGen().nextPersisted())
                    .nextPersisted();
            final Environment environment = PublisherTestUtil.createEnvironment(user, true);
            final PublishingEndPoint endpoint = PublisherTestUtil.createEndpoint(environment);
            endpoint.setPort(String.valueOf(receiver.port()));
            APILocator.getPublisherEndPointAPI().updateEndPoint(endpoint);
            final Bundle bundle = PublisherTestUtil.createBundle("bundle-" + System.nanoTime(), user, environment);
            try {
                PublisherAPI.getInstance().addContentsToPublish(
                        list(contentlet.getIdentifier()), bundle.getId(), new Date(), user);

                runJobOnce();
                assertEquals("The first push must be sent", 1, receiver.uploads());
                assertEquals(Status.BUNDLE_SENT_SUCCESSFULLY, statusOf(bundle.getId()));

                final Date tomorrow = new Date(System.currentTimeMillis() + 24L * 60 * 60 * 1000);
                PublisherAPI.getInstance().publishBundleAssets(bundle.getId(), tomorrow);

                // The receiver reports the first push installed while the second is scheduled
                runJobOnce();
                assertFalse("The success of the first push must not remove the scheduled rows",
                        PublisherAPI.getInstance().getQueueElementsByBundleId(bundle.getId()).isEmpty());
                assertEquals("The scheduled push is not due yet", 1, receiver.uploads());

                // The scheduled date arrives (now, which is after the first send started)
                new DotConnect().setSQL("UPDATE publishing_queue SET publish_date = ? WHERE bundle_id = ?")
                        .addParam(new Date())
                        .addParam(bundle.getId())
                        .loadResult();
                runJobOnce();
                runJobOnce();
                assertEquals("The scheduled push must be sent once it is due", 2, receiver.uploads());

                // The receiver confirms the second push too, which ends the bundle as usual
                runJobOnce();
                assertEquals(Status.SUCCESS, statusOf(bundle.getId()));
                assertTrue("A confirmed push must leave no queue rows",
                        PublisherAPI.getInstance().getQueueElementsByBundleId(bundle.getId()).isEmpty());
                assertEquals("A confirmed push must not be sent again", 2, receiver.uploads());
            } finally {
                cleanUpAudit(bundle);
                PublisherAPI.getInstance().deleteElementsFromPublishQueueTable(bundle.getId());
                PublisherTestUtil.cleanBundleEndpointEnv(bundle, endpoint, environment);
            }
        }
    }

    /**
     * Method to test: {@link PublisherAPI#publishBundleAssets(String, Date)}, which starts the bundle's
     * attempts again from zero, run while the queue job is saving the same bundle's audit.
     * <p>
     * Given scenario: a failed bundle with two attempts. The job's audit pass has saved a new status
     * and endpoint result for it (the receiver says it is installing) but has not committed yet, and
     * holds the audit row. The owner pushes the bundle again at that moment. The push request reads
     * the audit row before the job commits.
     * <p>
     * Expected result: the push waits for the job and starts the attempts again from the job's row,
     * so the status and endpoint result the job saved are kept and the attempts are zero. Before the
     * fix the push wrote back the row it had read, which put back the old status and endpoint result.
     */
    @Test
    public void test_pushAgain_whileAuditPassSavesTheBundle_keepsTheJobsResultAndResetsAttempts() throws Exception {
        final User user = TestUserUtils.getAdminUser();
        final Contentlet contentlet = new ContentletDataGen(new ContentTypeDataGen().nextPersisted())
                .nextPersisted();
        final Environment environment = PublisherTestUtil.createEnvironment(user, true);
        final PublishingEndPoint endpoint = PublisherTestUtil.createEndpoint(environment);
        final Bundle bundle = PublisherTestUtil.createBundle("bundle-" + System.nanoTime(), user, environment);
        try {
            final Date tomorrow = new Date(System.currentTimeMillis() + 24L * 60 * 60 * 1000);
            PublisherAPI.getInstance().addContentsToPublish(
                    list(contentlet.getIdentifier()), bundle.getId(), tomorrow, user);
            seedAudit(bundle, environment, Map.of(endpoint.getId(), Status.FAILED_TO_PUBLISH));
            final PublishAuditHistory failed = APILocator.getPublishAuditAPI()
                    .getPublishAuditStatus(bundle.getId()).getStatusPojo();
            failed.setNumTries(2);
            APILocator.getPublishAuditAPI().updatePublishAuditStatus(bundle.getId(),
                    Status.FAILED_TO_SEND_TO_ALL_GROUPS, failed);

            // What the audit pass saves: the receiver is installing the bundle, attempts unchanged
            final PublishAuditHistory jobResult = APILocator.getPublishAuditAPI()
                    .getPublishAuditStatus(bundle.getId()).getStatusPojo();
            jobResult.addOrUpdateEndpoint(environment.getId(), endpoint.getId(),
                    endpointDetail(Status.PUBLISHING_BUNDLE, "installing"));

            final AtomicReference<Throwable> pushError = new AtomicReference<>();
            final Thread pushAgain = new Thread(() -> {
                try {
                    PublisherAPI.getInstance().publishBundleAssets(bundle.getId(), tomorrow);
                } catch (final Throwable e) {
                    pushError.set(e);
                } finally {
                    DbConnectionFactory.closeSilently();
                }
            });

            HibernateUtil.startTransaction();
            try {
                APILocator.getPublishAuditAPI().updatePublishAuditStatus(bundle.getId(),
                        Status.PUBLISHING_BUNDLE, jobResult);
                pushAgain.start();
                awaitBlockedByThisTransaction();
                HibernateUtil.closeAndCommitTransaction();
            } catch (final Exception e) {
                HibernateUtil.rollbackTransaction();
                throw e;
            } finally {
                HibernateUtil.closeSessionSilently();
            }
            pushAgain.join(30_000);
            assertFalse("The push request must finish", pushAgain.isAlive());
            assertNull("The push request must not fail", pushError.get());

            final PublishAuditStatus audit = APILocator.getPublishAuditAPI().getPublishAuditStatus(bundle.getId());
            assertEquals("The status the job saved must be kept", Status.PUBLISHING_BUNDLE, audit.getStatus());
            assertEquals("The endpoint result the job saved must be kept", Status.PUBLISHING_BUNDLE.getCode(),
                    audit.getStatusPojo().getEndpointsMap().get(environment.getId()).get(endpoint.getId()).getStatus());
            assertEquals("Pushing again must start the attempts from zero", 0, audit.getStatusPojo().getNumTries());
        } finally {
            cleanUpAudit(bundle);
            PublisherAPI.getInstance().deleteElementsFromPublishQueueTable(bundle.getId());
            PublisherTestUtil.cleanBundleEndpointEnv(bundle, endpoint, environment);
        }
    }

    /**
     * Method to test: {@link PublisherQueueJob} audit-status pass, while the owner pushes the bundle
     * again through {@link PublisherAPI#publishBundleAssets(String, Date)}.
     * <p>
     * Given scenario: a failed bundle has used all its attempts and its rows are scheduled for
     * tomorrow. The audit pass reads it and asks the receiver, which still reports it failed. While
     * the receiver is answering, the owner pushes the bundle again for now, which starts its attempts
     * from zero and makes its rows due.
     * <p>
     * Expected result: the pass counts from the attempts the push started again, not from the ones it
     * read before asking the receiver, so the bundle is not given up and the push made again keeps its
     * queue rows. Before the fix the pass wrote back the attempts it had read, gave the bundle up and
     * deleted the new push.
     */
    @Test
    public void test_pushAgain_whileAuditPassPollsTheReceiver_isNotGivenUp() throws Exception {
        final PublishAuditHistory remote = new PublishAuditHistory();
        remote.addOrUpdateEndpoint("127.0.0.1", "127.0.0.1", endpointDetail(Status.FAILED_TO_PUBLISH, "failed"));

        try (AuditStub receiver = new AuditStub(list(remote.getSerialized()))) {
            final User user = TestUserUtils.getAdminUser();
            final Contentlet contentlet = new ContentletDataGen(new ContentTypeDataGen().nextPersisted())
                    .nextPersisted();
            final Environment environment = PublisherTestUtil.createEnvironment(user, true);
            final PublishingEndPoint endpoint = PublisherTestUtil.createEndpoint(environment);
            endpoint.setPort(String.valueOf(receiver.port()));
            APILocator.getPublisherEndPointAPI().updateEndPoint(endpoint);
            final Bundle bundle = PublisherTestUtil.createBundle("bundle-" + System.nanoTime(), user, environment);
            try {
                final Date tomorrow = new Date(System.currentTimeMillis() + 24L * 60 * 60 * 1000);
                PublisherAPI.getInstance().addContentsToPublish(
                        list(contentlet.getIdentifier()), bundle.getId(), tomorrow, user);
                seedAudit(bundle, environment, Map.of(endpoint.getId(), Status.FAILED_TO_PUBLISH));
                final PublishAuditHistory exhausted = APILocator.getPublishAuditAPI()
                        .getPublishAuditStatus(bundle.getId()).getStatusPojo();
                exhausted.setNumTries(PublisherQueueJob.MAX_NUM_TRIES);
                APILocator.getPublishAuditAPI().updatePublishAuditStatus(bundle.getId(),
                        Status.FAILED_TO_SEND_TO_ALL_GROUPS, exhausted);

                // The owner pushes the bundle again while the receiver is being asked
                receiver.onPoll(() -> PublisherAPI.getInstance().publishBundleAssets(bundle.getId(),
                        new Date(System.currentTimeMillis() - 1000)));

                invokeUpdateAuditStatus();

                receiver.assertPollHookRan();
                final PublishAuditStatus audit = APILocator.getPublishAuditAPI().getPublishAuditStatus(bundle.getId());
                assertNotEquals("A bundle pushed again must not be given up",
                        Status.FAILED_TO_PUBLISH, audit.getStatus());
                assertTrue("The pass must count from the attempts the push started again, not "
                        + audit.getStatusPojo().getNumTries(),
                        audit.getStatusPojo().getNumTries() < PublisherQueueJob.MAX_NUM_TRIES);
                assertFalse("The push made again must keep its queue rows",
                        PublisherAPI.getInstance().getQueueElementsByBundleId(bundle.getId()).isEmpty());
            } finally {
                cleanUpAudit(bundle);
                PublisherAPI.getInstance().deleteElementsFromPublishQueueTable(bundle.getId());
                PublisherTestUtil.cleanBundleEndpointEnv(bundle, endpoint, environment);
            }
        }
    }

    /**
     * Method to test: {@link PublisherQueueJob#execute}, across runs.
     * <p>
     * Given scenario: a bundle is sent and is in flight. While it is, the owner adds another
     * content to it through {@link PublisherAPI#saveBundleAssets}, as the bundle screens do, which
     * stores the new row with no publish date. The receiver then reports the first push installed.
     * <p>
     * Expected result: the success is recorded, and the added content stays in the bundle until the
     * owner pushes or removes it; it is not sent with the push that already happened.
     */
    @Test
    public void test_execute_assetAddedWhileInFlight_successIsRecordedAndAddedAssetIsKept() throws Exception {
        final PublishAuditHistory remote = new PublishAuditHistory();
        remote.addOrUpdateEndpoint("127.0.0.1", "127.0.0.1", endpointDetail(Status.SUCCESS, "installed"));

        try (AuditStub receiver = new AuditStub(list(remote.getSerialized()))) {
            final User user = TestUserUtils.getAdminUser();
            final ContentType contentType = new ContentTypeDataGen().nextPersisted();
            final Contentlet first = new ContentletDataGen(contentType).nextPersisted();
            final Contentlet added = new ContentletDataGen(contentType).nextPersisted();
            final Environment environment = PublisherTestUtil.createEnvironment(user, true);
            final PublishingEndPoint endpoint = PublisherTestUtil.createEndpoint(environment);
            endpoint.setPort(String.valueOf(receiver.port()));
            APILocator.getPublisherEndPointAPI().updateEndPoint(endpoint);
            final Bundle bundle = PublisherTestUtil.createBundle("bundle-" + System.nanoTime(), user, environment);
            try {
                PublisherAPI.getInstance().addContentsToPublish(
                        list(first.getIdentifier()), bundle.getId(), new Date(), user);
                runJobOnce();
                assertEquals("The first push must be sent", 1, receiver.uploads());
                assertEquals(Status.BUNDLE_SENT_SUCCESSFULLY, statusOf(bundle.getId()));

                PublisherAPI.getInstance().saveBundleAssets(list(added.getIdentifier()), bundle.getId(), user);

                runJobOnce();
                assertEquals("The success of the first push must be recorded",
                        Status.SUCCESS, statusOf(bundle.getId()));
                final List<PublishQueueElement> rows =
                        PublisherAPI.getInstance().getQueueElementsByBundleId(bundle.getId());
                assertTrue("The added content must stay in the bundle until it is pushed",
                        rows.stream().anyMatch(row -> added.getIdentifier().equals(row.getAsset())));
                assertFalse("The content of the confirmed push must leave the queue",
                        rows.stream().anyMatch(row -> first.getIdentifier().equals(row.getAsset())));
                runJobOnce();
                assertEquals("Content added but not pushed must not be sent", 1, receiver.uploads());
            } finally {
                cleanUpAudit(bundle);
                PublisherAPI.getInstance().deleteElementsFromPublishQueueTable(bundle.getId());
                PublisherTestUtil.cleanBundleEndpointEnv(bundle, endpoint, environment);
            }
        }
    }

    /**
     * Method to test: {@link PublisherQueueJob#execute}, across runs.
     * <p>
     * Given scenario: a bundle is sent and is in flight. While it is, the owner adds another content
     * to it (a row with no publish date, see {@link PublisherAPI#saveBundleAssets}) and removes the
     * content that was sent, so the bundle's only queue row is undated. The receiver then reports
     * the first push installed.
     * <p>
     * Expected result: the success of the push that already happened is recorded, and the added
     * content stays in the bundle. Before the fix the pass read the undated row as a push scheduled
     * for later and kept the in-flight status, so the result was never recorded.
     */
    @Test
    public void test_execute_onlyUndatedRowsLeftWhileInFlight_successIsRecorded() throws Exception {
        final PublishAuditHistory remote = new PublishAuditHistory();
        remote.addOrUpdateEndpoint("127.0.0.1", "127.0.0.1", endpointDetail(Status.SUCCESS, "installed"));

        try (AuditStub receiver = new AuditStub(list(remote.getSerialized()))) {
            final User user = TestUserUtils.getAdminUser();
            final ContentType contentType = new ContentTypeDataGen().nextPersisted();
            final Contentlet first = new ContentletDataGen(contentType).nextPersisted();
            final Contentlet added = new ContentletDataGen(contentType).nextPersisted();
            final Environment environment = PublisherTestUtil.createEnvironment(user, true);
            final PublishingEndPoint endpoint = PublisherTestUtil.createEndpoint(environment);
            endpoint.setPort(String.valueOf(receiver.port()));
            APILocator.getPublisherEndPointAPI().updateEndPoint(endpoint);
            final Bundle bundle = PublisherTestUtil.createBundle("bundle-" + System.nanoTime(), user, environment);
            try {
                PublisherAPI.getInstance().addContentsToPublish(
                        list(first.getIdentifier()), bundle.getId(), new Date(), user);
                runJobOnce();
                assertEquals("The first push must be sent", 1, receiver.uploads());
                assertEquals(Status.BUNDLE_SENT_SUCCESSFULLY, statusOf(bundle.getId()));

                PublisherAPI.getInstance().saveBundleAssets(list(added.getIdentifier()), bundle.getId(), user);
                PublisherAPI.getInstance().deleteElementFromPublishQueueTableAndAuditStatus(
                        first.getIdentifier(), bundle.getId());

                runJobOnce();
                assertEquals("The success of the push that already happened must be recorded",
                        Status.SUCCESS, statusOf(bundle.getId()));
                assertTrue("The added content must stay in the bundle until it is pushed",
                        PublisherAPI.getInstance().getQueueElementsByBundleId(bundle.getId()).stream()
                                .anyMatch(row -> added.getIdentifier().equals(row.getAsset())));
                assertEquals("Content added but not pushed must not be sent", 1, receiver.uploads());
            } finally {
                cleanUpAudit(bundle);
                PublisherAPI.getInstance().deleteElementsFromPublishQueueTable(bundle.getId());
                PublisherTestUtil.cleanBundleEndpointEnv(bundle, endpoint, environment);
            }
        }
    }

    /**
     * Method to test: {@link PublisherAPI#publishBundleAssets(String, Date)}, run while the queue
     * job's audit pass holds the same bundle's audit row.
     * <p>
     * Given scenario: the audit pass has locked the bundle's audit row (as it does before deciding
     * a status) and is about to remove the rows a confirmed send delivered. The owner pushes the
     * bundle again at that moment.
     * <p>
     * Expected result: the push waits for the audit pass and both finish. Before the fix the push
     * updated the queue rows first and then waited for the audit row, while the audit pass held the
     * audit row and waited for those queue rows, and the database ended one of them with
     * {@code deadlock detected}.
     */
    @Test
    public void test_pushAgain_whileAuditPassRemovesTheSentRows_bothFinish() throws Exception {
        final User user = TestUserUtils.getAdminUser();
        final Contentlet contentlet = new ContentletDataGen(new ContentTypeDataGen().nextPersisted())
                .nextPersisted();
        final Environment environment = PublisherTestUtil.createEnvironment(user, true);
        final PublishingEndPoint endpoint = PublisherTestUtil.createEndpoint(environment);
        final Bundle bundle = PublisherTestUtil.createBundle("bundle-" + System.nanoTime(), user, environment);
        try {
            PublisherAPI.getInstance().addContentsToPublish(
                    list(contentlet.getIdentifier()), bundle.getId(), new Date(), user);
            seedAudit(bundle, environment, Map.of(endpoint.getId(), Status.SUCCESS));

            final AtomicReference<Throwable> pushError = new AtomicReference<>();
            final Thread pushAgain = new Thread(() -> {
                try {
                    PublisherAPI.getInstance().publishBundleAssets(bundle.getId(), new Date());
                } catch (final Throwable e) {
                    pushError.set(e);
                } finally {
                    DbConnectionFactory.closeSilently();
                }
            });

            Throwable auditPassError = null;
            HibernateUtil.startTransaction();
            try {
                APILocator.getPublishAuditAPI().getPublishAuditStatusForUpdate(bundle.getId());
                pushAgain.start();
                awaitBlockedByThisTransaction();
                // What the success branch does while the pass still holds the audit row
                PublisherAPI.getInstance().deleteSentElementsFromPublishQueueTable(bundle.getId(), new Date());
                HibernateUtil.closeAndCommitTransaction();
            } catch (final Exception e) {
                auditPassError = e;
                HibernateUtil.rollbackTransaction();
            } finally {
                HibernateUtil.closeSessionSilently();
            }
            pushAgain.join(30_000);
            assertFalse("The push request must finish", pushAgain.isAlive());
            assertNull("The audit pass must not fail: " + auditPassError, auditPassError);
            assertNull("The push request must not fail: " + pushError.get(), pushError.get());
        } finally {
            cleanUpAudit(bundle);
            PublisherAPI.getInstance().deleteElementsFromPublishQueueTable(bundle.getId());
            PublisherTestUtil.cleanBundleEndpointEnv(bundle, endpoint, environment);
        }
    }

    /**
     * Method to test: {@link PublisherQueueJob#execute}, across runs.
     * <p>
     * Given scenario: the job reads a bundle's queue rows to build it. Before the bundle is built,
     * the owner adds a content to the bundle and pushes it again for now, so the added content's
     * row is dated before the bundle is built but was not read with the others. The receiver then
     * reports the first send installed.
     * <p>
     * Expected result: the push made again keeps its rows after the success and is sent in the
     * run that records the success. Before the
     * fix the success removed every row dated up to the moment the bundle was built, including the
     * added content that was never sent.
     */
    @Test
    public void test_execute_pushedAgainWhileBundleIsBuilt_addedContentIsSent() throws Exception {
        final PublishAuditHistory remote = new PublishAuditHistory();
        remote.addOrUpdateEndpoint("127.0.0.1", "127.0.0.1", endpointDetail(Status.SUCCESS, "installed"));

        try (AuditStub receiver = new AuditStub(list(remote.getSerialized()))) {
            final User user = TestUserUtils.getAdminUser();
            final ContentType contentType = new ContentTypeDataGen().nextPersisted();
            final Contentlet first = new ContentletDataGen(contentType).nextPersisted();
            final Contentlet added = new ContentletDataGen(contentType).nextPersisted();
            final Environment environment = PublisherTestUtil.createEnvironment(user, true);
            final PublishingEndPoint endpoint = PublisherTestUtil.createEndpoint(environment);
            endpoint.setPort(String.valueOf(receiver.port()));
            APILocator.getPublisherEndPointAPI().updateEndPoint(endpoint);
            final Bundle bundle = PublisherTestUtil.createBundle("bundle-" + System.nanoTime(), user, environment);
            try {
                PublisherAPI.getInstance().addContentsToPublish(
                        list(first.getIdentifier()), bundle.getId(), new Date(), user);

                // The job looks up the bundle's publishers after it has read the queue rows and
                // before the bundle is built: the owner pushes again at that point
                final EnvironmentAPI realEnvironmentAPI = APILocator.getEnvironmentAPI();
                final EnvironmentAPI environmentAPI = Mockito.mock(EnvironmentAPI.class,
                        AdditionalAnswers.delegatesTo(realEnvironmentAPI));
                final AtomicBoolean pushedAgain = new AtomicBoolean();
                Mockito.doAnswer(invocation -> {
                    if (bundle.getId().equals(invocation.getArgument(0)) && pushedAgain.compareAndSet(false, true)) {
                        // the push is dated after the job read the rows
                        Thread.sleep(5);
                        PublisherAPI.getInstance().saveBundleAssets(list(added.getIdentifier()), bundle.getId(), user);
                        PublisherAPI.getInstance().publishBundleAssets(bundle.getId(), new Date());
                    }
                    return realEnvironmentAPI.findEnvironmentsByBundleId(invocation.getArgument(0));
                }).when(environmentAPI).findEnvironmentsByBundleId(Mockito.anyString());
                final PublisherQueueJob job = new PublisherQueueJob();
                final Field environmentAPIField = PublisherQueueJob.class.getDeclaredField("environmentAPI");
                environmentAPIField.setAccessible(true);
                environmentAPIField.set(job, environmentAPI);

                runJobOnce(job);
                assertTrue("The push made again must happen while the bundle is built", pushedAgain.get());
                assertEquals("The first push must be sent", 1, receiver.uploads());

                // The receiver reports the first send installed; the push made again is then due
                // and the same run sends it
                runJobOnce();
                assertTrue("The added content, which the first send did not have, must stay queued",
                        PublisherAPI.getInstance().getQueueElementsByBundleId(bundle.getId()).stream()
                                .anyMatch(row -> added.getIdentifier().equals(row.getAsset())));
                assertEquals("The push made again, with the added content, must be sent",
                        2, receiver.uploads());
            } finally {
                cleanUpAudit(bundle);
                PublisherAPI.getInstance().deleteElementsFromPublishQueueTable(bundle.getId());
                PublisherTestUtil.cleanBundleEndpointEnv(bundle, endpoint, environment);
            }
        }
    }

    /**
     * Method to test: {@link PublisherQueueJob#execute}, across runs.
     * <p>
     * Given scenario: a bundle was sent, and the owner then added a content to it, which is not
     * pushed (a row with no publish date). The bundle is due for a retry: its status is
     * {@link Status#FAILED_TO_SEND_TO_ALL_GROUPS}, as the pass records when it cannot ask the
     * receiver, and its sent row is due. In the next run the receiver reports the first send
     * installed, so the pass records the success and removes the sent row.
     * <p>
     * Expected result: the same run does not send the bundle again, since nothing of it is due
     * any more, and the added content stays in the queue. Before the fix the run sent from the list
     * of due bundles it read before the pass, and uploaded the content that was never pushed.
     */
    @Test
    public void test_execute_retryConfirmedByThePass_undatedContentIsNotSent() throws Exception {
        final PublishAuditHistory remote = new PublishAuditHistory();
        remote.addOrUpdateEndpoint("127.0.0.1", "127.0.0.1", endpointDetail(Status.SUCCESS, "installed"));

        try (AuditStub receiver = new AuditStub(list(remote.getSerialized()))) {
            final User user = TestUserUtils.getAdminUser();
            final ContentType contentType = new ContentTypeDataGen().nextPersisted();
            final Contentlet first = new ContentletDataGen(contentType).nextPersisted();
            final Contentlet added = new ContentletDataGen(contentType).nextPersisted();
            final Environment environment = PublisherTestUtil.createEnvironment(user, true);
            final PublishingEndPoint endpoint = PublisherTestUtil.createEndpoint(environment);
            endpoint.setPort(String.valueOf(receiver.port()));
            APILocator.getPublisherEndPointAPI().updateEndPoint(endpoint);
            final Bundle bundle = PublisherTestUtil.createBundle("bundle-" + System.nanoTime(), user, environment);
            try {
                PublisherAPI.getInstance().addContentsToPublish(
                        list(first.getIdentifier()), bundle.getId(), new Date(), user);
                runJobOnce();
                assertEquals("The first push must be sent", 1, receiver.uploads());

                PublisherAPI.getInstance().saveBundleAssets(list(added.getIdentifier()), bundle.getId(), user);
                APILocator.getPublishAuditAPI().updatePublishAuditStatus(bundle.getId(),
                        Status.FAILED_TO_SEND_TO_ALL_GROUPS,
                        APILocator.getPublishAuditAPI().getPublishAuditStatus(bundle.getId()).getStatusPojo());
                assertTrue("The bundle must be due for a retry", isBundleQueued(bundle.getId()));

                runJobOnce();
                assertEquals("The success of the first send must be recorded",
                        Status.SUCCESS, statusOf(bundle.getId()));
                assertEquals("Content added but not pushed must not be sent", 1, receiver.uploads());
                assertTrue("The added content must stay in the bundle until it is pushed",
                        PublisherAPI.getInstance().getQueueElementsByBundleId(bundle.getId()).stream()
                                .anyMatch(row -> added.getIdentifier().equals(row.getAsset())));
            } finally {
                cleanUpAudit(bundle);
                PublisherAPI.getInstance().deleteElementsFromPublishQueueTable(bundle.getId());
                PublisherTestUtil.cleanBundleEndpointEnv(bundle, endpoint, environment);
            }
        }
    }

    /**
     * Method to test: {@link PublisherQueueJob} audit-status pass, while the owner pushes the bundle
     * again through {@link PublisherAPI#publishBundleAssets(String, Date)}.
     * <p>
     * Given scenario: a bundle is in flight with one attempt counted. The audit pass reads it and
     * asks the receiver, which says it is still installing. While the receiver answers, the owner
     * pushes the bundle again for tomorrow, which is the only change a push makes to the audit row
     * (its attempts start again from zero).
     * <p>
     * Expected result: the pass saves the status the row has after the push, the attempts the push
     * set and the endpoint result the receiver gave; nothing the push wrote is replaced by the row
     * the pass read before asking the receiver.
     */
    @Test
    public void test_pushAgain_whileAuditPassPollsTheReceiver_keepsWhatThePushWrote() throws Exception {
        final PublishAuditHistory remote = new PublishAuditHistory();
        remote.addOrUpdateEndpoint("127.0.0.1", "127.0.0.1", endpointDetail(Status.PUBLISHING_BUNDLE, "installing"));

        try (AuditStub receiver = new AuditStub(list(remote.getSerialized()))) {
            final User user = TestUserUtils.getAdminUser();
            final Contentlet contentlet = new ContentletDataGen(new ContentTypeDataGen().nextPersisted())
                    .nextPersisted();
            final Environment environment = PublisherTestUtil.createEnvironment(user, true);
            final PublishingEndPoint endpoint = PublisherTestUtil.createEndpoint(environment);
            endpoint.setPort(String.valueOf(receiver.port()));
            APILocator.getPublisherEndPointAPI().updateEndPoint(endpoint);
            final Bundle bundle = PublisherTestUtil.createBundle("bundle-" + System.nanoTime(), user, environment);
            try {
                PublisherAPI.getInstance().addContentsToPublish(
                        list(contentlet.getIdentifier()), bundle.getId(), new Date(), user);
                seedAudit(bundle, environment, Map.of(endpoint.getId(), Status.BUNDLE_SENT_SUCCESSFULLY));
                final Date tomorrow = new Date(System.currentTimeMillis() + 24L * 60 * 60 * 1000);
                final AtomicReference<PublishAuditStatus> afterPush = new AtomicReference<>();
                receiver.onPoll(() -> {
                    PublisherAPI.getInstance().publishBundleAssets(bundle.getId(), tomorrow);
                    afterPush.set(APILocator.getPublishAuditAPI().getPublishAuditStatus(bundle.getId()));
                });

                invokeUpdateAuditStatus();

                receiver.assertPollHookRan();
                final PublishAuditStatus audit = APILocator.getPublishAuditAPI().getPublishAuditStatus(bundle.getId());
                assertEquals("The status the row has after the push must be kept",
                        afterPush.get().getStatus(), audit.getStatus());
                assertEquals("The attempts the push started again must be kept",
                        0, audit.getStatusPojo().getNumTries());
                assertEquals("The receiver's answer must be recorded", Status.PUBLISHING_BUNDLE.getCode(),
                        endpointsOf(bundle, environment).get(endpoint.getId()).getStatus());
            } finally {
                cleanUpAudit(bundle);
                PublisherAPI.getInstance().deleteElementsFromPublishQueueTable(bundle.getId());
                PublisherTestUtil.cleanBundleEndpointEnv(bundle, endpoint, environment);
            }
        }
    }

    /**
     * Method to test: {@link PublisherQueueJob#execute}, across runs.
     * <p>
     * Given scenario: a bundle is sent and is in flight. While it is, the owner adds another content
     * to it (a row with no publish date, see {@link PublisherAPI#saveBundleAssets}) and removes the
     * content that was sent, so the bundle's only queue row is undated. The receiver then reports
     * that the send failed, and later the bundle runs out of attempts.
     * <p>
     * Expected result: the failure is recorded, and when the bundle is given up the added content,
     * which was never pushed, stays in the bundle. Before the fix the pass read the undated row as a
     * push scheduled for later and kept the in-flight status, so the failure was never recorded.
     */
    @Test
    public void test_execute_onlyUndatedRowsLeftWhileInFlight_failureIsRecordedAndAddedAssetIsKept()
            throws Exception {
        final PublishAuditHistory remote = new PublishAuditHistory();
        remote.addOrUpdateEndpoint("127.0.0.1", "127.0.0.1", endpointDetail(Status.FAILED_TO_PUBLISH, "failed"));

        try (AuditStub receiver = new AuditStub(list(remote.getSerialized()))) {
            final User user = TestUserUtils.getAdminUser();
            final ContentType contentType = new ContentTypeDataGen().nextPersisted();
            final Contentlet first = new ContentletDataGen(contentType).nextPersisted();
            final Contentlet added = new ContentletDataGen(contentType).nextPersisted();
            final Environment environment = PublisherTestUtil.createEnvironment(user, true);
            final PublishingEndPoint endpoint = PublisherTestUtil.createEndpoint(environment);
            endpoint.setPort(String.valueOf(receiver.port()));
            APILocator.getPublisherEndPointAPI().updateEndPoint(endpoint);
            final Bundle bundle = PublisherTestUtil.createBundle("bundle-" + System.nanoTime(), user, environment);
            try {
                PublisherAPI.getInstance().addContentsToPublish(
                        list(first.getIdentifier()), bundle.getId(), new Date(), user);
                runJobOnce();
                assertEquals("The first push must be sent", 1, receiver.uploads());
                assertEquals(Status.BUNDLE_SENT_SUCCESSFULLY, statusOf(bundle.getId()));

                PublisherAPI.getInstance().saveBundleAssets(list(added.getIdentifier()), bundle.getId(), user);
                PublisherAPI.getInstance().deleteElementFromPublishQueueTableAndAuditStatus(
                        first.getIdentifier(), bundle.getId());

                runJobOnce();
                assertEquals("The failure of the push that already happened must be recorded",
                        Status.FAILED_TO_SEND_TO_ALL_GROUPS, statusOf(bundle.getId()));

                // The bundle runs out of attempts
                final PublishAuditHistory exhausted = APILocator.getPublishAuditAPI()
                        .getPublishAuditStatus(bundle.getId()).getStatusPojo();
                exhausted.setNumTries(PublisherQueueJob.MAX_NUM_TRIES);
                APILocator.getPublishAuditAPI().updatePublishAuditStatus(bundle.getId(),
                        Status.FAILED_TO_SEND_TO_ALL_GROUPS, exhausted);
                runJobOnce();
                assertEquals(Status.FAILED_TO_PUBLISH, statusOf(bundle.getId()));
                assertTrue("The added content must stay in the bundle until it is pushed",
                        PublisherAPI.getInstance().getQueueElementsByBundleId(bundle.getId()).stream()
                                .anyMatch(row -> added.getIdentifier().equals(row.getAsset())));
                assertEquals("Content added but not pushed must not be sent", 1, receiver.uploads());
            } finally {
                cleanUpAudit(bundle);
                PublisherAPI.getInstance().deleteElementsFromPublishQueueTable(bundle.getId());
                PublisherTestUtil.cleanBundleEndpointEnv(bundle, endpoint, environment);
            }
        }
    }

    /**
     * Waits until another database session is blocked by a lock this thread's open transaction
     * holds, so a test can let a concurrent request reach that point before committing.
     *
     * @throws Exception no session was blocked within 30 seconds, or the check could not run
     */
    private void awaitBlockedByThisTransaction() throws Exception {
        final long deadline = System.currentTimeMillis() + 30_000L;
        while (System.currentTimeMillis() < deadline) {
            // pg_stat_activity is a snapshot taken once per transaction unless it is cleared
            new DotConnect().setSQL("SELECT pg_stat_clear_snapshot()").loadObjectResults();
            final List<Map<String, Object>> blocked = new DotConnect()
                    .setSQL("SELECT count(*) AS blocked FROM pg_stat_activity"
                            + " WHERE pg_backend_pid() = ANY(pg_blocking_pids(pid))")
                    .loadObjectResults();
            if (Integer.parseInt(blocked.get(0).get("blocked").toString()) > 0) {
                return;
            }
            Thread.sleep(50);
        }
        throw new AssertionError("No other session waited for this transaction's lock within 30 seconds");
    }

    /**
     * Method to test: {@code PublisherQueueJob#getPublishersForBundle}
     * Given scenario: an environment with an {@code awss3}, a {@code static} and an {@code http}
     * endpoint, created in that order (#34434, US4).
     * Expected result: the publishers come back in a fixed order, S3, static, push, so the logs of
     * one bundle read the same on every server, and push runs last: the publisher that runs last
     * sets the overall bundle status, and push sets one the queue job re-checks (a failed endpoint
     * is retried), unlike the final status of the static and S3 publishers.
     */
    @Test
    public void test_getPublishersForBundle_returnsAFixedOrder() throws Exception {
        final PublisherTestUtil.MixedEndpointEnvironment mixed =
                PublisherTestUtil.createMixedEndpointEnvironment(
                        Collections.singletonList(PushPublisher.class), false);
        PublishingEndPoint s3 = null;
        try {
            // The data generator's persist() reads the endpoint back as a static one, which
            // fails for an S3 endpoint, so it is saved directly
            s3 = new StaticPublishingEndPointDataGen()
                    .environment(mixed.environment)
                    .protocol(AWSS3Publisher.PROTOCOL_AWS_S3)
                    .next();
            APILocator.getPublisherEndPointAPI().saveEndPoint(s3);

            final Method method = PublisherQueueJob.class
                    .getDeclaredMethod("getPublishersForBundle", String.class);
            method.setAccessible(true);
            final java.util.Collection<?> publishers =
                    (java.util.Collection<?>) method.invoke(new PublisherQueueJob(), mixed.bundle.getId());

            assertEquals(list(AWSS3Publisher.class, StaticPublisher.class, PushPublisher.class),
                    new java.util.ArrayList<>(publishers));
        } finally {
            if (s3 != null) {
                APILocator.getPublisherEndPointAPI().deleteEndPointById(s3.getId());
            }
            mixed.cleanUp();
        }
    }

    private void assertStatusForTwoStaticEndpoints(final Status first, final Status second,
            final Status expected) throws Exception {
        final User user = TestUserUtils.getAdminUser();
        final Environment environment = PublisherTestUtil.createEnvironment(user, true);
        final PublishingEndPoint one = new StaticPublishingEndPointDataGen().environment(environment)
                .protocol(StaticPublisher.PROTOCOL_STATIC).nextPersisted();
        final PublishingEndPoint two = new StaticPublishingEndPointDataGen().environment(environment)
                .protocol(StaticPublisher.PROTOCOL_STATIC).nextPersisted();
        final Bundle bundle = PublisherTestUtil.createBundle("bundle-" + System.nanoTime(), user, environment);
        try {
            seedAudit(bundle, environment, Map.of(one.getId(), first, two.getId(), second));

            invokeUpdateAuditStatus();

            assertEquals(expected, statusOf(bundle.getId()));
        } finally {
            cleanUpAudit(bundle);
            APILocator.getPublisherEndPointAPI().deleteEndPointById(one.getId());
            PublisherTestUtil.cleanBundleEndpointEnv(bundle, two, environment);
        }
    }

    private void assertStatusForOneStaticEndpoint(final Status endpointStatus, final Status expected)
            throws Exception {
        final User user = TestUserUtils.getAdminUser();
        final Environment environment = PublisherTestUtil.createEnvironment(user, true);
        final PublishingEndPoint endpoint = new StaticPublishingEndPointDataGen().environment(environment)
                .protocol(StaticPublisher.PROTOCOL_STATIC).nextPersisted();
        final Bundle bundle = PublisherTestUtil.createBundle("bundle-" + System.nanoTime(), user, environment);
        try {
            seedAudit(bundle, environment, Map.of(endpoint.getId(), endpointStatus));

            invokeUpdateAuditStatus();

            assertEquals("Endpoint status " + endpointStatus, expected, statusOf(bundle.getId()));
        } finally {
            cleanUpAudit(bundle);
            PublisherTestUtil.cleanBundleEndpointEnv(bundle, endpoint, environment);
        }
    }

    /** Inserts an audit row for the bundle, with one entry per endpoint and one earlier attempt. */
    private void seedAudit(final Bundle bundle, final Environment environment,
            final Map<String, Status> endpointStatuses) throws Exception {
        final PublishAuditStatus audit = new PublishAuditStatus(bundle.getId());
        final PublishAuditHistory history = new PublishAuditHistory();
        history.setNumTries(1);
        endpointStatuses.forEach((endpointId, status) -> history.addOrUpdateEndpoint(
                environment.getId(), endpointId, endpointDetail(status, "seeded")));
        audit.setStatusPojo(history);
        APILocator.getPublishAuditAPI().insertPublishAuditStatus(audit);
        APILocator.getPublishAuditAPI().updatePublishAuditStatus(bundle.getId(),
                Status.BUNDLE_SENT_SUCCESSFULLY, history);
    }

    private static EndpointDetail endpointDetail(final Status status, final String info) {
        final EndpointDetail detail = new EndpointDetail();
        detail.setStatus(status.getCode());
        detail.setInfo(info);
        return detail;
    }

    private Map<String, EndpointDetail> endpointsOf(final Bundle bundle, final Environment environment)
            throws Exception {
        return APILocator.getPublishAuditAPI().getPublishAuditStatus(bundle.getId()).getStatusPojo()
                .getEndpointsMap().get(environment.getId());
    }

    private void cleanUpAudit(final Bundle bundle) {
        try {
            APILocator.getPublishAuditAPI().deletePublishAuditStatus(bundle.getId());
        } catch (Exception e) {
            // best-effort cleanup
        }
    }

    /** An action the {@link AuditStub} runs while it is being polled. */
    @FunctionalInterface
    private interface PollHook {
        void run() throws Exception;
    }

    /**
     * Local HTTP server that plays the receiver's {@code /api/auditPublishing/getAll}: it answers with
     * the serialized histories it was given, or with a fixed status and plain-text body. It counts
     * the requests it gets. Closing it stops the server.
     */
    private static final class AuditStub implements AutoCloseable {

        private final com.sun.net.httpserver.HttpServer server;
        private final java.util.concurrent.atomic.AtomicInteger requests =
                new java.util.concurrent.atomic.AtomicInteger();
        private final java.util.concurrent.atomic.AtomicInteger uploads =
                new java.util.concurrent.atomic.AtomicInteger();
        private volatile PollHook onPoll;
        private volatile boolean pollHookRan;
        private volatile Throwable pollHookError;

        AuditStub(final List<String> serializedHistories) throws Exception {
            this(200, "application/json", new com.fasterxml.jackson.databind.ObjectMapper()
                    .writeValueAsBytes(serializedHistories));
        }

        AuditStub(final int status, final String plainTextBody) throws Exception {
            this(status, "text/plain", plainTextBody.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }

        /**
         * A receiver that refuses the push token: every audit poll gets a 401 with an error body,
         * which is not the list of histories the poller expects.
         *
         * @return the running stub
         * @throws Exception the local server could not be started
         */
        static AuditStub unauthorized() throws Exception {
            return new AuditStub(401, "application/json", "{\"error\":\"Invalid token\"}"
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }

        private AuditStub(final int status, final String contentType, final byte[] body) throws Exception {
            server = com.sun.net.httpserver.HttpServer.create(
                    new java.net.InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/api/auditPublishing/getAll", exchange -> {
                requests.incrementAndGet();
                final PollHook hook = onPoll;
                if (hook != null) {
                    try {
                        hook.run();
                        pollHookRan = true;
                    } catch (final Throwable e) {
                        pollHookError = e;
                    } finally {
                        DbConnectionFactory.closeSilently();
                    }
                }
                exchange.getResponseHeaders().add("Content-Type", contentType);
                exchange.sendResponseHeaders(status, body.length);
                try (java.io.OutputStream out = exchange.getResponseBody()) {
                    out.write(body);
                }
            });
            server.createContext("/api/bundlePublisher/publish", exchange -> {
                uploads.incrementAndGet();
                exchange.getRequestBody().readAllBytes();
                exchange.sendResponseHeaders(200, -1);
                exchange.close();
            });
            server.start();
        }

        int port() {
            return server.getAddress().getPort();
        }

        int requests() {
            return requests.get();
        }

        /** Number of bundles sent to the stub's {@code /api/bundlePublisher/publish}. */
        int uploads() {
            return uploads.get();
        }

        /**
         * Runs the given action on the stub's thread each time it is polled, before it answers,
         * so a test can change data while the audit pass is waiting for the receiver.
         *
         * @param hook what to run during the poll
         */
        void onPoll(final PollHook hook) {
            this.onPoll = hook;
        }

        /** Fails the test if the poll hook never ran or threw. */
        void assertPollHookRan() {
            assertNull("The poll hook must not fail: " + pollHookError, pollHookError);
            assertTrue("The receiver must be polled", pollHookRan);
        }

        @Override
        public void close() {
            server.stop(0);
        }
    }

    /**
     * Runs one {@link PublisherQueueJob#execute} cycle with a mocked Quartz context, the way the
     * cron would: fire time now, previous fire time one minute ago, delivery strategy ALL_ENDPOINTS.
     */
    private void runJobOnce() throws Exception {
        runJobOnce(new PublisherQueueJob());
    }

    /**
     * Runs one {@link PublisherQueueJob#execute} cycle on the given job instance, as
     * {@link #runJobOnce()} does, so a test can swap one of its services.
     *
     * @param job the job to run
     * @throws Exception the run could not be started
     */
    private void runJobOnce(final PublisherQueueJob job) throws Exception {
        final JobDataMap dataMap = new JobDataMap();
        dataMap.put("deliveryStrategy", DeliveryStrategy.ALL_ENDPOINTS);
        final JobExecutionContext context = Mockito.mock(JobExecutionContext.class);
        Mockito.when(context.getFireTime()).thenReturn(new Date());
        Mockito.when(context.getPreviousFireTime()).thenReturn(new Date(System.currentTimeMillis() - 60_000L));
        Mockito.when(context.getMergedJobDataMap()).thenReturn(dataMap);
        job.execute(context);
    }

    private void invokeUpdateAuditStatus() throws Exception {
        invokeUpdateAuditStatus(Collections.emptyList());
    }

    /**
     * Runs one audit-status pass the way {@link PublisherQueueJob#execute} does, with the given
     * bundles as the current publishing queue.
     *
     * @param bundlesInQueue the queue rows the pass sees, as returned by
     *                       {@link PublisherAPI#getQueueBundleIdsToProcess()}
     * @throws Exception the pass could not be invoked
     */
    private void invokeUpdateAuditStatus(final List<Map<String, Object>> bundlesInQueue) throws Exception {
        invokeUpdateAuditStatus(new PublisherQueueJob(), bundlesInQueue);
    }

    /**
     * Runs one audit-status pass on the given job instance, so a test can swap one of its services.
     *
     * @param job            the job to run the pass on
     * @param bundlesInQueue the queue rows the pass sees
     * @throws Exception the pass could not be invoked
     */
    private void invokeUpdateAuditStatus(final PublisherQueueJob job,
                                         final List<Map<String, Object>> bundlesInQueue) throws Exception {
        final Method updateAuditStatus =
                PublisherQueueJob.class.getDeclaredMethod("updateAuditStatus", List.class);
        updateAuditStatus.setAccessible(true);
        updateAuditStatus.invoke(job, bundlesInQueue);
    }
}
