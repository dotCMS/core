/**
 * Types for `/api/v1/observability/logs`, matching the backend views. Times are epoch
 * milliseconds; the browser formats them in the administrator's time zone.
 */

import type { ObservabilityNode } from './observability.models';

/** The levels an entry can have, from the most detailed to the most serious. */
export const LOG_LEVELS = ['TRACE', 'DEBUG', 'INFO', 'WARN', 'ERROR', 'FATAL'] as const;

export type LogLevel = (typeof LOG_LEVELS)[number];

export interface LogEntry {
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

export interface LogNotHeld {
    count: number;
    first: number | null;
    last: number | null;
}

export interface LogLevelNote {
    name: string;
    effectiveLevel: string;
}

export interface LogEntries {
    node: ObservabilityNode;
    generatedAt: string;
    entries: LogEntry[];
    matched: number;
    skipped: number;
    missed: number;
    /** True when the cursor sent was beyond every entry held, as after a restart: start again. */
    reset: boolean;
    cursor: number;
    earliestTimestamp: number | null;
    heldEntries: number;
    capturingSince: number | null;
    maxEntries: number;
    maxBytes: number;
    notHeld: LogNotHeld;
    levelNotes: LogLevelNote[];
}

/** Which nodes to read: this one, or every node (not offered yet). */
export type LogViewerNodes = 'this' | 'all';

/** The Log viewer's filters, kept in the address. */
export interface LogViewerFilter {
    level: LogLevel | null;
    logger: string[];
    names: string[];
    text: string;
    /** ISO-8601 instants, inclusive. */
    from: string | null;
    to: string | null;
    nodes: LogViewerNodes;
    follow: boolean;
}

/** Paging of `GET /logs`: newer than `after`, older than `before`, at most `limit`. */
export interface LogPaging {
    after?: number;
    before?: number;
    limit?: number;
}

/** True for a message over several lines or an entry with a stack trace. */
export function logEntryContinues(entry: LogEntry): boolean {
    return entry.thrown !== null || entry.message.includes('\n');
}
