import { Observable } from 'rxjs';

import { HttpClient } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';

import { map } from 'rxjs/operators';

import { DotCMSResponse } from '@dotcms/dotcms-models';

import {
    ObservabilityActiveChanges,
    ObservabilityAuditStream,
    ObservabilityHealth,
    ObservabilityLoggingChange,
    ObservabilityLogProfile,
    ObservabilityMetrics
} from '../models/observability.models';

const HEALTH_URL = '/api/v1/observability/health';
const AUDIT_URL = '/api/v1/observability/audit';
const METRICS_URL = '/api/v1/observability/metrics';
const LOGGING_URL = '/api/v1/observability/logging';

/** Calls `/api/v1/observability/*`. Errors reach the caller unchanged. */
@Injectable({ providedIn: 'root' })
export class DotObservabilityService {
    readonly #http = inject(HttpClient);

    /** Reads the node's health. Runs no check. */
    getHealth(): Observable<ObservabilityHealth> {
        return this.#http
            .get<DotCMSResponse<ObservabilityHealth>>(HEALTH_URL)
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
                    changes: response.entity,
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
            .pipe(map((response) => response.entity));
    }

    /** Reads one change, with its confirmations recomputed. */
    getChange(changeId: string): Observable<ObservabilityLoggingChange> {
        return this.#http
            .get<DotCMSResponse<ObservabilityLoggingChange>>(this.#changeUrl(changeId))
            .pipe(map((response) => response.entity));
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
            .pipe(map((response) => response.entity));
    }

    /** Turns an active change off for every node. */
    turnOffChange(changeId: string): Observable<ObservabilityLoggingChange> {
        return this.#http
            .delete<DotCMSResponse<ObservabilityLoggingChange>>(this.#changeUrl(changeId))
            .pipe(map((response) => response.entity));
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

    /** Reads the node's latest figures. */
    getMetrics(): Observable<ObservabilityMetrics> {
        return this.#http
            .get<DotCMSResponse<ObservabilityMetrics>>(METRICS_URL)
            .pipe(map((response) => response.entity));
    }
}
