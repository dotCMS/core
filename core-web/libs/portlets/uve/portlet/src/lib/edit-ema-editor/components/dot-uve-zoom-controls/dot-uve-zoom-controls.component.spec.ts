import { Spectator, createComponentFactory, mockProvider } from '@openng/spectator/vitest';
import { Mock, vi } from 'vitest';

import { signal } from '@angular/core';

import { DotMessageService } from '@dotcms/data-access';

import { DotUveZoomControlsComponent } from './dot-uve-zoom-controls.component';

import { UVEStore } from '../../../store/dot-uve.store';

describe('DotUveZoomControlsComponent', () => {
    let spectator: Spectator<DotUveZoomControlsComponent>;
    let $viewZoomPercent: ReturnType<typeof signal<number>>;
    let $viewIsCanvas: ReturnType<typeof signal<boolean>>;
    let viewZoomSetLevel: Mock;

    const createComponent = createComponentFactory({
        component: DotUveZoomControlsComponent,
        providers: [
            mockProvider(DotMessageService, { get: vi.fn((key: string) => key) }),
            {
                provide: UVEStore,
                useFactory: () => ({
                    $viewZoomPercent,
                    $viewIsCanvas,
                    viewZoomSetLevel
                })
            }
        ],
        detectChanges: false
    });

    beforeEach(() => {
        $viewZoomPercent = signal(100);
        $viewIsCanvas = signal(false);
        viewZoomSetLevel = vi.fn();
    });

    describe('$zoomOptions', () => {
        it('exposes the standard presets when the current zoom matches one', () => {
            $viewZoomPercent.set(150);
            spectator = createComponent();

            expect(spectator.component.$zoomOptions()).toEqual([
                { label: '50%', value: 50 },
                { label: '75%', value: 75 },
                { label: '100%', value: 100 },
                { label: '150%', value: 150 },
                { label: '200%', value: 200 }
            ]);
        });

        it('appends the current zoom (sorted) when it is off-preset', () => {
            // Simulate auto-fit from a device preset like 67%.
            $viewZoomPercent.set(67);
            spectator = createComponent();

            expect(spectator.component.$zoomOptions()).toEqual([
                { label: '50%', value: 50 },
                { label: '67%', value: 67 },
                { label: '75%', value: 75 },
                { label: '100%', value: 100 },
                { label: '150%', value: 150 },
                { label: '200%', value: 200 }
            ]);
        });

        it('lets the canvas be fitted to the page, and offers a smaller zoom', () => {
            $viewIsCanvas.set(true);
            spectator = createComponent();

            expect(spectator.component.$zoomOptions().slice(0, 3)).toEqual([
                { label: 'uve.zoom.fit.page', value: 'page' },
                { label: 'uve.zoom.fit.width', value: 'width' },
                { label: '25%', value: 25 }
            ]);
        });

        it('reacts when the zoom signal changes', () => {
            $viewZoomPercent.set(100);
            spectator = createComponent();

            expect(spectator.component.$zoomOptions().some((o) => o.value === 33)).toBe(false);

            $viewZoomPercent.set(33);
            expect(spectator.component.$zoomOptions().some((o) => o.value === 33)).toBe(true);
        });
    });

    describe('onZoomChange', () => {
        it('forwards the new value to viewZoomSetLevel', () => {
            spectator = createComponent();
            spectator.component.onZoomChange(150);

            expect(viewZoomSetLevel).toHaveBeenCalledWith(150);
        });
    });

    describe('$viewZoomLevelPct', () => {
        it('aliases the store signal directly (not multiplied)', () => {
            $viewZoomPercent.set(175);
            spectator = createComponent();
            expect(spectator.component.$viewZoomLevelPct()).toBe(175);
        });
    });
});
