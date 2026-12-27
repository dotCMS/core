import {
    byTestId,
    createComponentFactory,
    mockProvider,
    Spectator
} from '@openng/spectator/vitest';
import { vi } from 'vitest';

import { signal } from '@angular/core';

import { DotMessageService } from '@dotcms/data-access';

import { DotUveLayoutStatusComponent } from './dot-uve-layout-status.component';

import { UVEStore } from '../../../store/dot-uve.store';

describe('DotUveLayoutStatusComponent', () => {
    let spectator: Spectator<DotUveLayoutStatusComponent>;

    const store = {
        layoutScope: signal<'PAGE' | 'TEMPLATE' | null>(null),
        layoutTemplate: signal({ templateTitle: 'Landing page', pageCount: 24 }),
        layoutSaveStatus: signal('idle'),
        $layoutProps: signal({ template: { anonymous: false } }),
        layoutChooseScope: vi.fn()
    };

    const createComponent = createComponentFactory({
        component: DotUveLayoutStatusComponent,
        providers: [
            { provide: UVEStore, useValue: store },
            mockProvider(DotMessageService, {
                get: vi.fn((key: string, ...args: string[]) => [key, ...args].join(' '))
            })
        ]
    });

    const appliesTo = () => spectator.query(byTestId('layout-applies-to')) as HTMLButtonElement;
    /** The popover is attached to the body, outside the component. */
    const inPage = (id: string) => spectator.query(byTestId(id), { root: true }) as HTMLElement;

    beforeEach(() => {
        vi.clearAllMocks();
        store.layoutScope.set(null);
        store.layoutTemplate.set({ templateTitle: 'Landing page', pageCount: 24 });
        store.layoutSaveStatus.set('idle');
        store.$layoutProps.set({ template: { anonymous: false } });
        spectator = createComponent();
    });

    it('should say nothing until the user chooses', () => {
        expect(appliesTo()).toBeNull();
    });

    it('should say on how many pages changes go live', () => {
        store.layoutScope.set('TEMPLATE');
        spectator.detectChanges();
        expect(appliesTo()).toHaveText('uve.layout.scope.active.template 24');

        store.layoutTemplate.set({ templateTitle: 'Landing page', pageCount: 1 });
        spectator.detectChanges();
        expect(appliesTo()).toHaveText('uve.layout.scope.active.template.one');
    });

    it('should name the template and offer to switch to just this page', () => {
        store.layoutScope.set('TEMPLATE');
        spectator.detectChanges();
        spectator.click(appliesTo());

        expect(inPage('layout-applies-to-details')).toHaveText('Landing page');
        spectator.click(inPage('layout-scope-switch').querySelector('button') as HTMLElement);

        expect(store.layoutChooseScope).toHaveBeenCalledExactlyOnceWith('PAGE');
    });

    it('should say when the page has its own layout, without a switch', () => {
        store.$layoutProps.set({ template: { anonymous: true } });
        spectator.detectChanges();
        expect(appliesTo()).toHaveText('uve.layout.scope.active.own');

        spectator.click(appliesTo());

        expect(inPage('layout-applies-to-details')).not.toBeNull();
        expect(inPage('layout-scope-switch')).toBeNull();
    });

    it.each(['saving', 'saved'])('should show that the layout is %s', (status) => {
        store.layoutSaveStatus.set(status);
        spectator.detectChanges();

        expect(spectator.query(byTestId('layout-save-status'))).toHaveText(
            `uve.layout.save.${status}`
        );
    });
});
