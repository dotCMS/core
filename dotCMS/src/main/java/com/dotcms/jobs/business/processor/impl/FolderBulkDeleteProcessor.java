package com.dotcms.jobs.business.processor.impl;

import com.dotcms.api.system.event.Payload;
import com.dotcms.api.system.event.SystemEventType;
import com.dotcms.api.system.event.SystemEventsAPI;
import com.dotcms.api.system.event.Visibility;
import com.dotcms.api.system.event.VisibilityRoles;
import com.dotcms.api.system.event.verifier.ExcludeOwnerVerifierBean;
import com.dotcms.contenttype.exception.NotFoundInDbException;
import com.dotcms.jobs.business.batch.BatchFailureReason;
import com.dotcms.jobs.business.batch.BatchItemResult;
import com.dotcms.jobs.business.batch.BatchItemStatus;
import com.dotcms.jobs.business.error.JobCancellationException;
import com.dotcms.jobs.business.error.JobProcessingException;
import com.dotcms.jobs.business.job.Job;
import com.dotcms.jobs.business.job.JobState;
import com.dotcms.jobs.business.processor.Cancellable;
import com.dotcms.jobs.business.processor.JobProcessor;
import com.dotcms.jobs.business.processor.ProgressTracker;
import com.dotcms.jobs.business.processor.Queue;
import com.dotcms.rest.api.v1.asset.AssetPathResolver;
import com.dotcms.rest.api.v1.asset.ResolvedAssetAndPath;
import com.dotcms.rest.api.v1.asset.bulkdelete.FolderBulkDeleteHelper;
import com.dotcms.rest.exception.NotFoundException;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.PermissionAPI;
import com.dotmarketing.business.Role;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.portlets.contentlet.business.DotLockException;
import com.dotmarketing.portlets.folders.business.FolderAPI;
import com.dotmarketing.portlets.folders.model.Folder;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.UtilMethods;
import com.liferay.portal.model.User;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import javax.enterprise.context.Dependent;

