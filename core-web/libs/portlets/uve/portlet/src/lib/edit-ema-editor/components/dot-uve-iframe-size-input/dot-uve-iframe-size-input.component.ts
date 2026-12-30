import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';

import { DotMessagePipe } from '@dotcms/ui';

import { UVEStore } from '../../../store/dot-uve.store';

/**
 * Numeric width × height inputs that mirror the iframe dimensions and let the
 * user type a precise size. Editing a value while a device preset is active
 * switches the preview back to responsive mode. On the canvas they are the size of the page itself,
 * whatever its zoom, and the height only shows how tall the page is.
 */
@Component({
    selector: 'dot-uve-iframe-size-input',
    imports: [DotMessagePipe],
    templateUrl: './dot-uve-iframe-size-input.component.html',
    changeDetection: ChangeDetectionStrategy.OnPush,
    host: { class: 'flex items-center gap-[2px]' }
})
export class DotUveIframeSizeInputComponent {
    protected readonly store = inject(UVEStore);

    readonly $size = computed(() =>
        this.store.$viewIsCanvas() ? this.store.$viewPageSize() : this.store.$viewFrameSize()
    );

    onWidthChange(event: Event): void {
        const value = Number((event.target as HTMLInputElement).value);
        if (!Number.isFinite(value) || value <= 0) {
            return;
        }
        this.store.viewResizeIframe({ width: value });
    }

    onHeightChange(event: Event): void {
        const value = Number((event.target as HTMLInputElement).value);
        if (!Number.isFinite(value) || value <= 0) {
            return;
        }
        this.store.viewResizeIframe({ height: value });
    }
}
