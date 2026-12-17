import { type Page } from '@playwright/test';

/** The path of the WebSocket the server pushes run completions on. */
const EVENTS_PATH = '/api/ws/v1/system/events';

/** What the init script puts on `window` for the test to reach. */
interface EventsControl {
    muted: boolean;
    sockets: WebSocket[];
}

declare global {
    interface Window {
        __driveEvents?: EventsControl;
    }
}

/**
 * Lets a test make the page miss the server's pushed events, the way a reload or a dropped
 * connection does, without touching the server.
 *
 * Playwright 1.36 cannot route WebSockets, so the page's own `WebSocket` is wrapped by an init
 * script: while muted, messages on the events socket reach nobody, and `drop` closes it so the
 * page reconnects. Every load starts unmuted, so a reload brings the events back on its own.
 */
export class EventsConnection {
    readonly #page: Page;

    constructor(page: Page) {
        this.#page = page;
    }

    /** Wraps the page's WebSocket. Must run before the page loads. */
    async install() {
        await this.#page.addInitScript((eventsPath: string) => {
            const control: EventsControl = { muted: false, sockets: [] };
            const Native = window.WebSocket;

            class Controlled extends Native {
                constructor(url: string | URL, protocols?: string | string[]) {
                    super(url, protocols);

                    if (!String(url).includes(eventsPath)) {
                        return;
                    }

                    control.sockets.push(this);

                    // The page listens through `onmessage`; hold its handler and call it only
                    // while the connection is not muted.
                    let handler: ((event: MessageEvent) => void) | null = null;
                    Object.defineProperty(this, 'onmessage', {
                        get: () => handler,
                        set: (next: ((event: MessageEvent) => void) | null) => {
                            handler = next;
                        }
                    });
                    this.addEventListener('message', (event) => {
                        if (!control.muted) {
                            handler?.call(this, event);
                        }
                    });
                }
            }

            window.__driveEvents = control;
            window.WebSocket = Controlled as typeof WebSocket;
        }, EVENTS_PATH);
    }

    /** From now until the next load, or `unmute`, no pushed event reaches the page. */
    async mute() {
        await this.#page.evaluate(() => {
            const control = window.__driveEvents;

            if (!control) {
                throw new Error('the events connection is not installed');
            }

            control.muted = true;
        });
    }

    /**
     * Lets events through again and closes the connection, so the page sees a drop and
     * reconnects, as it would after a network blip.
     */
    async unmuteAndDrop() {
        await this.#page.evaluate(() => {
            const control = window.__driveEvents;

            if (!control) {
                throw new Error('the events connection is not installed');
            }

            control.muted = false;
            // 4000: an application close code, which the page treats as a drop and reconnects
            // from. Only 1001 ("going away") would stop it.
            control.sockets
                .filter((socket) => socket.readyState === WebSocket.OPEN)
                .forEach((socket) => socket.close(4000));
        });
    }
}
