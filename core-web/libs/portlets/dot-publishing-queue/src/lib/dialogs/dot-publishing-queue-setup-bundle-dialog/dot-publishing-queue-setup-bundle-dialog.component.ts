import { patchState, signalState } from '@ngrx/signals';
import { EMPTY, Observable, of } from 'rxjs';

import { Component, DestroyRef, Injector, OnInit, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';

import { ConfirmationService, MessageService } from 'primeng/api';
import { ButtonModule } from 'primeng/button';
import { ConfirmDialogModule } from 'primeng/confirmdialog';
import { DynamicDialogConfig, DynamicDialogRef } from 'primeng/dynamicdialog';
import { SkeletonModule } from 'primeng/skeleton';
import { TableModule } from 'primeng/table';
import { TagModule } from 'primeng/tag';
import { TooltipModule } from 'primeng/tooltip';

import { catchError, finalize, map, switchMap, take } from 'rxjs/operators';

/* eslint-disable @nx/enforce-module-boundaries */
// `DotPushPublishFormComponent` lives in apps/dotcms-ui (not yet promoted to
// shared libs). Same pattern as `dot-publishing-queue-table`. Tracked alongside
// the v1 consolidation work (#36048).

import { DotPushPublishFormComponent } from '@components/_common/forms/dot-push-publish-form/dot-push-publish-form.component';
import {
    DotContentChangeService,
    DotContentEditor,
    DotHttpErrorManagerService,
    DotMessageService,
    DotPublishingQueueService,
    DotPushPublishFiltersService
} from '@dotcms/data-access';
import {
    BundleAssetView,
    ComponentStatus,
    DotPushPublishData,
    DotPushPublishDialogData,
    PushBundleOperation
} from '@dotcms/dotcms-models';
import { DotEditContentOpenerService } from '@dotcms/edit-content';
import { DotCopyButtonComponent, DotMessagePipe, DotToastComponent } from '@dotcms/ui';
import { getDownloadLink } from '@dotcms/utils';

import {
    DotDownloadBundleFormComponent,
    DotDownloadBundleFormValue
} from '../../components/dot-download-bundle-form/dot-download-bundle-form.component';
import { DotSetupBundleStep } from '../../dot-publishing-queue.constants';
import {
    DotSetupBundleAssetsState,
    DotSetupBundleDialogData
} from '../../dot-publishing-queue.models';
import { injectAssetRowFocusReturn } from '../../util/asset-row-focus.util';
import { isEditableContentlet } from '../../util/editable-asset.util';
import { toPushBundleForm } from '../../util/push-bundle-form.util';

/** Map asset `type` string (lowercase, comes from `PusheableAsset.getType()`)
 * to a Material Symbols Rounded ligature name. Unknown types fall back to a
 * generic file icon. Rendered via `<span class="material-symbols-rounded">`. */
const TYPE_ICONS: Record<string, string> = {
    contentlet: 'description',
    contenttype: 'inventory_2',
    template: 'open_in_new',
    containers: 'grid_view',
    folder: 'folder',
    host: 'public',
    category: 'sell',
    links: 'link',
    workflow: 'settings',
    language: 'translate',
    rule: 'shield',
    user: 'person',
    osgi: 'inventory_2',
    relationship: 'share',
    experiment: 'bar_chart',
    variant: 'file_copy'
};

const ASSETS_PER_PAGE = 10;

/** Shown when a Publish & Expire would expire the bundle before, or as, it is published. */
const EXPIRE_BEFORE_PUBLISH_WARNING = 'publishing-queue.setup-bundle.warning.expire-before-publish';

/**
 * Set Up dialog for one New (unsent) bundle, opened from the bundle's "Set up"
 * button or row in the bundles table.
 *
 * Three steps inside one modal: `items` lists the bundle's assets (remove an
 * asset, or Remove / Download / Configure the bundle), `configure` embeds the
 * push-publish form and submits to `POST /api/v1/publishing/push/{bundleId}`,
 * `download` embeds the download-bundle form and fires `/api/bundle/_generate`.
 *
 * Self-contained state — does NOT mutate the bundles table store. The shell
 * refreshes the table when the dialog closes.
 */
@Component({
    selector: 'dot-publishing-queue-setup-bundle-dialog',
    imports: [
        ButtonModule,
        ConfirmDialogModule,
        SkeletonModule,
        TableModule,
        TagModule,
        DotToastComponent,
        TooltipModule,
        DotCopyButtonComponent,
        DotDownloadBundleFormComponent,
        DotMessagePipe,
        DotPushPublishFormComponent
    ],
    // `DotPushPublishFiltersService` is `providedIn: 'root'` (libs/data-access)
    // — both the embedded `<dot-push-publish-form>` and the download step's
    // `<dot-download-bundle-form>` inject the root-scoped singleton.
    //
    // MessageService: an asset row opens the side panel under this dialog's injector, and its
    // editor needs PrimeNG's MessageService. The admin root provides none (one there would hide the
    // page editor's), so the panel toasts through this one, in this template (#38303).
    providers: [ConfirmationService, MessageService],
    templateUrl: './dot-publishing-queue-setup-bundle-dialog.component.html',
    host: { class: 'flex h-full min-h-0 flex-col' }
})
export class DotPublishingQueueSetupBundleDialogComponent implements OnInit {
    readonly #publishingService = inject(DotPublishingQueueService);
    readonly #filtersService = inject(DotPushPublishFiltersService);
    readonly #httpErrorManager = inject(DotHttpErrorManagerService);
    readonly #confirmationService = inject(ConfirmationService);
    readonly #dotMessageService = inject(DotMessageService);
    readonly #destroyRef = inject(DestroyRef);
    readonly #contentChanges = inject(DotContentChangeService);
    readonly #opener = inject(DotEditContentOpenerService);
    /** The dialog's injector: a panel a row opens closes with the dialog. */
    readonly #injector = inject(Injector);
    readonly #dialogRef = inject(DynamicDialogRef, { optional: true });
    readonly #data = inject(DynamicDialogConfig).data as DotSetupBundleDialogData;

    readonly bundleId = this.#data.bundleId;
    readonly bundleName = this.#data.bundleName || this.#data.bundleId;

    /** The bundle's items, how their load went, and the page on screen. */
    readonly $assetsState = signalState<DotSetupBundleAssetsState>({
        assets: [],
        status: ComponentStatus.INIT,
        page: 1
    });

    protected readonly $assetsLoading = computed(
        () => this.$assetsState.status() === ComponentStatus.LOADING
    );
    protected readonly $assetsLoaded = computed(
        () => this.$assetsState.status() === ComponentStatus.LOADED
    );
    protected readonly $assetsFailed = computed(
        () => this.$assetsState.status() === ComponentStatus.ERROR
    );

    /** Puts focus back on a row once the assets have reloaded after its panel closed (FR-039). */
    readonly #focusRowAfterReload = injectAssetRowFocusReturn(
        computed(() => !this.$assetsLoading())
    );

    readonly assetsPerPage = ASSETS_PER_PAGE;

    /** Stable per-row keys — PrimeNG's `dataKey` skips `undefined` slots. */
    readonly assetsSkeleton = Array.from({ length: 6 }, (_, i) => ({
        asset: `__skel_${i}`
    }));

    /** `table-layout: fixed` + `width: 100%` so column widths are driven by the
     * header widths instead of by cell content. Without this, a long asset title
     * would push the table past the dialog width and trigger horizontal scroll. */
    readonly tableStyleFixed = { 'table-layout': 'fixed' as const, width: '100%' };

    readonly $step = signal<DotSetupBundleStep>(DotSetupBundleStep.ITEMS);
    protected readonly Step = DotSetupBundleStep;
    readonly $isSending = signal(false);

    /** Latest form value emitted by the embedded `<dot-push-publish-form>`. The
     * form re-emits on every keystroke; we just hold the most recent. */
    readonly $configureFormValue = signal<DotPushPublishData | null>(null);
    readonly $configureFormValid = signal(false);

    /** Latest form value from the embedded `<dot-download-bundle-form>`. */
    readonly $downloadFormValue = signal<DotDownloadBundleFormValue | null>(null);
    readonly $downloadFormValid = signal(false);

    /** True while a `_generate` POST is in flight — disables the Download
     * button and swaps its label so the user can't double-click. */
    readonly $isDownloading = signal(false);

    readonly $canDownload = computed(() => this.$downloadFormValid() && !this.$isDownloading());

    /** Inline warning shown in the configure footer when Send is clicked with an
     * incomplete form. Stored as an i18n key, resolved at render time. */
    readonly $validationWarningKey = signal<string | null>(null);

    /** Data fed to the embedded `<dot-push-publish-form>`. `assetIdentifier`
     * keys the env selector's "remember last push". */
    readonly configureFormData: DotPushPublishDialogData = {
        assetIdentifier: this.bundleId,
        title: this.bundleName,
        isBundle: true
    };

    readonly $pagedAssets = computed(() => {
        const start = (this.$assetsState.page() - 1) * ASSETS_PER_PAGE;
        return this.$assetsState.assets().slice(start, start + ASSETS_PER_PAGE);
    });

    readonly $assetsTotal = computed(() => this.$assetsState.assets().length);

    /** What the items table shows: placeholder rows while loading, else the page's items. */
    protected readonly $tableRows = computed(() =>
        this.$assetsLoading() ? this.assetsSkeleton : this.$pagedAssets()
    );

    protected readonly $isFirstAssetsPage = computed(() => this.$assetsState.page() <= 1);
    protected readonly $isLastAssetsPage = computed(
        () => this.$assetsState.page() * ASSETS_PER_PAGE >= this.$assetsTotal()
    );

    ngOnInit(): void {
        this.#loadAssets();

        // Every save and delete in a side panel, at any depth, reloads the bundle's assets:
        // content saved from a relationship inside the panel a row opened may be in it (T174).
        this.#contentChanges.edits$
            .pipe(takeUntilDestroyed(this.#destroyRef))
            .subscribe(() => this.#loadAssets());
    }

    onAssetsPagePrev(): void {
        const page = this.$assetsState.page();
        if (page > 1) {
            patchState(this.$assetsState, { page: page - 1 });
        }
    }

    onAssetsPageNext(): void {
        const maxPage = Math.max(1, Math.ceil(this.$assetsTotal() / ASSETS_PER_PAGE));
        const page = this.$assetsState.page();
        if (page < maxPage) {
            patchState(this.$assetsState, { page: page + 1 });
        }
    }

    typeIcon(type: string): string {
        return TYPE_ICONS[(type ?? '').toLowerCase()] ?? 'description';
    }

    /**
     * Asks for confirmation, then removes one asset from the bundle and reloads
     * the item list.
     *
     * @param asset the asset row whose delete button was clicked
     */
    onRemoveAsset(asset: BundleAssetView): void {
        this.#confirmationService.confirm({
            header: this.#dotMessageService.get(
                'publishing-queue.asset-list.remove-confirm.header'
            ),
            message: this.#dotMessageService.get(
                'publishing-queue.asset-list.remove-confirm.message',
                asset.title || asset.asset
            ),
            acceptLabel: this.#dotMessageService.get('publishing-queue.delete'),
            rejectLabel: this.#dotMessageService.get('publishing-queue.cancel'),
            rejectButtonStyleClass: 'p-button-text',
            defaultFocus: 'reject',
            closable: true,
            closeOnEscape: true,
            accept: () => {
                this.#publishingService
                    .removeAssetsFromBundle(this.bundleId, [asset.asset])
                    .pipe(
                        take(1),
                        catchError((error) => {
                            this.#httpErrorManager.handle(error);
                            return EMPTY;
                        })
                    )
                    .subscribe(() => this.#loadAssets());
            }
        });
    }

    /** Asks for confirmation, then deletes the whole bundle and closes the dialog. */
    onRemoveBundle(): void {
        this.#confirmationService.confirm({
            header: this.#dotMessageService.get('publishing-queue.delete.confirm.header'),
            message: this.#dotMessageService.get(
                'publishing-queue.delete.confirm.message',
                this.bundleName
            ),
            acceptLabel: this.#dotMessageService.get('publishing-queue.remove'),
            rejectLabel: this.#dotMessageService.get('publishing-queue.cancel'),
            acceptButtonStyleClass: 'p-button-primary',
            rejectButtonStyleClass: 'p-button-text',
            defaultFocus: 'reject',
            closable: true,
            closeOnEscape: true,
            accept: () => {
                this.#publishingService
                    .deleteBundle(this.bundleId)
                    .pipe(
                        take(1),
                        catchError((error) => {
                            this.#httpErrorManager.handle(error);
                            return EMPTY;
                        })
                    )
                    .subscribe(() => this.#dialogRef?.close());
            }
        });
    }

    onOpenDownloadStep(): void {
        this.$downloadFormValue.set(null);
        this.$downloadFormValid.set(false);
        this.$step.set(DotSetupBundleStep.DOWNLOAD);
    }

    onDownloadFormValue(value: DotDownloadBundleFormValue): void {
        this.$downloadFormValue.set(value);
    }

    onDownloadFormValid(valid: boolean): void {
        this.$downloadFormValid.set(valid);
    }

    /**
     * Submits the download-bundle form. Same endpoint, payload and blob-anchor
     * click as the legacy `DotDownloadBundleDialogComponent`, but through
     * `DotPublishingQueueService.generateBundle` so auth and error interceptors
     * apply.
     */
    onDownload(): void {
        const value = this.$downloadFormValue();
        if (!value || !this.$downloadFormValid() || this.$isDownloading()) {
            return;
        }

        this.$isDownloading.set(true);
        this.#publishingService
            .generateBundle(this.bundleId, value.operation, value.filterKey)
            .pipe(
                take(1),
                catchError((error) => {
                    this.#httpErrorManager.handle(error);
                    return EMPTY;
                }),
                finalize(() => this.$isDownloading.set(false))
            )
            .subscribe(({ blob, filename }) => {
                getDownloadLink(blob, filename).click();
                this.onBackToItems();
            });
    }

    onOpenConfigureStep(): void {
        this.$validationWarningKey.set(null);
        this.$step.set(DotSetupBundleStep.CONFIGURE);
    }

    onBackToItems(): void {
        this.$step.set(DotSetupBundleStep.ITEMS);
        this.$validationWarningKey.set(null);
    }

    onConfigureFormValue(value: DotPushPublishData): void {
        this.$configureFormValue.set(value);
        // The dates are being edited: a warning about their order no longer applies.
        if (this.$validationWarningKey() === EXPIRE_BEFORE_PUBLISH_WARNING) {
            this.$validationWarningKey.set(null);
        }
    }

    onConfigureFormValid(valid: boolean): void {
        this.$configureFormValid.set(valid);
        // As soon as the form becomes valid, drop the "please complete required
        // fields" warning that a prior Send click may have surfaced.
        if (valid) {
            this.$validationWarningKey.set(null);
        }
    }

    /** Closes the dialog via the custom header's X button. */
    closeDialog(): void {
        this.#dialogRef?.close();
    }

    /**
     * Pushes the bundle with the configured form and closes the dialog on
     * success. Send stays clickable with an incomplete form so the click can
     * explain what is missing instead of doing nothing. A bundle with no items, and a
     * Publish & Expire whose expire date is not after its publish date, are refused the
     * same way.
     */
    onSend(): void {
        // A bundle with no items, once pushed, leaves the queue altogether: neither New nor sent.
        if (this.$assetsTotal() === 0) {
            this.$validationWarningKey.set('publishing-queue.setup-bundle.warning.no-items');
            return;
        }
        const value = this.$configureFormValue();
        if (!value || !this.$configureFormValid()) {
            this.$validationWarningKey.set('publishing-queue.setup-bundle.warning.form-invalid');
            return;
        }
        if (expiresBeforePublishing(value)) {
            this.$validationWarningKey.set(EXPIRE_BEFORE_PUBLISH_WARNING);
            return;
        }

        this.$isSending.set(true);
        this.#defaultFilterKey(value.filterKey)
            .pipe(
                switchMap((defaultFilterKey) =>
                    this.#publishingService.pushBundle(
                        this.bundleId,
                        toPushBundleForm(value, defaultFilterKey)
                    )
                ),
                take(1),
                catchError((error) => {
                    this.#httpErrorManager.handle(error);
                    return EMPTY;
                }),
                finalize(() => this.$isSending.set(false))
            )
            .subscribe(() => this.#dialogRef?.close());
    }

    /**
     * The default filter's key, asked for only when the form has no filter, as on a Remove. The
     * server requires a filter for every operation, and the default is what it uses for an
     * unknown one, so sending it changes nothing about the push.
     *
     * @param chosen the filter the form has, if any
     * @returns the default filter's key, or an empty string when the form has one or none is default
     */
    #defaultFilterKey(chosen: string | undefined): Observable<string> {
        if (chosen) {
            return of('');
        }

        return this.#filtersService
            .get()
            .pipe(map((filters) => filters.find((filter) => filter.defaultFilter)?.key ?? ''));
    }

    /** Loads the items again after a failed load. */
    protected retryLoadAssets(): void {
        this.#loadAssets();
    }

    #loadAssets(): void {
        patchState(this.$assetsState, { assets: [], status: ComponentStatus.LOADING });
        this.#publishingService
            .getBundleAssets(this.bundleId)
            .pipe(
                take(1),
                catchError((error) => {
                    this.#httpErrorManager.handle(error);
                    patchState(this.$assetsState, { status: ComponentStatus.ERROR });
                    return EMPTY;
                })
            )
            .subscribe((assets) => {
                // Removing the last asset of the last page would leave an empty page.
                const maxPage = Math.max(1, Math.ceil(assets.length / ASSETS_PER_PAGE));
                patchState(this.$assetsState, {
                    assets,
                    page: Math.min(this.$assetsState.page(), maxPage),
                    status: ComponentStatus.LOADED
                });
            });
    }

    /** Template helper: only contentlet rows open, so only they get the pointer cursor. */
    protected readonly isEditableContentlet = isEditableContentlet;

    /**
     * Opens a contentlet row in the side panel over this dialog, in whichever editor its type uses
     * (#38303). A save or a delete reloads the bundle's assets through the content change
     * notification. The close reloads them again only after the legacy editor, whose workflow
     * actions report nothing, and puts focus back on the row once they have rendered. Other rows
     * do nothing.
     *
     * @param asset The clicked row.
     */
    onSelectAssetRow(asset: BundleAssetView): void {
        if (!isEditableContentlet(asset)) {
            return;
        }

        let editor: DotContentEditor | null = null;

        this.#opener.open(
            {
                mode: 'edit',
                inode: asset.inode,
                // The variable: the opener looks the type up by it to choose the editor.
                contentType: asset.content_type_variable,
                portletId: 'publishing-queue'
            },
            {
                injector: this.#injector,
                editorResolved: (resolved) => (editor = resolved),
                closed: () => {
                    if (editor !== 'new') {
                        this.#loadAssets();
                    }

                    this.#focusRowAfterReload(asset.asset);
                },
                // In the portlet's URL: on load the portlet reopens the panel over the list (#38303).
                url: {}
            }
        );
    }
}

/**
 * Whether a Publish & Expire expires no later than it publishes. The expire would then run first
 * and remove nothing, and the content would stay published. Both dates come from the same form
 * and timezone, so their instants compare directly.
 */
function expiresBeforePublishing(value: DotPushPublishData): boolean {
    if (
        value.pushActionSelected !== PushBundleOperation.PUBLISH_EXPIRE ||
        !value.publishDate ||
        !value.expireDate
    ) {
        return false;
    }

    return new Date(value.expireDate).getTime() <= new Date(value.publishDate).getTime();
}
