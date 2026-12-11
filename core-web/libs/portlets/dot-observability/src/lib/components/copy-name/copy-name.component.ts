import { Clipboard } from '@angular/cdk/clipboard';
import { ChangeDetectionStrategy, Component, inject, input } from '@angular/core';

import { ButtonModule } from 'primeng/button';

import { DotMessagePipe } from '@dotcms/ui';

/** A readable name first, then the technical name with a button that copies it. */
@Component({
    selector: 'dot-observability-copy-name',
    imports: [ButtonModule, DotMessagePipe],
    changeDetection: ChangeDetectionStrategy.OnPush,
    template: `
        <span class="flex flex-wrap items-center gap-2">
            <span class="font-medium" data-testid="copy-name-label">{{ label() }}</span>
            <code class="text-sm text-gray-700" data-testid="copy-name-technical">
                {{ technicalName() }}
            </code>
            <button
                pButton
                type="button"
                [text]="true"
                size="small"
                [attr.aria-label]="'observability.copy-name.copy' | dm: [technicalName()]"
                (click)="copy()"
                data-testid="copy-name-button">
                <span class="material-symbols-outlined text-base" aria-hidden="true">
                    content_copy
                </span>
            </button>
        </span>
    `
})
export class DotObservabilityCopyNameComponent {
    readonly label = input('');
    readonly technicalName = input('');

    readonly #clipboard = inject(Clipboard);

    protected copy(): void {
        this.#clipboard.copy(this.technicalName());
    }
}
