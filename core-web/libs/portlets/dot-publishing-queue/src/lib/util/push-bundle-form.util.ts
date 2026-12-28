import { DotPushPublishData, PushBundleForm, PushBundleOperation } from '@dotcms/dotcms-models';

/**
 * Translates the embedded form's `DotPushPublishData` (the same shape the
 * legacy AJAX dialog produces) into the v1 REST endpoint's `PushBundleForm`.
 *
 * Field map:
 *   pushActionSelected → operation        (same vocabulary, just renamed)
 *   environment[]      → environments[]   (renamed)
 *   filterKey          → filterKey
 *   publishDate + timezoneId → publishDate (ISO 8601 with TZ offset)
 *   expireDate  + timezoneId → expireDate  (same)
 *
 * Date conversion uses the user-selected `timezoneId` so the BE receives the
 * intended wall-clock time + offset (mirrors `PublishingJobsHelper#parseISO8601Date`
 * server-side).
 *
 * The form empties the filter on a Remove. The server requires one for every operation and uses
 * the default filter for a key it does not know, so `defaultFilterKey` fills that gap.
 *
 * @param value            the push-publish form value
 * @param defaultFilterKey the filter to send when the form has none
 * @returns the request body
 */
export function toPushBundleForm(value: DotPushPublishData, defaultFilterKey = ''): PushBundleForm {
    const operation = value.pushActionSelected as PushBundleOperation;
    const form: PushBundleForm = {
        operation,
        environments: value.environment,
        filterKey: value.filterKey || defaultFilterKey
    };

    if (
        operation === PushBundleOperation.PUBLISH ||
        operation === PushBundleOperation.PUBLISH_EXPIRE
    ) {
        if (value.publishDate) {
            form.publishDate = toIso8601WithOffset(new Date(value.publishDate), value.timezoneId);
        }
    }

    if (
        operation === PushBundleOperation.EXPIRE ||
        operation === PushBundleOperation.PUBLISH_EXPIRE
    ) {
        if (value.expireDate) {
            form.expireDate = toIso8601WithOffset(new Date(value.expireDate), value.timezoneId);
        }
    }

    return form;
}

/**
 * Formats `date` as ISO 8601 with the timezone offset of `timezoneId`.
 *
 * The wall-clock parts (yyyy-MM-ddTHH:mm:ss) come from the browser's local time
 * — this matches what the user picked in the date picker, and what the legacy
 * AJAX path sends. The offset suffix is computed for the user-selected timezone
 * at that instant (handles DST transitions correctly via `Intl.DateTimeFormat`).
 */
export function toIso8601WithOffset(date: Date, timezoneId: string): string {
    const pad = (n: number) => n.toString().padStart(2, '0');
    const yyyy = date.getFullYear();
    const mm = pad(date.getMonth() + 1);
    const dd = pad(date.getDate());
    const hh = pad(date.getHours());
    const mi = pad(date.getMinutes());
    const ss = pad(date.getSeconds());

    const offsetMinutes = getTimezoneOffsetMinutes(date, timezoneId);
    const sign = offsetMinutes >= 0 ? '+' : '-';
    const abs = Math.abs(offsetMinutes);
    const offHH = pad(Math.floor(abs / 60));
    const offMM = pad(abs % 60);

    return `${yyyy}-${mm}-${dd}T${hh}:${mi}:${ss}${sign}${offHH}:${offMM}`;
}

/** Returns minutes east of UTC for `timezoneId` at the instant `date` — e.g.
 * `-300` for America/New_York during EST, `+60` for Europe/Madrid in winter.
 * Diffs the wall-clock parts emitted by `Intl.DateTimeFormat` in UTC vs the
 * target zone; correct across DST. */
export function getTimezoneOffsetMinutes(date: Date, timezoneId: string): number {
    const fields: Intl.DateTimeFormatOptions = {
        year: 'numeric',
        month: '2-digit',
        day: '2-digit',
        hour: '2-digit',
        minute: '2-digit',
        second: '2-digit',
        hour12: false
    };
    const utcParts = partsToEpoch(
        new Intl.DateTimeFormat('en-US', { ...fields, timeZone: 'UTC' }).formatToParts(date)
    );
    const tzParts = partsToEpoch(
        new Intl.DateTimeFormat('en-US', { ...fields, timeZone: timezoneId }).formatToParts(date)
    );

    return Math.round((tzParts - utcParts) / 60000);
}

/** The UTC epoch of the wall-clock parts `Intl.DateTimeFormat` emitted; hour 24 is midnight. */
function partsToEpoch(parts: Intl.DateTimeFormatPart[]): number {
    const get = (type: string) => Number(parts.find((p) => p.type === type)?.value ?? 0);
    let hour = get('hour');
    if (hour === 24) {
        hour = 0;
    }

    return Date.UTC(get('year'), get('month') - 1, get('day'), hour, get('minute'), get('second'));
}
