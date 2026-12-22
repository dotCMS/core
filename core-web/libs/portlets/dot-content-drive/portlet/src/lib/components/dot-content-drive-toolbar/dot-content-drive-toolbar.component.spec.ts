import {
    Spectator,
    SpyObject,
    byTestId,
    createComponentFactory,
    mockProvider
} from '@openng/spectator/vitest';
import { EMPTY, of, Subject } from 'rxjs';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { computed, signal } from '@angular/core';

import { MessageService } from 'primeng/api';
import { Button } from 'primeng/button';
import { Menu } from 'primeng/menu';
import { Tooltip } from 'primeng/tooltip';

import {
    DotCategoriesService,
    DotContentTypeService,
    DotContentDriveExportService,
    DotContentletService,
    DotHttpErrorManagerService,
    DotLanguagesService,
    DotMessageService,
    DotPropertiesService,
    DotTagsService,
    DotWorkflowService
} from '@dotcms/data-access';
import {
    ComponentStatus,
    DotCMSContentType,
    DotCMSContentTypeField,
    DotContentDriveExportResult,
    DotContentDriveItem,
    FEATURE_FLAG_NOT_FOUND,
    UserPermissions
} from '@dotcms/dotcms-models';
import { DotUVEPaletteListTypes } from '@dotcms/portlets/dot-ema/ui';
import {
    DOT_FIELD_FILTER_HOST,
    DOT_FILTER_FACADE,
    DotContentTypeFilterChipComponent,
    DotFieldFilterHost,
    DotFilterFacade,
    DotFilterValue,
    DotLanguageFilterChipComponent,
    isCanonicalChipOrder
} from '@dotcms/ui';
import { createFakeTextField, mockLocales, MockDotMessageService } from '@dotcms/utils-testing';

import { DotContentDriveToolbarComponent } from './dot-content-drive-toolbar.component';

import { DEFAULT_PAGE, DIALOG_TYPE } from '../../shared/constants';
import {
    MOCK_BASE_TYPES,
    MOCK_CONTENT_TYPES,
    MOCK_ITEMS,
    mockSingleContentTypeSignals
} from '../../shared/mocks';
import {
    DOT_CONTENT_TYPE_CHECK_STATUS,
    DotContentDriveActionExecution,
    DotContentDriveFilters,
    DotContentDriveStatus,
    DotContentDriveViewType,
    DotContentTypeCheck
} from '../../shared/models';
import {
    DotContentDriveExportStateService,
    DotContentDriveNavigationService
} from '../../shared/services';
import { DotContentDriveStore } from '../../store/dot-content-drive.store';
import { hasNonDefaultFilters } from '../../utils/functions';

/**
 * The creation buttons (Upload + "Add New") are driven by an animation state machine that hides
 * them for {@link ANIMATION_DELAY} ms on init and whenever a selection toggles. Wait past that
 * window before asserting they are visible. Mirrors the delay used in the component.
 */
const settleToolbarAnimation = async (spectator: Spectator<DotContentDriveToolbarComponent>) => {
    // First detection runs the selection effect so the "show" timer gets scheduled; then we wait
    // past the delay and render the settled state.
    spectator.detectChanges();
    await new Promise((resolve) => setTimeout(resolve, 200));
    spectator.detectChanges();
};

/** Every base type the New menu offers, as the server answers them for an admin. */
const ALL_ANSWERED_BASE_TYPES = [
    'CONTENT',
    'WIDGET',
    'FILEASSET',
    'DOTASSET',
    'PERSONA',
    'VANITY_URL',
    'KEY_VALUE',
    'HTMLPAGE'
];

/**
 * The New button itself, not its PrimeNG host: `[disabled]` lands on the inner `<button>`, which is
 * also the element a user would actually be unable to press.
 */
const addNewButton = (spectator: Spectator<DotContentDriveToolbarComponent>) =>
    spectator.query(byTestId('add-new-button'))?.querySelector('button');

/** The bar clears through the facade, so this is what the Clear all test asserts against. */
const clearFiltersSpy = vi.fn();

