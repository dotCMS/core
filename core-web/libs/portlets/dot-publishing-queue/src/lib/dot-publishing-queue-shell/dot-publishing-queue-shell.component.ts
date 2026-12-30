import { signalMethod } from '@ngrx/signals';

import { Component, effect, inject, Injector, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ActivatedRoute } from '@angular/router';

import { ConfirmationService, MessageService } from 'primeng/api';
import { ConfirmDialogModule } from 'primeng/confirmdialog';
import { DialogService, DynamicDialogRef } from 'primeng/dynamicdialog';

import { take } from 'rxjs/operators';

import { DotContentChangeService, DotMessageService } from '@dotcms/data-access';
import { PublishAuditStatus } from '@dotcms/dotcms-models';
import {
    DotEditContentOpenerService,
    DotEditContentRequest,
    DotPanelUrlStateService,
    readPanelUrlIntent
} from '@dotcms/edit-content';
import { DotToastComponent } from '@dotcms/ui';

import { DotPublishingQueueToolbarComponent } from '../components/dot-publishing-queue-toolbar/dot-publishing-queue-toolbar.component';
import { DotPublishingEnvironmentsDialogComponent } from '../dialogs/dot-publishing-environments-dialog/dot-publishing-environments-dialog.component';
import { DotSaveWarning } from '../dialogs/dot-publishing-environments-dialog/dot-publishing-environments.models';
import { savedWithWarningToast } from '../dialogs/dot-publishing-environments-dialog/dot-saved-with-warning-toast';
import { DotPublishingQueueAssetListDialogHeaderComponent } from '../dialogs/dot-publishing-queue-asset-list-dialog/dot-publishing-queue-asset-list-dialog-header.component';
import { DotPublishingQueueAssetListDialogComponent } from '../dialogs/dot-publishing-queue-asset-list-dialog/dot-publishing-queue-asset-list-dialog.component';
import { DotPublishingQueueBundleDetailsDialogComponent } from '../dialogs/dot-publishing-queue-bundle-details-dialog/dot-publishing-queue-bundle-details-dialog.component';
import { DotPublishingQueueSetupBundleDialogComponent } from '../dialogs/dot-publishing-queue-setup-bundle-dialog/dot-publishing-queue-setup-bundle-dialog.component';
import { DotPublishingQueueUploadDialogComponent } from '../dialogs/dot-publishing-queue-upload-dialog/dot-publishing-queue-upload-dialog.component';
import { DotPublishingQueueTableComponent } from '../dot-publishing-queue-table/dot-publishing-queue-table.component';
import { DotSetupBundleDialogData } from '../dot-publishing-queue.models';
import { DotPublishingQueueStore } from '../store/dot-publishing-queue.store';

/** Statuses for which the bundle hasn't yet been packed — assets can still be
 * edited from the asset list dialog. Anything else is read-only (already in
 * `publish_audit`). SCHEDULED bundles are queued for a future publish date but
 * haven't been picked up by the cron yet, so removing an asset is still safe —
 * the BE only rejects removal for `in progress` bundles. */
const EDITABLE_ASSET_STATUSES = new Set<PublishAuditStatus | null>([
    null,
    PublishAuditStatus.BUNDLE_REQUESTED,
    PublishAuditStatus.WAITING_FOR_PUBLISHING,
    PublishAuditStatus.SCHEDULED
]);

/** What the Publishing Environments dialog closes with after a Save in which every change succeeded. */
interface DotEnvironmentsDialogResult {
    saved?: number;
    warnings?: DotSaveWarning[];
}
@Component({
    selector: 'dot-publishing-queue-shell',
    imports: [
        ConfirmDialogModule,
        DotToastComponent,
        DotPublishingQueueToolbarComponent,
        DotPublishingQueueTableComponent
    ],
    providers: [
        DotPublishingQueueStore,
        DialogService,
        ConfirmationService,
        // A panel reopened over the list from the URL lives under this component's injector, and
        // its editor needs PrimeNG's MessageService. The admin root provides none (one there would
        // hide the page editor's), so the panel toasts through this one, in this template (#38303).
        MessageService
    ],
    templateUrl: './dot-publishing-queue-shell.component.html',
    host: { class: 'flex flex-col h-full min-h-0 block' }
})
export class DotPublishingQueueShellComponent {
    readonly #store = inject(DotPublishingQueueStore);
    readonly #dialogService = inject(DialogService);
    readonly #confirmationService = inject(ConfirmationService);
    readonly #dotMessageService = inject(DotMessageService);
    /** The shell's own toast (see `providers`). */
    readonly #toast = inject(MessageService);
    readonly #route = inject(ActivatedRoute);
    readonly #opener = inject(DotEditContentOpenerService);
    readonly #panelUrl = inject(DotPanelUrlStateService);
    /** The shell's injector: a panel reopened over the list closes with the portlet. */
    readonly #injector = inject(Injector);

