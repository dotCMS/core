/** Marks the element that scrolls the page while it lies on the canvas. */
export const CANVAS_ATTRIBUTE = 'data-uve-canvas';

/** Room left above what the canvas scrolls to, for the column headers of a row. */
const SCROLL_ROOM = 40;

/** The element that scrolls a page on the canvas, or `null` when the page scrolls in its frame. */
export function canvasOf(iframe: Element | null | undefined): HTMLElement | null {
    return iframe?.closest<HTMLElement>(`[${CANVAS_ATTRIBUTE}="true"]`) ?? null;
}

/** Whether the element has more to show up (a negative direction) or down. */
export function canScroll(
    { scrollTop, scrollHeight, clientHeight }: HTMLElement,
    direction: number
): boolean {
    return direction < 0 ? scrollTop > 0 : scrollTop + clientHeight < scrollHeight - 1;
}

/**
 * Scrolls the canvas to a place on the page.
 *
 * @param iframe the frame of the page
 * @param top the place, in pixels of the page from the top of its frame
 * @param behavior how it moves there
 * @returns whether the page is on a canvas
 */
export function scrollCanvasTo(
    iframe: HTMLElement | null | undefined,
    top: number,
    behavior: ScrollBehavior = 'auto'
): boolean {
    const canvas = canvasOf(iframe);

    if (!iframe || !canvas) {
        return false;
    }

    const frame = iframe.getBoundingClientRect();
    const scale = iframe.offsetHeight ? frame.height / iframe.offsetHeight : 1;

    canvas.scrollBy({
        top: frame.top - canvas.getBoundingClientRect().top + top * scale - SCROLL_ROOM,
        left: 0,
        behavior
    });

    return true;
}
