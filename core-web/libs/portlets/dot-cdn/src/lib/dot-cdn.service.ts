import { defer, Observable, throwError } from 'rxjs';

import { HttpClient, HttpErrorResponse, HttpStatusCode } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';

import { map } from 'rxjs/operators';

import { DotCMSResponse } from '@dotcms/dotcms-models';
import { GlobalStore } from '@dotcms/store';

import { DotCDNStats, PurgeReturnData, PurgeUrlOptions } from './dot-cdn.models';

export interface StatsRequest {
    hostId: string;
    dateFrom: string;
    dateTo: string;
    hourly?: boolean;
}

@Injectable({
    providedIn: 'root'
})
export class DotCDNService {
    private http = inject(HttpClient);
    private globalStore = inject(GlobalStore);

    /**
     * Loads the CDN statistics of one site. It completes after the single response, so the
     * caller decides when to ask again (for example when the selected site changes).
     */
    requestStats(request: StatsRequest): Observable<DotCDNStats> {
        let url =
            `/api/v1/dotcdn/stats?hostId=${request.hostId}` +
            `&dateFrom=${request.dateFrom}&dateTo=${request.dateTo}`;

        if (request.hourly) {
            url += '&hourly=true';
        }

        return this.http
            .get<DotCMSResponse<DotCDNStats>>(url)
            .pipe(map((response) => response.entity));
    }

    /**
     * Purges the given URLs for the site selected in the toolbar when the result is subscribed to.
     * The site is read once, so a later site switch never repeats the purge.
     */
    purgeCache(urls?: string[]): Observable<PurgeReturnData> {
        return defer(() =>
            this.purgeUrlRequest({
                hostId: this.globalStore.currentSiteId(),
                invalidateAll: false,
                urls
            })
        ).pipe(map((response) => response.entity));
    }

    /**
     * Purges the whole pull zone of the site selected in the toolbar when the result is
     * subscribed to, once.
     */
    purgeCacheAll(): Observable<PurgeReturnData> {
        return defer(() =>
            this.purgeUrlRequest({ hostId: this.globalStore.currentSiteId(), invalidateAll: true })
        ).pipe(map((response) => response.entity));
    }

    private purgeUrlRequest({
        urls = [],
        invalidateAll,
        hostId
    }: PurgeUrlOptions): Observable<DotCMSResponse<PurgeReturnData>> {
        if (!hostId) {
            return throwError(
                () =>
                    new HttpErrorResponse({
                        status: HttpStatusCode.BadRequest,
                        error: { message: 'Select a site before purging' }
                    })
            );
        }

        return this.http.request<DotCMSResponse<PurgeReturnData>>('DELETE', '/api/v1/dotcdn', {
            body: {
                urls,
                invalidateAll,
                hostId
            }
        });
    }
}
