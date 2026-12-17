// TODO: (migration) this needs refactoring there are two method doing the same, there should not be an exclusive method for pagination.

import { Observable } from 'rxjs';

import { HttpClient, HttpHeaders, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';

import { defaultIfEmpty, filter, mergeMap, map, take, toArray } from 'rxjs/operators';

import {
    DotCMSContentType,
    StructureTypeView,
    ContentTypeView,
    DotCopyContentTypeDialogFormFields,
    DotPagination,
    DotContentTypePaginationOptions,
    DotContentTypeSummary,
    DotWritableContentTypesOptions
} from '@dotcms/dotcms-models';
import { hasValidValue } from '@dotcms/utils';

/**
 * Creates HttpParams for content type filtering
 * @param type Comma-separated string of content types
 * @param baseParams Optional base HttpParams to append to
 * @returns HttpParams with type filters added
 */
const generateContentTypeFilter = (type: string, baseParams?: HttpParams): HttpParams => {
    let params = baseParams || new HttpParams();

    if (type && type.length > 0) {
        const types = type.split(',').filter((t) => t.trim());
        types.forEach((typeValue) => {
            params = params.append('type', typeValue.trim());
        });
    }

    return params;
};

@Injectable()
export class DotContentTypeService {
    readonly #httpClient = inject(HttpClient);

    /**
     * Get a content type by id or variable name
     * @param idOrVar content type's id or variable name
     * @returns Content Type
     */
    getContentType(idOrVar: string): Observable<DotCMSContentType> {
        return (
            this.#httpClient
                // Encoded: the id or variable can come from a URL (Content Drive's `createContent`).
                .get<{ entity: DotCMSContentType }>(
                    `/api/v1/contenttype/id/${encodeURIComponent(idOrVar)}`
                )
                .pipe(
                    take(1),
                    map((data) => data.entity)
                )
        );
    }

    /**
     * Gets the base types that have at least one non-system content type the current user can
     * read, in the order the server lists base types. A "new content" menu offers only these, so it
     * never opens an empty list of types.
     *
     * @returns The base type names, possibly empty.
     */
    getAvailableBaseTypes(): Observable<string[]> {
        return this.#httpClient
            .get<{ entity: string[] }>('/api/v1/contenttype/basetypes/_available')
            .pipe(
                take(1),
                map(({ entity }) => entity ?? [])
            );
    }

    /**
     * Gets a content type and the permissions the current user holds on it, in one request. Used to
     * tell whether the user may create content of the type (`WRITE`) before offering to.
     *
     * @param idOrVar The content type's id or variable name.
     * @returns The content type, and the user's permissions on it (empty when none are reported).
     */
    getContentTypeWithPermissions(
        idOrVar: string
    ): Observable<{ contentType: DotCMSContentType; permissions: string[] }> {
        return this.#httpClient
            .get<{
                entity: DotCMSContentType;
                permissions?: string[];
            }>(`/api/v1/contenttype/id/${encodeURIComponent(idOrVar)}`, {
                params: { include_permissions: 'true' }
            })
            .pipe(
                take(1),
                map(({ entity, permissions }) => ({
                    contentType: entity,
                    permissions: permissions ?? []
                }))
            );
    }

    /**
     * Get a content type by id or variable name with render mode.
     * When an inode is provided, contentlet-specific Velocity variables
     * ($inode, $identifier, $lang, etc.) will be resolved in custom fields.
     * @param idOrVar content type's id or variable name
     * @param inode optional contentlet inode for Velocity variable resolution
     * @returns Content Type
     */
    getContentTypeWithRender(idOrVar: string, inode?: string): Observable<DotCMSContentType> {
        let params = new HttpParams();
        if (inode) {
            params = params.set('inode', inode);
        }

        return this.#httpClient
            .get<{ entity: DotCMSContentType }>(`/api/v1/contenttype/render/id/${idOrVar}`, {
                params
            })
            .pipe(
                take(1),
                map((data) => data.entity)
            );
    }

    /**
     * Creates HttpParams for retrieving content types with optional parameters
     * Only includes parameters that have meaningful values (not empty, null, or undefined)
     */
    private getContentTypePaginationParams(
        options: DotContentTypePaginationOptions = {}
    ): HttpParams {
        let params = new HttpParams();

        // Default parameters
        params = params.set('orderby', 'name');
        params = params.set('direction', 'ASC');
        params = params.set('per_page', (options.per_page ?? 40).toString());

        // Add page parameter if provided (defaults to 1 if not specified)
        if (options.page !== undefined && options.page !== null) {
            params = params.set('page', options.page.toString());
        }

        // Add optional parameters if they have meaningful values
        if (hasValidValue(options.filter)) {
            params = params.set('filter', options.filter);
        }

        if (hasValidValue(options.ensure)) {
            params = params.set('ensure', options.ensure);
        }

        if (hasValidValue(options.type)) {
            params = generateContentTypeFilter(options.type, params);
        }

        return params;
    }

    /**
     *Get the content types from the endpoint
     *
     * @param options Optional parameters for filtering and pagination
     * @return {Observable<DotCMSContentType[]>} Observable containing content types info
     * @memberof DotContentTypeService
     */
    getContentTypes(
        options: DotContentTypePaginationOptions = {}
    ): Observable<DotCMSContentType[]> {
        return this.#httpClient
            .get<{
                entity: DotCMSContentType[];
            }>('/api/v1/contenttype', { params: this.getContentTypePaginationParams(options) })
            .pipe(map((data) => data.entity));
    }

    /**
     * Get the content types from the endpoint with pagination
     *
     * @param options Optional parameters for filtering and pagination
     * @return {Observable<{contentTypes: DotCMSContentType[];pagination: DotPagination;}>}
     * Observable containing content types and pagination info
     * @memberof DotContentTypeService
     */
    getContentTypesWithPagination(options: DotContentTypePaginationOptions = {}): Observable<{
        contentTypes: DotCMSContentType[];
        pagination: DotPagination;
    }> {
        return this.#httpClient
            .get<{
                entity: DotCMSContentType[];
                pagination: DotPagination;
            }>('/api/v1/contenttype', { params: this.getContentTypePaginationParams(options) })
            .pipe(map((data) => ({ contentTypes: data.entity, pagination: data.pagination })));
    }

    /**
     * One page of the content types the current user can WRITE to, sorted by name, optionally
     * narrowed by a search on name or variable and leaving out the given variables (#37896). The
     * server applies the permission rule and the exclusions before paging.
     *
     * The answer has the shape `getContentTypesWithPagination` answers, so it can be handed to the
     * shared `dot-content-type` selector as its page loader. The endpoint sends each type in a
     * short form (id, variable, name, base type, icon), which is all that selector reads.
     *
     * @param options the page, its size, the search and the variables to leave out
     */
    getWritableContentTypes(
        options: DotWritableContentTypesOptions
    ): Observable<{ contentTypes: DotCMSContentType[]; pagination: DotPagination }> {
        let params = new HttpParams();
        if (options.page !== undefined) {
            params = params.set('page', options.page);
        }

        if (options.per_page !== undefined) {
            params = params.set('per_page', options.per_page);
        }

        if (options.filter) {
            params = params.set('filter', options.filter);
        }

        if (options.exclude?.length) {
            params = params.set('exclude', options.exclude.join(','));
        }

        return this.#httpClient
            .get<{
                entity: DotContentTypeSummary[];
                pagination: DotPagination;
            }>('/api/v1/contenttype/_writable', { params })
            .pipe(
                map((response) => ({
                    contentTypes: response.entity as unknown as DotCMSContentType[],
                    pagination: response.pagination
                }))
            );
    }

    /**
     * Gets all content types excluding the RECENT ones
     *
     * @returns Observable<StructureTypeView[]>
     */
    getAllContentTypes(): Observable<StructureTypeView[]> {
        return this.getBaseTypes()
            .pipe(
                mergeMap((structures: StructureTypeView[]) => structures),
                filter((structure: StructureTypeView) => !this.isRecentContentType(structure))
            )
            .pipe(toArray());
    }

    /**
     * Gets an array of allowerdType of DotCMSContentType[]
     *
     * @param {string} [filter='']
     * @param {string} [allowedTypes='']
     * @return {*}  {Observable<DotCMSContentType[]>}
     * @memberof DotContentTypeService
     */
    filterContentTypes(filter = '', allowedTypes = ''): Observable<DotCMSContentType[]> {
        const headers = new HttpHeaders({
            'Content-Type': 'application/json'
        });

        return this.#httpClient
            .post<{ entity: DotCMSContentType[] }>(
                `/api/v1/contenttype/_filter`,
                {
                    filter: {
                        types: allowedTypes,
                        query: filter
                    },
                    orderBy: 'name',
                    direction: 'ASC',
                    perPage: 40
                },
                { headers }
            )
            .pipe(map((data) => data.entity));
    }

    /**
     * Get url by id
     *
     * @param string id
     * @returns Observable<string>
     * @memberof ContentletService
     */
    getUrlById(id: string): Observable<string> {
        return this.getBaseTypes().pipe(
            mergeMap((structures: StructureTypeView[]) => structures),
            map((x) => x?.types),
            mergeMap((contentTypeViews: ContentTypeView[]) => contentTypeViews),
            filter(
                (contentTypeView: ContentTypeView) =>
                    contentTypeView.variable.toLocaleLowerCase() === id
            ),
            map((x) => x?.action)
        );
    }

    /**
     * Check is the content types is present in the object
     *
     * @param string id
     * @returns Observable<boolean>
     * @memberof ContentletService
     */
    isContentTypeInMenu(id: string): Observable<boolean> {
        return this.getUrlById(id).pipe(
            map((url: string) => !!url),
            defaultIfEmpty(false)
        );
    }

    /**
     * Creates a copy of a content type
     * @param variable
     * @param copyFormFields
     * @returns Observable<DotCMSContentType>
     * @memberof DotContentTypeService
     */
    saveCopyContentType(
        variable: string,
        copyFormFields: DotCopyContentTypeDialogFormFields
    ): Observable<DotCMSContentType> {
        const headers = new HttpHeaders({
            'Content-Type': 'application/json'
        });

        return this.#httpClient
            .post<{
                entity: DotCMSContentType;
            }>(`/api/v1/contenttype/${variable}/_copy`, copyFormFields, { headers })
            .pipe(map((data) => data.entity));
    }

    /**
     * Get content type by types
     *
     * @param {string} type Comma-separated string of content types
     * @param {number} per_page Number of items per page (default: 100)
     * @return {Observable<DotCMSContentType[]>} Observable containing content types info
     * @memberof DotContentTypeService
     */
    getByTypes(type: string, per_page = 100): Observable<DotCMSContentType[]> {
        let params = new HttpParams().set('per_page', per_page.toString());
        params = generateContentTypeFilter(type, params);

        return this.#httpClient
            .get<{ entity: DotCMSContentType[] }>('/api/v1/contenttype', { params })
            .pipe(map((data) => data.entity));
    }

    /**
     * Updates a content type by its ID with the provided payload.
     *
     * This method allows updating any property of a content type by sending a partial or full payload.
     * The payload should match the expected structure for the content type update API.
     *
     * @param id The unique identifier of the content type to update.
     * @param payload The data to update the content type with. This can be a partial or full content type object.
     * @returns Observable<DotCMSContentType> The updated content type.
     * @memberof DotContentTypeService
     */
    updateContentType(id: string, payload: unknown): Observable<DotCMSContentType> {
        return this.#httpClient
            .put<{ entity: DotCMSContentType }>(`/api/v1/contenttype/id/${id}`, payload)
            .pipe(map((data) => data.entity));
    }

    private isRecentContentType(type: StructureTypeView): boolean {
        return type.name.startsWith('RECENT');
    }

    private getBaseTypes(): Observable<StructureTypeView[]> {
        return this.#httpClient
            .get<{ entity: StructureTypeView[] }>('/api/v1/contenttype/basetypes')
            .pipe(map((data) => data.entity));
    }
}
