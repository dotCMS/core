import { Observable } from 'rxjs';

import { HttpClient, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';

import { map } from 'rxjs/operators';

import {
    DotCMSResponse,
    DotLayoutImpact,
    DotLayoutImpactRequest,
    DotLayoutScopeInfo,
    DotPageRender,
    DotPageRenderParameters,
    DotTemplateDesigner
} from '@dotcms/dotcms-models';

import { DotSessionStorageService } from '../dot-session-storage/dot-session-storage.service';

/**
 * Provide util methods interact with layout API
 *
 * @export
 * @class DotPageLayoutService
 */
@Injectable()
export class DotPageLayoutService {
    private http = inject(HttpClient);
    private readonly dotSessionStorageService = inject(DotSessionStorageService);

    /**
     * Save the layout of a page
     *
     * @param {string} pageIdentifier
     * @param {DotLayout} DotTemplateDesignerPayload
     * @returns {Observable<DotPageRender>}
     * @memberof DotPageLayoutService
     */
    save(pageIdentifier: string, dotLayout: DotTemplateDesigner): Observable<DotPageRender> {
        const url = `/api/v1/page/${pageIdentifier}/layout`;
        const params = this.#variantParams();

        return this.http
            .post<DotCMSResponse<DotPageRenderParameters>>(url, dotLayout, { params })
            .pipe(
                map((response) => response.entity),
                map(
                    (dotPageRenderResponse: DotPageRenderParameters) =>
                        new DotPageRender(dotPageRenderResponse)
                )
            );
    }

    /**
     * Get what a layout change on a page can apply to, and how many pages its template has
     *
     * @param pageIdentifier the page being edited
     */
    getScope(pageIdentifier: string): Observable<DotLayoutScopeInfo> {
        return this.http
            .get<
                DotCMSResponse<DotLayoutScopeInfo>
            >(`/api/v1/page/${pageIdentifier}/layout/scope`, { params: this.#variantParams() })
            .pipe(map((response) => response.entity));
    }

    /**
     * Count the content that leaves the pages if some containers are removed. It changes nothing.
     *
     * @param pageIdentifier the page being edited
     * @param request the containers, and what the change applies to
     */
    getImpact(
        pageIdentifier: string,
        request: DotLayoutImpactRequest
    ): Observable<DotLayoutImpact> {
        return this.http
            .post<
                DotCMSResponse<DotLayoutImpact>
            >(`/api/v1/page/${pageIdentifier}/layout/impact`, request, { params: this.#variantParams() })
            .pipe(map((response) => response.entity));
    }

    #variantParams(): HttpParams {
        const variantName = this.dotSessionStorageService.getVariationId();

        return variantName ? new HttpParams().set('variantName', variantName) : new HttpParams();
    }
}
