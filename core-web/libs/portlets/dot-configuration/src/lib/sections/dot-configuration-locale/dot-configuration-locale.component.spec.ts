import { byTestId, createComponentFactory, Spectator } from '@openng/spectator/vitest';

import { Select } from 'primeng/select';

import { DotMessageService } from '@dotcms/data-access';
import { MockDotMessageService } from '@dotcms/utils-testing';

import {
    DotConfigurationLocaleComponent,
    formatTimeInZone
} from './dot-configuration-locale.component';

import { DotConfigurationStore } from '../../store/dot-configuration.store';
import { createConfigurationStoreSignals } from '../../testing/configuration-store.stub';

const createStoreStub = () => ({ ...createConfigurationStoreSignals(), patchLocale: vi.fn() });

describe('DotConfigurationLocaleComponent', () => {
    let spectator: Spectator<DotConfigurationLocaleComponent>;
    let store: ReturnType<typeof createStoreStub>;

    const createComponent = createComponentFactory({
        component: DotConfigurationLocaleComponent,
        providers: [
            {
                provide: DotMessageService,
                useValue: new MockDotMessageService({
                    'configuration.validation.required': 'This field is required.'
                })
            }
        ],
        detectChanges: false
    });

    const selects = () => spectator.queryAll(Select);

    beforeEach(() => {
        vi.useFakeTimers();
        vi.setSystemTime(new Date('2026-10-02T14:20:00Z'));
        store = createStoreStub();
        spectator = createComponent({
            providers: [{ provide: DotConfigurationStore, useValue: store }]
        });
        spectator.detectChanges();
    });

    afterEach(() => {
        vi.useRealTimers();
    });

    describe('time badge', () => {
        const badge = () => spectator.query(byTestId('configuration-locale-zone-time'));

        it('shows the current time in the selected time zone', () => {
            expect(badge()).toHaveText('14:20 UTC');
        });

        it('follows the time zone as the selection changes, before saving', () => {
            store.draft.update((draft) =>
                draft
                    ? { ...draft, locale: { ...draft.locale, timeZoneId: 'Europe/Madrid' } }
                    : draft
            );
            spectator.detectChanges();

            expect(badge()).toHaveText('16:20 GMT+2');
        });

        it('moves forward as time passes', () => {
            vi.advanceTimersByTime(60_000);
            spectator.detectChanges();

            expect(badge()).toHaveText('14:21 UTC');
        });
    });

    describe('language', () => {
        it('lists the admin UI locales as language_COUNTRY values', () => {
            const [language] = selects();

            expect(language.options).toEqual([
                { label: 'English (United States)', value: 'en_US' },
                { label: 'español (España)', value: 'es_ES' }
            ]);
        });

        it('writes the chosen language to the store', () => {
            spectator.triggerEventHandler(
                '[data-testid="configuration-language"]',
                'ngModelChange',
                'es_ES'
            );

            expect(store.patchLocale).toHaveBeenCalledWith({ languageId: 'es_ES' });
        });
    });

    describe('time zone', () => {
        it('lists the server time zones with their UTC offset and lets the user filter them', () => {
            const [, timezone] = selects();

            expect(timezone.options).toEqual([
                { label: '(UTC+00:00) Coordinated Universal Time (UTC)', value: 'UTC' },
                {
                    label: '(UTC+01:00) Central European Time (Europe/Madrid)',
                    value: 'Europe/Madrid'
                }
            ]);
            expect(timezone.filter).toBe(true);
        });

        it('sorts the time zones by offset, then by name', () => {
            store.timezones.set([
                {
                    id: 'Europe/Madrid',
                    label: 'Central European Time (Europe/Madrid)',
                    offset: 3600000
                },
                {
                    id: 'America/New_York',
                    label: 'Eastern Standard Time (America/New_York)',
                    offset: -18000000
                },
                {
                    id: 'Asia/Kolkata',
                    label: 'India Standard Time (Asia/Kolkata)',
                    offset: 19800000
                },
                { id: 'Africa/Lagos', label: 'West Africa Time (Africa/Lagos)', offset: 3600000 },
                { id: 'UTC', label: 'Coordinated Universal Time (UTC)', offset: 0 }
            ]);
            spectator.detectChanges();

            expect(selects()[1].options?.map((option) => option.label)).toEqual([
                '(UTC-05:00) Eastern Standard Time (America/New_York)',
                '(UTC+00:00) Coordinated Universal Time (UTC)',
                '(UTC+01:00) Central European Time (Europe/Madrid)',
                '(UTC+01:00) West Africa Time (Africa/Lagos)',
                '(UTC+05:30) India Standard Time (Asia/Kolkata)'
            ]);
        });

        it('leaves out the legacy short codes and the aliases of UTC', () => {
            store.timezones.set([
                { id: 'ACT', label: 'Australian Central Standard Time (ACT)', offset: 34200000 },
                {
                    id: 'US/Mountain',
                    label: 'Mountain Standard Time (US/Mountain)',
                    offset: -25200000
                },
                { id: 'Etc/UTC', label: 'Coordinated Universal Time (Etc/UTC)', offset: 0 },
                { id: 'Universal', label: 'Coordinated Universal Time (Universal)', offset: 0 },
                { id: 'Zulu', label: 'Coordinated Universal Time (Zulu)', offset: 0 },
                { id: 'UTC', label: 'Coordinated Universal Time (UTC)', offset: 0 },
                {
                    id: 'America/Denver',
                    label: 'Mountain Standard Time (America/Denver)',
                    offset: -25200000
                }
            ]);
            spectator.detectChanges();

            expect(
                selects()[1].options?.map((option) => (option as { value: string }).value)
            ).toEqual(['America/Denver', 'UTC']);
        });

        it('leaves out the old names IANA keeps only for backward compatibility', () => {
            store.timezones.set([
                {
                    id: 'Asia/Calcutta',
                    label: 'India Standard Time (Asia/Calcutta)',
                    offset: 19800000
                },
                {
                    id: 'Asia/Kolkata',
                    label: 'India Standard Time (Asia/Kolkata)',
                    offset: 19800000
                },
                {
                    id: 'Europe/Kiev',
                    label: 'Eastern European Time (Europe/Kiev)',
                    offset: 7200000
                },
                {
                    id: 'Europe/Kyiv',
                    label: 'Eastern European Time (Europe/Kyiv)',
                    offset: 7200000
                },
                {
                    id: 'America/Buenos_Aires',
                    label: 'Argentina Time (America/Buenos_Aires)',
                    offset: -10800000
                },
                {
                    id: 'America/Argentina/Buenos_Aires',
                    label: 'Argentina Time (America/Argentina/Buenos_Aires)',
                    offset: -10800000
                },
                {
                    id: 'Australia/NSW',
                    label: 'Australian Eastern Time (Australia/NSW)',
                    offset: 36000000
                },
                {
                    id: 'America/Montreal',
                    label: 'Eastern Standard Time (America/Montreal)',
                    offset: -18000000
                },
                {
                    id: 'Pacific/Samoa',
                    label: 'Samoa Standard Time (Pacific/Samoa)',
                    offset: -39600000
                }
            ]);
            spectator.detectChanges();

            expect(
                selects()[1].options?.map((option) => (option as { value: string }).value)
            ).toEqual(['America/Argentina/Buenos_Aires', 'Europe/Kyiv', 'Asia/Kolkata']);
        });

        it('keeps the zones IANA merged but that still name their own country', () => {
            store.timezones.set([
                {
                    id: 'Europe/Oslo',
                    label: 'Central European Time (Europe/Oslo)',
                    offset: 3600000
                },
                { id: 'Asia/Kuwait', label: 'Arabia Standard Time (Asia/Kuwait)', offset: 10800000 }
            ]);
            spectator.detectChanges();

            expect(
                selects()[1].options?.map((option) => (option as { value: string }).value)
            ).toEqual(['Europe/Oslo', 'Asia/Kuwait']);
        });

        it('keeps the saved time zone in the list even when it is an old IANA name', () => {
            store.timezones.set([
                {
                    id: 'Asia/Calcutta',
                    label: 'India Standard Time (Asia/Calcutta)',
                    offset: 19800000
                }
            ]);
            store.draft.update((draft) =>
                draft
                    ? { ...draft, locale: { ...draft.locale, timeZoneId: 'Asia/Calcutta' } }
                    : draft
            );
            spectator.detectChanges();

            expect(
                selects()[1].options?.map((option) => (option as { value: string }).value)
            ).toEqual(['Asia/Calcutta']);
        });

        it('keeps the saved time zone in the list even when it is a legacy code', () => {
            store.timezones.set([
                {
                    id: 'US/Mountain',
                    label: 'Mountain Standard Time (US/Mountain)',
                    offset: -25200000
                },
                { id: 'UTC', label: 'Coordinated Universal Time (UTC)', offset: 0 }
            ]);
            store.draft.update((draft) =>
                draft ? { ...draft, locale: { ...draft.locale, timeZoneId: 'US/Mountain' } } : draft
            );
            spectator.detectChanges();

            expect(
                selects()[1].options?.map((option) => (option as { value: string }).value)
            ).toEqual(['US/Mountain', 'UTC']);
        });

        it('writes the chosen time zone to the store', () => {
            spectator.triggerEventHandler(
                '[data-testid="configuration-timezone"]',
                'ngModelChange',
                'Europe/Madrid'
            );

            expect(store.patchLocale).toHaveBeenCalledWith({ timeZoneId: 'Europe/Madrid' });
        });
    });

    it('shows the validation message for a missing time zone', () => {
        store.errors.set({ timeZoneId: 'configuration.validation.required' });
        spectator.detectChanges();

        expect(spectator.query(byTestId('configuration-locale'))).toContainText(
            'This field is required.'
        );
    });
});

describe('formatTimeInZone', () => {
    const now = new Date('2026-10-02T14:20:00Z');

    it('applies daylight saving time for the zone', () => {
        expect(formatTimeInZone(now, 'America/Chicago', -21600000)).toBe('09:20 CDT');
    });

    it('falls back to the raw offset for an ID the browser does not recognize', () => {
        expect(formatTimeInZone(now, 'Not/AZone', 3600000)).toBe('15:20 Not/AZone');
    });
});
