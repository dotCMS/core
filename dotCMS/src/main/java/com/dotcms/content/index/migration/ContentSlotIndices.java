package com.dotcms.content.index.migration;

import com.dotcms.content.elasticsearch.business.IndiciesInfo;
import com.dotcms.content.index.IndexConfigHelper;
import com.dotcms.content.index.IndexTag;
import com.dotcms.content.index.VersionedIndices;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.exception.DotRuntimeException;
import com.dotmarketing.util.Logger;
import io.vavr.control.Try;
import com.dotmarketing.util.UtilMethods;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * The physical index each content slot points to on each engine, read from the stores that record
 * them. Shared by the readiness report and the drift report so both always talk about the same
 * index.
 *
 * <p>Before Phase 3 both engines stay on one generation, so the OpenSearch name is the Elasticsearch
 * name tagged {@code .os}. From Phase 3 on they can diverge, so each name is read from its own store
 * (issue #37635).</p>
 */
public class ContentSlotIndices {

    private final Supplier<IndiciesInfo> indiciesSupplier;
    private final Supplier<Optional<VersionedIndices>> versionedIndicesSupplier;

    /**
     * Creates the resolver from the two stores.
     *
     * @param indiciesSupplier         reads the Elasticsearch store ({@link IndiciesInfo})
     * @param versionedIndicesSupplier reads the OpenSearch store ({@link VersionedIndices})
     */
    public ContentSlotIndices(final Supplier<IndiciesInfo> indiciesSupplier,
            final Supplier<Optional<VersionedIndices>> versionedIndicesSupplier) {
        this.indiciesSupplier = indiciesSupplier;
        this.versionedIndicesSupplier = versionedIndicesSupplier;
    }

    /**
     * The resolver over the live stores.
     *
     * @return a resolver that reads both stores on every {@link #lookup()}
     */
    public static ContentSlotIndices fromStores() {
        return new ContentSlotIndices(ContentSlotIndices::loadIndicies,
                ContentSlotIndices::loadVersionedIndices);
    }

    /**
     * The Elasticsearch index store — the source of the active pointers before Phase 3.
     *
     * <p>Propagates rather than swallowing: a read that threw is a different fact from a store that
     * holds nothing, and only {@link #lookup()} can act on the difference. Returning
     * {@code null} for both would make the report tell an operator to reindex when the real problem
     * is that the database could not be read (issue #37635).</p>
     */
    static IndiciesInfo loadIndicies() {
        return Try.of(() -> APILocator.getIndiciesAPI().loadIndicies())
                .getOrElseThrow(e -> new DotRuntimeException(
                        "Could not load content indices", e));
    }

    /** The OpenSearch index store — the Phase 3 source of the active pointers. Propagates, as above. */
    static Optional<VersionedIndices> loadVersionedIndices() {
        return Try.of(() -> APILocator.getVersionedIndicesAPI().loadDefaultVersionedIndices())
                .getOrElseThrow(e -> new DotRuntimeException(
                        "Could not load the OpenSearch index store", e));
    }

    /**
     * One slot's physical index name on each engine; either may be null when that engine has none.
     *
     * @param es the Elasticsearch name, cluster-prefixed
     * @param os the OpenSearch name, cluster-prefixed and tagged {@code .os}
     */
    public record SlotPointers(String es, String os) {

        /**
         * Whether neither engine has a name for the slot.
         *
         * @return true when both names are unset
         */
        public boolean isUnset() {
            return !UtilMethods.isSet(es) && !UtilMethods.isSet(os);
        }
    }

    /**
     * The outcome of reading the stores: the pointers of both slots, or why a store could not be read.
     *
     * @param working the working slot's pointers; null when {@code failure} is set
     * @param live    the live slot's pointers; null when {@code failure} is set
     * @param failure why a store could not be read, or null
     */
    public record Lookup(SlotPointers working, SlotPointers live, String failure) {

        /**
         * Whether the stores were read but name no index for either slot.
         *
         * @return true when both slots are unset
         */
        public boolean hasNoPointers() {
            return working.isUnset() && live.isUnset();
        }

        /** The stores were read; these are the pointers. */
        static Lookup of(final SlotPointers working, final SlotPointers live) {
            return new Lookup(working, live, null);
        }

        /** A store could not be read; nothing is known about the pointers. */
        static Lookup failed(final String reason) {
            return new Lookup(null, null, reason);
        }
    }

    /**
     * Reads the active pointers of both slots for both engines.
     *
     * <p>The Elasticsearch store may legitimately have nothing there: an installation that reindexed
     * at Phase 3 on a build that still purged those rows has lost the name for good.</p>
     *
     * <p>A store read that throws is reported as a failure rather than as an empty store, because the
     * two call for opposite operator actions. Either store failing is fatal: half a comparison would be
     * presented as a whole one.</p>
     *
     * @return the pointers, or the reason they could not be read
     */
    public Lookup lookup() {
        final IndiciesInfo info;
        try {
            info = indiciesSupplier.get();
        } catch (Exception e) {
            return readFailure("the Elasticsearch index store", e);
        }
        final String esWorking = info == null ? null : info.getWorking();
        final String esLive = info == null ? null : info.getLive();

        if (!IndexConfigHelper.isMigrationComplete()) {
            return Lookup.of(
                    new SlotPointers(esWorking, tagOrNull(esWorking)),
                    new SlotPointers(esLive, tagOrNull(esLive)));
        }

        final Optional<VersionedIndices> versioned;
        try {
            versioned = versionedIndicesSupplier.get();
        } catch (Exception e) {
            return readFailure("the OpenSearch index store", e);
        }
        return Lookup.of(
                new SlotPointers(esWorking,
                        versioned.flatMap(VersionedIndices::working).orElse(null)),
                new SlotPointers(esLive,
                        versioned.flatMap(VersionedIndices::live).orElse(null)));
    }

    private static String tagOrNull(final String esName) {
        return UtilMethods.isSet(esName) ? IndexTag.OS.tag(esName) : null;
    }

    /** Logs the store read failure and turns it into the reason carried back to the operator. */
    private static Lookup readFailure(final String store, final Exception e) {
        Logger.warn(ContentSlotIndices.class,
                "Could not read " + store + " to resolve the content indices: " + e.getMessage(), e);
        return Lookup.failed(store + " could not be read: " + e.getMessage());
    }
}
