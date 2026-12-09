import { Component, input } from '@angular/core';

/**
 * Announces to assistive technology that a skeleton-loading field is still loading; renders
 * nothing visible. `display: contents` keeps it out of the `.field` flex column's gaps.
 */
@Component({
    selector: 'dot-field-loading-status',
    templateUrl: './dot-field-loading-status.component.html',
    host: { class: 'contents' }
})
export class DotFieldLoadingStatusComponent {
    /** The translated message to announce. */
    $message = input.required<string>({ alias: 'message' });
}
