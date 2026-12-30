import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';

import { ButtonModule } from 'primeng/button';
import { ToolbarModule } from 'primeng/toolbar';
import { TooltipModule } from 'primeng/tooltip';

import { map } from 'rxjs/operators';

import { DotDevicesService } from '@dotcms/data-access';
import { DotDeviceListItem } from '@dotcms/dotcms-models';
import { UVE_MODE } from '@dotcms/types';
import { DotMessagePipe } from '@dotcms/ui';

import { DEFAULT_DEVICES } from '../../../shared/consts';
import { UVEStore } from '../../../store/dot-uve.store';
import { PageType } from '../../../store/models';
import { DotUveDeviceControlsComponent } from '../dot-uve-device-controls/dot-uve-device-controls.component';
import { DotUveDeviceSelectorComponent } from '../dot-uve-device-selector/dot-uve-device-selector.component';
import { DotUveIframeSizeInputComponent } from '../dot-uve-iframe-size-input/dot-uve-iframe-size-input.component';
import { DotUveZoomControlsComponent } from '../dot-uve-zoom-controls/dot-uve-zoom-controls.component';

/** The least width, in pixels, that has room for the page's size beside the other controls. */
const MIN_WIDTH_WITH_SIZE = 430;

/**
 * The toolbar over the canvas, for how the page is seen: the device, a social preview, the size and
 * the zoom, with the buttons of the two side panels at its ends. What is about the page itself is in
 * `dot-uve-toolbar`. Reads and writes the UVE store directly.
 */
@Component({
    selector: 'dot-uve-browser-toolbar',
    imports: [
        ButtonModule,
        ToolbarModule,
        TooltipModule,
        DotMessagePipe,
        DotUveDeviceControlsComponent,
        DotUveDeviceSelectorComponent,
        DotUveIframeSizeInputComponent,
        DotUveZoomControlsComponent
    ],
    providers: [DotDevicesService],
    templateUrl: './dot-uve-browser-toolbar.component.html',
    styleUrl: './dot-uve-browser-toolbar.component.scss',
    changeDetection: ChangeDetectionStrategy.OnPush,
    // The toolbar stays a row of the editor content grid, so its sticky top keeps working.
    host: { class: 'contents' }
})
export class DotUveBrowserToolbarComponent {
    protected readonly store = inject(UVEStore);

    protected readonly UVE_MODE = UVE_MODE;
    protected readonly PageType = PageType;

    protected readonly $devices = toSignal<DotDeviceListItem[], DotDeviceListItem[]>(
        inject(DotDevicesService)
            .get()
            .pipe(map((devices) => [...DEFAULT_DEVICES, ...(devices ?? [])])),
        { initialValue: [] }
    );

    /** The page is edited on the canvas, never in a custom device or a social preview. */
    protected readonly $showDeviceSelector = computed(
        () => this.store.viewMode() !== UVE_MODE.EDIT && this.$devices().length > 0
    );

    /** Whether the canvas, which is as wide as this toolbar, is too narrow for every control. */
    protected readonly $isNarrow = computed(() => {
        const width = this.store.viewCanvasAvailableWidth();

        // It is 0 until the canvas is measured
        return width > 0 && width < MIN_WIDTH_WITH_SIZE;
    });

    protected togglePalette(): void {
        this.store.setPaletteOpen(!this.store.editorPaletteOpen());
    }

    protected toggleEditPanel(): void {
        this.store.setEditPanelOpen(!this.store.editorEditPanelOpen());
    }
}
