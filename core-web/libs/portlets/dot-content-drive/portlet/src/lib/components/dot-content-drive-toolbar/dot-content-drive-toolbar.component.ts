import { catchError, map, of, startWith, Subscription, switchMap } from 'rxjs';

import { HttpErrorResponse } from '@angular/common/http';
import {
    ChangeDetectionStrategy,
    Component,
    computed,
    DestroyRef,
    effect,
    inject,
    output,
    signal,
    untracked,
    viewChild
} from '@angular/core';
import { toObservable, toSignal } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';

import { MenuItem } from 'primeng/api';
import { ButtonModule } from 'primeng/button';
import { Menu, MenuModule } from 'primeng/menu';
import { SelectButtonModule } from 'primeng/selectbutton';
import { ToolbarModule } from 'primeng/toolbar';
import { TooltipModule } from 'primeng/tooltip';

import {
    DotContentTypeService,
    DotHttpErrorManagerService,
    DotMessageService
} from '@dotcms/data-access';
import { DotCMSBaseTypesContentTypes, DotCMSContentTypeField } from '@dotcms/dotcms-models';
import {
    DotFolderTreeNodeContentData,
    LOAD_MORE_NODE_TYPE
} from '@dotcms/portlets/content-drive/ui';
import { DotUVEPaletteListTypes } from '@dotcms/portlets/dot-ema/ui';
import {
    DotContentTypeFilterChipComponent,
    DotFieldFilterComponent,
    DotFieldFilterMenuComponent,
    DotFilterBarComponent,
    DotFilterChipError,
    DotLanguageFilterChipComponent,
    DotMessagePipe,
    DotStatusFilterComponent,
    DotUploadButtonComponent
} from '@dotcms/ui';

import { DotContentDriveExportButtonComponent } from './components/dot-content-drive-export-button/dot-content-drive-export-button.component';
import { DotContentDriveSearchInputComponent } from './components/dot-content-drive-search-input/dot-content-drive-search-input.component';
import { DotContentDriveTreeTogglerComponent } from './components/dot-content-drive-tree-toggler/dot-content-drive-tree-toggler.component';
import { DotContentDriveWorkflowActionsComponent } from './components/dot-content-drive-workflow-actions/dot-content-drive-workflow-actions.component';
import { DotContentDriveWorkflowFilterComponent } from './components/dot-content-drive-workflow-filter/dot-content-drive-workflow-filter.component';

import { DIALOG_TYPE } from '../../shared/constants';
import { DOT_CONTENT_DRIVE_VIEW_TYPE, DotContentDriveViewType } from '../../shared/models';
import { DotContentDriveNavigationService } from '../../shared/services/dot-content-drive-navigation.service';
import { DotContentDriveStore } from '../../store/dot-content-drive.store';

/**
 * Animation delay in milliseconds - matches the duration of the enter/leave fade
 */
const ANIMATION_DELAY = 135;

/**
 * Base-type options in the "New" menu (all base types except FORM, which is deprecated).
 * Each maps to a precise palette list type and a Material Symbols icon (rendered via the
 * menu's custom item template, following the design's icon pattern).
 */
const BASE_TYPE_MENU_OPTIONS: {
    labelKey: string;
    icon: string;
    listType: DotUVEPaletteListTypes;
    /** The base type's name as `GET /api/v1/contenttype/basetypes/_available` answers it. */
    baseType: string;
}[] = [
    {
        labelKey: 'content-drive.base-type.content',
        icon: 'description',
        listType: DotUVEPaletteListTypes.ALL_CONTENT,
        baseType: 'CONTENT'
    },
    {
        labelKey: 'content-drive.base-type.widget',
        icon: 'widgets',
        listType: DotUVEPaletteListTypes.ALL_WIDGET,
        baseType: 'WIDGET'
    },
    {
        labelKey: 'content-drive.base-type.fileasset',
        icon: 'draft',
        listType: DotUVEPaletteListTypes.ALL_FILEASSET,
        baseType: 'FILEASSET'
    },
    {
        labelKey: 'content-drive.base-type.dotasset',
        icon: 'deployed_code',
        listType: DotUVEPaletteListTypes.ALL_DOTASSET,
        baseType: 'DOTASSET'
    },
    {
        labelKey: 'content-drive.base-type.persona',
        icon: 'person',
        listType: DotUVEPaletteListTypes.ALL_PERSONA,
        baseType: 'PERSONA'
    },
    {
        labelKey: 'content-drive.base-type.vanity_url',
        icon: 'link',
        listType: DotUVEPaletteListTypes.ALL_VANITY_URL,
        baseType: 'VANITY_URL'
    },
    {
        labelKey: 'content-drive.base-type.key_value',
        icon: 'key',
        listType: DotUVEPaletteListTypes.ALL_KEY_VALUE,
        baseType: 'KEY_VALUE'
    },
    {
        labelKey: 'content-drive.base-type.htmlpage',
        icon: 'article',
        listType: DotUVEPaletteListTypes.ALL_HTMLPAGE,
        baseType: 'HTMLPAGE'
    }
];

