import { DOCUMENT } from '@angular/common';
import { Component, computed, effect, inject, OnInit, Renderer2, signal } from '@angular/core';

import { ButtonModule } from 'primeng/button';
import { Dialog } from 'primeng/dialog';
import { DynamicDialogConfig, DynamicDialogRef } from 'primeng/dynamicdialog';
import { TooltipModule } from 'primeng/tooltip';

import { DotMessageService } from '@dotcms/data-access';
import { DotCMSContentlet, DotContentDriveBrowseItem } from '@dotcms/dotcms-models';
import {
    applyDialogFullscreen,
    prefersReducedMotion,
    DotDialogComponent,
    DotDialogContentComponent,
    DotDialogFooterComponent,
    DotDialogHeaderComponent,
    DotFilterBarComponent,
    DotFolderListViewComponent,
    DotLanguageFilterChipComponent,
    DotMessagePipe,
    DotSearchInputComponent
} from '@dotcms/ui';

import { AddRelationshipsFooterComponent } from './components/footer/footer.component';
import { AddRelationshipsSiteChipComponent } from './components/site-chip/add-relationships-site-chip.component';
import { AddRelationshipsInput, AddRelationshipsResult } from './models/add-relationships.models';
import { provideAddRelationshipsFilterFacade } from './store/add-relationships-filter-facade';
import { AddRelationshipsStore } from './store/add-relationships.store';

/**
 * The "Add Relationships" dialog.
 *
 * Composes the shared search surface — `dot-search-input`, `dot-filter-bar` and
 * `dot-folder-list-view` — rather than reusing the AssetPicker shell, because the design has no
 * folder-tree sidebar: content of an arbitrary content type is not folder-scoped, so the folder
 * scope is a chip.
 *
 * It lives in `@dotcms/edit-content` and not in `@dotcms/ui`, and that is not a preference. The
 * shared library is compiled into the legacy custom-element bundle and `edit-content` already
 * depends on it in ~98 files, so importing this from there would be circular *and* would drag the
 * whole feature library into that bundle. The one place shared code needs to open this dialog —
 * Content Drive's field-filter chip — inverts the dependency through `DOT_RELATIONSHIP_PICKER`
 * instead.
 *
 * **Two consumers, and they are not symmetric.** See
 * `specs/37192-relationship-field-assetpicker/contracts/relationship-picker.contract.md`.
 */
@Component({
    selector: 'dot-add-relationships',
    imports: [
        ButtonModule,
        TooltipModule,
        DotDialogComponent,
        DotDialogHeaderComponent,
        DotDialogContentComponent,
        DotDialogFooterComponent,
        DotFilterBarComponent,
        DotFolderListViewComponent,
        DotLanguageFilterChipComponent,
        DotSearchInputComponent,
        DotMessagePipe,
        AddRelationshipsSiteChipComponent,
        AddRelationshipsFooterComponent
    ],
    templateUrl: './add-relationships.component.html',
    providers: [AddRelationshipsStore, provideAddRelationshipsFilterFacade()]
})
export class AddRelationshipsComponent implements OnInit {
    protected readonly store = inject(AddRelationshipsStore);

    readonly #dialogRef = inject(DynamicDialogRef);
    readonly #dialogConfig =
        inject<DynamicDialogConfig<AddRelationshipsInput>>(DynamicDialogConfig);

    /**
     * Whether the dialog is expanded.
     *
     * The flag is all this component owns; **resizing the host `.p-dialog` is separate work** and
     * was the missing half — the toggle flipped a signal nothing reacted to, so the button did
     * nothing at all. Same split the AssetPicker uses, through the same shared helper.
     */
    readonly #isFullscreen = signal(false);

    /** PrimeNG's dialog, when this component is rendered inside one. */
    readonly #dialog = inject(Dialog, { optional: true });
    readonly #renderer = inject(Renderer2);
    readonly #document = inject(DOCUMENT);
    readonly #dotMessageService = inject(DotMessageService);

    protected readonly $selectionMode = computed(
        () => this.#dialogConfig.data?.selectionMode ?? 'multiple'
    );

    /**
     * Whether the editor may choose the language. Not when the dialog was opened for content in a
     * given language: the list is then limited to it. Content Drive's filter gives none.
     */
    protected readonly $showLanguageFilter = computed(
        () => !this.#dialogConfig.data?.contentletContext?.languageId
    );

    /**
     * Dialog title. A picker is titled "Select …" after what it picks — the target content type
     * when the caller knows it, otherwise the generic "Select Content". It no longer repeats the
     * footer's "Add Relationships" button.
     */
    protected readonly $title = computed(() => {
        const contentTypeName = this.#dialogConfig.data?.contentTypeName;

        return contentTypeName
            ? this.#dotMessageService.get('dot.relationship.add.dialog.title', contentTypeName)
            : this.#dotMessageService.get('dot.asset.picker.header.browse');
    });

