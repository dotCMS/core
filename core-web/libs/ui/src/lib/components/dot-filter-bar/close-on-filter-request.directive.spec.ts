import { createHostFactory, SpectatorHost } from '@openng/spectator/vitest';
import { vi } from 'vitest';

import { signal } from '@angular/core';

import { Popover, PopoverModule } from 'primeng/popover';

import { DotCloseOnFilterRequestDirective } from './close-on-filter-request.directive';
import { DOT_FILTER_FACADE, DotFilterFacade } from './filter-facade.token';

const HOST_TEMPLATE = `
    <button type="button" data-testid="anchor" (click)="popover.show($event)">Open</button>
    <p-popover #popover dotCloseOnFilterRequest>
        <span data-testid="content">Content</span>
    </p-popover>
`;

describe('DotCloseOnFilterRequestDirective', () => {
    let spectator: SpectatorHost<DotCloseOnFilterRequestDirective>;

    const facade = (closeOverlays?: ReturnType<typeof signal<number>>): DotFilterFacade => ({
        getFilterValue: vi.fn(),
        patchFilters: vi.fn(),
        removeFilter: vi.fn(),
        clearFilters: vi.fn(),
        $hasNonDefaultFilters: signal(false),
        ...(closeOverlays ? { $closeOverlays: closeOverlays } : {})
    });

    const createHost = createHostFactory({
        component: DotCloseOnFilterRequestDirective,
        imports: [PopoverModule],
        template: HOST_TEMPLATE
    });

    const openPopover = () => {
        spectator.click(spectator.queryHost('[data-testid="anchor"]') as HTMLElement);
        spectator.detectChanges();
    };

    const popover = () => spectator.queryHost(Popover);

    describe('on a surface that asks overlays to close', () => {
        const closeOverlays = signal(0);

        beforeEach(() => {
            closeOverlays.set(0);
            spectator = createHost(undefined, {
                providers: [{ provide: DOT_FILTER_FACADE, useValue: facade(closeOverlays) }]
            });
        });

        it('hides the open popover when the surface asks', () => {
            openPopover();
            expect(popover()?.overlayVisible).toBe(true);

            closeOverlays.set(1);
            spectator.detectChanges();

            expect(popover()?.overlayVisible).toBe(false);
        });

        it('leaves a popover opened after the request alone', () => {
            closeOverlays.set(1);
            spectator.detectChanges();

            openPopover();

            expect(popover()?.overlayVisible).toBe(true);
        });
    });

    it('does nothing on a surface that never asks', () => {
        spectator = createHost(undefined, {
            providers: [{ provide: DOT_FILTER_FACADE, useValue: facade() }]
        });

        openPopover();

        expect(popover()?.overlayVisible).toBe(true);
    });

    it('does nothing where no filter facade is provided', () => {
        spectator = createHost();

        openPopover();

        expect(popover()?.overlayVisible).toBe(true);
    });
});
