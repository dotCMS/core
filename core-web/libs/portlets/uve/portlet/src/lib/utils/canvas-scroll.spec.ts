import { vi } from 'vitest';

import { canScroll, canvasOf, scrollCanvasTo } from './canvas-scroll';

describe('canvas scroll', () => {
    const setUp = (isCanvas: boolean) => {
        const canvas = document.createElement('div');
        const iframe = document.createElement('iframe');
        canvas.setAttribute('data-uve-canvas', `${isCanvas}`);
        canvas.scrollBy = vi.fn() as never;
        canvas.append(iframe);

        return { canvas, iframe };
    };

    it('should find the canvas only while the page lies on it', () => {
        const { canvas, iframe } = setUp(true);

        expect(canvasOf(iframe)).toBe(canvas);
        expect(canvasOf(setUp(false).iframe)).toBeNull();
        expect(canvasOf(null)).toBeNull();
    });

    it('should tell whether there is more to show each way', () => {
        const at = (scrollTop: number) =>
            ({ scrollTop, scrollHeight: 2000, clientHeight: 800 }) as HTMLElement;

        expect([canScroll(at(0), -1), canScroll(at(0), 1)]).toEqual([false, true]);
        expect([canScroll(at(1200), -1), canScroll(at(1200), 1)]).toEqual([true, false]);
    });

    it('should scroll to a place on the page at the zoom it is shown at', () => {
        const { canvas, iframe } = setUp(true);
        vi.spyOn(canvas, 'getBoundingClientRect').mockReturnValue({ top: 100 } as DOMRect);
        vi.spyOn(iframe, 'getBoundingClientRect').mockReturnValue({
            top: 140,
            height: 1000
        } as DOMRect);
        vi.spyOn(iframe, 'offsetHeight', 'get').mockReturnValue(2000);

        expect(scrollCanvasTo(iframe, 600, 'smooth')).toBe(true);
        // 40 to the frame, 300 down the page at half its size, less 40 of room above it
        expect(canvas.scrollBy).toHaveBeenCalledWith({ top: 300, left: 0, behavior: 'smooth' });
    });

    it('should leave a page that is not on a canvas to scroll itself', () => {
        const { canvas, iframe } = setUp(false);

        expect(scrollCanvasTo(iframe, 600)).toBe(false);
        expect(canvas.scrollBy).not.toHaveBeenCalled();
    });
});
