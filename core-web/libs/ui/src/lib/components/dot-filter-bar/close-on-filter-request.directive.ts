import { Directive, effect, inject, untracked } from '@angular/core';

import { Popover } from 'primeng/popover';

import { DOT_FILTER_FACADE } from './filter-facade.token';

/**
 * Hides the popover it sits on each time the surface's filter facade asks every filter overlay to
 * close (`DotFilterFacade.$closeOverlays`). It calls the popover's own `hide()`, so the
 * popover's `onHide` handlers run as when the user closes it.
 *
 * The facade is optional: a selector used outside a filter bar, or on a surface that never asks,
 * keeps its popover exactly as before. The value present when the popover is created is not a
 * request; only a later change is.
 */
@Directive({
    selector: 'p-popover[dotCloseOnFilterRequest]'
})
export class DotCloseOnFilterRequestDirective {
    constructor() {
        const request = inject(DOT_FILTER_FACADE, { optional: true })?.$closeOverlays;

        if (!request) {
            return;
        }

        const popover = inject(Popover);
        let handled = untracked(request);

        effect(() => {
            const current = request();

            if (current === handled) {
                return;
            }

            handled = current;
            untracked(() => popover.hide());
        });
    }
}
