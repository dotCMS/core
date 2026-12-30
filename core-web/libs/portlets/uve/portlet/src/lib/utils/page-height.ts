/**
 * How much of the extra room given to a page its content may take up before the page counts as sized
 * by the screen: a section that is as tall as the window grows with the frame, without end.
 */
const SCREEN_SIZED_RATIO = 0.3;

/** Pixels a height may differ by and still be the same, for rounding. */
const TOLERANCE = 1;

/** The height of the content, which unlike `scrollHeight` of the page can be less than the frame. */
const contentHeight = ({ documentElement, body }: Document) =>
    Math.ceil(Math.max(documentElement.getBoundingClientRect().height, body?.scrollHeight ?? 0));

const isScreenSized = (contentGrowth: number, frameGrowth: number) =>
    contentGrowth > frameGrowth * SCREEN_SIZED_RATIO;

/**
 * Measures how tall a page is, for a page the editor can read. It gives the frame another height for
 * a moment, which the browser never paints, because content sized by the screen only shows itself
 * when the frame changes.
 *
 * @param iframe the frame of the page
 * @param screenHeight the height of the frame when it only shows a screen of the page
 * @returns the height that shows the whole page, or 0 when the page is not taller than a screen or
 * is sized by it, so that only scrolling shows the rest
 */
export function measurePageHeight(iframe: HTMLIFrameElement, screenHeight: number): number {
    const doc = iframe.contentDocument;

    if (!doc?.body || screenHeight <= 0) {
        return 0;
    }

    const own = iframe.style.height;
    const contentAt = (height: number) => {
        iframe.style.height = `${height}px`;

        return contentHeight(doc);
    };

    try {
        const height = contentAt(screenHeight);

        if (height <= screenHeight + TOLERANCE) {
            return 0;
        }

        return isScreenSized(contentAt(height) - height, height - screenHeight) ? 0 : height;
    } finally {
        iframe.style.height = own;
    }
}

/**
 * Works out how tall a page is when the editor cannot read it, because another application renders
 * it. Such a page only says where its containers are and how far it scrolled. So the height starts
 * at the end of the last container, and grows when the page still scrolls, as with a footer after it.
 */
export class RemotePageHeight {
    #frame = 0;
    #bottom = 0;
    /** What comes after the last container. */
    #rest = 0;
    #screenSizedReads = 0;

    /**
     * @param bottom where the last container ends, from the top of the page
     * @param frame the height of the frame when the page said so
     * @returns the height that shows the whole page as far as it is known, or 0 when the page is
     * sized by the screen
     */
    read(bottom: number, frame: number): number {
        const grown = frame - this.#frame;

        if (this.#frame && grown > TOLERANCE && this.#screenSizedReads < 2) {
            // Twice, because images that load late also make a page grow, but only once
            this.#screenSizedReads = isScreenSized(bottom - this.#bottom, grown)
                ? this.#screenSizedReads + 1
                : 0;
        }

        this.#frame = frame;
        this.#bottom = bottom;

        return this.#height();
    }

    /** The page scrolled inside its frame, so it is at least that much taller. */
    scrolled(scrollY: number, frame: number): number {
        this.#rest = Math.max(this.#rest, frame + scrollY - this.#bottom);

        return this.#height();
    }

    #height(): number {
        return this.#screenSizedReads < 2 ? Math.ceil(this.#bottom + this.#rest) : 0;
    }
}
