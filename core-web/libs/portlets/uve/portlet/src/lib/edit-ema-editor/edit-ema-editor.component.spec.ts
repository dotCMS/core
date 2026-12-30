import { Spectator, byTestId, createComponentFactory } from '@openng/spectator/vitest';
import { vi } from 'vitest';

import { Component, computed, signal } from '@angular/core';

import { ConfirmationService } from 'primeng/api';

import { DotMessageService } from '@dotcms/data-access';
import { UVE_MODE } from '@dotcms/types';

import { DotUveBrowserToolbarComponent } from './components/dot-uve-browser-toolbar/dot-uve-browser-toolbar.component';
import { DotUveCanvasComponent } from './components/dot-uve-canvas/dot-uve-canvas.component';
import { DotUveContentEditorComponent } from './components/dot-uve-content-editor/dot-uve-content-editor.component';
import { DotUveEditPanelComponent } from './components/dot-uve-edit-panel/dot-uve-edit-panel.component';
import { DotUvePaletteComponent } from './components/dot-uve-palette/dot-uve-palette.component';
import { DotUveSeoResultsComponent } from './components/dot-uve-seo-results/dot-uve-seo-results.component';
import { DotUveToolbarComponent } from './components/dot-uve-toolbar/dot-uve-toolbar.component';
import { EditEmaEditorComponent } from './edit-ema-editor.component';

import { UVEStore } from '../store/dot-uve.store';
import { UVE_EDIT_PANEL_TABS } from '../store/features/editor/models';

// Each region has its own spec; here it only needs to be placed.

@Component({ selector: 'dot-uve-toolbar', template: '' })
class DotUveToolbarStubComponent {}

@Component({ selector: 'dot-uve-palette', template: '' })
class DotUvePaletteStubComponent {}

@Component({ selector: 'dot-uve-browser-toolbar', template: '' })
class DotUveBrowserToolbarStubComponent {}

@Component({ selector: 'dot-uve-canvas', template: '' })
class DotUveCanvasStubComponent {}

@Component({ selector: 'dot-uve-seo-results', template: '' })
class DotUveSeoResultsStubComponent {}

@Component({ selector: 'dot-uve-edit-panel', template: '' })
class DotUveEditPanelStubComponent {}

@Component({ selector: 'dot-uve-content-editor', template: '' })
class DotUveContentEditorStubComponent {}

/**
 * The part of `UVEStore` the editor reads and writes. `editorCanEditContent` is derived as the
 * real store derives it, so switching the mode hides the palette the way it does on the page. The
 * tab setter writes back, as the real store's does.
 */
function createUVEStoreMock() {
    const viewMode = signal(UVE_MODE.EDIT);
    const editorHasAccessToEditMode = signal(true);
    const editorEditPanelTab = signal(UVE_EDIT_PANEL_TABS.QUICK_EDIT);

    return {
        pageAsset: signal<object | null>({}),
        viewMode,
        editorHasAccessToEditMode,
        editorCanEditContent: computed(
            () => editorHasAccessToEditMode() && viewMode() === UVE_MODE.EDIT
        ),
        viewSocialMedia: signal<string | null>(null),
        editorPaletteOpen: signal(true),
        editorEditPanelOpen: signal(true),
        editorEditPanelTab,
        editorSetEditPanelTab: vi.fn((tab: UVE_EDIT_PANEL_TABS) => editorEditPanelTab.set(tab))
    };
}

/** The regions that show whatever the mode. */
const REGIONS_IN_EVERY_MODE = [
    ['the toolbar', 'uve-toolbar'],
    ['the browser toolbar', 'uve-browser-toolbar'],
    ['the canvas', 'uve-canvas'],
    ['the SEO results', 'uve-seo-results'],
    ['the content editor', 'uve-content-editor'],
    ['the confirm dialog', 'confirm-dialog']
];

