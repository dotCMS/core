import { of } from 'rxjs';

import { computed, inject, Injectable, Signal, signal } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';

import { catchError, map } from 'rxjs/operators';

import { DotPropertiesService } from '@dotcms/data-access';

import { toPositiveInteger } from '../../utils/functions';
import {
    EXPORT_DOWNLOAD_URL_LIFETIME,
    MAX_SELECTED_ITEMS_KEY,
    MAX_SELECTION_ITEMS
} from '../constants';

/**
 * What outlives the Content Drive Export button (#37900): whether an export is running (FR-036),
 * the selection limit (FR-004a), and the release of downloaded files.
 *
 * Provided in `root` because the export request is not tied to any component: it keeps running
 * when the toolbar that started it is destroyed, for example when the author leaves Drive and
 * comes back. The button mounted on return reads the running flag here, so it cannot start a
 * second export until the first one ends, and the shell reads it to report the export in the
 * status toast. The selection limit is read once, here, so a new button takes the value already
 * known instead of starting from the default while its own request is pending. It is not part of
 * `DotContentDriveStore`, which is at the `signalStore` feature limit.
 */
@Injectable({ providedIn: 'root' })
export class DotContentDriveExportStateService {
    readonly #propertiesService = inject(DotPropertiesService);
    readonly #exporting = signal(false);

    /**
     * The selection limit the server enforces, read from the same configuration key
     * (`CONTENT_DRIVE_EXPORT_MAX_SELECTED_ITEMS`). One read serves every button.
     */
    readonly #maxSelectedItems = rxResource({
        params: () => MAX_SELECTED_ITEMS_KEY,
        stream: ({ params }) =>
            this.#propertiesService.getKey(params).pipe(
                map((value) => toPositiveInteger(value) ?? MAX_SELECTION_ITEMS),
                catchError(() => of(MAX_SELECTION_ITEMS))
            )
    });

    /** True from the moment an export starts until it answers, whichever button started it. */
    readonly $exporting: Signal<boolean> = this.#exporting.asReadonly();

    /**
     * The most items a selection may hold for an export to be offered. Until the configuration
     * answers, or when the key is missing or not a positive whole number, it is
     * `MAX_SELECTION_ITEMS`.
     */
    readonly $maxSelectedItems: Signal<number> = computed(() =>
        this.#maxSelectedItems.hasValue() ? this.#maxSelectedItems.value() : MAX_SELECTION_ITEMS
    );

    /** Marks an export as running. */
    start(): void {
        this.#exporting.set(true);
    }

    /** Marks the running export as ended, whether it downloaded a file, found nothing or failed. */
    end(): void {
        this.#exporting.set(false);
    }

    /**
     * Releases a downloaded file, which otherwise stays in memory until the page is closed, once
     * the browser has had time to take it: revoking at once can abort a large download in some
     * browsers. Kept here rather than in the button, so the download outlives the button that
     * started it and no timer is left with a component that is gone.
     *
     * @param url The object URL of the downloaded file.
     */
    releaseLater(url: string): void {
        setTimeout(() => URL.revokeObjectURL(url), EXPORT_DOWNLOAD_URL_LIFETIME);
    }
}
