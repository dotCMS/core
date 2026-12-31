import { Observable } from 'rxjs';

import { HttpClient } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';

import { map } from 'rxjs/operators';

import { DotCMSResponse } from '@dotcms/dotcms-models';

import {
    ObservabilityActiveChanges,
    ObservabilityAuditStream,
    ObservabilityChangeRecordEntry,
    ObservabilityHealth,
    ObservabilityLevelChangeResult,
    ObservabilityLoggerState,
    ObservabilityLoggingChange,
    ObservabilityLogProfile,
    ObservabilityMetrics,
    ObservabilityNodeOption,
    ObservabilityPage,
    OBSERVABILITY_ROOT_LOGGER
} from '../models/observability.models';

const HEALTH_URL = '/api/v1/observability/health';
const AUDIT_URL = '/api/v1/observability/audit';
const METRICS_URL = '/api/v1/observability/metrics';
const LOGGING_URL = '/api/v1/observability/logging';
const NODES_URL = '/api/v1/observability/nodes';
/** The server lists the root logger under the empty name; the portlet and the write API call it ROOT. */
const rootName = (name: string): string => name || OBSERVABILITY_ROOT_LOGGER;

/** A change with the root logger named ROOT. */
function namedRoot<T extends { names: string[] }>(change: T): T {
    return { ...change, names: change.names.map(rootName) };
}

/** The page size of the logger search and the record of changes. */
export const OBSERVABILITY_PAGE_SIZE = 50;

type PagedResponse<T> = DotCMSResponse<T[]> & {
    pagination?: { totalEntries: number } | null;
};

/** The items of a paged answer with its total; the item count when the answer has no paging. */
function toPage<T>(response: PagedResponse<T>): ObservabilityPage<T> {
    const items = response.entity ?? [];

    return { items, totalEntries: response.pagination?.totalEntries ?? items.length };
}

/** Calls `/api/v1/observability/*`. Errors reach the caller unchanged. */
@Injectable({ providedIn: 'root' })
export class DotObservabilityService {
    readonly #http = inject(HttpClient);

    /** Reads the running nodes, this one first. Asks no node anything. */
    getNodes(): Observable<ObservabilityNodeOption[]> {
        return this.#http
            .get<DotCMSResponse<{ nodes: ObservabilityNodeOption[] }>>(NODES_URL)
            .pipe(map((response) => response.entity.nodes));
    }