    #detailRef: DynamicDialogRef | null = null;
    #uploadRef: DynamicDialogRef | null = null;
    #environmentsRef: DynamicDialogRef | null = null;
    #assetListRef: DynamicDialogRef | null = null;
    #setupRef: DynamicDialogRef | null = null;

    /** Opens or closes the Set Up dialog as the bundle it is for changes. */
    readonly #onSetupBundleChange = signalMethod<string | null>((bundleId) =>
        this.#syncSetup(bundleId)
    );

    constructor() {
        effect(() => {
            const bundleId = this.#store.selectedBundleId();
            untracked(() => this.#syncAssetList(bundleId));
        });

        effect(() => {
            const bundleId = this.#store.detailBundleId();
            untracked(() => this.#syncDetail(bundleId));
        });

        this.#onSetupBundleChange(this.#store.setupBundleId);

        // Every save and delete in a side panel over the list, at any depth, reloads the list
        // (T174). Not while the asset list or the Set Up dialog is open: a content change moves
        // no bundle row, and the dialog reloads its own list (#38303).
        inject(DotContentChangeService)
            .edits$.pipe(takeUntilDestroyed())
            .subscribe(() => {
                if (!this.#store.selectedBundleId() && !this.#store.setupBundleId()) {
                    this.#store.refresh();
                }
            });

        this.#openFromUrl();
    }

    /**
     * Opens what the URL names, once, on load (#38303, FR-049). A row opened from the asset list or
     * the Set Up dialog wrote its panel to the URL; a refresh or a shared link reopens it over the
     * list, without the dialog it came from. A link the author cannot have meant (a panel param of
     * the wrong shape, or two panels) opens nothing, shows the standard error and loses its params.
     */
    #openFromUrl(): void {
        const intent = readPanelUrlIntent(this.#route.snapshot.queryParams);

        if (intent.kind === 'edit') {
            const { identifier, languageId } = intent;
            this.#openOverList({ mode: 'edit', identifier, ...(languageId ? { languageId } : {}) });
        } else if (intent.kind === 'create') {
            this.#openOverList({ mode: 'new', contentType: intent.contentType });
        } else if (intent.kind === 'refused') {
            this.#panelUrl.refuse();
        }
    }

    /**
     * Opens content in the side panel over the list, written to the URL; the close reloads the
     * list, and a save reloads it through the content change notification (T174).
     *
     * @param request What to open, without the portlet.
     */
    #openOverList(request: DotEditContentRequest): void {
        this.#opener.open(
            { ...request, portletId: 'publishing-queue' },
            { injector: this.#injector, closed: () => this.#store.refresh(), url: {} }
        );
    }

    /**
     * Opens the Publishing Environments dialog, once at a time. The dialog draws its own header and
     * handles Escape itself, so it can ask before discarding unsaved changes (FR-026). Closing it
     * leaves the queue's search, filter, selection and page as they were (FR-014).
     */
    openEnvironments(): void {
        if (this.#environmentsRef) {
            return;
        }
        const ref = this.#dialogService.open(DotPublishingEnvironmentsDialogComponent, {
            showHeader: false,
            width: 'min(95vw, 1220px)',
            contentStyle: { height: 'min(85vh, 840px)', padding: '0' },
            closable: true,
            closeOnEscape: false,
            draggable: false,
            position: 'center'
        });
        // `open` answers null when the dialog cannot be created; the button then simply works again.
        if (!ref) {
            return;
        }
        this.#environmentsRef = ref;
        ref.onClose.pipe(take(1)).subscribe((result?: DotEnvironmentsDialogResult) => {
            this.#environmentsRef = null;
            // A Save in which every change succeeded closes the dialog; confirm it (FR-027).
            const saved = result?.saved ?? 0;
            if (saved > 0) {
                this.#toast.add({
                    severity: 'success',
                    summary: this.#dotMessageService.get('publishing-environments.saved.summary'),
                    detail:
                        saved === 1
                            ? this.#dotMessageService.get(
                                  'publishing-environments.saved.detail.singular'
                              )
                            : this.#dotMessageService.get(
                                  'publishing-environments.saved.detail',
                                  String(saved)
                              )
                });
            }
            // An endpoint saved with a warning, such as an AWS S3 check that failed, says why.
            result?.warnings?.forEach((warning) =>
                this.#toast.add(savedWithWarningToast(warning, this.#dotMessageService))
            );
        });
    }

    openUpload(): void {
        if (this.#uploadRef) {
            return;
        }
        this.#uploadRef = this.#dialogService.open(DotPublishingQueueUploadDialogComponent, {
            header: this.#dotMessageService.get('publishing-queue.upload.title'),
            width: '700px',
            contentStyle: { height: '460px' },
            closable: true,
            closeOnEscape: true,
            draggable: false,
            position: 'center'
        });
        this.#uploadRef.onClose.pipe(take(1)).subscribe(() => {
            this.#uploadRef = null;
        });
    }

    /** Confirms bulk removal of the currently-selected bundles. The toolbar only
     * surfaces the trigger when there's a selection, so we never reach here with
     * an empty list under normal use — but we still guard, since signals can
     * change between the click and the accept callback. */
    confirmDeleteBundles(): void {
        const bundleIds = this.#store.bundlesSelectedIds();
        if (bundleIds.length === 0) {
            return;
        }
        this.#confirmationService.confirm({
            header: this.#dotMessageService.get('publishing-queue.bulk-remove.header'),
            message: this.#dotMessageService.get(
                'publishing-queue.bulk-remove.message',
                `${bundleIds.length}`
            ),
            acceptLabel: this.#dotMessageService.get('publishing-queue.remove'),
            rejectLabel: this.#dotMessageService.get('publishing-queue.cancel'),
            acceptButtonStyleClass: 'p-button-primary',
            rejectButtonStyleClass: 'p-button-text',
            defaultFocus: 'reject',
            closable: true,
            closeOnEscape: true,
            accept: () => this.#store.deleteBundlesBulk(this.#store.bundlesSelectedIds())
        });
    }

    #syncAssetList(bundleId: string | null): void {
        if (bundleId && !this.#assetListRef) {
            // Editable only when the bundle hasn't started packing yet
            // (BUNDLE_REQUESTED / WAITING_FOR_PUBLISHING / drafts with null status).
            // Once the bundle is in motion or terminal, the asset list is read-only.
            const row = this.#store.bundlesRows().find((r) => r.bundleId === bundleId);
            const allowRemove = EDITABLE_ASSET_STATUSES.has(row?.status ?? null);
            const bundleName = row?.bundleName ?? null;

            this.#assetListRef = this.#dialogService.open(
                DotPublishingQueueAssetListDialogComponent,
                {
                    templates: {
                        header: DotPublishingQueueAssetListDialogHeaderComponent
                    },
                    width: '700px',
                    closable: true,
                    closeOnEscape: true,
                    draggable: false,
                    position: 'center',
                    // A contentlet row opens the side panel over this dialog; a focus trap here
                    // would keep the panel's editor from taking keystrokes (#38303, R12).
                    focusTrap: false,
                    data: { allowRemove, bundleName }
                }
            );
            this.#assetListRef?.onClose.pipe(take(1)).subscribe(() => {
                this.#assetListRef = null;
                this.#store.closeAssetList();
            });
        } else if (!bundleId && this.#assetListRef) {
            this.#assetListRef.close();
            this.#assetListRef = null;
        }
    }

    /**
     * Opens the Set Up dialog when the store names a New bundle, and closes it
     * when the store clears it.
     *
     * @param bundleId the unsent bundle to set up, or `null` to close the dialog
     */
    #syncSetup(bundleId: string | null): void {
        if (bundleId && !this.#setupRef) {
            const row = this.#store.newBundles().find((r) => r.bundleId === bundleId);
            const data: DotSetupBundleDialogData = {
                bundleId,
                bundleName: row?.bundleName ?? bundleId
            };

            const ref = this.#dialogService.open(DotPublishingQueueSetupBundleDialogComponent, {
                // Header is rendered inside the dialog body so its title can
                // swap between the bundle name, "Configure & Send" and
                // "Download" as the user moves through the steps.
                showHeader: false,
                width: 'min(95vw, 900px)',
                contentStyle: { height: '70vh', padding: '0' },
                closable: true,
                closeOnEscape: true,
                draggable: false,
                position: 'center',
                // A contentlet row opens the side panel over this dialog; a focus trap here would
                // keep the panel's editor from taking keystrokes (#38303).
                focusTrap: false,
                data
            });
            // `open` returns null when the dialog can't be created; clear the
            // store so the same bundle can be set up again.
            if (!ref) {
                this.#store.closeSetup();
                return;
            }

            this.#setupRef = ref;
            ref.onClose.pipe(take(1)).subscribe(() => {
                this.#setupRef = null;
                this.#store.closeSetup();
                // Sending, removing or editing the bundle inside the dialog moves
                // it out of (or changes it within) the New rows.
                this.#store.refresh();
            });
        } else if (!bundleId && this.#setupRef) {
            this.#setupRef.close();
            this.#setupRef = null;
        }
    }

    #syncDetail(bundleId: string | null): void {
        if (bundleId && !this.#detailRef) {
            this.#detailRef = this.#dialogService.open(
                DotPublishingQueueBundleDetailsDialogComponent,
                {
                    header: this.#dotMessageService.get('publishing-queue.detail.title'),
                    width: '780px',
                    closable: true,
                    closeOnEscape: true,
                    draggable: false,
                    position: 'center'
                }
            );
            this.#detailRef.onClose.pipe(take(1)).subscribe(() => {
                this.#detailRef = null;
                this.#store.closeDetail();
            });
        } else if (!bundleId && this.#detailRef) {
            this.#detailRef.close();
            this.#detailRef = null;
        }
    }
}
