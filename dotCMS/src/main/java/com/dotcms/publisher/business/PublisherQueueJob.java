package com.dotcms.publisher.business;

import com.dotcms.api.system.event.message.MessageSeverity;
import com.dotcms.api.system.event.message.MessageType;
import com.dotcms.api.system.event.message.SystemMessageEventUtil;
import com.dotcms.api.system.event.message.builder.SystemMessageBuilder;
import com.dotcms.business.CloseDBIfOpened;
import com.dotcms.enterprise.publishing.PublishDateUpdater;
import com.dotcms.enterprise.publishing.staticpublishing.AWSS3Publisher;
import com.dotcms.enterprise.publishing.staticpublishing.StaticPublisher;
import com.dotcms.exception.ExceptionUtil;
import com.dotcms.publisher.bundle.bean.Bundle;
import com.dotcms.publisher.business.PublishAuditStatus.Status;
import com.dotcms.publisher.endpoint.bean.PublishingEndPoint;
import com.dotcms.publisher.endpoint.business.PublishingEndPointAPI;
import com.dotcms.publisher.environment.bean.Environment;
import com.dotcms.publisher.environment.business.EnvironmentAPI;
import com.dotcms.publisher.pusher.AuthCredentialPushPublishUtil;
import com.dotcms.publisher.pusher.PushPublishClientFactory;
import com.dotcms.publisher.pusher.PushPublisher;
import com.dotcms.publisher.pusher.PushPublisherConfig;
import com.dotcms.publisher.util.PublisherUtil;
import com.dotcms.publishing.DotPublishingException;
import com.dotcms.publishing.IPublisher;
import com.dotcms.publishing.Publisher;
import com.dotcms.publishing.PublisherConfig;
import com.dotcms.publishing.PublisherConfig.DeliveryStrategy;
import com.google.common.collect.Maps;
import com.dotcms.util.JsonUtil;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.db.LocalTransaction;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.PushPublishLogger;
import com.dotmarketing.util.UtilMethods;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.Lists;
import com.liferay.portal.language.LanguageException;
import com.liferay.portal.language.LanguageUtil;
import com.liferay.util.StringPool;
import org.apache.logging.log4j.ThreadContext;
import org.quartz.JobExecutionContext;
import org.quartz.JobExecutionException;
import org.quartz.StatefulJob;

import javax.ws.rs.client.Client;
import javax.ws.rs.client.Entity;
import javax.ws.rs.client.WebTarget;
import javax.ws.rs.core.GenericType;
import javax.ws.rs.core.MediaType;
import javax.ws.rs.core.Response;
import java.io.IOException;
import java.util.*;
import java.util.stream.Collectors;

/**
 * This Quartz Job runs at second zero of every minute, and is in charge of two main content
 * publishing features:
 * <ol>
 *     <li>Content Publishing and Expiration.</li>
 *     <li>Push Publishing.</li>
 * </ol>
 * <h4>Content Publishing and Expiration.</h4>
 * <p>This Job generates a list of ALL Content Types with Publishing and/or Expiration Date fields,
 * and determines whether the Contentlets of such types must be published/unpublished or not. You
 * can find more about how this can be set up in our official documentation.</p>
 * <h4>Push Publishing</h4>
 * <p>This Job takes care of auditing and triggering the push publishing process in dotCMS. It is
 * executed right after a user marks contents or a bundle for Push Publishing. Basically, what this
 * job does is:</p>
 * <ol>
 * 	   <li><b>Bundle status update:</b> Each bundle is associated to an environment, which contains
 * 	   one or more end-points. This job will connect to one or all of them to verify the deployment
 * 	   status of the bundle in order to update its status in the sender server. Examples of status
 * 	   can be:
 * <ul>
 * <li><code>Success</code></li>
 * <li><code>Bundle sent</code></li>
 * <li><code>Failed to Publish</code></li>
 * <li><code>Failed to send to all environments</code></li>
 *         <li>And several others (please see the {@link Status} class to see all the available
 *         status options).
 *         </li>
 * </ul>
 * </li>
 *     <li><b>Pending bundle push:</b> Besides auditing the different bundles that are being
 *     sent, this job will take the bundles that are in the publishing queue, identifies its
 *     assets (i.e., pages, contentlets, folders, etc.) and sends them to publishing mechanism.</li>
 * </ol>
 *
 * @author Alberto
 * @version N/A
 * @since Oct 5, 2012
 */
public class PublisherQueueJob implements StatefulJob {

	private static final String BUNDLE_ID     = "BundleId";
	private static final String ENDPOINT_NAME = "EndpointName";

	public static final Integer MAX_NUM_TRIES = Config.getIntProperty("PUBLISHER_QUEUE_MAX_TRIES", 3);
	public static final int MAX_SIZE_PP_AUDIT_PAYLOAD = Config.getIntProperty("MAX_SIZE_PP_AUDIT_PAYLOAD", 10000);
	/** Endpoint results that only the receiver can turn into a final one. */
	private static final Set<Integer> IN_FLIGHT_STATUSES = Set.of(Status.BUNDLE_SENT_SUCCESSFULLY.getCode(),
			Status.RECEIVED_BUNDLE.getCode(), Status.PUBLISHING_BUNDLE.getCode());

	private final PublishAuditAPI pubAuditAPI = PublishAuditAPI.getInstance();
	private final PublishingEndPointAPI endpointAPI = APILocator.getPublisherEndPointAPI();
	private final PublisherAPI pubAPI = PublisherAPI.getInstance();
	private final EnvironmentAPI environmentAPI = APILocator.getEnvironmentAPI();
	private final PublishingEndPointAPI publisherEndPointAPI = APILocator.getPublisherEndPointAPI();

