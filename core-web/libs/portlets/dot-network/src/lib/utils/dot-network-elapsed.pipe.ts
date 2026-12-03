import { Pipe, PipeTransform, inject } from '@angular/core';

import { DotMessageService } from '@dotcms/data-access';

import { toElapsedMessage } from './dot-network.utils';

/** Turns the seconds since a node's last heartbeat into "4 seconds ago", "6 minutes ago", etc. */
@Pipe({ name: 'dotNetworkElapsed' })
export class DotNetworkElapsedPipe implements PipeTransform {
    readonly #messageService = inject(DotMessageService);

    transform(seconds: number): string {
        // The backend never sends a missing time (#38032), but if a regression did, show the
        // "no value" placeholder rather than "0 seconds ago" or "NaN days ago".
        if (!Number.isFinite(seconds)) {
            return '—';
        }

        const { key, args } = toElapsedMessage(seconds);

        return this.#messageService.get(key, ...args);
    }
}
