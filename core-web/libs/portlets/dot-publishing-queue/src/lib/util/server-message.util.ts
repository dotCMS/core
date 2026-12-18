import { HttpErrorResponse } from '@angular/common/http';

/**
 * The message to show for a failed request: the server's own message when it sent one, in either
 * of the shapes dotCMS answers with (`message`, or the first of `errors`).
 *
 * @param error what the request failed with
 * @returns the message
 */
export function serverMessage(error: unknown): string {
    if (error instanceof HttpErrorResponse) {
        const body = error.error as { message?: string; errors?: { message?: string }[] } | null;

        return body?.message ?? body?.errors?.[0]?.message ?? error.message;
    }

    return error instanceof Error ? error.message : String(error);
}
