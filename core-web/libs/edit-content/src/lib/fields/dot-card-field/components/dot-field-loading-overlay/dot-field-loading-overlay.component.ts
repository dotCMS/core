import { Component, input } from '@angular/core';

/**
 * The "glass" loading state of a field (#38884): a frosted layer with a short message, laid over
 * content the field can already render (its stored value, or its normal empty state). The author
 * can tell something is there without being able to read or use it until the field is ready.
 *
 * Contract for the parent:
 * - it must be `position: relative` and carry the border radius (the overlay uses
 *   `rounded-[inherit]`);
 * - it makes the content **under** the overlay `inert`, never an ancestor of the overlay, since an
 *   inert ancestor would hide this message from assistive technology;
 * - it removes the overlay once the field is ready, and nothing else changes.
 *
 * `z-1` on purpose: anything higher paints over the editor's sticky header (`z-10`) on scroll.
 */
@Component({
    selector: 'dot-field-loading-overlay',
    templateUrl: './dot-field-loading-overlay.component.html',
    host: {
        class: 'absolute inset-0 z-1 flex cursor-progress items-center justify-center rounded-[inherit] bg-white/40 backdrop-blur-[3px]',
        'data-testid': 'field-loading-overlay'
    }
})
export class DotFieldLoadingOverlayComponent {
    /** The message shown in the pill, already translated, e.g. "Loading editor…". */
    $message = input.required<string>({ alias: 'message' });
}
