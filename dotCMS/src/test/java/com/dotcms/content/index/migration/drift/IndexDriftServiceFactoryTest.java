package com.dotcms.content.index.migration.drift;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Whether a full reindex is running only decides one notice on the page, so a failed check must not
 * fail the call. But it must not vanish either: a silent "no reindex" makes differences seen during a
 * rebuild read as real drift. These tests prove a failed check is reported and read as "not running",
 * and that a working check is passed through without reporting anything.
 */
class IndexDriftServiceFactoryTest {

    /** A check that throws is reported once and read as "no full reindex in progress". */
    @Test
    void failedCheck_reported_andReadAsNotRunning() {
        final IllegalStateException failure = new IllegalStateException("index store unreachable");
        final List<Throwable> reported = new ArrayList<>();

        final boolean running = IndexDriftServiceFactory.fullReindexInProgress(() -> {
            throw failure;
        }, reported::add);

        assertFalse(running);
        assertTrue(reported.size() == 1, reported.toString());
        assertSame(failure, reported.get(0));
    }

    /** A check that answers is passed through and nothing is reported. */
    @Test
    void workingCheck_passedThrough_nothingReported() {
        final List<Throwable> reported = new ArrayList<>();

        assertTrue(IndexDriftServiceFactory.fullReindexInProgress(() -> true, reported::add));
        assertFalse(IndexDriftServiceFactory.fullReindexInProgress(() -> false, reported::add));
        assertTrue(reported.isEmpty(), reported.toString());
    }
}
