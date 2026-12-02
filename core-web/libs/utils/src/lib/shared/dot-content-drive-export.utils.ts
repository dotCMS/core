import { HttpErrorResponse, HttpHeaders, HttpResponse } from '@angular/common/http';

import { DotContentDriveExportResult } from '@dotcms/dotcms-models';

/**
 * Turns the HTTP response into an export result: `empty` for a 204 or a missing body, otherwise
 * the file with the name and counts its headers carry.
 */
export function toExportResult(response: HttpResponse<Blob>): DotContentDriveExportResult {
    if (response.status === 204 || !response.body) {
        return { kind: 'empty' };
    }

    const headers = response.headers;

    return {
        kind: 'file',
        blob: response.body,
        fileName: parseFileName(headers.get('Content-Disposition')),
        contentlets: readCount(headers, 'X-Export-Contentlets'),
        files: readCount(headers, 'X-Export-Files')
    };
}

/**
 * Reads the file name out of a `Content-Disposition` header.
 *
 * The RFC 5987 `filename*=UTF-8''…` parameter wins, percent-decoded, because it carries names
 * that are not ASCII; otherwise the plain `filename` is used without its quotes. Returns an empty
 * string when the header is missing or names no file, which `getDownloadLink` still accepts.
 */
export function parseFileName(header: string | null): string {
    if (!header) {
        return '';
    }

    const extended = header.match(/filename\*\s*=\s*(?:[\w-]+)?'[^']*'([^;]+)/i);
    if (extended) {
        try {
            return decodeURIComponent(extended[1].trim());
        } catch {
            // A malformed escape: fall back to the plain parameter below.
        }
    }

    const plain = header.match(/filename\s*=\s*("([^"]*)"|[^;]+)/i);

    return plain ? (plain[2] ?? plain[1]).trim() : '';
}

/** Reads a count header as a number; a missing or unparseable header counts as zero. */
export function readCount(headers: HttpHeaders, name: string): number {
    const value = Number(headers.get(name));

    return Number.isFinite(value) ? value : 0;
}

/**
 * Reads the message out of an export error: the `errors[0].message` of the JSON body the server
 * sends as a blob. A network error, a body that is not JSON, or JSON without a message gives the
 * generic message.
 *
 * @param error The error the request failed with.
 * @param genericMessage The translated message used when the error carries no readable message.
 */
export async function readErrorMessage(error: unknown, genericMessage: string): Promise<string> {
    if (!(error instanceof HttpErrorResponse) || !(error.error instanceof Blob)) {
        return genericMessage;
    }

    try {
        const parsed = JSON.parse(await error.error.text()) as {
            errors?: { message?: unknown }[];
        };
        const message = parsed?.errors?.[0]?.message;

        return typeof message === 'string' && message.trim() ? message : genericMessage;
    } catch {
        return genericMessage;
    }
}
