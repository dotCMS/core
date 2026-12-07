import { Component, input } from '@angular/core';

/**
 * Tells assistive technology that a field is still loading its data (#38884).
 *
 * Used by the fields whose loading state is a skeleton: the skeleton is the visual cue, and it
 * says nothing to a screen reader, so this announces the message instead. It renders nothing
 * visible. Put it inside `dot-card-field-content`: `dot-card-field` only projects the label, the
 * content and the footer.
 */
@Component({
    selector: 'dot-field-loading-status',
    templateUrl: './dot-field-loading-status.component.html'
})
export class DotFieldLoadingStatusComponent {
    /** The message to announce, already translated, e.g. "Loading related content…". */
    $message = input.required<string>({ alias: 'message' });
}
