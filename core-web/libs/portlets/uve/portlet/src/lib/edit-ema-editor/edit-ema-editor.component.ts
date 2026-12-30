import {
    afterRenderEffect,
    Component,
    computed,
    ElementRef,
    inject,
    OnInit,
    Signal,
    signal,
    viewChild,
    WritableSignal
} from '@angular/core';

import { ConfirmDialogModule } from 'primeng/confirmdialog';
import { Splitter, SplitterModule } from 'primeng/splitter';

import { DotLocalstorageService, DotMessageService } from '@dotcms/data-access';
import { DotPaletteListStore } from '@dotcms/portlets/dot-ema/ui';
import { UVE_MODE } from '@dotcms/types';

import { DotUveBrowserToolbarComponent } from './components/dot-uve-browser-toolbar/dot-uve-browser-toolbar.component';
import { DotUveCanvasComponent } from './components/dot-uve-canvas/dot-uve-canvas.component';
import { DotUveContentEditorComponent } from './components/dot-uve-content-editor/dot-uve-content-editor.component';
import { DotUveEditPanelComponent } from './components/dot-uve-edit-panel/dot-uve-edit-panel.component';
import { DotUvePaletteComponent } from './components/dot-uve-palette/dot-uve-palette.component';
import { DotUveSeoResultsComponent } from './components/dot-uve-seo-results/dot-uve-seo-results.component';
import { DotUveToolbarComponent } from './components/dot-uve-toolbar/dot-uve-toolbar.component';

import {
    EDIT_PANEL_WIDTH,
    EDIT_PANEL_WIDTH_KEY,
    PALETTE_WIDTH,
    PALETTE_WIDTH_KEY,
    PanelWidth,
    SIDE_PANEL_MAX
} from '../shared/consts';
import { UVEStore } from '../store/dot-uve.store';
import { UVE_EDIT_PANEL_TABS } from '../store/features/editor/models';

/** A panel at a side of the page, whose edge the user drags to make it wider or narrower. */
interface SidePanel {
    /** Its part of the names of the CSS variables. */
    name: string;
    label: string;
    /** Where the browser keeps its width. */
    key: string;
    limits: PanelWidth;
    $isOpen: Signal<boolean>;
    $width: WritableSignal<number>;
}

/**
 * The UVE editor screen. It places the regions and decides which show in edit and preview mode;
 * each region reads and writes the UVE store itself.
 */
@Component({
    selector: 'dot-edit-ema-editor',
    templateUrl: './edit-ema-editor.component.html',
    styleUrl: './edit-ema-editor.component.scss',
    imports: [
        ConfirmDialogModule,
        SplitterModule,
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
        class: 'grid h-full grid-cols-[minmax(0,1fr)] grid-rows-[min-content_minmax(0,1fr)]',
        '[style]': '$panelStyles()'
    }
})
export class EditEmaEditorComponent implements OnInit {
    readonly #localStorage = inject(DotLocalstorageService);
    readonly #dotMessageService = inject(DotMessageService);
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

    protected readonly $isPaletteOpen = computed(
        () => this.$showPalette() && this.uveStore.editorPaletteOpen()
    );
    protected readonly $isEditPanelOpen = computed(
        () => this.uveStore.viewMode() === UVE_MODE.EDIT && this.uveStore.editorEditPanelOpen()
    );

    readonly #palette: SidePanel = {
        name: 'palette',
        label: 'uve.palette.resize',
        key: PALETTE_WIDTH_KEY,
        limits: PALETTE_WIDTH,
        $isOpen: this.$isPaletteOpen,
        $width: signal(this.#savedWidth(PALETTE_WIDTH_KEY, PALETTE_WIDTH))
    };
    readonly #editPanel: SidePanel = {
        name: 'edit-panel',
        label: 'uve.edit-panel.resize',
        key: EDIT_PANEL_WIDTH_KEY,
        limits: EDIT_PANEL_WIDTH,
        $isOpen: this.$isEditPanelOpen,
        $width: signal(this.#savedWidth(EDIT_PANEL_WIDTH_KEY, EDIT_PANEL_WIDTH))
    };
    /** The side panels, in the order of their edges. */
    readonly #sidePanels = [this.#palette, this.#editPanel];