/**
 * Deletes a selection of folders, one top-level folder at a time (#37063).
 * <p>
 * Each surviving path is deleted by calling the <b>unchanged</b> recursive delete the shipped
 * single-folder endpoint already uses ({@link FolderAPI#delete(Folder, User, boolean)}) — this
 * feature does not bound, chunk or otherwise change that call. A failure on one path never aborts
 * the run (FR-008); the per-path outcome reuses the shared batch contract (D-002, D-012, FR-015).
 * <p>
 * <b>Classification is fact-based, never derived from exception message text</b> (FR-018):
 * {@link BatchFailureReason#PATH_NOT_FOUND} and {@link BatchFailureReason#PROTECTED_FOLDER} are
 * decided from the resolution result itself, before any delete is attempted;
 * {@link BatchFailureReason#PERMISSION_DENIED} and {@link BatchFailureReason#IN_USE} are decided
 * from the exception *type* {@code FolderAPI.delete} throws, never from its message.
 * {@link BatchFailureReason#COVERED_BY_PARENT} is decided when a path is reached, and only when a
 * selected folder containing it was actually deleted; a path under a folder that was refused or
 * failed is deleted on its own (FR-013, amended by #37782). Paths run in submission order, except
 * that a path comes after every selected folder that contains it, so that is always known.
 * <p>
 * Cancellable between top-level folders only, never mid-subtree (FR-026): the cancellation flag is
 * checked once per loop iteration, before a path is either dedup-skipped or handed to
 * {@link #deleteOne}, so whichever folder is already inside {@code FolderAPI.delete} when
 * cancellation lands always finishes normally — that is what makes FR-023's "fully deleted or fully
 * untouched, never partial" guarantee free, rather than something this class has to engineer. Paths
 * not reached are recorded {@code SKIPPED} with no reason (FR-027), unless a deleted folder covers
 * them, and the first of the rest in run order is kept as {@code stoppedAt} so the outcome says
 * where the run stopped (FR-028).
 * <p>
 * <b>Per-folder announcements</b> (FR-035a, FR-035b): {@code FOLDER_DELETE_STARTED} immediately
 * before, {@code FOLDER_DELETE_FINISHED} immediately after each top-level delete attempt —
 * regardless of whether that attempt succeeded or was caught as a classified failure, since an
 * author working inside the folder needs to know it is no longer busy either way. Distinct from the
 * existing {@code DELETE_FOLDER} event (which only fires on success) and from
 * {@code BULK_FOLDER_DELETE_COMPLETED} (submitter-only, carries the run's outcome, not "is this
 * folder busy"). {@code DELETE_FOLDER} cannot serve as the "finished" signal: it is pushed near
 * the end of {@code FolderAPIImpl.delete} and never reached when the delete throws, so every failed
 * folder would stay "busy" for other authors. The frontend subscribes to
 * {@code FOLDER_DELETE_FINISHED} for that reason.
 * Audience ({@code PermissionAPI.getRolesWithPermission(folder, PERMISSION_READ)}) is computed once
 * per folder, before the delete attempt, and reused for both pushes.
 * <p>
 * <b>Liveness heartbeat</b> (FR-024a): while one top-level folder is inside the blocking
 * {@code FolderAPI.delete} call, {@link #startHeartbeat} calls {@link ProgressTracker#heartbeat()}
 * at (by default) a third of the abandonment threshold, so a long delete refreshes
 * {@code job.updated_at} without inventing progress and is not flagged abandoned. It is stopped
 * around that same call.
 * <p>
 * <b>Re-queued runs</b> (FR-030): {@link #wasPreviouslyAbandoned} tells a run the abandonment
 * sweep re-queued apart from a fresh one. On a re-queued run a path that no longer resolves is
 * recorded {@code SUCCESS}, since a prior attempt most likely deleted it; any other failure,
 * including a permission refusal, is still reported as that failure.
 * <p>
 * A per-folder failure is reported, not retried on the *item* level — the author decides — but see
 * the next paragraph for why that is not the same as {@code @NoRetryPolicy} on the class.
 * <p>
 * <b>Not marked {@code @NoRetryPolicy}, deliberately</b> — the same correction
 * {@code BulkUploadProcessor}'s own javadoc already recorded, and FR-030a's own "Decided" text
 * assumed away before this was checked against the actual framework: the abandonment sweep's
 * re-queue does <b>not</b> bypass the retry policy. {@code JobQueueManagerAPIImpl#canRetry}
 * consults the same {@code @NoRetryPolicy}/retry-count gate for a job coming back from
 * {@code ABANDONED} as it does for one coming back from a thrown exception, so a
 * {@code @NoRetryPolicy} processor can never actually recover from abandonment — it is routed
 * straight to {@code ABANDONED_PERMANENTLY} without {@code process(Job)} ever running again, which
 * would make FR-030 (a re-queued run must not misreport an already-deleted folder) unreachable:
 * there would be no second `process()` call to get it right. Leaving the annotation off costs
 * nothing here either way — every catch block in this class records a {@code FAILED} result and
 * returns rather than re-throwing, so {@code process(Job)} itself never throws an exception for the
 * ordinary exception-triggered retry path to even apply to.
 *
 * @author dotCMS
 */
@Dependent
@Queue(FolderBulkDeleteHelper.QUEUE_NAME)
public class FolderBulkDeleteProcessor implements JobProcessor, Cancellable {

    /**
     * Same property {@code AbandonedJobDetectorConfigProducer} reads, deliberately not cached.
     */
    private static final String ABANDONMENT_THRESHOLD_MINUTES_KEY =
            "JOB_ABANDONMENT_THRESHOLD_MINUTES";
    private static final int DEFAULT_ABANDONMENT_THRESHOLD_MINUTES = 30;
    private static final int HEARTBEAT_INTERVAL_DIVISOR = 3;

    /**
     * Internal override for {@link #heartbeatIntervalMillis()}, not surfaced anywhere
     * client-facing (unlike {@code FolderBulkDeleteHelper.MAX_PATHS_KEY}, which {@code
     * ConfigurationHelper} advertises via {@code GET /api/v1/appconfiguration} because a client
     * needs it - nothing outside this process needs to know the heartbeat cadence). Exists so a
     * test can set an interval well under the abandonment threshold's one-minute floor, rather
     * than depending on a real delete outlasting a 20-second tick on every CI runner (#37685).
     */
    private static final String HEARTBEAT_INTERVAL_MILLIS_KEY =
            "FOLDER_BULK_DELETE_HEARTBEAT_INTERVAL_MILLIS";

