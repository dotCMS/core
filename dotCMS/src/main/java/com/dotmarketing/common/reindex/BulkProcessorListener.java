package com.dotmarketing.common.reindex;

import static com.dotcms.content.index.IndexConfigHelper.logShadowWriteFailure;

import com.dotcms.content.index.IndexConfigHelper;
import com.dotcms.content.index.IndexTag;
import com.dotcms.content.index.domain.IndexBulkItemResult;
import com.dotcms.content.index.domain.IndexBulkListener;
import com.dotmarketing.beans.Host;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.CacheLocator;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.UtilMethods;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.liferay.util.StringPool;
import io.vavr.control.Try;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * {@link IndexBulkListener} that handles the business logic before/after reindexing content.
 *
 * <p>This class contains no vendor-specific imports: it receives neutral
 * {@link IndexBulkItemResult} values from the active
 * {@link com.dotcms.content.index.ContentletIndexOperations} adapter, which is
 * responsible for mapping library-specific bulk-response types.</p>
 *
 * @author nollymar
 */
public class BulkProcessorListener implements IndexBulkListener {

    final Map<String, ReindexEntry> workingRecords;

    /**
     * Identifiers with at least one document indexed in this batch. Concurrent: the processor may
     * run several bulk requests of the batch at once, each reporting on its own thread.
     */
    final Set<String> succeeded = ConcurrentHashMap.newKeySet();

    /**
     * Identifiers with at least one document that failed in this batch, per document or because its
     * whole request failed. An identifier enters once, which is what marks its entry failed only
     * once per batch.
     */
    final Set<String> failed = ConcurrentHashMap.newKeySet();

    static final List<String> RESERVED_IDS = List.of(Host.SYSTEM_HOST);

    /**
     * Opens the journal reason of an entry that failed only because another document of the same
     * bulk request could not be serialized. Kept short: the journal truncates reasons to 300
     * characters and the cause that follows must survive.
     */
    static final String COLLATERAL_FAILURE_PREFIX = "Collateral failure, this entry may be healthy:"
            + " its bulk request failed because a document in it could not be serialized. Cause: ";

    /** Stand-in used when the vendor reports a failed item without any message. */
    static final String NO_FAILURE_MESSAGE = "(no failure message reported)";

    /**
     * Minimum gap between two systemic-rejection escalations for the same cause. Every batch is
     * rejected while the cause lasts, so without a gap the escalation would flood the log at ERROR
     * level — the very problem this reporting fixes.
     */
    private static final int ESCALATION_EVERY_MILLIS = (int) TimeUnit.MINUTES.toMillis(10);

    private volatile long contentletsIndexed;
    private int lastBatchSize;

    /** Provider identity — used for log labels and config gate. */
    private final IndexTag provider;
    /**
     * {@code true} for OS entries in dual-write phases (fire-and-forget).
     * These listeners log failures as warnings but never touch the reindex queue
     * or trigger a bulk-processor rebuild.
     */
    private final boolean shadow;

    /**
     * Creates the primary listener for the current migration phase.
     * Phase 3 (OS only) labels itself {@link IndexTag#OS}; all other phases label
     * themselves {@link IndexTag#ES} (ES is primary or dual-write leader).
     */
    BulkProcessorListener() {
        this(IndexConfigHelper.MigrationPhase.current().isMigrationComplete()
                ? IndexTag.OS : IndexTag.ES, false);
    }

    private BulkProcessorListener(final IndexTag provider, final boolean shadow) {
        this.workingRecords = new ConcurrentHashMap<>();
        this.provider = provider;
        this.shadow = shadow;
    }

    /**
     * Creates a listener for a shadow-index provider (OS in Phase 1 only).
     *
     * <p>The shadow index replicates ES writes but is not yet the source of truth.
     * Its failure semantics are fire-and-forget: failures are logged at warn level
     * but the reindex queue entry is never marked as failed and no rebuild is triggered.
     * From Phase 2 on OS serves reads, so {@code createBulkProcessor} no longer uses this
     * factory for it and passes the standard {@link BulkProcessorListener} instead.</p>
     *
     * @param provider the shadow provider, used for log labels and the per-provider log switch
     * @return a fire-and-forget listener that never touches the reindex journal
     */
    public static BulkProcessorListener forShadowProvider(final IndexTag provider) {
        return new BulkProcessorListener(provider, true);
    }

