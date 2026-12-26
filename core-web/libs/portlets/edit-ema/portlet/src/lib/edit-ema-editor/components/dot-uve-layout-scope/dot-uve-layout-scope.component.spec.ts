import {
    byTestId,
    createComponentFactory,
    mockProvider,
    Spectator
} from '@openng/spectator/vitest';
import { vi } from 'vitest';

import { signal } from '@angular/core';

import { DotMessageService } from '@dotcms/data-access';

import { DotUveLayoutScopeComponent } from './dot-uve-layout-scope.component';

import { UVEStore } from '../../../store/dot-uve.store';

const QUESTION = {
    templateId: 'template',
    templateTitle: 'Landing page',
    templateInode: 'inode',
    templateHasDraft: false,
    pageCount: 12,
    page: { available: true },
    everyPage: { available: true }
};

describe('DotUveLayoutScopeComponent', () => {
    let spectator: Spectator<DotUveLayoutScopeComponent>;

    const store = {
        layoutScope: signal<'PAGE' | 'TEMPLATE' | null>(null),
        layoutScopeQuestion: signal<unknown>(null),
        layoutDeleteQuestion: signal<unknown>(null),
        layoutSaveStatus: signal<string>('idle'),
        $layoutProps: signal({ template: { anonymous: false } }),
        layoutChooseScope: vi.fn(),
        layoutCancelScope: vi.fn(),
        layoutConfirmDelete: vi.fn(),
        layoutCancelDelete: vi.fn(),
        layoutRetry: vi.fn()
    };

    const createComponent = createComponentFactory({
        component: DotUveLayoutScopeComponent,
        providers: [
            { provide: UVEStore, useValue: store },
            mockProvider(DotMessageService, {
                get: vi.fn((key: string, ...args: string[]) => [key, ...args].join(' '))
            })
        ]
    });

    /** Dialogs are attached to the body, outside the component. */
    const inPage = (id: string) => spectator.query(byTestId(id), { root: true }) as HTMLElement;
    const buttonIn = (id: string) => inPage(id).querySelector('button') as HTMLButtonElement;
    const radioIn = (id: string) => inPage(id).querySelector('input') as HTMLInputElement;

    beforeEach(() => {
        vi.clearAllMocks();
        store.layoutScope.set(null);
        store.layoutScopeQuestion.set(null);
        store.layoutDeleteQuestion.set(null);
        store.layoutSaveStatus.set('idle');
        store.$layoutProps.set({ template: { anonymous: false } });
        spectator = createComponent();
    });

    describe('choosing the scope', () => {
        const ask = (question = QUESTION) => {
            store.layoutScopeQuestion.set(question);
            spectator.detectChanges();
        };

        it('should ask nothing until there is a change to save', () => {
            expect(inPage('layout-scope-question')).toBeNull();
        });

        it('should name the template and the number of pages, and say it goes live', () => {
            ask();

            expect(inPage('layout-scope-template')).toHaveText('Landing page');
            expect(inPage('layout-scope-template')).toHaveText('12');
            expect(inPage('layout-scope-template')).toHaveText('uve.layout.scope.template.live');
        });

        it('should wait for a choice before it can continue', () => {
            ask();

            expect(buttonIn('layout-scope-continue').disabled).toBe(true);
        });

        it.each([
            ['layout-scope-page', 'PAGE'],
            ['layout-scope-template', 'TEMPLATE']
        ])('should pass the choice on (%s)', (option, scope) => {
            ask();

            spectator.click(radioIn(option));
            spectator.click(buttonIn('layout-scope-continue'));

            expect(store.layoutChooseScope).toHaveBeenCalledExactlyOnceWith(scope);
        });

        it('should cancel without choosing', () => {
            ask();

            spectator.click(buttonIn('layout-scope-cancel'));

            expect(store.layoutCancelScope).toHaveBeenCalledTimes(1);
            expect(store.layoutChooseScope).not.toHaveBeenCalled();
        });

        it('should disable an unavailable option and give the reason', () => {
            ask({
                ...QUESTION,
                everyPage: { available: false, reason: 'NO_TEMPLATE_PERMISSION' }
            } as typeof QUESTION);

            expect(radioIn('layout-scope-template').disabled).toBe(true);
            expect(inPage('layout-scope-template')).toHaveText(
                'uve.layout.scope.reason.NO_TEMPLATE_PERMISSION'
            );
            expect(radioIn('layout-scope-page').disabled).toBe(false);
        });

        it('should say when an earlier unpublished draft of the template goes live too', () => {
            ask();
            expect(inPage('layout-scope-draft')).toBeNull();

            ask({ ...QUESTION, templateHasDraft: true });
            expect(inPage('layout-scope-draft')).not.toBeNull();
        });
    });

    describe('the active scope', () => {
        it('should stay visible', () => {
            store.layoutScope.set('TEMPLATE');
            spectator.detectChanges();

            expect(spectator.query(byTestId('layout-scope-active'))).toHaveText(
                'uve.layout.scope.active.template'
            );
        });

        it('should offer to switch from every page to just this page', () => {
            store.layoutScope.set('TEMPLATE');
            spectator.detectChanges();

            spectator.click(buttonIn('layout-scope-switch'));

            expect(store.layoutChooseScope).toHaveBeenCalledExactlyOnceWith('PAGE');
        });

        it('should say when the page has its own layout, without a switch', () => {
            store.$layoutProps.set({ template: { anonymous: true } });
            spectator.detectChanges();

            expect(spectator.query(byTestId('layout-scope-active'))).toHaveText(
                'uve.layout.scope.active.own'
            );
            expect(inPage('layout-scope-switch')).toBeNull();
        });
    });

    describe('deleting content', () => {
        beforeEach(() => {
            store.layoutDeleteQuestion.set({ scope: 'TEMPLATE', pages: 3, contents: 7 });
            spectator.detectChanges();
        });

        it('should give the number of content items and pages', () => {
            expect(inPage('layout-delete-question')).toHaveText('7');
            expect(inPage('layout-delete-question')).toHaveText('3');
        });

        it('should delete only when confirmed', () => {
            spectator.click(buttonIn('layout-delete-cancel'));
            expect(store.layoutCancelDelete).toHaveBeenCalledTimes(1);
            expect(store.layoutConfirmDelete).not.toHaveBeenCalled();

            spectator.click(buttonIn('layout-delete-confirm'));
            expect(store.layoutConfirmDelete).toHaveBeenCalledTimes(1);
        });
    });

    describe('saving', () => {
        it.each(['saving', 'saved'])('should show that the layout is %s', (status) => {
            store.layoutSaveStatus.set(status);
            spectator.detectChanges();

            expect(spectator.query(byTestId('layout-save-status'))).toHaveText(
                `uve.layout.save.${status}`
            );
        });

        it('should keep the error on screen with a retry', () => {
            store.layoutSaveStatus.set('failed');
            spectator.detectChanges();

            expect(inPage('layout-save-error')).toHaveText('uve.layout.save.failed');
            spectator.click(buttonIn('layout-save-retry'));

            expect(store.layoutRetry).toHaveBeenCalledTimes(1);
        });

        it('should explain a template changed by someone else, without a retry', () => {
            store.layoutSaveStatus.set('stale');
            spectator.detectChanges();

            expect(inPage('layout-save-error')).toHaveText('uve.layout.save.stale');
            expect(inPage('layout-save-retry')).toBeNull();
        });
    });
});
