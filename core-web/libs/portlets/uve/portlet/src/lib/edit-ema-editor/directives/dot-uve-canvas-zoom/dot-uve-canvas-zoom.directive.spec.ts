import { createDirectiveFactory, SpectatorDirective } from '@openng/spectator/vitest';
import { vi } from 'vitest';

import { computed, signal } from '@angular/core';

import { DotUveCanvasZoomDirective } from './dot-uve-canvas-zoom.directive';

import { UVEStore } from '../../../store/dot-uve.store';

describe('DotUveCanvasZoomDirective', () => {
    let spectator: SpectatorDirective<DotUveCanvasZoomDirective>;

    const percent = signal(100);
    const store = {
        $viewIsCanvas: signal(true),
        $viewZoomPercent: percent,
        $viewZoomFactor: computed(() => percent() / 100),
        viewZoomSetLevel: vi.fn((zoom: number) => percent.set(zoom)),
        layoutSelect: vi.fn()
    };

    const createDirective = createDirectiveFactory({
        directive: DotUveCanvasZoomDirective,
        template: `<div [dotUveCanvasZoom]="page"><div><p #page></p></div></div>`,
        providers: [{ provide: UVEStore, useValue: store }]
    });

    const wheel = (init: WheelEventInit) => {
        const event = new WheelEvent('wheel', { bubbles: true, cancelable: true, ...init });
        spectator.element.dispatchEvent(event);
        spectator.detectChanges();

        return event;
    };
    const pointer = (type: string, clientX: number, clientY: number, target = spectator.element) =>
        target.dispatchEvent(new MouseEvent(type, { clientX, clientY, bubbles: true }));

    beforeEach(() => {
        vi.clearAllMocks();
        percent.set(100);
        store.$viewIsCanvas.set(true);
        spectator = createDirective();
        vi.spyOn(spectator.element, 'clientWidth', 'get').mockReturnValue(1000);
        spectator.element.scrollTo = vi.fn() as never;
        spectator.element.scrollBy = vi.fn() as never;
    });

    it.each([{ ctrlKey: true }, { metaKey: true }])('should zoom with the wheel and %s', (key) => {
        expect(wheel({ deltaY: -10, ...key }).defaultPrevented).toBe(true);
        expect(percent()).toBe(111);

        wheel({ deltaY: 10, ...key });
        expect(percent()).toBe(100);
    });

    it('should leave the wheel alone without a key, and away from the canvas', () => {
        expect(wheel({ deltaY: -10 }).defaultPrevented).toBe(false);

        store.$viewIsCanvas.set(false);
        expect(wheel({ deltaY: -10, ctrlKey: true }).defaultPrevented).toBe(false);
        expect(store.viewZoomSetLevel).not.toHaveBeenCalled();
    });

    it('should still zoom by one at a zoom so small that a step rounds away', () => {
        percent.set(8);
        wheel({ deltaY: 1, ctrlKey: true });

        expect(percent()).toBe(7);
    });

    it('should keep the place under the pointer when it zooms', () => {
        const page = spectator.query('p') as HTMLElement;
        vi.spyOn(page, 'getBoundingClientRect').mockReturnValue({ left: 100, top: 50 } as DOMRect);

        wheel({ deltaY: -10, ctrlKey: true, clientX: 300, clientY: 250 });

        // 200px into the page, which is now 11% larger
        const [by] = vi.mocked(spectator.element.scrollBy).mock.lastCall as unknown as [
            ScrollToOptions
        ];
        expect(by.left).toBeCloseTo(22);
        expect(by.top).toBeCloseTo(22);
    });

    it('should move the page by dragging the background, without a change of selection', () => {
        spectator.element.scrollTop = 300;
        pointer('pointerdown', 10, 200);
        pointer('pointermove', 10, 150);
        pointer('pointerup', 10, 150);

        expect(spectator.element.scrollTo).toHaveBeenLastCalledWith(
            expect.objectContaining({ top: 350 })
        );
        expect(store.layoutSelect).not.toHaveBeenCalled();
    });

    it('should select nothing on a click on the background, but not on the page', () => {
        const page = spectator.query('p') as HTMLElement;
        pointer('pointerdown', 10, 10, page);
        pointer('pointerup', 10, 10, page);
        expect(store.layoutSelect).not.toHaveBeenCalled();

        pointer('pointerdown', 10, 10);
        pointer('pointerup', 10, 10);
        expect(store.layoutSelect).toHaveBeenCalledWith(null);
    });
});
