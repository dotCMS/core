import { ChangeDetectionStrategy, Component, computed, inject, input } from '@angular/core';
import { FormsModule } from '@angular/forms';

import { Select } from 'primeng/select';

import { DotMessageService } from '@dotcms/data-access';
import { DotMessagePipe } from '@dotcms/ui';

import { UVEStore } from '../../../store/dot-uve.store';
import { CanvasZoom } from '../../../store/models';
import { DotUveIframeSizeInputComponent } from '../dot-uve-iframe-size-input/dot-uve-iframe-size-input.component';

const ZOOM_PRESETS = [50, 75, 100, 150, 200];
/** The canvas shows whole pages, which need a smaller zoom. */
const CANVAS_ZOOM_PRESETS = [25, ...ZOOM_PRESETS];

@Component({
    selector: 'dot-uve-zoom-controls',
    templateUrl: './dot-uve-zoom-controls.component.html',
    changeDetection: ChangeDetectionStrategy.OnPush,
    imports: [DotMessagePipe, DotUveIframeSizeInputComponent, FormsModule, Select],
    host: { class: 'flex items-center gap-1' }
})
export class DotUveZoomControlsComponent {
    /** Whether the menu also has the size of the page. */
    readonly withSize = input(false);

    protected readonly store = inject(UVEStore);

    readonly #dotMessageService = inject(DotMessageService);

    readonly $viewZoomLevelPct = this.store.$viewZoomPercent;

    /**
     * Standard zoom presets, plus the current zoom level when it doesn't match
     * any preset (e.g. auto-fit zoom from a device preset like 67%). Ensures
     * the select label always reflects the actual zoom. The canvas can also be fitted to the page.
     */
    readonly $zoomOptions = computed<{ label: string; value: CanvasZoom }[]>(() => {
        const isCanvas = this.store.$viewIsCanvas();
        const presets = isCanvas ? CANVAS_ZOOM_PRESETS : ZOOM_PRESETS;
        const current = this.$viewZoomLevelPct();
        const values = presets.includes(current)
            ? presets
            : [...presets, current].sort((a, b) => a - b);
        const options = values.map((value) => ({ label: `${value}%`, value }));

        return isCanvas
            ? [
                  { label: this.#dotMessageService.get('uve.zoom.fit.page'), value: 'page' },
                  { label: this.#dotMessageService.get('uve.zoom.fit.width'), value: 'width' },
                  ...options
              ]
            : options;
    });

    onZoomChange(value: CanvasZoom): void {
        this.store.viewZoomSetLevel(value);
    }
}