    public long getContentletsIndexed() {
        return contentletsIndexed;
    }

    @Override
    public void beforeBulk(final long executionId, final int actionCount) {
        this.lastBatchSize = actionCount;
        contentletsIndexed += actionCount;
        // Per-provider log visibility: REINDEX_BULK_LOG_ES_PROVIDER / REINDEX_BULK_LOG_OS_PROVIDER
        if (!Config.getBooleanProperty("REINDEX_BULK_LOG_" + provider.name() + "_PROVIDER", true)) {
            return;
        }
        final String tag = "[" + provider.name() + "] ";
        final String serverId = APILocator.getServerAPI().readServerId();
        final List<String> servers = Try.of(
                () -> APILocator.getServerAPI().getReindexingServers())
                .getOrElse(List.of(serverId));
        Logger.info(this.getClass(), "-----------");
        Logger.info(this.getClass(), tag + "Reindexing Server #  : "
                + (servers.indexOf(serverId) + 1) + " of " + servers.size());
        Logger.info(this.getClass(), tag + "Total Indexed        : " + contentletsIndexed);
        if (!shadow) {
            Logger.info(this.getClass(), tag + "ReindexEntries found : " + workingRecords.size());
        }
        Logger.info(this.getClass(), tag + "BulkRequests created : " + actionCount);
        final Optional<String> duration = APILocator.getContentletIndexAPI().reindexTimeElapsed();
        duration.ifPresent(d -> Logger.info(this, tag + "Full Reindex Elapsed : " + d));
        Logger.info(this.getClass(), "-----------");
    }

    /**
     * Records the outcome of one bulk response of the batch, per identifier: whether one of its
     * documents was indexed and whether one failed. An entry is marked failed the first time one
     * of its documents fails in the batch, and never again in the same batch. The query caches are
     * cleared on any success, so a search right after a save does not read a stale cached result.
     *
     * <p>No journal row is deleted here (#37270). A sibling document of the same identifier
     * (another language, the working or live version, or the other engine in Phase 2) may fail in
     * a response that has not come back yet, and deleting on the first success erased that
     * failure. {@link ReindexThread} deletes {@link #entriesToAcknowledge()} once the processor
     * closed and every response of the batch has reported.</p>
     *
     * @param executionId unique ID assigned by the bulk processor
     * @param results     one result per document of the response
     */
    @Override
    public void afterBulk(final long executionId, final List<IndexBulkItemResult> results) {
        if (shadow) {
            // OS shadow — fire-and-forget, but summarised: a systemic rejection (permissions, TLS,
            // unreachable cluster) repeats verbatim for every document in the batch, so logging one
            // line per failed item buried the log — a real reindex emits hundreds of thousands of
            // identical entries, hiding every other line including the actionable one below
            // (observed on issue #36222, TC-056: ~900 identical WARNs in one minute).
            reportShadowBatchFailures(results);
            return;
        }
        Logger.debug(this.getClass(), "Bulk process completed");
        final List<ReindexEntry> successful = new ArrayList<>();
        float totalResponses = 0;

        for (final IndexBulkItemResult result : results) {
            final String reservedId = getMatchingReservedIdIfAny(result.id());
            final String id;
            if (reservedId != null) {
                id = reservedId;
            } else {
                final int sep = result.id().indexOf(StringPool.UNDERLINE);
                id = sep > 0 ? result.id().substring(0, sep) : result.id();
            }

            final ReindexEntry idx = workingRecords.get(id);
            if (idx == null) {
                // Not tracked in this batch (e.g. a sibling of a withheld identifier, #37269): it
                // is neither a success nor a failure of a tracked entry, so it stays out of the
                // failure-rate ratio below.
                continue;
            }
            totalResponses++;
            if (result.failed()) {
                failOnce(id, idx, "bulk index failure:" + result.failureMessage());
            } else {
                successful.add(idx);
                succeeded.add(id);
            }
        }

        // The entries are not deleted here: a sibling document of the same identifier may still
        // fail in a response that has not come back yet (#37270). ReindexThread deletes
        // entriesToAcknowledge() once every response of the batch has reported.
        clearQueryCaches(successful);
        // 50% failure rate guard: log a warning so the failure is observable.
        // No explicit rebuild needed — ReindexThread creates a fresh processor per batch,
        // so the next batch will automatically start with a clean processor.
        // An empty response is suspicious; a batch whose results are all untracked (only siblings
        // of withheld identifiers) is not.
        if (lastBatchSize > 0 && (results.isEmpty()
                || (totalResponses > 0 && (float) successful.size() / totalResponses < .5))) {
            Logger.warn(this.getClass(),
                    "High bulk-index failure rate detected (>50%) — next batch will use a fresh processor.");
        }
    }

