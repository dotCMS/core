import { Observable } from 'rxjs';

import { HttpClient, HttpParams } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';

import { map } from 'rxjs/operators';

import { DotCMSResponse } from '@dotcms/dotcms-models';

import { LogEntries, LogPaging, LogViewerFilter } from '../models/log-viewer.models';

const LOGS_URL = '/api/v1/observability/logs';

/** The filter as query parameters, leaving out what is not set. */
function filterParams(filter: LogViewerFilter): Record<string, string> {
    const params: Record<string, string> = {};
    if (filter.level) {
        params['level'] = filter.level;
    }
    if (filter.logger.length) {
        params['logger'] = filter.logger.join(',');
    }
    if (filter.names.length) {
        params['names'] = filter.names.join(',');
    }
    if (filter.text) {
        params['text'] = filter.text;
    }
    if (filter.from) {
        params['from'] = filter.from;
    }
    if (filter.to) {
        params['to'] = filter.to;
    }

    return params;
}

/** Calls `/api/v1/observability/logs`. Errors reach the caller unchanged. */
@Injectable({ providedIn: 'root' })
export class DotObservabilityLogsService {
    readonly #http = inject(HttpClient);

    /** Reads one page of this node's held entries. */
    getLogs(filter: LogViewerFilter, paging: LogPaging): Observable<LogEntries> {
        const params: Record<string, string> = filterParams(filter);
        for (const [key, value] of Object.entries(paging)) {
            if (value !== undefined) {
                params[key] = String(value);
            }
        }

        return this.#http
            .get<
                DotCMSResponse<LogEntries>
            >(LOGS_URL, { params: new HttpParams({ fromObject: params }) })
            .pipe(map((response) => response.entity));
    }

    /** The address that downloads every held entry matching the filter, times in `tz`. */
    downloadUrl(filter: LogViewerFilter, tz: string): string {
        const params = new URLSearchParams({ ...filterParams(filter), nodes: 'this', tz });

        return `${LOGS_URL}/download?${params.toString()}`;
    }
}