describe('EditEmaEditorComponent', () => {
    let spectator: Spectator<EditEmaEditorComponent>;
    let store: ReturnType<typeof createUVEStoreMock>;

    const createComponent = createComponentFactory({
        component: EditEmaEditorComponent,
        overrideComponents: [
            [
                EditEmaEditorComponent,
                {
                    remove: {
                        imports: [
                            DotUveToolbarComponent,
                            DotUvePaletteComponent,
                            DotUveBrowserToolbarComponent,
                            DotUveCanvasComponent,
                            DotUveSeoResultsComponent,
                            DotUveEditPanelComponent,
                            DotUveContentEditorComponent
                        ]
                    },
                    add: {
                        imports: [
                            DotUveToolbarStubComponent,
                            DotUvePaletteStubComponent,
                            DotUveBrowserToolbarStubComponent,
                            DotUveCanvasStubComponent,
                            DotUveSeoResultsStubComponent,
                            DotUveEditPanelStubComponent,
                            DotUveContentEditorStubComponent
                        ]
                    }
                }
            ]
        ],
        // The regions ask through the confirm dialog, so it needs the service; the editor itself
        // reads only the store.
        providers: [
            ConfirmationService,
            { provide: DotMessageService, useValue: { get: (key: string) => key } },
            { provide: UVEStore, useFactory: () => store }
        ],
        detectChanges: false
    });

    beforeEach(() => {
        store = createUVEStoreMock();
        localStorage.clear();
        spectator = createComponent();
    });

    describe('width of the panels', () => {
        const style = (name: string) =>
            (spectator.element as HTMLElement).style.getPropertyValue(`--uve-${name}`);
        const parts = (name: string) =>
            spectator.queryAll<HTMLElement>(`[data-testid="panels"] > .p-splitter${name}`);
        const handles = () => parts('-gutter > .p-splitter-gutter-handle');
        /** Lays the panels out, which the test's DOM does not do. */
        const layOut = (...widths: number[]) => {
            const setWidth = (element: Element | null, offsetWidth: number) =>
                Object.defineProperty(element, 'offsetWidth', {
                    value: offsetWidth,
                    configurable: true
                });

            setWidth(spectator.query(byTestId('panels')), 1000);
            parts('panel').forEach((panel, index) => setWidth(panel, widths[index]));
        };

        beforeEach(() => spectator.detectChanges());

        it('should keep the width the user drags a panel to, and only of that panel', () => {
            expect(style('palette-width')).toBe('min(260px, 35vw)');
            expect(style('edit-panel-width')).toBe('min(300px, 35vw)');

            // The window is too small for the width of the palette
            layOut(240, 460, 300);
            spectator.dispatchMouseEvent(handles()[1], 'mousedown', 700);
            layOut(240, 410, 350);
            spectator.dispatchMouseEvent(document, 'mouseup');
            spectator.detectChanges();

            expect(style('palette-width')).toBe('min(260px, 35vw)');
            expect(style('edit-panel-width')).toBe('min(350px, 35vw)');

            spectator.fixture.destroy();
            spectator = createComponent();
            spectator.detectChanges();

            expect(style('palette-width')).toBe('min(260px, 35vw)');
            expect(style('edit-panel-width')).toBe('min(350px, 35vw)');
        });

        it('should start a drag with the panels as wide as they are', () => {
            layOut(260, 440, 300);
            spectator.dispatchMouseEvent(handles()[0], 'mousedown', 260);
            spectator.detectChanges();

            expect(spectator.query(byTestId('panels'))).toHaveClass('resizing');
            expect(parts('panel').map((panel) => panel.style.flexBasis)).toEqual([
                'calc(26% - 0px)',
                'calc(44% - 0px)',
                'calc(30% - 0px)'
            ]);
            spectator.dispatchMouseEvent(document, 'mouseup');
        });

        it('should change nothing when a key other than an arrow is released on an edge', () => {
            layOut(200, 500, 300);
            spectator.dispatchKeyboardEvent(handles()[0], 'keyup', 'Tab');
            spectator.detectChanges();

            expect(style('palette-width')).toBe('min(260px, 35vw)');
        });

        it('should give a panel its first width back on a double click on its edge', () => {
            layOut(260, 440, 300);
            spectator.dispatchMouseEvent(handles()[0], 'mousedown', 260);
            layOut(400, 300, 300);
            spectator.dispatchMouseEvent(document, 'mouseup');
            spectator.detectChanges();
            expect(style('palette-width')).toBe('min(400px, 35vw)');

            spectator.dispatchMouseEvent(handles()[0], 'dblclick');
            spectator.detectChanges();
            expect(style('palette-width')).toBe('min(260px, 35vw)');
        });

        it('should name the edges and tell the width of their panels', () => {
            expect(handles().map((handle) => handle.getAttribute('aria-label'))).toEqual([
                'uve.palette.resize',
                'uve.edit-panel.resize'
            ]);
            expect(handles().map((handle) => handle.getAttribute('aria-valuetext'))).toEqual([
                '260px',
                '300px'
            ]);
        });

        it('should give a closed panel no width, and keep the canvas', () => {
            const canvas = spectator.query(byTestId('uve-canvas'));

            store.editorPaletteOpen.set(false);
            store.editorEditPanelOpen.set(false);
            spectator.detectChanges();

            expect(style('palette-width')).toBe('0px');
            expect(style('edit-panel-width')).toBe('0px');
            expect(spectator.query(byTestId('panels'))).toHaveClass('palette-closed');
            expect(spectator.query(byTestId('panels'))).toHaveClass('edit-panel-closed');
            expect(spectator.query(byTestId('uve-canvas'))).toBe(canvas);
        });
    });

    describe('in edit mode', () => {
        beforeEach(() => spectator.detectChanges());

        it.each([...REGIONS_IN_EVERY_MODE, ['the edit panel', 'uve-edit-panel']])(
            'should show %s',
            (_region, testId) => {
                expect(spectator.query(byTestId(testId))).toBeTruthy();
            }
        );

        it('should show the palette when the user can edit the page', () => {
            expect(spectator.query(byTestId('palette'))).toBeTruthy();
        });

        it('should hide the palette when the user cannot edit the page', () => {
            store.editorHasAccessToEditMode.set(false);
            spectator.detectChanges();

            expect(spectator.query(byTestId('palette'))).toBeNull();
        });

        it('should keep the room of the palette while the page loads', () => {
            store.pageAsset.set(null);
            store.editorHasAccessToEditMode.set(false);
            spectator.detectChanges();

            expect(spectator.query(byTestId('palette'))).toBeTruthy();
        });

        it('should keep the edit panel when the user cannot edit the page', () => {
            store.editorHasAccessToEditMode.set(false);
            spectator.detectChanges();

            expect(spectator.query(byTestId('uve-edit-panel'))).toBeTruthy();
        });
    });

    describe('in preview mode', () => {
        beforeEach(() => {
            store.viewMode.set(UVE_MODE.PREVIEW);
            spectator.detectChanges();
        });

        it.each(REGIONS_IN_EVERY_MODE)('should show %s', (_region, testId) => {
            expect(spectator.query(byTestId(testId))).toBeTruthy();
        });

        it('should hide the palette', () => {
            expect(spectator.query(byTestId('palette'))).toBeNull();
        });

        it('should hide the edit panel', () => {
            expect(spectator.query(byTestId('uve-edit-panel'))).toBeNull();
        });
    });

    describe('social-media preview', () => {
        it('should show the canvas while no social-media preview is chosen', () => {
            spectator.detectChanges();

            expect(spectator.query(byTestId('uve-canvas'))).not.toHaveClass('hidden!');
        });

        it('should hide the canvas, and keep its toolbar to go back, while one is chosen', () => {
            store.viewSocialMedia.set('facebook');
            spectator.detectChanges();

            // Hidden rather than removed, so the page in the canvas is not loaded again on return.
            expect(spectator.query(byTestId('uve-canvas'))).toHaveClass('hidden!');
            expect(spectator.query(byTestId('uve-browser-toolbar'))).toBeTruthy();
        });
    });

    describe('when the editor is created', () => {
        it('should open the edit panel on the quick-edit tab', () => {
            // The store outlives the editor: coming back from Layout, Rules or Experiments, it
            // still holds the tab the panel was last on.
            store.editorEditPanelTab.set(UVE_EDIT_PANEL_TABS.STYLE_EDITOR);

            spectator.detectChanges();

            expect(store.editorEditPanelTab()).toBe(UVE_EDIT_PANEL_TABS.QUICK_EDIT);
        });
    });
});
