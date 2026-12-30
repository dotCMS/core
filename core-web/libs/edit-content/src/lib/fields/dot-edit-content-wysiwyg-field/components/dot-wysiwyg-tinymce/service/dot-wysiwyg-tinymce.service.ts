import { of, throwError } from 'rxjs';
import { RawEditorOptions } from 'tinymce';

import { HttpClient, HttpErrorResponse, HttpStatusCode } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';

import { catchError } from 'rxjs/operators';

export const CONFIG_PATH = '/api/vtl';

@Injectable()
export class DotWysiwygTinymceService {
    #http = inject(HttpClient);

    /**
     * The system-wide TinyMCE configuration (`get.vtl`). Emits `null` when the instance has none
     * (404); any other failure errors, so the field can say its custom configuration was not loaded.
     */
    getProps() {
        return this.#http
            .get<RawEditorOptions>(`${CONFIG_PATH}/tinymceprops`)
            .pipe(
                catchError((error: unknown) =>
                    error instanceof HttpErrorResponse && error.status === HttpStatusCode.NotFound
                        ? of(null)
                        : throwError(() => error)
                )
            );
    }
}
