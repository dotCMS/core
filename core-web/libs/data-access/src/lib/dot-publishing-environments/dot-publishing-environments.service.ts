import { Observable } from 'rxjs';

import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';

import { map } from 'rxjs/operators';

import { DotCMSResponse, DotPublishingEnvironmentsListing } from '@dotcms/dotcms-models';

/**
 * Server calls for the Publishing Environments dialog of the Publishing Queue: the management
 * listing, environment and endpoint writes, endpoint status, Get Token, integrity checks and push
 * history.
 */
@Injectable({ providedIn: 'root' })
export class DotPublishingEnvironmentsService {
    readonly #http = inject(HttpClient);

    /**
     * Every environment, for the people who manage them, with who can send to each and its
     * endpoints (without keys), and whether the user may use Get Token.
     *
     * @returns the listing
     */
    getEnvironments(): Observable<DotPublishingEnvironmentsListing> {
        return this.#http
            .get<DotCMSResponse<DotPublishingEnvironmentsListing>>('/api/v1/environments')
            .pipe(map((response) => response.entity));
    }
}
