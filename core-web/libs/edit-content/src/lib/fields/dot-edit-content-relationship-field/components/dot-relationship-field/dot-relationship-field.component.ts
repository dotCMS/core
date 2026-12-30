import { patchState, signalState } from '@ngrx/signals';
import { rxMethod } from '@ngrx/signals/rxjs-interop';
import { EMPTY, forkJoin, Observable, of, pipe } from 'rxjs';

import {
    ChangeDetectionStrategy,
    Component,
    computed,
    DestroyRef,
    forwardRef,
    inject,
    Injector,
    input,
    OnInit,
    signal,
    untracked
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { NG_VALUE_ACCESSOR } from '@angular/forms';

import { MenuItem } from 'primeng/api';
import { ButtonModule } from 'primeng/button';
import { DialogService, DynamicDialogRef } from 'primeng/dynamicdialog';
import { MenuModule } from 'primeng/menu';
import { TableModule, TableRowReorderEvent } from 'primeng/table';
import { TagModule } from 'primeng/tag';

import { catchError, filter, map, switchMap, tap } from 'rxjs/operators';

import { DotMessageService } from '@dotcms/data-access';
import {
    ContentTypeRelationshipField,
    DotCMSContentlet,
    DotCMSFieldTypes,
    DotLanguage
} from '@dotcms/dotcms-models';
import {
    DotContentletStatusBadgeComponent,
    DotContentThumbnailComponent,
    DotMessagePipe
} from '@dotcms/ui';

import { AddRelationshipsComponent } from './../add-relationships/add-relationships.component';

import { LanguagePipe } from '../../../../pipes/language.pipe';
import { DotEditContentService } from '../../../../services/dot-edit-content.service';
import { EDIT_CONTENT_HOST } from '../../../../services/host/edit-content-host.model';
import { DotEditContentStore } from '../../../../store/edit-content.store';
import { getRelationshipFromContentlet } from '../../../../utils/relationshipFromContentlet';
import { BaseControlValueAccessor } from '../../../shared/base-control-value-accesor';
import {
    RELATED_PAGE_SIZE,
    RELATIONSHIP_FIELD_INVALID,
    STATIC_COLUMNS
} from '../../dot-edit-content-relationship-field.constants';
import {
    RelationshipFieldSettings,
    RelationshipFieldState,
    TableColumnType
} from '../../models/relationship.models';
import {
    buildRelationshipColumns,
    getRelationshipSettings,
    relatedItemsOf,
    unseenIdsOf
} from '../../utils';

/**
 * Revision of the contentlet data a relationship field initialises from: the version
 * (`identifier|inode|languageId|modDate`) and the field's own related items. Lock,
 * unlock and release lock replace the contentlet with the same values plus new lock
 * fields (`lock.feature.ts`), so they yield the same revision; a new version, another
 * item or a server-side change of the relationship yield a new one.
 *
 * @param contentlet - The contentlet the field renders; null while manually translating.
 * @param variable - The relationship field variable.
 * @returns A string that only changes when the field has to re-initialise.
 */
function relationshipRevisionOf(contentlet: DotCMSContentlet | null, variable: string): string {
    if (!contentlet) {
        return '';
    }

    const { identifier, inode, languageId, modDate } = contentlet;

    return `${identifier}|${inode}|${languageId}|${modDate}|${JSON.stringify(contentlet[variable] ?? null)}`;
}

/**
 * What makes the edit form rebuild this field's value: a new version of the contentlet, or other
 * related items on the same one.
 *
 * @param contentlet - The contentlet; null while manually translating.
 * @param variable - The relationship field variable.
 * @returns The version, or null without a contentlet.
 */
function versionOf(contentlet: DotCMSContentlet | null, variable: string): string | null {
    if (!contentlet) {
        return null;
    }

    const { identifier, inode, modDate } = contentlet;
    const related = getRelationshipFromContentlet({ contentlet, variable });

    return [identifier, inode, modDate, ...related.map((item) => item.identifier)].join('|');
}

@Component({
    selector: 'dot-relationship-field',
    imports: [
        TableModule,
        TagModule,
        ButtonModule,
        MenuModule,
        DotMessagePipe,
        DotContentletStatusBadgeComponent,
        DotContentThumbnailComponent,
        LanguagePipe
    ],
    templateUrl: './dot-relationship-field.component.html',
    styleUrl: './dot-relationship-field.component.scss',
    host: {
        // The field's value is a collection, so no single control can carry `<label for>`. The
        // widget is the named thing, via the label's id. No aria-required: ARIA defines that
        // attribute on radiogroup, not on a plain group.
        role: 'group',
        '[attr.aria-labelledby]': "'label-' + $field().variable"
    },
    changeDetection: ChangeDetectionStrategy.OnPush,
    providers: [
        {
            multi: true,
            provide: NG_VALUE_ACCESSOR,
            useExisting: forwardRef(() => DotRelationshipFieldComponent)
        }
    ]
})
export class DotRelationshipFieldComponent
    extends BaseControlValueAccessor<string>
    implements OnInit
{
    /** The related items, the field's settings and whether the whole list is on screen. */
    protected readonly $state = signalState<RelationshipFieldState>({
        data: [],
        settings: null,
        isInvalid: false,
        showingAll: false
    });

    /**
     * DotEditContentStore to access the current content type and check for Host-Folder field.
     */
    readonly #editContentStore: InstanceType<typeof DotEditContentStore> =
        inject(DotEditContentStore);

    /**
     * A readonly private field that injects the DotMessageService.
     * This service is used for handling message-related functionalities within the component.
     */
    readonly #dotMessageService = inject(DotMessageService);

    /**
     * A readonly private field that holds a reference to the `DestroyRef` service.
     * This service is injected into the component to manage the destruction lifecycle.
     */
    readonly #destroyRef = inject(DestroyRef);

    /**
     * Presentation port. Opening related content, or creating it, is delegated to it: the host
     * decides between a panel and an in-place reload, so the field never opens one itself.
     */
    readonly #host = inject(EDIT_CONTENT_HOST);

    /**
     * A readonly private field that holds an instance of the DialogService.
     * This service is injected using Angular's dependency injection mechanism.
     * It is used to open the existing-content picker.
     */
    readonly #dialogService = inject(DialogService);

    readonly #dotEditContentService = inject(DotEditContentService);

    readonly #injector = inject(Injector);

    /**
     * Reference to the dynamic dialog. It can be null if no dialog is currently open.
     *
     * @type {DynamicDialogRef | null}
     */
    #dialogRef: DynamicDialogRef | null = null;

    /** The value the form holds: the last one it set, or the last one this field wrote. */
    #formValue: string | null = null;

    /** Content the form's value names and the list does not have: still loading, or failed to. */
    #unseenIds: string[] = [];

    /** The content to load. Apart from `#unseenIds`, so what failed is not asked for again. */
    readonly #$idsToLoad = signal<string[]>([]);

    /** The version of the contentlet the rows were loaded from; null until the first load. */
    #loadedVersion: string | null = null;

    /**
     * A signal that holds the menu items for the relationship field.
     * These items control the visibility of the existing content dialog and the creation of new content.
     */
    $menuItems = computed<MenuItem[]>(() => {
        const isDisabled = this.$isAddDisabled() || this.#isFull();

        return [
            {
                label: this.#dotMessageService.get(
                    'dot.file.relationship.field.table.existing.content'
                ),
                automationId: 'relationship-existing-content-item',
                disabled: isDisabled,
                command: () => {
                    this.showExistingContentDialog();
                }
            },
            {
                label: this.#dotMessageService.get('dot.file.relationship.field.table.new.content'),
                disabled: isDisabled,
                command: () => {
                    this.showCreateNewContentDialog();
                }
            }
        ];
    });

    /**
     * DotCMS Content Type Field
     *
     * @memberof DotEditContentFileFieldComponent
     */
    $field = input.required<ContentTypeRelationshipField>({ alias: 'field' });

    /**
     * DotCMS Contentlet
     *
     * @memberof DotEditContentRelationshipFieldComponent
     */
    $contentlet = input.required<DotCMSContentlet>({ alias: 'contentlet' });
    /**
     * Signal that tracks whether the component has an error.
     *
     * @type {boolean}
     * @default false
     */
    $hasError = input.required<boolean>({ alias: 'hasError' });
    /**
     * Signal that tracks whether the component is required.
     *
     * @type {boolean}
     * @default false
     */
    $isRequired = input.required<boolean>({ alias: 'isRequired' });

    /**
     * Computed signal that holds the field, contentlet, and locale context.
     * When copying a locale (manual translation or populate), passes the full
     * DotLanguage object so related items can be resolved to their translated
     * versions and the language column renders correctly.
     *
     * @memberof DotEditContentRelationshipFieldComponent
     */
    $inputs = computed(() => {
        const locale = this.#editContentStore.isCopyingLocale()
            ? this.#editContentStore.currentLocale()
            : undefined;

        // Track the contentlet through its revision, not its reference: a lock toggle hands
        // down a new object with the same data, and re-initialising on it would restore the
        // saved relationships over the user's unsaved edits (#38724 R5).
        this.#contentletRevision();
        const contentlet = untracked(() => this.$contentlet());

        return {
            field: this.$field(),
            contentlet,
            targetLanguage: locale ?? undefined
        };
    });

    /**
     * Revision of the contentlet data this field initialises from (see
     * {@link relationshipRevisionOf}). Equal strings do not notify, so `$inputs` — and the
     * initialisation it drives — only re-run when that data changed.
     */
    readonly #contentletRevision = computed(() =>
        relationshipRevisionOf(this.$contentlet(), this.$field().variable)
    );

    /**
     * Computed signal that holds the total number of columns.
     *
     * @memberof DotEditContentRelationshipFieldComponent
     */
    $totalColumns = computed(() => this.$columns().length + STATIC_COLUMNS);

    /** The table's data columns. */
    protected readonly $columns = computed(() =>
        buildRelationshipColumns({ field: this.$field(), data: this.$state.data() })
    );

    /**
     * The rows to render: always the first ones of the list, so a row's index on screen is its
     * index in the list, and a drag can move any item next to any other.
     *
     * Always a copy: PrimeNG moves the dragged row inside the array it is given.
     */
    protected readonly $visibleItems = computed(() =>
        this.$state.showingAll()
            ? [...this.$state.data()]
            : this.$state.data().slice(0, RELATED_PAGE_SIZE)
    );

    /** Whether the list is long enough to offer "Show all" and "Show less". */
    protected readonly $canToggleAll = computed(
        () => this.$state.data().length > RELATED_PAGE_SIZE
    );

    /** Whether to show a thumbnail next to each title. The server can send the flag as text. */
    protected readonly $showThumbnail = computed(() =>
        this.$state
            .data()
            .some(
                ({ hasTitleImage }) =>
                    hasTitleImage === true || (hasTitleImage as unknown) === 'true'
            )
    );

    /** Whether the relationship allows a single item and already has it. */
    readonly #isFull = computed(
        () => this.$state.settings()?.selectionMode === 'single' && this.$state.data().length >= 1
    );

    /**
     * Whether related content can be navigated to by clicking its title. Enabled
     * whenever the field is enabled — the host decides how navigation happens
     * (router in full-screen, in-place reload in a dialog). A disabled/read-only
     * field renders plain (non-link) titles.
     *
     * @memberof DotRelationshipFieldComponent
     */
    $canNavigate = computed(() => !this.$isDisabled());

    /**
     * Whether the author can't add related content: the field is disabled, or its definition does
     * not say what it relates.
     */
    protected readonly $isAddDisabled = computed(
        () => this.$isDisabled() || !this.$state.settings()
    );

    /** Shown under the field when its definition does not say what it relates. */
    readonly $loadError = computed(() =>
        this.$state.isInvalid() ? RELATIONSHIP_FIELD_INVALID : null
    );

    /** The column kinds the template switches on. */
    protected readonly columnType = TableColumnType;

    /**
     * Initializes the field from its definition and the contentlet.
     *
     * Passes the signal reference (not its value) so that rxMethod creates a
     * reactive effect — the field re-initializes whenever $inputs changes. This is
     * required for manual translation, where this component is preserved (not flushed)
     * and ngOnInit does not run again.
     *
     * @memberof DotEditContentRelationshipFieldComponent
     */
    ngOnInit() {
        this.#initialize(this.$inputs, { injector: this.#injector });
        // After the line above: a new version brings its own items, so there is nothing to load.
        this.#loadUnseen(this.#$idsToLoad, { injector: this.#injector });
    }

    /**
     * Shows the items of a value the form sets.
     *
     * The edit form also resets this value without a new version of the content, when another of its
     * fields changed on the server (a Move changes the Site or Folder field). The rows have to follow
     * it, or the author would see one list and save another. Before the first load there is nothing
     * to follow: the contentlet has the items.
     */
    override writeValue(value: string | null): void {
        super.writeValue(value ?? '');
        this.#formValue = value;

        if (this.#loadedVersion === null || value === null) {
            return;
        }

        untracked(() => {
            const saved = getRelationshipFromContentlet({
                contentlet: this.$contentlet(),
                variable: this.$field().variable
            });

            patchState(this.$state, ({ data }) => ({ data: relatedItemsOf(value, data, saved) }));
            this.#trackUnseen(this.$state.data());
        });
    }

    /**
     * Removes an item from the relationship.
     *
     * @param inode - The inode of the item to remove.
     */
    deleteItem(inode: string) {
        if (this.$isInteractionDisabled()) {
            return;
        }

        this.#updateItems(this.$state.data().filter((item) => item.inode !== inode));
    }

    /**
     * Asks the editor's host to open a related content for editing (#38303, R8). The host decides
     * how: over the full-screen editor it opens a panel, so the editor stays mounted with its
     * unsaved edits; inside a panel it replaces the panel's content in place, with a breadcrumb.
     *
     * The field names the breadcrumb's origin (`from`), since inside a panel only the field knows
     * what it is showing: the current content, or, for an unsaved new translation (no inode yet),
     * the version the translation came from. Without a usable origin, or when the origin is the
     * item itself, it names none and the host starts a fresh trail.
     *
     * No-op when navigation is disabled (a disabled field), when the item has no
     * inode, or when it points at the content already open.
     *
     * @param item The related contentlet whose title was clicked.
     */
    openRelated(item: DotCMSContentlet): void {
        if (!this.$canNavigate() || !item?.inode) {
            return;
        }

        const current = this.#editContentStore.contentlet();
        // Navigating to the content already open is a no-op.
        if (current?.inode === item.inode) {
            return;
        }

        this.#host.openContent({
            // The type tells a side panel whether the item can replace its content in place
            // (new editor) or needs a panel of its own (legacy editor) (#38664).
            request: {
                mode: 'edit',
                inode: item.inode,
                title: item.title ?? '',
                contentType: item.contentType
            },
            source: 'relationship',
            from: this.#relatedOrigin(item.inode),
            onSaved: (contentlet) => this.#refreshRelatedItem(contentlet)
        });
    }

    /**
     * The origin of the in-place breadcrumb when the author opens `targetInode` from this field:
     * the content open in the editor, or, for an unsaved new translation, the version it came from
     * (`translationSourceInode`). Undefined when there is none, or when it is the target itself,
     * which tells the host to start a fresh trail.
     *
     * The origin is labeled with the current content's title only when it IS the current content.
     * The source version of a translation is another content: it gets an empty title, so its
     * already-cached title stands (`registerTitle` ignores empty titles).
     */
    #relatedOrigin(targetInode: string): { inode: string; title: string } | undefined {
        const current = this.#editContentStore.contentlet();
        const originInode = current?.inode ?? this.#editContentStore.translationSourceInode();

        if (!originInode || originInode === targetInode) {
            return undefined;
        }

        return {
            inode: originInode,
            title: originInode === current?.inode ? (current?.title ?? '') : ''
        };
    }

    /**
     * Places each save of content created from this field: the first save adds the row, later
     * saves of the same content refresh it (FR-030). The panel the host opens reports every save,
     * not only the last, so adding on each one would list the same content several times.
     *
     * Adding writes the new value to the form, since relating new content is an edit to the
     * relationship. Refreshing a row doesn't.
     */
    #upsertRelatedItem(contentlet: DotCMSContentlet): void {
        const listed = this.$state.data().some((item) => item.identifier === contentlet.identifier);

        if (listed) {
            this.#refreshRelatedItem(contentlet);

            return;
        }

        this.#updateItems([...this.$state.data(), this.#withResolvedLanguage(contentlet)]);
    }

    /**
     * Refreshes the row of a related content that was just edited in a side panel, so the table
     * shows its new title and status instead of the version from before the edit.
     *
     * The row is found by identifier, since a save mints a new inode. The relationship itself did
     * not change, so this never writes to the form. Content that is no longer related is ignored.
     */
    #refreshRelatedItem(contentlet: DotCMSContentlet): void {
        const saved = this.#withResolvedLanguage(contentlet);

        patchState(this.$state, ({ data }) => ({
            data: data.map((item) => (item.identifier === saved.identifier ? saved : item))
        }));
    }

    /**
     * Fills in a saved contentlet's `language` object so the Locales column can render it.
     *
     * Related items normally reach the table through the parent's `depth` fetch, where each child
     * carries a full `DotLanguage` (`{ language: 'English', languageCode: 'en', ... }`) — which is
     * what the `language` pipe formats. A contentlet returned by a workflow action does NOT: it
     * carries only `languageId`, so the pipe yields an empty label and the column renders blank
     * until the parent is saved and the field re-initializes from a depth fetch.
     *
     * Both paths that put a just-saved contentlet in the table (creating content from this field,
     * and refreshing a row edited in a side panel) therefore resolve the language here, from the
     * locales the editor has already loaded — every system language, so a lookup by id always
     * resolves. Left untouched when the contentlet already has one, or when the id cannot be
     * matched (the column stays blank rather than showing something wrong).
     */
    #withResolvedLanguage(contentlet: DotCMSContentlet): DotCMSContentlet {
        if (contentlet.language) {
            return contentlet;
        }

        const locale = this.#editContentStore
            .locales()
            ?.find((candidate) => candidate.id === contentlet.languageId);

        return locale ? { ...contentlet, language: locale } : contentlet;
    }

    /**
     * Shows the existing content dialog.
     */
    showExistingContentDialog() {
        if (this.$isAddDisabled()) {
            return;
        }

        const settings = this.$state.settings();

        // Without the related content type or the relationship descriptor there is nothing to
        // pick against.
        if (!settings) {
            return;
        }

        const { contentTypeId, relationships, selectionMode } = settings;

        const hasSiteFolder = this.#hasHostFolderField();
        const contentlet = this.$contentlet();
        const localeId = this.#editContentStore.currentLocale()?.id;

        this.#dialogRef = this.#dialogService.open(AddRelationshipsComponent, {
            // The dialog renders its own header (title + full screen + ✕), so PrimeNG's chrome
            // header is hidden to avoid a second one stacked above it.
            showHeader: false,
            appendTo: 'body',
            baseZIndex: 10000,
            closable: true,
            closeOnEscape: true,
            draggable: false,
            keepInViewport: true,
            modal: true,
            resizable: false,
            position: 'center',
            // Full screen runs through PrimeNG's own maximized state, driven from this
            // dialog's header. No maximize button is rendered — PrimeNG's lives in the
            // header we hid. The Image Editor omits this flag and still works, but the
            // Asset Picker sets it deliberately and is the closer analogue.
            maximizable: true,
            // Windowed size as a single `width`/`height`, never `90%` capped by an inline
            // `max-width`: those caps survive maximisation and keep clamping the dialog, which is
            // why the full-screen toggle appeared to do nothing. Same reasoning — and the same
            // shape — as the Asset Picker and the Image Editor.
            //
            // `.p-dialog` is capped at `max-height: 90%` by the theme, so asking for more than
            // 90vh would have no effect anyway.
            width: 'min(90vw, 114rem)',
            height: 'min(90vh, 68rem)',
            // The dialog fills its host so it can grow with the full-screen toggle.
            contentStyle: { height: '100%', overflow: 'hidden', padding: '0' },
            maskStyleClass: 'p-dialog-mask-dynamic p-dialog-relationship-field',
            data: {
                // No `contentTypeName`: the field does not know it, so the title is generic (#39164).
                contentTypeId,
                selectionMode,
                // The contentlets, not their ids. The dialog seeds its selection from these and
                // never rebuilds it from a search response, so an already-related item the search
                // does not return — another locale, a later page, an index that has not caught up
                // (ADR-0018) — is still related when the editor confirms.
                selected: this.$state.data(),
                // From the settings, not the field: `getRelationshipSettings` validated these, and
                // the guard above means a field whose `relationships` the server left unusable never
                // gets this far.
                cardinality: relationships.cardinality,
                parentContentTypeId: this.$field().contentTypeId,
                fieldVariable: this.$field().variable,
                isParentField: relationships.isParentField,
                currentContentIdentifier: contentlet?.identifier ?? null,
                contentletContext: {
                    // A translation copied from another language keeps the source contentlet, and
                    // its language, until the first save.
                    languageId: this.#editContentStore.isCopyingLocale()
                        ? localeId
                        : (contentlet?.languageId ?? localeId),
                    ...(hasSiteFolder && {
                        host: contentlet?.host,
                        hostName: contentlet?.hostName,
                        folder: contentlet?.folder,
                        url: contentlet?.url
                    })
                }
            }
        });

        this.#dialogRef.onClose
            .pipe(
                // Nullish is a cancel and leaves the relationship alone — PrimeNG closes with
                // `undefined` on X/Escape, and `null` reaches here too. An **empty array** is the
                // opposite: a confirmed empty selection, which must be applied, because it is how
                // the editor unrelates the last item. A truthiness check happens to admit `[]`,
                // but only by accident; this states the rule.
                filter((items): items is DotCMSContentlet[] => items != null),
                takeUntilDestroyed(this.#destroyRef)
            )
            .subscribe((items: DotCMSContentlet[]) => {
                this.#updateItems([...items]);
            });
    }

    /**
     * Persists row order after a PrimeNG table row reorder.
     *
     * `[value]` is bound to a copy, so PrimeNG mutates that transient array in place via
     * `ObjectUtils.reorderArray` and leaves the full list untouched. The reorder is therefore
     * applied to a copy of the whole list and persisted back.
     *
     * The indices need no translation: the rendered rows are a **prefix** of the data, so a row's
     * index on screen is its index in the list.
     */
    onRowReorder(event: TableRowReorderEvent) {
        const dragIndex = event?.dragIndex;
        const dropIndex = event?.dropIndex;
        if (this.$isInteractionDisabled() || dragIndex == null || dropIndex == null) {
            return;
        }

        const reorderedData = [...this.$state.data()];
        const [movedItem] = reorderedData.splice(dragIndex, 1);
        reorderedData.splice(dropIndex, 0, movedItem);

        this.#updateItems(reorderedData);
    }

    /** Switches between every related item and the first page. Never changes the value. */
    protected toggleShowAll(): void {
        patchState(this.$state, ({ showingAll }) => ({ showingAll: !showingAll }));
    }

    /**
     * Asks the editor's host to create content of the related type, joined to this relationship
     * (#38303, R8). The host opens the panel (over the full-screen editor, or stacked over the
     * panel this editor is in); the field only places what it saves, on every save
     * (`#upsertRelatedItem`).
     *
     * The host also picks the editor, new or legacy, and titles the panel after the type.
     */
    showCreateNewContentDialog(): void {
        const settings = this.$state.settings();
        if (this.$isAddDisabled() || !settings) {
            return;
        }

        const { contentTypeId, relationships } = settings;

        this.#host.openContent({
            request: {
                mode: 'new',
                contentType: contentTypeId,
                relationship: {
                    parentContentletId: this.$contentlet()?.inode,
                    relationshipName: this.$field()?.variable,
                    // The descriptor `getRelationshipSettings` built, which already applied the
                    // parent-side default for a payload that omitted the flag.
                    isParent: relationships.isParentField
                }
            },
            source: 'relationship',
            onSaved: (contentlet) => this.#upsertRelatedItem(contentlet)
        });
    }

    /**
     * Applies a change the author made to the related items (adding, removing or reordering) and
     * writes the identifiers to the form.
     *
     * Only those actions may call it. The edit form already builds this value from the contentlet,
     * and the server reads an empty one as "remove every relationship", so writing it from a load
     * would delete relationships whenever that load is slow or fails (#39160).
     */
    #updateItems(data: DotCMSContentlet[]): void {
        patchState(this.$state, { data });
        this.#formValue = this.#valueOf(data);
        this.onChange(this.#formValue);
        this.onTouched();
    }

    /**
     * Shows the related items at once, from the contentlet. In a new translation, the items'
     * translated versions load in the background and never change which items are related.
     *
     * A new version shows its own items, and the edit form rebuilds its value from them. The same
     * version can also load again while the form keeps unsaved changes: after a related item was
     * saved elsewhere, or when a translation moves on to another language. Then the rows are the ones
     * the form holds, with their details refreshed. A manual translation has no contentlet, and the
     * field keeps the items it was showing.
     */
    readonly #initialize = rxMethod<{
        field: ContentTypeRelationshipField;
        contentlet: DotCMSContentlet | null;
        targetLanguage?: DotLanguage;
    }>(
        pipe(
            switchMap(({ field, contentlet, targetLanguage }) => {
                const shown = this.$state.data();
                const saved = contentlet
                    ? getRelationshipFromContentlet({ contentlet, variable: field.variable })
                    : shown;

                const version = versionOf(contentlet, field.variable);
                const isSameVersion = version === null || version === this.#loadedVersion;
                const data =
                    isSameVersion && this.#formValue !== null
                        ? relatedItemsOf(this.#formValue, saved, shown)
                        : saved;

                this.#loadedVersion = version ?? this.#loadedVersion ?? '';

                const settings = this.#readSettings(field);

                patchState(this.$state, { data, settings, isInvalid: !settings });

                if (!isSameVersion) {
                    this.#formValue = data.map(({ identifier }) => identifier).join(',');
                }

                this.#trackUnseen(data);

                return this.#loadTranslations(data, targetLanguage);
            })
        )
    );

    /** Reads the field's settings; null when its definition is not usable. */
    #readSettings(field: ContentTypeRelationshipField): RelationshipFieldSettings | null {
        try {
            return getRelationshipSettings(field);
        } catch (error) {
            console.error('Relationship field: invalid definition', error);

            return null;
        }
    }

    /**
     * Shows each related item in the language being translated into, when it has that version. Only
     * replaces rows that are still the ones it looked up, so an item the author removed, reordered
     * or edited meanwhile stays as they left it.
     */
    #loadTranslations(items: DotCMSContentlet[], language?: DotLanguage): Observable<unknown> {
        if (!language?.id || !items.length) {
            return EMPTY;
        }

        return forkJoin(
            items.map((item) =>
                this.#dotEditContentService
                    .getContentById({ id: item.identifier, languageId: language.id })
                    .pipe(
                        map((fetched) => ({ ...fetched, language })),
                        // No version in that language: the original row stays. Its Locales cell
                        // may be blank, since its language can be a string.
                        catchError(() => of(item))
                    )
            )
        ).pipe(
            tap((versions) => {
                const translationOf = new Map(items.map((item, index) => [item, versions[index]]));

                patchState(this.$state, ({ data }) => ({
                    data: data.map((item) => translationOf.get(item) ?? item)
                }));
            })
        );
    }

    /**
     * Loads the content the form's value names and the list does not have, and shows it in its place.
     * Another field can set such a value (`DotCustomFieldApi`).
     *
     * Content that can't be loaded gets no row, but stays in the value: see `#valueOf`.
     */
    readonly #loadUnseen = rxMethod<string[]>(
        pipe(
            switchMap((ids) =>
                ids.length ? forkJoin(ids.map((id) => this.#loadRelated(id))) : EMPTY
            ),
            tap((loaded: (DotCMSContentlet | null)[]) => {
                const value = this.#formValue ?? '';
                const items = relatedItemsOf(
                    value,
                    this.$state.data(),
                    loaded.filter((item): item is DotCMSContentlet => !!item)
                );

                patchState(this.$state, { data: items });
                this.#unseenIds = unseenIdsOf(value, items);
            })
        )
    );

    /** Loads one content in the editor's language or, without that version, in any; null if it fails. */
    #loadRelated(id: string): Observable<DotCMSContentlet | null> {
        const languageId = this.#editContentStore.currentLocale()?.id;

        return this.#dotEditContentService.getContentById({ id, languageId }).pipe(
            catchError(() => this.#dotEditContentService.getContentById({ id })),
            map((item) => this.#withResolvedLanguage(item)),
            catchError(() => of(null))
        );
    }

    /** Notes which content of the form's value the list does not have, and asks to load it. */
    #trackUnseen(items: DotCMSContentlet[]): void {
        this.#unseenIds = unseenIdsOf(this.#formValue ?? '', items);
        this.#$idsToLoad.set(this.#unseenIds);
    }

    /**
     * The form value for a list: its items, then the content it could not show, so an edit never
     * removes what the author can't see. An item takes its place when only one is allowed.
     */
    #valueOf(items: DotCMSContentlet[]): string {
        const isReplaced = this.$state.settings()?.selectionMode === 'single' && items.length > 0;

        this.#unseenIds = isReplaced ? [] : unseenIdsOf(this.#unseenIds.join(','), items);

        return [...items.map(({ identifier }) => identifier), ...this.#unseenIds].join(',');
    }

    /**
     * Whether the current content type has a Host-Folder field.
     * Used to determine whether to pre-populate site/folder filters.
     */
    readonly #hasHostFolderField = computed(() => {
        const fields = this.#editContentStore.contentType()?.fields ?? [];

        return fields.some((f) => f.fieldType === DotCMSFieldTypes.HOST_FOLDER);
    });
}
