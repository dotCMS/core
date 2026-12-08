import { DEFAULT_VIEW_TYPE } from '../shared/constants';
import { DOT_CONTENT_DRIVE_VIEW_TYPE, DotContentDriveViewType } from '../shared/models';

/** Used when the screen hosting the Drive cannot be told apart. */
const FALLBACK_PORTLET_ID = 'content-drive';

/**
 * The screen the view is remembered for: the portlet hosting the Drive. Each screen that hosts the
 * Drive (the Drive itself, and each custom tool, #37931) keeps its own view.
 *
 * @param portletId The id of the screen's portlet (the first segment of its URL), if known.
 */
export function viewTypeScreen(portletId: string | undefined): string {
    return portletId || FALLBACK_PORTLET_ID;
}

/**
 * Reads a view from any of its sources: the URL, browser storage or a custom tool's
 * `dataViewMode`. Letter case and surrounding spaces are ignored.
 *
 * @param value Whatever the source holds.
 * @returns `list` or `card`, or `null` when the value is not one of them.
 */
export function parseViewType(value: unknown): DotContentDriveViewType | null {
    if (typeof value !== 'string') {
        return null;
    }

    const normalized = value.trim().toLowerCase();

    return normalized === DOT_CONTENT_DRIVE_VIEW_TYPE.LIST ||
        normalized === DOT_CONTENT_DRIVE_VIEW_TYPE.CARD
        ? normalized
        : null;
}

/**
 * Decides which view the Drive opens in (#37930, FR-002a). The first value that reads as a view
 * wins, in this order:
 *
 * 1. `viewType` in the URL — an explicit choice, such as a link someone shared;
 * 2. the view the user last picked on this screen, remembered in the browser;
 * 3. the custom tool's default view (`defaultViewType`, #37931);
 * 4. the table.
 *
 * @param sources The raw value of each source; any of them may be missing or unreadable.
 */
export function resolveViewType(sources: {
    urlViewType: unknown;
    storedViewType: unknown;
    defaultViewType: unknown;
}): DotContentDriveViewType {
    return (
        parseViewType(sources.urlViewType) ??
        parseViewType(sources.storedViewType) ??
        parseViewType(sources.defaultViewType) ??
        DEFAULT_VIEW_TYPE
    );
}