describe('DotContentDriveToolbarComponent', () => {
    let spectator: Spectator<DotContentDriveToolbarComponent>;
    let store: SpyObject<InstanceType<typeof DotContentDriveStore>>;

    // Real signals so the component's computeds re-run when they change
    const isTreeExpandedSignal = signal(false);
    const allSiteContentSelectedSignal = signal(false);
    const systemHostSelectedSignal = signal(false);
    // The toolbar reports a run by raising a status message rather than drawing it, so the spec owns
    // the service it pushes through.
    const messageServiceSpy = { add: vi.fn(), clear: vi.fn() };
    const filtersSignal = signal<DotContentDriveFilters>({});
    const selectedItemsSignal = signal<DotContentDriveItem[]>([]);
    const selectedNodeSignal = signal<
        { data?: { defaultBaseType?: string | null; permissions?: string[] } } | undefined
    >(undefined);
    const actionExecutionSignal = signal<DotContentDriveActionExecution | undefined>(undefined);
    const activeRunCountSignal = signal<number>(0);
    // How many of those runs lock the Action Center. Follows the count above unless a test says
    // otherwise, since only a backgrounded run tells them apart.
    const blockingRunCountOverride = signal<number | undefined>(undefined);
    // The field-filter chips read these through DOT_FIELD_FILTER_HOST, and the toolbar reads the
    // same pair off the store to render one chip per active field — so both point here.
    const userSearchableFieldsSignal = signal<DotCMSContentTypeField[]>([]);
    const userSearchableActiveSignal = signal<string[]>([]);
    const siteCanAddChildrenSignal = signal<boolean | undefined>(undefined);
    const viewTypeSignal = signal<DotContentDriveViewType>('list');
    // Bumped by the store when the user switches site (#38089).
    const siteSwitchCountSignal = signal(0);
    // The store's answer for each content type in the filter, which the Create <type> button
    // reads (#38089). Empty until a test answers.
    const contentTypeChecksSignal = signal<Record<string, DotContentTypeCheck>>({});
    // Answers the New menu's question of which base types the user has content types of (#38089).
    let availableBaseTypes$ = new Subject<string[]>();
    const getAvailableBaseTypes = vi.fn(() => availableBaseTypes$.asObservable());

    const createComponent = createComponentFactory({
        component: DotContentDriveToolbarComponent,
        providers: [
            // The shared filter chips reach the store through this seam rather than injecting it,
            // so the toolbar's graph needs it even though the toolbar itself does not inject it.
            {
                provide: DOT_FILTER_FACADE,
                useValue: {
                    getFilterValue: vi.fn(
                        (key: string): DotFilterValue | undefined => filtersSignal()[key]
                    ),
                    patchFilters: vi.fn(),
                    removeFilter: vi.fn(),
                    clearFilters: clearFiltersSpy,
                    // "Clear all" lives in the shared bar now and keys off this. In production the
                    // facade derives it from the same filters this suite already drives, so deriving
                    // it here too keeps these tests driving one value rather than two.
                    $hasNonDefaultFilters: computed(() => hasNonDefaultFilters(filtersSignal(), 1))
                } satisfies DotFilterFacade
            },
            // The "More" overflow's own seam. In production the shell provides it over the same
            // store methods this suite already mocks, so it is wired to them here too.
            {
                provide: DOT_FIELD_FILTER_HOST,
                useValue: {
                    $activeFields: userSearchableActiveSignal,
                    $fields: userSearchableFieldsSignal,
                    addField: vi.fn(),
                    setFields: vi.fn(),
                    clearFields: vi.fn()
                } satisfies DotFieldFilterHost
            },
            mockProvider(DotContentDriveStore, {
                isTreeExpanded: isTreeExpandedSignal,
                // The toolbar now renders from the visual (panel-aware) computed; reusing the same
                // signal keeps these tests driving one value, since they don't need to distinguish
                // the real preference from a panel-forced override.
                isTreeVisuallyExpanded: isTreeExpandedSignal,
                // The toggler disables itself while the side panel holds the tree collapsed.
                isTreeForceCollapsed: vi.fn().mockReturnValue(false),
                setIsTreeExpanded: vi.fn(),
                getFilterValue: vi.fn((key: string) => filtersSignal()[key]),
                patchFilters: vi.fn(),
                removeFilter: vi.fn(),
                clearFilters: vi.fn(),
                filters: filtersSignal,
                contentTypeChecks: contentTypeChecksSignal,
                ...mockSingleContentTypeSignals(filtersSignal, contentTypeChecksSignal),
                // The workflow filter chip renders for real and shows the store's schemes.
                workflowSchemes: signal([]),
                workflowSchemesStatus: signal(ComponentStatus.LOADED),
                setDialog: vi.fn(),
                selectedItems: selectedItemsSignal,
                selectedNode: selectedNodeSignal,
                userSearchableFields: userSearchableFieldsSignal,
                userSearchableActive: userSearchableActiveSignal,
                setUserSearchableFields: vi.fn(),
                addUserSearchableField: vi.fn(),
                clearUserSearchableFilters: vi.fn(),
                // The toolbar reads the *presentation* signals: only runs the rows cannot
                // speak for themselves, which today means an upload.
                toolbarRun: actionExecutionSignal,
                toolbarRunCount: activeRunCountSignal,
                toolbarBlockingRunCount: computed(
                    () => blockingRunCountOverride() ?? activeRunCountSignal()
                ),
                siteCanAddChildren: siteCanAddChildrenSignal,
                $allSiteContentSelected: allSiteContentSelectedSignal,
                $systemHostSelected: systemHostSelectedSignal,
                // Mirrors the store's own computed so the toolbar tests still drive the gate
                // through the signals it derives from, not through a hardcoded answer.
                $canAddChildren: computed(() => {
                    // All site content lands on the site root, so the site answers for it — and
                    // ahead of any node left over from before the tree selection was cleared.
                    if (allSiteContentSelectedSignal()) {
                        return siteCanAddChildrenSignal() !== false;
                    }

                    const permissions = selectedNodeSignal()?.data?.permissions;

                    if (!permissions?.length) {
                        return siteCanAddChildrenSignal() !== false;
                    }

                    return permissions.includes('CAN_ADD_CHILDREN');
                }),
                // Read by the Locale chip this toolbar renders: the store resolves the languages
                // once and seeds the environment default into the `languageId` filter.
                languages: signal(mockLocales),
                defaultLanguageId: vi.fn().mockReturnValue(1),
                viewType: viewTypeSignal,
                siteSwitchCount: siteSwitchCountSignal,
                setViewType: vi.fn(),
                // Read by the Export button this toolbar renders (#37900): whether the listing has
                // anything to export, and the request it exports.
                status: signal(DotContentDriveStatus.LOADED),
                items: signal<DotContentDriveItem[]>([]),
                pages: signal([DEFAULT_PAGE]),
                $request: signal({ assetPath: '//demo.dotcms.com/' }),
                // Selection mode sends the browsed site's identifier as `siteId`.
                currentSite: signal({ identifier: 'site-001', hostname: 'demo.dotcms.com' })
            }),
            mockProvider(DotWorkflowService, { getSteps: vi.fn(() => of([])) }),
            mockProvider(DotContentTypeService, {
                getContentTypes: vi.fn().mockReturnValue(of(MOCK_CONTENT_TYPES)),
                getContentTypesWithPagination: vi.fn().mockReturnValue(
                    of({
                        contentTypes: MOCK_CONTENT_TYPES,
                        pagination: {
                            currentPage: MOCK_CONTENT_TYPES.length,
                            totalEntries: MOCK_CONTENT_TYPES.length * 2,
                            totalPages: 1
                        }
                    })
                ),
                getAllContentTypes: vi.fn().mockReturnValue(of(MOCK_BASE_TYPES)),
                // The Export button fetches the one filtered type to rule out Forms.
                getContentType: vi.fn().mockReturnValue(of(MOCK_CONTENT_TYPES[0])),
                getAvailableBaseTypes
            }),
            mockProvider(DotContentDriveExportService, {
                export: vi.fn().mockReturnValue(EMPTY)
            }),
            // The real flag both Export buttons share, provided per test so an export a test leaves
            // running cannot disable the next test's buttons.
            DotContentDriveExportStateService,
            // That service reads the export selection limit (FR-004a). The testing backend never
            // answers, and a configuration read that never answers keeps the fixture unstable, so
            // `whenStable()` would hang: answer it with nothing configured.
            mockProvider(DotPropertiesService, {
                getKey: vi.fn().mockReturnValue(of(FEATURE_FLAG_NOT_FOUND))
            }),
            // The shared DotLanguageFilterComponent fetches the language list on init, so without
            // this the toolbar's render reaches for /api/v2/languages and the spec fails on a
            // NetworkError rather than on anything it is testing.
            mockProvider(DotLanguagesService, {
                get: vi.fn().mockReturnValue(of(mockLocales))
            }),
            mockProvider(DotHttpErrorManagerService),
            // Field-filter chips render inside the toolbar; provide their dependencies.
            mockProvider(DotTagsService, {
                getTagsPaginated: vi.fn().mockReturnValue(of({ entity: [] }))
            }),
            mockProvider(DotCategoriesService, {
                getChildrenPaginated: vi.fn().mockReturnValue(of({ entity: [] })),
                getCategoriesPaginated: vi.fn().mockReturnValue(of({ entity: [] })),
                getCategory: vi.fn().mockReturnValue(of(null))
            }),
            mockProvider(DotContentletService, {
                getContentletByInode: vi.fn().mockReturnValue(of(null))
            }),
            {
                provide: DotMessageService,
                // The one key with an argument the Create <type> tests read back formatted.
                useValue: new MockDotMessageService({
                    'content-drive.add-new.create-type': 'Create {0}',
                    'content-drive.add-new.single-entry': 'New {0}'
                })
            },
            // Needed once a selection exists: that mounts the workflow-actions child, which injects
            // both of these.
            mockProvider(MessageService, messageServiceSpy),
            mockProvider(DotContentDriveNavigationService, {
                editContent: vi.fn(),
                editPage: vi.fn(),
                createContent: vi.fn()
            }),
            // Paired with the testing backend: a real HttpClient in jsdom dials
            // localhost for every relative URL and the request dies with
            // "socket hang up", asynchronously — Jest dropped that, Vitest counts it.
            // Nothing asserts on these requests; they just must not leave the process.
            provideHttpClient(),
            provideHttpClientTesting()
        ],
        detectChanges: false
    });

    beforeEach(() => {
        messageServiceSpy.add.mockClear();
        messageServiceSpy.clear.mockClear();
        spectator = createComponent();
        store = spectator.inject(DotContentDriveStore, true);
        // The mock is shared by every test and clearAllMocks keeps a return value a test set, so
        // reset it here: otherwise a test's never-answering export leaks into the tests after it.
        spectator.inject(DotContentDriveExportService).export.mockReturnValue(EMPTY);
        spectator.detectChanges();
    });

    afterEach(() => {
        vi.clearAllMocks();
        // `clearAllMocks` resets call history but leaves a `vi.spyOn` implementation in place, so
        // a test that stubs `DotMessageService.get` to render real copy was leaking that stub into
        // every test after it. Restoring puts the shared key-echoing mock back.
        vi.restoreAllMocks();
        isTreeExpandedSignal.set(false);
        filtersSignal.set({});
        selectedItemsSignal.set([]);
        selectedNodeSignal.set(undefined);
        actionExecutionSignal.set(undefined);
        activeRunCountSignal.set(0);
        blockingRunCountOverride.set(undefined);
        viewTypeSignal.set('list');
        // Set by the creation-gate tests; left as they were, the next test starts in a folder
        // that refuses children, with the New button disabled.
        siteCanAddChildrenSignal.set(undefined);
        allSiteContentSelectedSignal.set(false);
        systemHostSelectedSignal.set(false);
        contentTypeChecksSignal.set({});
        availableBaseTypes$ = new Subject();
    });

    it('should render toolbar container', () => {
        const toolbar = spectator.query('p-toolbar');
        expect(toolbar).toBeTruthy();
    });

    it('should render the tree toggler', () => {
        const toggler = spectator.query('[data-testid="tree-toggler"]');
        expect(toggler).toBeTruthy();
    });

    it('should render the Add New button', async () => {
        // Wait for animation state to settle
        await new Promise((resolve) => setTimeout(resolve, 200));
        spectator.detectChanges();

        const button = spectator.query('[data-testid="add-new-button"]');
        expect(button).toBeTruthy();
    });

    it('should render grid layout with rows', () => {
        expect(spectator.query('.row-start-1.col-start-2')).toBeTruthy();
        expect(spectator.query('.row-start-2.col-start-2')).toBeTruthy();
    });

    it('should render the content type filter', () => {
        const field = spectator.query('[data-testid="content-type-filter"]');
        expect(field).toBeTruthy();
    });

    // The New menu and the upload dialog call the dotAsset base type "Asset"; the filter has to say
    // the same, through Content Drive's own label rather than the server's "DotAsset" (#38379).
    it("should name the dotAsset base type with Content Drive's own label in the type filter", () => {
        const chip = spectator.query(DotContentTypeFilterChipComponent);

        expect(chip?.$baseTypeLabels()).toEqual({
            DOTASSET: 'content-drive.base-type.dotasset'
        });
    });

    it('should render the search input', () => {
        const input = spectator.query('[data-testid="search-input"]');
        expect(input).toBeTruthy();
    });

    it('should render the language selector', () => {
        spectator.detectChanges();
        const selector = spectator.query('[data-testid="language-field"]');
        expect(selector).toBeTruthy();
    });

    describe('Tree toggler', () => {
        it('should render the tree toggler', () => {
            const toggler = spectator.query('[data-testid="tree-toggler"]');
            expect(toggler).toBeDefined();
        });

        it('should keep the tree toggler in place when the tree is expanded', () => {
            // The toggler used to collapse to nothing once the tree opened, handing over to a
            // second copy inside the sidebar. It now stays beside the search input in both states,
            // which is how UVE keeps its palette and quick-edit toggles in the toolbar.
            isTreeExpandedSignal.set(true);
            spectator.detectChanges();

            const toggler = spectator.query('[data-testid="tree-toggler"]') as HTMLElement;

            expect(toggler).toBeTruthy();
            expect(toggler.style.visibility).not.toBe('hidden');
            expect(toggler.style.opacity).not.toBe('0');
            expect(toggler.style.width).not.toBe('0px');
        });
    });

    describe('chip row', () => {
        // The full row exists in all site content, which is the only scope where the Show System
        // Host chip has anything to decide. Asserted there rather than lowered to five chips,
        // because what these guard is that every chip is present and correctly ordered when it
        // applies, not how many happen to apply in the default state.
        beforeEach(async () => {
            allSiteContentSelectedSignal.set(true);
            await settleToolbarAnimation(spectator);
        });

        afterEach(() => allSiteContentSelectedSignal.set(false));

        it('should render all six chips', () => {
            const chips = Array.from(spectator.element.querySelectorAll('[data-filter-chip]')).map(
                (element) => element.getAttribute('data-filter-chip')
            );

            expect(chips).toEqual([
                'contentType',
                'workflow',
                'status',
                'language',
                'fieldFilters'
            ]);
        });

        it('should present them in the canonical order', () => {
            // FR-007. The picker asserts the same thing against the same constant, which is what
            // makes "the two toolbars read as one" a claim a test can hold rather than a promise.
            const chips = Array.from(spectator.element.querySelectorAll('[data-filter-chip]')).map(
                (element) => element.getAttribute('data-filter-chip') as string
            );

            expect(isCanonicalChipOrder(chips)).toBe(true);
        });

        // FR-018 / SC-007: the parity the picker's toolbar is measured against. Asserted on both
        // surfaces against the same rule, so neither can drift into being mouse-only.
        it('should put every filter control in the tab order, in the order displayed', () => {
            const chips = Array.from(
                spectator.element.querySelectorAll<HTMLElement>('[data-filter-chip]')
            );

            // Five since the System Host toggle moved out of this row and into the scope bar,
            // where it sits beside the sentence describing what it does.
            expect(chips.length).toBe(5);
            chips.forEach((chip) => {
                const focusable = chip.matches('[tabindex]')
                    ? chip
                    : chip.querySelector<HTMLElement>('[tabindex], button');

                expect(focusable).toBeTruthy();
                expect(focusable?.getAttribute('tabindex')).not.toBe('-1');
            });
        });

        // The wiring half of bug 5: the rule lives in the shared chip, but it only fires if this
        // toolbar hands over the locale it re-seeds. Both halves are guarded separately because the
        // affordance was already lost once — when the adapter that computed it was deleted.
        it('should hand the seeded locale to the Locale chip', () => {
            const chip = spectator.query(DotLanguageFilterChipComponent);

            expect(chip?.$defaultLanguageId()).toBe(1);
        });

        it('should withhold the Locale X while the seeded locale is the only selection', () => {
            filtersSignal.set({ languageId: ['1'] });
            spectator.detectChanges();

            // Clearing it would re-seed the same value through `withFilterDefaults`, so the X
            // would cost the editor their page and change nothing else.
            expect(
                spectator
                    .query('[data-testid="language-chip"]')
                    ?.querySelector('[data-testid="chip-remove"]')
            ).toBeNull();
        });

        it('should offer the Locale X once a non-seeded locale is selected', () => {
            filtersSignal.set({ languageId: ['2'] });
            spectator.detectChanges();

            expect(
                spectator
                    .query('[data-testid="language-chip"]')
                    ?.querySelector('[data-testid="chip-remove"]')
            ).toBeTruthy();
        });

        it('should open a filter panel from the keyboard alone', () => {
            const chip = spectator.query('[data-testid="content-type-filter-chip"]') as HTMLElement;

            chip.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true }));
            spectator.detectChanges();

            expect(
                spectator.query('.p-popover, [data-pc-name="popover"]', { root: true })
            ).toBeTruthy();
        });
    });

    describe('Clear all button', () => {
        it('should not render when no filters are applied', () => {
            expect(spectator.query('[data-testid="clear-all-filters"]')).toBeNull();
        });

        it('should not render when only the seeded defaults are set', () => {
            // The default language and the shared-assets toggle are always present, so counting
            // filter keys would leave this button on screen permanently.
            filtersSignal.set({ languageId: ['1'], sharedAssets: 'true' });
            spectator.detectChanges();

            expect(spectator.query('[data-testid="clear-all-filters"]')).toBeNull();
        });

        it('should render once shared assets are turned off', () => {
            filtersSignal.set({ languageId: ['1'], sharedAssets: 'false' });
            spectator.detectChanges();

            expect(spectator.query('[data-testid="clear-all-filters"]')).toBeTruthy();
        });

        it('should render once a non-default language is picked', () => {
            filtersSignal.set({ languageId: ['2'], sharedAssets: 'true' });
            spectator.detectChanges();

            expect(spectator.query('[data-testid="clear-all-filters"]')).toBeTruthy();
        });

        it('should render when at least one filter is applied', () => {
            filtersSignal.set({ contentType: ['Blog'] });
            spectator.detectChanges();

            expect(spectator.query('[data-testid="clear-all-filters"]')).toBeTruthy();
        });

        it('should clear through the facade when clicked', () => {
            filtersSignal.set({ contentType: ['Blog'] });
            spectator.detectChanges();

            const clearButton = spectator
                .query('[data-testid="clear-all-filters"]')
                ?.querySelector('button');
            spectator.click(clearButton as HTMLElement);

            expect(clearFiltersSpy).toHaveBeenCalled();
        });
    });

    describe('$items', () => {
        // The toolbar asks on opening (FR-013); answer with every base type, as for an admin.
        beforeEach(() => {
            availableBaseTypes$.next(ALL_ANSWERED_BASE_TYPES);
            spectator.detectChanges();
        });

        it('should open the content type selector for "All Content Types"', () => {
            const items = spectator.component.$items();

            const allContentTypesItem = items.find(
                (item) => item.label === 'content-drive.add-new.all-content-types'
            );

            expect(allContentTypesItem).toBeTruthy();

            allContentTypesItem?.command?.({});

            expect(store.setDialog).toHaveBeenCalledWith({
                type: DIALOG_TYPE.CONTENT_TYPE_SELECTOR,
                header: 'content-drive.dialog.content-type-selector.header',
                payload: { listType: DotUVEPaletteListTypes.ALL_CONTENT_TYPES }
            });
        });

        it('should NOT render the removed "Asset" menu item', () => {
            const items = spectator.component.$items();

            const assetItem = items.find(
                (item) => item.label === 'content-drive.add-new.context-menu.asset'
            );

            expect(assetItem).toBeUndefined();
        });

        it.each([
            {
                labelKey: 'content-drive.base-type.content',
                listType: DotUVEPaletteListTypes.ALL_CONTENT
            },
            {
                labelKey: 'content-drive.base-type.widget',
                listType: DotUVEPaletteListTypes.ALL_WIDGET
            },
            {
                labelKey: 'content-drive.base-type.fileasset',
                listType: DotUVEPaletteListTypes.ALL_FILEASSET
            },
            {
                labelKey: 'content-drive.base-type.dotasset',
                listType: DotUVEPaletteListTypes.ALL_DOTASSET
            },
            {
                labelKey: 'content-drive.base-type.persona',
                listType: DotUVEPaletteListTypes.ALL_PERSONA
            },
            {
                labelKey: 'content-drive.base-type.vanity_url',
                listType: DotUVEPaletteListTypes.ALL_VANITY_URL
            },
            {
                labelKey: 'content-drive.base-type.key_value',
                listType: DotUVEPaletteListTypes.ALL_KEY_VALUE
            },
            {
                labelKey: 'content-drive.base-type.htmlpage',
                listType: DotUVEPaletteListTypes.ALL_HTMLPAGE
            }
        ])(
            'should open the content type selector for base type "$labelKey" with listType "$listType"',
            ({ labelKey, listType }) => {
                const items = spectator.component.$items();

                const baseTypeItem = items.find((item) => item.label === labelKey);

                expect(baseTypeItem).toBeTruthy();

                baseTypeItem?.command?.({});

                expect(store.setDialog).toHaveBeenCalledWith({
                    type: DIALOG_TYPE.CONTENT_TYPE_SELECTOR,
                    header: 'content-drive.dialog.content-type-selector.header',
                    payload: { listType }
                });
            }
        );

        it('should call setDialog for folders', () => {
            const items = spectator.component.$items();

            const foldersItem = items.find(
                (item) => item.label == 'content-drive.add-new.context-menu.folder'
            );

            foldersItem?.command({});

            expect(store.setDialog).toHaveBeenCalledWith({
                type: DIALOG_TYPE.FOLDER,
                header: 'content-drive.dialog.folder.header'
            });
        });
    });

    describe('Upload button', () => {
        const uploadLabel = () =>
            spectator
                .query(byTestId('upload-asset-button'))
                ?.querySelector('.p-button-label')
                ?.textContent?.trim();

        it('should render the upload button when no items are selected', async () => {
            await settleToolbarAnimation(spectator);

            expect(spectator.query(byTestId('upload-asset-button'))).toBeTruthy();
        });

        it('should label the button "Upload" when the current folder has no preference', async () => {
            selectedNodeSignal.set({ data: {} });
            spectator.detectChanges();
            await settleToolbarAnimation(spectator);

            expect(uploadLabel()).toBe('content-drive.upload');
        });

        it('should label the button "Upload Asset" when the folder defaults to Assets', async () => {
            selectedNodeSignal.set({ data: { defaultBaseType: 'DOTASSET' } });
            spectator.detectChanges();
            await settleToolbarAnimation(spectator);

            expect(uploadLabel()).toBe('content-drive.upload-asset');
        });

        it('should label the button "Upload File" when the folder defaults to Files', async () => {
            selectedNodeSignal.set({ data: { defaultBaseType: 'FILEASSET' } });
            spectator.detectChanges();
            await settleToolbarAnimation(spectator);

            expect(uploadLabel()).toBe('content-drive.upload-file');
        });

        it('should emit upload when the upload button is clicked', async () => {
            await settleToolbarAnimation(spectator);

            const emitSpy = vi.fn();
            spectator.component.$upload.subscribe(emitSpy);

            const uploadButton = spectator
                .query(byTestId('upload-asset-button'))
                ?.querySelector('button');
            spectator.click(uploadButton as HTMLElement);

            expect(emitSpy).toHaveBeenCalledTimes(1);
        });

        // Hiding is synchronous: the selection effect sets `addNewButton: false` immediately, so
        // a single detectChanges() removes the button. We deliberately assert before the delayed
        // workflow-actions transition fires — mounting that child pulls in providers (MessageService)
        // outside this toolbar unit test's scope.
        it('should hide the upload button when a single item is selected', async () => {
            await settleToolbarAnimation(spectator);
            expect(spectator.query(byTestId('upload-asset-button'))).toBeTruthy();

            selectedItemsSignal.set([MOCK_ITEMS[0]]);
            spectator.detectChanges();

            expect(spectator.query(byTestId('upload-asset-button'))).toBeNull();
        });

        it('should hide the upload button when multiple items are selected', async () => {
            await settleToolbarAnimation(spectator);
            expect(spectator.query(byTestId('upload-asset-button'))).toBeTruthy();

            selectedItemsSignal.set([MOCK_ITEMS[0], MOCK_ITEMS[1]]);
            spectator.detectChanges();

            expect(spectator.query(byTestId('upload-asset-button'))).toBeNull();
        });

        it('should hide the upload button alongside the "Add New" button on selection', async () => {
            await settleToolbarAnimation(spectator);
            expect(spectator.query(byTestId('upload-asset-button'))).toBeTruthy();
            expect(spectator.query(byTestId('add-new-button'))).toBeTruthy();

            selectedItemsSignal.set([MOCK_ITEMS[0]]);
            spectator.detectChanges();

            expect(spectator.query(byTestId('upload-asset-button'))).toBeNull();
            expect(spectator.query(byTestId('add-new-button'))).toBeNull();
        });

        it('should show the upload button again when the selection is cleared', async () => {
            selectedItemsSignal.set([MOCK_ITEMS[0]]);
            spectator.detectChanges();
            expect(spectator.query(byTestId('upload-asset-button'))).toBeNull();

            selectedItemsSignal.set([]);
            await settleToolbarAnimation(spectator);

            expect(spectator.query(byTestId('upload-asset-button'))).toBeTruthy();
        });
    });

    describe('Export button (#37900)', () => {
        it('should sit in the Upload / Add New block when nothing is selected', async () => {
            await settleToolbarAnimation(spectator);

            // The block is the row Upload and Add New share: the parent of the Upload button and the Add New wrapper.
            const block = spectator.query(byTestId('upload-asset-button'))?.parentElement;
            const exportButton = spectator.query(byTestId('export-button'));

            expect(block).toBeTruthy();
            expect(block?.contains(spectator.query(byTestId('add-new-tooltip')))).toBe(true);
            expect(exportButton).toBeTruthy();
            expect(block?.contains(exportButton)).toBe(true);
            // FR-035: first in the block, right before Upload, as it is in selection mode.
            expect(block?.firstElementChild).toBe(exportButton);
            expect(exportButton?.nextElementSibling).toBe(
                spectator.query(byTestId('upload-asset-button'))
            );
        });

        // Selection mode (US2, FR-035): Upload and Add New are hidden while anything is selected,
        // so the button moves to the selection block, and it is first there as it is in the
        // creation block: before the workflow actions and the Workflow Center button.
        // The button changes mode with the rest of the toolbar, not ahead of it: switching to
        // "Export selected" while Upload and New were still leaving made the row jump twice.
        it('should not switch to selection mode before the selection actions show', async () => {
            await settleToolbarAnimation(spectator);

            selectedItemsSignal.set([MOCK_ITEMS[0]]);
            spectator.detectChanges();

            expect(spectator.query(byTestId('workflow-actions'))).toBeNull();
            expect(spectator.query(byTestId('content-drive-export-button'))).toBeNull();

            await settleToolbarAnimation(spectator);

            expect(spectator.query(byTestId('workflow-actions'))).toBeTruthy();
            expect(spectator.query(byTestId('content-drive-export-button'))).toBeTruthy();
        });

        it('should be the first element of the selection block, before the workflow actions', async () => {
            selectedItemsSignal.set([MOCK_ITEMS[0], MOCK_ITEMS[1]]);
            await settleToolbarAnimation(spectator);

            // The block is the row the workflow actions sit in.
            const block = spectator.query(byTestId('workflow-actions'))?.parentElement;
            const actionCenterButton = spectator.query(byTestId('action-center-button'));
            const exportButtons = spectator.queryAll(byTestId('export-button'));
            const exportButton = exportButtons[0];

            expect(block).toBeTruthy();
            expect(actionCenterButton).toBeTruthy();
            expect(exportButtons).toHaveLength(1);
            expect(exportButton.parentElement).toBe(block);
            expect(block?.firstElementChild).toBe(exportButton);
            expect(exportButton.nextElementSibling).toBe(
                spectator.query(byTestId('workflow-actions'))
            );
            expect(block?.lastElementChild).toBe(actionCenterButton);
            // The creation block is gone, so the button cannot be sitting in it.
            expect(spectator.query(byTestId('upload-asset-button'))).toBeNull();
        });

        it('should stay first in the selection block when the Workflow Center button is not shown', async () => {
            await settleToolbarAnimation(spectator);
            // The Workflow Center button shows whenever anything is selected, so the selection
            // block without it is reached by showing the block over an empty selection. This
            // catches an Export button placed inside the Workflow Center button's `@if`.
            spectator.component.$animationState.set({
                addNewButton: false,
                workflowActions: true
            });
            spectator.detectChanges();

            const workflowActions = spectator.query(byTestId('workflow-actions'));
            const block = workflowActions?.parentElement;
            const exportButtons = spectator.queryAll(byTestId('export-button'));
            const exportButton = exportButtons[0];

            expect(block).toBeTruthy();
            expect(spectator.query(byTestId('action-center-button'))).toBeNull();
            expect(exportButtons).toHaveLength(1);
            expect(exportButton.parentElement).toBe(block);
            expect(block?.firstElementChild).toBe(exportButton);
            expect(exportButton.nextElementSibling).toBe(workflowActions);
        });

        // Changing the selection switches the one Export button between its modes while an export
        // may still be running; it must not start a second export until the first ends (#37900
        // T106, FR-036, US1 scenario 10).
        describe('while an export runs and the selection changes', () => {
            let answer: Subject<DotContentDriveExportResult>;
            let exportService: SpyObject<DotContentDriveExportService>;

            /** The native button of the Export button showing now: the toolbar shows one at a time. */
            const exportButton = () =>
                spectator
                    .query(byTestId('content-drive-export-button'))
                    ?.querySelector('button') as HTMLButtonElement | null;

            /** Settles the toolbar and the Export button. */
            const settle = async () => {
                await settleToolbarAnimation(spectator);
                await spectator.fixture.whenStable();
                spectator.detectChanges();
            };

            /** Checks the Export button showing now knows an export runs: it cannot be clicked. */
            const expectExportBlocked = () => {
                expect(exportButton()).toBeTruthy();
                expect(exportButton()?.disabled).toBe(true);
            };

            beforeEach(() => {
                // Filtered to one non-Form type the store has answered for, so the button shows
                // with nothing selected too.
                filtersSignal.set({ contentType: [MOCK_CONTENT_TYPES[0].variable] });
                contentTypeChecksSignal.set({
                    [MOCK_CONTENT_TYPES[0].variable]: {
                        status: DOT_CONTENT_TYPE_CHECK_STATUS.FOUND,
                        contentType: MOCK_CONTENT_TYPES[0],
                        permissions: []
                    }
                });
                exportService = spectator.inject(DotContentDriveExportService);
                answer = new Subject<DotContentDriveExportResult>();
                exportService.export.mockReturnValue(answer);
            });

            it('should block the button beside the workflow actions when something is selected', async () => {
                await settle();
                expect(exportButton()?.disabled).toBe(false);
                spectator.click(exportButton() as HTMLElement);

                selectedItemsSignal.set([MOCK_ITEMS[0]]);
                await settle();

                expect(spectator.query(byTestId('workflow-actions'))).toBeTruthy();
                expectExportBlocked();

                spectator.click(exportButton() as HTMLElement);

                expect(exportService.export).toHaveBeenCalledTimes(1);
            });

            it('should block the button in the Upload / Add New block when the selection is cleared', async () => {
                selectedItemsSignal.set([MOCK_ITEMS[0]]);
                await settle();
                expect(exportButton()?.disabled).toBe(false);
                spectator.click(exportButton() as HTMLElement);

                selectedItemsSignal.set([]);
                await settle();

                expect(spectator.query(byTestId('upload-asset-button'))).toBeTruthy();
                expectExportBlocked();

                spectator.click(exportButton() as HTMLElement);

                expect(exportService.export).toHaveBeenCalledTimes(1);
            });

            it('should enable the button again once the export ends', async () => {
                await settle();
                spectator.click(exportButton() as HTMLElement);
                selectedItemsSignal.set([MOCK_ITEMS[0]]);
                await settle();
                expectExportBlocked();

                answer.next({ kind: 'empty' });
                answer.complete();
                spectator.detectChanges();

                expect(exportButton()?.disabled).toBe(false);
            });
        });
    });

    describe('Workflow Center button', () => {
        it('should not offer it with no selection', async () => {
            selectedItemsSignal.set([]);
            await settleToolbarAnimation(spectator);

            expect(spectator.query(byTestId('action-center-button'))).toBeNull();
        });

        it('should offer it from the first selected contentlet', async () => {
            selectedItemsSignal.set([MOCK_ITEMS[0]]);
            await settleToolbarAnimation(spectator);

            expect(spectator.query(byTestId('action-center-button'))).toBeTruthy();
        });

        it('should keep the workflow action buttons alongside it', async () => {
            selectedItemsSignal.set([MOCK_ITEMS[0], MOCK_ITEMS[1]]);
            await settleToolbarAnimation(spectator);

            // The two are offered together, not one instead of the other.
            expect(spectator.query(byTestId('action-center-button'))).toBeTruthy();
            expect(spectator.query(byTestId('workflow-actions'))).toBeTruthy();
        });

        it('should offer it for a folder-only selection', async () => {
            // Add to Bundle and Push Publish both take a folder identifier, so a folder-only
            // selection has something to act on even though the rest of the actions do not apply.
            selectedItemsSignal.set([
                { type: 'folder', identifier: 'f1' } as unknown as DotContentDriveItem
            ]);
            await settleToolbarAnimation(spectator);

            expect(spectator.query(byTestId('action-center-button'))).toBeTruthy();
        });

        it('should not offer it for an empty selection', async () => {
            selectedItemsSignal.set([]);
            await settleToolbarAnimation(spectator);

            expect(spectator.query(byTestId('action-center-button'))).toBeNull();
        });

        it('should open the ACTION_CENTER dialog when clicked', async () => {
            selectedItemsSignal.set([MOCK_ITEMS[0]]);
            await settleToolbarAnimation(spectator);

            spectator.click(byTestId('action-center-button'));

            expect(store.setDialog).toHaveBeenCalledWith({
                type: DIALOG_TYPE.ACTION_CENTER,
                header: 'content-drive.action-center.header'
            });
        });

        it('should be disabled while an action is running', async () => {
            // Reopening mid-run gives a dialog with every row greyed out that then closes itself
            // when the run settles. Refusing to open it is the honest version of that state.
            selectedItemsSignal.set([MOCK_ITEMS[0]]);
            activeRunCountSignal.set(1);
            actionExecutionSignal.set({
                total: 3,
                labelKey: 'content-drive.upload.indicator'
            });
            await settleToolbarAnimation(spectator);

            const button = spectator
                .query(byTestId('action-center-button'))
                ?.querySelector('button');

            expect(button?.disabled).toBe(true);
        });

        it('should stay available while only a background run is in flight', async () => {
            // A folder duplicate is reported on the indicator but leaves everything usable, so
            // the Action Center is not refused while it runs.
            selectedItemsSignal.set([MOCK_ITEMS[0]]);
            activeRunCountSignal.set(1);
            blockingRunCountOverride.set(0);
            await settleToolbarAnimation(spectator);

            const button = spectator
                .query(byTestId('action-center-button'))
                ?.querySelector('button');

            expect(button?.disabled).toBe(false);
            expect(spectator.component.$actionCenterTooltip()).toBe('');
        });

        it('should stay disabled when several actions are running at once', async () => {
            // `toolbarRun` names a run only when there is exactly one: with several it is
            // deliberately undefined so the indicator falls back to a count rather than naming one
            // arbitrarily. Gating on its truthiness therefore un-gated the button exactly when the
            // most was happening — and this branch makes that reachable, because a backgrounded
            // upload outlives its request and can sit alongside a second run.
            selectedItemsSignal.set([MOCK_ITEMS[0]]);
            activeRunCountSignal.set(2);
            actionExecutionSignal.set(undefined);
            await settleToolbarAnimation(spectator);

            const button = spectator
                .query(byTestId('action-center-button'))
                ?.querySelector('button');

            expect(button?.disabled).toBe(true);
        });

        it('should still explain itself when several actions are running at once', async () => {
            // The tooltip is the only thing that says why the button cannot be used, so it has to
            // survive the same case rather than going quiet when there is more to explain.
            selectedItemsSignal.set([MOCK_ITEMS[0]]);
            activeRunCountSignal.set(2);
            actionExecutionSignal.set(undefined);
            await settleToolbarAnimation(spectator);

            expect(spectator.component.$actionCenterTooltip()).toBe(
                'content-drive.action-center.busy'
            );
        });

        it('should explain why it is disabled while an action is running', async () => {
            selectedItemsSignal.set([MOCK_ITEMS[0]]);
            activeRunCountSignal.set(1);
            actionExecutionSignal.set({
                total: 3,
                labelKey: 'content-drive.upload.indicator'
            });
            await settleToolbarAnimation(spectator);

            expect(spectator.component.$actionCenterTooltip()).toBe(
                'content-drive.action-center.busy'
            );
        });

        it('should carry no tooltip when nothing is running', async () => {
            selectedItemsSignal.set([MOCK_ITEMS[0]]);
            await settleToolbarAnimation(spectator);

            expect(spectator.component.$actionCenterTooltip()).toBe('');
        });

        it('should not open the dialog while an action is running', async () => {
            selectedItemsSignal.set([MOCK_ITEMS[0]]);
            activeRunCountSignal.set(1);
            actionExecutionSignal.set({
                total: 3,
                labelKey: 'content-drive.upload.indicator'
            });
            await settleToolbarAnimation(spectator);

            // Guards the handler too: a disabled attribute alone would leave the store reachable.
            spectator.component['onOpenActionCenter']();

            expect(store.setDialog).not.toHaveBeenCalled();
        });

        it('should become available again once the run settles', async () => {
            selectedItemsSignal.set([MOCK_ITEMS[0]]);
            activeRunCountSignal.set(1);
            actionExecutionSignal.set({
                total: 3,
                labelKey: 'content-drive.upload.indicator'
            });
            await settleToolbarAnimation(spectator);

            // A settled run leaves neither a name nor a count. Clearing only the name described a
            // state the store cannot be in, and passed only while the gate read the name.
            actionExecutionSignal.set(undefined);
            activeRunCountSignal.set(0);
            spectator.detectChanges();

            const button = spectator
                .query(byTestId('action-center-button'))
                ?.querySelector('button');

            expect(button?.disabled).toBe(false);
        });
    });

    describe('field-filter chips', () => {
        it('should render a chip only for active variables resolved against loaded fields', () => {
            store.userSearchableFields.set([
                createFakeTextField({ variable: 'body', name: 'Body' })
            ]);
            // 'ghost' has no matching loaded field (the URL-restore / stale case) and must be dropped.
            store.userSearchableActive.set(['body', 'ghost']);
            spectator.detectChanges();

            expect(spectator.component.$activeFieldFilters().map((f) => f.variable)).toEqual([
                'body'
            ]);
            expect(spectator.query(byTestId('field-filter-chip-body'))).toBeTruthy();
            expect(spectator.query(byTestId('field-filter-chip-ghost'))).toBeNull();
        });
    });

    describe('creating in a folder that refuses children', () => {
        // Both creation paths enforce CAN_ADD_CHILDREN on the destination folder server-side:
        // FolderAPIImpl:673 for a folder. An upload is NOT refused server-side — the contentlet
        // checkin path does not check this permission — so the gate is there to keep one route into
        // a folder from quietly allowing what creating a folder forbids.
        const withPermissions = async (permissions: string[]) => {
            selectedNodeSignal.set({ data: { permissions } });
            await settleToolbarAnimation(spectator);
        };

        // Asserted on the rendered button, not on the component's protected signal (PR #38054
        // review): the signal is an implementation detail, the disabled control is the behavior.
        it('should disable Add New without CAN_ADD_CHILDREN', async () => {
            await withPermissions(['READ', 'EDIT']);

            expect(spectator.query(byTestId('upload-asset-button'))).toBeTruthy();
            expect(addNewButton(spectator)?.disabled).toBe(true);
        });

        it('should enable Add New when the folder accepts children', async () => {
            await withPermissions(['READ', 'EDIT', 'CAN_ADD_CHILDREN']);

            expect(addNewButton(spectator)?.disabled).toBe(false);
        });

        // #37896: Upload now also holds "Import CSV", and an import places rows by its CSV, not in
        // this folder, so Upload is offered whatever the folder allows. Which upload types it then
        // lists is the shell's call (see the shell's Upload menu tests).
        it('should keep Upload enabled without CAN_ADD_CHILDREN', async () => {
            await withPermissions(['READ', 'EDIT']);

            const upload = spectator
                .query(byTestId('upload-asset-button'))
                ?.querySelector('button');

            expect(upload?.disabled).toBe(false);
        });

        it('should not explain Upload with the add-children tooltip', async () => {
            await withPermissions(['READ', 'EDIT']);

            expect(spectator.query(byTestId('upload-asset-tooltip'))).toBeNull();
        });

        // All site content spans every folder in the site, which for a while was read as "there is
        // nowhere to put anything" and closed the affordances. It now behaves as the site root
        // does: content added here lands on the site, and the indicator names the site so the
        // author can see where it went.
        describe('in all site content', () => {
            afterEach(() => allSiteContentSelectedSignal.set(false));

            it('should allow creation where the site accepts children', async () => {
                siteCanAddChildrenSignal.set(true);
                allSiteContentSelectedSignal.set(true);
                await settleToolbarAnimation(spectator);

                expect(addNewButton(spectator)?.disabled).toBe(false);
            });

            it('should refuse creation where the site refuses children', async () => {
                // A permission answer again, and about the site the content would land on. The
                // scope stopped being a reason of its own.
                siteCanAddChildrenSignal.set(false);
                allSiteContentSelectedSignal.set(true);
                await settleToolbarAnimation(spectator);

                expect(addNewButton(spectator)?.disabled).toBe(true);
            });

            it('should blame permissions, since the scope is no longer a reason', async () => {
                siteCanAddChildrenSignal.set(false);
                allSiteContentSelectedSignal.set(true);
                await settleToolbarAnimation(spectator);

                // Read off the Tooltip directive rather than the component: the `read` overload
                // takes a plain selector, not byTestId's DOMSelector.
                const tooltip = spectator.query('[data-testid="add-new-tooltip"]', {
                    read: Tooltip
                });

                expect(tooltip?.content).toBe('content-drive.add-new.no-add-children');
            });
        });

        // The site root: the parent is the host, not a folder, so the tree's site node carries no
        // permissions and the answer comes from the store's own lookup on the site instead.
        describe('at the site root', () => {
            const atRootWithSite = async (canAdd: boolean | undefined) => {
                siteCanAddChildrenSignal.set(canAdd);
                await withPermissions([]);
            };

            it('should refuse creation when the site root refuses children', async () => {
                await atRootWithSite(false);

                expect(addNewButton(spectator)?.disabled).toBe(true);
            });

            it('should allow creation when the site root accepts children', async () => {
                await atRootWithSite(true);

                expect(addNewButton(spectator)?.disabled).toBe(false);
            });

            // Optimistic while in flight, so the buttons do not start disabled and then flip on for
            // the common case. The server still refuses the write if the guess was wrong.
            it('should allow creation while the site lookup is still in flight', async () => {
                await atRootWithSite(undefined);

                expect(addNewButton(spectator)?.disabled).toBe(false);
            });

            // A folder's own permissions are the more specific answer and must win: the root can
            // refuse children while a folder inside it accepts them.
            it('should prefer the folder permissions over the site answer', async () => {
                siteCanAddChildrenSignal.set(false);
                await withPermissions(['READ', 'CAN_ADD_CHILDREN']);

                expect(addNewButton(spectator)?.disabled).toBe(false);
            });
        });

        it('should say why the buttons are off', async () => {
            await withPermissions(['READ']);

            const tooltip = spectator.query('[data-testid="add-new-tooltip"]', { read: Tooltip });

            expect(tooltip?.content).toBe('content-drive.add-new.no-add-children');
        });

        // A disabled button computes `pointer-events: none`, so a tooltip bound to it would never
        // fire. It has to hang off a wrapper that can still receive the hover.
        it('should hang the tooltip off a wrapper, not the disabled button', async () => {
            await withPermissions(['READ']);

            const wrapper = spectator.query(byTestId('add-new-tooltip'));
            const button = spectator.query(byTestId('add-new-button'));

            expect(wrapper).toBeTruthy();
            expect(wrapper?.contains(button)).toBe(true);
        });

        it('should carry no tooltip when creation is allowed', async () => {
            await withPermissions(['CAN_ADD_CHILDREN']);

            const tooltip = spectator.query('[data-testid="add-new-tooltip"]', { read: Tooltip });

            expect(tooltip?.content).toBe('');
        });
    });

    /**
     * With exactly one content type in the filter, the button creates that type straight away
     * (#38089, User Story 3, FR-009, FR-010).
     */
    describe('Create <type> button', () => {
        const BLOG = { id: 'ct-blog', variable: 'blog', name: 'Blog' } as DotCMSContentType;

        const tooltip = () =>
            spectator.query('[data-testid="add-new-tooltip"]', { read: Tooltip })?.content;

        /** Selects one content type and lets the toolbar settle on its button. */
        const selectOneType = async (variable = 'blog') => {
            filtersSignal.set({ contentType: [variable] });
            await settleToolbarAnimation(spectator);
        };

        const answer = async (permissions: string[]) => {
            contentTypeChecksSignal.set({
                blog: {
                    status: DOT_CONTENT_TYPE_CHECK_STATUS.FOUND,
                    contentType: BLOG,
                    permissions
                }
            });
            await settleToolbarAnimation(spectator);
        };

        it('should show loading, without the type name, and refuse clicks while it asks', async () => {
            await selectOneType();

            const host = spectator.query(byTestId('add-new-button'));
            expect(host?.textContent).not.toContain('Blog');
            expect(addNewButton(spectator)?.disabled).toBe(true);
            // A CSS selector, since Spectator applies `read` to it and not to `byTestId`.
            const button = spectator.query('[data-testid="add-new-button"]', { read: Button });
            expect(button?.loading).toBe(true);
        });

        it('should read "Create <name>" and create that type on click when the user can write it', async () => {
            await selectOneType();
            await answer([UserPermissions.READ, UserPermissions.WRITE]);

            const button = addNewButton(spectator) as HTMLButtonElement;
            expect(button.textContent).toContain('Create Blog');
            expect(button.disabled).toBe(false);

            spectator.click(button);
            spectator.detectChanges();

            expect(
                spectator.inject(DotContentDriveNavigationService).createContent
            ).toHaveBeenCalledWith('blog');
            // The New menu is not offered in this mode.
            expect(spectator.query(Menu)?.visible).toBeFalsy();
        });

        it('should be disabled, saying why, when the user cannot create content of the type', async () => {
            await selectOneType();
            await answer([UserPermissions.READ]);

            expect(addNewButton(spectator)?.textContent).toContain('Create Blog');
            expect(addNewButton(spectator)?.disabled).toBe(true);
            expect(tooltip()).toBe('content-drive.add-new.no-create-permission');
        });

        it("should give the location's reason when the location also refuses new content", async () => {
            selectedNodeSignal.set({ data: { permissions: [UserPermissions.READ] } });
            await selectOneType();
            await answer([UserPermissions.READ]);

            expect(addNewButton(spectator)?.disabled).toBe(true);
            expect(tooltip()).toBe('content-drive.add-new.no-add-children');
        });

        it('should be disabled by the location alone even when the user can write the type', async () => {
            selectedNodeSignal.set({ data: { permissions: [UserPermissions.READ] } });
            await selectOneType();
            await answer([UserPermissions.READ, UserPermissions.WRITE]);

            expect(addNewButton(spectator)?.disabled).toBe(true);
            expect(tooltip()).toBe('content-drive.add-new.no-add-children');
        });

        it('should fall back to an enabled New button and its menu when the check fails', async () => {
            await selectOneType();
            contentTypeChecksSignal.set({ blog: { status: DOT_CONTENT_TYPE_CHECK_STATUS.FAILED } });
            await settleToolbarAnimation(spectator);

            const button = addNewButton(spectator) as HTMLButtonElement;
            expect(button.textContent).not.toContain('Blog');
            expect(button.disabled).toBe(false);

            spectator.click(button);
            spectator.detectChanges();

            expect(spectator.query(Menu)?.visible).toBe(true);
            expect(
                spectator.inject(DotContentDriveNavigationService).createContent
            ).not.toHaveBeenCalled();
        });

        it.each([
            ['no content type', {}],
            ['two content types', { contentType: ['blog', 'news'] }]
        ])('should keep the New button and menu with %s selected', async (_case, filters) => {
            filtersSignal.set(filters);
            await settleToolbarAnimation(spectator);

            const button = addNewButton(spectator) as HTMLButtonElement;
            spectator.click(button);
            spectator.detectChanges();

            expect(spectator.query(Menu)?.visible).toBe(true);
        });

        it('should keep "Create <name>" when the site changes with the same type selected', async () => {
            await selectOneType();
            await answer([UserPermissions.READ, UserPermissions.WRITE]);

            siteSwitchCountSignal.update((count) => count + 1);
            filtersSignal.set({ contentType: ['blog'] });
            await settleToolbarAnimation(spectator);

            expect(addNewButton(spectator)?.textContent).toContain('Create Blog');
        });
    });

    /**
     * The New menu asks, each time it opens, which base types the user has content types of, and
     * offers only those (#38089, User Story 4, FR-012 to FR-014).
     */
    describe('New menu: only base types the user can use', () => {
        const ALL_BASE_TYPE_KEYS = [
            'content-drive.base-type.content',
            'content-drive.base-type.widget',
            'content-drive.base-type.fileasset',
            'content-drive.base-type.dotasset',
            'content-drive.base-type.persona',
            'content-drive.base-type.vanity_url',
            'content-drive.base-type.key_value',
            'content-drive.base-type.htmlpage'
        ];

        const labels = () =>
            spectator.component
                .$items()
                .filter((item) => !item.separator)
                .map((item) => item.label);

        const item = (label: string) =>
            spectator.component.$items().find((entry) => entry.label === label);

        const openMenu = async () => {
            await settleToolbarAnimation(spectator);
            spectator.click(addNewButton(spectator) as HTMLElement);
            spectator.detectChanges();
        };

        it('should ask once when the toolbar opens, not again each time the menu opens', async () => {
            // The button's label depends on the answer, so it is known before any click (FR-013).
            expect(getAvailableBaseTypes).toHaveBeenCalledTimes(1);

            await openMenu();
            // Closed, then opened again.
            spectator.click(addNewButton(spectator) as HTMLElement);
            spectator.click(addNewButton(spectator) as HTMLElement);
            spectator.detectChanges();

            expect(getAvailableBaseTypes).toHaveBeenCalledTimes(1);
        });

        it('should ask again on each site switch', () => {
            siteSwitchCountSignal.update((count) => count + 1);
            spectator.detectChanges();

            expect(getAvailableBaseTypes).toHaveBeenCalledTimes(2);
        });

        it('should drop "All Content Types" when only one base type is in the answer', async () => {
            // It would open the same list as the one base type entry (FR-013).
            availableBaseTypes$.next(['CONTENT', 'FORM']);
            await openMenu();

            expect(labels()).toEqual([
                'content-drive.base-type.content',
                'content-drive.add-new.context-menu.folder'
            ]);
        });

        it('should show a loading entry that cannot be used, and keep Folder, while it asks', async () => {
            await openMenu();

            const loading = item('content-drive.add-new.loading');
            expect(loading?.disabled).toBe(true);
            expect(labels()).not.toEqual(
                expect.arrayContaining(['content-drive.base-type.content'])
            );
            expect(item('content-drive.add-new.context-menu.folder')?.disabled).toBeFalsy();
        });

        it('should offer only the base types in the answer, ignoring ones it does not list', async () => {
            await openMenu();
            availableBaseTypes$.next(['CONTENT', 'HTMLPAGE', 'FORM']);
            spectator.detectChanges();

            expect(labels()).toEqual([
                'content-drive.add-new.all-content-types',
                'content-drive.base-type.content',
                'content-drive.base-type.htmlpage',
                'content-drive.add-new.context-menu.folder'
            ]);
        });

        it('should offer only Folder when the user has no content types to create', async () => {
            await openMenu();
            availableBaseTypes$.next([]);
            spectator.detectChanges();

            expect(labels()).toEqual(['content-drive.add-new.context-menu.folder']);
        });

        it('should say there is nothing to create on System Host when no base type is left', async () => {
            systemHostSelectedSignal.set(true);
            await openMenu();
            availableBaseTypes$.next([]);
            spectator.detectChanges();

            expect(labels()).toEqual(['content-drive.add-new.nothing-to-create']);
            expect(item('content-drive.add-new.nothing-to-create')?.disabled).toBe(true);
        });

        it('should offer every base type, as today, when the question fails', async () => {
            await openMenu();
            availableBaseTypes$.error(new Error('500'));
            spectator.detectChanges();

            expect(labels()).toEqual([
                'content-drive.add-new.all-content-types',
                ...ALL_BASE_TYPE_KEYS,
                'content-drive.add-new.context-menu.folder'
            ]);
        });

        it('should ignore an answer that arrives after a site switch', async () => {
            await openMenu();
            const oldSiteAnswer$ = availableBaseTypes$;
            // The switch asks again; that question gets its own answer.
            availableBaseTypes$ = new Subject();

            siteSwitchCountSignal.update((count) => count + 1);
            spectator.detectChanges();
            oldSiteAnswer$.next([]);
            spectator.detectChanges();

            expect(spectator.query(Menu)?.visible).toBe(false);
            expect(labels()).toEqual([
                'content-drive.add-new.loading',
                'content-drive.add-new.context-menu.folder'
            ]);
        });
    });

    describe('New button with a single entry', () => {
        const button = () => addNewButton(spectator) as HTMLButtonElement;

        const answer = async (baseTypes: string[]) => {
            availableBaseTypes$.next(baseTypes);
            await settleToolbarAnimation(spectator);
        };

        it('should read "New <entry>" and create a folder on click when Folder is all there is', async () => {
            await answer([]);

            expect(button().textContent).toContain('New content-drive.add-new.context-menu.folder');

            spectator.click(button());
            spectator.detectChanges();

            expect(store.setDialog).toHaveBeenCalledWith({
                type: DIALOG_TYPE.FOLDER,
                header: 'content-drive.dialog.folder.header'
            });
            // Never opened, so the menu was not shown at all.
            expect(spectator.query(Menu)?.visible).toBeFalsy();
        });

        it("should open that base type's picker on click when it is the only entry on System Host", async () => {
            systemHostSelectedSignal.set(true);
            await answer(['HTMLPAGE']);

            expect(button().textContent).toContain('New content-drive.base-type.htmlpage');

            spectator.click(button());
            spectator.detectChanges();

            expect(store.setDialog).toHaveBeenCalledWith({
                type: DIALOG_TYPE.CONTENT_TYPE_SELECTOR,
                header: 'content-drive.dialog.content-type-selector.header',
                payload: { listType: DotUVEPaletteListTypes.ALL_HTMLPAGE }
            });
            expect(spectator.query(Menu)?.visible).toBeFalsy();
        });

        it('should keep "New" and the menu when a base type and Folder are both offered', async () => {
            await answer(['CONTENT']);

            expect(button().textContent?.trim()).toBe('content-drive.add-new');

            spectator.click(button());
            spectator.detectChanges();

            expect(store.setDialog).not.toHaveBeenCalled();
            expect(spectator.query(Menu)?.visible).toBe(true);
        });

        it('should keep "New" while the answer is pending', async () => {
            await settleToolbarAnimation(spectator);

            expect(button().textContent?.trim()).toBe('content-drive.add-new');
        });

        it('should keep "New" with every base type offered when the question fails', async () => {
            availableBaseTypes$.error(new Error('500'));
            await settleToolbarAnimation(spectator);

            expect(button().textContent?.trim()).toBe('content-drive.add-new');
        });

        it('should keep "New" with nothing to create on System Host', async () => {
            systemHostSelectedSignal.set(true);
            await answer([]);

            expect(button().textContent?.trim()).toBe('content-drive.add-new');
        });

        it('should be disabled and say why when there is nothing to create', async () => {
            systemHostSelectedSignal.set(true);
            await answer([]);

            const tooltip = spectator.query('[data-testid="add-new-tooltip"]', { read: Tooltip });

            expect(button().disabled).toBe(true);
            expect(tooltip?.content).toBe('content-drive.add-new.nothing-to-create');
        });

        it('should stay enabled on System Host while the answer is pending', async () => {
            systemHostSelectedSignal.set(true);
            await settleToolbarAnimation(spectator);

            expect(button().disabled).toBe(false);
        });

        it('should say the location refuses new items over there being nothing to create', async () => {
            systemHostSelectedSignal.set(true);
            siteCanAddChildrenSignal.set(false);
            await answer([]);

            const tooltip = spectator.query('[data-testid="add-new-tooltip"]', { read: Tooltip });

            expect(tooltip?.content).toBe('content-drive.add-new.no-add-children');
        });

        it('should be disabled where the location refuses new items', async () => {
            siteCanAddChildrenSignal.set(false);
            allSiteContentSelectedSignal.set(true);
            await answer([]);

            expect(button().textContent).toContain('New content-drive.add-new.context-menu.folder');
            expect(button().disabled).toBe(true);
        });

        it('should let a selected type win over the single entry', async () => {
            await answer([]);
            filtersSignal.set({ contentType: ['blog'] });
            await settleToolbarAnimation(spectator);
            contentTypeChecksSignal.set({
                blog: {
                    status: DOT_CONTENT_TYPE_CHECK_STATUS.FOUND,
                    contentType: {
                        id: 'ct-blog',
                        variable: 'blog',
                        name: 'Blog'
                    } as DotCMSContentType,
                    permissions: [UserPermissions.WRITE]
                }
            });
            await settleToolbarAnimation(spectator);

            expect(button().textContent).toContain('Create Blog');
        });
    });

    describe('the New menu on a site switch', () => {
        it('should close the open menu when the user switches site', async () => {
            // Its entries were worked out for the old site's location (#38089, FR-007).
            await settleToolbarAnimation(spectator);
            spectator.click(addNewButton(spectator) as HTMLElement);
            spectator.detectChanges();
            const menu = spectator.query(Menu);
            expect(menu?.visible).toBe(true);

            siteSwitchCountSignal.update((count) => count + 1);
            spectator.detectChanges();

            expect(menu?.visible).toBe(false);
        });
    });

    describe('the New menu on System Host', () => {
        const folderEntry = () =>
            spectator.component
                .$items()
                .find((item) => item.label === 'content-drive.add-new.context-menu.folder');

        it('should not offer a new folder there', () => {
            // System Host lists no folders: `listsFolders` returns false for that scope and the
            // sidebar row opens no tree beneath it. A folder created there could never be shown
            // again by this portlet, and the dialog could not even name where it would land -- the
            // location is a reserved word, so pasting it after the hostname gave
            // `//demo.dotcms.comSYSTEM_HOST/`.
            systemHostSelectedSignal.set(true);
            spectator.detectChanges();

            expect(folderEntry()).toBeUndefined();
        });

        it('should still offer content types there', () => {
            // The other half of the rule: System Host holds content, and adding some is the whole
            // reason the scope accepts new items at all. Only the folder entry goes.
            availableBaseTypes$.next(ALL_ANSWERED_BASE_TYPES);
            systemHostSelectedSignal.set(true);
            spectator.detectChanges();

            expect(
                spectator.component
                    .$items()
                    .some((item) => item.label === 'content-drive.add-new.all-content-types')
            ).toBe(true);
        });

        it('should offer a new folder everywhere else', () => {
            systemHostSelectedSignal.set(false);
            spectator.detectChanges();

            expect(folderEntry()).toBeDefined();
        });
    });

    describe('view switcher (#37930, FR-001)', () => {
        const option = (view: string) =>
            spectator
                .query(byTestId(`view-switcher-option-${view}`))
                ?.closest('p-togglebutton') as HTMLElement | null;

        it('should sit in the toolbar with a list and a grid option', () => {
            expect(spectator.query(byTestId('view-switcher'))).toBeTruthy();
            expect(option('list')).toBeTruthy();
            expect(option('card')).toBeTruthy();
        });

        it('should name both options for screen readers', () => {
            expect(option('list')?.textContent).toContain('content-drive.view-switcher.list');
            expect(option('card')?.textContent).toContain('content-drive.view-switcher.card');
        });

        it('should mark the view the store is showing', async () => {
            viewTypeSignal.set('card');
            spectator.detectChanges();
            // `ngModel` writes a microtask later, on the switcher and again on each option.
            await spectator.fixture.whenStable();
            spectator.detectChanges();
            await spectator.fixture.whenStable();
            spectator.detectChanges();

            expect(option('card')?.getAttribute('aria-pressed')).toBe('true');
            expect(option('list')?.getAttribute('aria-pressed')).toBe('false');
        });

        it('should show and remember the view the user picks', () => {
            spectator.click(option('card') as HTMLElement);

            expect(store.setViewType).toHaveBeenCalledWith('card', { remember: true });
        });

        it('should not unselect the active view when it is clicked again', () => {
            spectator.click(option('list') as HTMLElement);

            expect(store.setViewType).not.toHaveBeenCalled();
        });
    });
});
