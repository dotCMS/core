import { byTestId, Spectator } from '@openng/spectator/vitest';
import { expect, vi } from 'vitest';

/** The parts of a field's loading state; leave out the ones the field doesn't have. */
export interface FieldLoadingExpectation {
    busy: boolean;
    /** The element carrying `aria-busy`: `dot-card-field`'s `.field` by default, `null` for none. */
    busyOn?: Element | null;
    /** The skeleton fields' screen-reader status. */
    status?: boolean;
    /** The glass overlay. */
    overlay?: boolean;
    /** `data-testid` or CSS selector of each element made `inert` while loading. */
    inert?: string | string[];
    /** `data-testid` of the skeleton shown while loading. */
    skeleton?: string;
}

/**
 * Asserts a field is, or is not, loading: each part given is present while `busy` and absent
 * once ready.
 */
export function expectFieldLoading(
    spectator: Pick<Spectator<unknown>, 'query'>,
    expected: FieldLoadingExpectation
): void {
    const { busy, status, overlay, inert = [], skeleton } = expected;
    const busyOn = 'busyOn' in expected ? expected.busyOn : spectator.query('.field');
    const shown = (testId: string) => !!spectator.query(byTestId(testId));

    if (busyOn !== null) {
        expect(busyOn, 'the element carrying aria-busy renders').toBeTruthy();
        expect(busyOn?.getAttribute('aria-busy') ?? null).toBe(busy ? 'true' : null);
    }

    if (status) expect(shown('field-loading-status')).toBe(busy);
    if (overlay) expect(shown('field-loading-overlay')).toBe(busy);
    if (skeleton) expect(shown(skeleton)).toBe(busy);

    for (const target of [inert].flat()) {
        const element = spectator.query(byTestId(target)) ?? spectator.query(target);

        expect(element, `${target} renders`).toBeTruthy();
        expect(element?.hasAttribute('inert')).toBe(busy);
    }
}

/**
 * Replaces `requestAnimationFrame` with a queue the test runs by hand (`run`); call `restore()`
 * in an `afterEach` or a `finally`.
 */
export function mockAnimationFrames() {
    const pending = new Map<number, FrameRequestCallback>();
    let nextId = 1;

    const request = vi.spyOn(window, 'requestAnimationFrame').mockImplementation((callback) => {
        pending.set(nextId, callback);

        return nextId++;
    });
    const cancel = vi
        .spyOn(window, 'cancelAnimationFrame')
        .mockImplementation((id) => pending.delete(id));

    return {
        /** Runs the frames pending now, `count` times; frames they request wait for the next run. */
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

export type MockAnimationFrames = ReturnType<typeof mockAnimationFrames>;
