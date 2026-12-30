import { HttpErrorResponse, HttpHeaders } from '@angular/common/http';

/**
 * Reads the file name out of a `Content-Disposition` header.
 *
 * The RFC 5987 `filename*=UTF-8''…` parameter wins, percent-decoded, because it carries names
 * that are not ASCII; otherwise the plain `filename` is used without its quotes. Returns an empty
 * string when the header is missing or names no file, which `getDownloadLink` still accepts.
 */
export function getFileNameFromContentDisposition(header: string | null): string {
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

/**
 * Reads a response header as a number.
 *
 * @param headers The response headers.
 * @param name The header to read.
 * @returns The number, or zero when the header is missing or not a number.
 */
export function readNumericHeader(headers: HttpHeaders, name: string): number {
    const value = Number(headers.get(name));

    return Number.isFinite(value) ? value : 0;
}

/**
 * Reads the message out of a failed request whose response was asked for as a blob (a download):
 * the `errors[0].message` of the JSON error body dotCMS sends. A network error, a body that is not
 * JSON, or JSON without a message gives the fallback.
 *
 * @param error The error the request failed with.
 * @param genericMessage The message to use when the error carries no readable message.
 * @returns The server's message, or the fallback.
 */
export async function readBlobErrorMessage(
    error: unknown,
    genericMessage: string
): Promise<string> {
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
