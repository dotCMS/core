import { EMPTY, Observable } from 'rxjs';

import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Router } from '@angular/router';

import { catchError, defaultIfEmpty, map } from 'rxjs/operators';

/** The app that renders a headless site's pages, as the site's UVE app configuration has it. */
export interface EmaAppConfiguration {
    pattern: string;
    url: string;
    options: EmaAppOptions;
}

interface EmaAppOptions {
    authenticationToken: string;
    /** Other addresses that `clientHost` may name, such as a developer's own machine. */
    allowedDevURLs?: string[];
    [key: string]: string | string[] | undefined;
}

@Injectable()
export class EmaAppConfigurationService {
    http = inject(HttpClient);
    router = inject(Router);

    /**
     * Get the EMA app configuration for the current site.
     *
     * @param {string} url
     * @return {*}  {(Observable<EmaAppConfiguration | null>)}
     * @memberof EmaAppConfigurationService
     */
    get(url: string): Observable<EmaAppConfiguration | null> {
        // Remove trailing and leading slashes
        url = url?.replace(/^\/+|\/+$/g, '');

        return this.http.get<{ entity: { config: EmaAppConfiguration[] } }>(`/api/v1/ema`).pipe(
            map((x): EmaAppConfiguration[] => x?.entity?.config ?? []),
            map((config): EmaAppConfiguration => {
                for (const secret of config) {
                    try {
                        if (doesPathMatch(secret.pattern, url)) {
                            return secret;
                        }
                    } catch {
                        throw new Error('Error on match URL pattern');
                    }
                }

                throw new Error('Current URL did not match any pattern');
            }),
            catchError(() => EMPTY),
            defaultIfEmpty(null)
        );
    }
}

function doesPathMatch(pattern: string, path: string): boolean {
    // Remove leading and trailing slashes from the pattern and the path
    const normalizedPattern = pattern.replace(/^\/|\/$/g, '');
    const normalizedPath = path.replace(/^\/|\/$/g, '');

    // Create a RegExp object using the normalized pattern
    const regex = new RegExp(normalizedPattern);

    // Test the normalized path against the regex pattern
    return regex.test(normalizedPath);
}
