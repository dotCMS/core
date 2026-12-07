package com.dotcms.content.index.migration.drift;

import com.dotcms.cdi.CDIUtils;
import com.dotcms.content.index.IndexConfigHelper.MigrationPhase;
import com.dotcms.content.index.migration.ContentSlotIndices;
import com.dotcms.content.index.migration.ContentSlotIndices.Lookup;
import com.dotcms.content.index.migration.ContentSlotIndices.SlotPointers;
import com.dotcms.content.index.opensearch.OSClientProvider;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.exception.DotRuntimeException;
import com.dotmarketing.util.Logger;
import io.vavr.control.Try;
import java.time.Clock;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.function.Supplier;
import com.dotcms.content.index.VersionedIndices;
import java.util.concurrent.Semaphore;
import java.util.function.Consumer;
import org.opensearch.client.opensearch.OpenSearchClient;

/**
 * Builds the {@link IndexDriftService} the endpoint uses, wired to the live stores, the database, the
 * OpenSearch client and the shared node permit. One service is built per call; only the permit is
 * shared.
 */
public final class IndexDriftServiceFactory {

    /** The node's single drift permit, shared by every call on this node. */
    private static final Semaphore NODE_PERMIT = new Semaphore(1);

    private IndexDriftServiceFactory() {
    }

    /**
     * Creates the service for one call.
     *
     * @return the service
     */
    public static IndexDriftService create() {
        final OpenSearchClient client = CDIUtils.getBeanThrows(OSClientProvider.class).getClient();
        final Clock clock = Clock.systemUTC();
        final ContentSlotIndices slots = ContentSlotIndices.fromStores();

        // One budget per call, consulted before every statement and OpenSearch request.
        final DriftBudget budget = new DriftBudget(clock);
        final DriftGuard guard = new DriftCallGuard(NODE_PERMIT, DriftLimits::fromConfig,
                new PostgresDriftTransaction());
        final DriftDatabase database = new PostgresDriftDatabase(budget::beforeWork);
        final DriftIndex index = new OpenSearchDriftIndex(client, budget::osCancel);

        return new IndexDriftService(
                MigrationPhase::current,
                slot -> activeOsIndex(slots, slot, budget::beforeWork),
                index::exists,
                () -> fullReindexInProgress(
                        () -> APILocator.getContentletIndexAPI().isInFullReindex(),
                        e -> Logger.warnAndDebug(IndexDriftServiceFactory.class,
                                "Could not check whether a full reindex is running; the drift page"
                                        + " omits that notice", e)),
                new DriftPageStep(database, index),
                new DriftReverseStep(database, index),
                new JournalAnnotation(database)::annotate,
                guard,
                clock,
                budget);
    }

    /** The slot's OpenSearch index, checked against the OpenSearch store production reads. */
    private static Optional<String> activeOsIndex(final ContentSlotIndices slots, final DriftSlot slot,
            final Runnable beforeRead) {
        return activeOsIndex(slots::lookup,
                () -> Try.of(() -> APILocator.getVersionedIndicesAPI().loadDefaultVersionedIndices())
                        .getOrElseThrow(e -> new DotRuntimeException(
                                "Could not load the OpenSearch index store", e)),
                slot, MigrationPhase.current(), beforeRead);
    }

    /**
     * Reads both stores, asking the budget before each read: the reads are statements inside the drift
     * transaction, so once the deadline has passed none starts. A deadline reached here propagates as
     * itself and the walk reports it as such, not as an unreadable store.
     *
     * @param lookup     reads the pointers through the shared resolver
     * @param osStore    reads the OpenSearch store
     * @param slot       the slot asked for
     * @param phase      the migration phase
     * @param beforeRead asks the budget; throws {@link DriftDeadlineReached} once the deadline passed
     * @return the index to walk, empty when neither store names one
     */
    static Optional<String> activeOsIndex(final Supplier<Lookup> lookup,
            final Supplier<Optional<VersionedIndices>> osStore, final DriftSlot slot,
            final MigrationPhase phase, final Runnable beforeRead) {
        beforeRead.run();
        final Lookup pointers = lookup.get();
        beforeRead.run();
        return activeOsIndex(pointers, osStore, slot, phase);
    }

    /**
     * The slot's OpenSearch index: the one production reads, as the OpenSearch store records it. Before
     * Phase 3 a full-reindex switchover updates the Elasticsearch store first and copies the change to
     * the OpenSearch store on a best-effort basis; when that copy failed, the two disagree, and walking
     * either index would describe something other than what production reads and writes. The call then
     * fails with 409 naming both. When the OpenSearch store has no name for the slot, the answer depends
     * on who reads it: before Phase 2 production reads Elasticsearch and writes target the name derived
     * from the Elasticsearch store, so that name is walked; from Phase 2 on production cannot search a
     * slot the OpenSearch store does not name, so the call fails with 409 rather than report on an index
     * nobody reads.
     *
     * @param lookup  the pointers the shared resolver read
     * @param osStore reads the OpenSearch store
     * @param slot    the slot asked for
     * @param phase   the migration phase, which says whether production reads the OpenSearch store
     * @return the index to walk, empty when neither store names one
     * @throws DriftException UNAVAILABLE when a store cannot be read, CONFLICT when the stores disagree
     *                        or when production reads OpenSearch and its store does not name the slot
     */
    static Optional<String> activeOsIndex(final Lookup lookup,
            final Supplier<Optional<VersionedIndices>> osStore, final DriftSlot slot,
            final MigrationPhase phase) {
        if (lookup.failure() != null) {
            throw new DriftException(DriftException.Kind.UNAVAILABLE,
                    "The index store could not be read; try again later.");
        }
        final SlotPointers pointers = slot == DriftSlot.LIVE ? lookup.live() : lookup.working();
        final String derived = pointers.os();
        final Optional<VersionedIndices> store;
        try {
            store = osStore.get();
        } catch (Exception e) {
            Logger.warn(IndexDriftServiceFactory.class,
                    "Could not read the OpenSearch index store: " + e.getMessage(), e);
            throw new DriftException(DriftException.Kind.UNAVAILABLE,
                    "The OpenSearch index store could not be read; try again later.", e);
        }
        final String recorded = store
                .flatMap(s -> slot == DriftSlot.LIVE ? s.live() : s.working())
                .orElse(null);
        if (recorded == null) {
            if (phase.isReadEnabled()) {
                throw new DriftException(DriftException.Kind.CONFLICT, "The OpenSearch store, which"
                        + " production reads, has no " + slot.wireName() + " index, so production cannot"
                        + " search that slot. Run a full reindex to record it.");
            }
            return Optional.ofNullable(derived);
        }
        if (derived != null && !derived.equals(recorded)) {
            throw new DriftException(DriftException.Kind.CONFLICT, "The " + slot.wireName()
                    + " slot points to " + derived + " in the Elasticsearch store but to " + recorded
                    + " in the OpenSearch store, which production reads; the last switchover did not"
                    + " reach the OpenSearch store. Run a full reindex to bring them back together.");
        }
        return Optional.of(recorded);
    }

    /**
     * Whether a full reindex is running. The answer only decides one notice on the page, so a failed
     * check does not fail the call: it is reported to {@code onFailure} and read as "not running".
     *
     * @param check     asks the index API
     * @param onFailure receives the failure of {@code check}
     * @return the check's answer, or false when it failed
     */
    static boolean fullReindexInProgress(final Callable<Boolean> check,
            final Consumer<Throwable> onFailure) {
        return Try.of(check::call).onFailure(onFailure).getOrElse(false);
    }
}
