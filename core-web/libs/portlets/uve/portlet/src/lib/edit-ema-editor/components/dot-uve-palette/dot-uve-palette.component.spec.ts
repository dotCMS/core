import {
    byTestId,
    createComponentFactory,
    mockProvider,
    Spectator,
    SpyObject
} from '@openng/spectator/vitest';
import { MockComponent, ngMocks } from 'ng-mocks';
import { vi } from 'vitest';

import { computed, reflectComponentType, signal } from '@angular/core';

import { DotPageLayoutService } from '@dotcms/data-access';
import { DotUvePaletteListComponent, DotUVEPaletteListTypes } from '@dotcms/portlets/dot-ema/ui';

import { DotRowReorderComponent } from './components/dot-row-reorder/dot-row-reorder.component';
import { DotUveLayoutSettingsComponent } from './components/dot-uve-layout-settings/dot-uve-layout-settings.component';
import { DotUvePaletteComponent } from './dot-uve-palette.component';

import { UveIframeMessengerService } from '../../../services/iframe-messenger/uve-iframe-messenger.service';
import { UVEStore } from '../../../store/dot-uve.store';
import { UVE_PALETTE_TABS } from '../../../store/features/editor/models';

/**
 * Helper function to trigger tab change event
 * Simulates the valueChange event that p-tabs (PrimeNG v21) emits when a tab is clicked.
 * Also updates the host's activeTab to reflect the change (simulating real parent behavior).
 */
/**
 * Triggers a tab change by calling the component's handleTabChange (same as p-tabs valueChange).
 */
function triggerTabChange(spectator: Spectator<DotUvePaletteComponent>, index: number): void {
    (
        spectator.component as DotUvePaletteComponent & {
            handleTabChange: (value: number) => void;
        }
    ).handleTabChange(index);
    spectator.fixture.detectChanges();
}

/**
 * Mock UVEStore with default test values
 */
const mockActiveContentlet = signal(null);
const mockUVEStore = {
    pageURI: signal('/test/page/path'),
    pageLanguageId: signal(1),
    pageVariantId: signal('DEFAULT'),
    $allowedContentTypes: signal<Record<string, true>>({}),
    $isStyleEditorEnabled: signal(false),
    $canEditStyles: () => false, // Computed property used by component
    $styleSchema: signal(undefined),
    // editor() method returns editor state with activeContentlet
    // Must be a computed function to reflect changes when mockActiveContentlet changes
    editor: computed(() => ({
        activeContentlet: mockActiveContentlet(),
        dragItem: null,
        bounds: [],
        state: 'IDLE',
        contentArea: null,
        panels: {
            palette: { open: true },
            rightSidebar: { open: false }
        },
        ogTags: null,
        styleSchemas: []
    })),
    // Expose activeContentlet for test control
    editorActiveContentlet: mockActiveContentlet,
    editorPaletteOpen: signal(true),
    // Single source of truth in current store API
    pageAsset: signal<{ template: { drawed: boolean } } | null>(null)
};

