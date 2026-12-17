import { TestBed } from '@angular/core/testing';

import {
    FIELD_AUTHOR_EVENT_FILTER,
    forwardFieldInteractions,
    isAuthorEvent
} from './field-interaction.util';

import {
    FIELD_INTERACTION_EVENT,
    FieldInteractionDetail
} from '../models/dot-edit-content-form.interface';

/**
 * #38858 review: the legacy iframe bridge (`field-interceptors.js`) dispatches synthetic `input`
 * and `change` events after Angular writes a value into an iframe custom field. They are no edit
 * by the author, so they must not mark the field edited.
 *
 * jsdom can't make a trusted event (every `dispatchEvent` is untrusted and `isTrusted` can't be
 * redefined), so the trust check is a filter: {@link isAuthorEvent} is tested on its own, and
 * forwarding is tested with a filter that accepts the event.
 */
describe('forwardFieldInteractions', () => {
    let source: Document;
    let host: HTMLElement;
    let forwarded: FieldInteractionDetail[];
    let stop: () => void;

    beforeEach(() => {
        source = document.implementation.createHTMLDocument('field');
        host = document.createElement('div');
        forwarded = [];
        host.addEventListener(FIELD_INTERACTION_EVENT, (event) => {
            if (event instanceof CustomEvent) {
                forwarded.push(event.detail);
            }
        });
    });

    afterEach(() => stop?.());

    it('should not forward an untrusted input, as the legacy bridge dispatches one', () => {
        stop = forwardFieldInteractions(source, host);

        source.body.dispatchEvent(new Event('input', { bubbles: true }));
        source.body.dispatchEvent(new Event('change', { bubbles: true }));

        expect(forwarded).toEqual([]);
    });

    it('should forward an event the filter accepts, with its key', () => {
        stop = forwardFieldInteractions(source, host, () => true);

        source.body.dispatchEvent(new Event('input', { bubbles: true }));
        source.body.dispatchEvent(new KeyboardEvent('keydown', { key: 'a', bubbles: true }));

        expect(forwarded).toEqual([{ type: 'input' }, { type: 'keydown', key: 'a' }]);
    });

    it('should ask the filter about each event', () => {
        const filter = vi.fn((event: Event) => event.type === 'keydown');
        stop = forwardFieldInteractions(source, host, filter);

        source.body.dispatchEvent(new Event('input', { bubbles: true }));
        source.body.dispatchEvent(new KeyboardEvent('keydown', { key: 'a', bubbles: true }));

        expect(filter).toHaveBeenCalledTimes(2);
        expect(forwarded).toEqual([{ type: 'keydown', key: 'a' }]);
    });

    it('should stop forwarding once the returned function runs', () => {
        forwardFieldInteractions(source, host, () => true)();

        source.body.dispatchEvent(new Event('input', { bubbles: true }));

        expect(forwarded).toEqual([]);
    });
});

describe('isAuthorEvent', () => {
    it('should accept a trusted event, one the browser made for the author', () => {
        expect(isAuthorEvent({ isTrusted: true })).toBe(true);
    });

    it('should reject an untrusted event, one a script dispatched', () => {
        expect(isAuthorEvent(new Event('input'))).toBe(false);
    });
});

describe('FIELD_AUTHOR_EVENT_FILTER', () => {
    it('should default to the trust check', () => {
        expect(TestBed.inject(FIELD_AUTHOR_EVENT_FILTER)).toBe(isAuthorEvent);
    });
});