    /**
     * Handles a bulk request that failed as a whole, before the engine returned per-document
     * results, so the document that caused it cannot be identified.
     *
     * <p>Every tracked entry not already marked failed in this batch is marked failed. When the
     * cause is a content problem — a JSON processing error anywhere in the cause chain — each
     * entry is told it failed collaterally
     * and one ERROR line lists the identifiers of the request, so support does not inspect every
     * contentlet as if it were the culprit (#37269). Any other cause (connection, timeout,
     * authentication) keeps the exception's own message. Nothing is resent; each entry still
     * consumes a retry attempt.</p>
     *
     * @param executionId unique ID assigned by the bulk processor
     * @param failure     the exception that failed the whole request
     */
    @Override
    public void afterBulk(final long executionId, final Throwable failure) {
        final String msg = failure != null ? failure.getMessage() : "(no message)";
        if (shadow) {
            logShadowWriteFailure(this.getClass(),
                    "[OS] Bulk process failed entirely (fire-and-forget): " + msg, failure);
            return;
        }
        if (isContentFailure(failure)) {
            Logger.error(ReindexThread.class, "Bulk process failed entirely because one of its"
                    + " documents could not be serialized; the culprit cannot be identified, so "
                    + workingRecords.size() + " entries are marked failed collaterally: "
                    + workingRecords.keySet() + ". Cause: " + msg, failure);
            final String collateral = COLLATERAL_FAILURE_PREFIX + msg;
            workingRecords.forEach((id, idx) -> failOnce(id, idx, collateral));
            return;
        }
        Logger.error(ReindexThread.class, "Bulk process failed entirely: " + msg, failure);
        // Deliberate (#37270): the failure carries no request contents, so every entry of the
        // batch is marked failed, including entries an earlier response already indexed. Those
        // stay in the journal and are charged one spurious retry, which is cheaper than erasing
        // a real failure.
        workingRecords.forEach((id, idx) -> failOnce(id, idx, msg));
    }