describe('DotUvePaletteComponent', () => {
    let spectator: Spectator<DotUvePaletteComponent>;
    let messenger: SpyObject<UveIframeMessengerService>;

    const createComponent = createComponentFactory({
        component: DotUvePaletteComponent,
        imports: [DotUvePaletteComponent, MockComponent(DotUvePaletteListComponent)],
        overrideComponents: [
            [
                DotUvePaletteComponent,
                {
                    remove: { imports: [DotRowReorderComponent, DotUveLayoutSettingsComponent] },
                    add: {
                        imports: [
                            MockComponent(DotRowReorderComponent),
                            MockComponent(DotUveLayoutSettingsComponent)
                        ]
                    }
                }
            ]
        ],
        mocks: [DotPageLayoutService]
    });

    beforeEach(() => {
        // Mock scrollIntoView for PrimeNG TabView
        Element.prototype.scrollIntoView = vi.fn();

        // Reset mock store values
        mockUVEStore.pageURI.set('/test/page/path');
        mockUVEStore.pageLanguageId.set(1);
        mockUVEStore.pageVariantId.set('DEFAULT');
        mockUVEStore.$isStyleEditorEnabled.set(false);
        mockUVEStore.$styleSchema.set(undefined);
        mockUVEStore.$allowedContentTypes.set({});
        // Reset activeContentlet to prevent auto-switch to STYLE_EDITOR
        // editor is now a computed that reflects mockActiveContentlet automatically
        mockActiveContentlet.set(null);
        mockUVEStore.editorPaletteOpen.set(true);
        mockUVEStore.pageAsset.set({ template: { drawed: true } });

        spectator = createComponent({
            providers: [
                mockProvider(UVEStore, mockUVEStore),
                mockProvider(UveIframeMessengerService, { scrollToSection: vi.fn() })
            ]
        });
        messenger = spectator.inject(UveIframeMessengerService);
    });

    it('should create', () => {
        expect(spectator.component).toBeTruthy();
    });

    it('should not hand node selections to its parent', () => {
        const outputs = reflectComponentType(DotUvePaletteComponent)?.outputs ?? [];

        expect(outputs.map(({ propName }) => propName)).not.toContain('onNodeSelect');
    });

    it('should not list content types until it knows the page they are for', () => {
        mockUVEStore.pageAsset.set(null);
        spectator.detectChanges();

        expect(spectator.query(DotUvePaletteListComponent)).toBeNull();
        expect(spectator.query(byTestId('palette-loading'))).toBeTruthy();

        mockUVEStore.pageAsset.set({ template: { drawed: true } });
        spectator.detectChanges();

        expect(spectator.query(DotUvePaletteListComponent)).toBeTruthy();
        expect(spectator.query(byTestId('palette-loading'))).toBeNull();
    });

    describe('Open state', () => {
        it('should show at full width while the store holds the palette open', () => {
            expect(spectator.element).toHaveClass('w-[clamp(280px,15vw,320px)]');
            expect(spectator.element).not.toHaveClass('w-0');
            expect(spectator.query(byTestId('palette-panel'))).not.toHaveClass('-translate-x-full');
        });

        it('should narrow to nothing and slide its panel out while the store holds the palette closed', () => {
            mockUVEStore.editorPaletteOpen.set(false);
            spectator.detectChanges();

            expect(spectator.element).toHaveClass('w-0');
            expect(spectator.element).not.toHaveClass('w-[clamp(280px,15vw,320px)]');
            expect(spectator.query(byTestId('palette-panel'))).toHaveClass('-translate-x-full');
        });

        it('should open again when the store opens the palette', () => {
            mockUVEStore.editorPaletteOpen.set(false);
            spectator.detectChanges();

            mockUVEStore.editorPaletteOpen.set(true);
            spectator.detectChanges();

            expect(spectator.element).toHaveClass('w-[clamp(280px,15vw,320px)]');
            expect(spectator.query(byTestId('palette-panel'))).not.toHaveClass('-translate-x-full');
        });
    });

    describe('Scroll to a section', () => {
        beforeEach(() => {
            triggerTabChange(spectator, UVE_PALETTE_TABS.LAYERS);
        });

        it.each([
            ['#section-2', 2],
            ['#dot-section-3', 3],
            ['#section-12', 12]
        ])(
            'should ask the page to scroll to section %s when it is selected in the layer tree',
            (selector, sectionIndex) => {
                spectator.triggerEventHandler('dot-row-reorder', 'onRowSelect', {
                    selector,
                    type: 'row'
                });

                expect(messenger.scrollToSection).toHaveBeenCalledTimes(1);
                expect(messenger.scrollToSection).toHaveBeenCalledWith(sectionIndex);
            }
        );

        it('should not ask the page to scroll when the selected node is not a section', () => {
            spectator.triggerEventHandler('dot-row-reorder', 'onRowSelect', {
                selector: '#container-1',
                type: 'container'
            });

            expect(messenger.scrollToSection).not.toHaveBeenCalled();
        });
    });

    describe('Content Tab - Initial Render (Index 0)', () => {
        it('should render dot-uve-palette-list for Content tab by default', () => {
            const paletteList = spectator.query('dot-uve-palette-list');
            expect(paletteList).toBeTruthy();
        });

        it('should have active tab set to 0 by default', () => {
            expect(spectator.component.$activeTab()).toBe(UVE_PALETTE_TABS.CONTENT_TYPES);
        });
    });

    describe('Tab Navigation - Local State', () => {
        it('should only render one dot-uve-palette-list at a time', () => {
            const paletteLists = spectator.queryAll('dot-uve-palette-list');
            expect(paletteLists).toHaveLength(1);
        });

        it('should update local state and rendering when switching to Widget tab via onChange event', () => {
            // Trigger tab change via handleTabChange (same as p-tabs valueChange)
            triggerTabChange(spectator, UVE_PALETTE_TABS.WIDGETS);

            expect(spectator.component.$activeTab()).toBe(UVE_PALETTE_TABS.WIDGETS);

            // Palette list should still be rendered
            const paletteList = spectator.query('dot-uve-palette-list');
            expect(paletteList).toBeTruthy();
        });

        it('should update local state and rendering when switching to Favorites tab via onChange event', () => {
            // Trigger tab change via handleTabChange (same as p-tabs valueChange)
            triggerTabChange(spectator, UVE_PALETTE_TABS.FAVORITES);

            expect(spectator.component.$activeTab()).toBe(UVE_PALETTE_TABS.FAVORITES);

            // Palette list should still be rendered
            const paletteList = spectator.query('dot-uve-palette-list');
            expect(paletteList).toBeTruthy();
        });

        it('should switch back to Content tab when user clicks tab 0', () => {
            // First go to Widget tab
            triggerTabChange(spectator, UVE_PALETTE_TABS.WIDGETS);
            expect(spectator.component.$activeTab()).toBe(UVE_PALETTE_TABS.WIDGETS);

            // Then go back to Content tab
            triggerTabChange(spectator, UVE_PALETTE_TABS.CONTENT_TYPES);
            expect(spectator.component.$activeTab()).toBe(UVE_PALETTE_TABS.CONTENT_TYPES);
        });

        it('should always render exactly one dot-uve-palette-list regardless of active tab', () => {
            // Check initial state (Content tab)
            let paletteLists = spectator.queryAll('dot-uve-palette-list');
            expect(paletteLists).toHaveLength(1);

            // Switch to Widget tab
            triggerTabChange(spectator, UVE_PALETTE_TABS.WIDGETS);
            paletteLists = spectator.queryAll('dot-uve-palette-list');
            expect(paletteLists).toHaveLength(1);

            // Switch to Favorites tab
            triggerTabChange(spectator, UVE_PALETTE_TABS.FAVORITES);
            paletteLists = spectator.queryAll('dot-uve-palette-list');
            expect(paletteLists).toHaveLength(1);
        });

        it('should navigate through all tabs sequentially', () => {
            // Start at Content (0)
            expect(spectator.component.$activeTab()).toBe(UVE_PALETTE_TABS.CONTENT_TYPES);

            // Move to Widget (1)
            triggerTabChange(spectator, UVE_PALETTE_TABS.WIDGETS);
            expect(spectator.component.$activeTab()).toBe(UVE_PALETTE_TABS.WIDGETS);

            // Move to Favorites (2)
            triggerTabChange(spectator, UVE_PALETTE_TABS.FAVORITES);
            expect(spectator.component.$activeTab()).toBe(UVE_PALETTE_TABS.FAVORITES);

            // Move back to Content (0)
            triggerTabChange(spectator, UVE_PALETTE_TABS.CONTENT_TYPES);
            expect(spectator.component.$activeTab()).toBe(UVE_PALETTE_TABS.CONTENT_TYPES);
        });
    });

    describe('Layers tab', () => {
        // The LAYERS tab branches on whether the page's template is
        // standard (drawed=true → render row-reorder) or advanced
        // (drawed=false → render an empty-state explaining why layers
        // are not available). See $isStandardTemplate.
        it('renders dot-row-reorder when the template is standard (drawed=true)', () => {
            mockUVEStore.pageAsset.set({ template: { drawed: true } });
            spectator.detectChanges();

            triggerTabChange(spectator, UVE_PALETTE_TABS.LAYERS);

            expect(spectator.query('dot-row-reorder')).toBeTruthy();
            expect(spectator.query('[data-testid="layers-advanced-template-empty"]')).toBeNull();
        });

        it('renders the advanced-template empty-state when drawed=false', () => {
            mockUVEStore.pageAsset.set({ template: { drawed: false } });
            spectator.detectChanges();

            triggerTabChange(spectator, UVE_PALETTE_TABS.LAYERS);

            expect(spectator.query('dot-row-reorder')).toBeNull();
            expect(spectator.query('[data-testid="layers-advanced-template-empty"]')).toBeTruthy();
        });

        it('defaults to the standard branch while pageAsset is still loading', () => {
            // pageAsset null = page still loading; we should not flash
            // the empty-state at users with standard templates.
            mockUVEStore.pageAsset.set(null);
            spectator.detectChanges();

            triggerTabChange(spectator, UVE_PALETTE_TABS.LAYERS);

            expect(spectator.query('dot-row-reorder')).toBeTruthy();
        });
    });

    describe('Store Integration', () => {
        it('should initialize with correct default values from store and local state', () => {
            expect(spectator.component.$languageId()).toBe(1);
            expect(spectator.component.$pagePath()).toBe('/test/page/path');
            expect(spectator.component.$variantId()).toBe('DEFAULT');
            // Active tab initialized from local state, not store
            expect(spectator.component.$activeTab()).toBe(UVE_PALETTE_TABS.CONTENT_TYPES);
        });

        it('should update signal values when store values change', () => {
            mockUVEStore.pageLanguageId.set(5);
            mockUVEStore.pageURI.set('/updated/path');
            mockUVEStore.pageVariantId.set('test-variant');
            spectator.detectChanges();

            expect(spectator.component.$languageId()).toBe(5);
            expect(spectator.component.$pagePath()).toBe('/updated/path');
            expect(spectator.component.$variantId()).toBe('test-variant');
        });
    });

    describe('Local State Management', () => {
        it('should update local state when user clicks Widget tab', () => {
            triggerTabChange(spectator, UVE_PALETTE_TABS.WIDGETS);

            expect(spectator.component.$activeTab()).toBe(UVE_PALETTE_TABS.WIDGETS);
        });

        it('should update local state with correct tab index when switching to Favorites tab', () => {
            // Switch to Favorites tab
            triggerTabChange(spectator, UVE_PALETTE_TABS.FAVORITES);

            expect(spectator.component.$activeTab()).toBe(UVE_PALETTE_TABS.FAVORITES);
        });

        it('should update local state when switching back to Content tab', () => {
            triggerTabChange(spectator, UVE_PALETTE_TABS.WIDGETS);
            expect(spectator.component.$activeTab()).toBe(UVE_PALETTE_TABS.WIDGETS);

            triggerTabChange(spectator, UVE_PALETTE_TABS.CONTENT_TYPES);
            expect(spectator.component.$activeTab()).toBe(UVE_PALETTE_TABS.CONTENT_TYPES);
        });
    });

    describe('Inputs Passed to dot-uve-palette-list', () => {
        it('should pass all required inputs to Content tab palette list', () => {
            // Find the mocked component DebugElement
            const paletteListDebugEl = ngMocks.find(DotUvePaletteListComponent);

            // Verify all inputs are passed correctly - container/presentational pattern
            expect(ngMocks.input(paletteListDebugEl, 'listType')).toBe(
                DotUVEPaletteListTypes.CONTENT
            );
            expect(ngMocks.input(paletteListDebugEl, 'languageId')).toBe(1);
            expect(ngMocks.input(paletteListDebugEl, 'pagePath')).toBe('/test/page/path');
            expect(ngMocks.input(paletteListDebugEl, 'variantId')).toBe('DEFAULT');
        });

        it('should pass all required inputs to Widget tab palette list', () => {
            // Switch to Widget tab via handleTabChange
            triggerTabChange(spectator, UVE_PALETTE_TABS.WIDGETS);

            // Find the mocked component DebugElement
            const paletteListDebugEl = ngMocks.find(DotUvePaletteListComponent);

            // Verify all inputs are passed correctly - container/presentational pattern
            expect(ngMocks.input(paletteListDebugEl, 'listType')).toBe(
                DotUVEPaletteListTypes.WIDGET
            );
            expect(ngMocks.input(paletteListDebugEl, 'languageId')).toBe(1);
            expect(ngMocks.input(paletteListDebugEl, 'pagePath')).toBe('/test/page/path');
            expect(ngMocks.input(paletteListDebugEl, 'variantId')).toBe('DEFAULT');
        });

        it('should pass all required inputs to Favorites tab palette list', () => {
            // Switch to Favorites tab via handleTabChange
            triggerTabChange(spectator, UVE_PALETTE_TABS.FAVORITES);

            // Find the mocked component DebugElement
            const paletteListDebugEl = ngMocks.find(DotUvePaletteListComponent);

            // Verify all inputs are passed correctly - container/presentational pattern
            expect(ngMocks.input(paletteListDebugEl, 'listType')).toBe(
                DotUVEPaletteListTypes.FAVORITES
            );
            expect(ngMocks.input(paletteListDebugEl, 'languageId')).toBe(1);
            expect(ngMocks.input(paletteListDebugEl, 'pagePath')).toBe('/test/page/path');
            expect(ngMocks.input(paletteListDebugEl, 'variantId')).toBe('DEFAULT');
        });

        it('should thread allowedContentTypes from the store to the Favorites palette list', () => {
            const allowed = { blog: true, banner: true } as Record<string, true>;
            mockUVEStore.$allowedContentTypes.set(allowed);

            triggerTabChange(spectator, UVE_PALETTE_TABS.FAVORITES);

            const paletteListDebugEl = ngMocks.find(DotUvePaletteListComponent);
            expect(ngMocks.input(paletteListDebugEl, 'allowedContentTypes')).toEqual(allowed);
        });
    });
});
