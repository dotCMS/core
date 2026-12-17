import { Params } from '@angular/router';

import { DOT_DRIVE_UNREADABLE_SAVED_STATES } from '@dotcms/data-access';
import { DotDriveSavedStates } from '@dotcms/dotcms-models';
import { HEADER_COLUMNS } from '@dotcms/ui';
import { isPlainObject } from '@dotcms/utils';

import { decodeByFilterKey, decodeFilters, isKnownFilterKey, isSeededFilter } from './functions';

import { DEFAULT_SORT, DEFAULT_TREE_EXPANDED, USER_SEARCHABLE_PREFIX } from '../shared/constants';
import {
    DOT_CONTENT_DRIVE_DROPPED_KIND,
    DotContentDriveDroppedKind,
    DotContentDriveDroppedValue,
    DotContentDriveFilters,
    DotContentDriveSavedState,
    DotContentDriveSavedStateRead,
    DotContentDriveSort,
    DotContentDriveSortOrder,
    DotKnownContentDriveFilters
} from '../shared/models';

/** The list's fixed sortable columns: the only sorts a saved state keeps (FR-025a). */
const SAVED_SORT_FIELDS: string[] = HEADER_COLUMNS.filter((column) => column.sortable).map(
    (column) => column.field
);

/** How a dropped item of a list filter is named to the user; other keys are named by the key. */
const DROPPED_KIND_BY_FILTER_KEY: Partial<
    Record<keyof DotKnownContentDriveFilters, DotContentDriveDroppedKind>
> = {
    contentType: DOT_CONTENT_DRIVE_DROPPED_KIND.CONTENT_TYPE,
    languageId: DOT_CONTENT_DRIVE_DROPPED_KIND.LANGUAGE,
    workflow: DOT_CONTENT_DRIVE_DROPPED_KIND.WORKFLOW
};

const NOTHING_SAVED: DotContentDriveSavedStateRead = {
    state: null,
    unreadable: false,
    dropped: []
};

const UNREADABLE: DotContentDriveSavedStateRead = { ...NOTHING_SAVED, unreadable: true };

/**
 * Whether the address says what to show (Terms: address with state): a folder, or filters that
 * decode to at least one filter, seeded defaults included.
 *
 * @param {Params} params The address's query params.
 * @return {*} {boolean} True when the address wins over the saved state (FR-001).
 */
export function hasAddressState(params: Params): boolean {
    if (params['path']) {
        return true;
    }

    return Object.keys(decodeFilters(params['filters'] ?? '')).length > 0;
}

/**
 * Reads the address's `sort` param (FR-009): any field that is not empty, with an order the Drive
 * knows.
 *
 * @param {unknown} value The raw param.
 * @return {*} {DotContentDriveSort | null} The sort, or `null` when the param is missing or malformed.
 */
export function parseSortParam(value: unknown): DotContentDriveSort | null {
    if (typeof value !== 'string') {
        return null;
    }

    const separator = value.indexOf(':');
    const field = value.substring(0, separator);
    const order = value.substring(separator + 1);

    if (!field || !isSortOrder(order)) {
        return null;
    }

    return { field, order };
}

/**
 * Writes a sort as the address's `sort` param (FR-009).
 *
 * @param {DotContentDriveSort} sort The sort the Drive shows.
 * @return {*} {string | null} `field:order`, or `null` for the default sort, which the address leaves out.
 */
export function sortParamOf({ field, order }: DotContentDriveSort): string | null {
    if (field === DEFAULT_SORT.field && order === DEFAULT_SORT.order) {
        return null;
    }

    return `${field}:${order}`;
}

/**
 * Reads one screen's saved state, judging each field on its own (FR-025, FR-025a).
 *
 * @param {DotDriveSavedStates} stored Every screen's saved state, as the storage layer returned it.
 * @param {string} screen The screen's portlet id.
 * @return {*} {DotContentDriveSavedStateRead} What restores, and what was dropped.
 */
export function readSavedState(
    stored: DotDriveSavedStates,
    screen: string
): DotContentDriveSavedStateRead {
    if (stored === DOT_DRIVE_UNREADABLE_SAVED_STATES) {
        return UNREADABLE;
    }

    if (!Object.hasOwn(stored, screen)) {
        return NOTHING_SAVED;
    }

    const raw = stored[screen];

    if (!isPlainObject(raw)) {
        return UNREADABLE;
    }

    const dropped: DotContentDriveDroppedValue[] = [];
    const filters = readFilters(raw['filters'], dropped);
    const path = readPath(raw['path'], dropped);
    const sort = readSort(raw['sort'], dropped);
    const isTreeExpanded = readTreeExpanded(raw['isTreeExpanded'], dropped);

    return {
        state: { filters, ...(path ? { path } : {}), sort, isTreeExpanded },
        unreadable: false,
        dropped
    };
}