    /** What the styles of the editor and the side panels read. */
    protected readonly $panelStyles = computed(() =>
        Object.assign({}, ...this.#sidePanels.map((panel) => this.#stylesOf(panel)))
    );

    /** The edge itself is the separator the user can focus, not the empty box around it. */
    protected readonly SPLITTER_PARTS = {
        gutter: { role: 'presentation' },
        gutterHandle: { role: 'separator' }
    };

    protected readonly $splitter = viewChild.required(Splitter);
    protected readonly $splitterElement = viewChild.required<Splitter, ElementRef<HTMLElement>>(
        Splitter,
        {
            read: ElementRef
        }
    );

    /** The width of each side panel when the user took hold of an edge, until they let go. */
    protected readonly $widthsBefore = signal<number[] | null>(null);

    constructor() {
        // PrimeNG gives both edges the same attributes, and no name
        afterRenderEffect(() =>
            this.#sidePanels.forEach(({ label, $width }, edge) => {
                const handle = this.#handles()[edge];

                handle.setAttribute('aria-label', this.#dotMessageService.get(label));
                handle.setAttribute('aria-valuetext', `${$width()}px`);
                handle.setAttribute('aria-orientation', 'vertical');
            })
        );
    }

    ngOnInit(): void {
        // The store outlives the editor, so only the editor knows when it is created again.
        this.uveStore.editorSetEditPanelTab(UVE_EDIT_PANEL_TABS.QUICK_EDIT);
    }

    /** The Splitter sizes the panels from here on, so it starts with the size they have. */
    protected startResize(): void {
        this.#takeSizes();
        this.$widthsBefore.set(this.#sideWidths());
    }

    /** Keeps the width of the panel the user resized. PrimeNG also ends a resize that never began. */
    protected endResize(): void {
        const before = this.$widthsBefore();

        if (!before) {
            return;
        }

        this.#takeSizes();
        this.$widthsBefore.set(null);
        this.#sideWidths().forEach((width, edge) => {
            if (width !== before[edge]) {
                this.#setWidth(this.#sidePanels[edge], width);
            }
        });
    }

    /** A double click on an edge gives its panel the first width back. */
    protected resetWidth({ target }: MouseEvent): void {
        const panel = this.#sidePanels[this.#handles().indexOf(target as HTMLElement)];

        if (panel) {
            this.#setWidth(panel, panel.limits.DEFAULT);
        }
    }

    /** Tells the Splitter how wide its panels are now, which it wants in percentages. */
    #takeSizes(): void {
        const total = this.$splitterElement().nativeElement.offsetWidth;

        this.$splitter().panelSizes = this.#panelWidths().map((width) => (100 * width) / total);
    }

    /** The width of a panel, and how far the user can drag it. A closed one has none. */
    #stylesOf({ name, limits, $isOpen, $width }: SidePanel): Record<string, string> {
        // On a small window the panels give way, so that the page keeps some room
        const atMost = (width: number) => `min(${width}px, ${SIDE_PANEL_MAX})`;

        return {
            [`--uve-${name}-body`]: atMost($width()),
            [`--uve-${name}-width`]: $isOpen() ? atMost($width()) : '0px',
            [`--uve-${name}-min`]: $isOpen() ? atMost(limits.MIN) : '0px',
            [`--uve-${name}-max`]: $isOpen() ? atMost(limits.MAX) : '0px'
        };
    }

    #setWidth({ key, $width }: SidePanel, width: number): void {
        $width.set(width);
        this.#localStorage.setItem(key, width);
    }

    /** The side panels are the first and the last of the three. */
    #sideWidths(): number[] {
        const [palette, , editPanel] = this.#panelWidths();

        return [palette, editPanel];
    }

    #panelWidths(): number[] {
        return this.#partsOf(':scope > .p-splitterpanel').map(({ offsetWidth }) => offsetWidth);
    }

    #handles(): HTMLElement[] {
        return this.#partsOf(':scope > .p-splitter-gutter > .p-splitter-gutter-handle');
    }

    #partsOf(selector: string): HTMLElement[] {
        return [...this.$splitterElement().nativeElement.querySelectorAll<HTMLElement>(selector)];
    }

    #savedWidth(key: string, { MIN, DEFAULT, MAX }: PanelWidth): number {
        const width = this.#localStorage.getItem<number | null>(key);

        return typeof width === 'number' ? Math.min(MAX, Math.max(MIN, width)) : DEFAULT;
    }
}
