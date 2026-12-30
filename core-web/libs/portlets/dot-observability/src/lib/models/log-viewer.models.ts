/**
 * Types for `/api/v1/observability/logs`, matching the backend views. Times are epoch
 * milliseconds; the browser formats them in the administrator's time zone.
 */

import type { ObservabilityNode, ObservabilityNodeAnswer } from './observability.models';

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
    /** The node that wrote it; set only in the all-nodes view. */
    serverId?: string;
    nodeName?: string;
}

/** How one node answered the all-nodes view. */
export interface LogNodeAnswer extends ObservabilityNode {
    self: boolean;
    answer: ObservabilityNodeAnswer;
    /** When the node started capturing; a new value means it restarted. */
    capturingSince?: number | null;
    /** The most entries its own buffer holds; null when it did not answer. */
    maxEntries?: number | null;
    /** How many of its entries match the filters; null when it did not answer. */
    matched?: number | null;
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
    /** All-nodes view only: each answering node's cursor, by server id. */
    cursors?: Record<string, number>;
    /** All-nodes view only: how each running node answered. */
    nodes?: LogNodeAnswer[];
}

/** Which nodes to read: this one, or every running node. */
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

/**
 * Paging of `GET /logs`: newer than `after`, older than `before`, at most `limit`. For every node,
 * `after` holds each node's cursor by server id.
 */
export interface LogPaging {
    after?: number | Record<string, number>;
    before?: number;
    limit?: number;
}

/**
 * What identifies an entry in the list: its sequence number, with its node in the all-nodes view,
 * where two nodes can hold the same sequence number.
 */
export function logEntryKey(entry: Pick<LogEntry, 'seq' | 'serverId'>): string {
    return `${entry.serverId ?? ''}:${entry.seq}`;
}

/** True for a message over several lines or an entry with a stack trace. */
export function logEntryContinues(entry: LogEntry): boolean {
    return entry.thrown !== null || entry.message.includes('\n');
}