/**
 * The state to save for what the Drive shows: no seeded defaults (FR-011a), and the default sort in
 * place of a sort outside the fixed columns (FR-025a).
 *
 * @param {DotContentDriveSavedState} state What the Drive shows.
 * @param {number | undefined} defaultLanguageId The default language id, when known.
 * @return {*} {DotContentDriveSavedState} The state to save.
 */
export function toSavedState(
    { filters, path, sort, isTreeExpanded }: DotContentDriveSavedState,
    defaultLanguageId: number | undefined
): DotContentDriveSavedState {
    const saved = Object.fromEntries(
        Object.entries(filters).filter(
            ([key, value]) => !isSeededFilter(key, value, defaultLanguageId)
        )
    );

    return {
        filters: saved,
        ...(path ? { path } : {}),
        sort: SAVED_SORT_FIELDS.includes(sort.field) ? sort : DEFAULT_SORT,
        isTreeExpanded
    };
}

function isSortOrder(value: unknown): value is DotContentDriveSortOrder {
    return Object.values<unknown>(DotContentDriveSortOrder).includes(value);
}

function readFilters(raw: unknown, dropped: DotContentDriveDroppedValue[]): DotContentDriveFilters {
    if (raw === undefined) {
        return {};
    }

    if (!isPlainObject(raw)) {
        dropped.push({ kind: DOT_CONTENT_DRIVE_DROPPED_KIND.FILTERS });

        return {};
    }

    const filters: DotContentDriveFilters = {};

    for (const [key, value] of Object.entries(raw)) {
        const kept = readFilter(key, value, dropped);

        if (kept !== null) {
            filters[key] = kept;
        }
    }

    return filters;
}

/** One filter, as the address checks would keep it; `null` when nothing of it is left. */
function readFilter(
    key: string,
    value: unknown,
    dropped: DotContentDriveDroppedValue[]
): string | string[] | null {
    if (key.startsWith(USER_SEARCHABLE_PREFIX)) {
        return typeof value === 'string' ? value : dropFilter(key, dropped);
    }

    if (!isKnownFilterKey(key)) {
        return dropFilter(key, dropped);
    }

    if (Array.isArray(value)) {
        return readFilterList(key, value, dropped);
    }

    if (typeof value !== 'string' || decodeByFilterKey[key](value) !== value) {
        return dropFilter(key, dropped);
    }

    return value;
}

/** A list filter: an item that is not text is dropped alone, then the address checks run. */
function readFilterList(
    key: keyof DotKnownContentDriveFilters,
    values: unknown[],
    dropped: DotContentDriveDroppedValue[]
): string[] | null {
    const itemKind = DROPPED_KIND_BY_FILTER_KEY[key];
    const texts: string[] = [];

    for (const value of values) {
        if (typeof value === 'string') {
            texts.push(value);
        } else {
            dropped.push(itemKind ? { kind: itemKind, value: String(value) } : filterDropped(key));
        }
    }

    const decoded = decodeByFilterKey[key](texts.join(','));
    const kept = Array.isArray(decoded) ? decoded : [];

    if (kept.length !== texts.length) {
        dropped.push(filterDropped(key));
    }

    return kept.length ? kept : null;
}

function readPath(raw: unknown, dropped: DotContentDriveDroppedValue[]): string | undefined {
    if (typeof raw === 'string') {
        return raw || undefined;
    }

    if (raw !== undefined) {
        dropped.push({ kind: DOT_CONTENT_DRIVE_DROPPED_KIND.FOLDER });
    }

    return undefined;
}

function readSort(raw: unknown, dropped: DotContentDriveDroppedValue[]): DotContentDriveSort {
    if (raw === undefined) {
        return DEFAULT_SORT;
    }

    const field = isPlainObject(raw) ? raw['field'] : undefined;
    const order = isPlainObject(raw) ? raw['order'] : undefined;

    if (typeof field === 'string' && SAVED_SORT_FIELDS.includes(field) && isSortOrder(order)) {
        return { field, order };
    }

    dropped.push({ kind: DOT_CONTENT_DRIVE_DROPPED_KIND.SORT });

    return DEFAULT_SORT;
}

function readTreeExpanded(raw: unknown, dropped: DotContentDriveDroppedValue[]): boolean {
    if (typeof raw === 'boolean') {
        return raw;
    }

    if (raw !== undefined) {
        dropped.push({ kind: DOT_CONTENT_DRIVE_DROPPED_KIND.TREE });
    }

    return DEFAULT_TREE_EXPANDED;
}

/** How a dropped filter is named: the search term by its role, any other by its key. */
function filterDropped(key: string): DotContentDriveDroppedValue {
    return key === 'title'
        ? { kind: DOT_CONTENT_DRIVE_DROPPED_KIND.SEARCH_TERM }
        : { kind: DOT_CONTENT_DRIVE_DROPPED_KIND.FILTER, value: key };
}

function dropFilter(key: string, dropped: DotContentDriveDroppedValue[]): null {
    dropped.push(filterDropped(key));

    return null;
}
