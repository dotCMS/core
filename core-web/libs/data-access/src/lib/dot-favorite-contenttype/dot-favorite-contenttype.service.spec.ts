import { createServiceFactory, SpectatorService } from '@openng/spectator/vitest';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';

import { DotCMSContentType } from '@dotcms/dotcms-models';

import { DotFavoriteContentTypeService } from './dot-favorite-contenttype.service';

import { setDotStorageContext } from '../dot-storage/dot-storage.core';

/** Where user `u1`'s favorites are stored. */
const FAVORITES_KEY = 'dotcms:u=u1:uve.palette.favorites';

/** The pre-change key, which must never be read or written again. */
const OLD_FAVORITES_KEY = 'dot-favorite-content-types';

const MOCK_CONTENT_TYPE_1: DotCMSContentType = {
    id: 'content-type-1',
    name: 'Blog Post',
    variable: 'blogPost',
    description: 'A blog post content type',
    fixed: false,
    folder: 'SYSTEM_FOLDER',
    host: 'default',
    owner: 'admin',
    system: false
} as DotCMSContentType;

const MOCK_CONTENT_TYPE_2: DotCMSContentType = {
    id: 'content-type-2',
    name: 'News Article',
    variable: 'newsArticle',
    description: 'A news article content type',
    fixed: false,
    folder: 'SYSTEM_FOLDER',
    host: 'default',
    owner: 'admin',
    system: false
} as DotCMSContentType;

const MOCK_CONTENT_TYPE_3: DotCMSContentType = {
    id: 'content-type-3',
    name: 'Product',
    variable: 'product',
    description: 'A product content type',
    fixed: false,
    folder: 'SYSTEM_FOLDER',
    host: 'default',
    owner: 'admin',
    system: false
} as DotCMSContentType;

/** What is stored for user `u1`, or `null` when nothing is. */
function storedFavorites(): unknown {
    const raw = localStorage.getItem(FAVORITES_KEY);

    return raw === null ? null : JSON.parse(raw).d;
}

/** Stores favorites for user `u1` the way dot-storage writes them. */
function seedFavorites(favorites: DotCMSContentType[]): void {
    localStorage.setItem(FAVORITES_KEY, JSON.stringify({ v: 1, at: 1, d: favorites }));
}

/**
 * Favorite content types keep their behavior, now stored per user (spec FR-018).
 * The tests use real browser storage, with user `u1` signed in.
 */
