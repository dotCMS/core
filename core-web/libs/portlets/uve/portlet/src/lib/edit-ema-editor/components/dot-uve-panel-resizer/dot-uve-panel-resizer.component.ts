import {
    Component,
    computed,
    DestroyRef,
    inject,
    input,
    model,
    output,
    signal
} from '@angular/core';

import { PanelWidth } from '../../../shared/consts';

/** Pixels a panel grows or shrinks with one press of an arrow key. */
const KEY_STEP = 16;

/** The part of the window one panel may take, so that the page always keeps some room. */
const MAX_WINDOW_SHARE = 0.35;

/**
 * The edge of a side panel, which the user drags to make the panel wider or narrower. It also
 * takes the arrow keys, Home and End, and a double click gives the panel its first width back.
 *
 * PrimeNG's Splitter does this too, but only in percentages, and these panels keep their width in
 * pixels when the window changes.
 */
@Component({
    selector: 'dot-uve-panel-resizer',
    template: '',
    host: {
        role: 'separator',
        tabindex: '0',
        class: "relative z-10 w-[9px] cursor-col-resize touch-none outline-none after:absolute after:inset-y-0 after:left-[3px] after:w-[3px] after:bg-primary after:opacity-0 after:transition-opacity after:content-[''] hover:after:opacity-100 focus-visible:after:opacity-100 data-[dragging=true]:after:opacity-100",
        'aria-orientation': 'vertical',
        '[attr.aria-valuenow]': 'width()',
        '[attr.aria-valuemin]': 'limits().MIN',
        '[attr.aria-valuemax]': 'limits().MAX',
        '[attr.data-dragging]': '$isDragging()',
        '(pointerdown)': 'startDrag($event)',
        '(pointermove)': 'drag($event)',
        '(pointerup)': 'endDrag()',
        '(pointercancel)': 'endDrag()',
        '(lostpointercapture)': 'endDrag()',
        '(dblclick)': 'commit(limits().DEFAULT)',
        '(keydown)': 'useKey($event)'
    }
})
export class DotUvePanelResizerComponent {
    /** The side of the editor its panel is on. */
    readonly side = input.required<'left' | 'right'>();
    readonly limits = input.required<PanelWidth>();
    readonly width = model.required<number>();

    /** The user is done with a change, so its width can be kept. */
    readonly widthCommitted = output<number>();
    readonly dragging = output<boolean>();

    protected readonly $isDragging = signal(false);

    /** Right makes a panel on the left wider, and one on the right narrower. */
    readonly #direction = computed(() => (this.side() === 'left' ? 1 : -1));

    #start: { x: number; width: number } | null = null;

    constructor() {
        // The editor may go away in the middle of a drag
        inject(DestroyRef).onDestroy(() => (this.#start = null));
    }

    protected startDrag(event: PointerEvent): void {
        if (event.button !== 0) {
            return;
        }

        // Selects no text, and the pointer stays with the edge over the page's frame
        event.preventDefault();
        (event.currentTarget as HTMLElement).setPointerCapture(event.pointerId);
        this.#start = { x: event.clientX, width: this.#within(this.width()) };
        this.#setDragging(true);
    }

    protected drag({ clientX }: PointerEvent): void {
        if (this.#start) {
            const moved = (clientX - this.#start.x) * this.#direction();

            this.width.set(this.#within(this.#start.width + moved));
        }
    }

    protected endDrag(): void {
        if (this.#start) {
            const isChanged = this.#within(this.#start.width) !== this.width();

            this.#start = null;
            this.#setDragging(false);

            if (isChanged) {
                this.widthCommitted.emit(this.width());
            }
        }
    }

    protected useKey(event: KeyboardEvent): void {
        const step = KEY_STEP * this.#direction();
        const widths: Record<string, number> = {
            ArrowLeft: this.width() - step,
            ArrowRight: this.width() + step,
            Home: this.limits().MIN,
            End: this.limits().MAX
        };
        const width = widths[event.key];

        if (width !== undefined) {
            event.preventDefault();
            this.commit(width);
        }
    }

    protected commit(width: number): void {
        this.width.set(this.#within(width));
        this.widthCommitted.emit(this.width());
    }

    #within(width: number): number {
        const { MIN, MAX } = this.limits();
        const max = Math.max(MIN, Math.min(MAX, window.innerWidth * MAX_WINDOW_SHARE));

        return Math.round(Math.min(max, Math.max(MIN, width)));
    }

    #setDragging(isDragging: boolean): void {
        this.$isDragging.set(isDragging);
        this.dragging.emit(isDragging);
    }
}
