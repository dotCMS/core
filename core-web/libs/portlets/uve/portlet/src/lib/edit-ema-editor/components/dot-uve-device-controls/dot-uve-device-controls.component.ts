import { ChangeDetectionStrategy, Component, computed, input, output } from '@angular/core';

import { ButtonModule } from 'primeng/button';
import { TooltipModule } from 'primeng/tooltip';

import { DotDevice } from '@dotcms/dotcms-models';
import { DotMessagePipe } from '@dotcms/ui';

import { DEFAULT_DEVICE, DEFAULT_DEVICES } from '../../../shared/consts';
import { DeviceSelectorChange, DeviceSelectorState } from '../../../store/features/editor/models';
import { Orientation } from '../../../store/models';

const GLYPHS: Record<string, string> = {
    [DEFAULT_DEVICE.inode]: 'computer',
    tablet: 'tablet_mac',
    mobile: 'smartphone'
};

/** Shows the page as on a desktop, a tablet or a phone, and turns the last two on their side. */
@Component({
    selector: 'dot-uve-device-controls',
    imports: [ButtonModule, TooltipModule, DotMessagePipe],
    templateUrl: './dot-uve-device-controls.component.html',
    changeDetection: ChangeDetectionStrategy.OnPush,
    host: { class: 'flex items-center gap-[2px]' }
})
export class DotUveDeviceControlsComponent {
    $state = input.required<DeviceSelectorState>({ alias: 'state' });

    stateChange = output<DeviceSelectorChange>();

    readonly Orientation = Orientation;
    protected readonly devices = DEFAULT_DEVICES;
    protected readonly glyphs = GLYPHS;

    readonly $disableOrientation = computed(
        () =>
            this.$activeDeviceInode() === DEFAULT_DEVICE.inode || this.$state().socialMedia !== null
    );

    readonly $currentDevice = computed(() => this.$state().device);
    readonly $currentOrientation = computed(() => this.$state().orientation);

    /**
     * The inode of the currently active device. A null/missing device falls
     * back to the desktop preset so the desktop button highlights both on
     * explicit selection and after exiting a device preset (e.g. resize). A
     * social preview is shown on no device.
     */
    readonly $activeDeviceInode = computed(() =>
        this.$state().socialMedia ? null : (this.$currentDevice()?.inode ?? DEFAULT_DEVICE.inode)
    );

    onDeviceSelect(device: DotDevice): void {
        const isSameDevice = this.$state().device?.inode === device.inode;

        this.stateChange.emit({
            type: 'device',
            device: isSameDevice ? DEFAULT_DEVICE : device
        });
    }

    onOrientationChange(): void {
        const newOrientation =
            this.$state().orientation === Orientation.LANDSCAPE
                ? Orientation.PORTRAIT
                : Orientation.LANDSCAPE;

        this.stateChange.emit({ type: 'orientation', orientation: newOrientation });
    }
}