    private final AtomicInteger successCount = new AtomicInteger();
    private final AtomicInteger failedCount = new AtomicInteger();
    private final AtomicInteger skippedCount = new AtomicInteger();
    private final AtomicInteger processedCount = new AtomicInteger();
    private final AtomicBoolean cancellationRequested = new AtomicBoolean();
    private final List<BatchItemResult> results = new CopyOnWriteArrayList<>();
    private final SystemEventsAPI systemEventsAPI;
    private final FolderAPI folderAPI;
    private volatile String stoppedAt;
    private volatile boolean previouslyAbandoned;
    private int total;

    /**
     * Used by CDI/the job framework's reflection fallback ({@code JobProcessorFactory}) — kept as
     * the sole no-arg constructor so both paths still work, the same reasoning
     * {@code FolderBulkDeleteHelper}'s own no-args constructor javadoc gives.
     */
    public FolderBulkDeleteProcessor() {
        this(APILocator.getSystemEventsAPI());
    }

    /**
     * Visible for testing: lets a test capture what this processor pushes — which announcement, to
     * whom — without depending on the real asynchronous delivery queue, which is a different
     * subject (see {@code FolderBulkDeleteAnnouncementIT}'s own note on why).
     */
    public FolderBulkDeleteProcessor(final SystemEventsAPI systemEventsAPI) {
        this(systemEventsAPI, APILocator.getFolderAPI());
    }

    /**
     * Visible for testing: lets a test pass a folder API whose delete fails in a way no real
     * folder can be set up to fail, to prove what happens to the folders under it.
     *
     * @param systemEventsAPI pushes the per-folder announcements
     * @param folderAPI       deletes each folder
     */
    FolderBulkDeleteProcessor(final SystemEventsAPI systemEventsAPI, final FolderAPI folderAPI) {
        this.systemEventsAPI = systemEventsAPI;
        this.folderAPI = folderAPI;
    }

    @Override
    public void process(final Job job) {

        final Map<String, Object> parameters = job.parameters();
        final List<String> submittedPaths = pathsOf(parameters);
        this.total = submittedPaths.size();
        final User user = user(parameters);
        this.previouslyAbandoned = wasPreviouslyAbandoned(job);

        Logger.info(this, String.format(
                "Bulk folder delete job [%s]: deleting %d path(s) for user [%s]",
                job.id(), submittedPaths.size(), user.getUserId()));

        // FR-013, amended by #37782: a path is covered only by a selected folder that was actually
        // deleted, since only then is it gone with that folder. A path under a folder that was
        // refused, failed or never reached is handled on its own. Selected folders run before the
        // paths inside them, so their outcome is known when a path inside them is reached.
        final List<String> runOrder = ancestorsFirst(submittedPaths);
        final List<String> deleted = new ArrayList<>();
        for (int i = 0; i < runOrder.size(); i++) {

            if (this.cancellationRequested.get()) {
                recordRemainderAsSkipped(job, runOrder.subList(i, runOrder.size()), deleted);
                break;
            }

            final String path = runOrder.get(i);
            final String coveringAncestor = findCoveringAncestor(path, deleted);
            if (coveringAncestor != null) {
                Logger.debug(this, () -> String.format(
                        "Bulk folder delete job [%s]: [%s] is covered by selected ancestor [%s], "
                                + "skipping", job.id(), path, coveringAncestor));
                record(path, BatchItemStatus.SKIPPED, BatchFailureReason.COVERED_BY_PARENT, null);
                deleted.add(path);
            } else if (deleteOne(path, job, user)) {
                deleted.add(path);
            }

            // FR-024/FR-025: the only honest denominator is completed top-level folders — nothing
            // inside FolderAPI.delete is observable, so this is the finest granularity that
            // exists, and it is reported exactly once per completed path, regardless of outcome.
            final int completed = this.processedCount.incrementAndGet();
            job.progressTracker().ifPresent(
                    tracker -> tracker.updateProgress(completed / (float) this.total));
        }

        Logger.info(this, String.format(
                "Bulk folder delete job [%s] finished: %d succeeded, %d failed, %d skipped",
                job.id(), this.successCount.get(), this.failedCount.get(),
                this.skippedCount.get()));
    }

