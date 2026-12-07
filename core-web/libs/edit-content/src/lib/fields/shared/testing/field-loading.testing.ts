import { byTestId, Spectator } from '@openng/spectator/vitest';
import { expect, vi } from 'vitest';

/**
 * What a field's loading state (#38884) is made of. Every part is checked both ways: present
 * while the field is busy, absent once it is ready. Leave a part out when the field has none.
 */
export interface FieldLoadingExpectation {
    /** Whether the field is loading: `dot-card-field`'s `.field` carries `aria-busy`. */
    busy: boolean;
    /** The field announces a loading message to screen readers (the skeleton fields). */
    status?: boolean;
    /** The field shows the glass overlay (the File, WYSIWYG and Block Editor fields). */
    overlay?: boolean;
    /** `data-testid` of the element made `inert` while the field loads. */
    inert?: string;
    /** `data-testid` of the skeleton shown while the field loads. */
    skeleton?: string;
}

/**
 * Asserts a field is, or is not, in its loading state.
 *
 * @param spectator The spectator of the field, or of a host rendering it
 * @param expected Whether it is busy, and which parts of the loading state it has
 */
export function expectFieldLoading(
    spectator: Pick<Spectator<unknown>, 'query'>,
    { busy, status, overlay, inert, skeleton }: FieldLoadingExpectation
): void {
    const field = spectator.query('.field');

    expect(field, 'the field renders inside dot-card-field').toBeTruthy();
    expect(field?.getAttribute('aria-busy') ?? null).toBe(busy ? 'true' : null);

    if (status) {
        expect(!!spectator.query(byTestId('field-loading-status'))).toBe(busy);
    }

    if (overlay) {
        expect(!!spectator.query(byTestId('field-loading-overlay'))).toBe(busy);
    }

    if (inert) {
        const element = spectator.query(byTestId(inert));

        expect(element, `[data-testid="${inert}"] renders`).toBeTruthy();
        expect(element?.hasAttribute('inert')).toBe(busy);
    }

    if (skeleton) {
        expect(!!spectator.query(byTestId(skeleton))).toBe(busy);
    }
}

/** Animation frames run by hand; see {@link mockAnimationFrames}. */
export interface MockAnimationFrames {
    /** Runs the frames pending now, `count` times; frames they request wait for the next run. */
    run(count?: number): void;
    /** Puts back the real `requestAnimationFrame` and `cancelAnimationFrame`. */
    restore(): void;
}

/**
 * Replaces `requestAnimationFrame` with a queue the test runs by hand, and
 * `cancelAnimationFrame` with one that drops the frame from it. Call `restore()` in an
 * `afterEach`, or in a `finally`, so a failing test can't leak the spies.
 *
 * @returns The controls of the queue
 */
export function mockAnimationFrames(): MockAnimationFrames {
    const pending = new Map<number, FrameRequestCallback>();
    let nextId = 1;

    const request = vi.spyOn(window, 'requestAnimationFrame').mockImplementation((callback) => {
        const id = nextId++;
        pending.set(id, callback);

        return id;
    });
    const cancel = vi.spyOn(window, 'cancelAnimationFrame').mockImplementation((id) => {
        pending.delete(id);
    });

    return {
        run(count = 1) {
            for (let frame = 0; frame < count; frame++) {
                const callbacks = [...pending.values()];
                pending.clear();
                callbacks.forEach((callback) => callback(performance.now()));
            }
        },
        restore() {
            request.mockRestore();
            cancel.mockRestore();
        }
    };
}
