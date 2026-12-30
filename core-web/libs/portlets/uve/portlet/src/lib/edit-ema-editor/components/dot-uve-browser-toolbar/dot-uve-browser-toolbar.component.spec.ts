import {
    Spectator,
    byTestId,
    createComponentFactory,
    mockProvider
} from '@openng/spectator/vitest';
import { of } from 'rxjs';
import { vi } from 'vitest';

import { reflectComponentType, signal } from '@angular/core';

import { DotDevicesService, DotMessageService } from '@dotcms/data-access';
import { UVE_MODE } from '@dotcms/types';
import { MockDotMessageService, mockDotDevices } from '@dotcms/utils-testing';

import { DotUveBrowserToolbarComponent } from './dot-uve-browser-toolbar.component';

import { DEFAULT_DEVICE, DEFAULT_DEVICES } from '../../../shared/consts';
import { UVEStore } from '../../../store/dot-uve.store';
import { DeviceSelectorState } from '../../../store/features/editor/models';
import { Orientation, PageType } from '../../../store/models';
import { DotUveDeviceControlsComponent } from '../dot-uve-device-controls/dot-uve-device-controls.component';
import { DotUveDeviceSelectorComponent } from '../dot-uve-device-selector/dot-uve-device-selector.component';
import { DotUveZoomControlsComponent } from '../dot-uve-zoom-controls/dot-uve-zoom-controls.component';

const TABLET = DEFAULT_DEVICES[1];

const MESSAGES = {
    'uve.palette.toggle.open': 'Open palette',
    'uve.palette.toggle.close': 'Close palette',
    'uve.edit-panel.toggle.open': 'Open panel',
    'uve.edit-panel.toggle.close': 'Close panel'
};

/**
 * The part of `UVEStore` the toolbar and the controls it places read and write. The panel setters
 * write back, as the real store's do, so a test can follow a click through to the toggle's name.
 */
function createUVEStoreMock() {
    const editorPaletteOpen = signal(true);
    const editorEditPanelOpen = signal(true);

    return {
        viewMode: signal(UVE_MODE.EDIT),
        viewSocialMedia: signal<string | null>(null),
        viewCanvasAvailableWidth: signal(1000),
        pageType: signal(PageType.TRADITIONAL),
        editorPaletteOpen,
        editorEditPanelOpen,
        setPaletteOpen: vi.fn((open: boolean) => editorPaletteOpen.set(open)),
        setEditPanelOpen: vi.fn((open: boolean) => editorEditPanelOpen.set(open)),
        $viewDeviceSelectorState: signal<DeviceSelectorState>({
            device: DEFAULT_DEVICE,
            socialMedia: null,
            orientation: Orientation.PORTRAIT
        }),
        viewApplyDeviceSelectorChange: vi.fn(),
        viewZoomReset: vi.fn(),
        // Read and written by the size input and the zoom controls, which talk to the store
        // themselves.
        $viewIsCanvas: signal(false),
        $viewFrameSize: signal({ width: 1200, height: 800 }),
        viewResizeIframe: vi.fn(),
        $viewZoomPercent: signal(100),
        viewZoomSetLevel: vi.fn()
    };
}

