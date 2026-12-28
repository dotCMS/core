import { DOT_STORAGE, setDotStorageContext } from '@dotcms/data-access';

import { readLastAssetLocation, writeLastAssetLocation } from './last-asset-path';

const LOCATION = { siteId: 'site-1', hostname: 'demo.dotcms.com', path: '/images/' };
const OTHER_LOCATION = { siteId: 'site-2', hostname: 'blog.dotcms.com', path: '/docs/' };

const STORAGE_KEY = `dotcms:u=user-1:${DOT_STORAGE.assetPicker.lastLocation.path}`;

describe('last asset location', () => {
    beforeEach(() => {
        window.localStorage.clear();
        window.sessionStorage.clear();
        setDotStorageContext({ userId: 'user-1', loginAs: false });
    });

    afterEach(() => {
        window.sessionStorage.clear();
        setDotStorageContext({ userId: null, loginAs: false });
    });

    it('should be undefined before anything is stored', () => {
        expect(readLastAssetLocation()).toBeUndefined();
    });

    it('should read back what was written', () => {
        writeLastAssetLocation(LOCATION);

        expect(readLastAssetLocation()).toEqual(LOCATION);
    });

    it('should last only as long as the browser tab', () => {
        writeLastAssetLocation(LOCATION);

        expect(window.sessionStorage.getItem(STORAGE_KEY)).not.toBeNull();
        expect(window.localStorage.getItem(STORAGE_KEY)).toBeNull();
    });

    it('should ignore a location an earlier version left in localStorage', () => {
        // It outlived the instance it came from, so the picker opened on a site that did not exist.
        window.localStorage.setItem('dotcms.asset-picker.lastPath', JSON.stringify(LOCATION));

        expect(readLastAssetLocation()).toBeUndefined();
    });

    it('should replace the previous location, whichever field it came from', () => {
        writeLastAssetLocation(LOCATION);
        writeLastAssetLocation(OTHER_LOCATION);

        expect(readLastAssetLocation()).toEqual(OTHER_LOCATION);
    });

    it('should keep a site with no path, which means the site root', () => {
        writeLastAssetLocation({ siteId: 'site-1', hostname: 'demo.dotcms.com' });

        expect(readLastAssetLocation()).toEqual({ siteId: 'site-1', hostname: 'demo.dotcms.com' });
    });

    it.each([
        ['undefined', undefined],
        ['a location with no site', { siteId: '', hostname: '', path: '/images/' }]
    ])('should forget the location when given %s', (_, location) => {
        writeLastAssetLocation(LOCATION);

        writeLastAssetLocation(location);

        expect(readLastAssetLocation()).toBeUndefined();
        expect(window.sessionStorage.getItem(STORAGE_KEY)).toBeNull();
    });
});
