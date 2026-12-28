import { createComponentFactory, Spectator } from '@openng/spectator/vitest';
import { vi } from 'vitest';

import { Component, input } from '@angular/core';

import { MessageService } from 'primeng/api';
import { Chip } from 'primeng/chip';
import { Toast, ToastPositionType } from 'primeng/toast';

import { providePrimeNGStylesFix } from './primeng-styles-fix';

@Component({
    selector: 'dot-toast-host',
    imports: [Toast],
    template: `
        <p-toast [position]="position()" />
    `
})
class ToastHostComponent {
    readonly position = input<ToastPositionType>('top-right');
}

@Component({
    selector: 'dot-chip-host',
    imports: [Chip],
    template: `
        <p-chip label="A" removable />
    `
})
class ChipHostComponent {}

describe('providePrimeNGStylesFix', () => {
    let spectator: Spectator<ToastHostComponent>;
    let warn: ReturnType<typeof vi.spyOn>;

    const createComponent = createComponentFactory({
        component: ToastHostComponent,
        providers: [MessageService, providePrimeNGStylesFix()]
    });

    beforeEach(() => {
        warn = vi.spyOn(console, 'warn').mockImplementation(() => undefined);
    });

    afterEach(() => warn.mockRestore());

    it.each([
        ['top-right', { top: '20px', right: '20px', bottom: '', left: '' }],
        ['top-center', { top: '20px', right: '', bottom: '', left: '50%' }],
        ['bottom-center', { top: '', right: '', bottom: '20px', left: '50%' }]
    ] as const)('should place a %s toast without a warning from Angular', (position, sides) => {
        spectator = createComponent({ props: { position } });

        const { top, right, bottom, left } = spectator.query<HTMLElement>('p-toast')!.style;

        expect({ top, right, bottom, left }).toEqual(sides);
        expect(warn).not.toHaveBeenCalled();
    });

    describe('chip', () => {
        const createChip = createComponentFactory({
            component: ChipHostComponent,
            providers: [providePrimeNGStylesFix()]
        });

        it('should show and then hide a chip without a warning from Angular', () => {
            const chip = createChip();
            const host = chip.query<HTMLElement>('p-chip')!;

            expect(host.style.display).toBe('');

            chip.query('.p-chip-remove-icon')!.dispatchEvent(new MouseEvent('click'));
            chip.detectChanges();

            expect(host.style.display).toBe('none');
            expect(warn).not.toHaveBeenCalled();
        });
    });
});
