import { afterEach, beforeEach, describe, expect, it, Mock, vi } from 'vitest';

import { UVEEventSubscription } from '@dotcms/types';
import { __DOTCMS_UVE_EVENT__ } from '@dotcms/types/internal';

import { areGesturesEnabled, onContentletClicked, onContentletGesture } from './events';

const PAGE = `
    <div data-dot-object="container" data-dot-identifier="container-1" data-dot-uuid="1">
        <div data-dot-object="contentlet" data-dot-inode="inode-1" data-dot-identifier="id-1">
            <p id="text">Text</p>
            <a id="link" href="/other">Link</a>
            <h2 id="inline" data-mode="minimal">Title</h2>
            <h2 id="typing" data-mode="minimal" contenteditable="true">Title</h2>
            <div id="block" data-block-editor-content="{}">Story</div>
            <input id="input" />
        </div>
    </div>
    <p id="outside">Outside</p>`;

const element = (id: string) => document.getElementById(id) as HTMLElement;

/** Fires an event and tells whether the page may still act on it. */
const fire = (id: string, event: Event) => element(id).dispatchEvent(event);

const mouse = (type: string, init: MouseEventInit = {}) =>
    new MouseEvent(type, { bubbles: true, cancelable: true, clientX: 10, clientY: 20, ...init });

const key = (name: string) =>
    new KeyboardEvent('keydown', { key: name, bubbles: true, cancelable: true });

const say = (name: string) => window.dispatchEvent(new MessageEvent('message', { data: { name } }));

describe('with an editor that does not ask for gestures', () => {
    let callback: Mock;
    let subscriptions: UVEEventSubscription[];

    beforeEach(async () => {
        // A page that was just loaded
        vi.resetModules();
        const events = await import('./events');
        document.body.innerHTML = PAGE;
        callback = vi.fn();
        subscriptions = [events.onContentletGesture(callback), events.onContentletClicked(vi.fn())];
        fire('text', mouse('click', { detail: 1 }));
    });

    afterEach(() => {
        subscriptions.forEach((subscription) => subscription.unsubscribe());
        document.body.innerHTML = '';
    });

    it.each([
        ['a double-click', () => fire('text', mouse('dblclick'))],
        ['a right-click', () => fire('text', mouse('contextmenu', { button: 2 }))],
        ['the menu key', () => fire('outside', mouse('contextmenu', { button: 0 }))],
        ['the Delete key', () => fire('outside', key('Delete'))],
        ['fast clicks on a link', () => fire('link', mouse('click', { detail: 2 }))]
    ])('should leave %s to the page', (_, act) => {
        expect(act()).toBe(true);
        expect(callback).not.toHaveBeenCalled();
    });
});

describe('gestures on a contentlet', () => {
    let callback: Mock;
    let subscription: UVEEventSubscription;

    beforeEach(() => {
        document.body.innerHTML = PAGE;
        callback = vi.fn();
        subscription = onContentletGesture(callback);
        say(__DOTCMS_UVE_EVENT__.UVE_ENABLE_GESTURES);
    });

    it('should be known to be on once the editor asks for them', () => {
        expect(areGesturesEnabled()).toBe(true);
    });

    afterEach(() => {
        subscription.unsubscribe();
        document.body.innerHTML = '';
    });

    describe('double-click', () => {
        it('should ask to edit the contentlet, with its place in its container', () => {
            fire('text', mouse('dblclick'));

            expect(callback).toHaveBeenCalledTimes(1);
            expect(callback.mock.calls[0][0]).toMatchObject({
                type: 'edit',
                point: { x: 10, y: 20 },
                isInlineField: false,
                contentlet: {
                    payload: {
                        contentlet: { inode: 'inode-1', identifier: 'id-1' },
                        container: { identifier: 'container-1', uuid: '1' }
                    }
                }
            });
        });

        it('should tell a field that is edited in place', () => {
            fire('inline', mouse('dblclick'));

            expect(callback.mock.calls[0][0]).toMatchObject({ type: 'edit', isInlineField: true });
        });

        it.each(['typing', 'input', 'block', 'outside'])('should ask nothing on %s', (id) => {
            fire(id, mouse('dblclick'));

            expect(callback).not.toHaveBeenCalled();
        });
    });

    describe('right-click', () => {
        it('should ask for the menu instead of the one of the browser', () => {
            expect(fire('text', mouse('contextmenu', { button: 2 }))).toBe(false);
            expect(callback.mock.calls[0][0]).toMatchObject({
                type: 'menu',
                point: { x: 10, y: 20 },
                contentlet: { payload: { contentlet: { inode: 'inode-1' } } }
            });
        });

        it.each(['typing', 'input', 'outside'])('should leave the browser menu on %s', (id) => {
            expect(fire(id, mouse('contextmenu', { button: 2 }))).toBe(true);
            expect(callback).not.toHaveBeenCalled();
        });
    });

    describe('keys', () => {
        it.each([
            ['the menu key', () => mouse('contextmenu', { button: 0 }), 'menu'],
            ['Delete', () => key('Delete'), 'remove'],
            ['Backspace', () => key('Backspace'), 'remove']
        ])('should report %s once a contentlet is selected', (_, event, type) => {
            fire('outside', event());
            expect(callback).not.toHaveBeenCalled();

            fire('text', mouse('click'));
            fire('outside', event());
            expect(callback).toHaveBeenCalledExactlyOnceWith({ type });
        });

        it('should keep keys to the text being typed', () => {
            fire('text', mouse('click'));
            fire('input', key('Backspace'));

            expect(callback).not.toHaveBeenCalled();
        });

        it('should keep keys to the text being typed in a web component', () => {
            const field = document.createElement('input');
            element('outside').attachShadow({ mode: 'open' }).append(field);

            fire('text', mouse('click'));
            field.dispatchEvent(
                new KeyboardEvent('keydown', { key: 'Backspace', bubbles: true, composed: true })
            );

            expect(callback).not.toHaveBeenCalled();
        });

        it('should report none after the editor cleared the selection', () => {
            fire('text', mouse('click'));
            say(__DOTCMS_UVE_EVENT__.UVE_SELECTION_CLEARED);
            fire('outside', key('Delete'));

            expect(callback).not.toHaveBeenCalled();
        });
    });

    it('should report nothing once unsubscribed', () => {
        subscription.unsubscribe();
        fire('text', mouse('dblclick'));

        expect(callback).not.toHaveBeenCalled();
    });
});

describe('clicks on a contentlet, with gestures', () => {
    let subscription: UVEEventSubscription;

    beforeEach(() => {
        const gestures = onContentletGesture(vi.fn());
        say(__DOTCMS_UVE_EVENT__.UVE_ENABLE_GESTURES);
        gestures.unsubscribe();
        document.body.innerHTML = PAGE;
        subscription = onContentletClicked(vi.fn());
        fire('text', mouse('click', { detail: 1 }));
    });

    afterEach(() => subscription.unsubscribe());

    it('should follow a link of the selected contentlet', () => {
        expect(fire('link', mouse('click', { detail: 1 }))).toBe(true);
    });

    it('should not follow it with the second click of a double-click', () => {
        expect(fire('link', mouse('click', { detail: 2 }))).toBe(false);
    });

    it('should leave fast clicks on the rest of the contentlet to the page', () => {
        expect(fire('text', mouse('click', { detail: 2 }))).toBe(true);
    });
});