	/**
	 * Reads from the publishing queue table and depending of the publish date
	 * will send a bundle to publish (see
	 * {@link com.dotcms.publishing.PublisherAPI#publish(PublisherConfig)}}).
	 *
	 * @param jobExecutionContext
	 *            - Context Containing the current job context information (the
	 *            data).
	 * @throws JobExecutionException
	 *             An exception occurred while executing the job.
	 */
	@CloseDBIfOpened
	public void execute(final JobExecutionContext jobExecutionContext) throws JobExecutionException {
		try {
			Logger.debug(PublisherQueueJob.class, "Started PublishQueue Job - check for publish dates");
			// Use JobExecutionContext.getPreviousFireTime() when available for accurate previous run time
			PublishDateUpdater.updatePublishExpireDates(
					jobExecutionContext.getFireTime(), 
					jobExecutionContext.getPreviousFireTime());
			Logger.debug(PublisherQueueJob.class, "Finished PublishQueue Job - check for publish/expire dates");
			List<Map<String, Object>> bundles = pubAPI.getQueueBundleIdsToProcess();
			if (null == bundles) {
				bundles = new ArrayList<>();
			}
			Logger.debug(PublisherQueueJob.class, "Started PublishQueue Job - Audit update");
			updateAuditStatus(bundles);
			Logger.debug(PublisherQueueJob.class, "Finished PublishQueue Job - Audit update");
			// The audit pass can change what is due: a confirmed send leaves only rows scheduled for
			// later or not pushed yet, and those must not be sent now
			bundles = pubAPI.getQueueBundleIdsToProcess();
			if (null == bundles) {
				bundles = new ArrayList<>();
			}
			// Verify if we have endpoints where to send the bundles
			final List<PublishingEndPoint> endpoints = endpointAPI.getEnabledReceivingEndPoints();
			if (UtilMethods.isSet(endpoints)) {
				Logger.debug(PublisherQueueJob.class, "Started PublishQueue Job");
				if (UtilMethods.isSet(bundles)) {
					Logger.debug(this, "Found " + bundles.size() + " bundle(s) to process.");
				}
				for (final Map<String, Object> bundle : bundles) {
					final Date publishDate = (Date) bundle.get("publish_date");
					Logger.debug(this, () -> "Processing bundle: ID: " + bundle.get("bundle_id") + ". Status: "
							+ (UtilMethods.isSet(bundle.get("status")) ? bundle.get("status") : "Starting")
							+ ". Publish Date: " + publishDate);
					final String tempBundleId = (String) bundle.get("bundle_id");
					final PublishAuditStatus status = new PublishAuditStatus(tempBundleId);

					ThreadContext.put(BUNDLE_ID, BUNDLE_ID + "=" + tempBundleId);

					Date bundleStart = null;
					PublishAuditHistory historyPojo = null;
					try {
						PushPublishLogger.log(this.getClass(), "Pre-publish work started.");
						// Taken before the rows are read and recorded as the bundle's start. A confirmed
						// send removes only the rows dated up to it, so a push made again while the
						// bundle is built, whose rows are not in it, stays queued
						bundleStart = new Date();
						final List<PublishQueueElement> tempBundleContents = pubAPI.getQueueElementsByBundleId(tempBundleId);
						// Guard: a bundle dequeued after 'bundles' was read (for example finalized
						// meanwhile) has no rows left. Skip it so PushPublisher cannot resurrect it
						// back to FAILED_TO_SEND_TO_ALL_GROUPS.
						if (!UtilMethods.isSet(tempBundleContents)) {
							PushPublishLogger.log(this.getClass(), "Pre-publish skipped: bundle already finalized.");
							continue;
						}
						// The audit pass may also have learned that a receiver is still installing this
						// bundle, for example once its key is back after a poll that could not ask it.
						// Re-check the status the queue query filters on, so a bundle in progress is not
						// sent again while the receiver is still reading the first copy.
						final PublishAuditStatus currentAudit = pubAuditAPI.getPublishAuditStatus(tempBundleId);
						// A null or unknown status column loads as a null status, which the queue query
						// admits; List.contains(null) would throw, so such a bundle stays eligible
						if (null != currentAudit && null != currentAudit.getStatus()
								&& PublisherAPIImpl.STATUSES_NOT_TO_PROCESS.contains(currentAudit.getStatus())) {
							PushPublishLogger.log(this.getClass(), "Pre-publish skipped: bundle is "
									+ currentAudit.getStatus() + " after the audit update.");
							continue;
						}

						// Retrieving assets
						final Map<String, String> assets = new HashMap<>();
						final List<PublishQueueElement> assetsToPublish = new ArrayList<>();
						for (final PublishQueueElement c : tempBundleContents) {
							assets.put(c.getAsset(), c.getType());
							assetsToPublish.add(c);
						}
						// Setting Audit objects History
						historyPojo = new PublishAuditHistory();
						historyPojo.setAssets(assets);
						final Map<String, Object> jobDataMap = jobExecutionContext.getMergedJobDataMap();
						final DeliveryStrategy deliveryStrategy = DeliveryStrategy.class
								.cast(jobDataMap.get("deliveryStrategy"));

						PublisherConfig pconf = new PushPublisherConfig();
						pconf.setAssets(assetsToPublish);

						// Status
						status.setStatusPojo(historyPojo);
						// Insert in Audit table
						pubAuditAPI.insertPublishAuditStatus(status);

						// Queries creation
						pconf.setLuceneQueries(PublisherUtil.prepareQueries(tempBundleContents));
						pconf.setId(tempBundleId);
						pconf.setUser(APILocator.getUserAPI().getSystemUser());
						pconf.setStartDate(bundleStart);
						pconf.runNow();
						pconf.setPublishers(new ArrayList<>(getPublishersForBundle(tempBundleId)));
						pconf.setDeliveryStrategy(deliveryStrategy);
						if ( Integer.parseInt(bundle.get("operation").toString()) == PublisherAPI.ADD_OR_UPDATE_ELEMENT ) {
							pconf.setOperation(PushPublisherConfig.Operation.PUBLISH);
						} else {
							pconf.setOperation(PushPublisherConfig.Operation.UNPUBLISH);
						}
						pconf = setUpConfigForPublisher(pconf);
						PushPublishLogger.log(this.getClass(), "Pre-publish work complete.");

						try {
							APILocator.getPublisherAPI().publish(pconf);
						} catch (final DotPublishingException e) {
							/*
							If we are getting errors creating the bundle we should stop trying to publish it, this is not just a connection error,
							there is something wrong with a bundler or creating the bundle.
							 */
							Logger.error(PublisherQueueJob.class, "Unable to publish Bundle '" + pconf.getId() + "': " + ExceptionUtil.getErrorMessage(e), e);
							PushPublishLogger.log(this.getClass(), "Status Update: Failed to bundle '" + pconf.getId() + "'");
							updateAuditStatusErrorMsg(historyPojo, ExceptionUtil.getErrorMessage(e));
							historyPojo.setBundleStart(bundleStart);
							historyPojo.setBundleEnd(new Date());
							pubAuditAPI.updatePublishAuditStatus(pconf.getId(), PublishAuditStatus.Status.FAILED_TO_BUNDLE, historyPojo);
							pubAPI.deleteElementsFromPublishQueueTable(pconf.getId());
						}
					} catch (final Exception e) {
						// Any other exception while processing THIS bundle must not end the run for the
						// bundles queued behind it. Finalize this one and move on (#37449). JVM Errors are
						// deliberately not caught here; they reach the outer catch and end the run.
						finalizeBundleAfterUnexpectedError(tempBundleId, historyPojo, bundleStart, e);
					} finally {
						ThreadContext.remove(BUNDLE_ID);
					}
				}
				Logger.debug(PublisherQueueJob.class, "Finished PublishQueue Job");
			}
		} catch (final Throwable e) {
			Logger.error(PublisherQueueJob.class, "An error occurred when trying to publish bundles: " +
					ExceptionUtil.getErrorMessage(e), e);
		}
	}

	/**
	 * Updates the status of a Bundle in the job queue. This method also verifies and limits the number of times a
	 * Bundle is allowed to attempt to be published in case of errors.
	 * <p>
	 * When the status of a bundle cannot be polled from its receiver, the error is logged and the pass moves on
	 * to the next bundle. If a receiver refused that bundle and it is no longer in the publishing queue, nothing
	 * will send it again, so the failed poll counts as an attempt; once the attempts reach {@link #MAX_NUM_TRIES}
	 * the bundle is finalized as {@link Status#FAILED_TO_PUBLISH}.
	 * <p>
	 * A bundle can also have no endpoint to ask at all: every endpoint it was sent to was deleted (for example
	 * with its environment), or is a sending ("Receive from") endpoint, which is never polled. Such a bundle
	 * can never be confirmed, and would otherwise be read as "publishing everywhere" and dropped from the retry
	 * queue for good. The pass counts one attempt for it and, once the attempts reach {@link #MAX_NUM_TRIES},
	 * finalizes it as {@link Status#FAILED_TO_PUBLISH} (#36343). Until then, a bundle that still has due queue
	 * rows is marked {@link Status#FAILED_TO_SEND_TO_ALL_GROUPS}, so the queue query picks it up again and the
	 * retry can reach an endpoint added in place of the deleted one. Two cases are left alone: an audit kept by a
	 * server that is receiving the bundle, which never has endpoints to ask, and a bundle with queue rows
	 * scheduled for later, whose push would be deleted by finalizing it. A due bundle that a publisher can
	 * send now (it has an enabled endpoint whose protocol a publisher handles) is also left alone, because
	 * the send loop counts that attempt itself.
	 *
	 * @param bundlesInQueue The list of bundles that are currently in the publishing queue.
	 *
	 * @throws DotPublisherException An error occurred when modifying the Publishing status, retrieving status
	 *                               information or removing the current bundle from the Publish queue table.
	 * @throws DotDataException      An error occurred when retrieving the end-points from the database.
	 */
	private void updateAuditStatus(final List<Map<String, Object>> bundlesInQueue)
			throws DotPublisherException, DotDataException, DotSecurityException, LanguageException {
		final List<PublishAuditStatus> pendingBundleAudits = pubAuditAPI.getPendingPublishAuditStatus();
		// For each bundle audit
		for (final PublishAuditStatus bundleAudit : pendingBundleAudits) {
			ThreadContext.put(BUNDLE_ID, BUNDLE_ID + "=" + bundleAudit.getBundleId());
			try {
				// There is no need to keep checking after MAX_NUM_TRIES.
				final Map<String, Map<String, EndpointDetail>> endpointTrackingMap =
						bundleAudit.getStatusPojo().getNumTries() <= (MAX_NUM_TRIES + 1)
								? collectEndpointInfoFromRemote(bundleAudit) : null;
				// The owner can push the bundle again while its receivers are asked, which starts its
				// attempts from zero (PublisherAPI#publishBundleAssets). The audit row is locked and its
				// attempts read again before anything is decided or saved, so this pass neither puts
				// back the count it read nor gives up the push made meanwhile. No remote call is made
				// while the lock is held
				LocalTransaction.wrapReturn(() -> {
					if (lockAndReadAttempts(bundleAudit)) {
						applyAuditResult(bundleAudit, endpointTrackingMap, bundlesInQueue);
					}
					return null;
				});
			} catch (final Exception e) {
				// A completely unreachable endpoint makes the remote status poll throw (e.g. an
				// UnknownHostException wrapped in a ProcessingException). Once the retries
				// are exhausted we finalize the bundle here, because an unreachable endpoint
				// means updateBundleStatus() never gets the chance to do it.
				Logger.warn(this, String.format("Unable to verify remote status for bundle '%s' " +
						"(the endpoint may be unreachable): %s", bundleAudit.getBundleId(),
						ExceptionUtil.getErrorMessage(e)));
				countFailedPollAndFinalize(bundleAudit);
			} finally {
				ThreadContext.remove(BUNDLE_ID);
				ThreadContext.remove(ENDPOINT_NAME);
			}
		}
	}

	/**
	 * Locks the bundle's audit row until the current transaction ends and copies its attempts into
	 * the audit this pass read before asking the receivers, since a push made meanwhile may have
	 * started them again from zero.
	 *
	 * @param bundleAudit the audit this pass read, which receives the current attempts
	 * @return {@code true} if the row is still there; {@code false} if the bundle was deleted meanwhile
	 * @throws DotPublisherException the row could not be read
	 */
	private boolean lockAndReadAttempts(final PublishAuditStatus bundleAudit) throws DotPublisherException {
		final PublishAuditStatus current = pubAuditAPI.getPublishAuditStatusForUpdate(bundleAudit.getBundleId());
		if (current == null || current.getStatusPojo() == null) {
			return false;
		}
		bundleAudit.getStatusPojo().setNumTries(current.getStatusPojo().getNumTries());
		return true;
	}

