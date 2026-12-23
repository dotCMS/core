import { Observable } from 'rxjs';

import { HttpClient, HttpHeaders, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';

import { map, take } from 'rxjs/operators';

import {
    DotActionBulkRequestOptions,
    DotCMSContentlet,
    DotActionBulkResult,
    DotFireDefaultActionResult
} from '@dotcms/dotcms-models';

export interface DotActionRequestOptions {
    contentType?: string;
    data: { [key: string]: string };
    action: ActionToFire;
    individualPermissions?: { [key: string]: string[] };
    formData?: FormData;
    /** Language of the contentlet version to fire against (sent as `?language=`). */
    language?: string | number;
}

export interface DotFireActionOptions<T> {
    actionId: string;
    inode?: string;
    identifier?: string;
    data?: T;
    /**
     * The experiment variant to fire in, sent as the `variantName` query param, never in the body.
     * Absent means the default variant.
     */
    variantName?: string;
}

export interface DotFireDefaultActionOptions {
    action: string;
    inodes: string[];
}

enum ActionToFire {
    NEW = 'NEW',
    DESTROY = 'DESTROY',
    PUBLISH = 'PUBLISH',
    EDIT = 'EDIT'
}

@Injectable()
export class DotWorkflowActionsFireService {
    private readonly BASE_URL = '/api/v1/workflow';
    private readonly httpClient = inject(HttpClient);
    private readonly defaultHeaders = new HttpHeaders()
        .set('Accept', '*/*')
        .set('Content-Type', 'application/json');

    /**
     * Fire a workflow action over a contentlet. The inode, identifier and experiment variant
     * travel as query params; `data` is the request body.
     *
     * @template T
     * @param {DotFireActionOptions<T>} options
     * @return {*}  {Observable<DotCMSContentlet>}
     * @memberof DotWorkflowActionsFireService
     */
    fireTo<T = Record<string, string>>(
        options: DotFireActionOptions<T>
    ): Observable<DotCMSContentlet> {
        return this.fire(`${this.BASE_URL}/actions/${options.actionId}/fire`, options);
    }

    /**
     * Fires a system action (`EDIT` or `PUBLISH`, in `actionId`) over one contentlet, with the
     * same params and body as {@link fireTo}. The backend maps it to a workflow action, or saves
     * or publishes directly when the content has none, as sites do.
     *
     * @template T
     * @param {DotFireActionOptions<T>} options
     * @return {*}  {Observable<DotCMSContentlet>}
     * @memberof DotWorkflowActionsFireService
     */
    fireSystemAction<T = Record<string, string>>(
        options: DotFireActionOptions<T>
    ): Observable<DotCMSContentlet> {
        return this.fire(`${this.BASE_URL}/actions/default/fire/${options.actionId}`, options);
    }

    private fire<T>(
        url: string,
        { inode, data, identifier, variantName }: DotFireActionOptions<T>
    ): Observable<DotCMSContentlet> {
        let urlParams = new HttpParams().set('indexPolicy', 'WAIT_FOR');

        if (inode) {
            urlParams = urlParams.set('inode', inode);
        }

        if (identifier) {
            urlParams = urlParams.set('identifier', identifier);
        }

        if (variantName) {
            urlParams = urlParams.set('variantName', variantName);
        }

        return this.httpClient
            .put<{ entity: DotCMSContentlet }>(url, data, {
                headers: this.defaultHeaders,
                params: urlParams
            })
            .pipe(map((x) => x?.entity));
    }

    /**
     * Fire a default workflow action over one or multiple contentlets.
     *
     * Resolves to the endpoint's `{ results, summary }` entity — **not** a contentlet list, which is
     * what this used to claim. Individual contentlets can fail while the request itself succeeds
     * with a 200, so callers reporting an outcome must read `summary.successCount` /
     * `summary.failCount` rather than assume every inode they sent was acted on.
     *
     * @param {DotFireDefaultActionOptions} options
     * @return {*}  {Observable<DotFireDefaultActionResult>}
     * @memberof DotWorkflowActionsFireService
     */
    fireDefaultAction(
        options: DotFireDefaultActionOptions
    ): Observable<DotFireDefaultActionResult> {
        const { action, inodes } = options;
        const url = `${this.BASE_URL}/actions/default/fire/${action}`;
        const urlParams = new HttpParams().set('indexPolicy', 'WAIT_FOR');
        const body = {
            contentlet: inodes.map((inode) => ({ inode }))
        };

        return this.httpClient
            .post<{ entity: DotFireDefaultActionResult }>(url, body, {
                headers: this.defaultHeaders,
                params: urlParams
            })
            .pipe(map((x) => x?.entity));
    }

    /**
     * Fire a workflow action over a contentlet
     *
     * @param {DotActionBulkRequestOptions} data
     * @returns Observable<DotActionBulkResult> // contentlet
     * @memberof DotWorkflowActionsFireService
     */
    bulkFire(data: DotActionBulkRequestOptions): Observable<DotActionBulkResult> {
        return this.httpClient
            .put<{ entity: DotActionBulkResult }>(
                `${this.BASE_URL}/contentlet/actions/bulk/fire`,
                data,
                {
                    headers: this.defaultHeaders
                }
            )
            .pipe(map((x) => x?.entity));
    }

    /**
     * Fire a "NEW" action over the content type received with the specified data
     *
     * @param {contentType} string
     * @param {[key: string]: string} data
     * @returns Observable<T>
     *
     * @memberof DotWorkflowActionsFireService
     */
    newContentlet<T>(
        contentType: string,
        data: { [key: string]: string },
        formData?: FormData
    ): Observable<T> {
        return this.request<T>({ contentType, data, action: ActionToFire.NEW, formData });
    }

    /**
     * Fire a "NEW" action resolving the content type from a base type instead of an explicit
     * content type. The base type is sent in the contentlet body (no `contentType`), so the
     * backend resolves the matching content type for that base type (e.g. `FILEASSET`, `DOTASSET`).
     *
     * @template T
     * @param {string} baseType the base type to resolve the content type from
     * @param {{ [key: string]: string }} data
     * @param {FormData} [formData]
     * @returns Observable<T>
     * @memberof DotWorkflowActionsFireService
     */
    newContentletByBaseType<T>(
        baseType: string,
        data: { [key: string]: string },
        formData?: FormData
    ): Observable<T> {
        return this.request<T>({ data: { baseType, ...data }, action: ActionToFire.NEW, formData });
    }

    /**
     * Fire a "PUBLISH" action over the content type received with the specified data
     *
     * @template T
     * @param {string} contentType
     * @param {{ [key: string]: string}} data
     * @returns {Observable<T>}
     * @memberof DotWorkflowActionsFireService
     */
    publishContentlet<T>(
        contentType: string,
        data: { [key: string]: string },
        individualPermissions?: { [key: string]: string[] }
    ): Observable<T> {
        return this.request<T>({
            contentType,
            data,
            action: ActionToFire.PUBLISH,
            individualPermissions
        });
    }

    /**
     * Fire an "EDIT" action over the content type received with the specified data
     *
     * @template T
     * @param {string} contentType
     * @param {{ [key: string]: unknown}} data
     * @return {*}  {Observable<T>}
     * @memberof DotWorkflowActionsFireService
     */
    saveContentlet<T>(data: { [key: string]: string }): Observable<T> {
        return this.request<T>({
            data,
            action: ActionToFire.EDIT
        });
    }

    /**
     * Fire the default PUBLISH action against an existing contentlet, resolved by the
     * `identifier` in `data` and the given language. Used to check in and publish a new
     * version of the `dotAsset` referenced by an Image/File field from the image editor.
     *
     * @template T
     * @param {{ [key: string]: string }} data contentlet fields (must include `identifier`)
     * @param {string | number} [language] language of the version to fire against
     * @returns {Observable<T>}
     * @memberof DotWorkflowActionsFireService
     */
    publishContentletByIdentifier<T>(
        data: { [key: string]: string },
        language?: string | number
    ): Observable<T> {
        return this.request<T>({
            data,
            action: ActionToFire.PUBLISH,
            language
        });
    }

    /**
     * Fire an "DELETE" action over the content type received with the specified data
     *
     * @template T
     * @param {{ [key: string]: unknown}} data
     * @return {*}  {Observable<T>}
     * @memberof DotWorkflowActionsFireService
     */
    deleteContentlet<T>(data: { [key: string]: string }): Observable<T> {
        return this.request<T>({
            data,
            action: ActionToFire.DESTROY
        });
    }

    /**
     * Fire a "PUBLISH" action over the content type received and append the wait for index attr
     *
     * @template T
     * @param {string} contentType
     * @param {{ [key: string]: unknown}} data
     * @returns {Observable<T>}
     * @memberof DotWorkflowActionsFireService
     */
    publishContentletAndWaitForIndex<T>(
        contentType: string,
        data: { [key: string]: string | number },
        individualPermissions?: { [key: string]: string[] }
    ): Observable<T> {
        return this.publishContentlet(
            contentType,
            {
                ...data,
                ...{ indexPolicy: 'WAIT_FOR' }
            },
            individualPermissions
        );
    }

    private request<T>({
        contentType,
        data,
        action,
        individualPermissions,
        formData,
        language
    }: DotActionRequestOptions): Observable<T> {
        let url = `${this.BASE_URL}/actions/default/fire/${action}`;

        const contentlet = contentType ? { contentType: contentType, ...data } : data;
        const bodyRequest = individualPermissions
            ? { contentlet, individualPermissions }
            : { contentlet };
        const params = new URLSearchParams({});

        if (language !== undefined && language !== null && `${language}` !== '') {
            params.append('language', `${language}`);
        }

        // It's not best approach but this legacy code
        if (contentlet['inode']) {
            params.append('inode', contentlet['inode']);
            delete contentlet['inode'];
        }

        if (contentlet['indexPolicy']) {
            params.append('indexPolicy', contentlet['indexPolicy']);
            delete contentlet['indexPolicy'];
        }

        if (contentlet['variantName']) {
            params.append('variantName', contentlet['variantName']);
            delete contentlet['variantName'];
        }

        if (params.toString()) {
            url = `${url}?${params.toString()}`;
        }

        if (formData) {
            formData.append('json', JSON.stringify(bodyRequest));
        }

        return this.httpClient
            .put<{ entity: T }>(url, formData ? formData : bodyRequest, {
                headers: formData ? new HttpHeaders() : this.defaultHeaders
            })
            .pipe(
                take(1),
                map((x) => x?.entity)
            );
    }
}
