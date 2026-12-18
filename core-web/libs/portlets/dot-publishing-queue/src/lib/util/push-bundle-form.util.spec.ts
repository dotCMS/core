import { DotPushPublishData } from '@dotcms/dotcms-models';

import {
    getTimezoneOffsetMinutes,
    toIso8601WithOffset,
    toPushBundleForm
} from './push-bundle-form.util';

/** What the push-publish form emits, with the given operation and dates. */
const formValue = (overrides: Partial<DotPushPublishData>): DotPushPublishData =>
    ({
        pushActionSelected: 'publish',
        environment: ['env-1'],
        filterKey: 'ForcePush.yml',
        timezoneId: 'UTC',
        publishDate: '',
        expireDate: '',
        ...overrides
    }) as DotPushPublishData;

describe('getTimezoneOffsetMinutes', () => {
    it('is the offset east of UTC at that instant, standard time', () => {
        const winter = new Date(Date.UTC(2026, 0, 15, 12));

        expect(getTimezoneOffsetMinutes(winter, 'America/New_York')).toBe(-300);
        expect(getTimezoneOffsetMinutes(winter, 'Europe/Madrid')).toBe(60);
        expect(getTimezoneOffsetMinutes(winter, 'UTC')).toBe(0);
    });

    it('follows daylight saving time', () => {
        const summer = new Date(Date.UTC(2026, 6, 15, 12));

        expect(getTimezoneOffsetMinutes(summer, 'America/New_York')).toBe(-240);
        expect(getTimezoneOffsetMinutes(summer, 'Europe/Madrid')).toBe(120);
    });

    it('handles offsets that are not whole hours', () => {
        expect(getTimezoneOffsetMinutes(new Date(Date.UTC(2026, 0, 15, 12)), 'Asia/Kolkata')).toBe(
            330
        );
    });

    it('reads midnight correctly', () => {
        expect(getTimezoneOffsetMinutes(new Date(Date.UTC(2026, 0, 15, 0)), 'UTC')).toBe(0);
    });
});

describe('toIso8601WithOffset', () => {
    it('keeps the wall-clock time picked and adds the offset of the chosen zone', () => {
        const picked = new Date(2026, 0, 15, 9, 30, 5);

        expect(toIso8601WithOffset(picked, 'UTC')).toBe('2026-01-15T09:30:05+00:00');
        expect(toIso8601WithOffset(picked, 'Asia/Kolkata')).toBe('2026-01-15T09:30:05+05:30');
        expect(toIso8601WithOffset(picked, 'America/New_York')).toBe('2026-01-15T09:30:05-05:00');
    });
});

describe('toPushBundleForm', () => {
    const publishDate = new Date(2026, 0, 15, 9, 0, 0).toISOString();
    const expireDate = new Date(2026, 0, 20, 18, 0, 0).toISOString();

    it('renames the fields the endpoint expects', () => {
        expect(toPushBundleForm(formValue({}))).toEqual({
            operation: 'publish',
            environments: ['env-1'],
            filterKey: 'ForcePush.yml'
        });
    });

    it('sends only the publish date when publishing', () => {
        const form = toPushBundleForm(
            formValue({ pushActionSelected: 'publish', publishDate, expireDate })
        );

        expect(form.publishDate).toBe('2026-01-15T09:00:00+00:00');
        expect(form.expireDate).toBeUndefined();
    });

    it('sends only the expire date when expiring', () => {
        const form = toPushBundleForm(
            formValue({ pushActionSelected: 'expire', publishDate, expireDate })
        );

        expect(form.publishDate).toBeUndefined();
        expect(form.expireDate).toBe('2026-01-20T18:00:00+00:00');
    });

    it('sends both dates when publishing and expiring', () => {
        const form = toPushBundleForm(
            formValue({ pushActionSelected: 'publishexpire', publishDate, expireDate })
        );

        expect(form.publishDate).toBe('2026-01-15T09:00:00+00:00');
        expect(form.expireDate).toBe('2026-01-20T18:00:00+00:00');
    });

    it('sends no filter key when none was chosen and no default is given', () => {
        expect(toPushBundleForm(formValue({ filterKey: undefined })).filterKey).toBe('');
    });

    // The form empties the filter on a Remove; every server version accepts the default filter.
    it('sends the default filter key when the form has none', () => {
        expect(toPushBundleForm(formValue({ filterKey: '' }), 'default.yml').filterKey).toBe(
            'default.yml'
        );
    });

    it('keeps the chosen filter key over the default', () => {
        expect(
            toPushBundleForm(formValue({ filterKey: 'ForcePush.yml' }), 'default.yml').filterKey
        ).toBe('ForcePush.yml');
    });
});