	/**
	 * Counts a failed status poll for a bundle that a receiver refused and that nothing will send
	 * again, and finalizes any bundle whose attempts are used up, with its audit row locked and its
	 * attempts read again (see {@link #lockAndReadAttempts}). Any failure is logged.
	 *
	 * @param bundleAudit the audit of the bundle whose status could not be verified
	 */
	private void countFailedPollAndFinalize(final PublishAuditStatus bundleAudit) {
		try {
			LocalTransaction.wrapReturn(() -> {
				if (!lockAndReadAttempts(bundleAudit)) {
					return null;
				}
				// A queued bundle will be sent again, and each send counts an attempt. A bundle that is
				// no longer queued because a receiver refused it (token or licence) is never sent again,
				// so the failed poll is its only attempt left to count, or it stays pending forever. A
				// bundle a receiver accepted is left alone: it may still be installed. "Queued" means any
				// queue row, not only the ones due now, so a refused bundle scheduled again keeps its push (#35764)
				// The refusal is read from the audit in memory, so it is checked first and the queue is
				// only queried for bundles that can be counted
				if (isRefusedByAReceiver(bundleAudit.getStatusPojo())
						&& !hasQueueRows(bundleAudit.getBundleId())) {
					countFailedPoll(bundleAudit);
				}
				if (bundleAudit.getStatusPojo().getNumTries() >= MAX_NUM_TRIES) {
					finalizeFailedBundle(bundleAudit);
				}
				return null;
			});
		} catch (final Exception e) {
			Logger.error(this, "Unable to count the failed status poll of bundle '" + bundleAudit.getBundleId()
					+ "': " + ExceptionUtil.getErrorMessage(e), e);
		}
	}

	/**
	 * Decides and saves the bundle's status from what its receivers answered, inside the transaction
	 * that holds its audit row (see {@link #updateAuditStatus}).
	 *
	 * @param bundleAudit         the audit of the bundle, with its current attempts
	 * @param endpointTrackingMap what its endpoints answered, or {@code null} if they were not asked
	 *                            because its attempts were already used up
	 * @param bundlesInQueue      the bundles that are currently due in the publishing queue
	 * @throws Exception the status could not be decided or saved
	 */
	private void applyAuditResult(final PublishAuditStatus bundleAudit,
			final Map<String, Map<String, EndpointDetail>> endpointTrackingMap,
			final List<Map<String, Object>> bundlesInQueue) throws Exception {
		if (endpointTrackingMap == null) {
			// Max number of tries reached: finalize as a terminal failure and remove it from the
			// publishing queue, unless a push made meanwhile started the attempts again. Such a bundle
			// is asked about on the next pass
			if (bundleAudit.getStatusPojo().getNumTries() > (MAX_NUM_TRIES + 1)) {
				finalizeFailedBundle(bundleAudit);
			}
			return;
		}
		if (endpointTrackingMap.isEmpty() && !isReceiverSideAudit(bundleAudit.getStatusPojo())) {
			// No endpoint could be asked, so updateBundleStatus() would read "0 publishing out
			// of 0 endpoints" as "publishing everywhere" and park the bundle for good (#36343).
			// A receiving server's own audit is skipped, as it never has endpoints to ask, and
			// a push scheduled for later is kept, since it is not due to be sent yet. A due bundle
			// that has an enabled endpoint to be sent to now is left to the send loop below, which
			// counts its own attempt, so the audit pass does not use up its last one first.
			if (hasFutureScheduledQueueRows(bundleAudit.getBundleId())) {
				Logger.debug(this, () -> "Bundle '" + bundleAudit.getBundleId()
						+ "' has no endpoint to poll but is scheduled for later, leaving it as is");
				return;
			}
			if (isBundleInQueue(bundleAudit.getBundleId(), bundlesInQueue)
					&& hasRunnablePublisher(bundleAudit.getBundleId())) {
				Logger.debug(this, () -> "Bundle '" + bundleAudit.getBundleId()
						+ "' has no endpoint to poll but will be sent this run, leaving it as is");
				return;
			}
			PushPublishLogger.log(this.getClass(), "Status Update: no endpoint to poll for bundle '"
					+ bundleAudit.getBundleId() + "' (its endpoints were deleted or are not receivers)");
			// A bundle this server sends still has due queue rows. Saved with an in-flight
			// status it would stay out of the queue query, so it is marked failed with this
			// attempt and the next run sends the retry to a replacement endpoint, if there is one
			if (hasQueueRows(bundleAudit.getBundleId())) {
				bundleAudit.setStatus(Status.FAILED_TO_SEND_TO_ALL_GROUPS);
			}
			countFailedPoll(bundleAudit);
			if (bundleAudit.getStatusPojo().getNumTries() >= MAX_NUM_TRIES) {
				finalizeFailedBundle(bundleAudit);
			}
			return;
		}
		final GroupPushStats groupPushStats = getGroupStats(endpointTrackingMap);
		updateBundleStatus(bundleAudit, endpointTrackingMap, groupPushStats, bundlesInQueue);
	}

	/**
	 * Tells whether the bundle still has rows in the publishing queue, whether they are due now or
	 * scheduled for later. A bundle refused by a receiver can be given assets again and pushed for a
	 * later date, and those rows are not in the list of bundles due now. If the queue cannot be read,
	 * the bundle is treated as queued, so nothing is counted or finalized on a guess.
	 *
	 * @param bundleId the bundle to look for
	 * @return {@code true} if at least one queue row exists for the bundle, or the queue could not be read
	 */
	private boolean hasQueueRows(final String bundleId) {
		try {
			return !pubAPI.getQueueElementsByBundleId(bundleId).isEmpty();
		} catch (final Exception e) {
			Logger.warn(this, "Unable to read the publishing queue for bundle '" + bundleId + "': "
					+ ExceptionUtil.getErrorMessage(e));
			return true;
		}
	}

	/**
	 * Tells whether the bundle was pushed again for a later date and nothing of it is due yet: it has
	 * a queue row dated after now and none dated now or earlier. A row is due when its publish date
	 * is now or earlier, as in {@link PublisherAPI#getQueueBundleIdsToProcess()}. Undated rows hold
	 * content the owner added and has not pushed (see {@link PublisherAPI#saveBundleAssets}); they
	 * are not a push, so a bundle with only those is not scheduled and its result is recorded. If
	 * the queue cannot be read, the bundle is treated as scheduled, so nothing is counted or
	 * finalized on a guess.
	 *
	 * @param bundleId the bundle to look for
	 * @return {@code true} if the bundle has a row dated later and none due, or the queue could not be read
	 */
	private boolean hasOnlyFutureQueueRows(final String bundleId) {
		try {
			final List<PublishQueueElement> rows = pubAPI.getQueueElementsByBundleId(bundleId);
			final Date now = new Date();
			return rows.stream().anyMatch(row -> row.getPublishDate() != null)
					&& rows.stream().noneMatch(row -> row.getPublishDate() != null
							&& !row.getPublishDate().after(now));
		} catch (final Exception e) {
			Logger.warn(this, "Unable to read the publishing queue for bundle '" + bundleId + "': "
					+ ExceptionUtil.getErrorMessage(e));
			return true;
		}
	}

	/**
	 * Tells whether the audit was created by a server that is receiving the bundle, not by the server that
	 * pushed it. A receiver keys its audit by the sender's address or user id, used as both the
	 * environment and the endpoint, whereas a sender keys it by an environment id and an endpoint id, which
	 * are always different. Such an audit has no endpoint to poll, and it must not be counted as a failed
	 * push while the import runs.
	 *
	 * @param history the local {@link PublishAuditHistory} of the bundle
	 * @return {@code true} if the audit has entries and every one uses the same key for environment and
	 *         endpoint
	 */
	private boolean isReceiverSideAudit(final PublishAuditHistory history) {
		final Map<String, Map<String, EndpointDetail>> endpointsMap = history.getEndpointsMap();
		return UtilMethods.isSet(endpointsMap) && endpointsMap.entrySet().stream()
				.allMatch(group -> UtilMethods.isSet(group.getValue())
						&& group.getValue().keySet().stream().allMatch(group.getKey()::equals));
	}

	/**
	 * Tells whether the bundle has queue rows that are not due yet: scheduled for a date still to come,
	 * such as a failed bundle that was pushed again for later, or saved without any publish date (see
	 * {@link PublisherAPI#saveBundleAssets}), which are never due. Finalizing it now would delete them.
	 * If the queue cannot be read, the bundle is treated as not due, so nothing is finalized on a guess.
	 *
	 * @param bundleId the bundle to look for
	 * @return {@code true} if a queue row has no publish date or one after now, or the queue could not
	 *         be read
	 */
	private boolean hasFutureScheduledQueueRows(final String bundleId) {
		try {
			final Date now = new Date();
			return pubAPI.getQueueElementsByBundleId(bundleId).stream()
					.anyMatch(element -> element.getPublishDate() == null || element.getPublishDate().after(now));
		} catch (final Exception e) {
			Logger.warn(this, "Unable to read the publishing queue for bundle '" + bundleId + "': "
					+ ExceptionUtil.getErrorMessage(e));
			return true;
		}
	}