    /**
     * Records the paths a cancelled run never reached. One inside a folder that was deleted is
     * {@code COVERED_BY_PARENT}, since it went with that folder. Every other one is {@code SKIPPED}
     * with no reason, never attempted because cancellation landed first, a distinct meaning from
     * {@code COVERED_BY_PARENT} (FR-027); the first of those in run order is kept as
     * {@code stoppedAt} so the outcome tells the author where the run stopped (FR-028).
     *
     * @param job       the run
     * @param unreached the paths not reached, in run order
     * @param deleted   the paths deleted, or covered by a deleted folder, before the cancellation
     */
    private void recordRemainderAsSkipped(final Job job, final List<String> unreached,
            final List<String> deleted) {

        for (final String path : unreached) {
            if (findCoveringAncestor(path, deleted) != null) {
                record(path, BatchItemStatus.SKIPPED, BatchFailureReason.COVERED_BY_PARENT, null);
                continue;
            }
            if (this.stoppedAt == null) {
                this.stoppedAt = path;
            }
            Logger.debug(this, () -> String.format(
                    "Bulk folder delete job [%s]: cancelled, [%s] was never attempted",
                    job.id(), path));
            record(path, BatchItemStatus.SKIPPED, null, null);
        }
    }

    /**
     * The submitted paths in the order the run deletes them: submission order, except that each
     * path comes after every other submitted path that contains it, so whether a containing folder
     * was deleted is known when the path is reached (#37782).
     *
     * @param submittedPaths the paths, in submission order
     * @return the same paths in run order
     */
    static List<String> ancestorsFirst(final List<String> submittedPaths) {
        // A stable sort on the number of selected folders containing each path, so paths at the
        // same depth within the selection keep submission order. Counted once per path, not on
        // every comparison.
        final Map<String, Long> containingCount = new HashMap<>();
        for (final String path : submittedPaths) {
            containingCount.put(path, submittedPaths.stream()
                    .filter(other -> findCoveringAncestor(path, List.of(other)) != null)
                    .count());
        }
        return submittedPaths.stream()
                .sorted(Comparator.comparingLong(containingCount::get))
                .toList();
    }

    /**
     * Whether this job has ever been marked {@code ABANDONED} before this call — read once, at the
     * start of {@code process(Job)}. {@code job.startedAt()} cannot answer this: it is set before
     * every {@code process(Job)} call, including the first. Checked instead via
     * {@code JobQueueManagerAPI.getJobQueue().hasJobBeenInState(...)}, an existing public
     * {@code EXISTS} query against {@code job_history}, so no framework change was needed.
     * <p>
     * Best-effort: a failure to read this history defaults to {@code false} (a fresh-run
     * assumption), which is the safe direction — it costs an author a spurious
     * {@code PATH_NOT_FOUND} on a folder a dead run already deleted, never the reverse (claiming
     * {@code SUCCESS} for a folder that was never touched).
     */
    private boolean wasPreviouslyAbandoned(final Job job) {
        try {
            return APILocator.getJobQueueManagerAPI().getJobQueue()
                    .hasJobBeenInState(job.id(), JobState.ABANDONED);
        } catch (final Exception e) {
            Logger.warn(this, String.format(
                    "Unable to check whether job [%s] was previously abandoned: %s",
                    job.id(), e.getMessage()), e);
            return false;
        }
    }

    @Override
    public void cancel(final Job job) throws JobCancellationException {
        Logger.info(this, "Cancellation requested for bulk folder delete job " + job.id());
        this.cancellationRequested.set(true);
    }

