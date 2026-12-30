import { from, Observable, throwError } from 'rxjs';

import { HttpClient, HttpResponse } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';

import { catchError, map, switchMap } from 'rxjs/operators';

import { DotContentDriveExportRequest, DotContentDriveExportResult } from '@dotcms/dotcms-models';
import {
    getFileNameFromContentDisposition,
    readBlobErrorMessage,
    readNumericHeader
} from '@dotcms/utils';

import { DotMessageService } from '../dot-messages/dot-messages.service';

/** The endpoint that builds the export file. */
const EXPORT_URL = '/api/v1/drive/export';

/**
 * The message key shown when an error carries no message the user can read. Its English text is
 * the sentence the server sends for an unexpected failure, so the user reads one wording whichever
 * side noticed it.
 */
const GENERIC_EXPORT_ERROR_KEY = 'content-drive.toast.export-error-generic';

/**
 * Downloads Content Drive exports: one CSV for the content type the listing is filtered to, or a
 * zip with one CSV per content type for a selection.
 */
@Injectable({
    providedIn: 'root'
})
export class DotContentDriveExportService {
    readonly #http = inject(HttpClient);
    readonly #dotMessageService = inject(DotMessageService);

    /**
     * Asks the server to build the export file for the given request.
     *
     * The whole response is read as a blob, so the file name and the counts can be taken from its
     * headers. A 204 (nothing readable matched) resolves to `{ kind: 'empty' }`.
     *
     * An error response (400, 404, 500) arrives as a blob too, so its JSON body is read to error
     * with the server's `errors[0].message`; a body with no readable message errors with a generic
     * one.
     *
     * @param body The export request: the listing query in filter mode, or the site and the
     * selected items in selection mode.
     * @returns The file and its counts once the server has built it, or `empty` when there is none.
     */
    export(body: DotContentDriveExportRequest): Observable<DotContentDriveExportResult> {
        return this.#http
            .post(EXPORT_URL, body, { observe: 'response', responseType: 'blob' })
            .pipe(
                map((response) => this.#toResult(response)),
                catchError((error: unknown) =>
                    from(
                        readBlobErrorMessage(
                            error,
                            this.#dotMessageService.get(GENERIC_EXPORT_ERROR_KEY)
                        )
                    ).pipe(switchMap((message) => throwError(() => new Error(message))))
                )
            );
    }

    /**
     * Turns the HTTP response into an export result: `empty` for a 204 or a missing body, otherwise
     * the file with the name `Content-Disposition` gives and the counts of the `X-Export-*`
     * headers.
     *
     * @param response The export response, read as a blob.
     * @returns The export result.
     */
    #toResult(response: HttpResponse<Blob>): DotContentDriveExportResult {
        if (response.status === 204 || !response.body) {
            return { kind: 'empty' };
        }

        const headers = response.headers;

        return {
            kind: 'file',
            blob: response.body,
            fileName: getFileNameFromContentDisposition(headers.get('Content-Disposition')),
            contentlets: readNumericHeader(headers, 'X-Export-Contentlets'),
            files: readNumericHeader(headers, 'X-Export-Files')
        };
    }
}
