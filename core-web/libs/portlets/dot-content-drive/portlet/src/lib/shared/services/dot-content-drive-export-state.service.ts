import { of } from 'rxjs';

import { computed, inject, Injectable, Signal, signal } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';

import { catchError, map } from 'rxjs/operators';

import { DotPropertiesService } from '@dotcms/data-access';

import { MAX_SELECTED_ITEMS_KEY, MAX_SELECTION_ITEMS } from '../constants';

/**
 * What every Content Drive Export button shares (#37900): whether an export is running (FR-036)
 * and the selection limit (FR-004a).
 *
 * The toolbar renders two Export buttons, one first in the Upload / Add New block when nothing is
 * selected and one first in the selection block, before the workflow actions, and changing the selection swaps one for the other while an export may still be
 * running. Each button reads the running flag here rather than keeping its own, so the one that
 * appears cannot start a second export until the first one ends. The selection limit is read
 * once, here, for the same reason: a button created when a selection starts takes the value that
 * is already known instead of starting from the default while its own request is pending.
 *
 * Provided in `root` because the export request is not tied to any component: it keeps running
 * when the button that started it is removed, so the flag has to outlive that button as well. It
 * is not part of `DotContentDriveStore`, which is at the `signalStore` feature limit.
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
}

/**
 * Reads a configuration value as a positive whole number.
 *
 * @param value the value as the configuration endpoint returns it
 * @returns the number, or `null` when the value is missing, not a whole number, or not positive
 */
function toPositiveInteger(value: string | boolean | null | undefined): number | null {
    const parsed = Number(value);

    return typeof value === 'string' &&
        value.trim() !== '' &&
        Number.isInteger(parsed) &&
        parsed > 0
        ? parsed
        : null;
}
