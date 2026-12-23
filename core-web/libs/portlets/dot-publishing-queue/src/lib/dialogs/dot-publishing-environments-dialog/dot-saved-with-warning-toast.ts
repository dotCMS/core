import { ToastMessageOptions } from 'primeng/api';

import { DotMessageService } from '@dotcms/data-access';

import { DotSaveWarning } from './dot-publishing-environments.models';

/**
 * The toast for an endpoint the server saved with a warning, such as an AWS S3 endpoint whose
 * connection check failed. It stays until closed, so the user can read what to fix.
 *
 * @param warning  the endpoint and the server's warning
 * @param messages the message service, for the summary
 * @returns the toast
 */
export function savedWithWarningToast(
    warning: DotSaveWarning,
    messages: DotMessageService
): ToastMessageOptions {
    return {
        severity: 'warn',
        summary: messages.get('publishing-environments.saved.warning', warning.endpointName),
        detail: warning.message,
        sticky: true
    };
}
