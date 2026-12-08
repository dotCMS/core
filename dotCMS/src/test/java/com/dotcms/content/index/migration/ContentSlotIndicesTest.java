package com.dotcms.content.index.migration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.dotcms.content.elasticsearch.business.IndiciesInfo;
import com.dotcms.content.index.IndexConfigHelper;
import com.dotcms.content.index.IndexTag;
import com.dotcms.content.index.VersionedIndices;
import com.dotcms.content.index.VersionedIndicesImpl;
import com.dotcms.content.index.migration.ContentSlotIndices.Lookup;
import com.dotcms.content.index.migration.ContentSlotIndices.SlotPointers;
import com.dotmarketing.util.Config;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The readiness report and the drift report must name the same index for a slot. These tests pin
 * how that index is resolved, moved here unchanged from {@code ContentIndexMirrorReconciler}: before
 * Phase 3 the OpenSearch name is the Elasticsearch one tagged {@code .os}; from Phase 3 each engine's
 * name comes from its own store; a store that cannot be read is reported, not taken as empty.
 */
class ContentSlotIndicesTest {

    private static final String W = "cluster_abc.working_20261127";
    private static final String L = "cluster_abc.live_20261127";

    private String previousPhase;

    @BeforeEach
    void setUp() {
        previousPhase = Config.getStringProperty(IndexConfigHelper.MigrationPhase.FLAG_KEY, null);
    }

    @AfterEach
    void tearDown() {
        Config.setProperty(IndexConfigHelper.MigrationPhase.FLAG_KEY, previousPhase);
    }

    private static void phase(final int n) {
        Config.setProperty(IndexConfigHelper.MigrationPhase.FLAG_KEY, String.valueOf(n));
    }

    private static IndiciesInfo esStore(final String working, final String live) {
        return new IndiciesInfo.Builder().setWorking(working).setLive(live).build();
    }

    private static Optional<VersionedIndices> osStore(final String working, final String live) {
        return Optional.of(VersionedIndicesImpl.builder()
                .version("3.X")
                .working(Optional.ofNullable(working))
                .live(Optional.ofNullable(live))
                .build());
    }

    /** Before Phase 3 the OpenSearch name is derived from the Elasticsearch one. */
    @Test
    void beforePhase3_osNameIsTaggedEsName() {
        phase(1);
        final Lookup lookup = new ContentSlotIndices(() -> esStore(W, L),
                () -> { throw new AssertionError("the OpenSearch store is not read before Phase 3"); })
                .lookup();
        assertNull(lookup.failure());
        assertEquals(new SlotPointers(W, IndexTag.OS.tag(W)), lookup.working());
        assertEquals(new SlotPointers(L, IndexTag.OS.tag(L)), lookup.live());
        assertFalse(lookup.hasNoPointers());
    }

    /** From Phase 3 each engine's name is read from its own store, and they may differ. */
    @Test
    void phase3_osNameFromItsOwnStore() {
        phase(3);
        final String newWorking = "cluster_abc.working_20261201.os";
        final Lookup lookup = new ContentSlotIndices(() -> esStore(W, L),
                () -> osStore(newWorking, null)).lookup();
        assertNull(lookup.failure());
        assertEquals(new SlotPointers(W, newWorking), lookup.working());
        assertEquals(new SlotPointers(L, null), lookup.live());
    }

    /** The stores are readable but name nothing. */
    @Test
    void noPointers() {
        phase(1);
        final Lookup lookup = new ContentSlotIndices(() -> esStore(null, null), Optional::empty).lookup();
        assertNull(lookup.failure());
        assertTrue(lookup.hasNoPointers());
        assertTrue(lookup.working().isUnset());
    }

    /** The Elasticsearch store cannot be read: reported as a failure, not as an empty store. */
    @Test
    void esStoreUnreadable_failure() {
        phase(1);
        final Lookup lookup = new ContentSlotIndices(() -> { throw new IllegalStateException("boom"); },
                Optional::empty).lookup();
        assertNotNull(lookup.failure());
        assertTrue(lookup.failure().contains("Elasticsearch index store"), lookup.failure());
    }

    /** In Phase 3 the OpenSearch store cannot be read: reported as a failure. */
    @Test
    void phase3_osStoreUnreadable_failure() {
        phase(3);
        final Lookup lookup = new ContentSlotIndices(() -> esStore(W, L),
                () -> { throw new IllegalStateException("boom"); }).lookup();
        assertNotNull(lookup.failure());
        assertTrue(lookup.failure().contains("OpenSearch index store"), lookup.failure());
    }
}