	/**
	 * Tells whether the send loop has a publisher to send the bundle with right now. The send loop picks
	 * its publishers from the enabled endpoints of the environments the bundle belongs to at this moment,
	 * matching each endpoint's protocol to a publisher (see {@link #getPublishersForBundle}), not from the
	 * endpoints its audit remembers. So a bundle pushed again to a new environment can be sent while its
	 * audit only tracks endpoints that no longer exist, but an enabled endpoint whose protocol no
	 * publisher handles gives it nothing to send with, and the send loop would never count an attempt.
	 * If the publishers cannot be resolved the bundle is treated as having one, so nothing is counted or
	 * finalized on a guess: a failed lookup says nothing about whether it can be sent.
	 *
	 * @param bundleId the bundle to look for
	 * @return {@code true} if at least one publisher can send the bundle, or the lookup failed
	 */
	private boolean hasRunnablePublisher(final String bundleId) {
		try {
			return !resolvePublishersForBundle(bundleId).isEmpty();
		} catch (final Exception e) {
			Logger.warn(this, "Unable to resolve the publishers of bundle '" + bundleId + "': "
					+ ExceptionUtil.getErrorMessage(e));
			return true;
		}
	}

	/**
	 * Tells whether a receiver refused the bundle: an endpoint answered the send with a wrong token
	 * ({@link Status#INVALID_TOKEN}) or a licence error ({@link Status#LICENSE_REQUIRED}). Such a
	 * bundle is taken out of the publishing queue and is never sent again.
	 *
	 * @param history the local {@link PublishAuditHistory} of the bundle
	 * @return {@code true} if at least one endpoint refused the bundle
	 */
	private boolean isRefusedByAReceiver(final PublishAuditHistory history) {
		return history.getEndpointsMap().values().stream()
				.flatMap(endpoints -> endpoints.values().stream())
				.anyMatch(detail -> detail.getStatus() == Status.INVALID_TOKEN.getCode()
						|| detail.getStatus() == Status.LICENSE_REQUIRED.getCode());
	}

	/**
	 * Tells whether the job asks this endpoint for the bundle's status. Static and AWS S3 endpoints
	 * are not asked: they have no receiver to report back.
	 *
	 * @param endpoint the endpoint the bundle was sent to
	 * @return {@code true} if the audit pass polls the endpoint
	 */
	private static boolean isPolled(final PublishingEndPoint endpoint) {
		return !AWSS3Publisher.PROTOCOL_AWS_S3.equalsIgnoreCase(endpoint.getProtocol())
				&& !StaticPublisher.PROTOCOL_STATIC.equalsIgnoreCase(endpoint.getProtocol());
	}

	/**
	 * Tells whether one of the polled endpoints the bundle tracks has no usable key, so this pass
	 * could not ask it (see {@link #sendBundle(List, PublishingEndPoint, String, Client, PublishAuditHistory)}).
	 * Its result stays as it is until the key is fixed.
	 *
	 * @param endpointTrackingMap the endpoints of the bundle, as environment id to endpoint id to detail
	 * @return {@code true} if at least one of them is polled and has no usable key
	 * @throws DotDataException an endpoint could not be read
	 */
	private boolean hasEndpointWithoutUsableKey(final Map<String, Map<String, EndpointDetail>> endpointTrackingMap)
			throws DotDataException {
		for (final Map<String, EndpointDetail> endpoints : endpointTrackingMap.values()) {
			for (final String endpointId : endpoints.keySet()) {
				final PublishingEndPoint endpoint = endpointAPI.findEndPointById(endpointId);
				if (endpoint != null && isPolled(endpoint)
						&& AuthCredentialPushPublishUtil.INSTANCE.getRequestToken(endpoint).isEmpty()) {
					return true;
				}
			}
		}
		return false;
	}

	/**
	 * Counts a failed status poll as one more attempt for the bundle and saves it, so a bundle whose
	 * receiver can never be asked still runs out of attempts and is finalized (#35764). Any failure is
	 * logged rather than propagated, to keep the audit pass resilient.
	 *
	 * @param bundleAudit The audit status of the bundle whose poll failed.
	 */
	private void countFailedPoll(final PublishAuditStatus bundleAudit) {
		try {
			bundleAudit.getStatusPojo().addNumTries();
			pubAuditAPI.updatePublishAuditStatus(bundleAudit.getBundleId(), bundleAudit.getStatus(),
					bundleAudit.getStatusPojo());
		} catch (final Exception e) {
			Logger.error(this, "Unable to count the failed status poll of bundle '" + bundleAudit.getBundleId()
					+ "': " + ExceptionUtil.getErrorMessage(e), e);
		}
	}

	/**
	 * Marks a bundle as a terminal failure ({@link Status#FAILED_TO_PUBLISH}) and removes it from the
	 * publishing queue. Used when the bundle has exhausted its retries but the remote endpoint cannot
	 * be reached to confirm its status, so {@link #updateBundleStatus} never gets the chance to
	 * finalize it. Like the normal failure path, it also clears the bundle's pushed-asset records, so a
	 * later bundle does not leave out dependencies that were never delivered. Any failure is logged
	 * rather than propagated, to keep the audit pass resilient.
	 *
	 * @param bundleAudit The audit status of the bundle to finalize.
	 */
	private void finalizeFailedBundle(final PublishAuditStatus bundleAudit) {
		try {
			PushPublishLogger.log(this.getClass(), "Status Update: Failed to publish");
			LocalTransaction.wrapReturn(() -> {
				pubAuditAPI.updatePublishAuditStatus(bundleAudit.getBundleId(),
						PublishAuditStatus.Status.FAILED_TO_PUBLISH, bundleAudit.getStatusPojo());
				pubAPI.deleteElementsFromPublishQueueTable(bundleAudit.getBundleId());
				APILocator.getPushedAssetsAPI().deletePushedAssetsByBundleId(bundleAudit.getBundleId());
				return null;
			});
		} catch (final Exception e) {
			Logger.error(this, "Unable to finalize bundle '" + bundleAudit.getBundleId() +
					"' as FAILED_TO_PUBLISH: " + ExceptionUtil.getErrorMessage(e), e);
		}
	}


	/**
	 * Finalizes a bundle whose processing threw an exception other than a {@link DotPublishingException}
	 * (for example a {@code NullPointerException} on a corrupt queue row). Before this existed such an
	 * exception escaped to the outer catch of {@link #execute}, ended the whole run, and left the bundle
	 * half-written so it aborted the next run too. The bundle is marked
	 * {@link Status#FAILED_TO_PUBLISH} with the error in its endpoint detail and removed from the
	 * publishing queue, in one local transaction, mirroring {@link #finalizeFailedBundle}. If the
	 * failure happened before the audit row was inserted, the row is inserted here so the bundle can
	 * never be picked up again. Any failure while finalizing is logged, never propagated.
	 *
	 * @param bundleId    The bundle being processed.
	 * @param history     The audit history built so far for it, or {@code null} if the failure
	 *                    happened before it existed.
	 * @param bundleStart When bundling started, or {@code null} if it never did.
	 * @param error       What went wrong.
	 */
	private void finalizeBundleAfterUnexpectedError(final String bundleId, final PublishAuditHistory history,
													final Date bundleStart, final Exception error) {
		final String errorMsg = ExceptionUtil.getErrorMessage(error);
		Logger.error(PublisherQueueJob.class, String.format("Unexpected error processing bundle '%s', " +
				"finalizing it as failed and continuing with the next bundle: %s", bundleId, errorMsg), error);
		PushPublishLogger.log(this.getClass(), "Status Update: Failed to publish '" + bundleId + "': " + errorMsg);
		try {
			final PublishAuditHistory auditHistory = null != history ? history : new PublishAuditHistory();
			updateAuditStatusErrorMsg(auditHistory, Status.FAILED_TO_PUBLISH, errorMsg);
			if (null != bundleStart) {
				auditHistory.setBundleStart(bundleStart);
			}
			auditHistory.setBundleEnd(new Date());
			LocalTransaction.wrapReturn(() -> {
				if (null == pubAuditAPI.getPublishAuditStatus(bundleId)) {
					final PublishAuditStatus failed = new PublishAuditStatus(bundleId);
					failed.setStatus(Status.FAILED_TO_PUBLISH);
					failed.setStatusPojo(auditHistory);
					pubAuditAPI.insertPublishAuditStatus(failed);
				} else {
					pubAuditAPI.updatePublishAuditStatus(bundleId, Status.FAILED_TO_PUBLISH, auditHistory);
				}
				pubAPI.deleteElementsFromPublishQueueTable(bundleId);
				return null;
			});
		} catch (final Exception e) {
			Logger.error(this, "Unable to finalize bundle '" + bundleId + "' after an unexpected error: "
					+ ExceptionUtil.getErrorMessage(e), e);
		}
	}

