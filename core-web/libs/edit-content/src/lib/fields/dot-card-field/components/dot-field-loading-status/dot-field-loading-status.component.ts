import { Component, input } from '@angular/core';

/**
 * Tells assistive technology that a field is still loading its data (#38884).
 *
 * Used by the fields whose loading state is a skeleton: the skeleton is the visual cue, and it
 * says nothing to a screen reader, so this announces the message instead. It renders nothing
 * visible. `dot-card-field` renders it from its `loadingMessage` input; fields don't use it
 * directly.
 *
 * The host is `display: contents` and the message is absolutely positioned (`sr-only`), so it
 * adds no item, and no gap, to the `.field` flex column it sits in.
 */
@Component({
    selector: 'dot-field-loading-status',
    templateUrl: './dot-field-loading-status.component.html',
    host: { class: 'contents' }
})
export class DotFieldLoadingStatusComponent {
    /** The message to announce, already translated, e.g. "Loading related content…". */
    $message = input.required<string>({ alias: 'message' });
}
