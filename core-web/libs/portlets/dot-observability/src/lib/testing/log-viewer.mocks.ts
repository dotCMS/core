import type { LogEntries, LogEntry, LogViewerFilter } from '../models/log-viewer.models';

/** 2026-12-09T14:00:01.512Z, the time of the first mocked entry. */
export const LOG_T0 = Date.UTC(2026, 11, 9, 14, 0, 1, 512);

/** One entry as `GET /logs` returns it; `seq` 1 at {@link LOG_T0} unless overridden. */
export function createLogEntry(overrides: Partial<LogEntry> = {}): LogEntry {
    return {
        seq: 1,
        timestamp: LOG_T0,
        level: 'INFO',
        logger: 'com.dotcms.auth.Login',
        thread: 'http-nio-8080-exec-7',
        message: 'Signed in',
        thrown: null,
        messageTruncated: false,
        thrownTruncated: false,
        ...overrides
    };
}

/** `count` entries with sequences `firstSeq` onwards, one second apart. */
export function createLogEntryRange(firstSeq: number, count: number): LogEntry[] {
    return Array.from({ length: count }, (_, i) =>
        createLogEntry({
            seq: firstSeq + i,
            timestamp: LOG_T0 + i * 1000,
            message: `entry ${firstSeq + i}`
        })
    );
}

/** An answer of `GET /logs`, holding the given entries; the cursor is the last entry's seq. */
export function createLogEntries(overrides: Partial<LogEntries> = {}): LogEntries {
    const entries = overrides.entries ?? [createLogEntry()];

    return {
        node: { serverId: 'a1b2c3d4', name: 'dotcms-node-1' },
        generatedAt: '2026-12-09T14:00:02.004Z',
        entries,
        matched: entries.length,
        skipped: 0,
        missed: 0,
        reset: false,
        cursor: entries.length ? entries[entries.length - 1].seq : 0,
        earliestTimestamp: LOG_T0 - 3_600_000,
        heldEntries: 25_000,
        capturingSince: LOG_T0 - 7_200_000,
        maxEntries: 25_000,
        maxBytes: 50_331_648,
        notHeld: { count: 0, first: null, last: null },
        levelNotes: [],
        ...overrides
    };
}

/** The filter with nothing set, following on, this node: the section's default. */
export function createLogViewerFilter(overrides: Partial<LogViewerFilter> = {}): LogViewerFilter {
    return {
        level: null,
        logger: [],
        names: [],
        text: '',
        from: null,
        to: null,
        nodes: 'this',
        follow: true,
        ...overrides
    };
}