	/**
	 * Obtains the list of Endpoints inside each Push Publishing Environment and verifies the publishing status of a
	 * bundle that was recently pushed. Most of the times, the system can fail to obtain the status of a bundle:
	 * <ol>
	 *     <li>A network connection error between the sending  and receiving (Endpoint) environment.</li>
	 *     <li>The physical file of the bundle in the receiving Endpoint is not accessible or has been deleted.</li>
	 * </ol>
	 *
	 * @param bundleAudit Contains status information of a bundle that was recently pushed.
	 * @return The response status of the bundle for each Endpoint according to the Push Publishing setup.
	 * @throws DotDataException The information of a specific Endpoint could not be retrieved.
	 * @throws DotPublisherException The audit status of the bundle could not be retrieved.
	 */
	private Map<String, Map<String, EndpointDetail>> collectEndpointInfoFromRemote(final PublishAuditStatus bundleAudit)
			throws DotDataException, DotPublisherException {
		final Map<String, Map<String, EndpointDetail>> endpointTrackingMap = new HashMap<>();
		final PublishAuditHistory localHistory = bundleAudit.getStatusPojo();
		final Map<String, Map<String, EndpointDetail>> endpointsMap = localHistory.getEndpointsMap();

		final Client client = getRestClient();
		// Keyed by environment and endpoint, like the audit entries, so an endpoint the audit tracks
		// under two environments (it was moved and the bundle retried) is polled for each entry
		final Map<Map.Entry<String, String>, BundlesToSent> bundlesToSent = new HashMap<>();
		// Endpoints this pass is responsible for, as environment id -> endpoint ids
		final Map<String, Set<String>> trackedEndpoints = new HashMap<>();

		// For each group (environment)
		for (final String groupID : endpointsMap.keySet() ) {
			final Map<String, EndpointDetail> endpointsGroup = endpointsMap.get(groupID);
			// For each end-point (server) in the group
			for (final String endpointID : endpointsGroup.keySet() ) {
				final PublishingEndPoint targetEndpoint = endpointAPI.findEndPointById(endpointID);

				if (targetEndpoint != null && !targetEndpoint.isSending()) {
					trackedEndpoints.computeIfAbsent(groupID, key -> new HashSet<>()).add(endpointID);
					ThreadContext.put(ENDPOINT_NAME, ENDPOINT_NAME + "=" + targetEndpoint.getServerName());
					// Don't poll status for static publishing
					if (isPolled(targetEndpoint)) {

						final BundlesToSent bundleToSend = bundlesToSent.computeIfAbsent(Map.entry(groupID, targetEndpoint.getId()),
								key -> new BundlesToSent(targetEndpoint, groupID));

						bundleToSend.add(bundleAudit.getBundleId());

						if (bundleToSend.limitReach()) {
							sendBundle(bundleToSend.bundleIds,  bundleToSend.targetEndpoint,
									bundleToSend.groupId, client, localHistory);
							bundleToSend.reset();
						}
					}
				}
			}
		}

		for (BundlesToSent toSent : bundlesToSent.values()) {

			if (toSent.isEmpty()) {
				continue;
			}

			List<List<String>> partitions = Lists.partition(toSent.bundleIds, MAX_SIZE_PP_AUDIT_PAYLOAD);

			for (List<String> partition : partitions) {
				sendBundle(partition, toSent.targetEndpoint, toSent.groupId, client, localHistory);
			}
		}

		// The remote answers were merged into the local history per endpoint, so the tracking map
		// is read from it: one entry per endpoint, whichever key the receiver used (#34434)
		trackedEndpoints.forEach((groupID, endpointIDs) -> endpointIDs.forEach(endpointID -> {
			final EndpointDetail detail = localHistory.getEndpointsMap()
					.getOrDefault(groupID, Map.of()).get(endpointID);
			if (detail != null) {
				endpointTrackingMap.computeIfAbsent(groupID, key -> new HashMap<>()).put(endpointID, detail);
			}
		}));

		return endpointTrackingMap;
	}

	/**
	 * Asks a remote endpoint for the audit of the given bundles and merges each answer into the
	 * local history. An endpoint with no usable key is not asked, since the receiver would refuse
	 * the request. If its bundle is still in flight there, it is recorded as failed instead, so the
	 * bundle counts a try and is sent again (which fails until the key is fixed) rather than
	 * waiting forever for an answer that cannot come. A final result is kept as it is.
	 *
	 * @param bundleIds      the bundles to ask about
	 * @param targetEndpoint the endpoint to ask
	 * @param groupID        the environment the audit tracks the endpoint under
	 * @param client         the REST client used for the call
	 * @param localHistory   the local audit history that receives the remote details
	 * @throws DotDataException the endpoint could not be reached or its answer was not readable
	 */
	private void sendBundle(List<String> bundleIds, PublishingEndPoint targetEndpoint, String groupID,
							Client client, PublishAuditHistory localHistory)
			throws DotDataException {

			final Optional<String> requestToken = AuthCredentialPushPublishUtil.INSTANCE.getRequestToken(targetEndpoint);
			if (requestToken.isEmpty()) {
				Logger.debug(this, () -> "Not polling endpoint " + targetEndpoint.getId() + ": it has no usable key");
				final EndpointDetail previous = localHistory.getEndpointsMap()
						.getOrDefault(groupID, Map.of()).get(targetEndpoint.getId());
				if (previous != null && IN_FLIGHT_STATUSES.contains(previous.getStatus())) {
					final EndpointDetail failure = new EndpointDetail();
					failure.setStatus(Status.FAILED_TO_PUBLISH.getCode());
					failure.setInfo("Cannot check the remote publish status: the endpoint has no usable key.");
					localHistory.addOrUpdateEndpoint(groupID, targetEndpoint.getId(), failure);
				}
				return;
			}

			// Try to get the status of the remote end-points to
			// update the local history
			 getRemoteHistoryFromEndpoint(bundleIds, targetEndpoint, client, requestToken.get())
					 .stream()
					 .filter(Objects::nonNull)
					 .forEach(remoteHistory -> {
						 sendBundle(bundleIds, targetEndpoint, groupID, localHistory, remoteHistory);
					 });

	}

	/**
	 * Merges one remote history into the local one for the given endpoint. When the remote answer
	 * cannot be processed, the endpoint itself is marked as failed in the local history.
	 *
	 * @param bundleIds      the bundles that were asked about
	 * @param targetEndpoint the endpoint the answer came from
	 * @param groupID        the environment the audit tracks the endpoint under. It can differ from
	 *                       the endpoint's current environment when the endpoint was moved while
	 *                       the bundle was publishing, and the result must land where it is counted
	 * @param localHistory   the local audit history to update
	 * @param remoteHistory  the history the endpoint returned
	 */
	private void sendBundle(List<String> bundleIds, PublishingEndPoint targetEndpoint, String groupID,
							PublishAuditHistory localHistory, PublishAuditHistory remoteHistory) {
		try {
			updateLocalPublishDatesFromRemote(localHistory, remoteHistory);
			updateLocalEndpointDetailFromRemote(localHistory, groupID, targetEndpoint.getId(), remoteHistory);
		} catch (final Exception e) {
			// An error occurred when retrieving the end-point's audit info.
			// Usually caused by a network problem.
			Logger.error(PublisherQueueJob.class, "An error occurred when updating audit status from " +
					"endpoint=[" + targetEndpoint.toURL() + "], bundle=[" + bundleIds.get(0)
					+ "] : " + ExceptionUtil.getErrorMessage(e), e);
			// The failure is recorded on the endpoint itself, so the audit names it (#34434)
			final EndpointDetail detail = new EndpointDetail();
			detail.setStatus(Status.FAILED_TO_PUBLISH.getCode());
			detail.setInfo("Could not update the audit status from the endpoint: "
					+ ExceptionUtil.getErrorMessage(e));
			localHistory.addOrUpdateEndpoint(groupID, targetEndpoint.getId(), detail);
			PushPublishLogger.log(this.getClass(), "Status update: Failed to update bundle audit status.");
		}
	}