/**
 * Interface for managing animation states of toolbar elements
 */
interface ToolbarAnimationState {
    addNewButton: boolean;
    workflowActions: boolean;
}

/**
 * What the New menu knows about the base types the user has content types of (#38089, FR-012):
 * not asked (every base type, as before), asking, or the answer.
 */
type DotAvailableBaseTypes =
    | { status: 'unknown' }
    | { status: 'loading' }
    | { status: 'ready'; baseTypes: string[] };

/**
 * What the toolbar knows about the one content type the filter names (#38089, FR-009): still
 * asking, or the type's name and whether the user may create content of it. `null` when the
 * filter names none or several types, or when the question failed: the button is then the New
 * button, as today (FR-010).
 */
type DotCreateTypeState =
    | { status: 'loading' }
    | { status: 'ready'; variable: string; name: string; canCreate: boolean }
    | null;

/**
 * A New menu entry the button can run on its own (#38089, FR-013a): every entry the menu builds
 * has a label, and a usable one has a command.
 */
type SingleMenuEntry = MenuItem & {
    label: string;
    command: NonNullable<MenuItem['command']>;
};

@Component({
    selector: 'dot-content-drive-toolbar',
    imports: [
        ToolbarModule,
        ButtonModule,
        MenuModule,
        DotMessagePipe,
        DotUploadButtonComponent,
        DotContentDriveTreeTogglerComponent,
        DotContentDriveExportButtonComponent,
        DotContentTypeFilterChipComponent,
        DotContentDriveSearchInputComponent,
        DotLanguageFilterChipComponent,
        DotContentDriveWorkflowActionsComponent,
        DotContentDriveWorkflowFilterComponent,
        DotFieldFilterComponent,
        DotFieldFilterMenuComponent,
        DotFilterBarComponent,
        DotStatusFilterComponent,
        FormsModule,
        SelectButtonModule,
        TooltipModule
    ],
    templateUrl: './dot-content-drive-toolbar.component.html',
    changeDetection: ChangeDetectionStrategy.OnPush,
    host: {
        class: 'block transition-all duration-300 ease-in-out',
        '[style.min-height]': '"7.125rem"'
    },
    styles: [
        `
            .toolbar-enter {
                animation: toolbar-fade-in 100ms ease-out;
            }
            @keyframes toolbar-fade-in {
                from {
                    opacity: 0;
                }
                to {
                    opacity: 1;
                }
            }
            .toolbar-leave {
                opacity: 0;
                transition: opacity 100ms ease-in;
            }
            .field-filter-enter {
                overflow: hidden;
                animation: field-filter-in 180ms ease-out;
            }
            @keyframes field-filter-in {
                from {
                    opacity: 0;
                    max-width: 0;
                    transform: scale(0.96);
                }
                to {
                    opacity: 1;
                    max-width: 16rem;
                    transform: none;
                }
            }
            .field-filter-leave {
                overflow: hidden;
                animation: field-filter-out 150ms ease-in forwards;
            }
            @keyframes field-filter-out {
                from {
                    opacity: 1;
                    max-width: 16rem;
                    transform: none;
                }
                to {
                    opacity: 0;
                    max-width: 0;
                    transform: scale(0.96);
                }
            }
        `
    ]
})
export class DotContentDriveToolbarComponent {
    readonly #store = inject(DotContentDriveStore);
    readonly #dotMessageService = inject(DotMessageService);
    readonly #httpErrorManager = inject(DotHttpErrorManagerService);
    readonly #contentTypeService = inject(DotContentTypeService);
    readonly #navigationService = inject(DotContentDriveNavigationService);