    /**
     * The first of {@code candidates} that is a proper ancestor of {@code path}, or {@code null} if
     * none is. Comparison is a normalized string-prefix check (both sides forced to end with
     * {@code /}), which is exactly what "ancestor" means for a site-qualified path — no folder
     * lookup involved, so a covered path is skipped without ever being resolved (FR-013).
     * <p>
     * <b>A site root is never a covering ancestor</b>, even though every path in that site is a
     * string-prefix match against it. FR-013's premise is that deleting the ancestor removes the
     * descendant as a side effect — but a site root is always refused outright (FR-011,
     * {@code PROTECTED_FOLDER}), never actually deleted, so it never has that side effect. Treating
     * it as covering would silently skip every other folder in the same site instead of attempting
     * them, which is exactly what FR-011 requires *not* to happen ("the rest of the selection still
     * runs") — caught by
     * {@code test_process_siteRootPath_recordedAsProtectedFolder_restOfSelectionStillRuns}.
     */
    private static String findCoveringAncestor(final String path, final List<String> candidates) {
        // Lowercased because folder resolution ignores case: "//host/A/" still contains
        // "//host/a/b/" (#37685 review).
        final String normalizedPath = normalize(path).toLowerCase();
        for (final String other : candidates) {
            if (other.equals(path)) {
                continue;
            }
            final String normalizedOther = normalize(other).toLowerCase();
            if (!normalizedOther.equals(normalizedPath)
                    && !isSiteRoot(normalizedOther)
                    && normalizedPath.startsWith(normalizedOther)) {
                return other;
            }
        }
        return null;
    }

    private static String normalize(final String path) {
        return path.endsWith("/") ? path : path + "/";
    }

    /**
     * Whether a normalized path names a site root — {@code //hostname/} — rather than a folder
     * within it. A site-qualified path has the shape {@code //host/segment/segment/.../}; a site
     * root has none of the trailing segments.
     */
    private static boolean isSiteRoot(final String normalizedPath) {
        final String withoutLeadingSlashes = normalizedPath.replaceFirst("^/+", "");
        final String[] segments = withoutLeadingSlashes.split("/");
        return segments.length <= 1;
    }

    /**
     * Resolves and deletes one top-level folder. Any failure is caught here rather than propagated:
     * a bad path or a permission refusal on one folder is that folder's own outcome, and failing
     * the whole run over it would discard every folder already deleted (FR-008).
     *
     * @param path the submitted path
     * @param job  the run
     * @param user the author, whose rights the delete runs with
     * @return whether the path was recorded {@code SUCCESS}, so paths inside it are covered
     */
    private boolean deleteOne(final String path, final Job job, final User user) {

        final Folder folder;
        try {
            folder = resolve(path, user);
        } catch (final NotAFolderException | NotFoundInDbException | NotFoundException e) {
            // The only case FR-030's "already gone" reasoning actually applies to: the path
            // genuinely does not resolve to anything (or resolves to a file, not a folder) — a
            // prior, abandoned attempt could honestly have caused exactly that (#37685 review).
            return recordUnresolved(path, e.getMessage());
        } catch (final DotSecurityException e) {
            // A rights refusal is never "already deleted" — recording it as SUCCESS on a
            // re-queued run would hide a folder nothing ever touched, and recording it as
            // PATH_NOT_FOUND on a fresh run would misname a folder that does exist (#37685
            // review).
            record(path, BatchItemStatus.FAILED, BatchFailureReason.PERMISSION_DENIED,
                    e.getMessage());
            return false;
        } catch (final Exception e) {
            // Anything else (a malformed path, a transient DB error) is not "not found" either —
            // same reasoning as the DotSecurityException branch above.
            Logger.warn(this, String.format("Unable to resolve path [%s]: %s",
                    path, e.getMessage()), e);
            record(path, BatchItemStatus.FAILED, BatchFailureReason.UNCLASSIFIED, e.getMessage());
            return false;
        }

        if (FolderAPI.SYSTEM_FOLDER.equals(folder.getInode())) {
            // Decided before attempting to delete: FolderAPIImpl.delete() also refuses this, but
            // with the *same* DotSecurityException type it uses for an ordinary permission
            // refusal (FR-011 is a fact we already have, not one worth re-deriving from a message).
            // Never announced either — it is never actually attempted, so there is nothing for
            // "entering a deleted" to honestly describe.
            record(path, BatchItemStatus.FAILED, BatchFailureReason.PROTECTED_FOLDER,
                    "the system folder is never deleted");
            return false;
        }

        return announceAndDelete(folder, path, job, user);
    }