	/**
	 * Updates the local Publish Audit History with the information retrieved from a remote
	 * end-point. When the tracking map is empty there is nothing to aggregate: a bundle this server
	 * sends (it has queue rows) is marked {@link Status#FAILED_TO_SEND_TO_ALL_GROUPS} so it is sent
	 * again, and a bundle this server received keeps its status. A bundle that only has queue rows
	 * for a later date keeps its status and attempts, so its scheduled push is not given up before
	 * it runs. A bundle with no queue rows that a receiver refused, or that has an endpoint with no
	 * usable key, counts an attempt on every pass that leaves it failed, since nothing will send it
	 * again. A send every endpoint confirmed is recorded as a success even when the bundle's only
	 * queue rows are scheduled for later or undated, and only the rows that send delivered leave the
	 * queue: rows dated after it started (the owner pushed the bundle again meanwhile) and undated
	 * rows (assets added and not pushed yet) stay.
	 *
	 * @param bundleAudit         The {@link PublishAuditStatus} object that contains the audit
	 *                            status of the bundle in the local environment.
	 * @param endpointTrackingMap The map containing what endpoints are involved in the current
	 *                            Push Publishing operation.
	 * @param groupPushStats      The {@link GroupPushStats} object that contains what environments
	 *                            were successfully updated with the pushed content, failed, or
	 *                            presented warnings.
	 * @param bundlesInQueue      The list of bundles that are currently in the publishing queue.
	 *
	 * @throws DotDataException      An error occurred when interacting with the database.
	 * @throws DotPublisherException An error occurred when modifying the Publishing status.
	 * @throws LanguageException     An error occurred when internationalizing an error message.
	 */
	private void updateBundleStatus(final PublishAuditStatus bundleAudit,
									final Map<String, Map<String, EndpointDetail>> endpointTrackingMap,
									final GroupPushStats groupPushStats, final List<Map<String, Object>> bundlesInQueue)
			throws DotDataException, DotPublisherException, LanguageException {
		Status bundleStatus;
		final int totalEndpoints = countEndpoints(endpointTrackingMap);
		if (totalEndpoints == 0) {
			// No endpoint left to ask (all were deleted or switched to sending). Zero of zero would read
			// as "publishing on all endpoints". updateAuditStatus() handles this case before calling here,
			// except for a receiver-side audit, so this is a guard. A bundle this server sends still has queue rows, and is
			// marked failed instead, since an in-flight status would keep it out of the queue query and
			// the retry would never reach the replacements. The send counts the attempt. A bundle this
			// server received tracks its sender, not a receiving endpoint, and has no queue rows here:
			// its status belongs to the import and is left as it is
			if (hasQueueRows(bundleAudit.getBundleId())) {
				pubAuditAPI.updatePublishAuditStatus(bundleAudit.getBundleId(),
						Status.FAILED_TO_SEND_TO_ALL_GROUPS, bundleAudit.getStatusPojo());
			}
			return;
		}
		final PublishAuditHistory localHistory = bundleAudit.getStatusPojo();
		final String auditedBundleId = bundleAudit.getBundleId();
		// A bundle that was pushed again for a later date is not due yet, whatever made it fail (a
		// refusal, or a key file that could not be read). Counting this pass as an attempt would
		// finalize it and delete the scheduled push; the send counts the attempt instead, as in the
		// failed-poll path of updateAuditStatus (#35764). The rows' dates are read rather than the due
		// list, which also leaves out a due bundle whose status is WAITING_FOR_PUBLISHING: that one
		// must be aggregated, or it would never be sent again. Rows the owner added and has not pushed
		// (undated, see PublisherAPI#saveBundleAssets) are not a later push, so the result is recorded
		// and, if the bundle is given up, those rows are kept. A send every endpoint confirmed is
		// still recorded: success counts no attempt and finalizes nothing, and the rows a later push
		// or the owner added stay in the queue
		final boolean deliveredEverywhere = groupPushStats.getCountGroupOk() > 0
				&& groupPushStats.getCountGroupOk() == totalEndpoints;
		if (!deliveredEverywhere && hasOnlyFutureQueueRows(auditedBundleId)) {
			pubAuditAPI.updatePublishAuditStatus(auditedBundleId, bundleAudit.getStatus(), localHistory);
			return;
		}
		// Info needed to generate the Growl Notification
		final Bundle bundle = APILocator.getBundleAPI().getBundleById(auditedBundleId);
		if (null == bundle) {
			return;
		}
		final boolean isBundleNameGenerated = UtilMethods.isSet(bundle.getName()) && bundle.getName().startsWith("bundle-");
		String notificationMessage = "";
		String notificationMessageArgument;
		final SystemMessageBuilder message = new SystemMessageBuilder()
				.setMessage(notificationMessage)
				.setSeverity(MessageSeverity.SUCCESS)
				.setType(MessageType.SIMPLE_MESSAGE)
				.setLife(5000);

		if ( localHistory.getNumTries() >= MAX_NUM_TRIES && (groupPushStats.getCountGroupFailed() > 0
				|| groupPushStats.getCountGroupPublishing() > 0) ) {
			// If bundle cannot be installed after [MAX_NUM_TRIES] tries
			// and some groups could not be published
			List<Environment> environments = APILocator.getEnvironmentAPI().findEnvironmentsByBundleId(auditedBundleId);
			for ( Environment environment : environments ) {
				APILocator.getPushedAssetsAPI().deletePushedAssets(auditedBundleId, environment.getId());
			}
			PushPublishLogger.log(this.getClass(), "Status Update: Failed to publish");
			bundleStatus = Status.FAILED_TO_PUBLISH;
			pubAuditAPI.updatePublishAuditStatus(auditedBundleId, bundleStatus, localHistory);
			// Content the owner added and has not pushed (undated rows) was never part of the failed
			// push, so it stays in the bundle until the owner pushes or removes it
			pubAPI.deleteSentElementsFromPublishQueueTable(auditedBundleId, null);

			//Update Notification Info
			notificationMessage = isBundleNameGenerated ? "bundle.title.fail.notification" : "bundle.named.fail.notification";
			notificationMessageArgument = isBundleNameGenerated ? generateBundleTitle(localHistory.getAssets()) : bundle.getName();
			message.setMessage(LanguageUtil.get(
					notificationMessage,
					notificationMessageArgument));
			message.setLife(86400000);
			message.setSeverity(MessageSeverity.ERROR);
		} else if (groupPushStats.getCountGroupFailed() > 0 && groupPushStats.getCountGroupFailed() == totalEndpoints) {
			// If bundle cannot be installed in all groups
			bundleStatus = Status.FAILED_TO_SEND_TO_ALL_GROUPS;
			pubAuditAPI.updatePublishAuditStatus(auditedBundleId, bundleStatus, localHistory);
		} else if (groupPushStats.getCountGroupFailed() > 0
				&& (groupPushStats.getCountGroupOk() + groupPushStats.getCountGroupSaved()
					+ groupPushStats.getCountGroupFailed()) == totalEndpoints) {
			// If bundle was installed in some endpoints only (a saved static bundle counts as delivered)
			bundleStatus = Status.FAILED_TO_SEND_TO_SOME_GROUPS;
			pubAuditAPI.updatePublishAuditStatus(auditedBundleId, bundleStatus, localHistory);
		} else if (deliveredEverywhere) {
			// If bundle was installed in all groups
			PushPublishLogger.log(this.getClass(), "Status Update: Success");
            bundleStatus =
                    (groupPushStats.getCountGroupWithWarnings() > 0) ? Status.SUCCESS_WITH_WARNINGS
                            : Status.SUCCESS;
			pubAuditAPI.updatePublishAuditStatus(auditedBundleId, bundleStatus, localHistory);
			// Only the rows this push sent leave the queue. The owner may have pushed the bundle again
			// while it was in flight (rows dated after it started), which the success status lets the
			// queue query send once due, or added assets that are not pushed yet (undated rows)
			pubAPI.deleteSentElementsFromPublishQueueTable(auditedBundleId, localHistory.getBundleStart());

			//Update Notification Info
            if (groupPushStats.getCountGroupWithWarnings() > 0) {
                notificationMessage =
                        isBundleNameGenerated ? "bundle.title.success_with_warnings.notification"
                                : "bundle.named.success_with_warnings.notification";
            } else {
                notificationMessage =
                        isBundleNameGenerated ? "bundle.title.success.notification"
                                : "bundle.named.success.notification";
            }

			notificationMessageArgument = isBundleNameGenerated ? generateBundleTitle(localHistory.getAssets()) : bundle.getName();
			message.setMessage(LanguageUtil.get(
					notificationMessage,
					notificationMessageArgument));
		} else if ( groupPushStats.getCountGroupPublishing() == totalEndpoints ) {
			// If bundle is still publishing in all groups
			bundleStatus = Status.PUBLISHING_BUNDLE;
			pubAuditAPI.updatePublishAuditStatus(auditedBundleId, bundleStatus, localHistory);
		} else if (groupPushStats.getCountGroupOk() + groupPushStats.getCountGroupSaved()
				+ groupPushStats.getCountGroupFailed() < totalEndpoints) {
			// Some endpoint has no final result yet (still installing, or sent and not answered). A saved
			// static endpoint must not close the bundle, because a saved bundle is no longer polled and
			// the failure of the unfinished endpoint would never be seen (#34434)
			bundleStatus = Status.WAITING_FOR_PUBLISHING;
			pubAuditAPI.updatePublishAuditStatus(auditedBundleId, bundleStatus, localHistory);
		} else if (groupPushStats.getCountGroupSaved() > 0){
			// If the static bundle was saved but has not been sent
			bundleStatus = Status.BUNDLE_SAVED_SUCCESSFULLY;
			pubAuditAPI.updatePublishAuditStatus(auditedBundleId, bundleStatus, localHistory);
		} else {
			// Otherwise, just keep trying to publish the bundle
			bundleStatus = Status.WAITING_FOR_PUBLISHING;
			pubAuditAPI.updatePublishAuditStatus(auditedBundleId, bundleStatus, localHistory);
		}

		Logger.debug(this, () -> String.format("For bundle '%s':", auditedBundleId));
		Logger.debug(this, () -> String.format("-> Status             : %s [%d]", bundleStatus.toString(), bundleStatus.getCode()));
		if (!bundleStatus.equals(PublishAuditStatus.Status.PUBLISHING_BUNDLE) && !bundleStatus.equals
                (PublishAuditStatus.Status.WAITING_FOR_PUBLISHING) && !bundleStatus
                .equals(Status.SUCCESS) && !bundleStatus.equals(Status.SUCCESS_WITH_WARNINGS)) {
			final int totalAttemptsFromHistory = localHistory.getNumTries();
			Logger.debug(this, () -> String.format("-> Re-publish attempts: %d out of %d", totalAttemptsFromHistory,
					MAX_NUM_TRIES));

			// A bundle with no queue rows is never sent again. If a receiver refused it, or one of its
			// endpoints cannot be asked for lack of a key, nothing will change its status either, so
			// this pass is its attempt even while unrelated bundles are due; otherwise a busy queue
			// would keep it pending
			if (!UtilMethods.isSet(bundlesInQueue)
					|| ((isRefusedByAReceiver(localHistory) || hasEndpointWithoutUsableKey(endpointTrackingMap))
						&& !hasQueueRows(auditedBundleId))) {
				localHistory.addNumTries();
				pubAuditAPI.updatePublishAuditStatus(auditedBundleId, bundleStatus, localHistory);
			}

			if (!isBundleInQueue(auditedBundleId, bundlesInQueue) && isInvalidBundleStatus(totalAttemptsFromHistory,
					bundleStatus)) {
				// When a bundle has been marked as "failed" but its attempts of re-publishing have NOT reached
				// MAX_NUM_TRIES, it might indicate a data consistency problem as a failed bundle MUST have
				// met such a condition.
				Logger.debug(this, () -> String.format("-> NOTE               : Bundle ID '%s' is stalled and its Audit History " +
						"will NOT be updated properly. You can safely ignore this status, or you can delete its Audit " +
						"History directly from the database.", auditedBundleId));
			}
		}

		//Growl Notification
		if(UtilMethods.isSet(notificationMessage)) {
			SystemMessageEventUtil.getInstance().pushMessage(message.create(), ImmutableList.of(bundle.getOwner()));
		}
	}

