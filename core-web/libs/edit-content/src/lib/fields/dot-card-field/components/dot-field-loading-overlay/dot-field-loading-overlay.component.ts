import { Component, input } from '@angular/core';

/**
 * A field's "glass" loading state: a frosted layer with a short message over its content.
 *
 * The parent must be `position: relative` and make the content **under** the overlay `inert`,
 * never an ancestor of the overlay: an inert ancestor hides this message from assistive technology.
 * `z-1` on purpose: anything higher paints over the editor's sticky header (`z-10`) on scroll.
 */
@Component({
    selector: 'dot-field-loading-overlay',
    templateUrl: './dot-field-loading-overlay.component.html',
    host: {
        class: 'absolute inset-0 z-1 flex items-center justify-center rounded-[inherit] bg-white/40 backdrop-blur-[3px]',
        'data-testid': 'field-loading-overlay'
    }
})
export class DotFieldLoadingOverlayComponent {
    /** The translated message shown in the pill. */
    $message = input.required<string>({ alias: 'message' });
}
