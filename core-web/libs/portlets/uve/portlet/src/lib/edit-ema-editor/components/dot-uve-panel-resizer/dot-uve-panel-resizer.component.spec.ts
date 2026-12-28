import { SpectatorHost, createHostFactory } from '@openng/spectator/vitest';
import { vi } from 'vitest';

import { DotUvePanelResizerComponent } from './dot-uve-panel-resizer.component';

const LIMITS = { MIN: 200, DEFAULT: 280, MAX: 480 };

describe('DotUvePanelResizerComponent', () => {
    let spectator: SpectatorHost<DotUvePanelResizerComponent>;
    const committed = vi.fn();
    const originalWidth = window.innerWidth;

    const createHost = createHostFactory(DotUvePanelResizerComponent);

    const create = (side: 'left' | 'right', width = 300) => {
        spectator = createHost(
            `<dot-uve-panel-resizer [side]="side" [limits]="limits" [width]="width" (widthCommitted)="committed($event)" />`,
            { hostProps: { side, width, limits: LIMITS, committed } }
        );
        edge().setPointerCapture = vi.fn();
    };
    const edge = () => spectator.element as HTMLElement;
    const pointer = (type: string, clientX: number, button = 0) => {
        edge().dispatchEvent(new MouseEvent(type, { clientX, button, cancelable: true }));
        spectator.detectChanges();
    };

    beforeEach(() => {
        committed.mockClear();
        window.innerWidth = 2000;
    });
    afterEach(() => (window.innerWidth = originalWidth));

    it.each([
        ['left', 350],
        ['right', 250]
    ] as const)(
        'should follow the pointer on the %s side, and keep the width once',
        (side, end) => {
            create(side);

            pointer('pointerdown', 500);
            pointer('pointermove', 520);
            pointer('pointermove', 550);
            expect(spectator.component.width()).toBe(end);
            expect(committed).not.toHaveBeenCalled();

            pointer('pointerup', 550);
            pointer('lostpointercapture', 550);
            pointer('pointermove', 900);
            expect(spectator.component.width()).toBe(end);
            expect(committed.mock.calls).toEqual([[end]]);
        }
    );

    it('should stay within its limits, and leave room for the page on a small window', () => {
        create('left');
        pointer('pointerdown', 500);
        pointer('pointermove', 0);
        expect(spectator.component.width()).toBe(200);
        pointer('pointermove', 1500);
        expect(spectator.component.width()).toBe(480);

        window.innerWidth = 1000;
        pointer('pointermove', 1501);
        expect(spectator.component.width()).toBe(350);
    });

    it('should not start with another button, nor keep a width after a click', () => {
        create('left');
        pointer('pointerdown', 500, 2);
        pointer('pointermove', 550);
        expect(spectator.component.width()).toBe(300);

        pointer('pointerdown', 500);
        pointer('pointerup', 500);
        expect(committed).not.toHaveBeenCalled();
    });

    it('should go back to the first width with a double click', () => {
        create('right');
        edge().dispatchEvent(new MouseEvent('dblclick'));

        expect(committed).toHaveBeenCalledWith(280);
    });

    it.each([
        ['left', 'ArrowRight', 316],
        ['right', 'ArrowRight', 284],
        ['right', 'ArrowLeft', 316],
        ['left', 'Home', 200],
        ['left', 'End', 480]
    ] as const)('should resize the %s panel with %s', (side, key, width) => {
        create(side);
        spectator.dispatchKeyboardEvent(edge(), 'keydown', key);
        spectator.detectChanges();

        expect(committed).toHaveBeenCalledWith(width);
        expect(edge()).toHaveAttribute('aria-valuenow', `${width}`);
    });
});