    /**
     * Records a path that failed to resolve to a folder — {@code SUCCESS} if this job has been
     * {@code ABANDONED} before ("already gone, which is the intended end state", FR-030), or the
     * normal {@code PATH_NOT_FOUND} failure for a genuinely fresh run (FR-010). A path resolving to
     * a file rather than gone entirely hits this same branch on a re-queued run too — that is still
     * the honest answer: this feature cannot tell "a prior attempt deleted the folder" apart from
     * "the path never named a folder at all" once the folder is gone, and FR-030 only asks that the
     * former not be misreported as a failure.
     *
     * @param path    the submitted path
     * @param message why it did not resolve
     * @return whether the path was recorded {@code SUCCESS}, so paths inside it are covered
     */
    private boolean recordUnresolved(final String path, final String message) {
        if (this.previouslyAbandoned) {
            record(path, BatchItemStatus.SUCCESS, null, null);
            return true;
        }
        record(path, BatchItemStatus.FAILED, BatchFailureReason.PATH_NOT_FOUND, message);
        return false;
    }

    /**
     * Brackets the actual delete attempt with the two per-folder announcements (FR-035a): the
     * audience — everyone with {@code PERMISSION_READ} on the folder, excluding whoever is doing
     * the deleting — is computed once, before the attempt, since a successful delete leaves nothing
     * to compute rights against afterward. {@code FOLDER_DELETE_FINISHED} fires in every case
     * below, success or a classified failure alike (data-model.md §5) — this is the one method in
     * the class where that finally-equivalent shape matters.
     *
     * @param folder the resolved folder
     * @param path   the submitted path
     * @param job    the run
     * @param user   the author, whose rights the delete runs with
     * @return whether the folder was deleted, so paths inside it are covered
     */
    private boolean announceAndDelete(final Folder folder, final String path, final Job job,
            final User user) {

        final Set<Role> readers = readerRolesOf(folder, path);
        announce(SystemEventType.FOLDER_DELETE_STARTED, job, path, user, readers);

        // FR-024a: started immediately before the blocking delete, stopped the instant it
        // returns — on any exit path, including cancellation and every catch below.
        final ScheduledExecutorService heartbeat = startHeartbeat(job);
        try {
            this.folderAPI.delete(folder, user, false);
            record(path, BatchItemStatus.SUCCESS, null, null);
            return true;
        } catch (final DotSecurityException e) {
            // The one case that reaches here unwrapped: the root folder's own PERMISSION_EDIT
            // check, thrown before FolderAPIImpl.delete's try block. Everything else it can fail
            // on — a subfolder's own permission check, locked content — is caught inside that
            // method and rethrown as a plain DotDataException, which is why every other branch
            // below has to look at the cause chain instead of the exception's own type (#37685
            // review — DotLockException/DotSecurityException from a subfolder never survive as
            // themselves that far up).
            record(path, BatchItemStatus.FAILED, BatchFailureReason.PERMISSION_DENIED,
                    e.getMessage());
            return false;
        } catch (final Exception e) {
            final BatchFailureReason reason = classifyWrappedDeleteFailure(e);
            if (reason == BatchFailureReason.UNCLASSIFIED) {
                Logger.warn(this, String.format("Unable to delete folder [%s]: %s",
                        path, e.getMessage()), e);
            }
            record(path, BatchItemStatus.FAILED, reason, e.getMessage());
            return false;
        } finally {
            heartbeat.shutdownNow();
            announce(SystemEventType.FOLDER_DELETE_FINISHED, job, path, user, readers);
        }
    }

    /**
     * Classifies a delete failure that arrived already wrapped in a {@code DotDataException} (see
     * the catch block above) by walking its cause chain rather than trusting its own type — the
     * only way to recover what actually went wrong once {@code FolderAPIImpl.delete} has rewrapped
     * it. {@link DotLockException} is checked first even though it is itself a
     * {@link DotSecurityException}: a lock is a more specific, more actionable answer than a bare
     * rights refusal, and would otherwise be shadowed by the broader check.
     */
    private static BatchFailureReason classifyWrappedDeleteFailure(final Throwable e) {
        for (Throwable cause = e; cause != null; cause = cause.getCause()) {
            if (cause instanceof DotLockException) {
                return BatchFailureReason.IN_USE;
            }
            if (cause instanceof DotSecurityException) {
                return BatchFailureReason.PERMISSION_DENIED;
            }
        }
        return BatchFailureReason.UNCLASSIFIED;
    }

