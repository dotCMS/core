import { Component, OnInit, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';

import { ButtonModule } from 'primeng/button';
import { DynamicDialogRef } from 'primeng/dynamicdialog';
import { SkeletonModule } from 'primeng/skeleton';
import { TagModule } from 'primeng/tag';
import { ToggleSwitchModule } from 'primeng/toggleswitch';

import { DotPublishingEndpoint, DotPublishingEnvironment } from '@dotcms/dotcms-models';
import { DotMessagePipe } from '@dotcms/ui';

import { DotPublishingEnvironmentsStore } from './store/dot-publishing-environments.store';

/**
 * The Publishing Environments dialog, opened from the Publishing Queue toolbar: environments on the
 * left, the selected environment's push mode, who can send to it and its endpoints on the right.
 */
@Component({
    selector: 'dot-publishing-environments-dialog',
    imports: [
        FormsModule,
        ButtonModule,
        SkeletonModule,
        TagModule,
        ToggleSwitchModule,
        DotMessagePipe
    ],
    providers: [DotPublishingEnvironmentsStore],
    templateUrl: './dot-publishing-environments-dialog.component.html',
    host: { class: 'flex h-full min-h-0 flex-col' }
})
export class DotPublishingEnvironmentsDialogComponent implements OnInit {
    protected readonly store = inject(DotPublishingEnvironmentsStore);
    readonly #dialogRef = inject(DynamicDialogRef, { optional: true });

    /** Placeholder rows while the listing loads. */
    protected readonly skeletonRows = [1, 2, 3];

    ngOnInit(): void {
        this.store.load();
    }

    /** Closes the dialog. */
    close(): void {
        this.#dialogRef?.close();
    }

    /**
     * Message key and argument for an environment's endpoint count.
     *
     * @param environment the environment
     * @returns the key and its arguments
     */
    endpointCount(environment: DotPublishingEnvironment): { key: string; args: string[] } {
        const count = environment.endpoints.length;
        if (count === 0) {
            return { key: 'publishing-environments.endpoint-count.none', args: [] };
        }

        return count === 1
            ? { key: 'publishing-environments.endpoint-count.one', args: [] }
            : { key: 'publishing-environments.endpoint-count.many', args: [String(count)] };
    }

    /**
     * Names of the users and roles allowed to send to an environment, joined for display.
     *
     * @param environment the environment
     * @returns the names, or an empty string when nobody may send
     */
    whoCanSend(environment: DotPublishingEnvironment): string {
        return environment.whoCanSend.map((who) => who.name).join(', ');
    }

    /**
     * Where an endpoint sends to: `protocol://address:port` for dotCMS receivers, the protocol and
     * address for static targets.
     *
     * @param endpoint the endpoint
     * @returns the address to display
     */
    endpointAddress(endpoint: DotPublishingEndpoint): string {
        const isDynamic = endpoint.protocol === 'http' || endpoint.protocol === 'https';

        return isDynamic
            ? `${endpoint.protocol}://${endpoint.address}:${endpoint.port}`
            : `${endpoint.protocol}://${endpoint.address}`;
    }
}
