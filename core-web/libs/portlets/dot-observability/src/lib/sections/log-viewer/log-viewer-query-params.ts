import { ActivatedRoute, Params, Router } from '@angular/router';

import { LOG_LEVELS, LogLevel, LogViewerFilter } from '../../models/log-viewer.models';

/** Splits a comma-separated parameter, dropping empty terms. */
function terms(value: unknown): string[] {
    return typeof value === 'string'
        ? value
              .split(',')
              .map((term) => term.trim())
              .filter(Boolean)
        : [];
}

function text(value: unknown): string | null {
    return typeof value === 'string' && value ? value : null;
}

/** Reads the filter from the address; unknown values fall back to the default. */
export function parseLogViewerParams(params: Params): LogViewerFilter {
    const level = typeof params['level'] === 'string' ? params['level'].toUpperCase() : null;

    return {
        level: LOG_LEVELS.includes(level as LogLevel) ? (level as LogLevel) : null,
        logger: terms(params['logger']),
        names: terms(params['names']),
        text: text(params['text']) ?? '',
        from: text(params['from']),
        to: text(params['to']),
        nodes: params['nodes'] === 'all' ? 'all' : 'this',
        follow: params['follow'] !== 'false'
    };
}

/** Writes the filter as address parameters, leaving out everything at its default. */
export function toLogViewerParams(filter: LogViewerFilter): Params {
    const params: Params = {};
    if (filter.level) {
        params['level'] = filter.level;
    }
    if (filter.logger.length) {
        params['logger'] = filter.logger.join(',');
    }
    if (filter.names.length) {
        params['names'] = filter.names.join(',');
    }
    if (filter.text) {
        params['text'] = filter.text;
    }
    if (filter.from) {
        params['from'] = filter.from;
    }
    if (filter.to) {
        params['to'] = filter.to;
    }
    if (filter.nodes !== 'this') {
        params['nodes'] = filter.nodes;
    }
    if (!filter.follow) {
        params['follow'] = 'false';
    }

    return params;
}

/** Puts the filter in the address, replacing the current history entry. */
export function navigateToLogViewerFilter(
    router: Router,
    route: ActivatedRoute,
    filter: LogViewerFilter
): void {
    router.navigate([], {
        relativeTo: route,
        queryParams: toLogViewerParams(filter),
        replaceUrl: true
    });
}

/** Where a one-click "view output" link goes: the Log viewer on some names and a time range. */
export interface LogViewerLinkTarget {
    names: string[];
    from?: string | null;
    to?: string | null;
}

/** The root logger as a change is created with it ('ROOT') and as the server stores it (''). */
const ROOT_LOGGER_NAMES = ['ROOT', ''];

/**
 * A router link to the Log viewer filtered on the names, from and to (FR-050). A change that holds
 * the root logger has no name filter: every entry comes under the root logger, while the name
 * filter would match only a logger literally named ROOT and hide the rest of the change's output.
 */
export function logViewerLink(target: LogViewerLinkTarget): {
    commands: string[];
    queryParams: Params;
} {
    const names = target.names.some((name) => ROOT_LOGGER_NAMES.includes(name)) ? [] : target.names;
    const queryParams: Params = {};
    if (names.length) {
        queryParams['names'] = names.join(',');
    }
    if (target.from) {
        queryParams['from'] = target.from;
    }
    if (target.to) {
        queryParams['to'] = target.to;
    }

    return { commands: ['/observability-beta', 'logs'], queryParams };
}
