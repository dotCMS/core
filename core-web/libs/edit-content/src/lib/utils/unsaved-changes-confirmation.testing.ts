/**
 * Test helper. jsdom has no layout, so `offsetParent` is always `null`, and PrimeNG's dialog
 * treats every element as hidden when it picks the element to focus. This gives every attached
 * element its parent as `offsetParent`, so the dialog's real focus code runs as in a browser.
 *
 * Call it in `beforeAll` and call the function it returns in `afterAll`.
 *
 * @returns A function that restores jsdom's own `offsetParent`
 */
export function stubOffsetParentForFocus(): () => void {
    const original = Object.getOwnPropertyDescriptor(HTMLElement.prototype, 'offsetParent');

    Object.defineProperty(HTMLElement.prototype, 'offsetParent', {
        configurable: true,
        get(this: HTMLElement) {
            return this.isConnected ? this.parentElement : null;
        }
    });

    return () => {
        if (original) {
            Object.defineProperty(HTMLElement.prototype, 'offsetParent', original);
        }
    };
}
