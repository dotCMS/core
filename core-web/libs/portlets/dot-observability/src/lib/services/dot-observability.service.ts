import { Observable } from 'rxjs';

import { HttpClient } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';

import { map } from 'rxjs/operators';

import { DotCMSResponse } from '@dotcms/dotcms-models';

import { ObservabilityAuditStream, ObservabilityHealth } from '../models/observability.models';

const HEALTH_URL = '/api/v1/observability/health';
const AUDIT_URL = '/api/v1/observability/audit';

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

    /** Reads the audit stream's counts since the node started. */
    getAudit(): Observable<ObservabilityAuditStream> {
        return this.#http
            .get<DotCMSResponse<ObservabilityAuditStream>>(AUDIT_URL)
            .pipe(map((response) => response.entity));
    }
}
