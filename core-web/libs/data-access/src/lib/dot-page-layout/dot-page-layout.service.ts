import { Observable } from 'rxjs';

import { HttpClient, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';

import { map } from 'rxjs/operators';

import {
    DotCMSResponse,
    DotLayoutReference,
    DotPageRender,
    DotPageRenderParameters,
    DotTemplate,
    DotTemplateDesigner
} from '@dotcms/dotcms-models';

import { DotSessionStorageService } from '../dot-session-storage/dot-session-storage.service';

/** The most templates one search gets. The user finds the others by name. */
const MAX_TEMPLATES = 100;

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
     * Get the template a page takes its layout from, how many pages use it, and what a layout
     * change on the page can apply to
     *
     * @param pageIdentifier the page being edited
     */
    getReference(pageIdentifier: string): Observable<DotLayoutReference> {
        return this.http
            .get<
                DotCMSResponse<DotLayoutReference>
            >(`/api/v1/page/${pageIdentifier}/layout/reference`, { params: this.#variantParams() })
            .pipe(map((response) => response.entity));
    }

    /**
     * Set the template a page uses, in a new working version of the page. The live page keeps its
     * template until the page is published.
     *
     * @param page the page being edited, by its working version
     * @param templateId the template to use from now on
     */
    setTemplate(
        { identifier, inode }: { identifier: string; inode: string },
        templateId: string
    ): Observable<void> {
        const params = this.#variantParams().set('inode', inode).set('indexPolicy', 'WAIT_FOR');

        return this.http
            .put(
                '/api/v1/workflow/actions/default/fire/EDIT',
                { contentlet: { identifier, inode, template: templateId } },
                { params }
            )
            .pipe(map(() => undefined));
    }

    /**
     * Find shared templates by title. A template that belongs to one page is never among them.
     *
     * @param title part of the title, or nothing to get the first templates
     */
    findTemplates(title: string): Observable<DotTemplate[]> {
        const params = new HttpParams()
            .set('per_page', MAX_TEMPLATES)
            .set('orderby', 'title')
            .set('direction', 'ASC')
            .set('filter', title);

        return this.http
            .get<DotCMSResponse<DotTemplate[]>>('/api/v1/templates', { params })
            .pipe(map((response) => response.entity));
    }

    #variantParams(): HttpParams {
        const variantName = this.dotSessionStorageService.getVariationId();

        return variantName ? new HttpParams().set('variantName', variantName) : new HttpParams();
    }
}
