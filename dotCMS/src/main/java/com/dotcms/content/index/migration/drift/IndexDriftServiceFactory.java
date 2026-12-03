package com.dotcms.content.index.migration.drift;

import com.dotcms.cdi.CDIUtils;
import com.dotcms.content.index.IndexConfigHelper.MigrationPhase;
import com.dotcms.content.index.migration.ContentSlotIndices;
import com.dotcms.content.index.migration.ContentSlotIndices.Lookup;
import com.dotcms.content.index.migration.ContentSlotIndices.SlotPointers;
import com.dotcms.content.index.opensearch.OSClientProvider;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.util.Logger;
import io.vavr.control.Try;
import java.time.Clock;
import java.util.Optional;
import java.util.concurrent.Callable;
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
                slot -> activeOsIndex(slots, slot),
                name -> indexExists(client, name),
                () -> fullReindexInProgress(
                        () -> APILocator.getContentletIndexAPI().isInFullReindex(),
                        e -> Logger.warn(IndexDriftServiceFactory.class,
                                "Could not check whether a full reindex is running; the drift page"
                                        + " omits that notice: " + e.getMessage())),
                new DriftPageStep(database, index),
                new DriftReverseStep(database, index),
                new JournalAnnotation(database)::annotate,
                guard,
                clock,
                budget);
    }

    /** The slot's OpenSearch index from the shared resolver; an unreadable store fails the call. */
    private static Optional<String> activeOsIndex(final ContentSlotIndices slots, final DriftSlot slot) {
        final Lookup lookup = slots.lookup();
        if (lookup.failure() != null) {
            throw new DriftException(DriftException.Kind.UNAVAILABLE,
                    "The index store could not be read; try again later.");
        }
        final SlotPointers pointers = slot == DriftSlot.LIVE ? lookup.live() : lookup.working();
        return Optional.ofNullable(pointers.os());
    }

    /**
     * Whether the index exists. A failure to ask is not an answer: it fails the call instead of being
     * read as "missing", which would report the whole slot as drifting.
     */
    private static boolean indexExists(final OpenSearchClient client, final String name) {
        try {
            return client.indices().exists(e -> e.index(name)).value();
        } catch (Exception e) {
            Logger.warn(IndexDriftServiceFactory.class,
                    "Could not check whether " + name + " exists: " + e.getMessage(), e);
            throw new DriftException(DriftException.Kind.UNAVAILABLE,
                    "OpenSearch could not be reached; try again later.", e);
        }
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
