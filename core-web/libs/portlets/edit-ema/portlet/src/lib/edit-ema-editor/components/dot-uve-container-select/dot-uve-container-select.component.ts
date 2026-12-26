import { Component, output, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';

import { SelectChangeEvent, SelectModule } from 'primeng/select';

import { CONTAINER_SOURCE, DotContainer } from '@dotcms/dotcms-models';
import { DotContainerOptionsDirective, DotMessagePipe } from '@dotcms/ui';

/** Lists the containers of every site the user can see, and tells which one they choose to add. */
@Component({
    selector: 'dot-uve-container-select',
    imports: [DotContainerOptionsDirective, DotMessagePipe, FormsModule, SelectModule],
    templateUrl: './dot-uve-container-select.component.html',
    host: { class: 'block' }
})
export class DotUveContainerSelectComponent {
    /** The chosen container as a layout names it: a file container by its path. */
    readonly containerChosen = output<string>();

    /** Always empty, so the list is ready to add another one. */
    protected readonly $value = signal<DotContainer | null>(null);

    protected choose({ value }: SelectChangeEvent): void {
        const { source, path, identifier } = value as DotContainer;
        const chosen = source === CONTAINER_SOURCE.FILE && path ? path : identifier;

        if (chosen) {
            this.containerChosen.emit(chosen);
        }
        // After the list took the choice in, or it would not see that it is empty again
        setTimeout(() => this.$value.set(null));
    }
}
