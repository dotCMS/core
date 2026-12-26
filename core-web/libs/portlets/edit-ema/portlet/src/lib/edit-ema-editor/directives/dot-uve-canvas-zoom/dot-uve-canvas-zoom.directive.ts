import { afterRenderEffect, Directive, ElementRef, inject, input } from '@angular/core';

import { UVEStore, UVEStoreInstance } from '../../../store/dot-uve.store';

/** How much one pixel of the wheel zooms, and the most pixels one event counts for. */
const WHEEL_SPEED = 0.01;
const WHEEL_MAX = 30;

/** Pixels the pointer moves before a press on the background counts as a drag. */
const PAN_THRESHOLD = 4;

interface Point {
    clientX: number;
    clientY: number;
}

/**
 * Lets the user move around the canvas: zoom with a pinch, or with the wheel and Ctrl or Command,
 * and move the page by dragging the background. The place under the pointer stays under it while the
 * page is zoomed, and the middle of the view does when the zoom is picked from the toolbar.
 */
@Directive({
    selector: '[dotUveCanvasZoom]',
    exportAs: 'dotUveCanvasZoom',
    host: {
        '(wheel)': 'onWheel($event)',
        '(pointerdown)': 'onPointerDown($event)',
        '(pointermove)': 'onPointerMove($event)',
        '(pointerup)': 'onPointerUp()',
        '(pointercancel)': 'stop()',
        '(scroll)': 'rememberPage()'
    }
})
export class DotUveCanvasZoomDirective {
    readonly #store = inject(UVEStore) as UVEStoreInstance;
    readonly #element = inject<ElementRef<HTMLElement>>(ElementRef).nativeElement;

    /** The page on the canvas. */
    readonly $page = input.required<HTMLElement>({ alias: 'dotUveCanvasZoom' });

    /** Where the page was before the zoom changed. */
    #before: { rect: DOMRect; zoom: number } | null = null;
    #anchor: Point | null = null;
    #pan: (Point & { left: number; top: number; moved: boolean }) | null = null;

    constructor() {
        afterRenderEffect(() => {
            const zoom = this.#store.$viewZoomFactor();
            const { rect: old, zoom: oldZoom } = this.#before ?? {};

            if (this.#store.$viewIsCanvas() && old && oldZoom && oldZoom !== zoom) {
                const view = this.#element.getBoundingClientRect();
                const { clientX, clientY } = this.#anchor ?? {
                    clientX: view.left + view.width / 2,
                    clientY: view.top + view.height / 2
                };
                const now = this.$page().getBoundingClientRect();
                const ratio = zoom / oldZoom;

                this.#element.scrollBy({
                    left: now.left + (clientX - old.left) * ratio - clientX,
                    top: now.top + (clientY - old.top) * ratio - clientY,
                    behavior: 'instant'
                });
            }

            this.#anchor = null;
            this.rememberPage();
        });
    }

    /**
     * Zooms with a wheel event. The page also passes its own here, as they do not leave its frame.
     *
     * @param event the wheel event
     * @param at where the pointer is in the window of the editor
     */
    onWheel(event: WheelEvent, at: Point = event): void {
        if (!this.#store.$viewIsCanvas() || !(event.ctrlKey || event.metaKey)) {
            return;
        }

        event.preventDefault();

        const delta = Math.max(-WHEEL_MAX, Math.min(WHEEL_MAX, event.deltaY));
        const current = this.#store.$viewZoomPercent();
        const next = Math.round(current * Math.exp(-delta * WHEEL_SPEED));

        this.rememberPage();
        this.#anchor = at;
        // A small zoom rounds to itself, so it moves by one at least
        this.#store.viewZoomSetLevel(next === current ? current - Math.sign(delta) : next);
    }

    protected onPointerDown(event: PointerEvent): void {
        const { target, button, clientX, clientY, pointerId } = event;
        const isBackground =
            target === this.#element || (target as HTMLElement).parentElement === this.#element;
        const isScrollbar = event.offsetX > this.#element.clientWidth && target === this.#element;

        if (!this.#store.$viewIsCanvas() || button || !isBackground || isScrollbar) {
            return;
        }

        const { scrollLeft: left, scrollTop: top } = this.#element;

        this.#element.setPointerCapture?.(pointerId);
        this.#pan = { clientX, clientY, left, top, moved: false };
    }

    protected onPointerMove({ clientX, clientY }: PointerEvent): void {
        const pan = this.#pan;

        if (!pan) {
            return;
        }

        const x = clientX - pan.clientX;
        const y = clientY - pan.clientY;

        pan.moved ||= Math.hypot(x, y) >= PAN_THRESHOLD;

        if (pan.moved) {
            this.#element.scrollTo({ left: pan.left - x, top: pan.top - y, behavior: 'instant' });
        }
    }

    /** A click on the background, without dragging it, selects nothing. */
    protected onPointerUp(): void {
        if (this.#pan && !this.#pan.moved) {
            this.#store.layoutSelect(null);
        }

        this.stop();
    }

    protected stop(): void {
        this.#pan = null;
    }

    protected rememberPage(): void {
        this.#before = {
            rect: this.$page().getBoundingClientRect(),
            zoom: this.#store.$viewZoomFactor()
        };
    }
}