    /** Reads a node's health, this node's when none is given. Runs no check. */
    getHealth(node: string | null = null): Observable<ObservabilityHealth> {
        return this.#http
            .get<
                DotCMSResponse<ObservabilityHealth>
            >(node ? this.#nodeUrl(node, 'health') : HEALTH_URL)
            .pipe(map((response) => response.entity));
    }

    /** Runs every check once and answers with the new results. */
    rerunHealth(): Observable<ObservabilityHealth> {
        return this.#http
            .post<DotCMSResponse<ObservabilityHealth>>(`${HEALTH_URL}/rerun`, null)
            .pipe(map((response) => response.entity));
    }

    /** Lists the shipped log profiles, each with its active change if it is on. */
    getLogProfiles(): Observable<ObservabilityLogProfile[]> {
        return this.#http
            .get<DotCMSResponse<ObservabilityLogProfile[]>>(`${LOGGING_URL}/profiles`)
            .pipe(map((response) => response.entity));
    }

    /** Lists the active changes with the server time the answer was built. */
    getActiveChanges(): Observable<ObservabilityActiveChanges> {
        return this.#http
            .get<
                DotCMSResponse<ObservabilityLoggingChange[]> & { generatedAt?: string | null }
            >(`${LOGGING_URL}/changes/active`)
            .pipe(
                map((response) => ({
                    changes: response.entity.map(namedRoot),
                    generatedAt: response.generatedAt ?? null
                }))
            );
    }

    /** Turns a profile on for the given minutes; answers with the change and its confirmation. */
    turnOnProfile(
        profileId: string,
        durationMinutes: number
    ): Observable<ObservabilityLoggingChange> {
        return this.#http
            .post<DotCMSResponse<ObservabilityLoggingChange>>(`${LOGGING_URL}/changes`, {
                type: 'PROFILE',
                profileId,
                durationMinutes
            })
            .pipe(map((response) => namedRoot(response.entity)));
    }

    /** Reads one change, with its confirmations recomputed. */
    getChange(changeId: string): Observable<ObservabilityLoggingChange> {
        return this.#http
            .get<DotCMSResponse<ObservabilityLoggingChange>>(this.#changeUrl(changeId))
            .pipe(map((response) => namedRoot(response.entity)));
    }

    /** Moves the end of an active change later by the given minutes. */
    extendChange(
        changeId: string,
        extendByMinutes: number
    ): Observable<ObservabilityLoggingChange> {
        return this.#http
            .patch<DotCMSResponse<ObservabilityLoggingChange>>(this.#changeUrl(changeId), {
                extendByMinutes
            })
            .pipe(map((response) => namedRoot(response.entity)));
    }

    /** Turns an active change off for every node. */
    turnOffChange(changeId: string): Observable<ObservabilityLoggingChange> {
        return this.#http
            .delete<DotCMSResponse<ObservabilityLoggingChange>>(this.#changeUrl(changeId))
            .pipe(map((response) => namedRoot(response.entity)));
    }

    /** Lists one page of the loggers whose name contains the filter; an empty filter lists all. */
    getLoggers(
        filter: string,
        page: number
    ): Observable<ObservabilityPage<ObservabilityLoggerState>> {
        return this.#http
            .get<PagedResponse<ObservabilityLoggerState>>(`${LOGGING_URL}/loggers`, {
                params: { filter, page, per_page: OBSERVABILITY_PAGE_SIZE }
            })
            .pipe(
                map(toPage),
                map((page) => ({
                    ...page,
                    items: page.items.map((logger) => ({
                        ...logger,
                        name: rootName(logger.name),
                        inheritedFrom:
                            logger.inheritedFrom === null ? null : rootName(logger.inheritedFrom)
                    }))
                }))
            );
    }

    /**
     * Sets a logger's level for every node, and returns the change with the notes the server sent
     * for the person (a protected logger left unchanged, a profile holding the logger, until
     * restart). A duration is sent only for a timed change; a level of INFO or less detailed has
     * none and lasts until restart.
     */
    setLevel(
        name: string,
        level: string,
        durationMinutes: number | null
    ): Observable<ObservabilityLevelChangeResult> {
        const body =
            durationMinutes === null
                ? { type: 'LEVEL', name, level }
                : { type: 'LEVEL', name, level, durationMinutes };

        return this.#http
            .post<
                Omit<DotCMSResponse<ObservabilityLoggingChange>, 'messages'> & {
                    messages?: { message: string }[];
                }
            >(`${LOGGING_URL}/changes`, body)
            .pipe(
                map((response) => ({
                    change: namedRoot(response.entity),
                    messages: (response.messages ?? []).map((note) => note.message)
                }))
            );
    }

    /** Reads one page of the record of changes of the last 30 days, newest first. */
    getHistory(page: number): Observable<ObservabilityPage<ObservabilityChangeRecordEntry>> {
        return this.#http
            .get<PagedResponse<ObservabilityChangeRecordEntry>>(`${LOGGING_URL}/history`, {
                params: { page, per_page: OBSERVABILITY_PAGE_SIZE }
            })
            .pipe(
                map(toPage),
                map((page) => ({ ...page, items: page.items.map(namedRoot) }))
            );
    }

    #changeUrl(changeId: string): string {
        return `${LOGGING_URL}/changes/${encodeURIComponent(changeId)}`;
    }

    /** Reads the audit stream's counts since the node started. */
    getAudit(): Observable<ObservabilityAuditStream> {
        return this.#http
            .get<DotCMSResponse<ObservabilityAuditStream>>(AUDIT_URL)
            .pipe(map((response) => response.entity));
    }

    /** Reads a node's latest figures, this node's when none is given. */
    getMetrics(node: string | null = null): Observable<ObservabilityMetrics> {
        return this.#http
            .get<
                DotCMSResponse<ObservabilityMetrics>
            >(node ? this.#nodeUrl(node, 'metrics') : METRICS_URL)
            .pipe(map((response) => response.entity));
    }

    #nodeUrl(node: string, area: 'health' | 'metrics'): string {
        return `${NODES_URL}/${encodeURIComponent(node)}/${area}`;
    }
}
