import { signalMethod } from '@ngrx/signals';

import { Directive, inject } from '@angular/core';

import { Popover } from 'primeng/popover';

import { DOT_FILTER_FACADE } from './filter-facade.token';

/**
 * Hides the popover it sits on each time the surface's filter facade asks every filter overlay to
 * close (`DotFilterFacade.$closeOverlays`). It calls the popover's own `hide()`, so the
 * popover's `onHide` handlers run as when the user closes it.
 *
 * The facade is optional: a selector used outside a filter bar, or on a surface that never asks,
 * keeps its popover exactly as before. The value present when the popover is created reaches it
 * too, but the popover is not open then, so hiding it does nothing.
 */
@Directive({
    selector: 'p-popover[dotCloseOnFilterRequest]'
})
export class DotCloseOnFilterRequestDirective {
    readonly #popover = inject(Popover);

    /** Hides the popover on each request. Hiding one that is not open does nothing. */
    readonly #hide = signalMethod<unknown>(() => this.#popover.hide());

    constructor() {
        const request = inject(DOT_FILTER_FACADE, { optional: true })?.$closeOverlays;

        if (request) {
            this.#hide(request);
        }
    }
}
