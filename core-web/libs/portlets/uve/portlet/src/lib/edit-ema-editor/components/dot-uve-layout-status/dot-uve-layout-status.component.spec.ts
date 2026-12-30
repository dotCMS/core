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

    const TEMPLATE = {
        templateTitle: 'Landing page',
        pageCount: 24,
        page: { available: true },
        everyPage: { available: true }
    };

    const store = {
        pageAsset: signal({ page: { identifier: 'page' } }),
        layoutScope: signal<'PAGE' | 'TEMPLATE' | null>(null),
        layoutTemplate: signal<typeof TEMPLATE | null>(TEMPLATE),
        layoutSaveStatus: signal('idle'),
        $layoutProps: signal({ template: { anonymous: false } }),
        $layoutItem: signal<{ row: number } | null>(null),
        layoutLoadTemplate: vi.fn(),
        layoutChooseScope: vi.fn(),
        layoutPickTemplate: vi.fn()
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

    const label = () => spectator.query(byTestId('layout-applies-to'));
    const open = () => spectator.click(label()?.querySelector('button') as HTMLButtonElement);
    /** The popover is attached to the body, outside the component. */
    const inPage = (id: string) => spectator.query(byTestId(id), { root: true }) as HTMLElement;

    beforeEach(() => {
        vi.clearAllMocks();
        store.pageAsset.set({ page: { identifier: 'page' } });
        store.layoutScope.set(null);
        store.layoutTemplate.set(TEMPLATE);
        store.layoutSaveStatus.set('idle');
        store.$layoutProps.set({ template: { anonymous: false } });
        store.$layoutItem.set(null);
        spectator = createComponent();
    });

    it('should name the template and how many pages it is on', () => {
        expect(label()).toHaveText('Landing page');
        expect(label()).toHaveText('uve.layout.scope.active.template 24');

        store.layoutTemplate.set({ ...TEMPLATE, pageCount: 1 });
        spectator.detectChanges();
        expect(label()).toHaveText('uve.layout.scope.active.template.one');
    });

    it('should get the template once for each page, and say nothing until it is known', () => {
        expect(store.layoutLoadTemplate).not.toHaveBeenCalled();

        store.layoutTemplate.set(null);
        spectator.detectChanges();
        expect(label()).toBeNull();
        expect(store.layoutLoadTemplate).toHaveBeenCalledTimes(1);

        // The same page, rendered again
        store.pageAsset.set({ page: { identifier: 'page' } });
        spectator.detectChanges();
        expect(store.layoutLoadTemplate).toHaveBeenCalledTimes(1);

        store.pageAsset.set({ page: { identifier: 'other-page' } });
        spectator.detectChanges();
        expect(store.layoutLoadTemplate).toHaveBeenCalledTimes(2);
    });

    it('should warn only while a row or column of a shared layout is selected', () => {
        expect(label()).toHaveAttribute('data-warning', 'false');

        store.$layoutItem.set({ row: 0 });
        spectator.detectChanges();
        expect(label()).toHaveAttribute('data-warning', 'true');

        store.layoutScope.set('PAGE');
        spectator.detectChanges();
        expect(label()).toHaveAttribute('data-warning', 'false');
    });

    it.each([
        [null, 'uve.layout.scope.active.ask.description Landing page 24'],
        ['TEMPLATE' as const, 'uve.layout.scope.active.template.description Landing page 24']
    ])('should explain it and offer just this page, with the choice %s', (scope, text) => {
        store.layoutScope.set(scope);
        spectator.detectChanges();
        open();

        expect(inPage('layout-applies-to-details')).toHaveText(text);
        spectator.click(inPage('layout-scope-switch').querySelector('button') as HTMLElement);

        expect(store.layoutChooseScope).toHaveBeenCalledExactlyOnceWith('PAGE');
    });

    it.each([
        ['the user chose just this page', () => store.layoutScope.set('PAGE')],
        [
            'the user cannot change the template',
            () => store.layoutTemplate.set({ ...TEMPLATE, everyPage: { available: false } })
        ]
    ])('should still name the template the page follows when %s', (_case, arrange) => {
        arrange();
        spectator.detectChanges();
        open();

        expect(label()).toHaveText('Landing page');
        expect(label()).toHaveText('uve.layout.scope.active.template 24');
        expect(inPage('layout-applies-to-details')).toHaveText(
            'uve.layout.scope.active.page.description'
        );
        expect(inPage('layout-scope-switch')).toBeNull();
        expect(inPage('layout-template-use')).toBeNull();
    });

    it('should offer a shared template when the page has its own', () => {
        store.$layoutProps.set({ template: { anonymous: true } });
        spectator.detectChanges();
        open();

        spectator.click(inPage('layout-template-use').querySelector('button') as HTMLElement);

        expect(store.layoutPickTemplate).toHaveBeenCalledTimes(1);
    });

    it('should say when the page has its own template, without a switch or a request', () => {
        store.layoutTemplate.set(null);
        store.$layoutProps.set({ template: { anonymous: true } });
        spectator.detectChanges();
        expect(label()).toHaveText('uve.layout.scope.active.own');
        expect(store.layoutLoadTemplate).not.toHaveBeenCalled();

        open();

        expect(inPage('layout-applies-to-details')).toHaveText(
            'uve.layout.scope.active.own.description'
        );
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
