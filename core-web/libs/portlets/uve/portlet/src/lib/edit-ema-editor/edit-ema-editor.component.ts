import { Component, OnInit, computed, inject, signal } from '@angular/core';

import { ConfirmDialogModule } from 'primeng/confirmdialog';

import { DotLocalstorageService } from '@dotcms/data-access';
import { DotPaletteListStore } from '@dotcms/portlets/dot-ema/ui';
import { UVE_MODE } from '@dotcms/types';
import { DotMessagePipe } from '@dotcms/ui';

import { DotUveBrowserToolbarComponent } from './components/dot-uve-browser-toolbar/dot-uve-browser-toolbar.component';
import { DotUveCanvasComponent } from './components/dot-uve-canvas/dot-uve-canvas.component';
import { DotUveContentEditorComponent } from './components/dot-uve-content-editor/dot-uve-content-editor.component';
import { DotUveEditPanelComponent } from './components/dot-uve-edit-panel/dot-uve-edit-panel.component';
import { DotUvePaletteComponent } from './components/dot-uve-palette/dot-uve-palette.component';
import { DotUvePanelResizerComponent } from './components/dot-uve-panel-resizer/dot-uve-panel-resizer.component';
import { DotUveSeoResultsComponent } from './components/dot-uve-seo-results/dot-uve-seo-results.component';
import { DotUveToolbarComponent } from './components/dot-uve-toolbar/dot-uve-toolbar.component';

import {
    EDIT_PANEL_WIDTH,
    EDIT_PANEL_WIDTH_KEY,
    PALETTE_WIDTH,
    PALETTE_WIDTH_KEY,
    PanelWidth
} from '../shared/consts';
import { UVEStore } from '../store/dot-uve.store';
import { UVE_EDIT_PANEL_TABS } from '../store/features/editor/models';

/**
 * The UVE editor screen. It places the regions and decides which show in edit and preview mode;
 * each region reads and writes the UVE store itself.
 */
@Component({
    selector: 'dot-edit-ema-editor',
    templateUrl: './edit-ema-editor.component.html',
    imports: [
        ConfirmDialogModule,
        DotMessagePipe,
        DotUvePanelResizerComponent,
        DotUveToolbarComponent,
        DotUveSeoResultsComponent,
        DotUvePaletteComponent,
        DotUveBrowserToolbarComponent,
        DotUveCanvasComponent,
        DotUveEditPanelComponent,
        DotUveContentEditorComponent
    ],
    // Here, not on the palette: the lists keep their search while the palette hides and comes back.
    providers: [DotPaletteListStore],
    host: {
        // minmax(0, 1fr) lets the middle column shrink below the canvas's size when both side
        // panels are open; otherwise the canvas forces it wider than the viewport.
        class: 'group/editor grid h-full grid-cols-[min-content_minmax(0,1fr)_min-content] grid-rows-[min-content_1fr_min-content]',
        // The panels read these. On a small window they give way, so that the page keeps some room.
        '[style.--uve-palette-width]': '`min(${$paletteWidth()}px, 35vw)`',
        '[style.--uve-edit-panel-width]': '`min(${$editPanelWidth()}px, 35vw)`',
        '[attr.data-resizing]': '$isResizing()'
    }
})
export class EditEmaEditorComponent implements OnInit {
    readonly #localStorage = inject(DotLocalstorageService);
    protected readonly uveStore = inject(UVEStore);

    protected readonly UVE_MODE = UVE_MODE;

    /**
     * Until the page arrives nobody knows whether the user may edit it. Most can, so the palette
     * keeps its room meanwhile, and the canvas does not change size when the page comes.
     */
    protected readonly $showPalette = computed(
        () =>
            this.uveStore.editorCanEditContent() ||
            (!this.uveStore.pageAsset() && this.uveStore.viewMode() === UVE_MODE.EDIT)
    );

    protected readonly PALETTE_WIDTH = PALETTE_WIDTH;
    protected readonly PALETTE_WIDTH_KEY = PALETTE_WIDTH_KEY;
    protected readonly EDIT_PANEL_WIDTH = EDIT_PANEL_WIDTH;
    protected readonly EDIT_PANEL_WIDTH_KEY = EDIT_PANEL_WIDTH_KEY;

    protected readonly $paletteWidth = signal(this.#savedWidth(PALETTE_WIDTH_KEY, PALETTE_WIDTH));
    protected readonly $editPanelWidth = signal(
        this.#savedWidth(EDIT_PANEL_WIDTH_KEY, EDIT_PANEL_WIDTH)
    );
    /** The panels then follow the pointer at once, without the transition they open with. */
    protected readonly $isResizing = signal(false);

    ngOnInit(): void {
        // The store outlives the editor, so only the editor knows when it is created again.
        this.uveStore.editorSetEditPanelTab(UVE_EDIT_PANEL_TABS.QUICK_EDIT);
    }

    /** Keeps the width of a panel in the browser, for the next time the editor opens. */
    protected saveWidth(key: string, width: number): void {
        this.#localStorage.setItem(key, width);
    }

    #savedWidth(key: string, { MIN, DEFAULT, MAX }: PanelWidth): number {
        const width = this.#localStorage.getItem<number | null>(key);

        return typeof width === 'number' ? Math.min(MAX, Math.max(MIN, width)) : DEFAULT;
    }
}
