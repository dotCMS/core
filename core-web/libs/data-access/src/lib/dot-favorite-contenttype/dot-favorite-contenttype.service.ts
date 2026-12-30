import { Injectable } from '@angular/core';

import { DotCMSContentType } from '@dotcms/dotcms-models';

import { dotStorage } from '../dot-storage/dot-storage.core';
import { DOT_STORAGE } from '../dot-storage/dot-storage.registry';

/** Where the signed-in user's favorite content types are kept. */
const FAVORITES = DOT_STORAGE.uve.palette.favorites;

/**
 * Manages the signed-in user's favorite content types, kept in per-user browser storage.
 *
 * This is the only place with favorites logic (no duplicates, add, remove, lookup). Stores that
 * show favorites read the same stored entry, so a change made here reaches them.
 *
 * @export
 * @class DotFavoriteContentTypeService
 */
@Injectable({
    providedIn: 'root'
})
export class DotFavoriteContentTypeService {
    /**
     * Add one or more content types to favorites.
     * Prevents duplicates by checking existing favorites.
     *
     * @param {DotCMSContentType | DotCMSContentType[]} contentTypes - The content type(s) to add
     * @returns {DotCMSContentType[]} Updated array of favorite content types
     * @memberof DotFavoriteContentTypeService
     */
    add(contentTypes: DotCMSContentType | DotCMSContentType[]): DotCMSContentType[] {
        const favorites = [...this.getAll()];
        const typesToAdd = Array.isArray(contentTypes) ? contentTypes : [contentTypes];

        typesToAdd.forEach((contentType) => {
            const exists = favorites.some((ct) => ct.id === contentType.id);
            if (!exists) {
                favorites.push(contentType);
            }
        });

        dotStorage.set(FAVORITES, favorites);

        return favorites;
    }

    /**
     * Remove a content type from favorites by ID.
     *
     * @param {string} contentTypeId - The ID of the content type to remove
     * @returns {DotCMSContentType[]} Updated array of favorite content types
     * @memberof DotFavoriteContentTypeService
     */
    remove(contentTypeId: string): DotCMSContentType[] {
        const filtered = this.getAll().filter((ct) => ct.id !== contentTypeId);

        dotStorage.set(FAVORITES, filtered);

        return filtered;
    }

    /**
     * Set/replace all favorite content types with the provided array.
     *
     * @param {DotCMSContentType[]} contentTypes - The content types to set as favorites
     * @returns {DotCMSContentType[]} The saved array of favorite content types
     * @memberof DotFavoriteContentTypeService
     */
    set(contentTypes: DotCMSContentType[]): DotCMSContentType[] {
        dotStorage.set(FAVORITES, contentTypes);

        return contentTypes;
    }

    /**
     * Get all favorite content types from per-user browser storage.
     *
     * @returns {DotCMSContentType[]} Array of favorite content types; empty when none are stored
     * @memberof DotFavoriteContentTypeService
     */
    getAll(): DotCMSContentType[] {
        return dotStorage.get(FAVORITES);
    }

    /**
     * Check if a content type is in favorites.
     *
     * @param {string} contentTypeId - The ID of the content type to check
     * @returns {boolean} True if the content type is in favorites
     * @memberof DotFavoriteContentTypeService
     */
    isFavorite(contentTypeId: string): boolean {
        return this.getAll().some((ct) => ct.id === contentTypeId);
    }

    /**
     * Clear all favorite content types from per-user browser storage.
     *
     * @memberof DotFavoriteContentTypeService
     */
    clear(): void {
        dotStorage.remove(FAVORITES);
    }
}