	/**
	 * Utility method to generate the bundle title for the notification, checks the amount of assets and
	 * only shows the assetType and assetTitle of the first three items, if there are more the amount of
	 * remain assets is shown.
	 *
	 * @param bundleAssets assets that were added manually to the bundle
	 * @return a string that will be the argument for the notification
	 */
	private String generateBundleTitle(final Map<String,String> bundleAssets)
			throws LanguageException {
		int count = 0;
		String bundleTitle = "";
		for(final String id : bundleAssets.keySet()){
			if(count < 3) {
				final String assetType = bundleAssets.get(id);
				final String assetTitle = PublishAuditUtil.getInstance().getTitle(assetType, id);
				bundleTitle += "<strong>" + assetType + ":</strong> " + assetTitle + "<br/>";
				count++;
			} else {
				bundleTitle += "..." + (bundleAssets.keySet().size()-3) + " " + LanguageUtil.get("publisher_audit_more_assets");
				break;
			}
		}
		return bundleTitle;
	}

	/**
	 * Utility method to check if a bundle whose audit history is being analyzed is still present in the bundle queue.
	 *
	 * @param bundleId       The ID of the bundle whose audit history is being analyzed/updated.
	 * @param bundlesInQueue The complete list of bundles that are currently in the publishing queue.
	 *
	 * @return If the bundle is still in the queue, returns {@code true}. Otherwise, returns {@code false}.
	 */
	private boolean isBundleInQueue(final String bundleId, final List<Map<String, Object>> bundlesInQueue) {
		if (!UtilMethods.isSet(bundlesInQueue) || !UtilMethods.isSet(bundleId)) {
			return Boolean.FALSE;
		}
		final Map<String, Object> bundleFound = bundlesInQueue.stream().filter(bundle -> bundleId.equalsIgnoreCase(bundle
				.get("bundle_id").toString())).findFirst().orElse(null);
		return (UtilMethods.isSet(bundleFound) ? Boolean.TRUE : Boolean.FALSE);
	}

	/**
	 * Utility method to check if the publishing status of a bundle is invalid, based on its number of re-attempts and
	 * its current push status. This is used in combination with the {@link #isBundleInQueue(String, List)} method.
	 * So, if such a method returns {@code true} and this method returns {@code true} as well, the bundle will be
	 * considered to be in an invalid state.
	 *
	 * @param totalAttemptsFromHistory The number of publishing attempts on the bundle.
	 * @param bundleStatus             The current publishing status assigned to the bundle.
	 *
	 * @return If the bundle status is valid, returns {@code true}. Otherwise, returns {@code false}.
	 */
	private boolean isInvalidBundleStatus(final int totalAttemptsFromHistory, final Status bundleStatus) {
		if (totalAttemptsFromHistory < MAX_NUM_TRIES && (bundleStatus == Status.FAILED_TO_PUBLISH || bundleStatus ==
				Status.FAILED_TO_SEND_TO_ALL_GROUPS || bundleStatus == Status.FAILED_TO_SEND_TO_SOME_GROUPS)) {
			return Boolean.TRUE;
		}
		return Boolean.FALSE;
	}

	/**
	 * Counts the endpoints of a tracking map. The bundle status is decided by comparing the number of
	 * endpoints in each state against this total, not the number of environments.
	 *
	 * @param endpointTrackingMap environment id -> endpoint id -> that endpoint's result
	 * @return the total number of endpoints in the map
	 */
	private int countEndpoints(final Map<String, Map<String, EndpointDetail>> endpointTrackingMap) {
		return endpointTrackingMap.values().stream().mapToInt(Map::size).sum();
	}

	/**
	 * Counts how many endpoints succeeded, failed, are still publishing or only saved their bundle.
	 * Every endpoint counts once, so two endpoints of one environment are two results. An endpoint
	 * counts as failed when its publish failed ({@link Status#FAILED_TO_PUBLISH}), when the bundle could
	 * not be sent to it ({@link Status#FAILED_TO_SENT}, what {@code PushPublisher} records for an
	 * unreachable receiver) and when the receiver refused it ({@link Status#INVALID_TOKEN} for a wrong
	 * token, {@link Status#LICENSE_REQUIRED} for a 403 answer). Leaving those out made a later audit pass
	 * rewrite the bundle as saved and hide the endpoint that never got it (#34434).
	 *
	 * @param endpointTrackingMap environment id -> endpoint id -> that endpoint's result
	 * @return the number of endpoints in each state
	 */
	private GroupPushStats getGroupStats(final Map<String, Map<String, EndpointDetail>> endpointTrackingMap) {
		final GroupPushStats groupPushStats = new GroupPushStats();

		for (final Map<String, EndpointDetail> group : endpointTrackingMap.values()) {
			for (final EndpointDetail detail : group.values()) {
				final int status = detail.getStatus();
				if (status == Status.SUCCESS.getCode() || status == Status.SUCCESS_WITH_WARNINGS.getCode()) {
					groupPushStats.increaseCountGroupOk();
					if (status == Status.SUCCESS_WITH_WARNINGS.getCode()) {
						groupPushStats.increaseCountGroupWithWarnings();
					}
				} else if (status == Status.PUBLISHING_BUNDLE.getCode()) {
					groupPushStats.increaseCountGroupPublishing();
				} else if (status == Status.FAILED_TO_PUBLISH.getCode() || status == Status.FAILED_TO_SENT.getCode()
						|| status == Status.INVALID_TOKEN.getCode() || status == Status.LICENSE_REQUIRED.getCode()) {
					groupPushStats.increaseCountGroupFailed();
				} else if (status == Status.BUNDLE_SAVED_SUCCESSFULLY.getCode()) {
					groupPushStats.increaseCountGroupSaved();
				}
			}
		}

		return groupPushStats;
	}

	private void updateLocalEndpointDetailFromRemote(final PublishAuditHistory localHistory, final String groupID,
													 final String endpointID, final PublishAuditHistory remoteHistory) {
		for (final Map<String, EndpointDetail> remoteGroup : remoteHistory.getEndpointsMap().values()) {
			for (final EndpointDetail remoteDetail : remoteGroup.values()) {
				localHistory.addOrUpdateEndpoint(groupID, endpointID, remoteDetail);
			}
		}
	}

	private void updateLocalPublishDatesFromRemote(final PublishAuditHistory localHistory,
												   final PublishAuditHistory remoteHistory) {
		Date publishStart;
		Date publishEnd;
		publishStart = remoteHistory.getPublishStart();
		publishEnd = remoteHistory.getPublishEnd();
		if(localHistory.getPublishStart()==null || (publishStart != null && publishStart.before(localHistory.getPublishStart()))) {
			localHistory.setPublishStart(publishStart);
		}
		if(localHistory.getPublishEnd()==null || (publishEnd != null && publishEnd.after(localHistory.getPublishEnd()))) {
			localHistory.setPublishEnd(publishEnd);
		}
	}

