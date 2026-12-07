import {
    FIELD_INTERACTION_EVENT,
    FIELD_USER_EVENTS,
    FieldInteractionDetail
} from '../models/dot-edit-content-form.interface';

/**
 * Forwards the events a person makes in a document the edit-content form can't see (an iframe
 * custom field, TinyMCE's editing area) to `host`, the field's own element, as a bubbling
 * {@link FIELD_INTERACTION_EVENT}. The form then counts them as interactions inside that field.
 *
 * Listens in the capture phase, so the forwarded event fires before any listener inside the
 * document hands the change to the field's form control: the field is marked edited first.
 *
 * @param source The document whose events to forward
 * @param host The field's element, where the forwarded events are dispatched
 * @returns A function that removes the listeners
 */
export function forwardFieldInteractions(source: Document, host: HTMLElement): () => void {
    const forward = (event: Event): void => {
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
