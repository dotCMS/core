import { Params } from '@angular/router';

import { CurrentUser } from '@dotcms/dotcms-js';
import {
    DEFAULT_VARIANT_ID,
    DotCMSContentlet,
    DotContainerMap,
    DotDevice,
    DotExperiment,
    EXPERIMENT_RETURN_PARAM
} from '@dotcms/dotcms-models';
import { DotEditContentRequest } from '@dotcms/edit-content';
import {
    DotCMSPage,
    DotCMSPageAssetContainers,
    DotCMSSite,
    DotCMSURLContentMap,
    DotCMSVanityUrl,
    DotCMSViewAsPersona
} from '@dotcms/types';

import { canvasOf, scrollCanvasTo } from './canvas-scroll';

import { EmaDragItem } from '../edit-ema-editor/components/ema-page-dropzone/types';
import { DotPageApiParams, DotPageAssetKeys } from '../services/dot-page-api/dot-page-api.service';
import {
    COMMON_ERRORS,
    CONTENTLET_SELECTOR_URL,
    DEFAULT_PERSONA,
    LAYOUT_URL,
    PERSONA_KEY
} from '../shared/consts';
import { CONTAINER_INSERT_ERROR } from '../shared/enums';
import {
    ActionPayload,
    ContainerPayload,
    ContentletDragPayload,
    ContentTypeDragPayload,
    DotPageAssetParams,
    DragDatasetItem,
    PageContainer,
    SelectedContentlet
} from '../shared/models';
import { IframeAccessMode, Orientation } from '../store/models';

/**
 * Builds a `<base>` href from a page URI.
 *
 * Example:
 * - pageURI: `/about-us/index`
 * - origin: `https://example.com`
 * => `https://example.com/about-us/`
 */
export function getBaseHrefFromPageURI(pageURI: string, origin: string): string {
    try {
        const parsedUrl = new URL(pageURI, origin);
        const pathnameParts = parsedUrl.pathname.split('/');

        // Remove last segment (page name) to keep the directory as base
        if (pathnameParts.length > 1) {
            pathnameParts.pop();
        }

        const basePath = pathnameParts.join('/') || '/';
        const normalizedBasePath = basePath.endsWith('/') ? basePath : basePath + '/';

        return parsedUrl.origin + normalizedBasePath;
    } catch {
        // If URL parsing fails (malformed input), fall back to a safe base.
        // `origin` is expected to be a valid origin string (e.g. window.location.origin),
        // but we guard it anyway.
        try {
            return new URL(origin).origin + '/';
        } catch {
            return '/';
        }
    }
}

export function getIframeAccessMode(
    clientHost?: string,
    currentOrigin = window.location.origin
): IframeAccessMode {
    if (!clientHost) {
        return IframeAccessMode.LOCAL;
    }

    try {
        return new URL(clientHost, currentOrigin).origin === new URL(currentOrigin).origin
            ? IframeAccessMode.LOCAL
            : IframeAccessMode.CROSS_ORIGIN;
    } catch {
        return IframeAccessMode.CROSS_ORIGIN;
    }
}

/**
 * Escapes a string for safe interpolation inside a double-quoted HTML attribute value.
 *
 * Note: Even if a value is a valid URL, it may still contain HTML-sensitive characters
 * (or become unsafe if the upstream normalization changes). This is a defense-in-depth
 * helper for string-based HTML injection use-cases.
 */