	/**
	 * Obtains the bundle history that has been created in the specified end-point.
	 *
	 * @param bundleIds - The bundles to ask about.
	 * @param targetEndpoint - The {@link PublishingEndPoint} whose bundle history will be
	 *        retrieved.
	 * @param client - The REST client used for the call.
	 * @param requestToken - The value of the {@code Authorization} header for the endpoint.
	 * @return The {@link PublishAuditHistory} of the bundle in the specified end-point.
	 */
	private List<PublishAuditHistory> getRemoteHistoryFromEndpoint(final  List<String> bundleIds,
															 final PublishingEndPoint targetEndpoint,
															 final Client client,
															 final String requestToken) throws DotDataException {
		final WebTarget webTarget = client.target(targetEndpoint.toURL() + "/api/auditPublishing/getAll");

		final String responseBody = webTarget
				.request(MediaType.APPLICATION_JSON)
				.header("Authorization", requestToken)
				.post(Entity.entity(bundleIds, MediaType.APPLICATION_JSON))
				.readEntity(String.class);

        try {
            return (List<PublishAuditHistory>) JsonUtil.getObjectFromJson(responseBody, List.class)
                    .stream()
                    .map(item ->  PublishAuditHistory.getObjectFromString(item.toString()))
                    .collect(Collectors.toList());
        } catch (IOException e) {
            throw new DotDataException(e);
        }
    }

	/**
	 * Get the Publisher needed depending on the protocol of the end-points of
	 * the bundle. The publishers come back in a fixed order (S3, static, push), so the logs of a
	 * bundle read the same on every server. Push goes last on purpose: the publisher that runs last
	 * sets the overall bundle status, and the one push sets is re-checked by this job, so a failed
	 * endpoint is retried (#34434).
	 *
	 * @param bundleId
	 *            - The Id of the generated bundle.
	 * @return The {@link Publisher} classes for the specified bundle, or none if they could not be
	 *         resolved (the error is logged).
	 */
	private Set<Class<? extends IPublisher>> getPublishersForBundle(String bundleId){
		try {
			return resolvePublishersForBundle(bundleId);
		} catch (final Exception e) {
			Logger.error(this, String.format("Error trying to get publishers from bundle ID '%s': %s", bundleId, ExceptionUtil.getErrorMessage(e)), e);
			return new LinkedHashSet<>();
		}
	}

	/**
	 * Resolves the publishers of a bundle exactly as {@link #getPublishersForBundle} does, but lets a
	 * failed lookup propagate, so a caller can tell "no publisher can send it" from "it could not be
	 * checked".
	 *
	 * @param bundleId the Id of the bundle
	 * @return the {@link Publisher} classes for the specified bundle, in the fixed order described there
	 * @throws Exception the environments, endpoints or publishers could not be read
	 */
	private Set<Class<? extends IPublisher>> resolvePublishersForBundle(final String bundleId) throws Exception {

		final Set<Class<? extends IPublisher>> publishersClasses = new LinkedHashSet<>();

		Map<String, Class<? extends IPublisher>> protocolPublisherMap = Maps.newConcurrentMap();
		//TODO: for OSGI we need to get this list from implementations of IPublisher or something else.
		final Set<Class<?>> publishers = new LinkedHashSet<>(List.of(
				AWSS3Publisher.class,
				StaticPublisher.class,
				PushPublisher.class));

		//Fill protocolPublisherMap with protocol -> publisher.
		for (final Class publisherClass : publishers) {
			final Publisher publisher = (Publisher) publisherClass.getDeclaredConstructor().newInstance();
			for (String protocol : publisher.getProtocols()) {
				protocolPublisherMap.put(protocol, publisherClass);
			}
		}

		//For each environment in the bundle we need to get the end-points.
		final Set<Class<? extends IPublisher>> needed = new HashSet<>();
		List<Environment> environments = this.environmentAPI.findEnvironmentsByBundleId(bundleId);

		for (Environment environment : environments) {
			//For each end-point we choose if run static or dynamic process (Static = AWSS3Publisher, Dynamic = PushPublisher)
			List<PublishingEndPoint> endpoints = this.publisherEndPointAPI.findSendingEndPointsByEnvironment(environment.getId());

			//For each end-point we need include the Publisher depending on the type.
			for (PublishingEndPoint endpoint : endpoints) {
				//Only if the end-point is enabled.
				if (endpoint.isEnabled() && protocolPublisherMap.containsKey(endpoint.getProtocol())){
					needed.add(protocolPublisherMap.get(endpoint.getProtocol()));

				}
			}
		}

		// Keep the declaration order above, whatever order the endpoints were created in
		for (final Class<?> publisherClass : publishers) {
			for (final Class<? extends IPublisher> neededClass : needed) {
				if (neededClass.equals(publisherClass)) {
					publishersClasses.add(neededClass);
				}
			}
		}

		return publishersClasses;
	}

	/**
	 * Sends the parameter {@link PublisherConfig} to each Publisher in use to
	 * be filled with the necessary information, such as extra languages, hosts,
	 * etc.
	 *
	 * @param pconf
	 *            - The {@link PublisherConfig} object.
	 * @return
	 * @throws IllegalAccessException
	 *             The {@link Publisher} class could not be instantiated.
	 * @throws InstantiationException
	 *             The {@link Publisher} class could not be instantiated.
	 */
	private PublisherConfig setUpConfigForPublisher(PublisherConfig pconf)
			throws IllegalAccessException, InstantiationException {

		final List<Class<? extends IPublisher>> publishers = pconf.getPublishers();
		for (final Class<? extends IPublisher> publisher : publishers) {
			pconf = publisher.newInstance().setUpConfig(pconf);
		}

		return pconf;
	}

	private class GroupPushStats {
		private int countGroupOk = 0;
		private int countGroupPublishing = 0;
		private int countGroupFailed = 0;
		private int countGroupSaved = 0;
		private int countGroupWithWarnings = 0;

		public void increaseCountGroupOk() {
			countGroupOk++;
		}

        public void increaseCountGroupWithWarnings() {
            countGroupWithWarnings++;
        }

		public void increaseCountGroupPublishing() {
			countGroupPublishing++;
		}

		public void increaseCountGroupFailed() {
			countGroupFailed++;
		}

		public void increaseCountGroupSaved() {
			countGroupSaved++;
		}

		public int getCountGroupOk() {
			return countGroupOk;
		}

        public int getCountGroupWithWarnings() {
            return countGroupWithWarnings;
        }

		public int getCountGroupPublishing() {
			return countGroupPublishing;
		}

		public int getCountGroupFailed() {
			return countGroupFailed;
		}

		public int getCountGroupSaved() {
			return countGroupSaved;
		}
	}

	/**
	 * Returns an instance of the REST {@link Client} used to poll Push Publishing end-points for the
	 * status of sent bundles. Built by {@link PushPublishClientFactory}, so a poll against an
	 * unreachable end-point fails within the configured connect timeout instead of blocking the job.
	 *
	 * @return The REST {@link Client}.
	 */
	private Client getRestClient() {
		return PushPublishClientFactory.newClient();
	}

	/**
	 * Utility method used to reflect the appropriate error message in the Bundle Status modal in case a bundle fails
	 * during its creation process.
	 *
	 * @param auditHistory The {@link PublishAuditHistory} object for the specific failing bundle.
	 * @param errorMsg     The error message that users will read when the bundle creation process fails.
	 */
	private void updateAuditStatusErrorMsg(final PublishAuditHistory auditHistory, final String errorMsg) {
		updateAuditStatusErrorMsg(auditHistory, PublishAuditStatus.Status.FAILED_TO_BUNDLE, errorMsg);
	}

	/**
	 * Same as {@link #updateAuditStatusErrorMsg(PublishAuditHistory, String)} but with an explicit
	 * status for the synthetic endpoint detail.
	 *
	 * @param auditHistory The {@link PublishAuditHistory} object for the specific failing bundle.
	 * @param status       The status to record in the endpoint detail.
	 * @param errorMsg     The error message that users will read in the Bundle Status modal.
	 */
	private void updateAuditStatusErrorMsg(final PublishAuditHistory auditHistory, final Status status,
										   final String errorMsg) {
		final EndpointDetail endpointDetail = new EndpointDetail();
		endpointDetail.setStatus(status.getCode());
		endpointDetail.setInfo(errorMsg);
		// Environment and Endpoint IDs don't matter in this case
		auditHistory.setEndpointsMap(
				new HashMap<>(Map.of(StringPool.BLANK, Map.of(StringPool.BLANK, endpointDetail))));
	}

	private static class BundlesToSent {
		final PublishingEndPoint targetEndpoint;
		// The environment the audit tracks the endpoint under
		final String groupId;
		List<String>  bundleIds;


		public BundlesToSent(final PublishingEndPoint targetEndpoint, final String groupId) {
			this.targetEndpoint = targetEndpoint;
			this.groupId = groupId;
			this.bundleIds = new ArrayList<>();
		}

		public void add(String publisherStatus) {
			bundleIds.add(publisherStatus);
		}

		public List<String> getPublishAuditStatuses() {
			return bundleIds;
		}

		public boolean limitReach() {
			return bundleIds.size() >= MAX_SIZE_PP_AUDIT_PAYLOAD;
		}

		public void reset() {
			bundleIds.clear();
		}

		public boolean isEmpty() {
			return bundleIds.isEmpty();
		}
	}


}
