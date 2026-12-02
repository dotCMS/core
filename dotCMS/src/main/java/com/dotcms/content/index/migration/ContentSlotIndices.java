package com.dotcms.content.index.migration;

import com.dotcms.content.elasticsearch.business.IndiciesInfo;
import com.dotcms.content.index.VersionedIndices;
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
            throw new UnsupportedOperationException("not implemented yet");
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
            throw new UnsupportedOperationException("not implemented yet");
        }
    }

    /**
     * Reads the active pointers of both slots for both engines.
     *
     * @return the pointers, or the reason they could not be read
     */
    public Lookup lookup() {
        throw new UnsupportedOperationException("not implemented yet");
    }
}