    /**
     * Content Drive's own labels for base types in the content type filter. The server and the
     * AssetPicker call the dotAsset base type "DotAsset"; Content Drive calls it "Asset", as its New
     * menu and upload dialog do (#38379).
     */
    protected readonly BASE_TYPE_LABELS: Partial<Record<string, string>> = {
        [DotCMSBaseTypesContentTypes.DOTASSET]: 'content-drive.base-type.dotasset'
    };

    // Emits the click event so the shell can anchor the upload-type popover to the button.
    $upload = output<MouseEvent>({ alias: 'upload' });

    /** The view switcher's two options (#37930). `label` is a message key. */
    protected readonly viewOptions: {
        value: DotContentDriveViewType;
        icon: string;
        label: string;
    }[] = [
        {
            value: DOT_CONTENT_DRIVE_VIEW_TYPE.LIST,
            icon: 'view_list',
            label: 'content-drive.view-switcher.list'
        },
        {
            value: DOT_CONTENT_DRIVE_VIEW_TYPE.CARD,
            icon: 'grid_view',
            label: 'content-drive.view-switcher.card'
        }
    ];

    /** The listing that is showing. */
    protected readonly $viewType = this.#store.viewType;

    /**
     * Shows the view the user picked and remembers it for this screen (FR-019). Only this control
     * remembers a view: one arriving from a link or a tool's default is shown but not kept.
     *
     * @param viewType The picked view.
     */
    protected onViewTypeChange(viewType: DotContentDriveViewType): void {
        if (!viewType || viewType === this.$viewType()) {
            return;
        }

        this.#store.setViewType(viewType, { remember: true });
    }

    /**
     * Base type the current folder pins uploads to, if any. `dot-upload-button` turns it into the
     * folder-aware label ("Upload Asset" / "Upload File" / "Upload").
     */
    /**
     * Whether the browsed folder accepts new children — the store's answer, shared with the drop
     * zone so the three creation affordances can never disagree about the same folder.
     */
    protected readonly $canAddChildren = this.#store.$canAddChildren;

    /** Empty when creation is allowed, so the buttons carry no tooltip in the normal case. */
    /**
     * Why creating and uploading are unavailable, when they are.
     *
     * Two different refusals reach the same disabled buttons, and they must not say the same
     * thing. In all site content nothing is wrong with the user's permissions: the view simply
     * spans the whole site and names no place for new content to land. Telling them they lack
     * permission there would send them to an administrator for a problem they do not have.
     */
    protected readonly $addChildrenTooltip = computed(() => {
        if (this.$canAddChildren()) {
            const createType = this.$createType();

            // The location accepts content, but the user cannot create the selected type. The
            // location's reason is checked first, so it wins when both apply (FR-009).
            if (createType?.status === 'ready') {
                return createType.canCreate ? '' : 'content-drive.add-new.no-create-permission';
            }

            return this.$nothingToCreate() ? 'content-drive.add-new.nothing-to-create' : '';
        }

        // One reason left, and it is always a permission one: every scope that reaches here now
        // has a place for content to land.
        return 'content-drive.add-new.no-add-children';
    });

    /**
     * The one content type the filter names, or `undefined` when it names none or several. A
     * string, so a filter change that keeps the same single type (a site switch, another filter)
     * is not a change here and asks nothing again.
     */
    readonly #singleContentType = computed(() => {
        const value = this.#store.filters()['contentType'];

