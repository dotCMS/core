import { ChangeDetectionStrategy, Component, input } from '@angular/core';

import { DotCopyButtonComponent, DotMessagePipe } from '@dotcms/ui';

/**
 * A readable name, then the technical name under it with a button that copies it. A name with no
 * separate readable form shows once.
 */
@Component({
    selector: 'dot-observability-copy-name',
    imports: [DotCopyButtonComponent, DotMessagePipe],
    changeDetection: ChangeDetectionStrategy.OnPush,
    template: `
        @if (label() !== technicalName()) {
            <span class="block font-medium wrap-anywhere" data-testid="copy-name-label">
                {{ label() }}
            </span>
        }
        <span class="flex items-center gap-1">
            <code
                class="min-w-0 text-sm wrap-anywhere text-gray-700"
                data-testid="copy-name-technical">
                {{ technicalName() }}
            </code>
            <dot-copy-button
                iconStyle="material-symbols-rounded"
                [copy]="technicalName()"
                [tooltipText]="'observability.copy-name.copy' | dm: [technicalName()]"
                data-testid="copy-name-button" />
        </span>
    `
})
export class DotObservabilityCopyNameComponent {
    readonly label = input('');
    readonly technicalName = input('');
}
