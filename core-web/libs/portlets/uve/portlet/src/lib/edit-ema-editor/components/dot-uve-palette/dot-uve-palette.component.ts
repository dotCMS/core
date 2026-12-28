import { patchState, signalState } from '@ngrx/signals';

import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';

import { SkeletonModule } from 'primeng/skeleton';
import { TabsModule } from 'primeng/tabs';
import { TooltipModule } from 'primeng/tooltip';

import { DotPageLayoutService } from '@dotcms/data-access';
import { DotUvePaletteListComponent, DotUVEPaletteListTypes } from '@dotcms/portlets/dot-ema/ui';
import { DotMessagePipe } from '@dotcms/ui';

import {
    DotRowReorderComponent,
    DotRowReorderSelectEvent
} from './components/dot-row-reorder/dot-row-reorder.component';
import { DotUveLayoutSettingsComponent } from './components/dot-uve-layout-settings/dot-uve-layout-settings.component';

import { UveIframeMessengerService } from '../../../services/iframe-messenger/uve-iframe-messenger.service';
import { UVEStore } from '../../../store/dot-uve.store';
import { UVE_PALETTE_TABS } from '../../../store/features/editor/models';

interface TabHeaderConfig {
    value: UVE_PALETTE_TABS;
    icon: string;
    tooltipKey: string;
}

/**
 * Standalone palette component used by the EMA editor to display and switch
 * between different UVE-related resources (content types, components, styles, etc.).
 *
 * Container component that uses signalState for local UI state (tab selection)
 * and reads shared state from UVEStore, including whether the palette is open.
 */
@Component({
    selector: 'dot-uve-palette',
    imports: [
        SkeletonModule,
        TabsModule,
        TooltipModule,
        DotMessagePipe,
        DotRowReorderComponent,
        DotUveLayoutSettingsComponent,
        DotUvePaletteListComponent
    ],
    templateUrl: './dot-uve-palette.component.html',
    changeDetection: ChangeDetectionStrategy.OnPush,
    host: {
        class: 'block overflow-hidden border-r border-gray-200 transition-[width] duration-300 ease-[ease-in-out] group-data-[resizing=true]/editor:transition-none',
        // Narrows to nothing while the palette is closed, as its panel slides out.
        '[class.w-(--uve-palette-width)]': 'uveStore.editorPaletteOpen()',
        '[class.w-0]': '!uveStore.editorPaletteOpen()'
    }
})
export class DotUvePaletteComponent {
    protected readonly uveStore = inject(UVEStore);
    protected readonly dotPageLayoutService = inject(DotPageLayoutService);
    readonly #iframeMessenger = inject(UveIframeMessengerService);
    protected readonly $tabHeaders = computed<TabHeaderConfig[]>(() => {
        const tabs: TabHeaderConfig[] = [
            {
                value: UVE_PALETTE_TABS.CONTENT_TYPES,
                icon: 'pi-stop',
                tooltipKey: 'uve.palette.tab.content.types'
            },
            {
                value: UVE_PALETTE_TABS.WIDGETS,
                icon: 'pi-th-large',
                tooltipKey: 'uve.palette.widgets.title'
            },
            {
                value: UVE_PALETTE_TABS.FAVORITES,
                icon: 'pi-star',
                tooltipKey: 'uve.palette.favorites.title'
            },
            {
                value: UVE_PALETTE_TABS.LAYERS,
                icon: 'pi-table',
                tooltipKey: 'uve.palette.tab.layers'
            }
        ];
        return tabs;
    });

    /**
     * Tabs PT so we can style Prime's internal root element with Tailwind instead of ::ng-deep SCSS.
     */
    readonly tabsPt = {
        root: { class: 'h-full min-h-0' },
        tablist: { class: 'bg-gray-100' }
    };

    protected readonly TABS_MAP = UVE_PALETTE_TABS;
    /** Enough cards to fill the panel while the page loads. */
    protected readonly LOADING_CARDS = Array.from({ length: 12 }, (_, index) => index);
    protected readonly DotUVEPaletteListTypes = DotUVEPaletteListTypes;

    /**
     * Local component UI state using NgRx signalState (recommended pattern).
     * This keeps tab selection local to the component instead of polluting the global store.
     */
    readonly #localState = signalState({
        currentTab: UVE_PALETTE_TABS.CONTENT_TYPES
    });

    /**
     * Computed signals that read from UVEStore for shared state.
     * Made public for testing purposes.
     */
    readonly $pagePath = computed(() => this.uveStore.pageURI());
    readonly $languageId = computed(() => this.uveStore.pageLanguageId());
    readonly $variantId = computed(() => this.uveStore.pageVariantId());
    /** Content types allowed on the current page — passed to the palette list for favorites filtering. */
    readonly $allowedContentTypes = computed(() => this.uveStore.$allowedContentTypes());

    /**
     * Standard templates use the dotCMS Template Builder and expose a row/column
     * layout the editor can read. Advanced templates are hand-coded HTML/CSS,
     * so there's no structured layout to render in the LAYERS tab — show an
     * empty-state explaining that instead. Defaults to `true` while the page
     * is loading so we don't flash the empty-state at users with standard
     * templates on slow connections.
     */
    readonly $isStandardTemplate = computed(
        () => this.uveStore.pageAsset()?.template?.drawed ?? true
    );

    /**
     * Active tab - read from local state, not global store.
     * Made public for testing purposes.
     */
    readonly $activeTab = this.#localState.currentTab;

    constructor() {
        // Tab management is now handled locally without effects
    }

    /**
     * Called whenever the tab changes, either by user interaction or via the `activeIndex` property.
     * Updates local component state using patchState instead of dispatching to global store.
     *
     * @param value The new tab value.
     */
    protected handleTabChange(value: string | number | undefined): void {
        if (value !== undefined && value !== null) {
            const tab = value as UVE_PALETTE_TABS;
            patchState(this.#localState, { currentTab: tab });
        }
    }

    /**
     * Asks the page in the canvas to scroll to the section selected in the layer tree. A node
     * that is not a section is ignored.
     *
     * @param event The selected node; a section's selector is `#section-N` or `#dot-section-N`
     */
    protected handleRowSelect({ selector }: DotRowReorderSelectEvent): void {
        // Extract 1-based section index from '#section-N' or '#dot-section-N'
        const match = selector.match(/#(?:dot-)?section-(\d+)/);

        if (!match) {
            return;
        }

        this.#iframeMessenger.scrollToSection(parseInt(match[1], 10));
    }
}
