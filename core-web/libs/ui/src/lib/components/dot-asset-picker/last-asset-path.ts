import { DOT_STORAGE, dotStorage } from '@dotcms/data-access';
import { DotAssetPickerLocation } from '@dotcms/dotcms-models';

/**
 * Deliberately **one value for the whole system**, not one per field: browsing to a folder in one
 * field and then opening a different field should land you where you just were (epic #36702).
 */
const LAST_LOCATION = DOT_STORAGE.assetPicker.lastLocation;

/**
 * Reads where the picker was last browsing in this browser tab.
 *
 * @returns The location, or `undefined` when the picker should open on the current site.
 */
export const readLastAssetLocation = (): DotAssetPickerLocation | undefined =>
    dotStorage.get(LAST_LOCATION) ?? undefined;

/**
 * Remembers where the picker is browsing, until the browser tab is closed.
 *
 * @param location The location. Without a site it is forgotten instead, since the next open could
 * not act on it.
 */
export const writeLastAssetLocation = (location: DotAssetPickerLocation | undefined): void => {
    if (!location?.siteId || !location.hostname) {
        dotStorage.remove(LAST_LOCATION);

        return;
    }

    dotStorage.set(LAST_LOCATION, location);
};
