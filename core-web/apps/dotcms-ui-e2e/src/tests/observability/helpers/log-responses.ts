/** Mocked answers of `GET /api/v1/observability/logs`, in the shape of `contracts/log-viewer-api.md`. */

export interface MockLogEntry {
    seq: number;
    timestamp: number;
    level: string;
    logger: string;
    thread: string;
    message: string;
    thrown: string | null;
    messageTruncated: boolean;
    thrownTruncated: boolean;
}

const T0 = Date.UTC(2026, 11, 9, 14, 0, 0, 0);
const LEVELS = ['TRACE', 'DEBUG', 'INFO', 'WARN', 'ERROR', 'FATAL'];
const LOGGERS = ['com.dotcms.auth.Login', 'com.dotcms.content.Saver', 'org.apache.Foo'];

/** `count` entries with sequences 1 onwards, 10 ms apart, cycling through levels and loggers. */
export function logEntries(count: number): MockLogEntry[] {
    return Array.from({ length: count }, (_, i) => ({
        seq: i + 1,
        timestamp: T0 + i * 10,
        level: LEVELS[i % LEVELS.length],
        logger: LOGGERS[i % LOGGERS.length],
        thread: `worker-${i % 4}`,
        message: i % 50 === 0 ? `entry ${i + 1}\nsecond line of ${i + 1}` : `entry ${i + 1}`,
        thrown:
            i % 100 === 0
                ? `java.lang.IllegalStateException: boom ${i + 1}\n\tat x.Y.z(Y.java:1)`
                : null,
        messageTruncated: false,
        thrownTruncated: false
    }));
}

/** The entity of an answer holding `entries`, with the buffer's state. */
export function logsResponse(entries: MockLogEntry[], overrides: Record<string, unknown> = {}) {
    return {
        node: { serverId: 'a1b2c3d4', name: 'dotcms-node-1' },
        generatedAt: new Date(T0 + 60_000).toISOString(),
        entries,
        matched: entries.length,
        skipped: 0,
        missed: 0,
        cursor: entries.length ? entries[entries.length - 1].seq : 0,
        earliestTimestamp: entries.length ? entries[0].timestamp : null,
        heldEntries: entries.length,
        capturingSince: T0 - 60_000,
        maxEntries: 25_000,
        maxBytes: 50_331_648,
        notHeld: { count: 0, first: null, last: null },
        levelNotes: [],
        ...overrides
    };
}

/**
 * Applies the level, scoped-name, part-of-name and text filters of a request to mocked entries,
 * as the server would, so a spec can check what the table shows after a filter change.
 */
export function filterLike(entries: MockLogEntry[], url: URL): MockLogEntry[] {
    const level = url.searchParams.get('level');
    const names = url.searchParams.get('names')?.split(',').filter(Boolean) ?? [];
    const parts = url.searchParams.get('logger')?.split(',').filter(Boolean) ?? [];
    const text = url.searchParams.get('text')?.toLowerCase();
    const min = level ? LEVELS.indexOf(level) : 0;

    return entries.filter(
        (entry) =>
            LEVELS.indexOf(entry.level) >= min &&
            (!names.length && !parts.length
                ? true
                : names.some(
                      (name) =>
                          entry.logger === name ||
                          entry.logger.startsWith(`${name}.`) ||
                          entry.logger.startsWith(`${name}$`)
                  ) ||
                  parts.some((part) => entry.logger.toLowerCase().includes(part.toLowerCase()))) &&
            (!text || `${entry.message} ${entry.thrown ?? ''}`.toLowerCase().includes(text))
    );
}