    /**
     * Tells whether a whole-request failure was caused by a document's content rather than by
     * transport. Only a {@link JsonProcessingException} in the cause chain counts: a plain
     * {@link java.io.IOException} is a transport problem even though
     * {@code JsonProcessingException} extends it.
     *
     * @param failure the exception that failed the whole request; may be {@code null}
     * @return {@code true} when a JSON processing error is anywhere in the cause chain
     */
    static boolean isContentFailure(final Throwable failure) {
        final Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Throwable t = failure; t != null && seen.add(t); t = t.getCause()) {
            if (t instanceof JsonProcessingException) {
                return true;
            }
        }
        return false;
    }

    /**
     * Stops tracking the identifier for this batch: one of its documents was withheld and its
     * entry already holds the failure (#37269).
     *
     * <p>Removing it from {@link #workingRecords} means a successful sibling document no longer
     * deletes the entry, and a whole-request failure no longer overwrites its reason. It must be
     * called before any sibling document is queued, since the processor can flush mid-append. A
     * shadow listener never tracks entries, so the call is a no-op there.</p>
     *
     * @param identifier the contentlet identifier whose entry already holds a failure
     */
    @Override
    public void withhold(final String identifier) {
        if (shadow) {
            return;
        }
        workingRecords.remove(identifier);
    }

    /**
     * Runs {@link #logShadowBatchFailures(List)} without ever letting it fail the callback.
     *
     * <p>Reporting a shadow failure must never become a failure itself. {@code flush()} of the
     * OpenSearch adapter invokes this callback inside its own {@code try}, so a throw from here
     * is re-entered as {@code afterBulk(executionId, throwable)} and logged as <em>"Bulk process
     * failed entirely"</em> — a defect in the reporting would masquerade as the very condition
     * this reporting exists to detect, on the signal an operator uses to decide whether the
     * shadow store may be promoted.</p>
     *
     * <p>{@link Throwable}, not {@link Exception}, on purpose: the escalation path reaches
     * {@code OSIndexAPIImpl} through {@link IndexConfigHelper#systemicFailureRemediation(String)},
     * so a broken static initialiser in the OpenSearch adapter surfaces as an
     * {@code ExceptionInInitializerError} / {@code NoClassDefFoundError}. Those are the failures
     * worth containing here: nothing below catches them either
     * ({@code CompositeBulkProcessor.close()} catches {@code Exception}, so its shadow-isolation
     * branch is skipped) and they would reach {@code ReindexThread} as an opaque
     * "ReindexThread Exception" naming neither OpenSearch nor the shadow store.</p>
     *
     * @param results every item result of the completed batch, successful ones included
     */
    private void reportShadowBatchFailures(final List<IndexBulkItemResult> results) {
        try {
            logShadowBatchFailures(results);
        } catch (final Throwable t) { // NOSONAR - see javadoc: LinkageError is the case to contain
            // Deliberately a plain warn: the recovery path must not re-enter the classifier that
            // may have just failed, and a shadow-write reporting problem is not a reindex problem.
            Logger.warn(this.getClass(), "[" + provider.name() + "] Unable to report shadow bulk"
                    + " failures — indexing itself is unaffected: " + t, t);
        }
    }

    /**
     * Logs the failed items of a shadow bulk batch as one aggregated entry per distinct failure
     * message, keeps the per-item detail at {@code DEBUG}, and escalates once when the whole batch
     * was rejected for a systemic reason.
     *
     * @param results every item result of the completed batch, successful ones included
     */
    private void logShadowBatchFailures(final List<IndexBulkItemResult> results) {
        final Map<String, Long> failuresByMessage = summarizeFailures(results);
        if (failuresByMessage.isEmpty()) {
            return;
        }
        final String tag = "[" + provider.name() + "] ";
        failuresByMessage.forEach((message, count) -> logShadowWriteFailure(this.getClass(),
                tag + "Index failure (fire-and-forget): " + count + " of " + results.size()
                        + " item(s) in this batch — " + message, null));

        if (Logger.isDebugEnabled(this.getClass())) {
            results.stream()
                    .filter(IndexBulkItemResult::failed)
                    .forEach(result -> Logger.debug(this.getClass(), () -> tag + "Failed item id="
                            + result.id() + ": " + result.failureMessage()));
        }

        // Throttled by cause, not by time alone: the same rejection is reported at most once per
        // ESCALATION_EVERY_MILLIS, while a different rejection is reported immediately.
        systemicFailureEscalation(provider, results.size(), failuresByMessage)
                .ifPresent(escalation -> Logger.errorEvery(this.getClass(),
                        provider.name() + "|" + dominantFailure(failuresByMessage).orElse(""),
                        escalation, ESCALATION_EVERY_MILLIS));
    }

    /**
     * Counts the failed items of a batch grouped by failure message, preserving first-seen order.
     * A systemic cause produces a single entry whose count equals the batch size; a per-document
     * cause produces several entries, or one entry that covers only part of the batch.
     *
     * @param results every item result of the completed batch
     * @return failure message → number of items that failed with it; empty when nothing failed
     */
    static Map<String, Long> summarizeFailures(final List<IndexBulkItemResult> results) {
        final Map<String, Long> failuresByMessage = new LinkedHashMap<>();
        for (final IndexBulkItemResult result : results) {
            if (result.failed()) {
                final String message = result.failureMessage();
                failuresByMessage.merge(UtilMethods.isSet(message) ? message : NO_FAILURE_MESSAGE,
                        1L, Long::sum);
            }
        }
        return failuresByMessage;
    }

    /**
     * Builds the actionable message for a shadow batch that was rejected <em>in full</em> for a
     * systemic reason — the state where the shadow store silently stops receiving writes and
     * diverges from the authoritative one, which must never be promoted by advancing the migration
     * phase (issue #36222 follow-up: index creation was already covered by
     * {@code ContentletIndexAPIImpl.handleOsBootstrapFailure}, the write path was not).
     *
     * <p>Deliberately silent unless <em>every</em> item failed: a partial failure is a per-document
     * problem, and unclassifiable messages (mapping conflicts) are not migration blockers either.
     * The phase is not reset here — a bulk rejection can be scoped to a single index, so the
     * decision to halt is left to the operator, with this line and the readiness report as the
     * signal.</p>
     *
     * @param provider          the shadow provider that rejected the batch
     * @param batchSize         total items in the batch, successful ones included
     * @param failuresByMessage output of {@link #summarizeFailures(List)}
     * @return the escalation message, or empty when this batch does not warrant one
     */
    static Optional<String> systemicFailureEscalation(final IndexTag provider, final int batchSize,
            final Map<String, Long> failuresByMessage) {
        final long failed = failuresByMessage.values().stream().mapToLong(Long::longValue).sum();
        if (batchSize <= 0 || failed < batchSize) {
            return Optional.empty();
        }
        return dominantFailure(failuresByMessage)
                .flatMap(dominant -> IndexConfigHelper
                        .systemicFailureRemediation(dominant)
                        .map(remediation -> "[" + provider.name() + "] EVERY document in this bulk"
                                + " batch (" + batchSize + " item(s)) was rejected by "
                                + provider.name() + " — likelyCause=" + remediation
                                + ". The shadow store is NOT receiving writes and is diverging from"
                                + " the authoritative store, so it must not be promoted: advancing"
                                + " the migration phase would serve reads from a stale index."
                                + " Fix the cause above, then run a full reindex to resynchronise."
                                + " Rejection: " + dominant));
    }

    /**
     * The failure message that accounts for most items of the batch. Doubles as the throttle
     * identity of the escalation, so a change of cause is reported immediately.
     *
     * @param failuresByMessage output of {@link #summarizeFailures(List)}
     * @return the dominant failure message, or empty when nothing failed
     */
    static Optional<String> dominantFailure(final Map<String, Long> failuresByMessage) {
        return failuresByMessage.entrySet().stream()
                .max(Map.Entry.comparingByValue())
                .map(Map.Entry::getKey);
    }

    static String getMatchingReservedIdIfAny(final String id) {
        for (final String reservedId : RESERVED_IDS) {
            if (id.contains(reservedId)) {
                return reservedId;
            }
        }
        return null;
    }

    /**
     * Returns the entries of this batch to delete from the journal: those with at least one
     * document indexed and none failed. Called by {@link ReindexThread} after the bulk processor
     * closed, when every response of the batch has reported, so a sibling's success can no longer
     * erase a failure that reports later (#37270). An identifier withheld at mapping time is no
     * longer tracked and is never returned. A shadow listener returns nothing: it never touches
     * the journal.
     *
     * @return the entries to acknowledge; empty when there are none
     */
    List<ReindexEntry> entriesToAcknowledge() {
        if (shadow) {
            return List.of();
        }
        final List<ReindexEntry> acknowledged = new ArrayList<>();
        workingRecords.forEach((identifier, entry) -> {
            if (succeeded.contains(identifier) && !failed.contains(identifier)) {
                acknowledged.add(entry);
            }
        });
        return acknowledged;
    }

    /**
     * Clears the query caches when a response indexed at least one document, so a search issued
     * right after a save does not read a stale cached result while the rest of the batch finishes.
     *
     * @param successful the entries with a document indexed in this response
     */
    private void clearQueryCaches(final List<ReindexEntry> successful) {
        if (!successful.isEmpty()) {
            CacheLocator.getESQueryCache().clearCache();
            CacheLocator.getOSQueryCache().clearCache();
        }
    }

    /**
     * Marks the entry failed the first time one of its documents fails in this batch, and ignores
     * every later failure of the same identifier. Marking it twice would consume a second retry in
     * one batch and, when the entry parks, notify the administrators twice.
     *
     * @param identifier the key of the entry in {@link #workingRecords}
     * @param idx        the entry whose document failed
     * @param cause      the failure reason to record
     */
    private void failOnce(final String identifier, final ReindexEntry idx, final String cause) {
        if (failed.add(identifier)) {
            handleFailure(idx, cause);
        }
    }

    private void handleFailure(final ReindexEntry idx, final String cause) {
        try {
            APILocator.getReindexQueueAPI().markAsFailed(idx, cause);
        } catch (DotDataException e) {
            Logger.warnAndDebug(this.getClass(),
                    "unable to requeue indexjournal: " + idx, e);
        }
    }
}
