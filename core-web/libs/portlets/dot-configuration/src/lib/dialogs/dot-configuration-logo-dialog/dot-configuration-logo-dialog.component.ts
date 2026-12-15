import { HttpErrorResponse, HttpStatusCode } from '@angular/common/http';
import {
    Component,
    DestroyRef,
    OnInit,
    computed,
    inject,
    linkedSignal,
    signal,
    viewChild
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';

import { ButtonModule } from 'primeng/button';
import { DynamicDialogConfig, DynamicDialogRef } from 'primeng/dynamicdialog';
import { FileSelectEvent, FileUpload, FileUploadModule } from 'primeng/fileupload';
import { InputTextModule } from 'primeng/inputtext';
import { TooltipModule } from 'primeng/tooltip';

import { DotCompanyConfigurationService, DotHttpErrorManagerService } from '@dotcms/data-access';
import { DotFieldRequiredDirective, DotMessagePipe } from '@dotcms/ui';

import { injectImageUpload } from '../../services/dot-configuration-image-upload';
import { assetFileName } from '../../store/dot-configuration.mappers';

export interface DotConfigurationLogoDialogData {
    /** Logo currently in the form, as a `/dA/...` path; empty when none is set. */
    current: string;
    /** Offer "Use dotCMS Logo". Only the login screen logo has a stock logo to go back to. */
    offerDotcmsLogo?: boolean;
}

// Uploaded file names keep their spaces (`/dA/<id>/asset/image (8).png`), so only the prefix is
// checked, as the server does.
const ASSET_PATH = /^\/dA\/.+$/;

/**
 * Image formats a logo can be uploaded in: the common web formats every browser renders, both as
 * the login page image and as the navbar's CSS background. SVG and PNG are recommended, for their
 * transparent background, but not required. Anything that is not an image is refused, since it
 * would show as a broken logo.
 */
export const LOGO_ACCEPT = [
    '.svg',
    '.png',
    '.jpg',
    '.jpeg',
    '.gif',
    '.webp',
    'image/svg+xml',
    'image/png',
    'image/jpeg',
    'image/gif',
    'image/webp'
].join(',');

/**
 * Picks a logo, for the login screen or the admin navbar: upload an image, type the path of
 * an existing asset or, for the login screen, go back to the stock dotCMS logo. Closes with the
 * `/dA/...` path on Apply and with nothing on Cancel; nothing is saved until Save is clicked. A logo
 * cannot be left empty, as in the previous screen.
 */
@Component({
    selector: 'dot-configuration-logo-dialog',
    imports: [
        FormsModule,
        ButtonModule,
        FileUploadModule,
        InputTextModule,
        TooltipModule,
        DotFieldRequiredDirective,
        DotMessagePipe
    ],
    templateUrl: './dot-configuration-logo-dialog.component.html'
})
export class DotConfigurationLogoDialogComponent implements OnInit {
    readonly #ref = inject(DynamicDialogRef);
    readonly #config = inject(DynamicDialogConfig<DotConfigurationLogoDialogData>);
    readonly #configurationService = inject(DotCompanyConfigurationService);
    readonly #httpErrorManager = inject(DotHttpErrorManagerService);
    readonly #destroyRef = inject(DestroyRef);
    readonly #imageUpload = injectImageUpload();

    protected readonly fileUpload = viewChild<FileUpload>('fileUpload');
    protected readonly accept = LOGO_ACCEPT;
    protected readonly offerDotcmsLogo = !!this.#config.data?.offerDotcmsLogo;

    /** The logo path the dialog opened with. */
    readonly #initialPath: string = this.#config.data?.current ?? '';
    protected readonly $path = signal(this.#initialPath);
    /**
     * The preview of the current path failed to load: no image is published at that path, so
     * applying it would leave a broken logo on the login screen and in emails.
     */
    protected readonly $previewFailed = linkedSignal({
        source: this.$path,
        computation: () => false
    });
    /**
     * Apply was clicked with the current path and refused. Apply is never disabled: an empty
     * path or one with no image behind it is reported when the user tries to apply it.
     */
    protected readonly $applyRefused = linkedSignal({
        source: this.$path,
        computation: () => false
    });
    protected readonly $uploading = this.#imageUpload.$uploading;
    protected readonly $pathEmpty = computed(() => !this.$path().trim());
    protected readonly $pathInvalid = computed(() => !ASSET_PATH.test(this.$path().trim()));
    protected readonly $fileName = computed(() => assetFileName(this.$path()));
    /**
     * The drop zone shows the logo picked in this dialog (uploaded, typed or the dotCMS logo)
     * instead of its invitation. The logo the dialog opened with is not shown there: it is
     * already on the page behind, and its path stays in the field.
     */
    protected readonly $showPreview = computed(
        () =>
            this.$path() !== this.#initialPath &&
            !this.$uploading() &&
            !this.$pathInvalid() &&
            !this.$previewFailed()
    );
    /**
     * i18n key of the message under the path field, or `null` when there is none to show. A
     * malformed path is reported as it is typed; an empty one only on Apply, since the navbar
     * logo opens empty and an error before the user has done anything reads as if something
     * already went wrong.
     */
    protected readonly $pathErrorKey = computed(() => {
        if (this.$pathEmpty()) {
            return this.$applyRefused() ? 'configuration.validation.required' : null;
        }

        if (this.$pathInvalid()) {
            return 'configuration.validation.asset-path';
        }

        return this.$applyRefused() && this.$previewFailed()
            ? 'configuration.validation.asset-not-found'
            : null;
    });

    /** Path of the stock dotCMS logo; `null` while it loads or when the instance has none. */
    protected readonly $dotcmsLogo = signal<string | null>(null);
    /** The instance answered that it has no usable stock logo. */
    protected readonly $dotcmsLogoUnavailable = signal(false);

    ngOnInit(): void {
        if (!this.offerDotcmsLogo) {
            return;
        }

        this.#configurationService
            .getDotcmsLogo()
            .pipe(takeUntilDestroyed(this.#destroyRef))
            .subscribe({
                next: (path) => this.$dotcmsLogo.set(path),
                error: (error: HttpErrorResponse) => {
                    // A 404 is an expected state (the starter's stock logo is missing or not
                    // published), shown on the disabled button rather than as an error.
                    if (error.status !== HttpStatusCode.NotFound) {
                        this.#httpErrorManager.handle(error);
                    }

                    this.$dotcmsLogoUnavailable.set(true);
                }
            });
    }

    onPathChange(path: string): void {
        this.$path.set(path);
    }

    onFileSelect(event: FileSelectEvent): void {
        this.#imageUpload.upload(event, this.fileUpload(), (path) => this.$path.set(path));
    }

    useDotcmsLogo(): void {
        const path = this.$dotcmsLogo();

        if (path) {
            this.$path.set(path);
        }
    }

    /** The preview image could not be loaded from the current path. */
    onPreviewError(): void {
        this.$previewFailed.set(true);
    }

    /**
     * Closes with the path, unless it is empty, malformed or has no image behind it: then the
     * dialog stays open and says why. Ignored while an upload is still running, since the
     * upload replaces the path when it finishes.
     */
    apply(): void {
        if (this.$uploading()) {
            return;
        }

        if (this.$pathInvalid() || this.$previewFailed()) {
            this.$applyRefused.set(true);

            return;
        }

        this.#ref.close(this.$path().trim());
    }

    cancel(): void {
        this.#ref.close();
    }
}
