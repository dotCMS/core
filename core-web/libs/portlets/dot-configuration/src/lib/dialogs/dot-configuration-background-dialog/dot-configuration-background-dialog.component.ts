import { Component, ElementRef, computed, inject, signal, viewChild } from '@angular/core';

import { ButtonModule } from 'primeng/button';
import { DynamicDialogConfig, DynamicDialogRef } from 'primeng/dynamicdialog';
import { FileSelectEvent, FileUpload, FileUploadModule } from 'primeng/fileupload';

import { DotMessagePipe } from '@dotcms/ui';

import { injectImageUpload } from '../../services/dot-configuration-image-upload';
import {
    BUNDLED_BACKGROUNDS,
    assetFileName,
    backgroundThumbnail
} from '../../store/dot-configuration.mappers';

export interface DotConfigurationBackgroundDialogData {
    /** Background currently in the form: a bundled path, a `/dA/...` path or empty for None. */
    current: string;
}

/** How far each arrow key moves in the gallery: the tiles read as one list, as radio buttons do. */
const ARROW_STEPS: Readonly<Record<string, number>> = {
    ArrowRight: 1,
    ArrowDown: 1,
    ArrowLeft: -1,
    ArrowUp: -1
};

interface BackgroundTile {
    /** Value stored in the configuration; empty for None. */
    value: string;
    thumbnail: string;
    label: string;
}

/**
 * Picks the login background: one of the bundled images, None, or an uploaded image. Closes with
 * the chosen value on Apply and with nothing on Cancel; nothing is saved until Save is clicked.
 */
@Component({
    selector: 'dot-configuration-background-dialog',
    imports: [ButtonModule, FileUploadModule, DotMessagePipe],
    templateUrl: './dot-configuration-background-dialog.component.html'
})
export class DotConfigurationBackgroundDialogComponent {
    readonly #ref = inject(DynamicDialogRef);
    readonly #config = inject(DynamicDialogConfig<DotConfigurationBackgroundDialogData>);
    readonly #imageUpload = injectImageUpload();
    readonly #host = inject<ElementRef<HTMLElement>>(ElementRef);

    protected readonly fileUpload = viewChild<FileUpload>('fileUpload');

    protected readonly bundled: BackgroundTile[] = BUNDLED_BACKGROUNDS.map((path) => ({
        value: path,
        thumbnail: backgroundThumbnail(path),
        label: assetFileName(path)
    }));

    protected readonly $selected = signal(this.#config.data?.current ?? '');
    /** An uploaded or previously stored `/dA/...` background, shown as its own tile. */
    protected readonly $custom = signal(
        this.#isCustom(this.#config.data?.current ?? '') ? (this.#config.data?.current ?? '') : ''
    );
    protected readonly $uploading = this.#imageUpload.$uploading;
    /** The tiles' values in the order they are shown: the bundled ones, the custom one, None. */
    readonly #tileValues = computed(() => [
        ...this.bundled.map((tile) => tile.value),
        ...(this.$custom() ? [this.$custom()] : []),
        ''
    ]);
    /** The tile Tab reaches: the selected one, or the first when none matches the background. */
    protected readonly $tabStop = computed(() => {
        const values = this.#tileValues();

        return values.includes(this.$selected()) ? this.$selected() : values[0];
    });

    protected readonly assetFileName = assetFileName;

    select(value: string): void {
        this.$selected.set(value);
    }

    /**
     * Moves the selection to the previous or next background with the arrow keys, wrapping at
     * the ends, and focuses it.
     *
     * @param event - Key pressed inside the gallery.
     */
    onGalleryKeydown(event: KeyboardEvent): void {
        const step = ARROW_STEPS[event.key];
        if (!step) {
            return;
        }

        event.preventDefault();
        const values = this.#tileValues();
        const next = (values.indexOf(this.$tabStop()) + step + values.length) % values.length;
        this.$selected.set(values[next]);
        this.#host.nativeElement.querySelectorAll<HTMLElement>('[role="radio"]')[next]?.focus();
    }

    onFileSelect(event: FileSelectEvent): void {
        this.#imageUpload.upload(event, this.fileUpload(), (path) => {
            this.$custom.set(path);
            this.$selected.set(path);
        });
    }

    apply(): void {
        this.#ref.close(this.$selected());
    }

    cancel(): void {
        this.#ref.close();
    }

    #isCustom(value: string): boolean {
        return value.startsWith('/dA/');
    }
}
