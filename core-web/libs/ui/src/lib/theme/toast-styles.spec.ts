import { createComponentFactory, Spectator } from '@openng/spectator/vitest';
import { vi } from 'vitest';

import { Component, input } from '@angular/core';

import { MessageService } from 'primeng/api';
import { Toast, ToastPositionType } from 'primeng/toast';

import { provideToastStylesFix } from './toast-styles';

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

describe('provideToastStylesFix', () => {
    let spectator: Spectator<ToastHostComponent>;
    let warn: ReturnType<typeof vi.spyOn>;

    const createComponent = createComponentFactory({
        component: ToastHostComponent,
        providers: [MessageService, provideToastStylesFix()]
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
});