    /**
     * Starts a background ticker calling {@link ProgressTracker#heartbeat()} at an interval derived
     * from the configured abandonment threshold — read fresh via {@code Config.getIntProperty} on
     * every call, deliberately not cached the way {@code AbandonedJobDetectorConfigProducer}'s own
     * {@code static final} fields are (that caching is exactly what made a runtime
     * {@code Config.setProperty} override unreliable for {@code FolderBulkDeleteResumeIT}; this read
     * has no such caching to avoid the same trap). Set to a third of the threshold so a
     * single slow tick does not itself risk a false abandonment. The caller owns shutting this down
     * — see {@link #announceAndDelete}.
     */
    private ScheduledExecutorService startHeartbeat(final Job job) {

        final ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor();
        job.progressTracker().ifPresent(tracker -> {
            final long intervalMillis = heartbeatIntervalMillis();
            executor.scheduleAtFixedRate(tracker::heartbeat, intervalMillis, intervalMillis,
                    TimeUnit.MILLISECONDS);
        });
        return executor;
    }

    /**
     * Derived from the abandonment threshold by default (a third of it, floored at one minute's
     * worth — 20 seconds — since the threshold itself has minute granularity), but overridable via
     * {@link #HEARTBEAT_INTERVAL_MILLIS_KEY} for whoever needs a tick faster than that floor
     * allows: a real delete can legitimately finish in well under 20 seconds on a fast CI runner,
     * which starved {@code FolderBulkDeleteHeartbeatIT} of its first tick before {@code
     * shutdownNow()} cancelled it (#37685) — the test now sets this override directly instead of
     * needing an ever-larger folder to outrun the floor. Read fresh on every call, same as the
     * threshold read above, so a test can rely on {@code Config.setProperty} taking effect
     * immediately.
     */
    private long heartbeatIntervalMillis() {
        final int thresholdMinutes = Config.getIntProperty(
                ABANDONMENT_THRESHOLD_MINUTES_KEY, DEFAULT_ABANDONMENT_THRESHOLD_MINUTES);
        final long derivedFromThreshold = Duration.ofMinutes(Math.max(thresholdMinutes, 1))
                .dividedBy(HEARTBEAT_INTERVAL_DIVISOR)
                .toMillis();
        return Config.getLongProperty(HEARTBEAT_INTERVAL_MILLIS_KEY, derivedFromThreshold);
    }

    /**
     * The audience for both of this folder's announcements — never lets computing it get in the way
     * of the delete attempt itself: a failure here (logged) falls back to an empty audience rather
     * than aborting the folder, since the announcement is best-effort but the delete is not.
     */
    private Set<Role> readerRolesOf(final Folder folder, final String path) {
        try {
            return APILocator.getPermissionAPI()
                    .getRolesWithPermission(folder, PermissionAPI.PERMISSION_READ);
        } catch (final Exception e) {
            Logger.warn(this, String.format(
                    "Unable to compute the announcement audience for [%s]: %s",
                    path, e.getMessage()), e);
            return Set.of();
        }
    }

    /**
     * Pushes one per-folder announcement — best-effort, like every other notification this feature
     * sends: a delivery failure is logged and never turns into this folder's own outcome (the
     * announcement is fire-and-forget by design, data-model.md §5; the client's own
     * in-flight-listing establishment on load is the documented recovery path, C-012).
     * <p>
     * Payload is deliberately the frontend's minimal {@code {jobId, path}}
     * (`DotFolderDeleteAnnouncementEvent`, PR dotCMS/core#37612) — not {@code folder.getMap()},
     * which is what the existing {@code DELETE_FOLDER} event carries. This announcement says a
     * folder is busy or no longer busy, nothing about how its own delete went.
     */
    private void announce(final SystemEventType type, final Job job, final String path,
            final User user, final Set<Role> readers) {

        final Map<String, Object> payload = new HashMap<>();
        payload.put("jobId", job.id());
        payload.put("path", path);

        try {
            this.systemEventsAPI.pushAsync(type, new Payload(payload,
                    Visibility.EXCLUDE_OWNER, new ExcludeOwnerVerifierBean(user.getUserId(),
                    new VisibilityRoles(VisibilityRoles.Operator.OR, readers),
                    Visibility.ROLES)));
        } catch (final Exception e) {
            Logger.warn(this, String.format("Unable to push %s for [%s]: %s",
                    type, path, e.getMessage()), e);
        }
    }