describe('DotUveBrowserToolbarComponent', () => {
    let spectator: Spectator<DotUveBrowserToolbarComponent>;
    let store: ReturnType<typeof createUVEStoreMock>;

    const createComponent = createComponentFactory({
        component: DotUveBrowserToolbarComponent,
        providers: [
            { provide: UVEStore, useFactory: () => store },
            { provide: DotMessageService, useValue: new MockDotMessageService(MESSAGES) }
        ],
        // The toolbar provides it itself, and this replaces it
        componentProviders: [
            mockProvider(DotDevicesService, { get: vi.fn(() => of(mockDotDevices)) })
        ],
        detectChanges: false
    });

    /** PrimeNG renders the clickable, named `<button>` inside the `p-button` host. */
    const buttonIn = (host: Element | null): HTMLButtonElement => {
        const button = host?.querySelector('button');

        if (!button) {
            throw new Error('Expected a p-button with a <button> inside');
        }

        return button;
    };

    const queryButton = (testId: string) => buttonIn(spectator.query(byTestId(testId)));

    beforeEach(() => {
        store = createUVEStoreMock();
        spectator = createComponent();
    });

    describe('layout', () => {
        it('should show the controls in order: palette toggle, device controls, size input, zoom controls, zoom reset, edit-panel toggle', () => {
            const order = [
                'uve-toolbar-palette-toggle',
                'uve-device-controls',
                'uve-iframe-size-input',
                'uve-zoom-controls',
                'zoom-reset',
                'right-sidebar-toggle'
            ];

            spectator.detectChanges();

            const rendered = spectator
                .queryAll('[data-testid]')
                .map((element) => element.getAttribute('data-testid'))
                .filter((testId): testId is string => testId !== null && order.includes(testId));

            expect(rendered).toEqual(order);
        });

        it.each([UVE_MODE.PREVIEW, UVE_MODE.LIVE])(
            'should hide the palette and edit-panel toggles in %s mode',
            (mode) => {
                store.viewMode.set(mode);
                spectator.detectChanges();

                expect(spectator.query(byTestId('uve-toolbar-palette-toggle'))).toBeNull();
                expect(spectator.query(byTestId('right-sidebar-toggle'))).toBeNull();
                expect(spectator.query(byTestId('uve-device-controls'))).toBeTruthy();
            }
        );

        it('should have no inputs or outputs', () => {
            const mirror = reflectComponentType(DotUveBrowserToolbarComponent);

            expect(mirror?.inputs).toEqual([]);
            expect(mirror?.outputs).toEqual([]);
        });
    });

    describe('palette toggle', () => {
        it('should close the palette when it is open', () => {
            store.editorPaletteOpen.set(true);
            spectator.detectChanges();

            spectator.click(queryButton('uve-toolbar-palette-toggle'));

            expect(store.setPaletteOpen).toHaveBeenCalledWith(false);
        });

        it('should open the palette when it is closed', () => {
            store.editorPaletteOpen.set(false);
            spectator.detectChanges();

            spectator.click(queryButton('uve-toolbar-palette-toggle'));

            expect(store.setPaletteOpen).toHaveBeenCalledWith(true);
        });

        it('should name the toggle after the palette state', () => {
            store.editorPaletteOpen.set(true);
            spectator.detectChanges();

            expect(queryButton('uve-toolbar-palette-toggle')).toHaveAttribute(
                'aria-label',
                'Close palette'
            );

            spectator.click(queryButton('uve-toolbar-palette-toggle'));
            spectator.detectChanges();

            expect(queryButton('uve-toolbar-palette-toggle')).toHaveAttribute(
                'aria-label',
                'Open palette'
            );
        });
    });

    describe('edit-panel toggle', () => {
        it('should close the edit panel when it is open', () => {
            store.editorEditPanelOpen.set(true);
            spectator.detectChanges();

            spectator.click(queryButton('right-sidebar-toggle'));

            expect(store.setEditPanelOpen).toHaveBeenCalledWith(false);
        });

        it('should open the edit panel when it is closed', () => {
            store.editorEditPanelOpen.set(false);
            spectator.detectChanges();

            spectator.click(queryButton('right-sidebar-toggle'));

            expect(store.setEditPanelOpen).toHaveBeenCalledWith(true);
        });

        it('should name the toggle after the edit-panel state', () => {
            store.editorEditPanelOpen.set(true);
            spectator.detectChanges();

            expect(queryButton('right-sidebar-toggle')).toHaveAttribute(
                'aria-label',
                'Close panel'
            );

            spectator.click(queryButton('right-sidebar-toggle'));
            spectator.detectChanges();

            expect(queryButton('right-sidebar-toggle')).toHaveAttribute('aria-label', 'Open panel');
        });
    });

    describe('custom devices and social previews', () => {
        const selector = () => spectator.query(DotUveDeviceSelectorComponent);

        it('should not offer them while the page is edited', () => {
            spectator.detectChanges();

            expect(selector()).toBeNull();
        });

        it.each([UVE_MODE.PREVIEW, UVE_MODE.LIVE])('should offer them in %s mode', (mode) => {
            store.viewMode.set(mode);
            spectator.detectChanges();

            expect(selector()?.$devices()).toEqual([...DEFAULT_DEVICES, ...mockDotDevices]);
            expect(selector()?.$isTraditionalPage()).toBe(true);
            expect(selector()?.$state()).toEqual(store.$viewDeviceSelectorState());
        });

        it('should tell a headless page, which has no social previews', () => {
            store.viewMode.set(UVE_MODE.PREVIEW);
            store.pageType.set(PageType.HEADLESS);
            spectator.detectChanges();

            expect(selector()?.$isTraditionalPage()).toBe(false);
        });

        it('should apply what is chosen through the store', () => {
            const change = { type: 'socialMedia' as const, socialMedia: 'facebook' };

            store.viewMode.set(UVE_MODE.PREVIEW);
            spectator.detectChanges();
            spectator.triggerEventHandler(DotUveDeviceSelectorComponent, 'stateChange', change);

            expect(store.viewApplyDeviceSelectorChange).toHaveBeenCalledExactlyOnceWith(change);
        });

        it('should leave only the devices during a social preview, to go back to the page', () => {
            store.viewMode.set(UVE_MODE.PREVIEW);
            store.viewSocialMedia.set('facebook');
            spectator.detectChanges();

            expect(selector()).not.toBeNull();
            expect(spectator.query(byTestId('uve-device-controls'))).not.toBeNull();
            expect(spectator.query(byTestId('uve-iframe-size-input'))).toBeNull();
            expect(spectator.query(byTestId('uve-zoom-controls'))).toBeNull();
            expect(spectator.query(byTestId('zoom-reset'))).toBeNull();
        });
    });

    describe('device controls', () => {
        it("should pass the store's device selector state to the device controls", () => {
            const state: DeviceSelectorState = {
                device: TABLET,
                socialMedia: 'facebook',
                orientation: Orientation.LANDSCAPE
            };
            store.$viewDeviceSelectorState.set(state);
            spectator.detectChanges();

            expect(spectator.query(DotUveDeviceControlsComponent)?.$state()).toEqual(state);
        });

        it('should apply a chosen device through the store', () => {
            spectator.detectChanges();

            spectator.click(byTestId('tablet'));

            expect(store.viewApplyDeviceSelectorChange).toHaveBeenCalledWith({
                type: 'device',
                device: TABLET
            });
        });

        it('should apply an orientation change through the store', () => {
            store.$viewDeviceSelectorState.set({
                device: TABLET,
                socialMedia: null,
                orientation: Orientation.PORTRAIT
            });
            spectator.detectChanges();

            spectator.click(byTestId('orientation'));

            expect(store.viewApplyDeviceSelectorChange).toHaveBeenCalledWith({
                type: 'orientation',
                orientation: Orientation.LANDSCAPE
            });
        });
    });

    describe('zoom and size', () => {
        it('should reset zoom and canvas size through the store', () => {
            spectator.detectChanges();

            spectator.click(queryButton('zoom-reset'));

            expect(store.viewZoomReset).toHaveBeenCalled();
        });

        it('should place the size input, showing the iframe size from the store', () => {
            spectator.detectChanges();

            expect(spectator.query(byTestId('iframe-size-width'))).toHaveValue('1200');
            expect(spectator.query(byTestId('iframe-size-height'))).toHaveValue('800');
        });

        it('should leave the size to the zoom menu when the canvas is narrow', () => {
            store.viewCanvasAvailableWidth.set(300);
            spectator.detectChanges();

            expect(spectator.query(byTestId('uve-iframe-size-input'))).toBeNull();
            expect(spectator.query(DotUveZoomControlsComponent)?.withSize()).toBe(true);

            store.viewCanvasAvailableWidth.set(430);
            spectator.detectChanges();

            expect(spectator.query(byTestId('uve-iframe-size-input'))).not.toBeNull();
            expect(spectator.query(DotUveZoomControlsComponent)?.withSize()).toBe(false);
        });

        it('should place the zoom controls', () => {
            spectator.detectChanges();

            expect(spectator.query(byTestId('uve-zoom-controls'))).toBeTruthy();
        });
    });
});
