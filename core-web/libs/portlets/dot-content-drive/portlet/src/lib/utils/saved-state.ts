import { Params } from '@angular/router';

import { DotDriveSavedStates } from '@dotcms/dotcms-models';
import { isPlainObject } from '@dotcms/utils';

import { decodeFilters, encodeFilters } from './functions';

import { CONTENT_DRIVE_BROWSING_PARAM, DEFAULT_SORT } from '../shared/constants';
import {
    DotContentDriveBrowsingParam,
    DotContentDriveBrowsingState,
    DotContentDriveSavedParams,
    DotContentDriveSort,
    DotContentDriveSortOrder
} from '../shared/models';

/** Joins the field and the order in the address's `sort` param, as in `title:asc` (FR-009). */
const SORT_PARAM_SEPARATOR = ':';

/**
 * Whether the address says what to show (Terms: address with state): a folder, or filters that
 * decode to at least one filter, seeded defaults included.
 *
 * @param {Params} params The address's query params.
 * @return {*} {boolean} True when the address wins over the saved state (FR-001).
 */
export function hasAddressState(params: Params): boolean {
    if (params[CONTENT_DRIVE_BROWSING_PARAM.PATH]) {
        return true;
    }

    const filters = decodeFilters(params[CONTENT_DRIVE_BROWSING_PARAM.FILTERS] ?? '');

    return Object.keys(filters).length > 0;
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

    const separator = value.indexOf(SORT_PARAM_SEPARATOR);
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

    return `${field}${SORT_PARAM_SEPARATOR}${order}`;
}

/**
 * The browsing params as the address carries them: the address writer writes these, and the
 * saved state is a copy of them (#38092, FR-007).
 *
 * @param {DotContentDriveBrowsingState} state What the Drive shows.
 * @return {*} Each param's text, or `null` when the address leaves it out.
 */
export function browsingParamsOf({
    path,
    filters,
    sort,
    isTreeExpanded
}: DotContentDriveBrowsingState): Record<DotContentDriveBrowsingParam, string | null> {
    return {
        [CONTENT_DRIVE_BROWSING_PARAM.PATH]: path || null,
        [CONTENT_DRIVE_BROWSING_PARAM.FILTERS]: Object.keys(filters).length
            ? encodeFilters(filters)
            : null,
        [CONTENT_DRIVE_BROWSING_PARAM.SORT]: sortParamOf(sort),
        [CONTENT_DRIVE_BROWSING_PARAM.IS_TREE_EXPANDED]: String(isTreeExpanded)
    };
}

/**
 * Reads one screen's saved params. A screen entry that is not an object reads as nothing saved,
 * and a param that is not text is skipped alone (FR-023).
 *
 * @param {DotDriveSavedStates} states Every screen's saved params, as the storage layer returned them.
 * @param {string} screen The screen's portlet id.
 * @return {*} {DotContentDriveSavedParams} The screen's params that are text.
 */
export function readSavedParams(
    states: DotDriveSavedStates,
    screen: string
): DotContentDriveSavedParams {
    const saved = states[screen];

    if (!isPlainObject(saved)) {
        return {};
    }

    return Object.values(CONTENT_DRIVE_BROWSING_PARAM).reduce<DotContentDriveSavedParams>(
        (params, param) =>
            typeof saved[param] === 'string' ? { ...params, [param]: saved[param] } : params,
        {}
    );
}

function isSortOrder(value: unknown): value is DotContentDriveSortOrder {
    return Object.values<unknown>(DotContentDriveSortOrder).includes(value);
}
