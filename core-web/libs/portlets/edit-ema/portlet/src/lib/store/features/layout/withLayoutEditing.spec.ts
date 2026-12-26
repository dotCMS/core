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

const SCOPE_INFO = {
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

    const TestStore = signalStore(
        { protectedState: false },
        withState({}),
        withLayoutEditing({ pageAsset, updateLayout, reloadPage })
    );

    let spectator: SpectatorService<InstanceType<typeof TestStore>>;
    let store: InstanceType<typeof TestStore>;
    let service: { [K in 'save' | 'getScope' | 'getImpact']: ReturnType<typeof vi.fn> };

    const createService = createServiceFactory({
        service: TestStore,
        providers: [mockProvider(DotPageLayoutService)]
    });

    const shownRows = () => pageAsset().layout.body.rows[0].metadata?.['name'];

    beforeEach(() => {
        vi.clearAllMocks();
        pageAsset.set(pageWith());
        spectator = createService();
        store = spectator.service;
        service = spectator.inject(DotPageLayoutService) as unknown as typeof service;
        service.getScope = vi.fn(() => of(SCOPE_INFO));
        service.getImpact = vi.fn(() => of({ pages: 3, contents: 7 }));
        service.save = vi.fn(() => of({}));
        spectator.flushEffects();
    });

    describe('choosing what the change applies to', () => {
        it('should ask before the first change, without saving or showing it', () => {
            store.layoutChange(rowsNamed('changed'));

            expect(store.layoutScopeQuestion()).toEqual(SCOPE_INFO);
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
            expect(store.layoutScopeQuestion()).toEqual(SCOPE_INFO);
        });

        it('should not ask again for the next change on the same page', () => {
            store.layoutChange(rowsNamed('first'));
            store.layoutChooseScope('TEMPLATE');
            store.layoutChange(rowsNamed('second'));

            expect(store.layoutScopeQuestion()).toBeNull();
            expect(service.save).toHaveBeenCalledTimes(2);
            expect(store.layoutScope()).toBe('TEMPLATE');
        });

        it('should not ask on a page that already has its own layout', () => {
            pageAsset.set(pageWith({ anonymous: true }));

            store.layoutChange(rowsNamed('changed'));

            expect(service.getScope).not.toHaveBeenCalled();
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
            service.getScope = vi.fn(() =>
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

    describe('deleting something that may hold content', () => {
        const removed = [{ identifier: 'container', uuid: '1' }];

        it('should ask with the number of pages and content items, and save nothing yet', () => {
            patchState(store, { layoutScope: 'TEMPLATE' });

            store.layoutRemove(rowsNamed('changed'), removed);

            expect(service.getImpact).toHaveBeenCalledWith('page', {
                scope: 'TEMPLATE',
                containers: removed
            });
            expect(store.layoutDeleteQuestion()).toEqual({
                scope: 'TEMPLATE',
                pages: 3,
                contents: 7
            });
            expect(service.save).not.toHaveBeenCalled();
            expect(shownRows()).toBe('saved');
        });

        it('should choose the scope first, because the numbers depend on it', () => {
            store.layoutRemove(rowsNamed('changed'), removed);

            expect(store.layoutScopeQuestion()).toEqual(SCOPE_INFO);
            expect(service.getImpact).not.toHaveBeenCalled();

            store.layoutChooseScope('PAGE');

            expect(service.getImpact).toHaveBeenCalledWith(
                'page',
                expect.objectContaining({ scope: 'PAGE' })
            );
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

        it('should not ask when no content is affected', () => {
            patchState(store, { layoutScope: 'PAGE' });
            service.getImpact = vi.fn(() => of({ pages: 0, contents: 0 }));

            store.layoutRemove(rowsNamed('changed'), removed);

            expect(store.layoutDeleteQuestion()).toBeNull();
            expect(service.save).toHaveBeenCalledTimes(1);
        });

        it('should not delete when the numbers cannot be loaded', () => {
            patchState(store, { layoutScope: 'PAGE' });
            service.getImpact = vi.fn(() =>
                throwError(() => new HttpErrorResponse({ status: 500 }))
            );

            store.layoutRemove(rowsNamed('changed'), removed);

            expect(service.save).not.toHaveBeenCalled();
            expect(store.layoutSaveStatus()).toBe('failed');
        });
    });
});