        return Array.isArray(value) && value.length === 1 ? value[0] : undefined;
    });

    /**
     * The selected type's name and whether the user may create content of it, from one request
     * made when the type becomes the single selection (#38089, FR-009). Creating needs `WRITE`, the
     * rule the server's list of writable content types uses.
     */
    protected readonly $createType = toSignal<DotCreateTypeState>(
        toObservable(this.#singleContentType).pipe(
            switchMap((variable) =>
                variable
                    ? this.#contentTypeService.getContentTypeWithPermissions(variable).pipe(
                          map(
                              ({ contentType, permissions }): DotCreateTypeState => ({
                                  status: 'ready',
                                  variable,
                                  name: contentType.name,
                                  canCreate: permissions.includes('WRITE')
                              })
                          ),
                          // A failed check leaves the New button as it is: the editor, or the
                          // save, refuses if the user really cannot create (FR-009).
                          catchError(() => of(null)),
                          startWith<DotCreateTypeState>({ status: 'loading' })
                      )
                    : of(null)
            )
        ),
        { initialValue: null }
    );

    /**
     * "Create <name>" once the selected type is known; "New <entry>" when the New menu would offer
     * a single entry; "New" otherwise (FR-009, FR-010, FR-013a).
     */
    protected readonly $addNewLabel = computed(() => {
        const createType = this.$createType();
        const singleEntry = this.$singleEntry();

        if (createType?.status === 'ready') {
            return this.#dotMessageService.get(
                'content-drive.add-new.create-type',
                createType.name
            );
        }

        return singleEntry
            ? this.#dotMessageService.get('content-drive.add-new.single-entry', singleEntry.label)
            : this.#dotMessageService.get('content-drive.add-new');
    });

    /**
     * The New menu's one usable entry, when the answer leaves it with exactly one (Folder alone,
     * or on System Host a single base type): the button runs it instead of opening a menu of one
     * (FR-013a). Not before the answer arrives, nor after it fails: the menu then lists every base
     * type.
     */
    readonly $singleEntry = computed<SingleMenuEntry | null>(() => {
        if (this.#availableBaseTypes().status !== 'ready') {
            return null;
        }

        const usable = this.$items().filter(
            (item): item is SingleMenuEntry => !item.separator && !item.disabled && !!item.command
        );

        return usable.length === 1 ? usable[0] : null;
    });

    /**
     * Whether the answer left the New menu with nothing the user can use, such as on System Host
     * with no content types (FR-013). Not before the answer arrives, and not with a selected type,
     * which the button creates instead of opening the menu.
     */
    readonly $nothingToCreate = computed(
        () =>
            this.#availableBaseTypes().status === 'ready' &&
            this.$createType()?.status !== 'ready' &&
            this.$items().every((item) => item.separator || item.disabled || !item.command)
    );

    /**
     * The New button's rule, plus the selected type's: not while its check is pending, and not
     * when the user cannot create content of it. Also off when there is nothing to create (FR-013).
     */
    protected readonly $addNewDisabled = computed(() => {
        const createType = this.$createType();

        return (
            !this.$canAddChildren() ||
            createType?.status === 'loading' ||
            (createType?.status === 'ready' && !createType.canCreate) ||
            this.$nothingToCreate()
        );
    });

    /**
     * Creates the selected type straight away when there is one, runs the New menu's only entry when
     * it has just one, and opens the New menu otherwise.
     *
     * @param event The click, which positions the menu.
     * @param menu The New menu.
     */
    protected onAddNew(event: Event, menu: Menu): void {
        const createType = this.$createType();

        if (createType?.status === 'ready') {
            this.#navigationService.createContent(createType.variable);

            return;
        }

        const singleEntry = this.$singleEntry();

        if (singleEntry) {
            singleEntry.command({ originalEvent: event, item: singleEntry });

            return;
        }

        menu.toggle(event);
    }

    /**
     * The base types the New menu offers, asked for when the toolbar opens and again on each site
     * switch, so the button's label is right before anyone clicks (FR-013).
     */
    readonly #availableBaseTypes = signal<DotAvailableBaseTypes>({ status: 'unknown' });

    /** The question in flight, cancelled when the site changes or the toolbar goes away. */
    #availableBaseTypesRequest: Subscription | undefined;

    /**
     * Asks which base types the user has content types of, for the New menu and its button. A
     * failed question leaves every base type offered, as before (FR-014).
     */
    #loadAvailableBaseTypes(): void {
        this.#cancelAvailableBaseTypes();
        this.#availableBaseTypes.set({ status: 'loading' });
        this.#availableBaseTypesRequest = this.#contentTypeService
            .getAvailableBaseTypes()
            .subscribe({
                next: (baseTypes) => this.#availableBaseTypes.set({ status: 'ready', baseTypes }),
                error: () => this.#availableBaseTypes.set({ status: 'unknown' })
            });
    }

    /** Drops the question in flight, so a late answer changes nothing. */
    #cancelAvailableBaseTypes(): void {
        this.#availableBaseTypesRequest?.unsubscribe();
        this.#availableBaseTypesRequest = undefined;
    }

    protected readonly $uploadBaseType = computed(() => {
        const data = this.#store.selectedNode()?.data;

        return data && data.type !== LOAD_MORE_NODE_TYPE
            ? ((data as DotFolderTreeNodeContentData).defaultBaseType ?? null)
            : null;
    });

    /**
     * What the "New" menu offers, which depends on where the user is.
     *
     * A computed rather than a fixed list because System Host takes one entry away. It lists no
     * folders -- `listsFolders` answers false for that scope, and its sidebar row opens no tree --
     * so a folder created there could never be shown again by this portlet. The dialog could not
     * even name where it would land: the location is a reserved word, so the path preview read
     * `//demo.dotcms.comSYSTEM_HOST/`.
     *
     * Content types stay. System Host holds content, and adding some is the whole reason the scope
     * accepts new items at all.
     */
    readonly $items = computed<MenuItem[]>(() => {
        const available = this.#availableBaseTypes();
        const folderSection: MenuItem[] = this.#store.$systemHostSelected()
            ? []
            : [
                  {
                      label: this.#dotMessageService.get(
                          'content-drive.add-new.context-menu.folder'
                      ),
                      icon: 'folder',
                      command: () => {
                          this.#store.setDialog({
                              type: DIALOG_TYPE.FOLDER,
                              header: this.#dotMessageService.get(
                                  'content-drive.dialog.folder.header'
                              )
                          });
                      }
                  }
              ];

        if (available.status === 'loading') {
            return [
                {
                    label: this.#dotMessageService.get('content-drive.add-new.loading'),
                    icon: 'progress_activity',
                    disabled: true
                },
                ...(folderSection.length ? [{ separator: true }, ...folderSection] : [])
            ];
        }

        // Only the base types the answer lists; one it lists that the menu does not offer (Form)
        // is ignored. Not asked yet, or the question failed: all of them, as before.
        const options =
            available.status === 'ready'
                ? BASE_TYPE_MENU_OPTIONS.filter((option) =>
                      available.baseTypes.includes(option.baseType)
                  )
                : BASE_TYPE_MENU_OPTIONS;

        if (!options.length) {
            // Nothing to create, and on System Host not even a folder. The button is then
            // disabled and says why; this entry only shows in a menu that was already open when
            // the answer arrived (FR-013).
            return folderSection.length
                ? folderSection
                : [
                      {
                          label: this.#dotMessageService.get(
                              'content-drive.add-new.nothing-to-create'
                          ),
                          disabled: true
                      }
                  ];
        }

        // With one base type, "All Content Types" would open the same list (FR-013).
        const allContentTypesSection: MenuItem[] =
            options.length > 1
                ? [
                      {
                          label: this.#dotMessageService.get(
                              'content-drive.add-new.all-content-types'
                          ),
                          icon: 'grid_view',
                          command: () =>
                              this.#openContentTypeSelector(
                                  DotUVEPaletteListTypes.ALL_CONTENT_TYPES
                              )
                      },
                      { separator: true }
                  ]
                : [];

        return [
            ...allContentTypesSection,
            ...options.map((option) => ({
                label: this.#dotMessageService.get(option.labelKey),
                icon: option.icon,
                command: () => this.#openContentTypeSelector(option.listType)
            })),
            ...(folderSection.length ? [{ separator: true }, ...folderSection] : [])
        ];
    });

    /**
     * Opens the content-type selector dialog for the given palette list type.
     */
    #openContentTypeSelector(listType: DotUVEPaletteListTypes): void {
        this.#store.setDialog({
            type: DIALOG_TYPE.CONTENT_TYPE_SELECTOR,
            header: this.#dotMessageService.get(
                'content-drive.dialog.content-type-selector.header'
            ),
            payload: { listType }
        });
    }

    readonly $showWorkflowActions = computed(() => !!this.#store.selectedItems().length);

    /**
     * The environment's default locale, which this drive re-seeds on every path that builds filters
     * from scratch. Handed to the Locale chip so it can tell a clearable selection from one whose X
     * would simply put the same value back.
     *
     * `?? null` because the store leaves it `undefined` until `/api/v2/languages` answers, and the
     * chip's input is `number | null` — an absent default means "nothing is re-seeded", which is the
     * right reading while the lookup is still in flight.
     */
    readonly $defaultLanguageId = computed(() => this.#store.defaultLanguageId() ?? null);

    /**
     * Whether anything that locks is in flight, which is all the toolbar needs to know: it disables
     * the Action Center while such a run is going and says so in the tooltip. A backgrounded run,
     * such as a folder duplicate, is left out: it is reported, but locks nothing. Reporting runs is
     * the shell's job, because the shell owns the outlet they are reported through.
     */
    readonly $activeRunCount = this.#store.toolbarBlockingRunCount;

    readonly $hasRunInFlight = computed(() => this.$activeRunCount() > 0);

    /**
     * Active field-filter chips, in the order the user added them (the store keeps `userSearchableActive`
     * in add order). Each variable is resolved to its field metadata, so chips render only once the
     * content type's fields have loaded — which also covers URL restore.
     */
    readonly $activeFieldFilters = computed(() => {
        const fieldByVariable = new Map(
            this.#store.userSearchableFields().map((field) => [field.variable, field])
        );

        return this.#store
            .userSearchableActive()
            .map((variable) => fieldByVariable.get(variable))
            .filter((field): field is DotCMSContentTypeField => field !== undefined);
    });

    /**
     * The shared "More" menu could not load a content type's fields.
     *
     * The chip reports *that* it failed and stays interactive; how that is announced is the
     * surface's call, and on this one it is the platform's usual error handling — the same channel
     * the menu reached itself before it moved to `@dotcms/ui`, where `DotHttpErrorManagerService`
     * cannot be injected at all (it transitively needs `Router`, which the legacy Dojo host that
     * bundle boots in has none of).
     *
     * The chip hands over a translation key rather than the response, so the payload is
     * synthesized: a 400 whose `header` is that key, which is the one branch of the manager that
     * renders a caller-supplied message instead of a status-generic one. The status is the only
     * fidelity lost — a failed field fetch showed a generic dialog before too.
     */
    onFieldFilterError(error: DotFilterChipError): void {
        this.#httpErrorManager.handle(
            new HttpErrorResponse({
                status: 400,
                error: { header: error.messageKey, message: error.messageKey }
            })
        );
    }

    /**
     * Controls visibility of toolbar elements to prevent overlap during animations
     */
    readonly $animationState = signal<ToolbarAnimationState>({
        addNewButton: true,
        workflowActions: false
    });

    /**
     * Convenience computed signals for template readability.
     *
     * `$displayButton` gates the creation actions (Upload + "Add New"): both are hidden while a
     * selection is active so they don't compete with the workflow/bulk actions. This keeps the
     * Upload button from offering an upload in a selection context, where the target folder would
     * be ambiguous.
     */
    readonly $displayButton = computed(() => this.$animationState().addNewButton);
    readonly $displayActions = computed(() => this.$animationState().workflowActions);

    /**
     * The Export button's mode, following the buttons beside it: filter mode with Upload and New,
     * selection mode with the workflow actions, and none between the two, so it leaves and comes
     * back with them (#38089).
     */
    readonly $exportMode = computed<'filter' | 'selection' | null>(() => {
        if (this.$displayActions()) {
            return 'selection';
        }

        return this.$displayButton() ? 'filter' : null;
    });

    /**
     * The "Action Center" button is offered from the first selected contentlet, *alongside* the flat
     * action buttons rather than instead of them. The flat buttons cover the common per-item
     * actions; the dialog adds what they cannot express — per-action eligibility counts and the
     * workflow actions grouped by scheme — and that is just as useful for one item as for many.
     *
     * Folders count: Add to Bundle and Push Publish both take a folder identifier, so a folder-only
     * selection still has something to act on. The actions that do not apply drop themselves out of
     * the list rather than the dialog refusing to open.
     */
    readonly $displayActionCenter = computed(
        () => this.$displayActions() && this.#store.selectedItems().length > 0
    );

    /**
     * Opens the Action Center dialog for the current selection.
     */
    protected onOpenActionCenter(): void {
        // The button is disabled during a run, but the guard lives here too: a disabled attribute
        // is a UI affordance, not a lock on the store.
        //
        // Counted rather than read off `$actionExecution`: that one names a run only when there is
        // exactly one, so gating on it let the dialog open precisely when several were in flight.
        if (this.$hasRunInFlight()) {
            return;
        }

        this.#store.setDialog({
            type: DIALOG_TYPE.ACTION_CENTER,
            header: this.#dotMessageService.get('content-drive.action-center.header')
        });
    }

    /**
     * Why the Workflow Center is unavailable, or `''` when it is available.
     *
     * The dialog is refused outright during a run rather than opened in a useless state. Reopening
     * mid-run used to give a dialog with every row, both footers and Done disabled — because
     * `$executing` gates all of them — which then closed itself the moment the run settled. Firing a
     * second action over a fresh selection was never possible either way: the store rejects a second
     * run while one is in flight.
     */
    readonly $actionCenterTooltip = computed(() =>
        this.$hasRunInFlight() ? 'content-drive.action-center.busy' : ''
    );

    /** The New menu's popup. */
    readonly $menu = viewChild<Menu>('menu');

    /** Pending animation-sequencing timer; cleared on each transition so rapid toggles don't race. */
    #animationTimeout: ReturnType<typeof setTimeout> | undefined;

    constructor() {
        // Watch for changes in workflow actions state and handle animation sequencing
        effect(() => {
            const shouldShowActions = this.$showWorkflowActions();
            untracked(() => this.#handleAnimationSequence(shouldShowActions));
        });

        // Asks which base types the New menu offers when the toolbar opens, and again on each site
        // switch (FR-013). A switch also closes the New menu: its entries were worked out for the
        // old site's location (#38089, FR-007). The menu itself is read only to close it, so a
        // menu that renders later asks nothing again.
        let handledSiteSwitch: number | undefined;
        effect(() => {
            const switchCount = this.#store.siteSwitchCount();

            untracked(() => {
                if (switchCount === handledSiteSwitch) {
                    return;
                }

                if (handledSiteSwitch !== undefined) {
                    this.$menu()?.hide();
                }

                handledSiteSwitch = switchCount;
                this.#loadAvailableBaseTypes();
            });
        });

        // Cancel a pending transition timer if the toolbar is destroyed mid-animation,
        // so the callback can't mutate a signal on a torn-down component.
        inject(DestroyRef).onDestroy(() => {
            clearTimeout(this.#animationTimeout);
            this.#cancelAvailableBaseTypes();
        });
    }

    /**
     * Handles the animation sequence when switching between "Add New" button and workflow actions
     * Ensures animations don't overlap by sequencing them with a delay
     *
     * @param shouldShowActions - Whether workflow actions should be displayed
     */
    #handleAnimationSequence(shouldShowActions: boolean): void {
        if (shouldShowActions) {
            this.#transitionToWorkflowActions();
        } else {
            this.#transitionToAddNewButton();
        }
    }

    /**
     * Transition from "Add New" button to workflow actions
     * 1. Hide button immediately (triggers leave animation)
     * 2. Wait for animation to complete
     * 3. Show workflow actions (triggers enter animation)
     */
    #transitionToWorkflowActions(): void {
        clearTimeout(this.#animationTimeout);
        this.$animationState.set({
            addNewButton: false,
            workflowActions: false
        });

        this.#animationTimeout = setTimeout(() => {
            this.$animationState.set({
                addNewButton: false,
                workflowActions: true
            });
        }, ANIMATION_DELAY);
    }

    /**
     * Transition from workflow actions to "Add New" button
     * 1. Hide workflow actions immediately (triggers leave animation)
     * 2. Wait for animation to complete
     * 3. Show button (triggers enter animation)
     */
    #transitionToAddNewButton(): void {
        clearTimeout(this.#animationTimeout);
        this.$animationState.set({
            addNewButton: false,
            workflowActions: false
        });

        this.#animationTimeout = setTimeout(() => {
            this.$animationState.set({
                addNewButton: true,
                workflowActions: false
            });
        }, ANIMATION_DELAY);
    }
}