    /**
     * Why each claimed row is refused, for the list's tooltip: the item that already holds it, or
     * a generic line when that item has no title. A greyed-out row with nothing saying why reads
     * as a fault (#37958).
     */
    protected readonly $unselectableReasons = computed(() => {
        const reasons: Record<string, string> = {};

        for (const [identifier, holder] of this.store.constrainedIdentifiers()) {
            reasons[identifier] = holder
                ? this.#dotMessageService.get(
                      'dot.file.relationship.dialog.content.already.related.to',
                      holder
                  )
                : this.#dotMessageService.get(
                      'dot.file.relationship.dialog.content.already.related'
                  );
        }

        return reasons;
    });

    protected readonly $searchTerm = computed(() => {
        const title = this.store.getFilterValue('title');

        return Array.isArray(title) ? (title[0] ?? '') : (title ?? '');
    });

    /** Material Symbol ligature, matching the Asset Picker and the Image Editor. */
    protected readonly $fullscreenIcon = computed(() =>
        this.#isFullscreen() ? 'close_fullscreen' : 'open_in_full'
    );

    protected readonly $isFullscreen = this.#isFullscreen.asReadonly();

    protected readonly $fullscreenLabel = computed(() =>
        this.#isFullscreen()
            ? 'dot.relationship.add.dialog.fullscreen.exit.aria'
            : 'dot.relationship.add.dialog.fullscreen.enter.aria'
    );

    constructor() {
        // The dialog owns its own header, so it owns full screen too: resize the host `.p-dialog`
        // whenever the flag flips. Requires `maximizable: true` in the dialog config — without it
        // PrimeNG ignores `maximize()` and the class alone fights the inline size.
        effect(() =>
            applyDialogFullscreen({
                dialog: this.#dialog,
                renderer: this.#renderer,
                on: this.#isFullscreen(),
                prefersReducedMotion: prefersReducedMotion(this.#document)
            })
        );
    }

    ngOnInit(): void {
        const input = this.#dialogConfig.data;

        if (!input) {
            return;
        }

        this.store.initialize(input);
        this.store.load();
    }

    protected toggleFullscreen(): void {
        this.#isFullscreen.update((value) => !value);
    }

    protected onSearch(term: string): void {
        if (term) {
            this.store.patchFilters({ title: term });
        } else {
            this.store.removeFilter('title');
        }

        this.store.load();
    }

    /**
     * The shared list reports what is checked **on the current page**. The store reconciles that
     * against the accumulated selection, so picks made on another page — or seeded by the caller
     * and never listed at all — survive.
     */
    protected onSelectionChange(items: DotContentDriveBrowseItem[]): void {
        const checked = new Set(items.map((item) => item.identifier));

        for (const item of this.store.items()) {
            const isChecked = checked.has(item.identifier);

            if (isChecked !== this.store.$isSelected()(item.identifier)) {
                this.store.toggleSelection(item as DotCMSContentlet);
            }
        }
    }

    /**
     * Moves to the page the footer asked for, carrying its page size.
     *
     * The size travels because the shared list offers 20/40/60 and the store has to fetch what the
     * table is about to render — dropping it left the two disagreeing about how big a page is.
     * Leaves the selection alone, like every browse path.
     */
    protected onPaginate(event: { first?: number; rows?: number; page?: number }): void {
        // Both can legitimately be 0, so check presence rather than truthiness.
        if (event.rows === undefined || event.first === undefined) {
            return;
        }

        // `page` arrives 1-based — the shared list computes `Math.floor(first / rows) + 1` and
        // falls back to 1 — and `setPage` takes it 1-based too. Adding one here shifted every
        // request a page ahead of the paginator: the cursor for that page had never been
        // bookmarked, so `buildRequest` fell back to `contentCursor: 0` and re-fetched page one
        // while the footer showed page two. Same reading as the AssetPicker's handler.
        this.store.setPage(event.page ?? 1, event.rows);
        this.store.load();
    }

    protected onSort(event: { field?: string; order?: number }): void {
        this.store.setSort({
            field: event.field ?? 'modDate',
            order: event.order === 1 ? 'asc' : 'desc'
        });
    }

    /**
     * Closes with the editor's whole selection.
     *
     * An **empty array is a real result** — it means they unchecked everything, and the
     * relationship is emptied. That is why the confirm button carries no `disabled` binding.
     */
    protected confirm(): void {
        const result: AddRelationshipsResult = this.store.$selectedItems() as DotCMSContentlet[];
        this.#dialogRef.close(result);
    }

    /**
     * Closes with `undefined`, which the caller must not confuse with a confirmed empty selection:
     * one leaves the relationship untouched, the other empties it.
     */
    protected cancel(): void {
        this.#dialogRef.close(undefined);
    }
}