export function escapeHtmlAttributeValue(value: string): string {
    return value
        .replace(/&/g, '&amp;')
        .replace(/"/g, '&quot;')
        .replace(/'/g, '&#39;')
        .replace(/</g, '&lt;')
        .replace(/>/g, '&gt;');
}

/**
 * Returns the resolved (absolute) href from a click target.
 *
 * - If the click happens on an `<a>`, returns `a.href`
 * - If the click happens inside an `<a>` (e.g. `<img>` inside `<a>`), returns `closest('a').href`
 *
 * IMPORTANT: Uses the resolved `href` (respects `<base>`) rather than `getAttribute('href')`.
 *
 * This helper is intentionally tolerant of test doubles (plain objects) that expose `href` and `closest`.
 */
export function getHrefFromClickTarget(target: EventTarget | null): string | null {
    const maybeTarget = target as unknown as {
        href?: string | null;
        closest?: (selector: string) => { href?: string | null } | null;
    } | null;

    if (!maybeTarget) {
        return null;
    }

    if (maybeTarget.href) {
        return maybeTarget.href;
    }

    return maybeTarget.closest?.('a')?.href ?? null;
}

/**
 * Resolves the anchor a click is meant for, even when the hit-tested
 * `target` isn't the anchor itself.
 *
 * Checks ancestors first (`target.closest('a')`), same as a normal click. If
 * that finds nothing, falls back to a descendant anchor — but only when
 * there's exactly one inside `target`, AND that anchor has
 * `pointer-events: none`. This covers a real pattern: an anchor styled that
 * way, wrapped in a container a page's own script makes clickable instead
 * (e.g. a "clickable card"). Hit-testing a `pointer-events: none` element
 * always resolves to whatever is behind it — here, its own containing
 * wrapper — so `target.closest('a')` can never find it no matter how
 * precisely the click lands; `pointer-events: none` is also the only reason
 * hit-testing could have skipped a real, clickable anchor to land on `target`
 * in the first place, so it's what tells this apart from a click that merely
 * landed somewhere else inside a large, unrelated container that happens to
 * contain one ordinary link.
 *
 * Multiple descendant anchors are left alone (returns `null`): picking one
 * would be a guess, and guessing wrong risks navigating somewhere the user
 * didn't click.
 */
export function resolveClickedAnchor(target: HTMLElement): HTMLAnchorElement | null {
    const ancestorAnchor = target.closest('a');

    if (ancestorAnchor) {
        return ancestorAnchor;
    }

    const descendantAnchors = target.querySelectorAll('a');

    if (descendantAnchors.length !== 1) {
        return null;
    }

    const [onlyAnchor] = descendantAnchors;

    return getComputedStyle(onlyAnchor).pointerEvents === 'none' ? onlyAnchor : null;
}

/**
 * Whether an `href` points somewhere the browser would actually navigate to.
 *
 * `#…` (same-page scroll) and `javascript:…` (a page's own click handler,
 * invoked via the pseudo-protocol instead of a real `onclick`/listener) never
 * navigate anywhere — a page's own UI commonly uses both as an `<a>`-shaped
 * button (accordions, tabs, Bootstrap-style `data-toggle` collapses). Treating
 * them as a real link caused dotCMS/core#37961's second QA regression: the
 * editor took over (and thus `stopPropagation()`-blocked) clicks on these
 * non-navigating anchors, so the page's own handler for them never ran.
 */
export function isNavigableHref(href: string | null | undefined): boolean {
    if (!href) {
        return false;
    }

    return !href.startsWith('#') && !/^\s*javascript:/i.test(href);
}

/**
 * Ensure the rendered HTML has a `<base>` tag so relative links resolve properly inside iframes.
 *
 * If a `<base>` tag already exists, this is a no-op.
 */
export type InjectBaseTagData = {
    html: string;
    url: string;
    origin: string;
};

function hasRealBaseTag(html: string): boolean {
    // Ignore <base> that appears inside HTML comments or CDATA blocks
    // so we don't mistakenly treat it as an actual tag in the document.
    const withoutCommentsAndCdata = html
        .replace(/<!--[\s\S]*?-->/g, '')
        .replace(/<!\[CDATA\[[\s\S]*?\]\]>/g, '');

    return /<base\b/i.test(withoutCommentsAndCdata);
}

/**
 * Injects a `<base>` tag into the HTML if it is missing.
 *
 * @param {InjectBaseTagData} data - The data to inject the base tag into.
 * @return {string} The HTML with the base tag injected.
 */
export function injectBaseTag({ html, url, origin }: InjectBaseTagData): string {
    if (!html || !url || !origin || hasRealBaseTag(html)) {
        return html;
    }

    const baseHref = getBaseHrefFromPageURI(url, origin);
    const baseTag = `<base href="${escapeHtmlAttributeValue(baseHref)}">`;

    // Prefer placing `<base>` inside an existing `<head>` (right after the opening tag)
    // This avoids accidentally matching `</head>` that could appear in comments or strings.
    const headOpenMatch = html.match(/<head[^>]*>/i)?.[0];
    if (headOpenMatch) {
        return html.replace(headOpenMatch, headOpenMatch + baseTag);
    }

    // Fallback: if there is a closing head but we couldn't find an opening head tag.
    // Use a case-insensitive match for `</head>` and only replace the first occurrence.
    const headCloseMatch = html.match(/<\/head\s*>/i)?.[0];
    if (headCloseMatch) {
        return html.replace(headCloseMatch, baseTag + headCloseMatch);
    }

    // Fallbacks for advanced templates (may not include head/body tags)
    const htmlOpenMatch = html.match(/<html[^>]*>/i)?.[0];
    if (htmlOpenMatch) {
        return html.replace(htmlOpenMatch, htmlOpenMatch + `<head>${baseTag}</head>`);
    }

    const bodyOpenMatch = html.match(/<body[^>]*>/i)?.[0];
    if (bodyOpenMatch) {
        return html.replace(bodyOpenMatch, `<head>${baseTag}</head>` + bodyOpenMatch);
    }

    return `<head>${baseTag}</head>` + html;
}

const REORDER_MENU_BASE_URL =
    'c/portal/layout?p_l_id=2df9f117-b140-44bf-93d7-5b10a36fb7f9&p_p_id=site-browser&p_p_action=1&p_p_state=maximized&_site_browser_struts_action=%2Fext%2Ffolders%2Forder_menu';

export const TEMPORAL_DRAG_ITEM: EmaDragItem = {
    baseType: 'dotAsset',
    contentType: 'dotAsset',
    draggedPayload: {
        type: 'temp'
    }
};

/**
 * Insert a contentlet in a container
 *
 * @export
 * @param {ActionPayload} action
 * @return {*}  {{
 *    pageContainers: PageContainer[];
 *   didInsert: boolean;
 *   errorCode?: CONTAINER_INSERT_ERROR;
 * }}
 */
export function insertContentletInContainer(action: ActionPayload): {
    pageContainers: PageContainer[];
    didInsert: boolean;
    errorCode?: CONTAINER_INSERT_ERROR;
} {
    if (action.position) {
        return insertPositionedContentletInContainer(action);
    }

    let didInsert = false;
    let errorCode: CONTAINER_INSERT_ERROR | undefined;

    const { pageContainers, container, personaTag, newContentletId } = action;

    const containerIsOnPageResponse = pageContainers.find((pageContainer) =>
        areContainersEquals(pageContainer, container)
    );

    // We had a case where users are using the #parseContainer macro to hard code containers on their themes
    // This case was not taken into account when we moved to design templates, so the container is not getting indexed on the PageAPI until we add some content
    // That means, we have to trust the data we got from our SDK when we are adding a contentlet to a container and add the container to the pageContainers array if it's not there
    // https://github.com/dotCMS/core/issues/31790#issuecomment-2945998795
    if (!containerIsOnPageResponse) {
        pageContainers.push({
            ...container,
            contentletsId: [...(container.contentletsId ?? [])]
        });
    }

    const newPageContainers = pageContainers.map((pageContainer) => {
        if (areContainersEquals(pageContainer, container)) {
            // Check if content already exists (duplicate)
            if (pageContainer.contentletsId.includes(newContentletId!)) {
                errorCode = CONTAINER_INSERT_ERROR.DUPLICATE_CONTENT;
                return pageContainer;
            }

            // Validate container limit before adding
            const maxContentlets = container.maxContentlets;
            if (maxContentlets && pageContainer.contentletsId.length >= maxContentlets) {
                // Container is at or over its limit, don't add
                errorCode = CONTAINER_INSERT_ERROR.CONTAINER_LIMIT_REACHED;
                return pageContainer;
            }

            pageContainer.contentletsId.push(newContentletId!);
            didInsert = true;
        }

        pageContainer.personaTag = personaTag;

        return pageContainer;
    });

    return {
        pageContainers: newPageContainers,
        didInsert,
        errorCode
    };
}

/**
 * Delete a contentlet from a container
 *
 * @export
 * @param {ActionPayload} action
 * @return {*}  {PageContainer[]}
 */
export function deleteContentletFromContainer(action: ActionPayload): {
    pageContainers: PageContainer[];
    contentletsId: string[];
} {
    const { pageContainers, container, contentlet, personaTag } = action;

    let contentletsId: string[] = [];

    const containerIsOnPageResponse = pageContainers.find((pageContainer) =>
        areContainersEquals(pageContainer, container)
    );

    // We had a case where users are using the #parseContainer macro to hard code containers on their themes
    // This case was not taken into account when we moved to design templates, so the container is not getting indexed on the PageAPI until we add some content
    // That means, we have to trust the data we got from our SDK when we are adding a contentlet to a container and add the container to the pageContainers array if it's not there
    // https://github.com/dotCMS/core/issues/31790#issuecomment-2945998795
    if (!containerIsOnPageResponse) {
        pageContainers.push({
            ...container,
            contentletsId: [...(container.contentletsId ?? [])]
        });
    }

    const newPageContainers = pageContainers.map((currentContainer) => {
        if (areContainersEquals(currentContainer, container)) {
            const newContentletsId = currentContainer.contentletsId.filter(
                (id) => id !== contentlet!.identifier
            );

            contentletsId = newContentletsId;

            return {
                ...currentContainer,
                contentletsId: newContentletsId,
                personaTag
            };
        }

        return {
            ...currentContainer,
            personaTag
        };
    });

    return {
        pageContainers: newPageContainers,
        contentletsId
    };
}

/**
 * Whether moving a contentlet next to a pivot in the container it already sits in changes the
 * container's order. It does not when the pivot is the moved contentlet itself, when the drop is
 * right after the contentlet above it or right before the one below it, or when the pivot is not
 * in the container, so there is nothing to place it next to.
 *
 * @param contentletsId the container's contentlets, in order, before the move
 * @param contentletId the contentlet being moved
 * @param pivotId the contentlet it is dropped next to
 * @param position which side of the pivot it is dropped on
 * @returns true when the move leaves a different order
 */
export function doesMoveChangeOrder({
    contentletsId,
    contentletId,
    pivotId,
    position
}: {
    contentletsId: string[];
    contentletId: string;
    pivotId: string | undefined;
    position: 'before' | 'after' | undefined;
}): boolean {
    const remaining = contentletsId.filter((id) => id !== contentletId);
    const pivotIndex = pivotId === undefined ? -1 : remaining.indexOf(pivotId);

    if (pivotIndex === -1) {
        return false;
    }

    const offset = position === 'before' ? pivotIndex : pivotIndex + 1;
    const moved = [...remaining.slice(0, offset), contentletId, ...remaining.slice(offset)];

    return moved.some((id, index) => id !== contentletsId[index]);
}

/**
 * Check if two containers are equals: the same container, by identifier, in the same place on
 * the page, by uuid. Takes a page container or a container payload on either side.
 *
 * @param {Pick<PageContainer, 'identifier' | 'uuid'>} currentContainer
 * @param {Pick<ContainerPayload, 'identifier' | 'uuid'>} containerToFind
 * @return {*}  {boolean}
 */
export function areContainersEquals(
    currentContainer: Pick<PageContainer, 'identifier' | 'uuid'>,
    containerToFind?: Pick<ContainerPayload, 'identifier' | 'uuid'>
): boolean {
    return (
        currentContainer.identifier === containerToFind?.identifier &&
        currentContainer.uuid === containerToFind?.uuid
    );
}

/**
 * Whether the selected contentlet is gone from the container it was selected in, once the page's
 * containers become `pageContainers`. False when no contentlet is selected.
 *
 * @param {SelectedContentlet | null} selected - The editor's selection.
 * @param {PageContainer[]} pageContainers - The page's containers after a change.
 * @return {boolean} True when the selection points at a contentlet that is no longer there.
 */
export function isSelectedContentletGone(
    selected: SelectedContentlet | null,
    pageContainers: PageContainer[]
): boolean {
    const payload = selected?.payload;

    if (!payload?.contentlet?.identifier) {
        return false;
    }

    const selectedContentletId = payload.contentlet.identifier;

    return !pageContainers.some((container) => {
        // For now, if is not the same container, we deactivate the active contentlet
        // This can be improved in the future to check if the contentlet was moved, but we need to implement optimistic updates in UVE first
        // Because moving contentlets change the container structure, and we need to have a rollback mechanism in case the update fails
        const isSameContainer = areContainersEquals(container, payload.container);

        return container.contentletsId?.includes(selectedContentletId) && isSameContainer;
    });
}

/**
 * Insert a contentlet in a container in a specific position
 *
 * @export
 * @param {ActionPayload} payload
 * @return {*}  {{
 *    pageContainers: PageContainer[];
 *   didInsert: boolean;
 *   errorCode?: CONTAINER_INSERT_ERROR;
 * }}
 */
function insertPositionedContentletInContainer(payload: ActionPayload): {
    pageContainers: PageContainer[];
    didInsert: boolean;
    errorCode?: CONTAINER_INSERT_ERROR;
} {
    let didInsert = false;
    let errorCode: CONTAINER_INSERT_ERROR | undefined;

    const { pageContainers, container, contentlet, personaTag, newContentletId, position } =
        payload;

    const containerIsOnPageResponse = pageContainers.find((pageContainer) =>
        areContainersEquals(pageContainer, container)
    );

    // We had a case where users are using the #parseContainer macro to hard code containers on their themes
    // This case was not taken into account when we moved to design templates, so the container is not getting indexed on the PageAPI until we add some content
    // That means, we have to trust the data we got from our SDK when we are adding a contentlet to a container and add the container to the pageContainers array if it's not there
    // https://github.com/dotCMS/core/issues/31790#issuecomment-2945998795
    if (!containerIsOnPageResponse) {
        pageContainers.push({
            ...container,
            contentletsId: [...(container.contentletsId ?? [])]
        });
    }

    const newPageContainers = pageContainers.map((pageContainer) => {
        if (areContainersEquals(pageContainer, container)) {
            // Check if content already exists (duplicate)
            if (pageContainer.contentletsId.includes(newContentletId!)) {
                errorCode = CONTAINER_INSERT_ERROR.DUPLICATE_CONTENT;
                return pageContainer;
            }

            // Validate container limit before adding
            const maxContentlets = container.maxContentlets;
            if (maxContentlets && pageContainer.contentletsId.length >= maxContentlets) {
                // Container is at or over its limit, don't add
                errorCode = CONTAINER_INSERT_ERROR.CONTAINER_LIMIT_REACHED;
                return pageContainer;
            }

            const pivotId = contentlet?.identifier;
            const index = pivotId === undefined ? -1 : pageContainer.contentletsId.indexOf(pivotId);

            if (index !== -1) {
                const offset = position === 'before' ? index : index + 1;
                pageContainer.contentletsId.splice(offset, 0, newContentletId!);

                didInsert = true;
            } else if (pivotId !== undefined && pivotId === newContentletId) {
                // A moved contentlet dropped next to itself: its place left with the move, so
                // there is nothing to place it next to, and it is not appended to the end (#38575).
                errorCode = CONTAINER_INSERT_ERROR.PIVOT_NOT_FOUND;
            } else {
                // The pivot is gone, as when someone removed it while new content was being
                // created: the contentlet still goes in, at the end.
                pageContainer.contentletsId.push(newContentletId!);
                didInsert = true;
            }
        }

        pageContainer.personaTag = personaTag;

        return pageContainer;
    });

    return {
        pageContainers: newPageContainers,
        didInsert,
        errorCode
    };
}

/**
 * Sanitizes a URL by removing query parameters and cleaning up multiple slashes
 * @param url The URL to sanitize
 * @returns The sanitized URL path
 */
export function sanitizeURL(url?: string): string {
    if (!url || url === '/') {
        return '/';
    }

    // Remove query params if present
    const path = url.split('?')[0];

    return path.replace(/\/+/g, '/'); // Convert multiple slashes to single slash
}

/**
 * Get the personalization for the contentlet
 *
 * @param {DotCMSViewAsPersona} persona
 * @return {*}
 */
export const getPersonalization = (persona?: DotCMSViewAsPersona) => {
    if (!persona || (!persona.contentType && !persona.keyTag)) {
        return `dot:default`;
    }

    return `dot:${persona.contentType}:${persona.keyTag}`;
};

/**
 * Constructs a full page URL by appending query parameters.
 *
 * This function takes a base URL and a set of parameters, optionally normalizing them,
 * and returns a complete URL with the query parameters appended. It ensures that any
 * undefined values are removed and that the 'url' parameter is not included in the query string.
 *
 * @export
 * @param {FullPageURLParams} { url, params, userFriendlyParams = false } - The parameters for constructing the URL.
 * @param {string} url - The base URL to which query parameters will be appended.
 * @param {DotPageAssetParams} params - The query parameters to append to the URL.
 * @param {boolean} [userFriendlyParams=false] - If true, the query parameters are normalized to be more readable and user-friendly. This may involve renaming keys or removing default values that are not necessary for end-users.
 * @return {string} The full URL with query parameters appended.
 */
export function getFullPageURL({
    url,
    params,
    userFriendlyParams = false
}: {
    url: string;
    params: DotPageAssetParams;
    userFriendlyParams?: boolean;
}): string {
    const searchParams = userFriendlyParams ? normalizeQueryParams(params) : { ...params };

    // Remove 'url' from query parameters if present
    if (searchParams['url']) {
        delete searchParams['url'];
    }

    if (searchParams['clientHost']) {
        delete searchParams['clientHost'];
    }

    // Filter out undefined values from query parameters
    Object.keys(searchParams).forEach(
        (key) => searchParams[key] === undefined && delete searchParams[key]
    );

    const path = cleanPageURL(url);
    const paramsAsString = new URLSearchParams({
        ...searchParams
    }).toString();

    return paramsAsString ? `${path}?${paramsAsString}` : path;
}

/**
 * Cleans and transforms query parameters for better readability and usability.
 *
 * This function processes the given query parameters by removing unnecessary values
 * (e.g., default identifiers) and renaming specific keys for a more user-friendly format.
 * Additional transformations can be applied as needed.
 *
 * @export
 * @param {Object} params - The raw query parameters to be processed.
 * @param {string} baseClientHost - The base client host to be used to compare with the clientHost query param.
 * @return {Object} A cleaned and formatted version of the query parameters.
 */
export function normalizeQueryParams(params: Params, baseClientHost?: string) {
    const queryParams = { ...params };

    if (queryParams[PERSONA_KEY] === DEFAULT_PERSONA.identifier) {
        delete queryParams[PERSONA_KEY];
    }

    if (queryParams[PERSONA_KEY]) {
        queryParams['personaId'] = params[PERSONA_KEY];
        delete queryParams[PERSONA_KEY];
    }

    if (
        baseClientHost &&
        new URL(baseClientHost).toString() === new URL(params['clientHost']).toString()
    ) {
        delete queryParams['clientHost'];
    }

    return queryParams;
}

/**
 * Check if the variant is the default one
 *
 * @export
 * @param {string} [variant]
 * @return {*}  {boolean}
 */
export function getIsDefaultVariant(variant?: string): boolean {
    return !variant || variant === DEFAULT_VARIANT_ID;
}

/**
 * Check if the param is a forward or page
 *
 * @export
 * @param {DotCMSVanityUrl} vanityUrl
 * @return {*}
 */
export function isForwardOrPage(vanityUrl?: DotCMSVanityUrl): boolean {
    if (!vanityUrl) {
        return true;
    }

    const pageAPIPropsExist = 'permanentRedirect' in vanityUrl && 'temporaryRedirect' in vanityUrl;

    if (pageAPIPropsExist) {
        return !vanityUrl?.permanentRedirect && !vanityUrl?.temporaryRedirect;
    }

    return vanityUrl?.action === 200 || vanityUrl?.response === 200; // GraphQL API returns 200 for forward
}

/**
 * Create the url to add a page to favorites
 *
 * @private
 * @param {{
 *         languageId: number;
 *         pageURI: string;
 *         deviceInode?: string;
 *         siteId?: string;
 *     }} params
 * @return {*}  {string}
 * @memberof EditEmaStore
 */
export function createFavoritePagesURL(params: {
    languageId: number;
    pageURI: string;
    siteId: string;
}): string {
    const { languageId, pageURI, siteId } = params;

    return (
        `/${pageURI}?` +
        (siteId ? `host_id=${siteId}` : '') +
        `&language_id=${languageId}`
    ).replace(/\/\//g, '/');
}

/**
 *
 * @description Create a full URL with the clientHost
 * @export
 * @param {DotPageApiParams} params
 * @return {*}  {string}
 */
/**
 * @description Create a full URL with the clientHost
 * @export
 * @param {DotPageApiParams} params
 * @param {string} [siteId]
 * @return {*}  {string}
 */
export function createFullURL(params: DotPageApiParams, siteId?: string): string {
    // If we are going to delete properties from the params, we need to make a copy of it
    const paramsCopy: Partial<DotPageApiParams> = { ...params };

    if (siteId) {
        paramsCopy['host_id'] = siteId;
    }

    const clientHost = paramsCopy?.clientHost || window.location.origin;
    const url = paramsCopy?.url;

    // Clean the params that are not needed for the page
    delete paramsCopy?.clientHost;
    delete paramsCopy?.url;

    // A param set to `undefined` has been cleared (a removed filter, a reset
    // publish date). URLSearchParams would print it as "key=undefined".
    Object.keys(paramsCopy).forEach(
        (key) => paramsCopy[key] === undefined && delete paramsCopy[key]
    );

    const searchParams = new URLSearchParams(paramsCopy);

    const pureURL = new URL(`${url}?${searchParams.toString()}`, clientHost);

    return pureURL.toString();
}

/**
 * Checks if a page is locked by a different user (not the current user).
 *
 * @param {DotCMSPage} page - The page to check
 * @param {CurrentUser} currentUser - The current user
 * @return {boolean} True if page is locked by another user
 */
export function isPageLockedByOtherUser(
    page: DotCMSPage | null,
    currentUser: CurrentUser | null
): boolean {
    return !!page?.locked && page?.lockedBy !== currentUser?.userId;
}

/**
 * Checks if the page is locked.
 *
 * With feature flag enabled: Returns true if page is locked by ANY user
 * With feature flag disabled: Returns true if page is locked by ANOTHER user
 *
 * @param {DotCMSPage} page - The page to check
 * @param {CurrentUser} currentUser - The current user
 * @return {boolean} True if page is considered locked based on feature flag
 */
export function computeIsPageLocked(
    page: DotCMSPage | null,
    currentUser: CurrentUser | null
): boolean {
    // This is the legacy behavior, only show "locked" button if it is locked by another user
    const isLocked = isPageLockedByOtherUser(page, currentUser);
    return isLocked;
}

/**
 * Determines if the current user can edit the page.
 *
 * Editing is allowed when ALL of the following are true:
 * - User has edit permission on the page
 * - Page is not locked (or locked by current user with feature flag enabled)
 *
 * A running or scheduled experiment no longer blocks editing (#37308). The `experiment` argument
 * is kept so callers and tests can show it is ignored.
 *
 * @param {DotCMSPage} page - The page to check
 * @param {CurrentUser} currentUser - The current user
 * @param {DotExperiment} [experiment] - Optional experiment data
 * @param {boolean} [isFeatureFlagEnabled=false] - Whether the lock toggle feature is enabled
 * @return {boolean} True if user can edit the page
 */
export function computeCanEditPage(
    page: DotCMSPage,
    currentUser: CurrentUser,
    experiment?: DotExperiment,
    isFeatureFlagEnabled = false
): boolean {
    const hasEditPermission = !!page?.canEdit;

    if (!hasEditPermission) {
        return false;
    }

    if (isFeatureFlagEnabled) {
        // Always can access to Draft mode (edit) if feature flag is enabled
        return true;
    }

    // Legacy behavior: user can access to Draft mode (edit) if page is not locked by another user
    const isLocked = computeIsPageLocked(page, currentUser);
    // If the page is locked, the user cannot access to Draft mode (edit)
    return !isLocked;
}

/**
 * Map the containerStructure to a DotContainerMap
 *
 * @private
 * @param {DotCMSPageAssetContainers} containers
 * @return {*}  {DotContainerMap}
 */
export function mapContainerStructureToDotContainerMap(
    containers: DotCMSPageAssetContainers
): DotContainerMap {
    return Object.keys(containers).reduce((acc, id) => {
        acc[id] = containers[id].container as unknown as DotContainerMap[string];

        return acc;
    }, {} as DotContainerMap);
}

/**
 * Returns a global "set-like" record of all unique `contentTypeVar` values found in the given
 * page asset containers object.
 *
 * - Scans only `containerStructures[*].contentTypeVar`
 * - Skips missing/empty values
 * - Does not normalize
 */
export function getContentTypeVarRecord(
    containers: DotCMSPageAssetContainers | null | undefined
): Record<string, true> {
    const out: Record<string, true> = {};

    if (!containers) {
        return out;
    }

    for (const key in containers) {
        const containerEntry = containers[key];
        const structures = containerEntry?.containerStructures;

        if (!Array.isArray(structures) || structures.length === 0) {
            continue;
        }

        for (let i = 0; i < structures.length; i++) {
            const contentTypeVar = structures[i]?.contentTypeVar;
            if (typeof contentTypeVar === 'string' && contentTypeVar.length > 0) {
                out[contentTypeVar] = true;
            }
        }
    }

    return out;
}

/**
 * Map the containerStructure to an array
 *
 * @private
 * @param {DotCMSPageAssetContainers} containers
 */
export const mapContainerStructureToArrayOfContainers = (containers: DotCMSPageAssetContainers) => {
    return Object.keys(containers).reduce(
        (
            acc: {
                identifier: string;
                uuid: string;
                contentletsId: string[];
            }[],
            container
        ) => {
            const contentlets = containers[container].contentlets; // Get all contentlets from the container

            const contentletsKeys = Object.keys(contentlets); // This is the keys of uuids of the container

            contentletsKeys.forEach((key) => {
                acc.push({
                    identifier:
                        containers[container].container.path ??
                        containers[container].container.identifier,
                    uuid: key.replace('uuid-', ''),
                    contentletsId: contentlets[key].map((contentlet) => contentlet.identifier)
                });
            });

            return acc;
        },
        []
    );
};

/**
 * Resolve the host that scanner/SEO requests should target.
 *
 * Order: explicit `clientHost` (headless), then the page's own site hostname
 * (traditional pages), falling back to the admin origin.
 *
 * @export
 * @param {DotPageApiParams} params       page API params (may carry `clientHost` for headless)
 * @param {string} [pageHostname]         site hostname from the page asset
 *                                        (e.g. "siteb.example.com" or "https://siteb.example.com")
 * @return {*}  {string}
 */
export const getRequestHostName = (params: DotPageApiParams, pageHostname?: string) => {
    if (params?.clientHost) {
        return params.clientHost;
    }

    if (pageHostname) {
        try {
            return new URL(pageHostname).origin;
        } catch {
            // Hostname can be provided without scheme (e.g. "siteb.example.com").
            // Drop anything after the host (path/trailing slash) so the result stays
            // a clean origin — it is later concatenated with the page path.
            // Protocol is assumed from the admin origin; an HTTP-only content site
            // reached from an HTTPS admin would still be requested over HTTPS.
            const host = pageHostname.split('/')[0];

            return `${window.location.protocol}//${host}`;
        }
    }

    return window.location.origin;
};

/**
 *  Get the error payload
 * @param errorCode
 * @returns {{code: number; pageInfo: CommonErrorsInfo | null}}
 */
export const getErrorPayload = (errorCode: number) =>
    errorCode
        ? {
              code: errorCode,
              pageInfo: COMMON_ERRORS[errorCode?.toString() as keyof typeof COMMON_ERRORS] ?? null
          }
        : null;

/**
 * Compare two URL paths
 *
 * @param {string} urlPath
 * @param {string} urlPath2
 * @return {*}  {boolean}
 */
export const compareUrlPaths = (urlPath: string, urlPath2: string): boolean => {
    // Host doesn't matter here, we just need the pathname
    const { pathname: pathname1 } = new URL(urlPath, window.origin);
    const { pathname: pathname2 } = new URL(urlPath2, window.origin);

    return pathname1 === pathname2;
};

/**
 * Get the data from the drag dataset
 *
 * @param {DragDataset} dataset
 * @return {*}
 */
export const getDragItemData = ({ type, item }: DOMStringMap) => {
    try {
        const data = JSON.parse(item!) as DragDatasetItem;
        const { contentType, contentlet, container, move } = data;

        if (type === 'content-type') {
            return {
                baseType: contentType!.baseType,
                contentType: contentType!.variable,
                draggedPayload: {
                    item: {
                        variable: contentType!.variable,
                        name: contentType!.name
                    },
                    type,
                    move
                } as ContentTypeDragPayload
            };
        }

        return {
            baseType: contentlet!.baseType as string,
            contentType: contentlet!.contentType,
            draggedPayload: {
                item: {
                    contentlet,
                    container
                },
                type,
                move
            } as ContentletDragPayload
        };
    } catch {
        // It can fail if the data.item is not a valid JSON
        // In that case, we are draging an invalid element from the window
        return null;
    }
};

/**
 * Adds missing query parameters `pagePath` and `hostId` to the given URL if they are not already present.
 *
 * @param {Object} params - The parameters object.
 * @param {string} params.url - The URL to which the parameters will be added.
 * @param {string} params.pagePath - The page path to be added as a query parameter if missing.
 * @param {string} params.hostId - The host ID to be added as a query parameter if missing.
 * @returns {string} - The updated URL with the missing parameters added.
 */
export const createReorderMenuURL = ({
    startLevel,
    depth,
    pagePath,
    hostId
}: {
    startLevel: number;
    depth: number;
    pagePath: string;
    hostId: string;
}) => {
    const urlObject = new URL(REORDER_MENU_BASE_URL, window.location.origin);

    const params = urlObject.searchParams;

    if (!params.has('startLevel')) {
        params.set('startLevel', startLevel.toString());
    }

    if (!params.has('depth')) {
        params.set('depth', depth.toString());
    }

    if (!params.has('pagePath')) {
        params.set('pagePath', pagePath);
    }

    if (!params.has('hostId')) {
        params.set('hostId', hostId);
    }

    return urlObject.toString();
};

/** The page an editor request is opened from, as {@link withPageContext} reads it. */
export interface EditPageRequestContext {
    /** The experiment variant the page is on. */
    variantId: string;
    /** The page's site, if it has one. */
    siteId: string | undefined;
    /** The page's language, for content that names none. */
    languageId: number;
}

/** What {@link pageRequestContext} reads from the page editor's store. */
export interface EditPageContextSource {
    pageVariantId: () => string;
    pageAsset: () => { site?: { identifier?: string } | null } | null | undefined;
    pageLanguageId: () => number;
}

/**
 * The page an editor request is opened from, as the page editor's store holds it: its variant,
 * site and language. The one place every editor entry point reads it, for {@link withPageContext}.
 *
 * @param uveStore The page editor's store.
 * @returns The context a request is completed with.
 */
export function pageRequestContext(uveStore: EditPageContextSource): EditPageRequestContext {
    return {
        variantId: uveStore.pageVariantId(),
        siteId: uveStore.pageAsset()?.site?.identifier,
        languageId: uveStore.pageLanguageId()
    };
}

/**
 * Completes a request the page editor opens in the side panel with the page it is opened from: the
 * page editor as the portlet, the site, the page's language when the content names none, and the
 * experiment variant when the page is not on the default one (#38303, FR-022). The one rule every
 * editor entry point and SDK action shares.
 *
 * @param request The content to open: an inode to edit or a content type to create.
 * @param page The page it is opened from.
 * @returns The request, completed, without keys it leaves unset.
 */
export function withPageContext(
    request: DotEditContentRequest,
    page: EditPageRequestContext
): DotEditContentRequest {
    const completed: DotEditContentRequest = {
        ...request,
        languageId: request.languageId ?? page.languageId,
        siteId: page.siteId,
        portletId: 'edit-page',
        variantName:
            page.variantId && page.variantId !== DEFAULT_VARIANT_ID ? page.variantId : undefined
    };

    return Object.fromEntries(
        Object.entries(completed).filter(([, value]) => value !== undefined)
    ) as unknown as DotEditContentRequest;
}

/**
 * Builds the URL of the legacy content selector a container's "+" opens in the side panel: the
 * contents (or widgets) a container accepts, in a language, for an experiment variant (#38303).
 *
 * @param containerId The container the selection goes in.
 * @param acceptTypes The content types the container accepts, `WIDGET` for widgets, `*` for any.
 * @param languageId The language to list content in.
 * @param variantName The experiment variant the page is on.
 * @returns The selector's same-origin URL.
 */
export function createAddContentletUrl(
    containerId: string,
    acceptTypes: string,
    languageId: string,
    variantName: string
): string {
    const queryParams = new URLSearchParams({
        ng: 'true',
        container_id: containerId,
        add: acceptTypes,
        language_id: languageId,
        variantName
    });

    return `${CONTENTLET_SELECTOR_URL}?${queryParams.toString()}`;
}

/**
 * Builds the URL of the legacy screen that creates a page's translation into another language,
 * opened in the side panel when the page editor switches to a language the page lacks (#38303).
 *
 * @param page The page to translate; its working inode when it is a working version.
 * @param newLanguage The language to translate into.
 * @param variantName The experiment variant the page is on.
 * @param siteId The page's site, sent as `host_id` when there is one.
 * @returns The translate screen's same-origin URL.
 */
export function createTranslatePageUrl(
    page: DotCMSPage,
    newLanguage: number | string,
    variantName: string,
    siteId: string | undefined
): string {
    const { working, workingInode, inode } = page;
    const pageInode = working ? workingInode : inode;
    const queryParams = new URLSearchParams({
        p_p_id: 'content',
        p_p_action: '1',
        p_p_state: 'maximized',
        angularCurrentPortlet: 'edit-page',
        _content_sibbling: pageInode,
        _content_cmd: 'edit',
        p_p_mode: 'view',
        _content_sibblingStructure: pageInode,
        _content_struts_action: '/ext/contentlet/edit_contentlet',
        inode: '',
        lang: newLanguage.toString(),
        populateaccept: 'true',
        reuseLastLang: 'true',
        variantName
    });

    if (siteId) {
        queryParams.set('host_id', siteId);
    }

    return `${LAYOUT_URL}?${queryParams.toString()}`;
}

/**
 * Check if the clientHost is in the whitelist provided by the app
 *
 * @private
 * @param {string} clientHost
 * @param {*} [allowedDevURLs=[]]
 * @return {*}
 * @memberof DotEmaShellComponent
 */
export const checkClientHostAccess = (
    clientHost: string,
    allowedDevURLs: string[] = []
): boolean => {
    if (!clientHost || !Array.isArray(allowedDevURLs) || !allowedDevURLs.length) {
        return false;
    }

    // Most IDEs and terminals add a / at the end of the URL, so we need to sanitize it
    const sanitizedClientHost = new URL(clientHost).toString();
    const sanitizedAllowedDevURLs = allowedDevURLs.map((url) => new URL(url).toString());

    return sanitizedAllowedDevURLs.includes(sanitizedClientHost);
};

/**
 * Determines the target URL for navigation.
 *
 * If `urlContentMap` is present and contains a `URL_MAP_FOR_CONTENT`, it will be used.
 * Otherwise, it falls back to the URL extracted from the event.
 *
 * @param {string | undefined} url - The URL extracted from the event.
 * @param {DotCMSURLContentMap | undefined} urlContentMap - The page's URL map, when it has one.
 * @returns {string | undefined} - The final target URL for navigation, or undefined if none.
 */
export function getTargetUrl(
    url: string | undefined,
    urlContentMap: DotCMSURLContentMap | undefined
): string | undefined {
    // Return URL from content map or fallback to the provided URL
    return urlContentMap?.URL_MAP_FOR_CONTENT || url;
}

/**
 * Whether a URL is somewhere other than the current page.
 *
 * @param targetUrl The URL to go to. Anything but a non-empty string is nowhere: a saved
 * contentlet's `URL_MAP_FOR_CONTENT` is `null` for a type with no detail page.
 * @param currentUrl The current page's URL.
 * @returns True when `targetUrl` is a URL and a different one from `currentUrl`.
 */
export function shouldNavigate(targetUrl: unknown, currentUrl: string): boolean {
    // Only a non-empty URL other than the current one is somewhere to go. A saved contentlet's
    // `URL_MAP_FOR_CONTENT` is `null` for a type with no detail page (#38303).
    return (
        typeof targetUrl === 'string' && targetUrl !== '' && !compareUrlPaths(targetUrl, currentUrl)
    );
}

/**
 * The language parameter of sites built before `language_id`, still common in their language
 * switch links (`?com.dotmarketing.htmlpage.language=2`). The server reads it before
 * `language_id`.
 */
export const LEGACY_LANGUAGE_PARAM = 'com.dotmarketing.htmlpage.language';

/**
 * Turns the legacy language parameter into `language_id`, so the editor holds a single language.
 *
 * While the legacy parameter sat in the editor's params, every load rendered its language,
 * because the server reads it first: switching to another language reloaded the legacy one instead
 * (#38902, where declining the old "create a new language version" prompt asked again, forever).
 * The id of a system language wins over
 * a `language_id` in the same params, as on the server, since it is what the site's language link
 * asked for. Any other value is dropped and the `language_id` of the params, if any, stays: the
 * server ignores a legacy id that is not a language, but answers the same id as `language_id` with
 * an error.
 *
 * @param params the params a page load was asked for
 * @param languageIds the ids of the system languages; empty when they could not be read
 * @returns the same params without the legacy parameter, with its language as `language_id`
 */
export function normalizeLegacyLanguageParam<T extends Record<string, unknown>>(
    params: T,
    languageIds: number[]
): T {
    if (!(LEGACY_LANGUAGE_PARAM in params)) {
        return params;
    }

    const { [LEGACY_LANGUAGE_PARAM]: legacyLanguage, ...rest } = params;
    // Read as the server reads it (`Long.parseLong`): `02` and `+2` are language 2.
    const raw = String(legacyLanguage ?? '').trim();
    const languageId = Number(raw);
    const isLanguage =
        /^\+?\d+$/.test(raw) &&
        Number.isSafeInteger(languageId) &&
        languageId > 0 &&
        languageIds.includes(languageId);

    return isLanguage
        ? ({ ...rest, language_id: String(languageId) } as unknown as T)
        : (rest as T);
}

/**
 * The page to load after the legacy editor saved a page in a new language. The language comes from
 * the `htmlPageReferer` the editor reports; the URL is added only when that page is not the one on
 * screen. A URL-mapped page is compared by its URL map, since its referer is the detail page.
 *
 * @param {string} htmlPageReferer - The page URL the legacy editor reports, relative or absolute.
 * @param {string} options.origin - Where a relative referer resolves from.
 * @param {DotCMSURLContentMap | undefined} options.urlContentMap - The URL map of the page on screen, if any.
 * @param {string} options.currentUrl - The URL of the page on screen.
 * @returns The params for `pageLoad`: the language, plus the URL when the page moved. The language
 * is `undefined` when the referer carries none, which the legacy editor never sends.
 */
export function getLanguageChangePageParams(
    htmlPageReferer: string,
    {
        origin,
        urlContentMap,
        currentUrl
    }: { origin: string; urlContentMap: DotCMSURLContentMap | undefined; currentUrl: string }
): { url?: string; language_id?: string } {
    const url = new URL(htmlPageReferer, origin); // Add base for relative URLs
    const targetUrl = getTargetUrl(url.pathname, urlContentMap);
    const language_id = url.searchParams.get(LEGACY_LANGUAGE_PARAM) ?? undefined;

    if (shouldNavigate(targetUrl, currentUrl)) {
        return { url: targetUrl, language_id };
    }

    return { language_id };
}

/**
 * Get the page URI from the contentlet
 *
 * If the URL_MAP_FOR_CONTENT is present, it will be used as the page URI.
 *
 * @param {DotCMSContentlet} { urlContentMap, pageURI, url}
 * @return {*}  {string}
 */
export const getPageURI = ({ urlContentMap, pageURI, url }: DotCMSContentlet): string => {
    const contentMapUrl = urlContentMap?.URL_MAP_FOR_CONTENT;
    const pageURIUrl = pageURI ?? url;
    const newUrl = contentMapUrl ?? pageURIUrl;

    return sanitizeURL(newUrl);
};

export const getOrientation = (device: DotDevice): Orientation => {
    return Number(device?.cssHeight) > Number(device?.cssWidth)
        ? Orientation.PORTRAIT
        : Orientation.LANDSCAPE;
};

/**
 * Measure the canvas viewport's content area (excluding its CSS padding and
 * the row's left/right gutter elements). The result is what fits the iframe
 * in responsive mode: the on-screen budget the user's iframe is clamped to.
 *
 * Returns null when the element is detached or measures zero in either axis,
 * so callers can early-return before pushing a degenerate size to the store.
 */
export const measureCanvasAvailableSize = (
    el: HTMLElement
): { width: number; height: number } | null => {
    const styles = getComputedStyle(el);
    const padX = parseFloat(styles.paddingLeft) + parseFloat(styles.paddingRight);
    const padY = parseFloat(styles.paddingTop) + parseFloat(styles.paddingBottom);

    const width = el.clientWidth - padX;
    const height = el.clientHeight - padY;

    return width > 0 && height > 0 ? { width, height } : null;
};

/**
 * Cleans and normalizes a page URL by:
 * 1. Removing leading slashes while preserving trailing slash if present
 * 2. Converting multiple consecutive slashes at end into single slashes
 *
 * @param {string} url - The URL to clean
 * @returns {string} The cleaned URL with normalized slashes
 */
export const cleanPageURL = (url: string) => {
    return url
        .replace(/^\/*(.*?)(\/+)?$/, '$1$2') // Capture content and optional trailing slash
        .replace(/\/+/g, '/'); // Clean up any remaining multiple slashes
};

/**
 * Converts a Date object to an ISO 8601 string in UTC, preserving the local time
 * but expressing it in UTC timezone.
 * @param {Date} date - Reference Date object
 * @param {boolean} [includeMilliseconds=false] - If true, includes milliseconds
 * @returns {string} String in ISO 8601 format with the date in UTC
 */
export const convertLocalTimeToUTC = (date: Date, includeMilliseconds = false) => {
    // Normalize to a Date (handles date-like objects from other realms, e.g. in tests)
    let normalizedDate: Date;
    if (date instanceof Date) {
        normalizedDate = date;
    } else if (date != null && typeof (date as { getTime?: () => number }).getTime === 'function') {
        const time = (date as { getTime: () => number }).getTime();
        normalizedDate = Number.isFinite(time) ? new Date(time) : new Date();
    } else {
        throw new Error('Parameter must be a Date object');
    }
    if (Number.isNaN(normalizedDate.getTime())) {
        normalizedDate = new Date();
    }

    // Extract local time from the date
    const hours = normalizedDate.getHours();
    const minutes = normalizedDate.getMinutes();
    const seconds = normalizedDate.getSeconds();
    const milliseconds = normalizedDate.getMilliseconds();

    // Create new UTC date with the same local date and time
    const utcDate = new Date(
        Date.UTC(
            normalizedDate.getFullYear(),
            normalizedDate.getMonth(),
            normalizedDate.getDate(),
            hours,
            minutes,
            seconds,
            includeMilliseconds ? milliseconds : 0
        )
    );

    // Return in ISO 8601 format
    const isoString = utcDate.toISOString();

    // Optionally remove milliseconds
    return includeMilliseconds ? isoString : isoString.replace(/\.\d{3}Z$/, 'Z');
};

/**
 * Converts a Date object (representing a UTC time) to a Local Date object
 * where the Local time matches the UTC time of the input.
 * This is the inverse of convertLocalTimeToUTC.
 * @param {Date} date - Reference Date object (treated as UTC)
 * @returns {Date} Date object where Local time matches input's UTC time
 */
export const convertUTCToLocalTime = (date: Date) => {
    if (!(date instanceof Date)) {
        throw new Error('Parameter must be a Date object');
    }

    return new Date(
        date.getUTCFullYear(),
        date.getUTCMonth(),
        date.getUTCDate(),
        date.getUTCHours(),
        date.getUTCMinutes(),
        date.getUTCSeconds(),
        date.getUTCMilliseconds()
    );
};

export const removeUndefinedValues = (params: DotPageAssetParams) => {
    return Object.fromEntries(Object.entries(params).filter(([_, value]) => value !== undefined));
};

/**
 * Convert the client params to the page params
 *
 * @param {*} params
 * @return {*}
 */
export const convertClientParamsToPageParams = (params?: Params | null) => {
    if (!params) {
        return null;
    }

    const { personaId, languageId, ...rest } = params;
    const pageParams: Params = {
        ...rest,
        [PERSONA_KEY]: personaId,
        language_id: languageId
    };

    return removeUndefinedValues(pageParams as DotPageAssetParams);
};

/**
 * Checks if a URL targets the same pathname as the current page (any hash or query change).
 *
 * These navigations should be handled by the browser/client naturally and should not
 * trigger a full page reload in the editor.
 *
 * @param {string} incomingUrl - The URL to check (e.g., '#section', '/page?tab=2', '/other-page')
 * @param {string} currentUrl - The current page URL for comparison
 * @returns {boolean} True when resolved `URL.pathname` values are equal
 *
 * @example
 * isSamePageNavigation('#faq', '/home') // true - same path, hash change
 * isSamePageNavigation('/home?tab=2', '/home') // true - same path, query change
 * isSamePageNavigation('/home#section', '/home?tab=1') // true - same path, hash and/or query differ
 * isSamePageNavigation('/other-page', '/home') // false - different path
 */
export const isSamePageNavigation = (incomingUrl: string, currentUrl: string): boolean => {
    if (!incomingUrl || !currentUrl) return false;

    const current = new URL(currentUrl, window.origin);
    // Resolve incomingUrl relative to the current page URL so bare hashes like
    // '#section' become '<current-path>#section' instead of resolving to the origin root.
    const target = new URL(incomingUrl, current.href);

    return target.pathname === current.pathname;
};

/**
 * Tells whether a link's hostname points at the site of the page being edited.
 *
 * Pages often link to their own site with an absolute URL
 * (`https://www.site.com/news?year=2025`), and the admin usually runs on a
 * different host than the site. Those links must load inside the editor like
 * relative ones, so the site's hostname and aliases count as internal, as
 * well as the admin host itself.
 *
 * @param {string} hostname - Hostname of the clicked link
 * @param {Pick<DotCMSSite, 'hostname' | 'aliases'> | undefined} site - Site of the edited page
 * @param {string} adminHostname - Hostname the admin runs on
 * @returns {boolean} `true` when the link belongs to the edited site
 */
export function isPageSiteHost(
    hostname: string,
    site: Pick<DotCMSSite, 'hostname' | 'aliases'> | undefined,
    adminHostname: string
): boolean {
    // Aliases are stored one per line, but commas are accepted too.
    const aliases = (site?.aliases ?? '').split(/[\s,]+/);
    const siteHosts = [adminHostname, site?.hostname, ...aliases];

    return siteHosts.some((host) => !!host && host.toLowerCase() === hostname.toLowerCase());
}

/**
 * Returns the query params of the current page that the editor does not own,
 * such as a filter a page link added.
 *
 * `pageLoad` merges new params over the current ones, so these would otherwise
 * survive every later link navigation. Setting them to `undefined` clears
 * them: `undefined` values are left out of both the Page API request and the
 * admin URL. Editor params (language, persona, mode, variant, device…) are not
 * returned, so they still follow the editor.
 *
 * @param {DotPageAssetParams | null} pageParams - Params of the current page
 * @returns {string[]} The keys of the page-owned params
 */
export function getPageOwnedParamKeys(pageParams: DotPageAssetParams | null): string[] {
    const editorKeys = new Set<string>([
        ...Object.values(DotPageAssetKeys),
        EXPERIMENT_RETURN_PARAM,
        'device',
        'orientation',
        'seo'
    ]);

    return Object.keys(pageParams ?? {}).filter((key) => !editorKeys.has(key));
}

/**
 * Scrolls a traditional page's iframe to the element a URL fragment points at.
 *
 * Traditional pages render through `srcdoc`, whose base URL is the admin's, so a
 * browser-handled `#section` link resolves to the admin URL and loads the admin
 * inside the canvas instead of scrolling. Callers cancel the click and scroll
 * here instead. The target follows the HTML rules: the element with that id,
 * else the first element with that name, and the top of the page for `#` or
 * `#top`. An unknown fragment does nothing, as in a browser.
 *
 * Scrolls the iframe's own window rather than calling `scrollIntoView`, which
 * would also scroll the editor's canvas around the iframe.
 *
 * @param {Window | null} win - The iframe's window
 * @param {string} hash - The fragment, with or without the leading `#`
 */
export function scrollIframeToFragment(win: Window | null, hash: string): void {
    if (!win) {
        return;
    }

    const fragment = hash.replace(/^#/, '');
    let id = fragment;

    try {
        id = decodeURIComponent(fragment);
    } catch {
        // A malformed escape is looked up as written.
    }

    const doc = win.document;
    const frame = win.frameElement as HTMLElement | null;
    // A page on the canvas shows whole, so the canvas scrolls instead
    const isOnCanvas =
        !!canvasOf(frame) && doc.documentElement.scrollHeight <= doc.documentElement.clientHeight;
    const target = id ? (doc.getElementById(id) ?? doc.getElementsByName(id)[0]) : undefined;

    if (target) {
        const { top } = target.getBoundingClientRect();

        if (isOnCanvas) {
            scrollCanvasTo(frame, top);

            return;
        }

        win.scrollTo({ top: top + (win.scrollY || 0), left: 0 });

        return;
    }

    if (!id || id.toLowerCase() === 'top') {
        if (isOnCanvas) {
            scrollCanvasTo(frame, 0);

            return;
        }

        win.scrollTo({ top: 0, left: 0 });
    }
}

/** dotCMS path prefixes that stream a binary asset instead of rendering a page. */
const ASSET_PATH_PREFIXES = ['/dA/', '/dotAsset/', '/contentAsset/'];

/**
 * Extensions that still resolve to an HTMLPage. Only `html`, the shipped
 * `VELOCITY_PAGE_EXTENSION` (`dotmarketing-config.properties:91`).
 *
 * Deliberately excludes two extensions that look like candidates. `htm` is an
 * ordinary file asset in dotCMS, never a page. `dot` is only the fallback
 * `Config.getStringProperty("VELOCITY_PAGE_EXTENSION", "dot")` reaches for when
 * the property is absent, which it never is in a standard install, and it is a
 * real upload type (the Word 97-2003 template), so listing it would send those
 * files to the Page API.
 *
 * `VELOCITY_PAGE_EXTENSION` is configurable and its value is not exposed to the
 * client, so a site that overrides it sees its page links open in a new tab.
 * That is the mild failure of the two, consistent with the bias documented on
 * `isAssetPath`.
 */
const PAGE_PATH_EXTENSIONS = new Set(['html']);

/**
 * Matches a plausible file extension: 1-8 alphanumerics containing at least one
 * letter. The letter requirement is what guards URL-map slugs such as
 * `/blog/release-v1.2` and `/news/2024.10`, whose all-digit trailing token must
 * not be mistaken for a file extension. Digit-initial extensions such as `7z`
 * and `3gp` are real and must still match.
 */
const FILE_EXTENSION_PATTERN = /^(?=.*[a-z])[a-z0-9]{1,8}$/;

/**
 * Checks whether a pathname targets a file asset rather than an HTMLPage.
 *
 * No extension (or the page extension) means a page; any other real extension
 * means a file. This is a client-side approximation: the backend resolves the
 * two by identifier lookup (`CMSUrlUtil#resolveResourceType`), not by
 * extension, so an authoritative answer would cost a round-trip per link click.
 *
 * Known limitation: a page whose last segment carries a dot followed by a short
 * alpha token is read as a file, so `/store/product.detail` opens in a new tab
 * instead of navigating. Reachable through author-controlled slugs, since the
 * page `url` is a plain text field (`HTMLPageAssetAPIImpl`).
 *
 * That direction is deliberate. Reading a page as a file opens it in a new tab,
 * which is visible and recoverable; reading a file as a page hands it to the
 * Page API and strands the editor on "Page not found", the defect this guards
 * against. So the extension test stays permissive rather than matching against
 * a known-extension allowlist, which would invert the bias and make every
 * uncommon file type fail the worse way.
 *
 * @param {string} pathname - The pathname to check (query and hash excluded)
 * @returns {boolean} True when the pathname points at a file asset
 *
 * @example
 * isAssetPath('/application/files/doc.pdf')  // true
 * isAssetPath('/dA/abc123/asset/doc.pdf')    // true
 * isAssetPath('/backups/archive.7z')         // true
 * isAssetPath('/about-us/index')             // false
 * isAssetPath('/about-us/index.html')        // false
 * isAssetPath('/blog/release-v1.2')          // false
 */
export const isAssetPath = (pathname: string): boolean => {
    if (!pathname) {
        return false;
    }

    if (ASSET_PATH_PREFIXES.some((prefix) => pathname.startsWith(prefix))) {
        return true;
    }

    const lastSegment = pathname.slice(pathname.lastIndexOf('/') + 1);
    const dotIndex = lastSegment.lastIndexOf('.');

    if (dotIndex === -1) {
        return false;
    }

    const extension = lastSegment.slice(dotIndex + 1).toLowerCase();

    return FILE_EXTENSION_PATTERN.test(extension) && !PAGE_PATH_EXTENSIONS.has(extension);
};
