import { Component, computed, inject, input } from '@angular/core';

import { TagModule } from 'primeng/tag';

import { DotMessageService } from '@dotcms/data-access';
import { PublishingDirection } from '@dotcms/dotcms-models';
import { DotMessagePipe } from '@dotcms/ui';

import { DotPublishingOrigin } from '../../dot-publishing-queue.models';

/**
 * Who pushed a bundle, and whether this server sent or received it (FR-045): a Sent tag with the
 * pusher, or the creator when the pusher was not recorded; a Received tag with "from {host}", or
 * the uploader for a bundle uploaded by hand. With no direction known (an unsent bundle, or a
 * history that cannot be read) it shows only the people it knows about, never a guessed tag.
 */
@Component({
    selector: 'dot-publishing-pushed-by',
    imports: [TagModule, DotMessagePipe],
    templateUrl: './dot-publishing-pushed-by.component.html',
    host: { class: 'flex min-w-0 items-center gap-2' }
})
export class DotPublishingPushedByComponent {
    /** The bundle's origin. */
    readonly $origin = input.required<DotPublishingOrigin>({ alias: 'origin' });

    readonly #messages = inject(DotMessageService);

    /** A received bundle gets the info color; a sent one stays neutral. */
    protected readonly $tagSeverity = computed(() =>
        this.$origin().direction === PublishingDirection.RECEIVED ? 'info' : 'secondary'
    );

    /** "from {host}" for a bundle received from a server, otherwise who pushed or created it. */
    protected readonly $text = computed(() => {
        const { direction, originHost, pushedBy, createdBy } = this.$origin();
        if (direction === PublishingDirection.RECEIVED && originHost) {
            return this.#messages.get('publishing-queue.pushed-by.from', originHost);
        }

        return pushedBy || createdBy || '—';
    });
}
