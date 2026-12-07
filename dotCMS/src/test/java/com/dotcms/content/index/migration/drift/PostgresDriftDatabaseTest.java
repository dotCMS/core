package com.dotcms.content.index.migration.drift;

import static org.junit.jupiter.api.Assertions.assertThrows;

import com.dotcms.content.index.migration.drift.DriftCursor.DbKey;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Every drift statement first asks the call's budget whether it may still run. These tests prove the
 * budget is consulted before the database is touched (no connection exists in a unit test, so reaching
 * the database would fail differently).
 */
class PostgresDriftDatabaseTest {

    private static final PostgresDriftDatabase EXPIRED = new PostgresDriftDatabase(() -> {
        throw new DriftDeadlineReached();
    });

    /** A window is not read once the deadline has passed. */
    @Test
    void window_checksBudgetFirst() {
        assertThrows(DriftDeadlineReached.class, () -> EXPIRED.window(null, 10));
    }

    /** A primary key lookup is not run once the deadline has passed. */
    @Test
    void findByKeys_checksBudgetFirst() {
        assertThrows(DriftDeadlineReached.class,
                () -> EXPIRED.findByKeys(List.of(new DbKey("a", 1, "DEFAULT"))));
    }

    /** The journal is not read once the deadline has passed. */
    @Test
    void journal_checksBudgetFirst() {
        assertThrows(DriftDeadlineReached.class, () -> EXPIRED.journal(List.of("a")));
    }
}