describe('DotFavoriteContentTypeService', () => {
    let spectator: SpectatorService<DotFavoriteContentTypeService>;

    const createService = createServiceFactory({
        service: DotFavoriteContentTypeService
    });

    beforeEach(() => {
        // Start as a page load does, with no user, so no test inherits a user switch.
        setDotStorageContext({ userId: null, loginAs: false });
        localStorage.clear();
        setDotStorageContext({ userId: 'u1', loginAs: false });
        spectator = createService();
    });

    afterEach(() => {
        localStorage.clear();
    });

    it('should be created', () => {
        expect(spectator.service).toBeTruthy();
    });

    describe('add()', () => {
        it('should add a single content type to empty favorites', () => {
            const result = spectator.service.add(MOCK_CONTENT_TYPE_1);

            expect(result).toEqual([MOCK_CONTENT_TYPE_1]);
            expect(storedFavorites()).toEqual([MOCK_CONTENT_TYPE_1]);
        });

        it('should add a single content type to existing favorites', () => {
            seedFavorites([MOCK_CONTENT_TYPE_1]);

            const result = spectator.service.add(MOCK_CONTENT_TYPE_2);

            expect(result).toEqual([MOCK_CONTENT_TYPE_1, MOCK_CONTENT_TYPE_2]);
            expect(storedFavorites()).toEqual([MOCK_CONTENT_TYPE_1, MOCK_CONTENT_TYPE_2]);
        });

        it('should add multiple content types at once', () => {
            const result = spectator.service.add([MOCK_CONTENT_TYPE_1, MOCK_CONTENT_TYPE_2]);

            expect(result).toEqual([MOCK_CONTENT_TYPE_1, MOCK_CONTENT_TYPE_2]);
            expect(storedFavorites()).toEqual([MOCK_CONTENT_TYPE_1, MOCK_CONTENT_TYPE_2]);
        });

        it('should not add duplicate content types by id', () => {
            seedFavorites([MOCK_CONTENT_TYPE_1]);

            const duplicateContentType = { ...MOCK_CONTENT_TYPE_1, name: 'Updated Name' };
            const result = spectator.service.add(duplicateContentType);

            expect(result).toEqual([MOCK_CONTENT_TYPE_1]);
            expect(storedFavorites()).toEqual([MOCK_CONTENT_TYPE_1]);
        });

        it('should skip duplicate content types when adding multiple', () => {
            seedFavorites([MOCK_CONTENT_TYPE_1]);

            const result = spectator.service.add([
                MOCK_CONTENT_TYPE_1, // duplicate
                MOCK_CONTENT_TYPE_2, // new
                MOCK_CONTENT_TYPE_3 // new
            ]);

            expect(result).toEqual([MOCK_CONTENT_TYPE_1, MOCK_CONTENT_TYPE_2, MOCK_CONTENT_TYPE_3]);
            expect(storedFavorites()).toHaveLength(3);
        });

        it('should handle an empty array', () => {
            seedFavorites([MOCK_CONTENT_TYPE_1]);

            const result = spectator.service.add([]);

            expect(result).toEqual([MOCK_CONTENT_TYPE_1]);
            expect(storedFavorites()).toEqual([MOCK_CONTENT_TYPE_1]);
        });
    });

    describe('remove()', () => {
        it('should remove a content type by id', () => {
            seedFavorites([MOCK_CONTENT_TYPE_1, MOCK_CONTENT_TYPE_2]);

            const result = spectator.service.remove(MOCK_CONTENT_TYPE_1.id);

            expect(result).toEqual([MOCK_CONTENT_TYPE_2]);
            expect(storedFavorites()).toEqual([MOCK_CONTENT_TYPE_2]);
        });

        it('should leave favorites unchanged when the id is not a favorite', () => {
            seedFavorites([MOCK_CONTENT_TYPE_1]);

            const result = spectator.service.remove('non-existent');

            expect(result).toEqual([MOCK_CONTENT_TYPE_1]);
            expect(storedFavorites()).toEqual([MOCK_CONTENT_TYPE_1]);
        });

        it('should handle removing from empty favorites', () => {
            expect(spectator.service.remove(MOCK_CONTENT_TYPE_1.id)).toEqual([]);
        });

        it('should return an empty array after removing the last favorite', () => {
            seedFavorites([MOCK_CONTENT_TYPE_1]);

            const result = spectator.service.remove(MOCK_CONTENT_TYPE_1.id);

            expect(result).toEqual([]);
            expect(storedFavorites()).toEqual([]);
        });
    });

    describe('set()', () => {
        it('should replace all favorites and return the same array', () => {
            seedFavorites([MOCK_CONTENT_TYPE_1]);
            const replacement = [MOCK_CONTENT_TYPE_2, MOCK_CONTENT_TYPE_3];

            const result = spectator.service.set(replacement);

            expect(result).toBe(replacement);
            expect(storedFavorites()).toEqual(replacement);
        });

        it('should set an empty array', () => {
            seedFavorites([MOCK_CONTENT_TYPE_1]);

            spectator.service.set([]);

            expect(storedFavorites()).toEqual([]);
            expect(spectator.service.getAll()).toEqual([]);
        });
    });

    describe('getAll()', () => {
        it('should return an empty array when no favorites are stored', () => {
            expect(spectator.service.getAll()).toEqual([]);
        });

        it('should return the stored favorites', () => {
            seedFavorites([MOCK_CONTENT_TYPE_1, MOCK_CONTENT_TYPE_2]);

            expect(spectator.service.getAll()).toEqual([MOCK_CONTENT_TYPE_1, MOCK_CONTENT_TYPE_2]);
        });

        it('should return an empty array when the stored value is not valid', () => {
            localStorage.setItem(FAVORITES_KEY, 'not json');
            expect(spectator.service.getAll()).toEqual([]);

            localStorage.setItem(
                FAVORITES_KEY,
                JSON.stringify({ v: 1, at: 1, d: [{ name: 'no id or variable' }] })
            );
            expect(spectator.service.getAll()).toEqual([]);
        });
    });

    describe('isFavorite()', () => {
        it('should return true when the content type is a favorite', () => {
            seedFavorites([MOCK_CONTENT_TYPE_1]);

            expect(spectator.service.isFavorite(MOCK_CONTENT_TYPE_1.id)).toBe(true);
        });

        it('should return false when the content type is not a favorite', () => {
            seedFavorites([MOCK_CONTENT_TYPE_1]);

            expect(spectator.service.isFavorite(MOCK_CONTENT_TYPE_2.id)).toBe(false);
        });

        it('should return false when there are no favorites', () => {
            expect(spectator.service.isFavorite(MOCK_CONTENT_TYPE_1.id)).toBe(false);
        });

        it('should match ids case-sensitively', () => {
            seedFavorites([MOCK_CONTENT_TYPE_1]);

            expect(spectator.service.isFavorite('content-type-1')).toBe(true);
            expect(spectator.service.isFavorite('CONTENT-TYPE-1')).toBe(false);
        });
    });

    describe('clear()', () => {
        it('should remove the stored favorites', () => {
            seedFavorites([MOCK_CONTENT_TYPE_1]);

            spectator.service.clear();

            expect(localStorage.getItem(FAVORITES_KEY)).toBeNull();
            expect(spectator.service.getAll()).toEqual([]);
        });
    });

    describe('per-user storage', () => {
        it("should not show one user's favorites to another user", () => {
            spectator.service.add(MOCK_CONTENT_TYPE_1);

            setDotStorageContext({ userId: 'u2', loginAs: false });

            expect(spectator.service.getAll()).toEqual([]);
            expect(storedFavorites()).toEqual([MOCK_CONTENT_TYPE_1]);
        });

        it('should never read or write the old pre-change key', () => {
            localStorage.setItem(OLD_FAVORITES_KEY, JSON.stringify([MOCK_CONTENT_TYPE_1]));

            expect(spectator.service.getAll()).toEqual([]);

            spectator.service.add(MOCK_CONTENT_TYPE_2);
            spectator.service.clear();

            expect(localStorage.getItem(OLD_FAVORITES_KEY)).toBe(
                JSON.stringify([MOCK_CONTENT_TYPE_1])
            );
        });
    });
});
