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
        layoutScopeQuestion: signal<unknown>(null),
        layoutDeleteQuestion: signal<unknown>(null),
        layoutSaveStatus: signal<string>('idle'),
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

    beforeEach(() => {
        vi.clearAllMocks();
        store.layoutScopeQuestion.set(null);
        store.layoutDeleteQuestion.set(null);
        store.layoutSaveStatus.set('idle');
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

        it.each([
            [1, 'uve.layout.scope.description.none', 'uve.layout.scope.template.one'],
            [2, 'uve.layout.scope.description.one', 'uve.layout.scope.template']
        ])('should read well for a template on %i pages', (pageCount, description, choice) => {
            ask({ ...QUESTION, pageCount });

            expect(inPage('layout-scope-question')).toHaveText(`${description} Landing page`);
            expect(inPage('copy-mode-all-pages')).toHaveText(`${choice} Landing page`);
        });

        it('should name the template and the number of pages, and say it goes live', () => {
            ask();

            expect(inPage('layout-scope-question')).toHaveText(
                'uve.layout.scope.description Landing page 11'
            );
            expect(inPage('copy-mode-all-pages')).toHaveText(
                'uve.layout.scope.template Landing page 12'
            );
            expect(inPage('copy-mode-all-pages')).toHaveText('uve.layout.scope.template.live');
        });

        it.each([
            ['copy-mode-this-page', 'PAGE'],
            ['copy-mode-all-pages', 'TEMPLATE']
        ])('should go on with one click (%s)', (option, scope) => {
            ask();

            spectator.click(inPage(option));

            expect(store.layoutChooseScope).toHaveBeenCalledExactlyOnceWith(scope);
        });

        it('should give the focus back once it closes, and not between two questions', () => {
            const opener = document.body.appendChild(document.createElement('button'));
            // The browser does this when the focused button of a dialog is gone
            const loseFocus = () => (document.activeElement as HTMLElement).blur();
            opener.focus();
            ask();

            store.layoutDeleteQuestion.set('PAGE');
            store.layoutScopeQuestion.set(null);
            loseFocus();
            spectator.detectChanges();
            spectator.triggerEventHandler('p-dialog', 'onHide', undefined);
            expect(document.activeElement).not.toBe(opener);

            store.layoutDeleteQuestion.set(null);
            loseFocus();
            spectator.detectChanges();
            spectator.triggerEventHandler('p-dialog', 'onHide', undefined);
            expect(document.activeElement).toBe(opener);
            opener.remove();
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

            expect((inPage('copy-mode-all-pages') as HTMLButtonElement).disabled).toBe(true);
            expect(inPage('copy-mode-all-pages')).toHaveText(
                'uve.layout.scope.reason.NO_TEMPLATE_PERMISSION'
            );
            expect((inPage('copy-mode-this-page') as HTMLButtonElement).disabled).toBe(false);
        });

        it('should say when an earlier unpublished draft of the template goes live too', () => {
            ask();
            expect(inPage('layout-scope-draft')).toBeNull();

            ask({ ...QUESTION, templateHasDraft: true });
            expect(inPage('layout-scope-draft')).not.toBeNull();
        });
    });

    describe('deleting content', () => {
        beforeEach(() => {
            store.layoutDeleteQuestion.set('TEMPLATE');
            spectator.detectChanges();
        });

        it('should say whether content leaves this page or every page', () => {
            expect(inPage('layout-delete-question')).toHaveText(
                'uve.layout.delete.message.template'
            );

            store.layoutDeleteQuestion.set('PAGE');
            spectator.detectChanges();
            expect(inPage('layout-delete-question')).toHaveText('uve.layout.delete.message.page');
        });

        it('should delete only when confirmed', () => {
            spectator.click(buttonIn('layout-delete-cancel'));
            expect(store.layoutCancelDelete).toHaveBeenCalledTimes(1);
            expect(store.layoutConfirmDelete).not.toHaveBeenCalled();

            spectator.click(buttonIn('layout-delete-confirm'));
            expect(store.layoutConfirmDelete).toHaveBeenCalledTimes(1);
        });
    });

    describe('a save that did not go through', () => {
        it('should keep the error on screen with a retry', () => {
            store.layoutSaveStatus.set('failed');
            spectator.detectChanges();

            expect(inPage('layout-save-error')).toHaveText('uve.layout.save.failed');
            spectator.click(buttonIn('layout-save-retry'));

            expect(store.layoutRetry).toHaveBeenCalledTimes(1);
        });

        it('should say that the change was saved when only the page did not reload', () => {
            store.layoutSaveStatus.set('unloaded');
            spectator.detectChanges();

            expect(inPage('layout-save-error')).toHaveText('uve.layout.save.unloaded');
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