    /**
     * Resolves a path to the {@link Folder} it names, as the author.
     * <p>
     * {@link AssetPathResolver} alone finds the site and the folder by path and nothing more.
     * {@code WebAssetHelper.getAssetInfo}, used before #37782, also listed the folder's whole
     * contents only for them to be thrown away here, which is costly for a large folder and ran
     * before the run reported any progress. The folder is then read again as the author, so a
     * folder they cannot read is still refused as it was before.
     * <p>
     * The caller ({@link #deleteOne}) classifies by exception type, not by catching everything the
     * same way (#37685 review): a genuinely missing path
     * ({@link com.dotcms.contenttype.exception.NotFoundInDbException},
     * {@link com.dotcms.rest.exception.NotFoundException}, or this method's own
     * {@code NotAFolderException}) is the only case FR-030's "already gone" reasoning applies to; a
     * {@link DotSecurityException} is a rights refusal, never a deletion; anything else
     * (a malformed path, a transient {@code DotDataException}) is neither.
     *
     * @param path the submitted path
     * @param user the author
     * @return the folder the path names
     * @throws NotAFolderException the path resolves, but not to a folder (a file) — FR-010
     */
    private Folder resolve(final String path, final User user)
            throws NotAFolderException, DotDataException, DotSecurityException {

        final ResolvedAssetAndPath resolved = AssetPathResolver.newInstance().resolve(path, user);
        if (UtilMethods.isSet(resolved.asset()) || resolved.resolvedFolder() == null) {
            // A path naming a file resolves to the file's folder plus the file's name.
            throw new NotAFolderException(path);
        }

        final Folder folder = APILocator.getFolderAPI()
                .find(resolved.resolvedFolder().getInode(), user, false);
        if (folder == null || !UtilMethods.isSet(folder.getInode())) {
            throw new NotAFolderException(path);
        }
        return folder;
    }

    private void record(final String path, final BatchItemStatus status,
            final BatchFailureReason reason, final String message) {

        final BatchItemResult.Builder builder = BatchItemResult.builder()
                .key(path)
                .status(status);
        if (reason != null) {
            builder.reason(reason);
        }
        if (message != null) {
            builder.message(message);
        }
        this.results.add(builder.build());

        if (status == BatchItemStatus.SUCCESS) {
            this.successCount.incrementAndGet();
        } else if (status == BatchItemStatus.FAILED) {
            this.failedCount.incrementAndGet();
        } else if (status == BatchItemStatus.SKIPPED) {
            this.skippedCount.incrementAndGet();
        }
    }

    /**
     * A path resolved to something, but not to a folder — FR-010. Classification-only signal.
     */
    private static final class NotAFolderException extends Exception {

        NotAFolderException(final String path) {
            super("The path [" + path + "] does not resolve to a folder");
        }
    }

    @Override
    public Map<String, Object> getResultMetadata(final Job job) {

        final Map<String, Object> metadata = new HashMap<>();
        metadata.put("total", this.total);
        // Excludes paths a cancellation left unreached; includes ancestor-removed ones, since
        // those *were* processed as a dedup decision (data-model.md §4).
        metadata.put("processed", this.processedCount.get());
        metadata.put("successCount", this.successCount.get());
        metadata.put("failedCount", this.failedCount.get());
        metadata.put("skippedCount", this.skippedCount.get());
        metadata.put("results", List.copyOf(this.results));
        if (this.stoppedAt != null) {
            metadata.put("stoppedAt", this.stoppedAt);
        }
        return metadata;
    }

    private static List<String> pathsOf(final Map<String, Object> parameters) {
        return FolderBulkDeleteHelper.pathsOf(parameters);
    }

    private User user(final Map<String, Object> parameters) {
        final String userId = String.valueOf(parameters.get("userId"));
        try {
            return APILocator.getUserAPI().loadUserById(userId);
        } catch (final Exception e) {
            throw new JobProcessingException("Unable to load the submitting user " + userId, e);
        }
    }
}
