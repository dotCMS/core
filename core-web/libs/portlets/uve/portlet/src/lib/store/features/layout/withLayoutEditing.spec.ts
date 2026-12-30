import { patchState, signalStore, withState } from '@ngrx/signals';
import { createServiceFactory, mockProvider, SpectatorService } from '@openng/spectator/vitest';
import { of, Subject, throwError } from 'rxjs';
import { vi } from 'vitest';

import { HttpErrorResponse } from '@angular/common/http';
import { signal } from '@angular/core';

import { DotPageLayoutService } from '@dotcms/data-access';
import { DotCMSLayout, DotCMSPageAsset, DotPageAssetLayoutRow } from '@dotcms/types';

import { withLayoutEditing } from './withLayoutEditing';

import { MOCK_RESPONSE_HEADLESS } from '../../../shared/mocks';

const REFERENCE = {
    templateId: 'template',
    templateTitle: 'Landing page',
    templateInode: 'loaded-inode',
    templateHasDraft: false,
    pageCount: 12,
    page: { available: true },
    everyPage: { available: true }
};

const rowsNamed = (name: string) =>
    [{ identifier: 1, metadata: { name }, columns: [] }] as DotPageAssetLayoutRow[];

const pageWith = (overrides: { id?: string; anonymous?: boolean; rows?: string } = {}) =>
    ({
        ...MOCK_RESPONSE_HEADLESS,
        page: { ...MOCK_RESPONSE_HEADLESS.page, identifier: overrides.id ?? 'page' },
        layout: { body: { rows: rowsNamed(overrides.rows ?? 'saved') } },
        template: {
            ...MOCK_RESPONSE_HEADLESS.template,
            theme: 'theme',
            inode: 'loaded-inode',
            anonymous: overrides.anonymous ?? false
        }
    }) as unknown as DotCMSPageAsset;

