import { InjectionToken } from '@angular/core';

import {
    FIELD_INTERACTION_EVENT,
    FIELD_USER_EVENTS,
    FieldInteractionDetail
} from '../models/dot-edit-content-form.interface';

/** Decides whether an event in a field's document was made by the author. */
export type AuthorEventFilter = (event: Event) => boolean;

/**
 * Whether the browser made the event for something a person did. A script's `dispatchEvent` makes
 * an untrusted one: the legacy iframe bridge (`field-interceptors.js`) dispatches `input` and
 * `change` after Angular writes a value into the field, which is no edit by the author. TinyMCE's
 * own `input` events go through its editor emitter, not the DOM, and always follow a trusted
 * keydown, paste or drop, so typing in it still counts.
 *
 * @param event The event, or anything carrying its trust flag
 * @returns `true` for a trusted event
 */
export function isAuthorEvent(event: Pick<Event, 'isTrusted'>): boolean {
    return event.isTrusted;
}

/**
 * The filter the fields forward their interactions through: {@link isAuthorEvent} unless a test
 * provides another, since a test can't make a trusted event.
 */
export const FIELD_AUTHOR_EVENT_FILTER = new InjectionToken<AuthorEventFilter>(
    'FIELD_AUTHOR_EVENT_FILTER',
    { providedIn: 'root', factory: () => isAuthorEvent }
);

/**
 * Forwards the events a person makes in a document the edit-content form can't see (an iframe
 * custom field, TinyMCE's editing area) to `host`, the field's own element, as a bubbling
 * {@link FIELD_INTERACTION_EVENT}. The form then counts them as interactions inside that field.
 *
 * Listens in the capture phase, so the forwarded event fires before any listener inside the
 * document hands the change to the field's form control: the field is marked edited first.
 * Events a script dispatched are skipped (see {@link isAuthorEvent}), so a value the editor writes
 * into the field doesn't mark it edited.
 *
 * @param source The document whose events to forward
 * @param host The field's element, where the forwarded events are dispatched
 * @param isFromAuthor Which events to forward; the trust check by default
 * @returns A function that removes the listeners
 */
export function forwardFieldInteractions(
    source: Document,
    host: HTMLElement,
    isFromAuthor: AuthorEventFilter = isAuthorEvent
): () => void {
    const forward = (event: Event): void => {
        if (!isFromAuthor(event)) {
            return;
        }

        // Read `key` structurally: an event from an iframe comes from another realm, so
        // `instanceof KeyboardEvent` would be false for it.
        const key = 'key' in event && typeof event.key === 'string' ? event.key : undefined;
        const detail: FieldInteractionDetail =
            key !== undefined ? { type: event.type, key } : { type: event.type };

        host.dispatchEvent(
            new CustomEvent<FieldInteractionDetail>(FIELD_INTERACTION_EVENT, {
                bubbles: true,
                detail
            })
        );
    };
    const options: AddEventListenerOptions = { capture: true };

    FIELD_USER_EVENTS.forEach((type) => source.addEventListener(type, forward, options));

    return () =>
        FIELD_USER_EVENTS.forEach((type) => source.removeEventListener(type, forward, options));
}
