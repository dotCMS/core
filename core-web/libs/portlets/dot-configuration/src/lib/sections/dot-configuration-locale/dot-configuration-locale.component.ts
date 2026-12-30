import { interval } from 'rxjs';

import { Component, computed, inject } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';

import { SelectModule } from 'primeng/select';
import { TagModule } from 'primeng/tag';

import { map, startWith } from 'rxjs/operators';

import { DotSystemTimezone } from '@dotcms/dotcms-models';
import { DotMessagePipe } from '@dotcms/ui';

import { LEGACY_TIME_ZONES } from './legacy-time-zones';

import { DotConfigurationCardComponent } from '../../components/dot-configuration-card/dot-configuration-card.component';
import { DotConfigurationStore } from '../../store/dot-configuration.store';

/** How often the time badge refreshes. It shows minutes, so once a minute is enough. */
const CLOCK_TICK_MS = 60_000;

const FALLBACK_TIME_ZONE = 'UTC';

interface SelectOption {
    label: string;
    value: string;
}

/**
 * Zone IDs in the `Area/Location` form of the IANA database. Java also lists the legacy short
 * codes (`ACT`, `EST`) and aliases (`US/Mountain`, `Etc/UTC`, `Universal`, `Zulu`), which repeat
 * these zones under other names.
 */
const CANONICAL_ZONE =
    /^(?:Africa|America|Antarctica|Arctic|Asia|Atlantic|Australia|Europe|Indian|Pacific)\//;

const MS_PER_MINUTE = 60_000;

/**
 * Formats a raw offset as `UTC+05:30` or `UTC-05:00`.
 *
 * @param offset - Offset from UTC in milliseconds, without daylight saving.
 * @returns The offset as shown in the time zone list.
 */
export function formatUtcOffset(offset: number): string {
    const totalMinutes = Math.round(Math.abs(offset) / MS_PER_MINUTE);
    const hours = String(Math.floor(totalMinutes / 60)).padStart(2, '0');
    const minutes = String(totalMinutes % 60).padStart(2, '0');

    return `UTC${offset < 0 ? '-' : '+'}${hours}:${minutes}`;
}

/**
 * The time zones offered in the Time zone list: one entry per IANA zone plus `UTC`, without the
 * old names IANA keeps for backward compatibility, sorted by offset and then by name, each
 * labelled with its offset. The zone in the form is always kept, even when it is a legacy code or
 * an old name, so a configuration saved with one still shows its value.
 *
 * @param timezones - Every zone the server accepts.
 * @param selectedId - The zone in the form.
 * @returns The options of the Time zone list.
 */
export function toTimeZoneOptions(
    timezones: DotSystemTimezone[],
    selectedId: string | undefined
): SelectOption[] {
    return timezones
        .filter(
            ({ id }) =>
                (CANONICAL_ZONE.test(id) && !LEGACY_TIME_ZONES.has(id)) ||
                id === FALLBACK_TIME_ZONE ||
                id === selectedId
        )
        .sort((a, b) => a.offset - b.offset || a.label.localeCompare(b.label))
        .map(({ id, label, offset }) => ({
            label: `(${formatUtcOffset(offset)}) ${label}`,
            value: id
        }));
}

/**
 * Current time in a time zone, with the zone's short name: `16:20 GMT+2`, `09:20 CDT`.
 *
 * @param now - Moment to show.
 * @param timeZoneId - Java time zone ID, as listed by the server.
 * @param rawOffset - The zone's offset from UTC in milliseconds, without daylight saving.
 * @returns The formatted time. A legacy Java ID the browser does not recognize is shown with
 * its raw offset applied and its ID as the name, since daylight saving cannot be known for it.
 */
export function formatTimeInZone(now: Date, timeZoneId: string, rawOffset: number): string {
    try {
        return new Intl.DateTimeFormat('en-US', {
            hour: '2-digit',
            minute: '2-digit',
            hourCycle: 'h23',
            timeZone: timeZoneId,
            timeZoneName: 'short'
        }).format(now);
    } catch {
        const shifted = new Date(now.getTime() + rawOffset);
        const time = new Intl.DateTimeFormat('en-US', {
            hour: '2-digit',
            minute: '2-digit',
            hourCycle: 'h23',
            timeZone: 'UTC'
        }).format(shifted);

        return `${time} ${timeZoneId}`;
    }
}

/**
 * Locale card: the language and time zone used when a user has not set their own, plus a badge
 * with the current time in the time zone selected in the form, updated as the selection changes.
 */
@Component({
    selector: 'dot-configuration-locale',
    imports: [FormsModule, SelectModule, TagModule, DotMessagePipe, DotConfigurationCardComponent],
    templateUrl: './dot-configuration-locale.component.html'
})
export class DotConfigurationLocaleComponent {
    protected readonly store = inject(DotConfigurationStore);

    readonly #now = toSignal(
        interval(CLOCK_TICK_MS).pipe(
            startWith(0),
            map(() => new Date())
        ),
        { initialValue: new Date() }
    );

    protected readonly $zoneTime = computed(() => {
        const timeZoneId = this.store.draft()?.locale.timeZoneId || FALLBACK_TIME_ZONE;
        const rawOffset =
            this.store.timezones().find((timezone) => timezone.id === timeZoneId)?.offset ?? 0;

        return formatTimeInZone(this.#now(), timeZoneId, rawOffset);
    });

    protected readonly $languageOptions = computed<SelectOption[]>(() =>
        this.store.adminLocales().map((locale) => ({
            label: locale.displayName,
            value: `${locale.language}_${locale.country}`
        }))
    );

    protected readonly $timeZoneOptions = computed<SelectOption[]>(() =>
        toTimeZoneOptions(this.store.timezones(), this.store.draft()?.locale.timeZoneId)
    );

    protected readonly $locale = computed(() => this.store.draft()?.locale);

    onLanguageChange(languageId: string): void {
        this.store.patchLocale({ languageId });
    }

    onTimeZoneChange(timeZoneId: string): void {
        this.store.patchLocale({ timeZoneId });
    }
}