describe('withLayoutEditing', () => {
    const pageAsset = signal(pageWith());
    const updateLayout = vi.fn((layout: DotCMSLayout) =>
        pageAsset.update((asset) => ({ ...asset, layout }))
    );
    const reloadPage = vi.fn(() => of(undefined));
    const loadSavedPage = vi.fn(() => of(pageWith()));

    const hasSelectedContent = signal(false);
    const clearSelectedContent = vi.fn(() => hasSelectedContent.set(false));
    const openEditPanel = vi.fn();

    const TestStore = signalStore(
        { protectedState: false },
        withState({}),
        withLayoutEditing({
            pageAsset,
            updateLayout,
            reloadPage,
            loadSavedPage,
            hasSelectedContent,
            clearSelectedContent,
            openEditPanel
        })
    );

    let spectator: SpectatorService<InstanceType<typeof TestStore>>;
    let store: InstanceType<typeof TestStore>;
    let service: { [K in 'save' | 'getReference' | 'setTemplate']: ReturnType<typeof vi.fn> };

    const createService = createServiceFactory({
        service: TestStore,
        providers: [mockProvider(DotPageLayoutService)]
    });

    const shownRows = () => pageAsset().layout.body.rows[0].metadata?.['name'];

    beforeEach(() => {
        vi.clearAllMocks();
        pageAsset.set(pageWith());
        hasSelectedContent.set(false);
        spectator = createService();
        store = spectator.service;
        service = spectator.inject(DotPageLayoutService) as unknown as typeof service;
        service.getReference = vi.fn(() => of(REFERENCE));
        service.save = vi.fn(() => of({}));
        service.setTemplate = vi.fn(() => of(undefined));
        spectator.flushEffects();
    });

    describe('choosing what the change applies to', () => {
        it('should ask before the first change, without saving or showing it', () => {
            store.layoutChange(rowsNamed('changed'));

            expect(store.layoutScopeQuestion()).toEqual(REFERENCE);
            expect(service.save).not.toHaveBeenCalled();
            expect(shownRows()).toBe('saved');
        });

        it('should save the change once the user chooses', () => {
            store.layoutChange(rowsNamed('changed'));
            store.layoutChooseScope('PAGE');

            expect(store.layoutScopeQuestion()).toBeNull();
            expect(service.save).toHaveBeenCalledTimes(1);
            expect(service.save).toHaveBeenCalledWith(
                'page',
                expect.objectContaining({
                    scope: 'PAGE',
                    themeId: 'theme',
                    title: null,
                    layout: expect.objectContaining({ body: { rows: rowsNamed('changed') } })
                })
            );
        });

        it('should send the loaded template version for every page, so the server can compare', () => {
            store.layoutChange(rowsNamed('changed'));
            store.layoutChooseScope('TEMPLATE');

            expect(service.save).toHaveBeenCalledWith(
                'page',
                expect.objectContaining({ scope: 'TEMPLATE', templateInode: 'loaded-inode' })
            );
        });

        it('should drop the change when the user cancels, and ask again next time', () => {
            store.layoutChange(rowsNamed('changed'));
            store.layoutCancelScope();

            expect(service.save).not.toHaveBeenCalled();
            expect(shownRows()).toBe('saved');

            store.layoutChange(rowsNamed('again'));
            expect(store.layoutScopeQuestion()).toEqual(REFERENCE);
        });

        it('should not ask again for the next change on the same page', () => {
            store.layoutChange(rowsNamed('first'));
            store.layoutChooseScope('TEMPLATE');
            store.layoutChange(rowsNamed('second'));

            expect(store.layoutScopeQuestion()).toBeNull();
            expect(service.save).toHaveBeenCalledTimes(2);
            expect(store.layoutScope()).toBe('TEMPLATE');
        });

        it('should keep the template it asked about, also after a switch to just this page', () => {
            store.layoutChange(rowsNamed('changed'));
            const asked = store.layoutScopeQuestion();
            expect(asked).not.toBeNull();

            store.layoutChooseScope('TEMPLATE');
            store.layoutChooseScope('PAGE');

            expect(store.layoutTemplate()).toBe(asked);
        });

        it('should get the shared template before anything is changed, without asking', () => {
            store.layoutLoadTemplate();

            expect(service.getReference).toHaveBeenCalledExactlyOnceWith('page');
            expect(store.layoutTemplate()).toEqual(REFERENCE);
            expect(store.layoutScopeQuestion()).toBeNull();
        });

        it('should drop the shared template of a page the user left', () => {
            const reference = new Subject<typeof REFERENCE>();
            service.getReference = vi.fn(() => reference);
            store.layoutLoadTemplate();

            pageAsset.set(pageWith({ id: 'other-page' }));
            reference.next(REFERENCE);

            expect(store.layoutTemplate()).toBeNull();
        });

        it('should go on without the shared template when it cannot be loaded', () => {
            vi.spyOn(console, 'error').mockImplementationOnce(() => undefined);
            service.getReference = vi.fn(() => throwError(() => new Error('failed')));

            store.layoutLoadTemplate();

            expect(store.layoutTemplate()).toBeNull();
            expect(store.layoutSaveStatus()).toBe('idle');
        });

        it('should not get a template for a page with its own layout', () => {
            pageAsset.set(pageWith({ anonymous: true }));

            store.layoutLoadTemplate();

            expect(service.getReference).not.toHaveBeenCalled();
        });

        it('should save without asking once the user chose just this page beforehand', () => {
            store.layoutLoadTemplate();
            store.layoutChooseScope('PAGE');

            store.layoutChange(rowsNamed('changed'));

            expect(store.layoutScopeQuestion()).toBeNull();
            expect(service.save).toHaveBeenCalledWith(
                'page',
                expect.objectContaining({ scope: 'PAGE' })
            );
        });

        it('should not ask on a page that already has its own layout', () => {
            pageAsset.set(pageWith({ anonymous: true }));

            store.layoutChange(rowsNamed('changed'));

            expect(service.getReference).not.toHaveBeenCalled();
            expect(service.save).toHaveBeenCalledWith(
                'page',
                expect.objectContaining({ scope: 'PAGE' })
            );
        });

        it('should ask again on another page', () => {
            store.layoutChange(rowsNamed('changed'));
            store.layoutChooseScope('TEMPLATE');

            pageAsset.set(pageWith({ id: 'other-page' }));
            spectator.flushEffects();

            expect(store.layoutScope()).toBeNull();
        });

        it('should allow going from every page to just this page', () => {
            store.layoutChange(rowsNamed('changed'));
            store.layoutChooseScope('TEMPLATE');
            store.layoutChooseScope('PAGE');

            expect(store.layoutScope()).toBe('PAGE');
        });

        it('should not allow going back to every page once this page was changed on its own', () => {
            store.layoutChange(rowsNamed('changed'));
            store.layoutChooseScope('PAGE');
            store.layoutChooseScope('TEMPLATE');

            expect(store.layoutScope()).toBe('PAGE');
        });

        it('should save nothing and say so when the scope cannot be loaded', () => {
            service.getReference = vi.fn(() =>
                throwError(() => new HttpErrorResponse({ status: 500 }))
            );

            store.layoutChange(rowsNamed('changed'));

            expect(service.save).not.toHaveBeenCalled();
            expect(store.layoutSaveStatus()).toBe('failed');
        });
    });

    describe('saving', () => {
        beforeEach(() => patchState(store, { layoutScope: 'PAGE' }));

        it('should show the change at once, then reload the page', () => {
            const response = new Subject();
            service.save = vi.fn(() => response);

            store.layoutChange(rowsNamed('changed'));

            expect(shownRows()).toBe('changed');
            expect(store.layoutSaveStatus()).toBe('saving');
            expect(reloadPage).not.toHaveBeenCalled();

            response.next({});
            response.complete();

            expect(reloadPage).toHaveBeenCalledTimes(1);
            expect(store.layoutSaveStatus()).toBe('saved');
        });

        it('should ignore another change until the first one is saved', () => {
            service.save = vi.fn(() => new Subject());

            store.layoutChange(rowsNamed('first'));
            store.layoutChange(rowsNamed('second'));

            expect(service.save).toHaveBeenCalledTimes(1);
            expect(shownRows()).toBe('first');
        });

        it('should go back to the last saved layout when it fails, and keep the change for a retry', () => {
            service.save = vi.fn(() => throwError(() => new HttpErrorResponse({ status: 500 })));

            store.layoutChange(rowsNamed('changed'));

            expect(shownRows()).toBe('saved');
            expect(store.layoutSaveStatus()).toBe('failed');

            service.save = vi.fn(() => of({}));
            store.layoutRetry();

            expect(service.save).toHaveBeenCalledWith(
                'page',
                expect.objectContaining({
                    layout: expect.objectContaining({ body: { rows: rowsNamed('changed') } })
                })
            );
            expect(store.layoutSaveStatus()).toBe('saved');
        });

        it('should not offer a retry when someone else changed the template', () => {
            service.save = vi.fn(() => throwError(() => new HttpErrorResponse({ status: 409 })));

            store.layoutChange(rowsNamed('changed'));

            expect(shownRows()).toBe('saved');
            expect(store.layoutSaveStatus()).toBe('stale');

            service.save.mockClear();
            store.layoutRetry();
            expect(service.save).not.toHaveBeenCalled();
        });
    });

    describe('a change that was saved, on a page that could not be reloaded', () => {
        const failToReload = () => {
            pageAsset.set(pageWith({ anonymous: true }));
            reloadPage.mockReturnValueOnce(throwError(() => new Error('reload')) as never);
            store.layoutChange(rowsNamed('changed'));
        };

        it('should keep the change on screen and not say that it failed', () => {
            failToReload();

            expect(shownRows()).toBe('changed');
            expect(store.layoutSaveStatus()).toBe('unloaded');
            expect(store.layoutUndone()).toBe(0);
        });

        it('should only reload the page when the user tries again', () => {
            failToReload();
            reloadPage.mockReturnValueOnce(throwError(() => new Error('reload')) as never);
            store.layoutRetry();
            expect(store.layoutSaveStatus()).toBe('unloaded');

            store.layoutRetry();
            expect(store.layoutSaveStatus()).toBe('saved');
            expect(service.save).toHaveBeenCalledTimes(1);
        });

        it('should hold further changes until the page is there, as containers have new numbers', () => {
            failToReload();
            expect(store.$layoutIsBusy()).toBe(true);

            store.layoutChange(rowsNamed('ignored'));
            store.layoutEdit(() => rowsNamed('waited'));
            expect(service.save).toHaveBeenCalledTimes(1);

            store.layoutRetry();
            expect(service.save).toHaveBeenCalledTimes(2);
            expect(shownRows()).toBe('waited');
        });
    });

    describe('leaving the page while a change is on its way', () => {
        const goTo = (id: string) => {
            pageAsset.set(pageWith({ id, rows: `rows of ${id}` }));
            spectator.flushEffects();
        };

        it('should not save the rows of the next page on the one before it', () => {
            const whole = new Subject<DotCMSPageAsset>();
            loadSavedPage.mockReturnValueOnce(whole as never);
            pageAsset.set({ ...pageWith({ anonymous: true }), source: 'graphql' } as never);
            store.layoutChangeSettings({ header: false });

            goTo('next');
            whole.next(pageWith({ anonymous: true }));

            expect(service.save).not.toHaveBeenCalled();
            expect(shownRows()).toBe('rows of next');
        });

        it('should save nothing when the whole page that comes is another one', () => {
            loadSavedPage.mockReturnValueOnce(of(pageWith({ id: 'next', anonymous: true })));
            pageAsset.set({ ...pageWith({ anonymous: true }), source: 'graphql' } as never);
            store.layoutChangeSettings({ header: false });

            expect(service.save).not.toHaveBeenCalled();
        });

        it('should not ask on the next page what the change applies to', () => {
            const reference = new Subject<typeof REFERENCE>();
            service.getReference = vi.fn(() => reference);
            store.layoutChange(rowsNamed('changed'));

            goTo('next');
            reference.next(REFERENCE);

            expect(store.layoutScopeQuestion()).toBeNull();
        });

        it('should not bring the page before it back with a late reload', () => {
            const reload = new Subject<undefined>();
            reloadPage.mockReturnValueOnce(reload as never);
            pageAsset.set(pageWith({ anonymous: true }));
            store.layoutChange(rowsNamed('changed'));
            expect(reload.observed).toBe(true);

            goTo('next');

            expect(reload.observed).toBe(false);
            expect(store.layoutSaveStatus()).toBe('idle');
        });

        it('should stop a late reload when only the language changes, and still say it was saved', () => {
            const reload = new Subject<undefined>();
            reloadPage.mockReturnValueOnce(reload as never);
            pageAsset.set(pageWith({ anonymous: true }));
            store.layoutChange(rowsNamed('changed'));

            pageAsset.update(
                (asset) =>
                    ({
                        ...asset,
                        viewAs: { ...asset.viewAs, language: { id: 99 } }
                    }) as DotCMSPageAsset
            );
            spectator.flushEffects();

            expect(reload.observed).toBe(false);
            expect(store.layoutSaveStatus()).toBe('saved');
        });

        it('should finish a save that was sent, and let the next page be changed meanwhile', () => {
            const first = new Subject();
            service.save = vi.fn(() => first);
            pageAsset.set(pageWith({ anonymous: true }));
            store.layoutChange(rowsNamed('changed'));

            goTo('next');
            expect(first.observed).toBe(true);

            store.layoutChange(rowsNamed('other'));
            expect(store.layoutScopeQuestion()).toEqual(REFERENCE);

            first.next({});
            first.complete();
            expect(reloadPage).not.toHaveBeenCalled();
            expect(store.layoutScopeQuestion()).toEqual(REFERENCE);
        });
    });

    describe('deleting something that may hold content', () => {
        const removed = [{ identifier: 'container', uuid: '1' }];

        it('should ask first, and save nothing yet', () => {
            patchState(store, { layoutScope: 'TEMPLATE' });

            store.layoutRemove(rowsNamed('changed'), removed);

            expect(store.layoutDeleteQuestion()).toBe('TEMPLATE');
            expect(service.save).not.toHaveBeenCalled();
            expect(shownRows()).toBe('saved');
        });

        it('should choose the scope first, because the question depends on it', () => {
            store.layoutRemove(rowsNamed('changed'), removed);

            expect(store.layoutScopeQuestion()).toEqual(REFERENCE);
            expect(store.layoutDeleteQuestion()).toBeNull();

            store.layoutChooseScope('PAGE');

            expect(store.layoutDeleteQuestion()).toBe('PAGE');
            expect(service.save).not.toHaveBeenCalled();
        });

        it('should save after the user confirms', () => {
            patchState(store, { layoutScope: 'PAGE' });

            store.layoutRemove(rowsNamed('changed'), removed);
            store.layoutConfirmDelete();

            expect(store.layoutDeleteQuestion()).toBeNull();
            expect(service.save).toHaveBeenCalledTimes(1);
            expect(shownRows()).toBe('changed');
        });

        it('should change nothing when the user cancels', () => {
            patchState(store, { layoutScope: 'PAGE' });

            store.layoutRemove(rowsNamed('changed'), removed);
            store.layoutCancelDelete();

            expect(store.layoutDeleteQuestion()).toBeNull();
            expect(service.save).not.toHaveBeenCalled();
            expect(shownRows()).toBe('saved');
        });

        it('should not ask when it takes out no containers', () => {
            patchState(store, { layoutScope: 'PAGE' });

            store.layoutRemove(rowsNamed('changed'), []);

            expect(store.layoutDeleteQuestion()).toBeNull();
            expect(service.save).toHaveBeenCalledTimes(1);
        });
    });

    describe('theme, header, footer and sidebar', () => {
        it('should ask for the scope, then save them with the rows as they are', () => {
            store.layoutChangeSettings({ header: false, themeId: 'other-theme' });
            store.layoutChooseScope('TEMPLATE');

            const [, change] = service.save.mock.lastCall ?? [];
            expect(change).toEqual(
                expect.objectContaining({ themeId: 'other-theme', scope: 'TEMPLATE' })
            );
            expect(change.layout).toEqual(
                expect.objectContaining({ header: false, body: { rows: rowsNamed('saved') } })
            );
            expect(change.layout.themeId).toBeUndefined();
        });

        it('should ask before it takes out a sidebar with content', () => {
            patchState(store, { layoutScope: 'PAGE' });
            const removed = [{ identifier: 'container', uuid: '9' }];

            store.layoutChangeSettings({ sidebar: undefined }, removed);

            expect(store.layoutDeleteQuestion()).toBe('PAGE');
            expect(service.save).not.toHaveBeenCalled();
        });
    });

    /**
     * The query of a site's SDK leaves out the sidebar, the template's version and the history of
     * each container. The server needs all three to keep content where it is.
     */
    describe('a page that comes from the query of its own site', () => {
        const container = (more = {}) => ({ identifier: 'container', uuid: '1', ...more });
        const rowsWith = (...containers: unknown[]) =>
            [{ columns: [{ leftOffset: 1, width: 12, containers }] }] as DotPageAssetLayoutRow[];
        const asset = (rows: DotPageAssetLayoutRow[], more = {}) =>
            ({ ...pageWith(), layout: { body: { rows } }, ...more }) as unknown as DotCMSPageAsset;

        beforeEach(() => {
            patchState(store, { layoutScope: 'TEMPLATE' });
            pageAsset.set(
                asset(rowsWith(container()), {
                    source: 'graphql',
                    template: { theme: 'theme', anonymous: false }
                })
            );
            const saved = asset(rowsWith(container({ historyUUIDs: ['1', '4'] })));
            loadSavedPage.mockReturnValue(
                of({
                    ...saved,
                    layout: { ...saved.layout, width: '100%', sidebar: { location: 'left' } }
                } as unknown as DotCMSPageAsset)
            );
        });

        it('should complete the change with what the query leaves out', () => {
            store.layoutChange(rowsWith(container(), { identifier: 'new', uuid: '-1' }));

            const [, change] = service.save.mock.lastCall ?? [];
            expect(change.templateInode).toBe('loaded-inode');
            expect(change.layout).toEqual(
                expect.objectContaining({ width: '100%', sidebar: { location: 'left' } })
            );
            expect(change.layout.body.rows[0].columns[0].containers).toEqual([
                { identifier: 'container', uuid: '1', historyUUIDs: ['1', '4'] },
                { identifier: 'new', uuid: '-1' }
            ]);
        });

        it('should refuse the change when the saved layout is not the one on screen', () => {
            loadSavedPage.mockReturnValue(of(asset(rowsWith(container({ uuid: '2' })))));

            store.layoutChange(rowsWith());

            expect(service.save).not.toHaveBeenCalled();
            expect(store.layoutSaveStatus()).toBe('stale');
        });

        it('should give the settings the query leaves out', () => {
            store.layoutLoadSettings();

            expect(store.$layoutSettings()).toEqual(
                expect.objectContaining({ themeId: 'theme', sidebar: { location: 'left' } })
            );
        });
    });

    describe('selecting a row or column', () => {
        it('should show its properties, and take the selection off the content', () => {
            hasSelectedContent.set(true);
            store.layoutSelect({ row: 0 });

            expect(store.$layoutItem()).toEqual({ row: 0 });
            expect(clearSelectedContent).toHaveBeenCalledOnce();
            expect(openEditPanel).toHaveBeenCalledOnce();
        });

        it('should give way to content the user selects', () => {
            store.layoutSelect({ row: 0 });
            hasSelectedContent.set(true);
            spectator.flushEffects();

            expect(store.$layoutItem()).toBeNull();
        });

        it('should have nothing selected when the page has no such row', () => {
            store.layoutSelect({ row: 4 });

            expect(store.$layoutItem()).toBeNull();
        });

        it('should follow a change once it shows, and go back if it fails', () => {
            pageAsset.set(pageWith({ anonymous: true }));
            store.layoutSelect({ row: 0 });
            const saving = new Subject();
            service.save.mockReturnValue(saving);

            store.layoutChange([...rowsNamed('new'), ...rowsNamed('saved')], { row: 1 });
            expect(store.$layoutItem()).toEqual({ row: 1 });

            saving.error(new HttpErrorResponse({ status: 500 }));
            expect(store.$layoutItem()).toEqual({ row: 0 });
        });
    });

    describe('changing properties', () => {
        const rename = (name: string) => () => rowsNamed(name);

        it('should wait for the change being saved, then save the ones that waited together', () => {
            pageAsset.set(pageWith({ anonymous: true }));
            const saving = new Subject();
            service.save.mockReturnValueOnce(saving);

            store.layoutEdit(rename('first'));
            store.layoutEdit(rename('second'));
            store.layoutEdit((rows) => [...rows, ...rowsNamed('row')]);
            expect(service.save).toHaveBeenCalledTimes(1);

            saving.next({});
            saving.complete();

            expect(service.save).toHaveBeenCalledTimes(2);
            expect(pageAsset().layout.body.rows).toEqual([
                ...rowsNamed('second'),
                ...rowsNamed('row')
            ]);
        });

        it('should save nothing for a change that leaves the rows as they are', () => {
            store.layoutEdit((rows) => rows);

            expect(service.getReference).not.toHaveBeenCalled();
            expect(service.save).not.toHaveBeenCalled();
        });

        it('should tell the form to go back when the user cancels, and drop what waited', () => {
            store.layoutEdit(rename('first'));
            store.layoutEdit(rename('second'));
            store.layoutCancelScope();

            expect(store.layoutUndone()).toBe(1);
            expect(service.save).not.toHaveBeenCalled();

            store.layoutEdit(rename('third'));
            store.layoutChooseScope('PAGE');
            expect(service.save).toHaveBeenCalledTimes(1);
            expect(shownRows()).toBe('third');
        });

        it('should tell the form to go back when the save fails', () => {
            pageAsset.set(pageWith({ anonymous: true }));
            service.save.mockReturnValue(throwError(() => new HttpErrorResponse({ status: 500 })));

            store.layoutEdit(rename('first'));

            expect(store.layoutUndone()).toBe(1);
            expect(shownRows()).toBe('saved');
        });
    });

    describe('using a shared template again', () => {
        const SHARED = { identifier: 'shared', title: 'Landing page' };
        const own = () => {
            const asset = pageWith({ anonymous: true });

            return {
                ...asset,
                page: { ...asset.page, inode: 'page-inode' },
                template: { ...asset.template, identifier: 'own' }
            } as DotCMSPageAsset;
        };

        beforeEach(() => {
            pageAsset.set(own());
            reloadPage.mockImplementation(() => {
                pageAsset.update((asset) => ({
                    ...asset,
                    template: { ...asset.template, identifier: 'shared', anonymous: false }
                }));

                return of(undefined);
            });
        });

        afterEach(() => reloadPage.mockImplementation(() => of(undefined)));

        it('should open and close the list of templates', () => {
            store.layoutPickTemplate();
            expect(store.layoutTemplatePicker()).toBe(true);

            store.layoutCancelTemplate();
            expect(store.layoutTemplatePicker()).toBe(false);
            expect(service.setTemplate).not.toHaveBeenCalled();
        });

        it('should set it on the page, reload the page, and offer to undo it', () => {
            store.layoutPickTemplate();
            store.layoutUseTemplate(SHARED);

            expect(service.setTemplate).toHaveBeenCalledExactlyOnceWith(
                expect.objectContaining({ identifier: 'page', inode: 'page-inode' }),
                'shared'
            );
            expect(service.save).not.toHaveBeenCalled();
            expect(reloadPage).toHaveBeenCalledTimes(1);
            expect(store.layoutTemplatePicker()).toBe(false);
            expect(store.layoutSaveStatus()).toBe('idle');
            expect(store.layoutTemplateUndo()).toEqual({
                templateId: 'own',
                title: 'Landing page'
            });
        });

        it('should ask again what the next change applies to, as the template is shared', () => {
            pageAsset.set(pageWith());
            store.layoutLoadTemplate();
            store.layoutChooseScope('PAGE');
            pageAsset.set(own());
            store.layoutSelect({ row: 0 });

            store.layoutUseTemplate(SHARED);

            expect(store.layoutScope()).toBeNull();
            expect(store.layoutTemplate()).toBeNull();
            expect(store.layoutSelected()).toBeNull();

            store.layoutChange(rowsNamed('changed'));
            expect(store.layoutScopeQuestion()).toEqual(REFERENCE);
        });

        it('should put back the template the page had, once', () => {
            store.layoutUseTemplate(SHARED);
            store.layoutUndoTemplate();

            expect(service.setTemplate).toHaveBeenLastCalledWith(
                expect.objectContaining({ identifier: 'page' }),
                'own'
            );
            expect(store.layoutTemplateUndo()).toBeNull();

            store.layoutUndoTemplate();
            expect(service.setTemplate).toHaveBeenCalledTimes(2);
        });

        it('should keep the template when it fails, and try the same one again', () => {
            vi.spyOn(console, 'error').mockImplementationOnce(() => undefined);
            service.setTemplate.mockReturnValueOnce(throwError(() => new Error('failed')));
            store.layoutUseTemplate(SHARED);

            expect(store.layoutSaveStatus()).toBe('failed');
            expect(store.layoutTemplateUndo()).toBeNull();
            expect(reloadPage).not.toHaveBeenCalled();

            store.layoutRetry();
            expect(service.setTemplate).toHaveBeenLastCalledWith(expect.anything(), 'shared');
            expect(store.layoutSaveStatus()).toBe('idle');
        });

        it('should still offer to undo when putting it back fails', () => {
            vi.spyOn(console, 'error').mockImplementationOnce(() => undefined);
            store.layoutUseTemplate(SHARED);
            service.setTemplate.mockReturnValueOnce(throwError(() => new Error('failed')));
            store.layoutUndoTemplate();

            expect(store.layoutTemplateUndo()).toEqual({
                templateId: 'own',
                title: 'Landing page'
            });
        });

        it('should not offer to undo after another change, or on another page', () => {
            store.layoutUseTemplate(SHARED);
            store.layoutChange(rowsNamed('changed'));
            store.layoutChooseScope('TEMPLATE');
            expect(store.layoutTemplateUndo()).toBeNull();

            pageAsset.set(own());
            store.layoutUseTemplate(SHARED);
            expect(store.layoutTemplateUndo()).not.toBeNull();
            pageAsset.set(pageWith({ id: 'other-page' }));
            spectator.flushEffects();
            expect(store.layoutTemplateUndo()).toBeNull();
        });

        it('should get the page whole when the query of its site leaves out part of it', () => {
            pageAsset.set({
                ...pageWith({ anonymous: true }),
                source: 'graphql'
            } as DotCMSPageAsset);
            loadSavedPage.mockReturnValueOnce(of(own()));

            store.layoutUseTemplate(SHARED);

            expect(service.setTemplate).toHaveBeenCalledWith(
                expect.objectContaining({ inode: 'page-inode' }),
                'shared'
            );
            expect(store.layoutTemplateUndo()?.templateId).toBe('own');
        });
    });
});
